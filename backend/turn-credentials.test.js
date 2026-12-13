import test from 'node:test';
import assert from 'node:assert/strict';
import { createHmac } from 'node:crypto';
import { buildIceServerResponse, createTurnCredentials } from './turn-credentials.js';

test('TURN credentials use coturn REST HMAC-SHA1 and bounded expiry', () => {
  const result = createTurnCredentials({ secret: 's'.repeat(40), subject: 'device_123', now: 1_700_000_000_000, ttlSeconds: 600, urls: ['turn:turn.example.com:3478?transport=udp'] });
  assert.equal(result.username, '1700000600:device_123');
  assert.equal(result.credential, createHmac('sha1', 's'.repeat(40)).update(result.username).digest('base64'));
  assert.equal(result.expiresAt, 1_700_000_600);
  assert.deepEqual(result.urls, ['turn:turn.example.com:3478?transport=udp']);
});

test('TURN helper rejects weak secrets, invalid subjects, URLs and excessive TTL', () => {
  assert.throws(() => createTurnCredentials({ secret: 'short', subject: 'device_123', urls: ['turn:turn.example.com'] }));
  assert.throws(() => createTurnCredentials({ secret: 's'.repeat(40), subject: '../device', urls: ['turn:turn.example.com'] }));
  assert.throws(() => createTurnCredentials({ secret: 's'.repeat(40), subject: 'device_123', ttlSeconds: 3600, urls: ['turn:turn.example.com'] }));
  assert.throws(() => createTurnCredentials({ secret: 's'.repeat(40), subject: 'device_123', urls: ['https://attacker.example'] }));
});

test('ICE response keeps STUN fallback and reports TURN unavailable when not configured', () => {
  const result = buildIceServerResponse({ turnSecret: '', turnUrls: [], subject: 'device_123' });
  assert.equal(result.relayAvailable, false);
  assert.equal(result.iceServers.length, 1);
  assert.equal(result.iceServers[0].urls[0], 'stun:stun.l.google.com:19302');
});

test('ICE response returns ephemeral credentials when TURN is configured', () => {
  const result = buildIceServerResponse({ turnSecret: 's'.repeat(40), turnUrls: ['turn:turn.example.com:3478'], subject: 'device_123', now: 1_700_000_000_000 });
  assert.equal(result.relayAvailable, true);
  assert.equal(result.iceServers.length, 2);
  assert.equal(result.iceServers[1].username, '1700000600:device_123');
});
