import test from 'node:test';
import assert from 'node:assert/strict';
import { createSocialScheduler } from './social-scheduler.js';

class FakeDb {
  constructor() { this.records = new Map(); this.collectionRef = new FakeCollection(this); }
  collection() { return this.collectionRef; }
  async runTransaction(fn) {
    return fn({
      get: async ref => {
        const value = this.records.get(ref.id);
        return { exists: Boolean(value), data: () => value ? structuredClone(value) : undefined };
      },
      create: (ref, value) => {
        if (this.records.has(ref.id)) throw new Error('already exists');
        this.records.set(ref.id, structuredClone(value));
      },
      update: (ref, patch) => {
        const value = this.records.get(ref.id);
        if (!value) throw new Error('missing');
        this.records.set(ref.id, { ...value, ...structuredClone(patch) });
      }
    });
  }
}
class FakeCollection {
  constructor(db) { this.firestore = db; }
  doc(id) { return { id }; }
  where(field, op, value) { return new FakeQuery(this.firestore, [{ field, op, value }]); }
}
class FakeQuery {
  constructor(db, filters, max = 100) { this.db = db; this.filters = filters; this.max = max; }
  where(field, op, value) { return new FakeQuery(this.db, [...this.filters, { field, op, value }], this.max); }
  orderBy() { return this; }
  limit(max) { return new FakeQuery(this.db, this.filters, max); }
  async get() {
    const matches = [...this.db.records.entries()].filter(([, row]) => this.filters.every(f =>
      f.op === '==' ? row[f.field] === f.value : f.op === '<=' ? row[f.field] <= f.value : false
    )).slice(0, this.max);
    return { size: matches.length, docs: matches.map(([id, data]) => ({ id, data: () => structuredClone(data) })) };
  }
}
const valid = (scheduledAt, key = 'schedule_key_123456789') => ({
  platform: 'telegram', text: 'Approved announcement', preview: 'Approved announcement',
  confirmed: true, idempotencyKey: key, scheduledAt
});
const validInstagram = (scheduledAt, key = 'instagram_key_123456789') => ({
  platform: 'instagram', text: 'Approved Reel caption', preview: 'Approved Reel caption',
  confirmed: true, idempotencyKey: key, scheduledAt, mediaKind: 'reel', mediaUrl: 'https://cdn.example.com/reel.mp4'
});

test('Firestore queue is idempotent and scoped to the authenticated user', async () => {
  let now = Date.parse('2026-11-23T06:00:00.000Z');
  const db = new FakeDb();
  const scheduler = createSocialScheduler({ collection: db.collection(), publish: async () => ({ ok: true }), now: () => now });
  const first = await scheduler.schedule('firebaseUser123', valid('2026-11-23T07:00:00.000Z'));
  const again = await scheduler.schedule('firebaseUser123', valid('2026-11-23T07:00:00.000Z'));
  assert.equal(first.idempotent, false);
  assert.equal(again.idempotent, true);
  await assert.rejects(() => scheduler.schedule('firebaseUser123', { ...valid('2026-11-23T07:00:00.000Z'), text: 'Different post', preview: 'Different post' }), /different scheduled post/);
});

test('only pending jobs can be cancelled and due jobs publish once', async () => {
  let now = Date.parse('2026-11-23T06:00:00.000Z');
  const db = new FakeDb();
  let calls = 0;
  const scheduler = createSocialScheduler({ collection: db.collection(), publish: async () => { calls++; return { ok: true, confirmedPreview: true, platform: 'telegram', messageId: 123 }; }, now: () => now });
  const scheduled = await scheduler.schedule('firebaseUser123', valid('2026-11-23T07:00:00.000Z'));
  await scheduler.cancel('firebaseUser123', scheduled.id);
  await assert.rejects(() => scheduler.cancel('firebaseUser123', scheduled.id), /Only pending/);

  const second = await scheduler.schedule('firebaseUser123', valid('2026-11-23T08:00:00.000Z', 'schedule_key_987654321'));
  now = Date.parse('2026-11-23T08:01:00.000Z');
  const result = await scheduler.dispatchDue(10);
  assert.equal(result.published, 1);
  assert.equal(calls, 1);
  assert.equal((await scheduler.dispatchDue(10)).published, 0);
  assert.equal(db.records.get(second.id).status, 'published');
});

