#!/usr/bin/env node
/**
 * 鉴权/角色验证：
 * - 正确登录拿到 token；
 * - 无 token / 错误 token 返回 401；
 * - 用户 token 访问管理端返回 403；
 * - 管理员 token 可访问管理端。
 *
 * 用法：node scripts/auth-test.mjs [baseUrl]
 */

const baseUrl = process.argv[2] || process.env.BASE_URL || 'http://localhost:8080';

async function request(path, { method = 'GET', body, token } = {}) {
  const headers = { 'Content-Type': 'application/json' };
  if (token) headers.Authorization = `Bearer ${token}`;
  const response = await fetch(baseUrl + path, {
    method,
    headers,
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const text = await response.text();
  let json;
  try {
    json = text ? JSON.parse(text) : {};
  } catch {
    json = { raw: text };
  }
  return { httpStatus: response.status, ...json };
}

function assert(condition, message) {
  if (!condition) throw new Error(message);
}

async function main() {
  console.log('[1/6] 用户登录');
  const login = await request('/api/v1/auth/login', {
    method: 'POST',
    body: { username: 'demo', password: 'demo123' },
  });
  assert(login.httpStatus === 200 && login.code === 0, `login failed: ${JSON.stringify(login)}`);
  assert(login.data?.token, 'login response missing token');
  console.log('      userId=%s role=%s', login.data.userId, login.data.role);

  console.log('[2/6] 用户 token 查询当前用户');
  const me = await request('/api/v1/auth/me', { token: login.data.token });
  assert(me.httpStatus === 200 && me.code === 0, `me failed: ${JSON.stringify(me)}`);
  console.log('      username=%s role=%s', me.data.username, me.data.role);

  console.log('[3/6] 无 token 访问订单接口');
  const anonymous = await request('/api/v1/orders/NO-SUCH-ORDER');
  assert(anonymous.httpStatus === 401, `expected 401, got ${anonymous.httpStatus}`);
  console.log('      HTTP 401 OK');

  console.log('[4/6] 非法 token');
  const invalid = await request('/api/v1/orders/NO-SUCH-ORDER', { token: 'not-a-jwt' });
  assert(invalid.httpStatus === 401, `expected 401, got ${invalid.httpStatus}`);

  console.log('[5/6] 用户 token 访问管理端');
  const forbidden = await request('/api/v1/admin/inventory/stocks/2001', { token: login.data.token });
  assert(forbidden.httpStatus === 403, `expected 403, got ${forbidden.httpStatus}`);
  console.log('      HTTP 403 OK');

  console.log('[6/6] 管理员登录并访问管理端');
  const adminLogin = await request('/api/v1/auth/login', {
    method: 'POST',
    body: { username: 'admin', password: 'admin123' },
  });
  assert(adminLogin.httpStatus === 200 && adminLogin.code === 0,
    `admin login failed: ${JSON.stringify(adminLogin)}`);
  assert(adminLogin.data.role === 'ADMIN', 'admin role mismatch');
  const adminCall = await request('/api/v1/admin/inventory/stocks/2001',
    { token: adminLogin.data.token });
  assert(adminCall.httpStatus !== 401 && adminCall.httpStatus !== 403,
    `admin should pass security, got ${adminCall.httpStatus}`);

  console.log('\nAUTH TEST PASSED');
}

main().catch((error) => {
  console.error('\nAUTH TEST FAILED');
  console.error(error);
  process.exitCode = 1;
});
