import test from 'node:test';
import assert from 'node:assert/strict';
import { publishSocialPost } from './social-publisher.js';
import { publishXImagePost, publishXVideoOrGifPost } from './x-media-publisher.js';
import { validateInstagramMediaUrl, validateMastodonOrigin, validateMediaAttachment, validateBlueskyCredentials } from './social-publishing.js';

test('Telegram text publishing uses only configured server credentials', async () => {
  const previous = globalThis.fetch;
  let captured;
  globalThis.fetch = async (url, options) => {
    captured = { url: String(url), body: JSON.parse(options.body), redirect: options.redirect };
    return new Response(JSON.stringify({ ok: true, result: { message_id: 77 } }), { status: 200 });
  };
  try {
    const result = await publishSocialPost({}, { platform: 'telegram', text: 'approved exact text' }, {
      TELEGRAM_BOT_TOKEN: '123456:abcdefghijklmnopqrstuvwxyz0123456789',
      TELEGRAM_CHAT_ID: '-1001234567890'
    });
    assert.equal(result.messageId, 77);
    assert.equal(captured.body.text, 'approved exact text');
    assert.equal(captured.redirect, 'error');
    assert.match(captured.url, /sendMessage$/);
  } finally { globalThis.fetch = previous; }
});

test('social publisher rejects oversized provider responses before JSON parsing', async () => {
  const previous = globalThis.fetch;
  globalThis.fetch = async () => new Response('x'.repeat(64 * 1024 + 1), { status: 200 });
  try {
    await assert.rejects(() => publishSocialPost({}, { platform: 'telegram', text: 'approved' }, {
      TELEGRAM_BOT_TOKEN: '123456:abcdefghijklmnopqrstuvwxyz0123456789',
      TELEGRAM_CHAT_ID: '-1001234567890'
    }), /oversized response/);
  } finally { globalThis.fetch = previous; }
});

test('Mastodon text publishing validates origin and returns accepted post id', async () => {
  const previous = globalThis.fetch;
  globalThis.fetch = async (url, options) => {
    assert.equal(String(url), 'https://mastodon.example.com/api/v1/statuses');
    assert.equal(options.headers.authorization, 'Bearer server-token-abcdefghijklmnopqrstuvwxyz');
    return new Response(JSON.stringify({ id: '123', url: 'https://mastodon.example.com/@user/123' }), { status: 200 });
  };
  try {
    const result = await publishSocialPost({}, { platform: 'mastodon', text: 'approved status' }, {
      MASTODON_BASE_URL: 'https://mastodon.example.com', MASTODON_ACCESS_TOKEN: 'server-token-abcdefghijklmnopqrstuvwxyz', MASTODON_VISIBILITY: 'unlisted'
    }, {
      mastodonRequest: async (url, options) => {
        assert.equal(url, 'https://mastodon.example.com/api/v1/statuses');
        assert.equal(options.headers.authorization, 'Bearer server-token-abcdefghijklmnopqrstuvwxyz');
        assert.equal(options.redirect, undefined);
        return {
          ok: true,
          status: 200,
          headers: {},
          json: async () => ({ id: '123', url: 'https://mastodon.example.com/@user/123' })
        };
      }
    });
    assert.equal(result.postId, '123');
    assert.equal(result.visibility, 'unlisted');
  } finally { globalThis.fetch = previous; }
});

test('X publishing uses OAuth user token and official API v2 endpoint', async () => {
  const previous = globalThis.fetch;
  let captured;
  globalThis.fetch = async (url, options) => {
    captured = { url: String(url), headers: options.headers, body: JSON.parse(options.body), redirect: options.redirect };
    return new Response(JSON.stringify({ data: { id: '1900123456789012345', text: 'approved X post' } }), { status: 201 });
  };
  try {
    const result = await publishSocialPost({}, { platform: 'x', text: 'approved X post' }, {
      X_USER_ACCESS_TOKEN: 'x-user-access-token-abcdefghijklmnopqrstuvwxyz'
    });
    assert.equal(result.platform, 'x');
    assert.equal(result.postId, '1900123456789012345');
    assert.equal(captured.url, 'https://api.x.com/2/tweets');
    assert.equal(captured.headers.authorization, 'Bearer x-user-access-token-abcdefghijklmnopqrstuvwxyz');
    assert.deepEqual(captured.body, { text: 'approved X post' });
    assert.equal(captured.redirect, 'error');
  } finally { globalThis.fetch = previous; }
});

