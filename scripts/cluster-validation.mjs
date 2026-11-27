#!/usr/bin/env node
/**
 * Redis Cluster 多 key Lua 同槽验证（方案 A）。
 *
 * 前置：
 *   docker compose --profile cluster up -d --wait redis-cluster
 * 运行：
 *   node scripts/cluster-validation.mjs
 */

import Redis from 'ioredis';
import { readFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const __dirname = dirname(fileURLToPath(import.meta.url));
const seeds = '127.0.0.1:7001,127.0.0.1:7002,127.0.0.1:7003,127.0.0.1:7004,127.0.0.1:7005,127.0.0.1:7006'
  .split(',').map((seed) => {
    const [host, port] = seed.split(':');
    return { host, port: Number(port) };
  });

const lua = readFileSync(
  resolve(__dirname, '..', 'mall-seckill-core', 'src', 'main', 'resources', 'lua', 'seckill_state_deduct.lua'),
  'utf8');

const activityId = 9101;
const skuId = 9101;
const stockKey = `seckill:stock:{${activityId}:${skuId}}`;
const stateKey = `seckill:state:{${activityId}:${skuId}}`;
const pendingKey = `seckill:pending:{${activityId}:${skuId}}`;
const wrongTagKey = `seckill:pending:{${activityId}:${skuId + 1}}`;

const cluster = new Redis.Cluster(seeds, {
  scaleReads: 'master',
  redisOptions: { maxRetriesPerRequest: null },
});

function assert(condition, message) {
  if (!condition) {
    throw new Error(`ASSERTION FAILED: ${message}`);
  }
}

async function main() {
  await cluster.ping();
  const info = await cluster.nodes('master')[0].call('CLUSTER', 'INFO');
  const state = /cluster_state:(\w+)/.exec(info)?.[1];
  const knownNodes = /cluster_known_nodes:(\d+)/.exec(info)?.[1];
  console.log(`cluster state : ${state}`);
  console.log(`known nodes   : ${knownNodes}`);
  console.log(`masters       : ${cluster.nodes('master').length}`);
  console.log(`replicas      : ${cluster.nodes('slave').length}`);
  assert(state === 'ok', 'cluster_state should be ok');
  assert(cluster.nodes('master').length >= 3, 'cluster should have at least 3 masters');

  const slotNode = cluster.nodes('master')[0];
  const stockSlot = await slotNode.call('CLUSTER', 'KEYSLOT', stockKey);
  const stateSlot = await slotNode.call('CLUSTER', 'KEYSLOT', stateKey);
  const pendingSlot = await slotNode.call('CLUSTER', 'KEYSLOT', pendingKey);
  const wrongSlot = await slotNode.call('CLUSTER', 'KEYSLOT', wrongTagKey);

  console.log(`slot stock    : ${stockSlot}`);
  console.log(`slot state    : ${stateSlot}`);
  console.log(`slot pending  : ${pendingSlot}`);
  console.log(`slot wrong    : ${wrongSlot}`);
  assert(stockSlot === stateSlot && stateSlot === pendingSlot,
    'stock/state/pending must share the same slot');
  assert(stockSlot !== wrongSlot, 'different hash tag should map to a different slot');

  await cluster.del(stockKey);
  await cluster.del(stateKey);
  await cluster.del(pendingKey);
  await cluster.set(stockKey, '10');

  const attempt = `cluster-att-${Date.now()}`;
  const result = await cluster.eval(lua, 3, stockKey, stateKey, pendingKey,
    '7001', attempt, String(Date.now()), '3600', '1');
  console.log(`deduct result : ${result}`);
  assert(result === `PENDING:${attempt}`, 'expected PENDING state');

  const remaining = await cluster.get(stockKey);
  const stateValue = await cluster.hget(stateKey, '7001');
  const pendingCount = await cluster.zcard(pendingKey);
  console.log(`redis stock   : ${remaining}`);
  console.log(`state value   : ${stateValue}`);
  console.log(`pending count : ${pendingCount}`);
  assert(remaining === '9', 'redis stock should be 9');
  assert(stateValue === `PENDING:${attempt}`, 'state should be PENDING');
  assert(pendingCount === 1, 'pending record should exist');

  let crossSlotError = null;
  try {
    await cluster.eval(lua, 3, stockKey, stateKey, wrongTagKey,
      '7001', 'cross-slot', String(Date.now()), '3600', '1');
  } catch (error) {
    crossSlotError = error;
  }
  console.log(`cross-slot    : ${crossSlotError ? crossSlotError.message.split('\n')[0] : 'NO ERROR (unexpected)'}`);
  assert(crossSlotError !== null, 'cross-slot script must fail');
  assert(/CROSSSLOT/i.test(crossSlotError.message), 'error should mention CROSSSLOT');

  await cluster.del(stockKey);
  await cluster.del(stateKey);
  await cluster.del(pendingKey);
  await cluster.del(wrongTagKey);

  console.log('\nCLUSTER VALIDATION PASSED');
}

main()
  .catch((error) => {
    console.error('\nCLUSTER VALIDATION FAILED');
    console.error(error);
    process.exitCode = 1;
  })
  .finally(async () => {
    await cluster.quit();
  });
