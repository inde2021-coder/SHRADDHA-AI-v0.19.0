import test from 'node:test';
import assert from 'node:assert/strict';
import { generateKeyPairSync, sign } from 'node:crypto';
import { resetFirebaseCertificateCacheForTests, verifyFirebaseIdToken } from '../firebase-id-token.js';

const projectId = 'shraddha-ai-1d3bf';
const now = 1_800_000_000_000;
const { publicKey, privateKey } = generateKeyPairSync('rsa', { modulusLength: 2048 });
const publicPem = publicKey.export({ type: 'spki', format: 'pem' });
const kid = 'shraddha-test-key';

function token(overrides = {}, signingKey = privateKey) {
  const header = Buffer.from(JSON.stringify({ alg: 'RS256', typ: 'JWT', kid })).toString('base64url');
  const payload = Buffer.from(JSON.stringify({
    aud: projectId,
    iss: 'https://securetoken.google.com/' + projectId,
    sub: 'firebase-user-123',
    iat: Math.floor(now / 1000) - 10,
    auth_time: Math.floor(now / 1000) - 20,
    exp: Math.floor(now / 1000) + 3500,
    ...overrides
  })).toString('base64url');
  const input = header + '.' + payload;
  return input + '.' + sign('RSA-SHA256', Buffer.from(input), signingKey).toString('base64url');
}

function fetchImpl() {
  return async () => ({
    ok: true,
    headers: { get: () => 'public, max-age=0' },
    json: async () => ({ [kid]: publicPem })
  });
}

test('verifies a valid Firebase ID token for the configured project', async () => {
  resetFirebaseCertificateCacheForTests();
  const claims = await verifyFirebaseIdToken(token(), { projectId, fetchImpl: fetchImpl(), now });
  assert.equal(claims.sub, 'firebase-user-123');
});

test('rejects a token issued for a different Firebase project', async () => {
  resetFirebaseCertificateCacheForTests();
  await assert.rejects(
    verifyFirebaseIdToken(token({ aud: 'another-project', iss: 'https://securetoken.google.com/another-project' }), {
      projectId, fetchImpl: fetchImpl(), now
    }),
    /different project/
  );
});

test('rejects expired tokens and future-issued tokens', async () => {
  resetFirebaseCertificateCacheForTests();
  await assert.rejects(
    verifyFirebaseIdToken(token({ exp: Math.floor(now / 1000) - 1 }), { projectId, fetchImpl: fetchImpl(), now }),
    /expired or has invalid timestamps/
  );
  resetFirebaseCertificateCacheForTests();
  await assert.rejects(
    verifyFirebaseIdToken(token({ iat: Math.floor(now / 1000) + 120 }), { projectId, fetchImpl: fetchImpl(), now }),
    /expired or has invalid timestamps/
  );
});

test('rejects malformed, unsigned, and invalid-signature tokens', async () => {
  await assert.rejects(verifyFirebaseIdToken('not-a-jwt', { projectId, fetchImpl: fetchImpl(), now }), /malformed/);
  resetFirebaseCertificateCacheForTests();
  const parts = token().split('.');
  parts[2] = Buffer.from('not-a-valid-signature').toString('base64url');
  await assert.rejects(
    verifyFirebaseIdToken(parts.join('.'), { projectId, fetchImpl: fetchImpl(), now }),
    /signature is invalid/
  );
});

test('rejects unknown signing key IDs', async () => {
  resetFirebaseCertificateCacheForTests();
  const original = token().split('.');
  const header = Buffer.from(JSON.stringify({ alg: 'RS256', typ: 'JWT', kid: 'unknown-key' })).toString('base64url');
  const input = header + '.' + original[1];
  const altered = input + '.' + sign('RSA-SHA256', Buffer.from(input), privateKey).toString('base64url');
  await assert.rejects(
    verifyFirebaseIdToken(altered, { projectId, fetchImpl: fetchImpl(), now }),
    /key is not recognized/
  );
});