test('X transport failure is explicitly uncertain and not reported as success', async () => {
  const previous = globalThis.fetch;
  globalThis.fetch = async () => { throw new Error('network lost after dispatch'); };
  try {
    await assert.rejects(() => publishSocialPost({}, { platform: 'x', text: 'approved X post' }, {
      X_USER_ACCESS_TOKEN: 'x-user-access-token-abcdefghijklmnopqrstuvwxyz'
    }), /outcome is unknown/);
  } finally { globalThis.fetch = previous; }
});

test('provider error messages are bounded and stripped of hidden Unicode controls', async () => {
  const previous = globalThis.fetch;
  globalThis.fetch = async () => new Response(JSON.stringify({
    error: { message: 'provider says unsafe\u202E' + 'x'.repeat(600) }
  }), { status: 400 });
  try {
    await assert.rejects(
      () => publishSocialPost({}, { platform: 'facebook', text: 'approved Page post' }, {
        FACEBOOK_PAGE_ID: '123456789',
        FACEBOOK_PAGE_ACCESS_TOKEN: 'facebook-page-token-abcdefghijklmnopqrstuvwxyz',
        META_GRAPH_API_VERSION: 'v24.0'
      }),
      error => {
        assert.ok(error.message.length <= 240);
        assert.equal(/[\\p{Cc}\\p{Cf}]/u.test(error.message), false);
        return true;
      }
    );
  } finally { globalThis.fetch = previous; }
});

test('X media provider errors are bounded and stripped of hidden Unicode controls', async () => {
  const previous = globalThis.fetch;
  globalThis.fetch = async () => new Response(JSON.stringify({
    errors: [{ message: 'unsafe provider response\u202E' + 'x'.repeat(600) }]
  }), { status: 400 });
  try {
    await assert.rejects(
      () => publishXImagePost({
        mediaKind: 'image',
        mediaBase64: Buffer.from([0xff, 0xd8, 0xff, 0x00, 0x01, 0x02]).toString('base64'),
        mimeType: 'image/jpeg',
        fileName: 'photo.jpg'
      }, { mediaKind: 'image', text: 'approved image' }, {
        X_USER_ACCESS_TOKEN: 'x-user-access-token-abcdefghijklmnopqrstuvwxyz'
      }),
      error => {
        assert.ok(error.message.length <= 240);
        assert.equal(/[\\p{Cc}\\p{Cf}]/u.test(error.message), false);
        return true;
      }
    );
  } finally { globalThis.fetch = previous; }
});


  const previous = globalThis.fetch;
  globalThis.fetch = async () => new Response(JSON.stringify({ ok: false }), { status: 400 });
  try {
    await assert.rejects(() => publishSocialPost({}, { platform: 'telegram', text: 'approved' }, {
      TELEGRAM_BOT_TOKEN: '123456:abcdefghijklmnopqrstuvwxyz0123456789', TELEGRAM_CHAT_ID: '12345'
    }), /did not accept/);
  } finally { globalThis.fetch = previous; }
});

test('Facebook Page text publishing uses the configured Graph API token', async () => {
  const previous = globalThis.fetch;
  globalThis.fetch = async (url, options) => {
    assert.match(String(url), /\/123456789\/feed$/);
    assert.match(String(options.body), /message=Page\+announcement/);
    assert.equal(options.redirect, 'error');
    return new Response(JSON.stringify({ id: '123456789_987654321' }), { status: 200 });
  };
  try {
    const result = await publishSocialPost({}, { platform: 'facebook', text: 'Page announcement' }, {
      FACEBOOK_PAGE_ID: '123456789', FACEBOOK_PAGE_ACCESS_TOKEN: 'server-side-token-abcdefghijklmnopqrstuvwxyz', META_GRAPH_API_VERSION: 'v24.0'
    });
    assert.equal(result.platform, 'facebook');
    assert.equal(result.postId, '123456789_987654321');
  } finally { globalThis.fetch = previous; }
});

