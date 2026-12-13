import test from 'node:test';
import assert from 'node:assert/strict';
import { createXOAuthManager } from './x-oauth.js';

function fakeCollection() {
  const documents = new Map();
  const collection = { documents };
  collection.doc = id => ({
    async get() {
      const value = documents.get(id);
      return { exists: value !== undefined, data: () => value };
    },
    async set(value) { documents.set(id, { ...(documents.get(id) || {}), ...value }); },
    async delete() { documents.delete(id); }
  });
  collection.firestore = {
    async runTransaction(operation) {
      return operation({
        async get(reference) { return reference.get(); },
        delete(reference) { return reference.delete(); }
      });
    }
  };
  collection.where = (field, operator, value) => ({
    async get() {
      if (operator !== '==') throw new Error('Unsupported fake query operator');
      const docs = [...documents.entries()]
        .filter(([, record]) => record?.[field] === value)
        .map(([id, record]) => ({
          id,
          ref: collection.doc(id),
          data: () => record
        }));
      return { docs };
    }
  });
  return collection;
}

const KEY = Buffer.alloc(32, 7).toString('base64');
const CLIENT_ID = 'x-oauth-client-id-123456';

test('X OAuth uses PKCE, persists encrypted refresh credentials and refreshes access tokens', async () => {
  const collection = fakeCollection();
  let now = 1_900_000_000_000;
  const calls = [];
  const manager = createXOAuthManager({
    collection, clientId: CLIENT_ID,
    redirectUri: 'https://shraddha.example.com/api/social/x/oauth/callback',
    encryptionKey: KEY, now: () => now,
    fetchImpl: async (url, options) => {
      calls.push({ url: String(url), body: String(options.body) });
      if (calls.length === 1) return new Response(JSON.stringify({
        access_token: 'x-access-token-initial-abcdefghijklmnopqrstuvwxyz',
        refresh_token: 'x-refresh-token-initial-abcdefghijklmnopqrstuvwxyz',
        expires_in: 60, scope: 'tweet.read tweet.write users.read media.write offline.access'
      }), { status: 200 });
      return new Response(JSON.stringify({
        access_token: 'x-access-token-refreshed-abcdefghijklmnopqrstuvwxyz',
        refresh_token: 'x-refresh-token-rotated-abcdefghijklmnopqrstuvwxyz',
        expires_in: 7200
      }), { status: 200 });
    }
  });
  const start = await manager.start('owner-uid-123');
  const auth = new URL(start.authorizationUrl);
  assert.equal(auth.searchParams.get('code_challenge_method'), 'S256');
  assert.match(auth.searchParams.get('code_challenge'), /^[A-Za-z0-9_-]{43}$/);
  assert.match(auth.searchParams.get('scope'), /media.write/);
  const stateRecord = collection.documents.get(auth.searchParams.get('state'));
  assert.equal(typeof stateRecord.iv, 'string');
  assert.equal(typeof stateRecord.ciphertext, 'string');
  assert.equal(stateRecord.verifier, undefined);
  await manager.complete('authorization-code-12345', auth.searchParams.get('state'));
  assert.equal(collection.documents.has(auth.searchParams.get('state')), false);
  assert.equal((await manager.status('owner-uid-123')).connected, true);
  const stored = collection.documents.get('owner-uid-123');
  assert.equal(stored.version, 1);
  assert.equal(JSON.stringify(stored).includes('x-access-token-initial'), false);
  assert.equal(JSON.stringify(stored).includes('x-refresh-token-initial'), false);
  assert.equal(await manager.accessToken('owner-uid-123'), 'x-access-token-refreshed-abcdefghijklmnopqrstuvwxyz');
  assert.match(calls[1].body, /grant_type=refresh_token/);
  await manager.disconnect('owner-uid-123');
  assert.equal((await manager.status('owner-uid-123')).connected, false);
});

test('X OAuth rejects oversized token responses before parsing', async () => {
  const collection = fakeCollection();
  const manager = createXOAuthManager({
    collection, clientId: CLIENT_ID,
    redirectUri: 'https://shraddha.example.com/api/social/x/oauth/callback',
    encryptionKey: KEY,
    fetchImpl: async () => new Response('x'.repeat(64 * 1024 + 1), { status: 200 })
  });
  const start = await manager.start('owner-uid-123');
  const state = new URL(start.authorizationUrl).searchParams.get('state');
  await assert.rejects(
    () => manager.complete('authorization-code-12345', state),
    /oversized token response/
  );
});