test('scheduled history bounds and normalizes legacy persisted records', async () => {
  const db = new FakeDb();
  db.records.set('firebaseUser123_legacy_key_123456', {
    uid: 'firebaseUser123', platform: 'telegram', text: 'x'.repeat(6000),
    mediaKind: 'image', mediaUrl: 'https://cdn.example.com/' + 'x'.repeat(3000),
    status: 'unexpected-corrupt-status', lastError: 'y'.repeat(1000),
    result: { ok: true, accessToken: 'never-return-this' }
  });
  const scheduler = createSocialScheduler({ collection: db.collection(), publish: async () => ({ ok: true }) });
  const [row] = await scheduler.list('firebaseUser123');
  assert.equal(row.text, '');
  assert.equal(row.mediaUrl, null);
  assert.equal(row.status, 'needs_review');
  assert.equal(row.result, null);
  assert.equal(row.lastError, 'The provider outcome is unknown. Verify the provider account before any manual retry.');
});

test('scheduled publish receipts persist only bounded provider identifiers', async () => {
  let now = Date.parse('2026-11-23T06:00:00.000Z');
  const db = new FakeDb();
  const scheduler = createSocialScheduler({
    collection: db.collection(),
    publish: async () => ({
      ok: true, confirmedPreview: true, platform: 'telegram', messageId: 123,
      postId: 'provider-post-123', accessToken: 'must-not-persist',
      debug: 'x'.repeat(5000), url: 'https://provider.example/post/123'
    }),
    now: () => now
  });
  const item = await scheduler.schedule('firebaseUser123', valid('2026-11-23T07:00:00.000Z'));
  now = Date.parse('2026-11-23T07:01:00.000Z');
  assert.equal((await scheduler.dispatchDue()).published, 1);
  const receipt = db.records.get(item.id).result;
  assert.equal(receipt.ok, true);
  assert.equal(receipt.platform, 'telegram');
  assert.equal(receipt.postId, 'provider-post-123');
  assert.equal(receipt.url, 'https://provider.example/post/123');
  assert.equal(receipt.accessToken, undefined);
  assert.equal(receipt.debug, undefined);
  assert.equal(receipt.messageId, '123');
});

test('Instagram media schedule persists and dispatches its approved media metadata', async () => {
  let now = Date.parse('2026-11-23T06:00:00.000Z');
  const db = new FakeDb();
  let sent;
  const scheduler = createSocialScheduler({ collection: db.collection(), publish: async body => { sent = body; return { ok: true, confirmedPreview: true, postId: 'ig-post-1' }; }, now: () => now });
  const item = await scheduler.schedule('firebaseUser123', validInstagram('2026-11-23T07:00:00.000Z'));
  const saved = db.records.get(item.id);
  assert.equal(saved.mediaKind, 'reel');
  assert.equal(saved.mediaUrl, 'https://cdn.example.com/reel.mp4');
  now = Date.parse('2026-11-23T07:01:00.000Z');
  assert.equal((await scheduler.dispatchDue()).published, 1);
  assert.equal(sent.mediaKind, 'reel');
  assert.equal(sent.mediaUrl, 'https://cdn.example.com/reel.mp4');
});

test('Facebook media schedule persists and dispatches its approved media metadata', async () => {
  let now = Date.parse('2026-11-23T06:00:00.000Z');
  const db = new FakeDb();
  let sent;
  const scheduler = createSocialScheduler({ collection: db.collection(), publish: async body => { sent = body; return { ok: true, confirmedPreview: true, postId: 'fb-post-1' }; }, now: () => now });
  const item = await scheduler.schedule('firebaseUser123', { platform: 'facebook', text: 'Page photo', preview: 'Page photo', confirmed: true, idempotencyKey: 'facebook_key_123456', scheduledAt: '2026-11-23T07:00:00.000Z', mediaKind: 'image', mediaUrl: 'https://cdn.example.com/photo.jpg' });
  now = Date.parse('2026-11-23T07:01:00.000Z');
  assert.equal((await scheduler.dispatchDue()).published, 1);
  assert.equal(sent.mediaKind, 'image');
  assert.equal(sent.mediaUrl, 'https://cdn.example.com/photo.jpg');
  assert.equal(db.records.get(item.id).status, 'published');
});