test('Instagram feed image creates and publishes a verified container', async () => {
  const previous = globalThis.fetch;
  const calls = [];
  globalThis.fetch = async (url, options) => {
    calls.push({ url: String(url), body: String(options.body || ''), redirect: options.redirect });
    if (String(url).endsWith('/media')) return new Response(JSON.stringify({ id: 'container123' }), { status: 200 });
    return new Response(JSON.stringify({ id: 'igpost123' }), { status: 200 });
  };
  try {
    const result = await publishSocialPost({}, {
      platform: 'instagram', text: 'Photo caption', mediaKind: 'image', mediaUrl: 'https://cdn.example.com/photo.jpg'
    }, {
      INSTAGRAM_ACCOUNT_ID: '17841400000000000', INSTAGRAM_ACCESS_TOKEN: 'server-side-token-abcdefghijklmnopqrstuvwxyz', META_GRAPH_API_VERSION: 'v24.0'
    });
    assert.equal(result.postId, 'igpost123');
    assert.equal(calls.length, 2);
    assert.ok(calls.every(call => call.redirect === 'error'));
    assert.match(calls[0].body, /image_url=https%3A%2F%2Fcdn/);
  } finally { globalThis.fetch = previous; }
});


test('X image attachment is rejected for video MIME before upload', async () => {
  const { validateMediaAttachment } = await import('./social-publishing.js');
  assert.throws(() => validateMediaAttachment({ mediaKind: 'video', mimeType: 'video/quicktime', mediaBase64: Buffer.from('video-data').toString('base64') }, 'x'), /Media type and MIME type/);
});


test('generic social publisher rejects YouTube rather than falling through to Mastodon', async () => {
  await assert.rejects(
    () => publishSocialPost({}, { platform: 'youtube', text: 'Video title', mediaKind: 'video', mediaUrl: 'https://cdn.example/video.mp4' }, {}),
    /direct resumable publisher/
  );
});


const xMediaToken = 'x-user-access-token-abcdefghijklmnopqrstuvwxyz';
const xImageBody = {
  mediaKind: 'image',
  mimeType: 'image/png',
  mediaBase64: Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0x00]).toString('base64'),
  fileName: 'photo.png'
};

test('X image publishing bounds provider responses and uses the verified upload receipt', async () => {
  const previous = globalThis.fetch;
  const calls = [];
  globalThis.fetch = async (url, init) => {
    calls.push({ url: String(url), redirect: init.redirect });
    if (calls.length === 1) return new Response(JSON.stringify({ data: { id: '123456789' } }), { status: 200 });
    return new Response(JSON.stringify({ data: { id: '987654321' } }), { status: 201 });
  };
  try {
    const result = await publishXImagePost(xImageBody, { text: 'approved image post' }, { X_USER_ACCESS_TOKEN: xMediaToken });
    assert.equal(result.postId, '987654321');
    assert.equal(calls.length, 2);
    assert.ok(calls.every(call => call.redirect === 'error'));
  } finally {
    globalThis.fetch = previous;
  }
});

test('X image publishing rejects oversized upload receipts before attempting the post', async () => {
  const previous = globalThis.fetch;
  let calls = 0;
  globalThis.fetch = async () => {
    calls++;
    return new Response('x'.repeat(64 * 1024 + 1), { status: 200 });
  };
  try {
    await assert.rejects(
      () => publishXImagePost(xImageBody, { text: 'approved image post' }, { X_USER_ACCESS_TOKEN: xMediaToken }),
      /oversized provider response/
    );
    assert.equal(calls, 1);
  } finally {
    globalThis.fetch = previous;
  }
});

