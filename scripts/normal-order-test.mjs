#!/usr/bin/env node
/**
 * 普通下单闭环验证：种子库存 -> 下单 -> 幂等 -> 查询 -> 取消回补 -> 库存不足 -> 支付。
 *
 * 用法：node scripts/normal-order-test.mjs [baseUrl]
 */

import { adminBearer, bearer } from './auth.mjs';

const baseUrl = process.argv[2] || process.env.BASE_URL || 'http://localhost:8080';
const userId = 1;
const skuId = 41000000 + Math.floor(Date.now() / 1000) % 1000000;

async function request(path, { method = 'GET', body, headers = {} } = {}) {
  const authorization = path.startsWith('/api/v1/admin/') ? adminBearer() : bearer(userId);
  const response = await fetch(baseUrl + path, {
    method,
    headers: { 'Content-Type': 'application/json', Authorization: authorization, ...headers },
    body: body === undefined ? undefined : (typeof body === 'string' ? body : JSON.stringify(body)),
  });
  const text = await response.text();
  try {
    return { httpStatus: response.status, ...JSON.parse(text) };
  } catch {
    throw new Error(`${method} ${path} -> HTTP ${response.status}: ${text}`);
  }
}

function expectOk(result, step) {
  if (result.code !== 0) {
    throw new Error(`${step} failed: code=${result.code}, message=${result.message}`);
  }
  return result.data;
}

async function stock() {
  return expectOk(await request(`/api/v1/admin/inventory/stocks/${skuId}`), 'stock');
}

async function create(clientRequestId, quantity) {
  return request('/api/v1/orders', {
    method: 'POST',
    body: { clientRequestId, items: [{ skuId, quantity }] },
  });
}

async function payOrder(orderNo) {
  const payment = expectOk(await request('/api/v1/payments', {
    method: 'POST',
    body: { orderNo },
  }), 'create payment');
  expectOk(await request(`/api/v1/payments/${payment.payNo}/pay`, {
    method: 'POST',
  }), 'pay');
  return expectOk(await request(`/api/v1/orders/${orderNo}`), 'query paid order');
}

async function main() {
  console.log('[1/6] seed inventory');
  expectOk(await request('/api/v1/admin/inventory/stocks', {
    method: 'POST',
    body: { skuId, name: 'NORMAL-TEST', price: 19.9, stock: 10 },
  }), 'seed');
  console.log('      stock=', (await stock()).availableStock);

  console.log('[2/6] create order qty=2');
  const requestId = `normal-${Date.now()}`;
  const created = expectOk(await create(requestId, 2), 'create');
  console.log('      orderNo=%s status=%s pay=%s', created.orderNo, created.status, created.payAmount);
  if (created.status !== 'PENDING_PAYMENT' || Number(created.payAmount) !== 39.8) {
    throw new Error(`unexpected create result: ${JSON.stringify(created)}`);
  }
  const afterCreate = (await stock()).availableStock;
  console.log('      stock after create=', afterCreate);
  if (afterCreate !== 8) {
    throw new Error(`expected stock 8, got ${afterCreate}`);
  }

  console.log('[3/6] query + idempotent create');
  const queried = expectOk(await request(`/api/v1/orders/${created.orderNo}`), 'query');
  const duplicate = expectOk(await create(requestId, 2), 'idempotent create');
  console.log('      query=%s duplicate=%s', queried.orderNo, duplicate.orderNo);
  if (queried.orderNo !== created.orderNo || duplicate.orderNo !== created.orderNo) {
    throw new Error('query/idempotent result mismatch');
  }
  if ((await stock()).availableStock !== 8) {
    throw new Error('idempotent create changed stock');
  }

  console.log('[4/6] cancel and restore stock');
  const cancelled = expectOk(await request(`/api/v1/orders/${created.orderNo}/cancel`, {
    method: 'POST',
  }), 'cancel');
  console.log('      status=%s stock=%s', cancelled.status, (await stock()).availableStock);
  if (cancelled.status !== 'CANCELLED' || (await stock()).availableStock !== 10) {
    throw new Error('cancel restore failed');
  }

  console.log('[5/6] insufficient stock');
  const insufficient = await create(`normal-fail-${Date.now()}`, 11);
  console.log('      code=%s message=%s', insufficient.code, insufficient.message);
  if (insufficient.code !== 2006) {
    throw new Error(`expected 2006 STOCK_NOT_ENOUGH, got ${JSON.stringify(insufficient)}`);
  }

  console.log('[6/6] create + pay（走支付单 + 同步支付）');
  const paidOrder = expectOk(await create(`normal-pay-${Date.now()}`, 1), 'create paid');
  const paid = await payOrder(paidOrder.orderNo);
  console.log('      status=%s stock=%s', paid.status, (await stock()).availableStock);
  if (paid.status !== 'PAID' || (await stock()).availableStock !== 9) {
    throw new Error('pay flow failed');
  }

  console.log('\nNORMAL ORDER TEST PASSED');
}

main().catch((error) => {
  console.error('\nNORMAL ORDER TEST FAILED');
  console.error(error);
  process.exitCode = 1;
});
