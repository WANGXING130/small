#!/usr/bin/env node
/**
 * 消费者停机演练（第一步，方案 A）：
 * 在 consumer 已停止的前提下提交订单，断言状态为 PENDING（消息留在 MQ）。
 * 重启 consumer 后消息会被正常消费；若消息丢失，pending 恢复 Job 会按清单重投。
 *
 * 用法：node scripts/consumer-outage-prepare.mjs [baseUrl]
 * 之后重启 consumer，再执行：
 *   node scripts/wait-result.mjs <activityId> <skuId> <userId>
 */

import { adminBearer, bearer } from './auth.mjs';

const baseUrl = process.argv[2] || process.env.BASE_URL || 'http://localhost:8080';
const skuId = 33000000 + Math.floor(Date.now() / 1000) % 1000000;
const userId = 88;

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

function localIso(date) {
  const pad = (n) => String(n).padStart(2, '0');
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`
    + `T${pad(date.getHours())}:${pad(date.getMinutes())}:${pad(date.getSeconds())}`;
}

function expectOk(result, step) {
  if (result.code !== 0) {
    throw new Error(`${step} failed: code=${result.code}, message=${result.message}`);
  }
  return result.data;
}

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

async function main() {
  expectOk(await request('/api/v1/admin/inventory/stocks', {
    method: 'POST',
    body: { skuId, name: `TEST-${skuId}`, price: 19.9, stock: 1000 },
  }), 'seed inventory');
  const now = new Date();
  const activity = expectOk(await request('/api/v1/admin/seckill/activities', {
    method: 'POST',
    body: {
      name: `CONSUMER-OUTAGE-${Date.now()}`,
      clientRequestId: `consumer-outage-${Date.now()}`,
      startTime: localIso(new Date(now.getTime() - 10_000)),
      endTime: localIso(new Date(now.getTime() + 3_600_000)),
      skus: [{ skuId, price: 39.9, stock: 5 }],
    },
  }), 'create activity');
  if (activity.createStatus !== 'ACTIVE') {
    throw new Error(`create activity not active: ${activity.createStatus}, ${activity.lastError}`);
  }
  const activityId = activity.activityId;
  expectOk(await request(`/api/v1/admin/seckill/activities/${activityId}/preheat`, {
    method: 'POST', body: {},
  }), 'preheat');

  const token = expectOk(await request('/api/v1/seckill/token', {
    method: 'POST', body: { activityId, skuId },
  }), 'token').token;

  expectOk(await request('/api/v1/seckill/orders', {
    method: 'POST',
    body: { activityId, skuId, quantity: 1, token },
  }), 'create order');

  await sleep(3000);
  const result = expectOk(await request(
    `/api/v1/seckill/orders/result?activityId=${activityId}&skuId=${skuId}`), 'result');
  console.log(`[outage] activityId=${activityId}, skuId=${skuId}, userId=${userId}, status=${result.status}`);
  if (result.status !== 'PENDING') {
    throw new Error(`consumer may still be running: expected PENDING, got ${JSON.stringify(result)}`);
  }

  console.log(`\nCONSUMER OUTAGE PREPARE PASSED`);
  console.log(`next: restart consumer, then node scripts/wait-result.mjs ${activityId} ${skuId} ${userId}`);
}

main().catch((error) => {
  console.error('\nCONSUMER OUTAGE PREPARE FAILED');
  console.error(error);
  process.exitCode = 1;
});