test('provider failures are terminal and are not blindly replayed', async () => {
  let now = Date.parse('2026-11-23T06:00:00.000Z');
  const db = new FakeDb();
  let calls = 0;
  const scheduler = createSocialScheduler({ collection: db.collection(), publish: async () => { calls++; throw new Error('network outcome ambiguous'); }, now: () => now });
  const scheduled = await scheduler.schedule('firebaseUser123', valid('2026-11-23T07:00:00.000Z'));
  now = Date.parse('2026-11-23T07:01:00.000Z');
  assert.equal((await scheduler.dispatchDue(10)).failed, 1);
  assert.equal((await scheduler.dispatchDue(10)).scanned, 0);
  assert.equal(calls, 1);
  assert.equal(db.records.get(scheduled.id).status, 'failed');
});

test('stale dispatch claims move to manual review and are never blindly replayed', async () => {
  let now = Date.parse('2026-11-23T06:00:00.000Z');
  const db = new FakeDb();
  let calls = 0;
  const scheduler = createSocialScheduler({
    collection: db.collection(),
    publish: async () => { calls++; return { ok: true, confirmedPreview: true }; },
    now: () => now
  });
  const scheduled = await scheduler.schedule('firebaseUser123', valid('2026-11-23T07:00:00.000Z'));
  now = Date.parse('2026-11-23T09:00:00.000Z');
  const row = db.records.get(scheduled.id);
  db.records.set(scheduled.id, {
    ...row, status: 'dispatching', claimToken: 'interrupted-worker',
    dispatchStartedAtMs: now - 6 * 60 * 1000
  });
  const result = await scheduler.dispatchDue(10);
  assert.equal(result.needsReview, 1);
  assert.equal(result.scanned, 0);
  assert.equal(calls, 0);
  assert.equal(db.records.get(scheduled.id).status, 'needs_review');
  assert.match(db.records.get(scheduled.id).lastError, /Verify the provider account/);
  assert.equal((await scheduler.dispatchDue(10)).needsReview, 0);
});


test('dispatches with missing or malformed lease timestamps require manual review', async () => {
  let now = Date.parse('2026-11-23T06:00:00.000Z');
  const db = new FakeDb();
  let calls = 0;
  const scheduler = createSocialScheduler({
    collection: db.collection(),
    publish: async () => { calls++; return { ok: true, confirmedPreview: true, postId: 'must-not-publish' }; },
    now: () => now
  });
  const missing = await scheduler.schedule('firebaseUser123', valid('2026-11-23T07:00:00.000Z', 'missing_lease_key_123456'));
  const malformed = await scheduler.schedule('firebaseUser123', valid('2026-11-23T07:00:00.000Z', 'malformed_lease_key_1234'));
  now = Date.parse('2026-11-23T09:00:00.000Z');
  const first = db.records.get(missing.id);
  delete first.dispatchStartedAtMs;
  db.records.set(missing.id, { ...first, status: 'dispatching', claimToken: 'missing-time' });
  const second = db.records.get(malformed.id);
  db.records.set(malformed.id, { ...second, status: 'dispatching', claimToken: 'bad-time', dispatchStartedAtMs: 'not-a-timestamp' });

  const result = await scheduler.dispatchDue(10);
  assert.equal(result.needsReview, 2);
  assert.equal(result.scanned, 0);
  assert.equal(calls, 0);
  assert.equal(db.records.get(missing.id).status, 'needs_review');
  assert.equal(db.records.get(malformed.id).status, 'needs_review');
});

