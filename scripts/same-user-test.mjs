#!/usr/bin/env node
/**
 * 同一用户并发 + 重复请求验证（方案 A）：
 * - 20 个完全相同的并发请求只产生 1 笔订单；
 * - 后续重复请求返回同一状态/订单号。
 *
 * 用法：node scripts/same-user-test.mjs [baseUrl]
 */

import { adminBearer, bearer } from './auth.mjs';

const baseUrl = process.argv[2] || process.env.BASE_URL || 'http://localhost:8080';
const skuId = 32000000 + Math.floor(Date.now() / 1000) % 1000000;
const userId = 42;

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

async function waitResult(activityId, timeoutMs = 30000) {
  const deadline = Date.now() + timeoutMs;
  let last;
  while (Date.now() < deadline) {
    last = expectOk(await request(
      `/api/v1/seckill/orders/result?activityId=${activityId}&skuId=${skuId}`), 'result');
    if (last.status !== 'PENDING') {
      return last;
    }
    await sleep(500);
  }
  throw new Error(`result not settled: ${JSON.stringify(last)}`);
}

async function main() {
  expectOk(await request('/api/v1/admin/inventory/stocks', {
    method: 'POST',
    body: { skuId, name: `TEST-${skuId}`, price: 19.9, stock: 1000 },
  }), 'seed inventory');
  const now = new Date();
  const created = expectOk(await request('/api/v1/admin/seckill/activities', {
    method: 'POST',
    body: {
      name: `SAME-USER-${Date.now()}`,
      clientRequestId: `same-user-${Date.now()}`,
      startTime: localIso(new Date(now.getTime() - 10_000)),
      endTime: localIso(new Date(now.getTime() + 3_600_000)),
      skus: [{ skuId, price: 19.9, stock: 5 }],
    },
  }), 'create activity');
  if (created.createStatus !== 'ACTIVE') {
    throw new Error(`create activity not active: ${created.createStatus}, ${created.lastError}`);
  }
  const activityId = created.activityId;
  expectOk(await request(`/api/v1/admin/seckill/activities/${activityId}/preheat`, {
    method: 'POST',
    body: {},
  }), 'preheat');

  const token = expectOk(await request('/api/v1/seckill/token', {
    method: 'POST', body: { activityId, skuId },
  }), 'token').token;

  console.log(`[phase A] 20 identical concurrent requests, user=${userId}`);
  const attempts = await Promise.all(Array.from({ length: 20 }, () =>
    request('/api/v1/seckill/orders', {
      method: 'POST',
      body: { activityId, skuId, quantity: 1, token },
    })));
  const bad = attempts.filter((r) => r.code !== 0);
  console.log(`[phase A] non-zero responses=${bad.length}, statuses=${attempts.map((r) => r.data?.status).join(',')}`);
  if (bad.length > 0) {
    throw new Error(`identical concurrent requests should all return state, got ${JSON.stringify(bad.slice(0, 3))}`);
  }

  const first = await waitResult(activityId);
  console.log(`[phase A] result=${first.status}, orderNo=${first.orderNo}`);
  if (first.status !== 'SUCCESS') {
    throw new Error(`expected SUCCESS, got ${JSON.stringify(first)}`);
  }

  console.log('[phase B] retry 5 times concurrently');
  const retries = await Promise.all(Array.from({ length: 5 }, () =>
    request('/api/v1/seckill/orders', {
      method: 'POST',
      body: { activityId, skuId, quantity: 1, token },
    })));
  const states = retries.map((r) => `${r.code}:${r.data?.status}:${r.data?.orderNo}`);
  console.log('[phase B] responses=', states.join(', '));
  if (retries.some((r) => r.code !== 0
      || r.data.status !== 'SUCCESS'
      || r.data.orderNo !== first.orderNo)) {
    throw new Error('duplicate requests should return the same SUCCESS/orderNo');
  }

  console.log(`\nSAME-USER TEST PASSED (activityId=${activityId}, skuId=${skuId}, user=${userId})`);
  console.log(`verify with DB: SELECT COUNT(*) FROM seckill_order WHERE activity_id=${activityId} AND user_id=${userId};`);
}

main().catch((error) => {
  console.error('\nSAME-USER TEST FAILED');
  console.error(error);
  process.exitCode = 1;
});