test('X GIF publishing rejects oversized upload receipts', async () => {
  const previous = globalThis.fetch;
  let calls = 0;
  globalThis.fetch = async () => {
    calls++;
    return new Response('x'.repeat(64 * 1024 + 1), { status: 200 });
  };
  try {
    await assert.rejects(
      () => publishXVideoOrGifPost({
        mediaKind: 'gif',
        mimeType: 'image/gif',
        mediaBase64: Buffer.from('GIF89a000').toString('base64'),
        fileName: 'animation.gif'
      }, { text: 'approved GIF post' }, { X_USER_ACCESS_TOKEN: xMediaToken }),
      /oversized provider response/
    );
    assert.equal(calls, 1);
  } finally {
    globalThis.fetch = previous;
  }
});


test('public social media URLs reject IP literals, local suffixes, hidden controls and nonstandard ports', () => {
  assert.equal(validateInstagramMediaUrl('https://cdn.example.com/media/photo.jpg'), 'https://cdn.example.com/media/photo.jpg');
  for (const value of [
    'http://cdn.example.com/photo.jpg',
    'https://127.0.0.1/photo.jpg',
    'https://2130706433/photo.jpg',
    'https://127.1/photo.jpg',
    'https://printer.local/photo.jpg',
    'https://service.internal/photo.jpg',
    'https://cdn.example.com:8443/photo.jpg',
    'https://cdn.example.com:/photo.jpg',
    'https://user:pass@cdn.example.com/photo.jpg',
    'https://cdn.example.com/photo.jpg\u202E'
  ]) {
    assert.throws(() => validateInstagramMediaUrl(value));
  }
});

test('Mastodon origin rejects noncanonical and private host forms', () => {
  assert.equal(validateMastodonOrigin('https://mastodon.example.com'), 'https://mastodon.example.com');
  for (const value of [
    'http://mastodon.example',
    'https://127.0.0.1',
    'https://2130706433',
    'https://127.1',
    'https://printer.local',
    'https://service.internal',
    'https://mastodon.example.com:8443',
    'https://mastodon.example.com:',
    'https://user:pass@mastodon.example',
    'https://mastodon.example.com/path',
    'https://mastodon.example.com?token=secret'
  ]) {
    assert.throws(() => validateMastodonOrigin(value));
  }

test('binary social media must match the declared container signature', () => {
  const valid = validateMediaAttachment({
    mediaKind: 'image',
    mimeType: 'image/png',
    mediaBase64: Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0x00]).toString('base64')
  }, 'x');
  valid.bytes.fill(0);
  assert.throws(() => validateMediaAttachment({
    mediaKind: 'image',
    mimeType: 'image/png',
    mediaBase64: Buffer.from('plain-text-not-png').toString('base64')
  }, 'x'), /do not match the declared MIME type/);
});


test('Bluesky credentials reject hidden controls and malformed app passwords', () => {
  assert.deepEqual(
    validateBlueskyCredentials('shraddha.example.com', 'abcd-efgh-ijkl-mnop'),
    { identifier: 'shraddha.example.com', appPassword: 'abcd-efgh-ijkl-mnop' }
  );
  assert.throws(() => validateBlueskyCredentials('shraddha.example.com\u202E', 'abcd-efgh-ijkl-mnop'));
  assert.throws(() => validateBlueskyCredentials('shraddha.example.com', '----'));
  assert.throws(() => validateBlueskyCredentials('shraddha.example.com', 'a'.repeat(65)));
});

});
test('provider failures do not report a successful publish', async () => {
  const previous = globalThis.fetch;
  globalThis.fetch = async () => new Response(JSON.stringify({ ok: false }), { status: 400 });
  try {
    await assert.rejects(() => publishSocialPost({}, { platform: 'telegram', text: 'approved' }, {
      TELEGRAM_BOT_TOKEN: '123456:abcdefghijklmnopqrstuvwxyz0123456789', TELEGRAM_CHAT_ID: '12345'
    }), /did not accept/);
  } finally { globalThis.fetch = previous; }
});