test('scheduled history rejects hidden Unicode controls in persisted content and receipts', async () => {
  const db = new FakeDb();
  db.records.set('firebaseUser123_legacy_hidden_123456', {
    uid: 'firebaseUser123',
    platform: 'telegram',
    text: 'unsafe\u202Etext',
    status: 'published',
    scheduledAt: new Date('2026-11-23T07:00:00.000Z'),
    result: {
      ok: true,
      postId: 'safe-post-id',
      url: 'https://provider.example.com/post/\u202Ehidden',
      accessToken: 'never-return-this'
    },
    lastError: 'hidden\u202Eerror'
  });
  const scheduler = createSocialScheduler({ collection: db.collection(), publish: async () => ({ ok: true }) });
  const [row] = await scheduler.list('firebaseUser123');
  assert.equal(row.text, '');
  assert.equal(row.result.postId, 'safe-post-id');
  assert.equal(row.result.url, undefined);
  assert.equal(row.result.accessToken, undefined);
  assert.equal(row.lastError, null);
});


test('scheduled history hides unsupported media types and unsafe persisted media URLs', async () => {
  const db = new FakeDb();
  db.records.set('firebaseUser123_legacy_media_123456', {
    uid: 'firebaseUser123',
    platform: 'telegram',
    text: 'legacy row',
    mediaKind: 'image',
    mediaUrl: 'https://cdn.example.com/attacker.jpg',
    status: 'pending',
    scheduledAt: { toDate: () => new Date('invalid') }
  });
  const scheduler = createSocialScheduler({ collection: db.collection(), publish: async () => ({ ok: true }) });
  const [row] = await scheduler.list('firebaseUser123');
  assert.equal(row.mediaKind, null);
  assert.equal(row.mediaUrl, null);
  assert.equal(row.scheduledAt, null);
});

test('scheduler rejects invalid clock values before creating queue records', async () => {
  const db = new FakeDb();
  const scheduler = createSocialScheduler({
    collection: db.collection(),
    publish: async () => ({ ok: true }),
    now: () => Number.NaN
  });
  await assert.rejects(
    () => scheduler.schedule('firebaseUser123', valid('2026-11-23T07:00:00.000Z')),
    /timestamp|date|time/i
  );
  assert.equal(db.records.size, 0);
});

test('ambiguous provider outcomes require manual review and are not replayed', async () => {
  let now = Date.parse('2026-11-23T06:00:00.000Z');
  const db = new FakeDb();
  let calls = 0;
  const ambiguous = Object.assign(new Error('provider publish outcome is unknown'), { ambiguousOutcome: true });
  const scheduler = createSocialScheduler({
    collection: db.collection(),
    publish: async () => { calls++; throw ambiguous; },
    now: () => now
  });
  const item = await scheduler.schedule('firebaseUser123', valid('2026-11-23T07:00:00.000Z'));
  now = Date.parse('2026-11-23T07:01:00.000Z');
  const result = await scheduler.dispatchDue();
  assert.equal(result.needsReview, 1);
  assert.equal(result.failed, 0);
  assert.equal(calls, 1);
  assert.equal(db.records.get(item.id).status, 'needs_review');
  assert.equal((await scheduler.dispatchDue()).scanned, 0);
  const [row] = await scheduler.list('firebaseUser123');
  assert.match(row.lastError, /outcome is unknown/);
});

test('scheduler does not mark unconfirmed provider results as published', async () => {
  let now = Date.parse('2026-11-23T06:00:00.000Z');
  const db = new FakeDb();
  const scheduler = createSocialScheduler({
    collection: db.collection(),
    publish: async () => ({ ok: true, postId: 'provider-id-without-confirmation' }),
    now: () => now
  });
  const item = await scheduler.schedule('firebaseUser123', valid('2026-11-23T07:00:00.000Z'));
  now = Date.parse('2026-11-23T07:01:00.000Z');
  const result = await scheduler.dispatchDue();
  assert.equal(result.failed, 1);
  assert.equal(db.records.get(item.id).status, 'failed');
});


