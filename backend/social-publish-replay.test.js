import test from 'node:test';
import assert from 'node:assert/strict';
import { isValidSocialPublishRequestId, socialPublishFingerprint } from './social-publish-replay.js';

test('social publish request IDs use the shared safe replay-key format', () => {
  assert.equal(isValidSocialPublishRequestId('request_0123456789ab'), true);
  for (const value of ['', 'short', 'request with spaces', '../request_0123456789', 'x'.repeat(81), null, 42]) {
    assert.equal(isValidSocialPublishRequestId(value), false);
  }
});

test('social publish fingerprint binds platform, exact text and media intent', () => {
  const intent = { platform: 'instagram', text: 'Exact caption', mediaKind: 'image', mediaUrl: 'https://cdn.example/photo.jpg' };
  const body = { mimeType: 'image/jpeg', fileName: 'photo.jpg' };
  const first = socialPublishFingerprint(intent, body);
  assert.match(first, /^[a-f0-9]{64}$/);
  assert.equal(socialPublishFingerprint(intent, body), first);
  assert.notEqual(socialPublishFingerprint({ ...intent, text: 'Changed caption' }, body), first);
  assert.notEqual(socialPublishFingerprint({ ...intent, mediaUrl: 'https://cdn.example/other.jpg' }, body), first);
  assert.notEqual(socialPublishFingerprint(intent, { ...body, mimeType: 'image/png' }), first);
});

test('social publish fingerprint does not expose the post text or media payload', () => {
  const secretCaption = 'private caption text';
  const media = 'a'.repeat(4096);
  const digest = socialPublishFingerprint(
    { platform: 'telegram', text: secretCaption, mediaKind: 'image' },
    { mediaBase64: media, mimeType: 'image/jpeg', fileName: 'upload.jpg' }
  );
  assert.equal(digest.includes(secretCaption), false);
  assert.equal(digest.includes(media), false);
  assert.equal(digest.length, 64);
});

test('social publish fingerprint rejects unvalidated intent', () => {
  assert.throws(() => socialPublishFingerprint(null, {}), /validated social publish intent/);
  assert.throws(() => socialPublishFingerprint({ platform: 'telegram' }, {}), /validated social publish intent/);
});
