#!/usr/bin/env node
/**
 * MQ Broker 停机演练（方案 A）：
 * broker 停机时下单，预期接口仍返回 PENDING，不立即失败、不回滚；
 * 状态与库存保持预扣，待 broker 恢复后由消费者/补偿任务完成建单。
 *
 * 用法：
 *   docker compose stop rocketmq-broker
 *   node scripts/broker-outage-test.mjs
 *   docker compose start rocketmq-broker
 */

import { adminBearer, bearer } from './auth.mjs';

const baseUrl = process.argv[2] || process.env.BASE_URL || 'http://localhost:8080';
const skuId = 34000000 + Math.floor(Date.now() / 1000) % 1000000;
const userId = 99;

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

async function main() {
  expectOk(await request('/api/v1/admin/inventory/stocks', {
    method: 'POST',
    body: { skuId, name: `TEST-${skuId}`, price: 19.9, stock: 1000 },
  }), 'seed inventory');
  const now = new Date();
  const activity = expectOk(await request('/api/v1/admin/seckill/activities', {
    method: 'POST',
    body: {
      name: `BROKER-OUTAGE-${Date.now()}`,
      clientRequestId: `broker-outage-${Date.now()}`,
      startTime: localIso(new Date(now.getTime() - 10_000)),
      endTime: localIso(new Date(now.getTime() + 3_600_000)),
      skus: [{ skuId, price: 49.9, stock: 5 }],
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

  const response = await request('/api/v1/seckill/orders', {
    method: 'POST',
    body: { activityId, skuId, quantity: 1, token },
  });
  console.log(`[order] httpStatus=${response.httpStatus}, code=${response.code}, status=${response.data?.status}`);
  if (response.code !== 0 || response.data?.status !== 'PENDING') {
    throw new Error(`expected accepted PENDING (no immediate failure/rollback), got ${JSON.stringify(response)}`);
  }

  const result = expectOk(await request(
    `/api/v1/seckill/orders/result?activityId=${activityId}&skuId=${skuId}`), 'result');
  console.log(`[result] status=${result.status}`);
  if (result.status !== 'PENDING') {
    throw new Error(`expected PENDING, got ${JSON.stringify(result)}`);
  }

  console.log(`\nBROKER OUTAGE TEST PASSED (activityId=${activityId}, skuId=${skuId}, userId=${userId})`);
  console.log('expected DB: 0 orders; Redis stock = initial - 1; state = PENDING; pending 清单保留');
  console.log('broker 恢复后由 pending 恢复 Job 重投消息，消费者建单后状态转 SUCCESS。');
}

main().catch((error) => {
  console.error('\nBROKER OUTAGE TEST FAILED');
  console.error(error);
  process.exitCode = 1;
});
