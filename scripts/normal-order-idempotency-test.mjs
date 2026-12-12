#!/usr/bin/env node
/**
 * 普通下单幂等专项：
 * - 不同 users 复用同一 clientRequestId，各生成各的订单；
 * - 同一 user 同 clientRequestId 并发 20 次，只生成 1 单，全部返回同一 orderNo；
 * - 同 user 同 clientRequestId、不同数量重放，返回 1007 幂等冲突；
 * - 整个过程中的库存扣减与幂等结果可对照。
 *
 * 用法：node scripts/normal-order-idempotency-test.mjs [baseUrl]
 * 前置：service 已启动且已应用 V5。
 */

import { adminBearer, bearer } from './auth.mjs';

const baseUrl = process.argv[2] || process.env.BASE_URL || 'http://localhost:8080';
const user1 = 1;
const user2 = 2;
// 每次运行使用独立 SKU，避免命中库存重置保护
const skuId = 43000000 + Math.floor(Date.now() / 1000) % 1000000;

async function request(path, { method = 'GET', body, userId } = {}) {
  const headers = { 'Content-Type': 'application/json' };
  if (path.startsWith('/api/v1/admin/')) {
    headers.Authorization = adminBearer();
  } else if (userId !== undefined) {
    headers.Authorization = bearer(userId);
  }
  const response = await fetch(baseUrl + path, {
    method,
    headers,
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
    throw new Error(`${step} failed: code=${result.code}, message=${result.message}`);
  }
  return result.data;
}

async function stock() {
  return expectOk(await request(`/api/v1/admin/inventory/stocks/${skuId}`), 'stock');
}

function create(userId, clientRequestId, quantity) {
  return request('/api/v1/orders', {
    method: 'POST',
    userId,
    body: { clientRequestId, items: [{ skuId, quantity }] },
  });
}

function assertStock(expected, step) {
  return stock().then((value) => {
    if (value.availableStock !== expected) {
      throw new Error(`${step}: expected stock ${expected}, got ${value.availableStock}`);
    }
  });
}

async function main() {
  console.log(`[setup] skuId=${skuId}`);
  expectOk(await request('/api/v1/admin/inventory/stocks', {
    method: 'POST',
    body: { skuId, name: 'IDEMPOTENCY-TEST', price: 19.9, stock: 10 },
  }), 'seed');
  await assertStock(10, 'seed');

  console.log('[1/4] 不同用户复用同一 clientRequestId');
  const sharedId = `shared-${Date.now()}`;
  const order1 = expectOk(await create(user1, sharedId, 1), 'user1 create');
  const order2 = expectOk(await create(user2, sharedId, 1), 'user2 create');
  console.log(`      user1=${order1.orderNo}, user2=${order2.orderNo}`);
  if (order1.orderNo === order2.orderNo) {
    throw new Error('different users must not share an order');
  }
  await assertStock(8, 'after cross-user creates');

  console.log('[2/4] 同一用户同一 clientRequestId 并发 20 次');
  const concurrentId = `concurrent-${Date.now()}`;
  const wave = await Promise.all(Array.from({ length: 20 }, () =>
    create(user1, concurrentId, 1)));
  const rejected = wave.filter((item) => item.code !== 0);
  if (rejected.length > 0) {
    throw new Error(`concurrent requests should all succeed, rejected=${JSON.stringify(rejected.slice(0, 3))}`);
  }
  const orderNos = new Set(wave.map((item) => item.data.orderNo));
  if (orderNos.size !== 1) {
    throw new Error(`concurrent requests should return one orderNo, got ${[...orderNos].join(',')}`);
  }
  const winnerOrderNo = wave[0].data.orderNo;
  console.log(`      all 200, orderNo=${winnerOrderNo}`);
  await assertStock(7, 'after concurrent wave');

  console.log('[3/4] 相同请求体重放');
  const replay = expectOk(await create(user1, concurrentId, 1), 'replay');
  if (replay.orderNo !== winnerOrderNo) {
    throw new Error(`replay should return ${winnerOrderNo}, got ${replay.orderNo}`);
  }
  await assertStock(7, 'after replay');

  console.log('[4/4] 不同请求体重放');
  const conflict = await create(user1, concurrentId, 2);
  console.log(`      code=${conflict.code}, message=${conflict.message}`);
  if (conflict.code !== 1007) {
    throw new Error(`expected 1007 IDEMPOTENCY_CONFLICT, got ${JSON.stringify(conflict)}`);
  }
  await assertStock(7, 'after conflict replay');

  const crossUserConflict = await create(user2, sharedId, 2);
  if (crossUserConflict.code !== 1007) {
    throw new Error(`cross-user conflicting replay should be rejected, got ${JSON.stringify(crossUserConflict)}`);
  }

  console.log(`\nNORMAL ORDER IDEMPOTENCY TEST PASSED (skuId=${skuId})`);
  console.log(`verify with DB: SELECT user_id, client_request_id, order_no FROM oms_order WHERE client_request_id IN ('${sharedId}','${concurrentId}');`);
}

main().catch((error) => {
  console.error('\nNORMAL ORDER IDEMPOTENCY TEST FAILED');
  console.error(error);
  process.exitCode = 1;
});
