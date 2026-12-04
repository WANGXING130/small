import crypto from 'node:crypto';

/**
 * 本地测试用 JWT 签发工具。
 * 真实客户端必须先调用 POST /api/v1/auth/login 获取 token；
 * 这里直接按测试用户签名，方便压测脚本构造任意 userId。
 */
const secret = process.env.JWT_SECRET || 'dev-secret-change-me-please-32-bytes!!';
const ttlSeconds = Number(process.env.JWT_TTL_SECONDS || 3600);

function base64url(value) {
  return Buffer.from(value).toString('base64url');
}

export function tokenFor(userId, role = 'USER') {
  const now = Math.floor(Date.now() / 1000);
  const header = base64url(JSON.stringify({ alg: 'HS256', typ: 'JWT' }));
  const payload = base64url(JSON.stringify({
    sub: String(userId),
    username: role === 'ADMIN' ? 'admin' : `user${userId}`,
    role,
    iat: now,
    exp: now + ttlSeconds,
  }));
  const data = `${header}.${payload}`;
  const signature = crypto.createHmac('sha256', secret).update(data).digest('base64url');
  return `${data}.${signature}`;
}

export function bearer(userId) {
  return `Bearer ${tokenFor(userId, 'USER')}`;
}

export function adminBearer() {
  return `Bearer ${tokenFor(1000, 'ADMIN')}`;
}
