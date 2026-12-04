#!/usr/bin/env node
/**
 * 轮询秒杀结果直到终态（方案 A）。
 *
 * 用法：node scripts/wait-result.mjs <activityId> <skuId> <userId> [baseUrl] [timeoutSeconds]
 */

import { bearer } from './auth.mjs';

const activityId = process.argv[2];
const skuId = process.argv[3];
const userId = process.argv[4];
const baseUrl = process.argv[5] || process.env.BASE_URL || 'http://localhost:8080';
const timeoutSeconds = Number(process.argv[6] || 120);

if (!activityId || !skuId || !userId) {
  console.error('usage: node scripts/wait-result.mjs <activityId> <skuId> <userId> [baseUrl] [timeoutSeconds]');
  process.exit(2);
}

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

async function main() {
  const deadline = Date.now() + timeoutSeconds * 1000;
  let last;
  while (Date.now() < deadline) {
    const response = await fetch(
      `${baseUrl}/api/v1/seckill/orders/result?activityId=${activityId}&skuId=${skuId}`,
      { headers: { Authorization: bearer(userId) } });
    last = await response.json();
    if (last.code !== 0) {
      throw new Error(`result query failed: ${JSON.stringify(last)}`);
    }
    console.log(`status=${last.data.status}, orderNo=${last.data.orderNo}`);
    if (last.data.status !== 'PENDING') {
      if (last.data.status !== 'SUCCESS') {
        throw new Error(`unexpected final status: ${JSON.stringify(last.data)}`);
      }
      console.log('\nWAIT RESULT PASSED');
      return;
    }
    await sleep(1000);
  }
  throw new Error(`result still PENDING after ${timeoutSeconds}s`);
}

main().catch((error) => {
  console.error('\nWAIT RESULT FAILED');
  console.error(error);
  process.exitCode = 1;
});
