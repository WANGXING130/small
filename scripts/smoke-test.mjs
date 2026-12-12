#!/usr/bin/env node
/**
 * 秒杀链路冒烟脚本（方案 A：无 requestId，幂等键 = activityId + skuId + userId）。
 *
 * 前置：service 已启动；RocketMQ 模式需 consumer 已启动；无 MQ 模式只需 service。
 * 用法：node scripts/smoke-test.mjs [baseUrl]
 */

import { adminBearer, bearer } from './auth.mjs';

const baseUrl = process.argv[2] || process.env.BASE_URL || 'http://localhost:8080';
const userId = Number(process.env.USER_ID || '1');

async function request(path, { method = 'GET', body, headers = {} } = {}) {
  const authorization = path.startsWith('/api/v1/admin/') ? adminBearer() : bearer(userId);
  const response = await fetch(baseUrl + path, {
    method,
    headers: {
      'Content-Type': 'application/json',
      Authorization: authorization,
      ...headers,
    },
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

async function waitForResult(activityId, skuId, timeoutMs = 30000) {
  const deadline = Date.now() + timeoutMs;
  let last;
  while (Date.now() < deadline) {
    last = expectOk(await request(
      `/api/v1/seckill/orders/result?activityId=${activityId}&skuId=${skuId}`), 'result');
    if (last.status === 'SUCCESS' || last.status === 'FAILED' || last.status === 'CANCELLED') {
      return last;
    }
    await sleep(500);
  }
  throw new Error(`result not settled within ${timeoutMs}ms, last=${JSON.stringify(last)}`);
}

async function main() {
  console.log(`[1/5] demo-setup @ ${baseUrl}`);
  const setup = expectOk(await request('/api/v1/admin/seckill/demo-setup',
    { method: 'POST', body: {} }), 'demo-setup');
  console.log('      activityId=%s skuId=%s stock=%s', setup.activityId, setup.skuId, setup.stock);

  console.log('[2/5] fetch token');
  const token = expectOk(await request('/api/v1/seckill/token', {
    method: 'POST',
    body: { activityId: setup.activityId, skuId: setup.skuId },
  }), 'token');

  console.log('[3/5] create seckill order (no requestId)');
  const created = expectOk(await request('/api/v1/seckill/orders', {
    method: 'POST',
    body: { activityId: setup.activityId, skuId: setup.skuId, quantity: 1, token: token.token },
  }), 'create order');
  console.log('      response status=%s', created.status);
  if (created.status !== 'PENDING' && created.status !== 'SUCCESS') {
    throw new Error(`unexpected create status: ${JSON.stringify(created)}`);
  }

  console.log('[4/5] poll result');
  const result = await waitForResult(setup.activityId, setup.skuId);
  console.log('      result=%s orderNo=%s', result.status, result.orderNo);
  if (result.status !== 'SUCCESS') {
    throw new Error(`expected SUCCESS but got ${JSON.stringify(result)}`);
  }

  console.log('[5/5] duplicate purchase (identical request, same user + sku)');
  const duplicate = await request('/api/v1/seckill/orders', {
    method: 'POST',
    body: { activityId: setup.activityId, skuId: setup.skuId, quantity: 1, token: token.token },
  });
  console.log('      duplicate status=%s orderNo=%s', duplicate.data?.status, duplicate.data?.orderNo);
  if (duplicate.code !== 0 || duplicate.data.status !== 'SUCCESS'
      || duplicate.data.orderNo !== result.orderNo) {
    throw new Error(`duplicate request should be idempotent: ${JSON.stringify(duplicate)}`);
  }

  console.log('\nSMOKE TEST PASSED');
}

main().catch((error) => {
  console.error('\nSMOKE TEST FAILED');
  console.error(error);
  process.exitCode = 1;
});
