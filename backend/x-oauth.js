import { createCipheriv, createDecipheriv, createHash, randomBytes } from 'node:crypto';
import { isIP } from 'node:net';

function fail(statusCode, message) {
  const error = new Error(message);
  error.statusCode = statusCode;
  throw error;
}

function encryptionKey(value) {
  const raw = String(value || '');
  let key;
  if (/^[a-f0-9]{64}$/i.test(raw)) {
    key = Buffer.from(raw, 'hex');
  } else if (/^[A-Za-z0-9+/]{43}=$/.test(raw)) {
    key = Buffer.from(raw, 'base64');
    if (key.toString('base64') !== raw) {
      key.fill(0);
      fail(503, 'X_OAUTH_ENCRYPTION_KEY must be canonical base64 or a 64-character hex key');
    }
  } else {
    fail(503, 'X_OAUTH_ENCRYPTION_KEY must be a 32-byte base64 or 64-character hex key');
  }
  if (key.length !== 32) {
    key.fill(0);
    fail(503, 'X_OAUTH_ENCRYPTION_KEY must decode to exactly 32 bytes');
  }
  return key;
}

function seal(value, key) {
  const clear = Buffer.from(JSON.stringify(value), 'utf8');
  if (clear.length > 16 * 1024) {
    clear.fill(0);
    fail(500, 'X OAuth record exceeds the encrypted storage limit');
  }
  const iv = randomBytes(12);
  try {
    const cipher = createCipheriv('aes-256-gcm', key, iv);
    const ciphertext = Buffer.concat([cipher.update(clear), cipher.final()]);
    return { iv: iv.toString('base64url'), ciphertext: ciphertext.toString('base64url'), tag: cipher.getAuthTag().toString('base64url') };
  } finally {
    clear.fill(0);
    iv.fill(0);
  }
}

const MAX_X_OAUTH_RESPONSE_BYTES = 64 * 1024;

async function readBoundedTokenResponse(response) {
  const declared = Number(response.headers?.get?.('content-length'));
  if (Number.isFinite(declared) && declared > MAX_X_OAUTH_RESPONSE_BYTES) {
    fail(502, 'X OAuth returned an oversized token response');
  }
  if (!response.body?.getReader) {
    fail(502, 'X OAuth returned an unsupported token response stream');
  }
  const reader = response.body.getReader();
  const chunks = [];
  let total = 0;
  try {
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      const bytes = Buffer.from(value);
      if (total + bytes.length > MAX_X_OAUTH_RESPONSE_BYTES) {
        bytes.fill(0);
        await reader.cancel().catch(() => {});
        fail(502, 'X OAuth returned an oversized token response');
      }
      total += bytes.length;
      chunks.push(bytes);
    }
    const raw = Buffer.concat(chunks, total);
    try {
      const value = JSON.parse(raw.toString('utf8') || '{}');
      if (!value || typeof value !== 'object' || Array.isArray(value)) {
        fail(502, 'X OAuth returned an invalid token response');
      }
      return value;
    } catch (error) {
      if (error?.statusCode) throw error;
      fail(502, 'X OAuth returned an invalid token response');
    } finally {
      raw.fill(0);
    }
  } finally {
    reader.releaseLock();
    chunks.forEach(chunk => chunk.fill(0));
  }
}

function validOwnerUid(uid) {
  return typeof uid === 'string' && uid.length > 0 && uid.length <= 128 &&
    !/[\p{Cc}\p{Cf}/\\]/u.test(uid);
}

function validOAuthToken(value) {
  return typeof value === 'string' && value.length >= 20 && value.length <= 4096 &&
    /^[!-~]+$/.test(value);
}

function validOAuthScope(value) {
  return typeof value === 'string' && value.length <= 1024 &&
    /^[A-Za-z0-9:._ -]*$/.test(value);
}

function unseal(record, key) {
  if (!record || typeof record !== 'object' ||
      typeof record.iv !== 'string' || !/^[A-Za-z0-9_-]{16}$/.test(record.iv) ||
      typeof record.tag !== 'string' || !/^[A-Za-z0-9_-]{22}$/.test(record.tag) ||
      typeof record.ciphertext !== 'string' || !/^[A-Za-z0-9_-]{1,22000}$/.test(record.ciphertext)) {
    fail(500, 'Saved X OAuth encrypted record is malformed');
  }
  const iv = Buffer.from(record.iv, 'base64url');
  const ciphertext = Buffer.from(record.ciphertext, 'base64url');
  const tag = Buffer.from(record.tag, 'base64url');
  let clear;
  try {
    if (iv.length !== 12 || tag.length !== 16 || ciphertext.length < 1 ||
        iv.toString('base64url') !== record.iv ||
        tag.toString('base64url') !== record.tag ||
        ciphertext.toString('base64url') !== record.ciphertext) {
      fail(500, 'Saved X OAuth encrypted record is malformed');
    }
    const decipher = createDecipheriv('aes-256-gcm', key, iv);
    decipher.setAuthTag(tag);
    clear = Buffer.concat([decipher.update(ciphertext), decipher.final()]);
    return JSON.parse(clear.toString('utf8'));
  } finally {
    iv.fill(0);
    ciphertext.fill(0);
    tag.fill(0);
    clear?.fill(0);
  }
}

