import test from 'node:test';
import assert from 'node:assert/strict';
import { validatePublishIntent, validateMastodonOrigin, mastodonVisibility, validateBlueskyCredentials, validateLinkedInAuthor, validateLinkedInVersion, validateMediaAttachment, validateInstagramMediaUrl, validateScheduleIntent } from './social-publishing.js';

test('publishing requires explicit confirmation of the exact preview', () => {
  assert.deepEqual(validatePublishIntent({ platform: 'telegram', text: 'Hello', preview: 'Hello', confirmed: true }), { platform: 'telegram', text: 'Hello' });
  assert.deepEqual(validatePublishIntent({ platform: 'telegram', text: ' Hello ', preview: ' Hello ', confirmed: true }), { platform: 'telegram', text: ' Hello ' });
  assert.throws(() => validatePublishIntent({ platform: 'telegram', text: 'Hello', preview: 'Changed', confirmed: true }), /exact post preview/);
  assert.throws(() => validatePublishIntent({ platform: 'telegram', text: 'Hello', preview: 'Hello', confirmed: false }), /confirmation/);
});

test('social post text rejects hidden controls but preserves newlines and Indic joiners', () => {
  const text = 'पहली पंक्ति\nदूसरी पंक्ति 👩‍💻';
  assert.equal(validatePublishIntent({ platform: 'mastodon', text, preview: text, confirmed: true }).text, text);
  for (const unsafe of [
    'hidden\u202Edirection',
    'hidden\u200Bspace',
    'null\u0000byte',
    'control\u0085character'
  ]) {
    assert.throws(
      () => validatePublishIntent({ platform: 'mastodon', text: unsafe, preview: unsafe, confirmed: true }),
      /hidden control/i
    );
  }
});

test('only supported platforms and bounded non-empty posts are accepted', () => {
  assert.throws(() => validatePublishIntent({ platform: 'tiktok', text: 'x', preview: 'x', confirmed: true }), /Unsupported/);
  assert.throws(() => validatePublishIntent({ platform: 'mastodon', text: ' ', preview: ' ', confirmed: true }), /1-5000/);
  assert.throws(() => validatePublishIntent({ platform: 'telegram', text: 'x'.repeat(5001), preview: 'x'.repeat(5001), confirmed: true }), /1-5000/);
});

test('X text publishing requires the exact preview and accepts text-only posts', () => {
  assert.deepEqual(validatePublishIntent({ platform: 'x', text: 'Hello from Shraddha', preview: 'Hello from Shraddha', confirmed: true }),
    { platform: 'x', text: 'Hello from Shraddha' });
  assert.throws(() => validatePublishIntent({ platform: 'x', text: 'Hello', preview: 'Changed', confirmed: true }), /exact post preview/);
  assert.throws(() => validatePublishIntent({ platform: 'x', text: 'Hello', preview: 'Hello', confirmed: true, mediaKind: 'video', mediaUrl: 'https://cdn.example/video.mp4' }), /Public media URLs/);
});

test('X posts are limited to 280 Unicode code points', () => {
  assert.deepEqual(validatePublishIntent({ platform: 'x', text: '😀'.repeat(280), preview: '😀'.repeat(280), confirmed: true }),
    { platform: 'x', text: '😀'.repeat(280) });
  assert.throws(() => validatePublishIntent({ platform: 'x', text: '😀'.repeat(281), preview: '😀'.repeat(281), confirmed: true }), /280 Unicode code points/);
});

test('Mastodon server URL must be a public HTTPS origin', () => {
  assert.equal(validateMastodonOrigin('https://mastodon.social'), 'https://mastodon.social');
  for (const url of ['http://mastodon.social', 'https://localhost', 'https://127.0.0.1', 'https://mastodon.social/api', 'https://user:pass@mastodon.social']) {
    assert.throws(() => validateMastodonOrigin(url));
  }
});

test('Mastodon visibility is restricted to official visibility values', () => {
  assert.equal(mastodonVisibility('unlisted'), 'unlisted');
  assert.equal(mastodonVisibility(''), 'unlisted');
  assert.throws(() => mastodonVisibility('secret'));
});

