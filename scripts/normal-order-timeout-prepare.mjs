#!/usr/bin/env node
/**
 * 普通订单超时关单准备：种子库存、创建待支付订单并输出订单号。
 * 之后把 expire_time 改到过去，等待 job 关单，再查询订单/库存。
 */

import { adminBearer, bearer } from './auth.mjs';

const baseUrl = process.argv[2] || process.env.BASE_URL || 'http://localhost:8080';
const userId = 1;
const skuId = 42000000 + Math.floor(Date.now() / 1000) % 1000000;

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

function expectOk(result, step) {
  if (result.code !== 0) {
    throw new Error(`${step} failed: code=${result.code}, message=${result.message}`);
  }
  return result.data;
}

async function main() {
  expectOk(await request('/api/v1/admin/inventory/stocks', {
    method: 'POST',
    body: { skuId, name: 'TIMEOUT-TEST', price: 19.9, stock: 5 },
  }), 'seed');
  const order = expectOk(await request('/api/v1/orders', {
    method: 'POST',
    body: {
      clientRequestId: `timeout-${Date.now()}`,
      items: [{ skuId, quantity: 2 }],
    },
  }), 'create');
  const stock = expectOk(await request(`/api/v1/admin/inventory/stocks/${skuId}`), 'stock');
  console.log(`ORDER_NO=${order.orderNo}`);
  console.log(`STATUS=${order.status}`);
  console.log(`STOCK=${stock.availableStock}`);
}

main().catch((error) => {
  console.error('PREPARE FAILED');
  console.error(error);
  process.exitCode = 1;
});