test('late publisher completion cannot overwrite a reconciled claim or inflate success counts', async () => {
  let now = Date.parse('2026-11-23T06:00:00.000Z');
  const db = new FakeDb();
  let item;
  const scheduler = createSocialScheduler({
    collection: db.collection(),
    publish: async () => {
      const row = db.records.get(item.id);
      db.records.set(item.id, { ...row, status: 'needs_review', claimToken: null });
      return { ok: true, confirmedPreview: true, postId: 'late-provider-id' };
    },
    now: () => now
  });
  item = await scheduler.schedule('firebaseUser123', valid('2026-11-23T07:00:00.000Z'));
  now = Date.parse('2026-11-23T07:01:00.000Z');
  const summary = await scheduler.dispatchDue();
  assert.equal(summary.published, 0);
  assert.equal(summary.skipped, 1);
  assert.equal(db.records.get(item.id).status, 'needs_review');
});

test('provider receipt URLs must match the publishing platform domain', async () => {
  const db = new FakeDb();
  let now = Date.parse('2026-11-23T06:00:00.000Z');
  const scheduler = createSocialScheduler({
    collection: db.collection(),
    publish: async () => ({
      ok: true, confirmedPreview: true, postId: '123456789',
      url: 'https://attacker.example/phishing'
    }),
    now: () => now
  });
  const item = await scheduler.schedule('firebaseUser123', {
    ...valid('2026-11-23T07:00:00.000Z'),
    platform: 'x'
  });
  now = Date.parse('2026-11-23T07:01:00.000Z');
  assert.equal((await scheduler.dispatchDue()).published, 1);
  assert.equal(db.records.get(item.id).result.url, undefined);
});

test('schedule history and cancellation reject malformed owner identities', async () => {
  const db = new FakeDb();
  const scheduler = createSocialScheduler({ collection: db.collection(), publish: async () => ({ ok: true }) });
  await assert.rejects(() => scheduler.list('../other-user'), /Authenticated Firebase user/);
  await assert.rejects(() => scheduler.list('short'), /Authenticated Firebase user/);
  await assert.rejects(() => scheduler.cancel('owner/other', 'firebaseUser123_schedule_key_123456'), /Authenticated Firebase user/);
  await assert.rejects(() => scheduler.cancel('short', 'firebaseUser123_schedule_key_123456'), /Authenticated Firebase user/);
});

test('scheduled provider receipts persist only safe HTTPS or Bluesky record URLs', async () => {
  const db = new FakeDb();
  let now = Date.parse('2026-11-23T06:00:00.000Z');
  const scheduler = createSocialScheduler({
    collection: db.collection(),
    publish: async () => ({
      ok: true, confirmedPreview: true, postId: '123456789',
      url: 'https://user:pass@127.0.0.1/private'
    }),
    now: () => now
  });
  const item = await scheduler.schedule('firebaseUser123', valid('2026-11-23T07:00:00.000Z'));
  now = Date.parse('2026-11-23T07:01:00.000Z');
  assert.equal((await scheduler.dispatchDue()).published, 1);
  assert.equal(db.records.get(item.id).result.url, undefined);

  const blueskyDb = new FakeDb();
  const bluesky = createSocialScheduler({
    collection: blueskyDb.collection(),
    publish: async () => ({
      ok: true, confirmedPreview: true,
      postId: 'at://did:plc:abcdefghijklmnopqrstuv/app.bsky.feed.post/3lxyz123',
      url: 'at://did:plc:abcdefghijklmnopqrstuv/app.bsky.feed.post/3lxyz123'
    }),
    now: () => now
  });
  const bskyItem = await bluesky.schedule('firebaseUser123', {
    platform: 'bluesky', text: 'Approved', preview: 'Approved', confirmed: true,
    idempotencyKey: 'bluesky_key_123456', scheduledAt: '2026-11-23T08:00:00.000Z'
  });
  now = Date.parse('2026-11-23T08:01:00.000Z');
  assert.equal((await bluesky.dispatchDue()).published, 1);
  assert.match(blueskyDb.records.get(bskyItem.id).result.url, /^at:\/\//);
});