/** Server-side X OAuth 2.0 authorization-code + PKCE manager. Tokens are AES-GCM encrypted at rest. */
export function createXOAuthManager({
  collection, stateCollection = collection, clientId, redirectUri, encryptionKey: keyValue, fetchImpl = fetch,
  now = () => Date.now()
}) {
  const client = String(clientId || '').trim();
  const redirect = String(redirectUri || '').trim();
  const key = encryptionKey(keyValue);
  if (!collection || typeof collection.doc !== 'function' || !collection.firestore ||
      !stateCollection || typeof stateCollection.doc !== 'function' || !stateCollection.firestore) {
    fail(503, 'Durable Firestore OAuth token and state collections are required');
  }

  const refreshes = new Map();
  const completions = new Map();
  const activeStartOperations = new Set();
  const activeCompletionOperations = new Set();
  const disconnecting = new Set();

  function validateConfig() {
    if (client.length < 8 || client.length > 256 || /[\s\p{Cc}\p{Cf}]/u.test(client)) {
      fail(503, 'X_OAUTH_CLIENT_ID is not configured correctly');
    }
    if (!redirect || redirect.length > 2048 || redirect !== redirect.trim() ||
        /[\s\p{Cc}\p{Cf}\\]/u.test(redirect)) fail(503, 'X_OAUTH_REDIRECT_URI is invalid');
    let url;
    try { url = new URL(redirect); } catch { fail(503, 'X_OAUTH_REDIRECT_URI is invalid'); }
    const host = url.hostname.toLowerCase();
    const authority = redirect.match(/^https:\/\/([^/?#]+)/i)?.[1] || '';
    const blockedSuffixes = ['.localhost', '.local', '.internal', '.lan', '.home', '.test', '.invalid', '.example'];
    if (url.protocol !== 'https:' || url.username || url.password || url.hash || url.search ||
        url.pathname !== '/api/social/x/oauth/callback' ||
        (url.port && url.port !== '443') || !host.includes('.') || host.endsWith('.') ||
        host.startsWith('[') || isIP(host) !== 0 ||
        blockedSuffixes.some(suffix => host.endsWith(suffix)) ||
        !(authority.toLowerCase() === host || authority.toLowerCase() === host + ':443')) {
      fail(503, 'X OAuth callback must be a public HTTPS URL without credentials, query, fragment, local host or nonstandard port');
    }
  }

  return {
    async start(uid) {
      validateConfig();
      if (!validOwnerUid(uid)) fail(401, 'A valid owner account is required');
      let releaseStart;
      const operation = new Promise(resolve => { releaseStart = resolve; });
      activeStartOperations.add(operation);
      try {
        if (disconnecting.has(uid)) fail(409, 'X account is being disconnected; restart the connection if needed');
        const state = randomBytes(32).toString('base64url');
        const verifier = randomBytes(48).toString('base64url');
        const challenge = createHash('sha256').update(verifier).digest('base64url');
        const expiresAt = now() + 5 * 60 * 1000;
        await stateCollection.doc(state).set({
          uid,
          expiresAt: new Date(expiresAt),
          ...seal({ verifier }, key)
        });
        if (disconnecting.has(uid)) {
          await stateCollection.doc(state).delete();
          fail(409, 'X account is being disconnected; restart the connection if needed');
        }
        const auth = new URL('https://twitter.com/i/oauth2/authorize');
        auth.searchParams.set('response_type', 'code');
        auth.searchParams.set('client_id', client);
        auth.searchParams.set('redirect_uri', redirect);
        auth.searchParams.set('scope', 'tweet.read tweet.write users.read media.write offline.access');
        auth.searchParams.set('state', state);
        auth.searchParams.set('code_challenge', challenge);
        auth.searchParams.set('code_challenge_method', 'S256');
        return { authorizationUrl: auth.toString(), expiresInSeconds: 300 };
      } finally {
        activeStartOperations.delete(operation);
        releaseStart();
      }
    },

    async complete(code, state) {
      validateConfig();
      let releaseOperation;
      const operation = new Promise(resolve => { releaseOperation = resolve; });
      activeCompletionOperations.add(operation);
      try {
      if (typeof code !== 'string' || code.length < 4 || code.length > 2048 || /[\s\p{Cc}\p{Cf}]/u.test(code) ||
          typeof state !== 'string' || !/^[A-Za-z0-9_-]{32,128}$/.test(state)) fail(400, 'Invalid X OAuth callback parameters');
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
      if (!record || expiresAtMs <= now() || !validOwnerUid(record.uid)) {
        fail(400, 'X OAuth state expired or was already used. Start account connection again.');
      }
      let releaseCompletion;
      const completion = new Promise(resolve => { releaseCompletion = resolve; });
      let ownerCompletions = completions.get(record.uid);
      if (!ownerCompletions) {
        ownerCompletions = new Set();
        completions.set(record.uid, ownerCompletions);
      }
      ownerCompletions.add(completion);
      try {
        if (disconnecting.has(record.uid)) fail(409, 'X account is being disconnected; restart the connection if needed');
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
      const grantedScopes = new Set((validOAuthScope(tokens.scope) ? tokens.scope : '').split(/\s+/).filter(Boolean));
      if (!response.ok || !validOAuthToken(tokens.access_token) || !validOAuthToken(tokens.refresh_token) ||
          !validOAuthScope(tokens.scope) ||
          !['tweet.write', 'media.write'].every(scope => grantedScopes.has(scope))) {
        fail(502, 'X did not return valid offline-access credentials with tweet.write and media.write scopes. Check OAuth app permissions and callback URL.');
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
      } finally {
        const activeCompletions = completions.get(record.uid);
        activeCompletions?.delete(completion);
        if (activeCompletions?.size === 0) completions.delete(record.uid);
        releaseCompletion();
      }
      } finally {
        activeCompletionOperations.delete(operation);
        releaseOperation();
      }
    },

    async accessToken(uid) {
      validateConfig();
      if (!validOwnerUid(uid)) fail(401, 'A valid owner account is required');
      if (disconnecting.has(uid)) fail(409, 'X account is being disconnected');
      const inFlight = refreshes.get(uid);
      if (inFlight) return inFlight;
      const refreshTask = (async () => {
        const snapshot = await collection.doc(uid).get();
        if (!snapshot.exists) fail(409, 'Connect your X account with OAuth before publishing');
        const stored = snapshot.data();
        if (!stored || stored.version !== 1) fail(500, 'Saved X OAuth record has an unsupported version');
        let tokens;
        try { tokens = unseal(stored, key); } catch { fail(500, 'Saved X OAuth credentials could not be decrypted'); }
        if (!validOAuthToken(tokens.accessToken) || !validOAuthToken(tokens.refreshToken) ||
            !Number.isSafeInteger(tokens.expiresAt) || !validOAuthScope(tokens.scope)) {
          fail(500, 'Saved X OAuth credentials are incomplete or malformed');
        }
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
        const nextScope = refreshed.scope === undefined ? tokens.scope : refreshed.scope;
        const refreshedScopes = new Set((validOAuthScope(nextScope) ? nextScope : '').split(/\s+/).filter(Boolean));
        if (!response.ok || !validOAuthToken(refreshed.access_token) ||
            (refreshed.refresh_token !== undefined && !validOAuthToken(refreshed.refresh_token)) ||
            !validOAuthScope(nextScope) ||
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
          scope: nextScope
        };
        await collection.doc(uid).set({ version: 1, ...seal(next, key), updatedAt: now() }, { merge: true });
        return next.accessToken;
      })();
      refreshes.set(uid, refreshTask);
      try {
        return await refreshTask;
      } finally {
        if (refreshes.get(uid) === refreshTask) refreshes.delete(uid);
      }
    },

    async status(uid) {
      if (!validOwnerUid(uid)) fail(401, 'A valid owner account is required');
      if (disconnecting.has(uid)) return { connected: false };
      const snapshot = await collection.doc(uid).get();
      return { connected: Boolean(snapshot.exists && snapshot.data()?.version === 1) };
    },

    async disconnect(uid) {
      if (!validOwnerUid(uid)) fail(401, 'A valid owner account is required');
      disconnecting.add(uid);
      try {
        const inFlightStarts = [...activeStartOperations];
        if (inFlightStarts.length) await Promise.all(inFlightStarts);
        const inFlightCompletions = [...activeCompletionOperations];
        if (inFlightCompletions.length) await Promise.all(inFlightCompletions);
        const pendingCompletions = completions.get(uid);
        if (pendingCompletions?.size) await Promise.all([...pendingCompletions].map(task => task.catch(() => {})));
        const pendingRefresh = refreshes.get(uid);
        if (pendingRefresh) await pendingRefresh.catch(() => {});
        const pendingStates = await stateCollection.where('uid', '==', uid).get();
        for (const stateDocument of pendingStates.docs) {
          await stateDocument.ref.delete();
        }
        await collection.doc(uid).delete();
        return { connected: false };
      } finally {
        disconnecting.delete(uid);
      }
    }
  };
}
