#!/usr/bin/env node
/**
 * 同步 mock 支付验证：
 * - 普通订单：创建支付单 -> 支付 -> 退款；
 * - 秒杀订单：创建支付单 -> 支付；
 * - 重复支付/重复退款幂等。
 *
 * 用法：node scripts/payment-test.mjs [baseUrl]
 */

import { adminBearer, bearer } from './auth.mjs';

const baseUrl = process.argv[2] || process.env.BASE_URL || 'http://localhost:8080';
const userId = 1;
const skuId = 44000000 + Math.floor(Date.now() / 1000) % 1000000;

async function request(path, { method = 'GET', body } = {}) {
  const authorization = path.startsWith('/api/v1/admin/') ? adminBearer() : bearer(userId);
  const response = await fetch(baseUrl + path, {
    method,
    headers: { 'Content-Type': 'application/json', Authorization: authorization },
    body: body === undefined ? undefined : JSON.stringify(body),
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
    throw new Error(`${step} failed: http=${result.httpStatus}, code=${result.code}, message=${result.message}`);
  }
  return result.data;
}

function localIso(date) {
  const pad = (n) => String(n).padStart(2, '0');
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`
    + `T${pad(date.getHours())}:${pad(date.getMinutes())}:${pad(date.getSeconds())}`;
}

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

async function waitSeckillResult(activityId, skuId, timeoutSeconds = 30) {
  const deadline = Date.now() + timeoutSeconds * 1000;
  while (Date.now() < deadline) {
    const result = expectOk(await request(
      `/api/v1/seckill/orders/result?activityId=${activityId}&skuId=${skuId}`), 'result');
    if (result.status !== 'PENDING') {
      if (result.status !== 'SUCCESS') {
        throw new Error(`seckill order not success: ${JSON.stringify(result)}`);
      }
      return result;
    }
    await sleep(500);
  }
  throw new Error('seckill order still pending');
}

async function main() {
  console.log('[setup] skuId=%s', skuId);
  expectOk(await request('/api/v1/admin/inventory/stocks', {
    method: 'POST',
    body: { skuId, name: 'PAYMENT-TEST', price: 19.9, stock: 10 },
  }), 'seed');

  console.log('[1/4] 普通订单同步支付');
  const order = expectOk(await request('/api/v1/orders', {
    method: 'POST',
    body: { clientRequestId: `pay-${Date.now()}`, items: [{ skuId, quantity: 1 }] },
  }), 'create normal order');
  const payment = expectOk(await request('/api/v1/payments', {
    method: 'POST', body: { orderNo: order.orderNo },
  }), 'create payment');
  console.log('      payNo=', payment.payNo, 'status=', payment.status);
  const paid = expectOk(await request(`/api/v1/payments/${payment.payNo}/pay`, {
    method: 'POST',
  }), 'pay');
  if (paid.status !== 'PAID') {
    throw new Error(`payment should be PAID, got ${JSON.stringify(paid)}`);
  }
  const paidOrder = expectOk(await request(`/api/v1/orders/${order.orderNo}`), 'query order');
  if (paidOrder.status !== 'PAID') {
    throw new Error(`order should be PAID, got ${paidOrder.status}`);
  }
  console.log('      order=PAID payment=PAID');

  console.log('[2/4] 重复支付幂等');
  const again = expectOk(await request(`/api/v1/payments/${payment.payNo}/pay`, {
    method: 'POST',
  }), 'pay again');
  if (again.status !== 'PAID') {
    throw new Error('duplicate pay should stay PAID');
  }

  console.log('[3/4] 退款 + 重复退款');
  const refund = expectOk(await request(`/api/v1/payments/${payment.payNo}/refund`, {
    method: 'POST', body: { reason: 'test' },
  }), 'refund');
  const refundedOrder = expectOk(await request(`/api/v1/orders/${order.orderNo}`), 'query refunded order');
  if (refund.status !== 'SUCCESS' || refundedOrder.status !== 'REFUNDED') {
    throw new Error(`refund failed: ${JSON.stringify(refund)}, order=${refundedOrder.status}`);
  }
  const refundAgain = expectOk(await request(`/api/v1/payments/${payment.payNo}/refund`, {
    method: 'POST', body: { reason: 'again' },
  }), 'refund again');
  if (refundAgain.refundNo !== refund.refundNo) {
    throw new Error('duplicate refund should return same refundNo');
  }
  console.log('      refundNo=', refund.refundNo);

  console.log('[4/4] 秒杀订单支付');
  const now = new Date();
  const activity = expectOk(await request('/api/v1/admin/seckill/activities', {
    method: 'POST',
    body: {
      name: `PAYMENT-SECKILL-${Date.now()}`,
      clientRequestId: `payment-seckill-${Date.now()}`,
      startTime: localIso(new Date(now.getTime() - 10_000)),
      endTime: localIso(new Date(now.getTime() + 3_600_000)),
      skus: [{ skuId, price: 19.9, stock: 3 }],
    },
  }), 'create activity');
  if (activity.createStatus !== 'ACTIVE') {
    throw new Error(`create activity not active: ${activity.createStatus}, ${activity.lastError}`);
  }
  expectOk(await request(`/api/v1/admin/seckill/activities/${activity.activityId}/preheat`, {
    method: 'POST', body: {},
  }), 'preheat');
  const token = expectOk(await request('/api/v1/seckill/token', {
    method: 'POST', body: { activityId: activity.activityId, skuId },
  }), 'token').token;
  expectOk(await request('/api/v1/seckill/orders', {
    method: 'POST', body: { activityId: activity.activityId, skuId, quantity: 1, token },
  }), 'create seckill order');
  const seckillResult = await waitSeckillResult(activity.activityId, skuId);
  const seckillPayment = expectOk(await request('/api/v1/payments', {
    method: 'POST', body: { orderNo: seckillResult.orderNo },
  }), 'create seckill payment');
  const seckillPaid = expectOk(await request(`/api/v1/payments/${seckillPayment.payNo}/pay`, {
    method: 'POST',
  }), 'pay seckill');
  if (seckillPaid.status !== 'PAID') {
    throw new Error('seckill payment should be PAID');
  }
  console.log('      seckill order paid');

  console.log('\nPAYMENT TEST PASSED');
}

main().catch((error) => {
  console.error('\nPAYMENT TEST FAILED');
  console.error(error);
  process.exitCode = 1;
});
