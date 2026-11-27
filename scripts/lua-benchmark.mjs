#!/usr/bin/env node
/**
 * 秒杀状态机 Lua 基准压测（方案 A）。
 *
 * 单机：
 *   node scripts/lua-benchmark.mjs --host 127.0.0.1 --port 6379 --concurrency 50 --ops 100000
 * 集群：
 *   node scripts/lua-benchmark.mjs --cluster --concurrency 50 --ops 50000
 */

import Redis from 'ioredis';
import { readFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const __dirname = dirname(fileURLToPath(import.meta.url));

function arg(name, fallback) {
  const index = process.argv.indexOf(`--${name}`);
  return index < 0 ? fallback : process.argv[index + 1];
}

const clusterMode = process.argv.includes('--cluster');
const host = arg('host', '127.0.0.1');
const port = Number(arg('port', '6379'));
const concurrency = Number(arg('concurrency', '50'));
const ops = Number(arg('ops', clusterMode ? '50000' : '100000'));
const activityId = Number(arg('activity', '9001'));
const skuId = Number(arg('sku', '9001'));
const clusterSeeds = arg('cluster-seeds',
  '127.0.0.1:7001,127.0.0.1:7002,127.0.0.1:7003,127.0.0.1:7004,127.0.0.1:7005,127.0.0.1:7006')
  .split(',').map((seed) => {
    const [h, p] = seed.split(':');
    return { host: h, port: Number(p) };
  });

const stockKey = `bench:stock:{${activityId}:${skuId}}`;
const stateKey = `bench:state:{${activityId}:${skuId}}`;
const pendingKey = `bench:pending:{${activityId}:${skuId}}`;

const lua = readFileSync(
  resolve(__dirname, '..', 'mall-seckill-core', 'src', 'main', 'resources', 'lua', 'seckill_state_deduct.lua'),
  'utf8');

function createSingleClient() {
  return new Redis({ host, port, maxRetriesPerRequest: null, enableAutoPipelining: false });
}

function createClusterClient() {
  return new Redis.Cluster(clusterSeeds, {
    scaleReads: 'master',
    redisOptions: { maxRetriesPerRequest: null },
  });
}

async function main() {
  let primary;
  let sha;

  if (clusterMode) {
    primary = createClusterClient();
    await primary.ping();
    sha = await primary.script('LOAD', lua);
    const masters = primary.nodes('master');
    await Promise.all(masters.map((node) => node.script('LOAD', lua)));
  } else {
    primary = createSingleClient();
    await primary.ping();
    sha = await primary.script('LOAD', lua);
  }

  async function resetKeys(stock) {
    await primary.del(stockKey);
    await primary.del(stateKey);
    await primary.del(pendingKey);
    await primary.set(stockKey, String(stock));
  }

  async function runOne(client, index) {
    const userId = String(1_000_000 + index);
    const attempt = `bench-att-${index}`;
    const now = String(Date.now());
    if (clusterMode) {
      // Cluster 下直接 EVAL，由 ioredis 按 key 路由；脚本体每次发送，结果偏保守
      return client.eval(lua, 3, stockKey, stateKey, pendingKey,
        userId, attempt, now, '3600', '1');
    }
    return client.evalsha(sha, 3, stockKey, stateKey, pendingKey,
      userId, attempt, now, '3600', '1');
  }

  await resetKeys(10_000);
  const warmup = Math.min(2000, Math.max(200, Math.floor(ops / 50)));
  for (let i = 0; i < warmup; i++) {
    await runOne(primary, i);
  }

  await resetKeys(ops + 1000);

  const latencies = new Float64Array(ops);
  const chunk = Math.ceil(ops / concurrency);
  let soldOutCount = 0;
  let failures = 0;

  const startedAt = process.hrtime.bigint();

  const workers = Array.from({ length: concurrency }, (_, workerIndex) => {
    const client = primary;
    return (async () => {
      const start = workerIndex * chunk;
      const end = Math.min(ops, start + chunk);
      for (let i = start; i < end; i++) {
        const begin = process.hrtime.bigint();
        try {
          const result = await runOne(client, i);
          if (result === 'SOLD_OUT') {
            soldOutCount++;
          }
        } catch (error) {
          failures++;
          if (failures <= 3) {
            console.error('request failed:', error.message);
          }
        }
        latencies[i] = Number(process.hrtime.bigint() - begin) / 1e6;
      }
    })();
  });

  await Promise.all(workers);
  const elapsedMs = Number(process.hrtime.bigint() - startedAt) / 1e6;
  const sorted = Array.from(latencies).sort((a, b) => a - b);
  const percentile = (p) => sorted[Math.min(sorted.length - 1, Math.floor(sorted.length * p))] ?? 0;
  const average = sorted.reduce((sum, value) => sum + value, 0) / sorted.length;

  console.log('================ Lua benchmark (state machine) ================');
  console.log(`mode         : ${clusterMode ? 'redis-cluster' : 'single-node'}`);
  console.log(`target       : ${clusterMode ? clusterSeeds.map((s) => `${s.host}:${s.port}`).join(',') : `${host}:${port}`}`);
  console.log(`keys         : ${stockKey}, ${stateKey}, ${pendingKey} (tag {${activityId}:${skuId}})${clusterMode ? ', via cluster.eval' : ', via EVALSHA'}`);
  console.log(`ops          : ${ops}`);
  console.log(`concurrency  : ${concurrency}`);
  console.log(`elapsed      : ${elapsedMs.toFixed(0)} ms`);
  console.log(`qps          : ${(ops / (elapsedMs / 1000)).toFixed(0)}`);
  console.log(`latency avg  : ${average.toFixed(3)} ms`);
  console.log(`latency p50  : ${percentile(0.50).toFixed(3)} ms`);
  console.log(`latency p95  : ${percentile(0.95).toFixed(3)} ms`);
  console.log(`latency p99  : ${percentile(0.99).toFixed(3)} ms`);
  console.log(`latency max  : ${sorted[sorted.length - 1].toFixed(3)} ms`);
  console.log(`sold out     : ${soldOutCount}`);
  console.log(`failures     : ${failures}`);
  console.log('===============================================================');

  await primary.del(stockKey);
  await primary.del(stateKey);
  await primary.del(pendingKey);
  await primary.quit();

  if (failures > 0 || soldOutCount > 0) {
    process.exitCode = 1;
  }
}

main().catch((error) => {
  console.error('BENCHMARK FAILED');
  console.error(error);
  process.exitCode = 1;
});
