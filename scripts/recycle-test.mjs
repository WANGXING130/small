#!/usr/bin/env node
/**
 * 秒杀活动结束库存回收验证：
 * 种子普通库存 -> 创建已结束活动（划拨 10）-> 等待 Job 回收 -> 普通库存恢复。
 *
 * 需要 job 以较短回收周期运行，例如：
 *   --seckill.job.recycle-interval-ms=3000 --seckill.job.recycle-grace-seconds=0
 */

import { adminBearer } from './auth.mjs';

const baseUrl = process.argv[2] || process.env.BASE_URL || 'http://localhost:8080';
const skuId = 51000000 + Math.floor(Date.now() / 1000) % 1000000;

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

async function stock() {
  return expectOk(await request(`/api/v1/admin/inventory/stocks/${skuId}`), 'stock');
}

async function main() {
  console.log('[1/4] seed inventory 100');
  expectOk(await request('/api/v1/admin/inventory/stocks', {
    method: 'POST',
    body: { skuId, name: 'RECYCLE-TEST', price: 19.9, stock: 100 },
  }), 'seed');

  console.log('[2/4] create ended activity, allocate 10');
  const now = new Date();
  const activity = expectOk(await request('/api/v1/admin/seckill/activities', {
    method: 'POST',
    body: {
      name: `RECYCLE-${Date.now()}`,
      clientRequestId: `recycle-${Date.now()}`,
      startTime: localIso(new Date(now.getTime() - 300_000)),
      endTime: localIso(new Date(now.getTime() - 60_000)),
      skus: [{ skuId, price: 9.9, stock: 10 }],
    },
  }), 'create activity');
  if (activity.createStatus !== 'ACTIVE') {
    throw new Error(`create activity not active: ${activity.createStatus}, ${activity.lastError}`);
  }
  const activityId = activity.activityId;
  const afterAllocation = (await stock()).availableStock;
  console.log(`      activityId=${activityId}, stock after allocation=${afterAllocation}`);
  if (afterAllocation !== 90) {
    throw new Error(`expected stock 90 after allocation, got ${afterAllocation}`);
  }

  console.log('[3/4] wait for recycle job');
  const deadline = Date.now() + 30_000;
  let current = afterAllocation;
  while (Date.now() < deadline && current !== 100) {
    await sleep(1000);
    current = (await stock()).availableStock;
    console.log(`      stock=${current}`);
  }
  if (current !== 100) {
    throw new Error(`stock not recycled within 30s, current=${current}`);
  }

  console.log(`[4/4] recycled, activityId=${activityId}, stock=${current}`);
  console.log('\nRECYCLE TEST PASSED');
}

main().catch((error) => {
  console.error('\nRECYCLE TEST FAILED');
  console.error(error);
  process.exitCode = 1;
});
