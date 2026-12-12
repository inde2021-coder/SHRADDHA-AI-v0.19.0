import { createHmac, randomBytes, scryptSync, timingSafeEqual } from 'node:crypto';

const KEY_LENGTH = 64;
const SESSION_TTL_SECONDS = 12 * 60 * 60;
const SCRYPT = { N: 16384, r: 8, p: 1, maxmem: 64 * 1024 * 1024 };

export function hashLoginPassword(password, salt = randomBytes(16).toString('base64url')) {
  if (typeof password !== 'string' || password.length < 12 || password.length > 256) {
    throw new Error('Password must contain 12-256 characters');
  }
  const derived = scryptSync(password, Buffer.from(salt, 'base64url'), KEY_LENGTH, SCRYPT);
  try { return `scrypt$${salt}$${derived.toString('base64url')}`; }
  finally { derived.fill(0); }
}

export function verifyLoginPassword(password, encodedHash) {
  if (typeof password !== 'string' || password.length > 256 || typeof encodedHash !== 'string') return false;
  const [scheme, salt, expectedText, extra] = encodedHash.split('$');
  if (scheme !== 'scrypt' || !salt || !expectedText || extra !== undefined) return false;
  let expected;
  try { expected = Buffer.from(expectedText, 'base64url'); } catch { return false; }
  if (expected.length !== KEY_LENGTH) return false;
  const actual = scryptSync(password, Buffer.from(salt, 'base64url'), KEY_LENGTH, SCRYPT);
  try { return timingSafeEqual(actual, expected); }
  finally { actual.fill(0); expected.fill(0); }
}

export function issuePasswordSession(username, secret, now = Date.now()) {
  if (typeof secret !== 'string' || secret.length < 32) throw new Error('WEB_SESSION_SECRET must contain at least 32 characters');
  const payload = Buffer.from(JSON.stringify({
    sub: username,
    iat: Math.floor(now / 1000),
    exp: Math.floor(now / 1000) + SESSION_TTL_SECONDS
  })).toString('base64url');
  const signature = createHmac('sha256', secret).update(payload).digest('base64url');
  return { token: `${payload}.${signature}`, expiresIn: SESSION_TTL_SECONDS };
}

export function verifyPasswordSession(token, secret, now = Date.now()) {
  if (typeof token !== 'string' || token.length > 2048 || typeof secret !== 'string' || secret.length < 32) return false;
  const [payload, signature, extra] = token.split('.');
  if (!payload || !signature || extra !== undefined) return false;
  const expected = createHmac('sha256', secret).update(payload).digest();
  let supplied;
  try { supplied = Buffer.from(signature, 'base64url'); } catch { return false; }
  if (supplied.length !== expected.length || !timingSafeEqual(supplied, expected)) return false;
  try {
    const claims = JSON.parse(Buffer.from(payload, 'base64url').toString('utf8'));
    const nowSeconds = Math.floor(now / 1000);
    return typeof claims.sub === 'string' && claims.sub.length > 0 &&
      Number.isInteger(claims.iat) && Number.isInteger(claims.exp) &&
      claims.iat <= nowSeconds + 60 && claims.exp > nowSeconds &&
      claims.exp - claims.iat <= SESSION_TTL_SECONDS;
  } catch { return false; }
}