test('Facebook Page text publishing uses the configured Graph API token', async () => {
  const previous = globalThis.fetch;
  globalThis.fetch = async (url, options) => {
    assert.match(String(url), /\/123456789\/feed$/);
    assert.match(String(options.body), /message=Page\+announcement/);
    assert.equal(options.redirect, 'error');
    return new Response(JSON.stringify({ id: '123456789_987654321' }), { status: 200 });
  };
  try {
    const result = await publishSocialPost({}, { platform: 'facebook', text: 'Page announcement' }, {
      FACEBOOK_PAGE_ID: '123456789', FACEBOOK_PAGE_ACCESS_TOKEN: 'server-side-token-abcdefghijklmnopqrstuvwxyz', META_GRAPH_API_VERSION: 'v24.0'
    });
    assert.equal(result.platform, 'facebook');
    assert.equal(result.postId, '123456789_987654321');
  } finally { globalThis.fetch = previous; }
});

test('Instagram feed image creates and publishes a verified container', async () => {
  const previous = globalThis.fetch;
  const calls = [];
  globalThis.fetch = async (url, options) => {
    calls.push({ url: String(url), body: String(options.body || ''), redirect: options.redirect });
    if (String(url).endsWith('/media')) return new Response(JSON.stringify({ id: 'container123' }), { status: 200 });
    return new Response(JSON.stringify({ id: 'igpost123' }), { status: 200 });
  };
  try {
    const result = await publishSocialPost({}, {
      platform: 'instagram', text: 'Photo caption', mediaKind: 'image', mediaUrl: 'https://cdn.example.com/photo.jpg'
    }, {
      INSTAGRAM_ACCOUNT_ID: '17841400000000000', INSTAGRAM_ACCESS_TOKEN: 'server-side-token-abcdefghijklmnopqrstuvwxyz', META_GRAPH_API_VERSION: 'v24.0'
    });
    assert.equal(result.postId, 'igpost123');
    assert.equal(calls.length, 2);
    assert.ok(calls.every(call => call.redirect === 'error'));
    assert.match(calls[0].body, /image_url=https%3A%2F%2Fcdn/);
  } finally { globalThis.fetch = previous; }
});


test('X image attachment is rejected for video MIME before upload', async () => {
  const { validateMediaAttachment } = await import('./social-publishing.js');
  assert.throws(() => validateMediaAttachment({ mediaKind: 'video', mimeType: 'video/quicktime', mediaBase64: Buffer.from('video-data').toString('base64') }, 'x'), /Media type and MIME type/);
});


test('generic social publisher rejects YouTube rather than falling through to Mastodon', async () => {
  await assert.rejects(
    () => publishSocialPost({}, { platform: 'youtube', text: 'Video title', mediaKind: 'video', mediaUrl: 'https://cdn.example/video.mp4' }, {}),
    /direct resumable publisher/
  );
});


const xMediaToken = 'x-user-access-token-abcdefghijklmnopqrstuvwxyz';
const xImageBody = {
  mediaKind: 'image',
  mimeType: 'image/png',
  mediaBase64: Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0x00]).toString('base64'),
  fileName: 'photo.png'
};

test('X image publishing bounds provider responses and uses the verified upload receipt', async () => {
  const previous = globalThis.fetch;
  const calls = [];
  globalThis.fetch = async (url, init) => {
    calls.push({ url: String(url), redirect: init.redirect });
    if (calls.length === 1) return new Response(JSON.stringify({ data: { id: '123456789' } }), { status: 200 });
    return new Response(JSON.stringify({ data: { id: '987654321' } }), { status: 201 });
  };
  try {
    const result = await publishXImagePost(xImageBody, { text: 'approved image post' }, { X_USER_ACCESS_TOKEN: xMediaToken });
    assert.equal(result.postId, '987654321');
    assert.equal(calls.length, 2);
    assert.ok(calls.every(call => call.redirect === 'error'));
  } finally {
    globalThis.fetch = previous;
  }
});

