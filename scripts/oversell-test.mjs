#!/usr/bin/env node
/**
 * 并发超卖专项验证（方案 A）：
 * 创建指定库存的活动，N 个不同用户并发抢购，断言成功订单数严格等于库存。
 *
 * 用法：node scripts/oversell-test.mjs [baseUrl] [stock] [users]
 */

import { adminBearer, bearer } from './auth.mjs';

const baseUrl = process.argv[2] || process.env.BASE_URL || 'http://localhost:8080';
const stock = Number(process.argv[3] || 10);
const users = Number(process.argv[4] || 100);
// 每次运行使用独立 SKU，避免库存种子被重置保护拦截
const skuId = Number(process.env.SKU_ID || (31000000 + Math.floor(Date.now() / 1000) % 1000000));

async function request(path, { method = 'GET', body, headers = {} } = {}) {
  const requestHeaders = { 'Content-Type': 'application/json', ...headers };
  if (path.startsWith('/api/v1/admin/')) {
    requestHeaders.Authorization = adminBearer();
  }
  const response = await fetch(baseUrl + path, {
    method,
    headers: requestHeaders,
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
  const now = new Date();
  console.log(`[setup] stock=${stock}, users=${users}, skuId=${skuId}`);
  expectOk(await request('/api/v1/admin/inventory/stocks', {
    method: 'POST',
    body: { skuId, name: `TEST-${skuId}`, price: 19.9, stock: 1000 },
  }), 'seed inventory');
  const created = expectOk(await request('/api/v1/admin/seckill/activities', {
    method: 'POST',
    body: {
      name: `OVERSELL-${Date.now()}`,
      clientRequestId: `oversell-${Date.now()}`,
      startTime: localIso(new Date(now.getTime() - 10_000)),
      endTime: localIso(new Date(now.getTime() + 3_600_000)),
      skus: [{ skuId, price: 9.9, stock }],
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
  console.log(`[setup] activityId=${activityId}`);

  console.log('[tokens] issuing tokens in parallel');
  const tokens = await Promise.all(Array.from({ length: users }, async (_, index) => {
    const userId = index + 1;
    const token = expectOk(await request('/api/v1/seckill/token', {
      method: 'POST',
      headers: { Authorization: bearer(userId) },
      body: { activityId, skuId },
    }), `token user=${userId}`);
    return { userId, token: token.token };
  }));

  console.log('[orders] firing concurrent orders');
  const attempts = await Promise.all(tokens.map(async ({ userId, token }) => {
    const response = await request('/api/v1/seckill/orders', {
      method: 'POST',
      headers: { Authorization: bearer(userId) },
      body: { activityId, skuId, quantity: 1, token },
    });
    return { userId, code: response.code, status: response.data?.status, message: response.message };
  }));

  const accepted = attempts.filter((a) => a.code === 0);
  const soldOut = attempts.filter((a) => a.code === 2001);
  const other = attempts.filter((a) => a.code !== 0 && a.code !== 2001);
  console.log(`[orders] accepted=${accepted.length}, soldOut=${soldOut.length}, other=${other.length}`);
  if (other.length > 0) {
    console.log('  other responses:', other.slice(0, 10));
  }

  console.log('[results] waiting for accepted requests to settle');
  const deadline = Date.now() + 60_000;
  const settled = new Map();
  while (Date.now() < deadline && settled.size < accepted.length) {
    await Promise.all(accepted.map(async ({ userId }) => {
      if (settled.has(userId)) {
        return;
      }
      const result = await request(
        `/api/v1/seckill/orders/result?activityId=${activityId}&skuId=${skuId}`,
        { headers: { Authorization: bearer(userId) } });
      if (result.code === 0 && result.data.status !== 'PENDING') {
        settled.set(userId, result.data.status);
      }
    }));
    if (settled.size < accepted.length) {
      await sleep(500);
    }
  }

  const success = [...settled.values()].filter((s) => s === 'SUCCESS').length;
  const failed = [...settled.values()].filter((s) => s !== 'SUCCESS').length;
  console.log(`[results] success=${success}, failed=${failed}, unsettled=${accepted.length - settled.size}`);

  if (accepted.length !== stock) {
    throw new Error(`expected accepted=${stock}, actual=${accepted.length}`);
  }
  if (success !== stock) {
    throw new Error(`expected success=${stock}, actual=${success}`);
  }
  if (settled.size !== accepted.length) {
    throw new Error('some accepted requests did not settle in time');
  }

  console.log(`\nOVERSELL TEST PASSED (activityId=${activityId}, skuId=${skuId}, stock=${stock})`);
  console.log(`verify with DB: SELECT stock, sold FROM seckill_stock WHERE activity_id=${activityId};`);
}

main().catch((error) => {
  console.error('\nOVERSELL TEST FAILED');
  console.error(error);
  process.exitCode = 1;
});
