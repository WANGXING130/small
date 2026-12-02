#!/usr/bin/env node
/**
 * 支付闭环验证（mock 渠道）：
 * - 普通订单创建支付单 -> 签名回调 -> 订单/支付单变 PAID；
 * - 重复回调幂等、错误签名 401、金额不一致 409；
 * - 秒杀订单同样走支付回调；
 *
 * 用法：node scripts/payment-test.mjs [baseUrl]
 * 依赖：service 已启动并应用 V6；seckill.payment.mock-secret 默认 dev-pay-secret。
 */

import crypto from 'node:crypto';

const baseUrl = process.argv[2] || process.env.BASE_URL || 'http://localhost:8080';
const secret = process.env.PAY_SECRET || 'dev-pay-secret';
const userId = 1;
const skuId = 44000000 + Math.floor(Date.now() / 1000) % 1000000;

async function request(path, { method = 'GET', body, headers = {} } = {}) {
  const response = await fetch(baseUrl + path, {
    method,
    headers: {
      'Content-Type': 'application/json',
      'X-User-Id': String(userId),
      ...headers,
    },
    body: body === undefined ? undefined : (typeof body === 'string' ? body : JSON.stringify(body)),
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
    throw new Error(`${step} failed: http=${result.httpStatus}, code=${result.code}, message=${result.message}`);
  }
  return result.data;
}

function sign(body) {
  return crypto.createHmac('sha256', secret).update(body).digest('hex');
}

function localIso(date) {
  const pad = (n) => String(n).padStart(2, '0');
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`
    + `T${pad(date.getHours())}:${pad(date.getMinutes())}:${pad(date.getSeconds())}`;
}

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

async function callback(payNo, amount, status = 'SUCCESS', txnNo = `MOCK-${Date.now()}`) {
  const body = JSON.stringify({
    payNo,
    channelTxnNo: txnNo,
    amount,
    status,
    timestamp: Date.now(),
  });
  const result = await request('/api/v1/payments/callback/mock', {
    method: 'POST',
    body,
    headers: { 'X-Pay-Signature': sign(body) },
  });
  return { ...result, body, txnNo };
}

async function waitSeckillResult(activityId, skuId, timeoutSeconds = 30) {
  const deadline = Date.now() + timeoutSeconds * 1000;
  while (Date.now() < deadline) {
    const result = expectOk(await request(
      `/api/v1/seckill/orders/result?activityId=${activityId}&skuId=${skuId}`), 'result');
    if (result.status !== 'PENDING') {
      if (result.status !== 'SUCCESS') {
        throw new Error(`seckill order not success: ${JSON.stringify(result)}`);
      }
      return result;
    }
    await sleep(500);
  }
  throw new Error('seckill order still pending');
}

async function main() {
  console.log('[setup] skuId=%s', skuId);
  expectOk(await request('/api/v1/admin/inventory/stocks', {
    method: 'POST',
    body: { skuId, name: 'PAYMENT-TEST', price: 19.9, stock: 10 },
  }), 'seed');

  console.log('[1/5] 普通订单支付');
  const order = expectOk(await request('/api/v1/orders', {
    method: 'POST',
    body: { clientRequestId: `pay-${Date.now()}`, items: [{ skuId, quantity: 1 }] },
  }), 'create normal order');
  console.log('      orderNo=', order.orderNo, 'amount=', order.payAmount);

  const payment = expectOk(await request('/api/v1/payments', {
    method: 'POST',
    body: { orderNo: order.orderNo },
  }), 'create payment');
  console.log('      payNo=', payment.payNo, 'status=', payment.status);
  if (payment.status !== 'PENDING') {
    throw new Error(`expected PENDING payment, got ${JSON.stringify(payment)}`);
  }

  const first = await callback(payment.payNo, payment.amount, 'SUCCESS', `MOCK-TXN-${Date.now()}`);
  expectOk(first, 'callback');
  const paidOrder = expectOk(await request(`/api/v1/orders/${order.orderNo}`), 'query order');
  if (paidOrder.status !== 'PAID') {
    throw new Error(`order should be PAID, got ${JSON.stringify(paidOrder)}`);
  }
  const paidPayment = expectOk(await request(`/api/v1/payments/${payment.payNo}`), 'query payment');
  if (paidPayment.status !== 'PAID') {
    throw new Error(`payment should be PAID, got ${JSON.stringify(paidPayment)}`);
  }
  console.log('      order=PAID payment=PAID');

  console.log('[2/5] 重复回调幂等');
  expectOk(await callback(payment.payNo, payment.amount, 'SUCCESS', first.txnNo), 'duplicate callback');
  console.log('      duplicate callback accepted');

  console.log('[3/5] 错误签名');
  {
    const body = JSON.stringify({ payNo: payment.payNo, amount: payment.amount, status: 'SUCCESS', timestamp: Date.now() });
    const result = await request('/api/v1/payments/callback/mock', {
      method: 'POST',
      body,
      headers: { 'X-Pay-Signature': 'deadbeef' },
    });
    if (result.httpStatus !== 401 || result.code !== 1002) {
      throw new Error(`bad signature should be 401/1002, got ${JSON.stringify(result)}`);
    }
    console.log('      bad signature rejected');
  }

  console.log('[4/5] 金额不一致');
  {
    const result = await callback(payment.payNo, Number(payment.amount) + 1, 'SUCCESS');
    if (result.httpStatus !== 409 || result.code !== 4004) {
      throw new Error(`amount mismatch should be 409/4004, got ${JSON.stringify(result)}`);
    }
    console.log('      amount mismatch rejected');
  }

  console.log('[5/5] 秒杀订单支付');
  const now = new Date();
  const activity = expectOk(await request('/api/v1/admin/seckill/activities', {
    method: 'POST',
    body: {
      name: `PAYMENT-SECKILL-${Date.now()}`,
      startTime: localIso(new Date(now.getTime() - 10_000)),
      endTime: localIso(new Date(now.getTime() + 3_600_000)),
      skus: [{ skuId, price: 19.9, stock: 3 }],
    },
  }), 'create activity');
  expectOk(await request(`/api/v1/admin/seckill/activities/${activity.activityId}/preheat`, {
    method: 'POST', body: {},
  }), 'preheat');
  const token = expectOk(await request('/api/v1/seckill/token', {
    method: 'POST', body: { activityId: activity.activityId, skuId },
  }), 'token').token;
  expectOk(await request('/api/v1/seckill/orders', {
    method: 'POST', body: { activityId: activity.activityId, skuId, quantity: 1, token },
  }), 'create seckill order');
  const seckillResult = await waitSeckillResult(activity.activityId, skuId);
  console.log('      seckill orderNo=', seckillResult.orderNo);

  const seckillPayment = expectOk(await request('/api/v1/payments', {
    method: 'POST', body: { orderNo: seckillResult.orderNo },
  }), 'create seckill payment');
  expectOk(await callback(seckillPayment.payNo, seckillPayment.amount, 'SUCCESS'), 'seckill callback');
  const paidResult = expectOk(await request(
    `/api/v1/seckill/orders/result?activityId=${activity.activityId}&skuId=${skuId}`), 'result');
  if (paidResult.status !== 'SUCCESS') {
    throw new Error(`seckill result should stay SUCCESS, got ${JSON.stringify(paidResult)}`);
  }
  console.log('      seckill order paid');

  console.log('\nPAYMENT TEST PASSED');
  console.log(`verify with DB: SELECT pay_no,biz_type,order_no,status FROM pay_order WHERE order_no IN ('${order.orderNo}','${seckillResult.orderNo}');`);
}

main().catch((error) => {
  console.error('\nPAYMENT TEST FAILED');
  console.error(error);
  process.exitCode = 1;
});