test('disconnect revokes pending X OAuth states before a delayed callback can reconnect', async () => {
  const collection = fakeCollection();
  const manager = createXOAuthManager({
    collection, clientId: CLIENT_ID,
    redirectUri: 'https://shraddha.example.com/api/social/x/oauth/callback',
    encryptionKey: KEY
  });
  const start = await manager.start('owner-uid-123');
  const state = new URL(start.authorizationUrl).searchParams.get('state');
  assert.equal(collection.documents.has(state), true);

  await manager.disconnect('owner-uid-123');

  assert.equal(collection.documents.has(state), false);
  await assert.rejects(
    () => manager.complete('authorization-code-12345', state),
    /expired or was already used/
  );
});

test('X OAuth state is single-use and callback replay is rejected', async () => {
  const manager = createXOAuthManager({
    collection: fakeCollection(), clientId: CLIENT_ID,
    redirectUri: 'https://shraddha.example.com/api/social/x/oauth/callback',
    encryptionKey: KEY, fetchImpl: async () => new Response(JSON.stringify({
      access_token: 'x-access-token-valid-abcdefghijklmnopqrstuvwxyz',
      refresh_token: 'x-refresh-token-valid-abcdefghijklmnopqrstuvwxyz', expires_in: 3600,
      scope: 'tweet.read tweet.write users.read media.write offline.access'
    }), { status: 200 })
  });
  const start = await manager.start('owner-uid-123');
  const state = new URL(start.authorizationUrl).searchParams.get('state');
  await manager.complete('authorization-code-12345', state);
  await assert.rejects(() => manager.complete('authorization-code-12345', state), /expired or was already used/);
});

test('X OAuth refuses tokens without required media.write and tweet.write scopes', async () => {
  const manager = createXOAuthManager({
    collection: fakeCollection(), clientId: CLIENT_ID,
    redirectUri: 'https://shraddha.example.com/api/social/x/oauth/callback',
    encryptionKey: KEY,
    fetchImpl: async () => new Response(JSON.stringify({
      access_token: 'x-access-token-valid-abcdefghijklmnopqrstuvwxyz',
      refresh_token: 'x-refresh-token-valid-abcdefghijklmnopqrstuvwxyz',
      expires_in: 3600,
      scope: 'tweet.read users.read'
    }), { status: 200 })
  });
  const start = await manager.start('owner-uid-123');
  const state = new URL(start.authorizationUrl).searchParams.get('state');
  await assert.rejects(() => manager.complete('authorization-code-12345', state), /media.write/);
});

test('X OAuth rejects insecure callback URLs and invalid encryption keys', async () => {
  await assert.rejects(() => createXOAuthManager({
    collection: fakeCollection(), clientId: CLIENT_ID,
    redirectUri: 'http://shraddha.example.com/callback', encryptionKey: KEY
  }).start('owner'), /public HTTPS/);
  assert.throws(() => createXOAuthManager({
    collection: fakeCollection(), clientId: CLIENT_ID,
    redirectUri: 'https://shraddha.example.com/callback', encryptionKey: 'bad'
  }), /32-byte/);
});


test('X OAuth rejects local, IP-literal, ambiguous-port and hidden-control callback origins', async () => {
  for (const redirectUri of [
    'http://shraddha.example.com/callback',
    'https://localhost/callback',
    'https://127.0.0.1/callback',
    'https://2130706433/callback',
    'https://shraddha.example.com:8443/api/social/x/oauth/callback',
    'https://shraddha.example.com:/api/social/x/oauth/callback',
    'https://shraddha.example.com/callback',
    'https://shraddha.example.com/api/social/x/oauth/callback/extra',
    'https://shraddha.example.com/api/social/x/oauth/%63allback',
    'https://user:pass@shraddha.example.com/callback',
    'https://shraddha.example.com/callback?token=secret',
    'https://shraddha.example.com/callback\u202E'
  ]) {
    const manager = createXOAuthManager({
      collection: fakeCollection(), clientId: CLIENT_ID, redirectUri, encryptionKey: KEY
    });
    await assert.rejects(() => manager.start('owner-uid-123'), /public HTTPS|invalid/);
  }
});

