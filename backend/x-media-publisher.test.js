import test from 'node:test';
import assert from 'node:assert/strict';
import { publishXVideoOrGifPost } from './x-media-publisher.js';

const TOKEN = 'x-user-access-token-abcdefghijklmnopqrstuvwxyz';

test('X MP4 publisher initializes, appends chunks, finalizes and publishes a video', async () => {
  const previous = globalThis.fetch;
  const calls = [];
  globalThis.fetch = async (url, options) => {
    calls.push({ url: String(url), method: options.method, headers: options.headers, body: options.body });
    const target = String(url);
    if (target.endsWith('/initialize')) return new Response(JSON.stringify({ data: { id: '19000000000000001' } }), { status: 202 });
    if (target.endsWith('/append')) return new Response(null, { status: 204 });
    if (target.endsWith('/finalize')) return new Response(JSON.stringify({ data: { id: '19000000000000001' } }), { status: 200 });
    if (target.endsWith('/2/tweets')) return new Response(JSON.stringify({ data: { id: '19000000000000002' } }), { status: 201 });
    throw new Error('Unexpected X endpoint: ' + target);
  };
  try {
    const result = await publishXVideoOrGifPost({
      mediaKind: 'video', mimeType: 'video/mp4', fileName: 'clip.mp4',
      mediaBase64: (() => { const bytes = Buffer.alloc(24); bytes.write('ftyp', 4, 'ascii'); return bytes.toString('base64'); })()
    }, { platform: 'x', text: 'Video from Shraddha' }, { X_USER_ACCESS_TOKEN: TOKEN });
    assert.equal(result.mediaKind, 'video');
    assert.equal(result.postId, '19000000000000002');
    assert.equal(calls.filter(call => call.url.endsWith('/append')).length, 1);
    assert.ok(calls.every(call => call.headers.authorization === 'Bearer ' + TOKEN));
  } finally { globalThis.fetch = previous; }
});

test('X GIF publisher selects tweet_gif media category', async () => {
  const previous = globalThis.fetch;
  let gifCategory = '';
  let mediaTypeField;
  let statusChecks = 0;
  globalThis.fetch = async (url, options) => {
    const target = String(url);
    if (target === 'https://api.x.com/2/media/upload') {
      gifCategory = options.body.get('media_category');
      mediaTypeField = options.body.get('media_type');
      return new Response(JSON.stringify({ data: { id: '19000000000000011', processing_info: { state: 'pending', check_after_secs: 0 } } }), { status: 202 });
    }
    if (target.includes('command=STATUS')) {
      statusChecks++;
      return new Response(JSON.stringify({ data: { processing_info: { state: 'succeeded' } } }), { status: 200 });
    }
    if (target.endsWith('/2/tweets')) return new Response(JSON.stringify({ data: { id: '19000000000000012' } }), { status: 201 });
    throw new Error('Unexpected X endpoint: ' + target);
  };
  try {
    const result = await publishXVideoOrGifPost({
      mediaKind: 'gif', mimeType: 'image/gif', fileName: 'reaction.gif',
      mediaBase64: Buffer.from('GIF89a0000', 'ascii').toString('base64')
    }, { platform: 'x', text: 'GIF from Shraddha' }, { X_USER_ACCESS_TOKEN: TOKEN });
    assert.equal(gifCategory, 'tweet_gif');
    assert.equal(mediaTypeField, null);
    assert.equal(statusChecks, 1);
    assert.equal(result.mediaKind, 'gif');
    assert.equal(result.postId, '19000000000000012');
  } finally { globalThis.fetch = previous; }
});

test('X media publisher rejects malformed final post identifiers', async () => {
  const previous = globalThis.fetch;
  let calls = 0;
  globalThis.fetch = async url => {
    calls++;
    if (String(url) === 'https://api.x.com/2/media/upload') {
      return new Response(JSON.stringify({ data: { id: '19000000000000021' } }), { status: 202 });
    }
    return new Response(JSON.stringify({ data: { id: 'javascript:alert(1)' } }), { status: 201 });
  };
  try {
    await assert.rejects(() => publishXVideoOrGifPost({
      mediaKind: 'gif', mimeType: 'image/gif', fileName: 'reaction.gif',
      mediaBase64: Buffer.from('GIF89a-small-fixture').toString('base64')
    }, { platform: 'x', text: 'Approved GIF' }, { X_USER_ACCESS_TOKEN: TOKEN }), /valid media post identifier/);
    assert.equal(calls, 2);
  } finally {
    globalThis.fetch = previous;
  }
});

test('X media provider errors redact embedded bearer credentials and URLs', async () => {
  const previous = globalThis.fetch;
  globalThis.fetch = async () => new Response(JSON.stringify({
    errors: [{ message: 'Bearer private-token access_token=hidden-value https://private.example/path' }]
  }), { status: 400 });
  try {
    await assert.rejects(() => publishXVideoOrGifPost({
      mediaKind: 'gif', mimeType: 'image/gif', fileName: 'reaction.gif',
      mediaBase64: Buffer.from('GIF89a-small-fixture').toString('base64')
    }, { platform: 'x', text: 'Approved GIF' }, { X_USER_ACCESS_TOKEN: TOKEN }), error => {
      assert.equal(error.message.includes('private-token'), false);
      assert.equal(error.message.includes('hidden-value'), false);
      assert.equal(error.message.includes('private.example'), false);
      assert.match(error.message, /redacted/);
      return true;
    });
  } finally {
    globalThis.fetch = previous;
  }
});
