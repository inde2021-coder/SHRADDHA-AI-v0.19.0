import test from 'node:test';
import assert from 'node:assert/strict';
import { hashLoginPassword, verifyLoginPassword, issuePasswordSession, verifyPasswordSession } from './password-auth.js';

test('password hashes verify without storing plaintext', () => {
  const hash = hashLoginPassword('correct-horse-battery-staple', 'dGVzdHNhbHQxMjM0NTY3OA');
  assert.match(hash, /^scrypt\$/);
  assert.equal(verifyLoginPassword('correct-horse-battery-staple', hash), true);
  assert.equal(verifyLoginPassword('wrong-password-value', hash), false);
});
test('password hash rejects malformed and short passwords', () => {
  assert.throws(() => hashLoginPassword('short'));
  assert.equal(verifyLoginPassword('anything', 'plain-text-password'), false);
});
test('password session is signed, bounded and expires', () => {
  const secret = 'x'.repeat(48);
  const issued = issuePasswordSession('admin', secret, 1_800_000_000_000);
  assert.equal(verifyPasswordSession(issued.token, secret, 1_800_000_000_000), true);
  assert.equal(verifyPasswordSession(issued.token, secret, 1_800_000_000_000 + 13 * 60 * 60 * 1000), false);
  assert.equal(verifyPasswordSession(issued.token, 'y'.repeat(48), 1_800_000_000_000), false);
  assert.equal(verifyPasswordSession(issued.token + '.tamper', secret, 1_800_000_000_000), false);
});