test('X OAuth validates owner document IDs and callback code controls', async () => {
  const collection = fakeCollection();
  const manager = createXOAuthManager({
    collection, clientId: CLIENT_ID,
    redirectUri: 'https://shraddha.example.com/api/social/x/oauth/callback',
    encryptionKey: KEY,
    fetchImpl: async () => new Response(JSON.stringify({
      access_token: 'x-access-token-valid-abcdefghijklmnopqrstuvwxyz',
      refresh_token: 'x-refresh-token-valid-abcdefghijklmnopqrstuvwxyz',
      expires_in: 3600,
      scope: 'tweet.read tweet.write users.read media.write offline.access'
    }), { status: 200 })
  });
  await assert.rejects(() => manager.start('owner/other'), /owner account/);
  const start = await manager.start('owner-uid-123');
  const state = new URL(start.authorizationUrl).searchParams.get('state');
  await assert.rejects(() => manager.complete('bad\u202Ecode', state), /callback parameters/);
});

test('disconnect waits for an in-flight OAuth completion and removes its credentials', async () => {
  const collection = fakeCollection();
  let notifyFetchStarted;
  let releaseResponse;
  const fetchStarted = new Promise(resolve => { notifyFetchStarted = resolve; });
  const responsePromise = new Promise(resolve => { releaseResponse = resolve; });
  const manager = createXOAuthManager({
    collection, clientId: CLIENT_ID,
    redirectUri: 'https://shraddha.example.com/api/social/x/oauth/callback',
    encryptionKey: KEY,
    fetchImpl: async () => {
      notifyFetchStarted();
      return responsePromise;
    }
  });
  const start = await manager.start('owner-uid-123');
  const state = new URL(start.authorizationUrl).searchParams.get('state');
  const completing = manager.complete('authorization-code-12345', state);
  await fetchStarted;

  let disconnected = false;
  const disconnecting = manager.disconnect('owner-uid-123').then(() => { disconnected = true; });
  await Promise.resolve();
  assert.equal(disconnected, false);

  releaseResponse(new Response(JSON.stringify({
    access_token: 'x-access-token-valid-abcdefghijklmnopqrstuvwxyz',
    refresh_token: 'x-refresh-token-valid-abcdefghijklmnopqrstuvwxyz',
    expires_in: 3600,
    scope: 'tweet.read tweet.write users.read media.write offline.access'
  }), { status: 200 }));
  await Promise.all([completing, disconnecting]);

  assert.equal(disconnected, true);
  assert.equal(collection.documents.has('owner-uid-123'), false);
  assert.equal((await manager.status('owner-uid-123')).connected, false);
});

test('concurrent X API calls share one refresh-token rotation', async () => {
  const collection = fakeCollection();
  let now = 1_900_000_000_000;
  let calls = 0;
  const manager = createXOAuthManager({
    collection, clientId: CLIENT_ID,
    redirectUri: 'https://shraddha.example.com/api/social/x/oauth/callback',
    encryptionKey: KEY, now: () => now,
    fetchImpl: async () => {
      calls++;
      if (calls === 1) return new Response(JSON.stringify({
        access_token: 'x-access-token-initial-abcdefghijklmnopqrstuvwxyz',
        refresh_token: 'x-refresh-token-initial-abcdefghijklmnopqrstuvwxyz',
        expires_in: 60,
        scope: 'tweet.read tweet.write users.read media.write offline.access'
      }), { status: 200 });
      await new Promise(resolve => setTimeout(resolve, 20));
      return new Response(JSON.stringify({
        access_token: 'x-access-token-refreshed-abcdefghijklmnopqrstuvwxyz',
        refresh_token: 'x-refresh-token-rotated-abcdefghijklmnopqrstuvwxyz',
        expires_in: 7200
      }), { status: 200 });
    }
  });
  const start = await manager.start('owner-uid-123');
  const state = new URL(start.authorizationUrl).searchParams.get('state');
  await manager.complete('authorization-code-12345', state);
  now += 60_000;
  const results = await Promise.all([
    manager.accessToken('owner-uid-123'),
    manager.accessToken('owner-uid-123'),
    manager.accessToken('owner-uid-123')
  ]);
  assert.deepEqual(results, Array(3).fill('x-access-token-refreshed-abcdefghijklmnopqrstuvwxyz'));
  assert.equal(calls, 2);
});

