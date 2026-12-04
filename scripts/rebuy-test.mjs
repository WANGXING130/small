#!/usr/bin/env node
/**
 * 取消后重抢验证（方案 A）：
 * 在状态为 CANCELLED 且活动配置允许释放名额时，用新 attempt 重新下单，应生成新订单。
 *
 * 用法：node scripts/rebuy-test.mjs <activityId> <skuId> <userId> [baseUrl]
 */

import { adminBearer, bearer } from './auth.mjs';

const activityId = Number(process.argv[2]);
const skuId = Number(process.argv[3]);
const userId = Number(process.argv[4]);
const baseUrl = process.argv[5] || process.env.BASE_URL || 'http://localhost:8080';

if (!activityId || !skuId || !userId) {
  console.error('usage: node scripts/rebuy-test.mjs <activityId> <skuId> <userId> [baseUrl]');
  process.exit(2);
}

async function request(path, { method = 'GET', body, headers = {} } = {}) {
  const authorization = path.startsWith('/api/v1/admin/') ? adminBearer() : bearer(userId);
  const response = await fetch(baseUrl + path, {
    method,
    headers: { 'Content-Type': 'application/json', Authorization: authorization, ...headers },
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

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

async function main() {
  const token = expectOk(await request('/api/v1/seckill/token', {
    method: 'POST', body: { activityId, skuId },
  }), 'token').token;

  const created = expectOk(await request('/api/v1/seckill/orders', {
    method: 'POST',
    body: { activityId, skuId, quantity: 1, token },
  }), 'rebuy order');
  console.log(`[rebuy] create status=${created.status}, orderNo=${created.orderNo}`);
  if (created.status !== 'PENDING' && created.status !== 'SUCCESS') {
    throw new Error(`expected PENDING/SUCCESS, got ${JSON.stringify(created)}`);
  }

  const deadline = Date.now() + 30_000;
  let result;
  while (Date.now() < deadline) {
    result = expectOk(await request(
      `/api/v1/seckill/orders/result?activityId=${activityId}&skuId=${skuId}`), 'result');
    if (result.status !== 'PENDING') {
      break;
    }
    await sleep(500);
  }
  console.log(`[rebuy] result status=${result.status}, orderNo=${result.orderNo}`);
  if (result.status !== 'SUCCESS') {
    throw new Error(`expected SUCCESS, got ${JSON.stringify(result)}`);
  }

  console.log(`\nREBUY TEST PASSED (activityId=${activityId}, skuId=${skuId}, userId=${userId})`);
  console.log(`verify with DB: SELECT id, status, attempt_id, order_no FROM seckill_order WHERE activity_id=${activityId} ORDER BY id;`);
}

main().catch((error) => {
  console.error('\nREBUY TEST FAILED');
  console.error(error);
  process.exitCode = 1;
});