test('X image publishing rejects oversized upload receipts before attempting the post', async () => {
  const previous = globalThis.fetch;
  let calls = 0;
  globalThis.fetch = async () => {
    calls++;
    return new Response('x'.repeat(64 * 1024 + 1), { status: 200 });
  };
  try {
    await assert.rejects(
      () => publishXImagePost(xImageBody, { text: 'approved image post' }, { X_USER_ACCESS_TOKEN: xMediaToken }),
      /oversized provider response/
    );
    assert.equal(calls, 1);
  } finally {
    globalThis.fetch = previous;
  }
});

test('X GIF publishing rejects oversized upload receipts', async () => {
  const previous = globalThis.fetch;
  let calls = 0;
  globalThis.fetch = async () => {
    calls++;
    return new Response('x'.repeat(64 * 1024 + 1), { status: 200 });
  };
  try {
    await assert.rejects(
      () => publishXVideoOrGifPost({
        mediaKind: 'gif',
        mimeType: 'image/gif',
        mediaBase64: Buffer.from('GIF89a000').toString('base64'),
        fileName: 'animation.gif'
      }, { text: 'approved GIF post' }, { X_USER_ACCESS_TOKEN: xMediaToken }),
      /oversized provider response/
    );
    assert.equal(calls, 1);
  } finally {
    globalThis.fetch = previous;
  }
});


test('public social media URLs reject IP literals, local suffixes, hidden controls and nonstandard ports', () => {
  assert.equal(validateInstagramMediaUrl('https://cdn.example.com/media/photo.jpg'), 'https://cdn.example.com/media/photo.jpg');
  for (const value of [
    'http://cdn.example.com/photo.jpg',
    'https://127.0.0.1/photo.jpg',
    'https://2130706433/photo.jpg',
    'https://127.1/photo.jpg',
    'https://printer.local/photo.jpg',
    'https://service.internal/photo.jpg',
    'https://cdn.example.com:8443/photo.jpg',
    'https://cdn.example.com:/photo.jpg',
    'https://user:pass@cdn.example.com/photo.jpg',
    'https://cdn.example.com/photo.jpg\u202E'
  ]) {
    assert.throws(() => validateInstagramMediaUrl(value));
  }
});

test('Mastodon origin rejects noncanonical and private host forms', () => {
  assert.equal(validateMastodonOrigin('https://mastodon.example.com'), 'https://mastodon.example.com');
  for (const value of [
    'http://mastodon.example',
    'https://127.0.0.1',
    'https://2130706433',
    'https://127.1',
    'https://printer.local',
    'https://service.internal',
    'https://mastodon.example.com:8443',
    'https://mastodon.example.com:',
    'https://user:pass@mastodon.example',
    'https://mastodon.example.com/path',
    'https://mastodon.example.com?token=secret'
  ]) {
    assert.throws(() => validateMastodonOrigin(value));
  }

test('binary social media must match the declared container signature', () => {
  const valid = validateMediaAttachment({
    mediaKind: 'image',
    mimeType: 'image/png',
    mediaBase64: Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0x00]).toString('base64')
  }, 'x');
  valid.bytes.fill(0);
  assert.throws(() => validateMediaAttachment({
    mediaKind: 'image',
    mimeType: 'image/png',
    mediaBase64: Buffer.from('plain-text-not-png').toString('base64')
  }, 'x'), /do not match the declared MIME type/);
});


test('Bluesky credentials reject hidden controls and malformed app passwords', () => {
  assert.deepEqual(
    validateBlueskyCredentials('shraddha.example.com', 'abcd-efgh-ijkl-mnop'),
    { identifier: 'shraddha.example.com', appPassword: 'abcd-efgh-ijkl-mnop' }
  );
  assert.throws(() => validateBlueskyCredentials('shraddha.example.com\u202E', 'abcd-efgh-ijkl-mnop'));
  assert.throws(() => validateBlueskyCredentials('shraddha.example.com', '----'));
  assert.throws(() => validateBlueskyCredentials('shraddha.example.com', 'a'.repeat(65)));
});

});
