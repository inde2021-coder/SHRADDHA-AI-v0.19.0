import { createCipheriv, createDecipheriv, createHash, randomBytes } from 'node:crypto';

function fail(statusCode, message) {
  const error = new Error(message);
  error.statusCode = statusCode;
  throw error;
}

function encryptionKey(value) {
  const raw = String(value || '');
  const key = /^[a-f0-9]{64}$/i.test(raw) ? Buffer.from(raw, 'hex') : Buffer.from(raw, 'base64');
  if (key.length !== 32) fail(503, 'X_OAUTH_ENCRYPTION_KEY must be a 32-byte base64 or 64-character hex key');
  return key;
}

function seal(value, key) {
  const iv = randomBytes(12);
  const cipher = createCipheriv('aes-256-gcm', key, iv);
  const ciphertext = Buffer.concat([cipher.update(JSON.stringify(value), 'utf8'), cipher.final()]);
  return { iv: iv.toString('base64url'), ciphertext: ciphertext.toString('base64url'), tag: cipher.getAuthTag().toString('base64url') };
}

const MAX_X_OAUTH_RESPONSE_BYTES = 64 * 1024;

async function readBoundedTokenResponse(response) {
  const declared = Number(response.headers?.get?.('content-length'));
  if (Number.isFinite(declared) && declared > MAX_X_OAUTH_RESPONSE_BYTES) {
    fail(502, 'X OAuth returned an oversized token response');
  }
  const chunks = [];
  let total = 0;
  const append = chunk => {
    const bytes = Buffer.from(chunk);
    if (total + bytes.length > MAX_X_OAUTH_RESPONSE_BYTES) {
      fail(502, 'X OAuth returned an oversized token response');
    }
    total += bytes.length;
    chunks.push(bytes);
  };
  if (response.body?.getReader) {
    const reader = response.body.getReader();
    try {
      while (true) {
        const { done, value } = await reader.read();
        if (done) break;
        append(value);
      }
    } catch (error) {
      if (error?.statusCode === 502) await reader.cancel().catch(() => {});
      throw error;
    } finally {
      reader.releaseLock?.();
    }
  } else if (response.body?.[Symbol.asyncIterator]) {
    for await (const chunk of response.body) append(chunk);
  } else if (typeof response.text === 'function') {
    append(Buffer.from(await response.text(), 'utf8'));
  } else {
    fail(502, 'X OAuth returned an unreadable token response');
  }
  try {
    const value = JSON.parse(Buffer.concat(chunks, total).toString('utf8') || '{}');
    if (!value || typeof value !== 'object' || Array.isArray(value)) {
      fail(502, 'X OAuth returned an invalid token response');
    }
    return value;
  } catch (error) {
    if (error?.statusCode) throw error;
    fail(502, 'X OAuth returned an invalid token response');
  }
}

function unseal(record, key) {
  const decipher = createDecipheriv('aes-256-gcm', key, Buffer.from(record.iv, 'base64url'));
  decipher.setAuthTag(Buffer.from(record.tag, 'base64url'));
  const clear = Buffer.concat([decipher.update(Buffer.from(record.ciphertext, 'base64url')), decipher.final()]);
  try { return JSON.parse(clear.toString('utf8')); } finally { clear.fill(0); }
}