test('Bluesky and LinkedIn exact-preview posts pass platform-specific validation', () => {
  assert.deepEqual(validatePublishIntent({ platform: 'bluesky', text: 'Namaste', preview: 'Namaste', confirmed: true }), { platform: 'bluesky', text: 'Namaste' });
  assert.deepEqual(validatePublishIntent({ platform: 'linkedin', text: 'Hello professionals', preview: 'Hello professionals', confirmed: true }), { platform: 'linkedin', text: 'Hello professionals' });
  assert.throws(() => validatePublishIntent({ platform: 'bluesky', text: 'x'.repeat(301), preview: 'x'.repeat(301), confirmed: true }), /300 characters/);
  assert.throws(() => validatePublishIntent({ platform: 'linkedin', text: 'x'.repeat(3001), preview: 'x'.repeat(3001), confirmed: true }), /3000 characters/);
});

test('Bluesky requires a valid identifier and app password', () => {
  assert.equal(validateBlueskyCredentials('shraddha.bsky.social', 'abcd-efgh-ijkl-mnop').identifier, 'shraddha.bsky.social');
  assert.throws(() => validateBlueskyCredentials('bad handle', 'abcd-efgh-ijkl-mnop'));
  assert.throws(() => validateBlueskyCredentials('user@example.com', 'short'));
});

test('LinkedIn author URN and API version are validated', () => {
  assert.equal(validateLinkedInAuthor('urn:li:person:abc123'), 'urn:li:person:abc123');
  assert.equal(validateLinkedInAuthor('urn:li:organization:123456'), 'urn:li:organization:123456');
  assert.equal(validateLinkedInVersion('202611'), '202611');
  assert.throws(() => validateLinkedInAuthor('https://linkedin.com/in/user'));
  assert.throws(() => validateLinkedInVersion('202613'));
});
function mediaFixture(mimeType, size = 32) {
  const bytes = Buffer.alloc(size);
  if (mimeType === 'image/jpeg') bytes.set([0xff, 0xd8, 0xff]);
  else if (mimeType === 'image/png') bytes.set([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]);
  else if (mimeType === 'image/webp') { bytes.write('RIFF', 0, 'ascii'); bytes.write('WEBP', 8, 'ascii'); }
  else if (mimeType === 'image/gif') bytes.write('GIF89a', 0, 'ascii');
  else if (mimeType === 'video/mp4') bytes.write('ftyp', 4, 'ascii');
  return bytes.toString('base64');
}

test('media publishing accepts only bounded image/video attachments for supported providers', () => {
  const bytes = mediaFixture('image/jpeg');
  const mp4 = mediaFixture('video/mp4');
  assert.equal(validateMediaAttachment({ mediaKind: 'image', mimeType: 'image/jpeg', mediaBase64: bytes }, 'telegram').kind, 'image');
  assert.equal(validateMediaAttachment({ mediaKind: 'video', mimeType: 'video/mp4', mediaBase64: mp4 }, 'mastodon').kind, 'video');
  assert.throws(() => validateMediaAttachment({ mediaKind: 'image', mimeType: 'image/svg+xml', mediaBase64: bytes }, 'telegram'));
  assert.throws(() => validateMediaAttachment({ mediaKind: 'video', mimeType: 'video/quicktime', mediaBase64: bytes }, 'telegram'));
  assert.throws(() => validateMediaAttachment({ mediaKind: 'image', mimeType: 'image/jpeg', mediaBase64: bytes }, 'bluesky'));
  assert.throws(() => validateMediaAttachment({ mediaKind: 'image', mimeType: 'image/jpeg', mediaBase64: 'not-base64' }, 'telegram'));
});

