#!/usr/bin/env node
/**
 * MQ 重复消费演练（方案 A）：
 * 1. 正常下单并等待成功；
 * 2. 通过 local-only 调试接口重放同一状态对应的消息 5 次；
 * 3. 断言结果仍指向同一订单，不产生新订单。
 *
 * 用法：node scripts/mq-duplicate-test.mjs [baseUrl]
 */

const baseUrl = process.argv[2] || process.env.BASE_URL || 'http://localhost:8080';
const skuId = 3004;
const userId = 77;

async function request(path, { method = 'GET', body, headers = {} } = {}) {
  const response = await fetch(baseUrl + path, {
    method,
    headers: { 'Content-Type': 'application/json', 'X-User-Id': String(userId), ...headers },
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
  const now = new Date();
  const activity = expectOk(await request('/api/v1/admin/seckill/activities', {
    method: 'POST',
    body: {
      name: `MQ-DUP-${Date.now()}`,
      startTime: localIso(new Date(now.getTime() - 10_000)),
      endTime: localIso(new Date(now.getTime() + 3_600_000)),
      skus: [{ skuId, price: 29.9, stock: 5 }],
    },
  }), 'create activity');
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

  const first = await waitResult(activityId);
  console.log(`[order] activityId=${activityId}, userId=${userId}, orderNo=${first.orderNo}, status=${first.status}`);
  if (first.status !== 'SUCCESS') {
    throw new Error(`expected SUCCESS, got ${JSON.stringify(first)}`);
  }

  console.log('[replay] publishing the same state message 5 times');
  for (let i = 0; i < 5; i++) {
    expectOk(await request(
      `/api/v1/admin/seckill/debug/replay?activityId=${activityId}&skuId=${skuId}`,
      { method: 'POST' }), `replay #${i + 1}`);
  }

  await sleep(3000);
  const after = await waitResult(activityId, 10_000);
  console.log(`[replay] result status=${after.status}, orderNo=${after.orderNo}`);
  if (after.status !== 'SUCCESS' || after.orderNo !== first.orderNo) {
    throw new Error(`duplicate consumption changed result: before=${JSON.stringify(first)}, after=${JSON.stringify(after)}`);
  }

  console.log(`\nMQ DUPLICATE TEST PASSED (activityId=${activityId}, userId=${userId})`);
  console.log(`verify with DB: SELECT COUNT(*) FROM seckill_order WHERE activity_id=${activityId} AND user_id=${userId};`);
}

main().catch((error) => {
  console.error('\nMQ DUPLICATE TEST FAILED');
  console.error(error);
  process.exitCode = 1;
});