/** Server-side X OAuth 2.0 authorization-code + PKCE manager. Tokens are AES-GCM encrypted at rest. */
export function createXOAuthManager({
  collection, stateCollection = collection, clientId, redirectUri, encryptionKey: keyValue, fetchImpl = fetch,
  now = () => Date.now()
}) {
  const client = String(clientId || '').trim();
  const redirect = String(redirectUri || '').trim();
  const key = encryptionKey(keyValue);
  if (!stateCollection || typeof stateCollection.doc !== 'function') {
    fail(503, 'A durable Firestore OAuth state collection is required');
  }

  function validateConfig() {
    if (client.length < 8 || client.length > 256) fail(503, 'X_OAUTH_CLIENT_ID is not configured');
    let url;
    try { url = new URL(redirect); } catch { fail(503, 'X_OAUTH_REDIRECT_URI is invalid'); }
    if (url.protocol !== 'https:' || url.username || url.password || url.hash) fail(503, 'X OAuth callback must be a public HTTPS URL');
  }

  return {
    async start(uid) {
      validateConfig();
      if (typeof uid !== 'string' || !uid || uid.length > 128) fail(401, 'A valid owner account is required');
      const state = randomBytes(32).toString('base64url');
      const verifier = randomBytes(48).toString('base64url');
      const challenge = createHash('sha256').update(verifier).digest('base64url');
      const expiresAt = now() + 5 * 60 * 1000;
      await stateCollection.doc(state).set({
        uid,
        expiresAt: new Date(expiresAt),
        ...seal({ verifier }, key)
      });
      const auth = new URL('https://twitter.com/i/oauth2/authorize');
      auth.searchParams.set('response_type', 'code');
      auth.searchParams.set('client_id', client);
      auth.searchParams.set('redirect_uri', redirect);
      auth.searchParams.set('scope', 'tweet.read tweet.write users.read media.write offline.access');
      auth.searchParams.set('state', state);
      auth.searchParams.set('code_challenge', challenge);
      auth.searchParams.set('code_challenge_method', 'S256');
      return { authorizationUrl: auth.toString(), expiresInSeconds: 300 };
    },

    async complete(code, state) {
      validateConfig();
      if (typeof code !== 'string' || code.length < 4 || code.length > 2048 ||
          typeof state !== 'string' || state.length < 32 || state.length > 128) fail(400, 'Invalid X OAuth callback parameters');
      const stateRef = stateCollection.doc(state);
      const record = await stateCollection.firestore.runTransaction(async tx => {
        const snapshot = await tx.get(stateRef);
        if (!snapshot.exists) return null;
        const stateRecord = snapshot.data();
        tx.delete(stateRef);
        return stateRecord;
      });
      const expiresAtMs = record?.expiresAt instanceof Date
        ? record.expiresAt.getTime()
        : (typeof record?.expiresAt?.toMillis === 'function' ? record.expiresAt.toMillis() : 0);
      if (!record || expiresAtMs <= now()) {
        fail(400, 'X OAuth state expired or was already used. Start account connection again.');
      }
      let verifierRecord;
      try { verifierRecord = unseal(record, key); } catch { fail(400, 'X OAuth state could not be verified. Start account connection again.'); }
      if (typeof verifierRecord.verifier !== 'string' || verifierRecord.verifier.length < 43) {
        fail(400, 'X OAuth state is invalid. Start account connection again.');
      }
      const body = new URLSearchParams({
        grant_type: 'authorization_code', code, redirect_uri: redirect,
        code_verifier: verifierRecord.verifier, client_id: client
      });
      let response;
      try {
        response = await fetchImpl('https://api.x.com/2/oauth2/token', {
          method: 'POST', redirect: 'error',
          headers: { 'content-type': 'application/x-www-form-urlencoded' },
          body, signal: AbortSignal.timeout(20000)
        });
      } catch { fail(502, 'X OAuth token exchange could not be reached'); }
      const tokens = await readBoundedTokenResponse(response);
      const grantedScopes = new Set(String(tokens.scope || '').split(/\s+/).filter(Boolean));
      if (!response.ok || typeof tokens.access_token !== 'string' || tokens.access_token.length < 20 || tokens.access_token.length > 4096 ||
          typeof tokens.refresh_token !== 'string' || tokens.refresh_token.length < 20 || tokens.refresh_token.length > 4096 ||
          !['tweet.write', 'media.write'].every(scope => grantedScopes.has(scope))) {
        fail(502, tokens.error_description || 'X did not return valid offline-access credentials with tweet.write and media.write scopes. Check OAuth app permissions and callback URL.');
      }
      const expiresIn = Number(tokens.expires_in);
      if (!Number.isFinite(expiresIn) || expiresIn < 60 || expiresIn > 365 * 24 * 60 * 60) fail(502, 'X returned an invalid access-token lifetime');
      const encrypted = seal({
        accessToken: tokens.access_token, refreshToken: tokens.refresh_token,
        expiresAt: now() + expiresIn * 1000, scope: String(tokens.scope || '')
      }, key);
      await collection.doc(record.uid).set({
        version: 1, ...encrypted, updatedAt: now()
      }, { merge: true });
      return { uid: record.uid, connected: true };
    },

    async accessToken(uid) {
      validateConfig();
      if (!uid) fail(401, 'A valid owner account is required');
      const snapshot = await collection.doc(uid).get();
      if (!snapshot.exists) fail(409, 'Connect your X account with OAuth before publishing');
      const stored = snapshot.data();
      if (!stored || stored.version !== 1) fail(500, 'Saved X OAuth record has an unsupported version');
      let tokens;
      try { tokens = unseal(stored, key); } catch { fail(500, 'Saved X OAuth credentials could not be decrypted'); }
      if (typeof tokens.accessToken !== 'string' || typeof tokens.refreshToken !== 'string') fail(500, 'Saved X OAuth credentials are incomplete');
      if (tokens.expiresAt > now() + 60_000) return tokens.accessToken;
      let response;
      try {
        response = await fetchImpl('https://api.x.com/2/oauth2/token', {
          method: 'POST', redirect: 'error',
          headers: { 'content-type': 'application/x-www-form-urlencoded' },
          body: new URLSearchParams({ grant_type: 'refresh_token', refresh_token: tokens.refreshToken, client_id: client }),
          signal: AbortSignal.timeout(20000)
        });
      } catch { fail(502, 'X OAuth refresh could not be reached'); }
      const refreshed = await readBoundedTokenResponse(response);
      const refreshedScopes = new Set(String(refreshed.scope || tokens.scope || '').split(/\s+/).filter(Boolean));
      if (!response.ok || typeof refreshed.access_token !== 'string' ||
          refreshed.access_token.length < 20 || refreshed.access_token.length > 4096 ||
          (refreshed.refresh_token !== undefined &&
            (typeof refreshed.refresh_token !== 'string' || refreshed.refresh_token.length < 20 || refreshed.refresh_token.length > 4096)) ||
          !['tweet.write', 'media.write'].every(scope => refreshedScopes.has(scope))) {
        fail(401, 'X OAuth session expired or required tweet.write/media.write permissions are missing. Reconnect your X account.');
      }
      const expiresIn = Number(refreshed.expires_in);
      if (!Number.isFinite(expiresIn) || expiresIn < 60 || expiresIn > 365 * 24 * 60 * 60) {
        fail(502, 'X returned an invalid refreshed token lifetime');
      }
      const next = {
        accessToken: refreshed.access_token,
        refreshToken: typeof refreshed.refresh_token === 'string' ? refreshed.refresh_token : tokens.refreshToken,
        expiresAt: now() + expiresIn * 1000,
        scope: String(refreshed.scope || tokens.scope || '')
      };
      await collection.doc(uid).set({ version: 1, ...seal(next, key), updatedAt: now() }, { merge: true });
      return next.accessToken;
    },

    async status(uid) {
      const snapshot = await collection.doc(uid).get();
      return { connected: Boolean(snapshot.exists && snapshot.data()?.version === 1) };
    },

    async disconnect(uid) {
      await collection.doc(uid).delete();
      return { connected: false };
    }
  };
}
