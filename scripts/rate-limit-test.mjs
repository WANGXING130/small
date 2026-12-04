#!/usr/bin/env node
/**
 * 秒杀入口按用户限流验证：同一用户 1 秒内超过 50 次 token 请求，应出现 429。
 *
 * 用法：node scripts/rate-limit-test.mjs [baseUrl]
 */

const baseUrl = process.argv[2] || process.env.BASE_URL || 'http://localhost:8080';

async function login() {
  const response = await fetch(`${baseUrl}/api/v1/auth/login`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ username: 'demo', password: 'demo123' }),
  });
  const json = await response.json();
  if (json.code !== 0) throw new Error(`login failed: ${JSON.stringify(json)}`);
  return json.data.token;
}

async function main() {
  const token = await login();
  console.log('[1/2] firing 120 concurrent token requests');
  const responses = await Promise.all(Array.from({ length: 120 }, () =>
    fetch(`${baseUrl}/api/v1/seckill/token`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Authorization: `Bearer ${token}`,
      },
      body: JSON.stringify({ activityId: 999999, skuId: 1 }),
    })));

  const counts = new Map();
  for (const response of responses) {
    counts.set(response.status, (counts.get(response.status) || 0) + 1);
  }
  console.log('[2/2] status counts:', Object.fromEntries(counts));

  if (!counts.has(429)) {
    throw new Error('expected at least one 429 from rate limiter');
  }
  console.log('\nRATE LIMIT TEST PASSED');
}

main().catch((error) => {
  console.error('\nRATE LIMIT TEST FAILED');
  console.error(error);
  process.exitCode = 1;
});