test('Instagram requires a safe public HTTPS media URL and a supported media type', () => {
  const intent = validatePublishIntent({ platform: 'instagram', text: 'caption', preview: 'caption', confirmed: true, mediaKind: 'reel', mediaUrl: 'https://cdn.example.com/video.mp4?signature=abc' });
  assert.equal(intent.mediaKind, 'reel');
  assert.match(intent.mediaUrl, /^https:\/\//);
  assert.throws(() => validateInstagramMediaUrl('http://cdn.example.com/image.jpg'), /public HTTPS/);
  assert.throws(() => validateInstagramMediaUrl('https://localhost/image.jpg'), /public HTTPS/);
  assert.throws(() => validateInstagramMediaUrl('https://127.0.0.1/image.jpg'), /public HTTPS/);
  assert.throws(() => validateInstagramMediaUrl('https://user:pass@cdn.example.com/image.jpg'), /public HTTPS/);
  assert.throws(() => validatePublishIntent({ platform: 'instagram', text: 'caption', preview: 'caption', confirmed: true, mediaKind: 'video', mediaUrl: 'https://cdn.example.com/video.mp4' }), /media type/);
});

test('Facebook Page image/video and Instagram media intents validate', () => {
  const image = validatePublishIntent({ platform: 'facebook', text: 'Page photo', preview: 'Page photo', confirmed: true, mediaKind: 'image', mediaUrl: 'https://cdn.example.com/photo.jpg' });
  assert.equal(image.mediaKind, 'image');
  const video = validatePublishIntent({ platform: 'facebook', text: 'Page video', preview: 'Page video', confirmed: true, mediaKind: 'video', mediaUrl: 'https://cdn.example.com/video.mp4' });
  assert.equal(video.mediaKind, 'video');
  assert.throws(() => validatePublishIntent({ platform: 'facebook', text: 'Bad', preview: 'Bad', confirmed: true, mediaKind: 'reel', mediaUrl: 'https://cdn.example.com/x.mp4' }), /Facebook Page image or video/);
  assert.throws(() => validatePublishIntent({ platform: 'facebook', text: 'Bad', preview: 'Bad', confirmed: true, mediaKind: 'image', mediaUrl: 'http://cdn.example.com/x.jpg' }), /public HTTPS/);
});

test('Facebook text posts and Instagram media posts can be scheduled safely', () => {
  assert.equal(validatePublishIntent({ platform: 'facebook', text: 'Page post', preview: 'Page post', confirmed: true }).platform, 'facebook');
  const now = Date.parse('2026-11-23T06:00:00Z');
  const scheduled = validateScheduleIntent({ platform: 'instagram', text: 'caption', preview: 'caption', confirmed: true, idempotencyKey: 'schedule_key_123456', scheduledAt: '2026-11-23T08:00:00.000Z', mediaKind: 'reel', mediaUrl: 'https://cdn.example.com/p.mp4' }, now);
  assert.equal(scheduled.mediaKind, 'reel');
  assert.equal(scheduled.mediaUrl, 'https://cdn.example.com/p.mp4');
  assert.throws(() => validateScheduleIntent({ platform: 'instagram', text: 'caption', preview: 'caption', confirmed: true, idempotencyKey: 'schedule_key_123456', scheduledAt: '2026-11-23T08:00:00.000Z' }, now), /media type/);
  assert.throws(() => validateScheduleIntent({ platform: 'telegram', text: 'caption', preview: 'caption', confirmed: true, idempotencyKey: 'schedule_key_123456', scheduledAt: '2026-11-23T08:00:00.000Z', mediaUrl: 'https://cdn.example.com/p.jpg', mediaKind: 'image' }, now), /only supported for Facebook and Instagram/);
  const fb = validateScheduleIntent({ platform: 'facebook', text: 'page photo', preview: 'page photo', confirmed: true, idempotencyKey: 'facebook_key_123456', scheduledAt: '2026-11-23T08:00:00.000Z', mediaKind: 'image', mediaUrl: 'https://cdn.example.com/p.jpg' }, now);
  assert.equal(fb.platform, 'facebook');
  assert.equal(fb.mediaKind, 'image');
});


test('shared social publisher credentials are restricted to one configured Firebase owner', async () => {
  const { assertSocialPublisherOwner } = await import('./social-publishing.js');
  assert.equal(assertSocialPublisherOwner('firebase-owner-123', 'firebase-owner-123'), 'firebase-owner-123');
  assert.throws(() => assertSocialPublisherOwner('other-user', 'firebase-owner-123'), error => error.statusCode === 403);
  assert.throws(() => assertSocialPublisherOwner('firebase-owner-123', ''), error => error.statusCode === 503);
  assert.throws(() => assertSocialPublisherOwner('', 'firebase-owner-123'), error => error.statusCode === 403);
});


test('Mastodon origin rejects nonstandard HTTPS ports', () => {
  assert.throws(() => validateMastodonOrigin('https://mastodon.example:8443'), /HTTPS origin/);
});



test('Telegram, Mastodon and X binary publishing intents accept only supported media attachments', () => {
  for (const platform of ['telegram', 'mastodon']) {
    const base = { platform, text: 'caption', preview: 'caption', confirmed: true, mediaBase64: Buffer.from('fake-media-bytes').toString('base64'), mimeType: 'image/jpeg', fileName: 'upload.jpg', mediaKind: 'image' };
    assert.deepEqual(validatePublishIntent(base), { platform, text: 'caption', mediaKind: 'image' });
    assert.throws(() => validatePublishIntent({ ...base, mediaKind: 'unknown' }), /image, video or GIF/);
    assert.throws(() => validatePublishIntent({ ...base, mediaUrl: 'https://cdn.example.com/x.jpg' }), /cannot include a public media URL/);
  }
  const xVideo = validatePublishIntent({
    platform: 'x', text: 'caption', preview: 'caption', confirmed: true,
    mediaBase64: Buffer.from('fake-media-bytes').toString('base64'), mimeType: 'video/mp4', mediaKind: 'video'
  });
  assert.deepEqual(xVideo, { platform: 'x', text: 'caption', mediaKind: 'video' });
  const xGif = validatePublishIntent({
    platform: 'x', text: 'caption', preview: 'caption', confirmed: true,
    mediaBase64: Buffer.from('fake-gif').toString('base64'), mimeType: 'image/gif', mediaKind: 'gif'
  });
  assert.deepEqual(xGif, { platform: 'x', text: 'caption', mediaKind: 'gif' });
  const invalidXQuickTime = {
    mediaBase64: Buffer.from('fake-media-bytes').toString('base64'),
    mimeType: 'video/quicktime', mediaKind: 'video'
  };
  assert.throws(() => validateMediaAttachment(invalidXQuickTime, 'x'), /Media type and MIME type/);
  assert.throws(() => validatePublishIntent({
    platform: 'bluesky', text: 'caption', preview: 'caption', confirmed: true,
    mediaBase64: Buffer.from('fake-media-bytes').toString('base64'), mimeType: 'image/jpeg', mediaKind: 'image'
  }), /only for Telegram, Mastodon and X/);
  assert.throws(() => validatePublishIntent({
    platform: 'telegram', text: 'caption', preview: 'caption', confirmed: true, mediaKind: 'image'
  }), /Public media URLs/);
});


test('Telegram media validation rejects WebP while Mastodon accepts it', () => {
  const base64 = mediaFixture('image/webp');
  assert.throws(() => validateMediaAttachment({
    mediaBase64: base64, mediaKind: 'image', mimeType: 'image/webp', fileName: 'photo.webp'
  }, 'telegram'), /not supported/);
  assert.equal(validateMediaAttachment({
    mediaBase64: base64, mediaKind: 'image', mimeType: 'image/webp', fileName: 'photo.webp'
  }, 'mastodon').mimeType, 'image/webp');
});

test('X image attachments enforce the documented 5 MiB image cap', () => {
  const accepted = mediaFixture('image/jpeg', 5 * 1024 * 1024);
  const rejected = mediaFixture('image/jpeg', 5 * 1024 * 1024 + 1);
  assert.equal(validateMediaAttachment({
    mediaBase64: accepted, mediaKind: 'image', mimeType: 'image/jpeg'
  }, 'x').bytes.length, 5 * 1024 * 1024);
  assert.throws(() => validateMediaAttachment({
    mediaBase64: rejected, mediaKind: 'image', mimeType: 'image/jpeg'
  }, 'x'), /5 MiB/);
});
