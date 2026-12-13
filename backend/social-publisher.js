import { randomBytes } from 'node:crypto';
import { pinnedHttpsJsonRequest } from './pinned-https.js';
import { publishXImagePost, publishXVideoOrGifPost } from './x-media-publisher.js';

import {
  validateBlueskyCredentials, validateLinkedInAuthor, validateLinkedInVersion,
  validateMastodonOrigin, mastodonVisibility, validateMediaAttachment
} from './social-publishing.js';

function fail(status, message, extra = {}) {
  const safeMessage = (typeof message === 'string' ? message : 'Social provider request failed')
    .replace(/[\p{Cc}\p{Cf}]/gu, ' ')
    .replace(/\s+/g, ' ')
    .replace(/https?:\/\/[^\s]+/gi, '[URL redacted]')
    .replace(/\b(access[_-]?token|refresh[_-]?token|api[_-]?key|password|secret|authorization)\s*[:=]\s*[^\s,;]+/gi, '$1=[redacted]')
    .replace(/\bBearer\s+[^\s,;]+/gi, 'Bearer [redacted]')
    .trim().slice(0, 240) ||
    'Social provider request failed';
  const error = new Error(safeMessage);
  error.statusCode = status;
  error.details = extra;
  error.ambiguousOutcome = /outcome is unknown|outcome is uncertain|could not be reached/i.test(safeMessage);
  throw error;
}

const MAX_PROVIDER_RESPONSE_BYTES = 64 * 1024;

function isValidProviderToken(value, minLength = 20, maxLength = 8192) {
  return typeof value === 'string' && value.length >= minLength && value.length <= maxLength &&
    /^[!-~]+$/.test(value);
}

function validNumericProviderId(value, maxLength = 64) {
  return (typeof value === 'string' || Number.isSafeInteger(value)) &&
    /^[0-9]{1,64}$/.test(String(value)) && String(value).length <= maxLength;
}

function validBlueskyDid(value) {
  return typeof value === 'string' && value.length <= 256 &&
    /^did:[a-z0-9]+:[A-Za-z0-9._:%-]{3,220}$/.test(value);
}

function validBlueskyRecordUri(value, did) {
  return typeof value === 'string' && value.length <= 1024 &&
    value.startsWith('at://' + did + '/app.bsky.feed.post/') &&
    /^at:\/\/did:[a-z0-9]+:[A-Za-z0-9._:%-]+\/app\.bsky\.feed\.post\/[A-Za-z0-9]+$/.test(value);
}

async function boundedProviderJson(response) {
  const declared = Number(response.headers?.get?.('content-length'));
  if (Number.isFinite(declared) && declared > MAX_PROVIDER_RESPONSE_BYTES) {
    fail(502, 'Social provider returned an oversized response');
  }
  if (!response.body && typeof response.json === 'function') {
    // The pinned Mastodon transport already enforces a byte limit before exposing this parser.
    try {
      const value = await response.json();
      return value && typeof value === 'object' && !Array.isArray(value) ? value : {};
    } catch {
      return {};
    }
  }
  if (!response.body || typeof response.body.getReader !== 'function') {
    fail(502, 'Social provider returned an unsupported response stream');
  }
  const reader = response.body.getReader();
  const chunks = [];
  let total = 0;
  try {
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      total += value.byteLength;
      if (total > MAX_PROVIDER_RESPONSE_BYTES) {
        await reader.cancel().catch(() => {});
        fail(502, 'Social provider returned an oversized response');
      }
      chunks.push(Buffer.from(value));
    }
    const raw = Buffer.concat(chunks, total);
    try {
      const value = JSON.parse(raw.toString('utf8') || '{}');
      return value && typeof value === 'object' && !Array.isArray(value) ? value : {};
    } catch {
      return {};
    } finally {
      raw.fill(0);
    }
  } finally {
    reader.releaseLock();
    chunks.forEach(chunk => chunk.fill(0));
  }
}

/** Provider publisher shared by immediate and scheduled posts. */
export async function publishSocialPost(body, intent, env = process.env, dependencies = {}) {
  if (intent.platform === 'youtube') {
    fail(400, 'YouTube video uploads use the direct resumable publisher; generic social posts cannot publish YouTube videos.');
  }
  if (body.mediaBase64 !== undefined && !['telegram', 'mastodon', 'x'].includes(intent.platform)) {
    fail(400, 'Media publishing is not enabled for this platform.');
  }
  if (body.mediaBase64 !== undefined && intent.platform === 'telegram' && intent.text.length > 1024) {
    fail(400, 'Telegram media captions are limited to 1024 characters.');
  }
  if (intent.platform === 'telegram') {
    const botToken = env.TELEGRAM_BOT_TOKEN || '';
    const chatId = env.TELEGRAM_CHAT_ID || '';
    if (!/^[0-9]+:[A-Za-z0-9_-]{20,}$/.test(botToken) ||
        !(/^-?[0-9]{5,20}$/.test(chatId) || /^@[A-Za-z0-9_]{5,32}$/.test(chatId))) {
      fail(503, 'Telegram bot credentials and destination are not configured on the server');
    }
    if (body.mediaBase64 !== undefined) {
      const media = validateMediaAttachment(body, 'telegram');
      const form = new FormData();
      form.set('chat_id', chatId); form.set('caption', intent.text);
      const mediaBlob = new Blob([media.bytes], { type: media.mimeType });
      media.bytes.fill(0);
      form.set(media.kind === 'video' ? 'video' : 'photo', mediaBlob, media.fileName);
      let upstream;
      try {
        upstream = await fetch(`https://api.telegram.org/bot${botToken}/${media.kind === 'video' ? 'sendVideo' : 'sendPhoto'}`, {
          redirect: 'error',
          method: 'POST', body: form, signal: AbortSignal.timeout(45000)
        });
      } catch { fail(502, 'Telegram media upload could not be reached'); }
      const result = await boundedProviderJson(upstream);
      if (!upstream.ok || result.ok !== true) fail(502, 'Telegram did not accept the media post');
      return { ok: true, platform: 'telegram', mediaKind: media.kind, messageId: validNumericProviderId(result.result?.message_id) ? String(result.result.message_id) : null, confirmedPreview: true };
    }
    let upstream;
    try {
      upstream = await fetch(`https://api.telegram.org/bot${botToken}/sendMessage`, {
        redirect: 'error',
        method: 'POST', headers: { 'content-type': 'application/json' }, signal: AbortSignal.timeout(15000),
        body: JSON.stringify({ chat_id: chatId, text: intent.text, disable_web_page_preview: true })
      });
    } catch { fail(502, 'Telegram service could not be reached'); }
    const result = await boundedProviderJson(upstream);
    if (!upstream.ok || result.ok !== true) fail(502, 'Telegram did not accept the post');
    return { ok: true, platform: 'telegram', messageId: result.result?.message_id || null, confirmedPreview: true };
  }

  if (intent.platform === 'facebook') {
    const pageId = env.FACEBOOK_PAGE_ID || '';
    const accessToken = env.FACEBOOK_PAGE_ACCESS_TOKEN || '';
    const version = env.META_GRAPH_API_VERSION || 'v24.0';
    if (!/^[0-9]{5,40}$/.test(pageId) || !isValidProviderToken(accessToken) || !/^v[0-9]{1,2}\.[0-9]$/.test(version)) {
      fail(503, 'Facebook Page ID, Page access token and Meta Graph API version are not configured correctly');
    }
    let upstream;
    try {
      const endpoint = intent.mediaKind === 'video' ? 'videos' : intent.mediaKind === 'image' ? 'photos' : 'feed';
      const form = new URLSearchParams({ access_token: accessToken });
      if (intent.mediaKind === 'video') {
        form.set('file_url', intent.mediaUrl);
        form.set('description', intent.text);
      } else if (intent.mediaKind === 'image') {
        form.set('url', intent.mediaUrl);
        form.set('caption', intent.text);
      } else {
        form.set('message', intent.text);
      }
      upstream = await fetch(`https://graph.facebook.com/${version}/${pageId}/${endpoint}`, {
        redirect: 'error',
        method: 'POST', headers: { 'content-type': 'application/x-www-form-urlencoded' },
        body: form, signal: AbortSignal.timeout(intent.mediaKind === 'video' ? 90000 : 30000)
      });
    } catch { fail(502, 'Facebook Graph API could not be reached'); }
    const result = await boundedProviderJson(upstream);
    const postId = result.post_id || result.id;
    if (!upstream.ok || typeof postId !== 'string') fail(502, result.error?.message || 'Facebook did not accept the Page post');
    return { ok: true, platform: 'facebook', mediaKind: intent.mediaKind || null, postId, confirmedPreview: true };
  }

  if (intent.platform === 'instagram') {
    const accountId = env.INSTAGRAM_ACCOUNT_ID || '';
    const accessToken = env.INSTAGRAM_ACCESS_TOKEN || '';
    const version = env.META_GRAPH_API_VERSION || 'v24.0';
    if (!/^[0-9]{5,40}$/.test(accountId) || !isValidProviderToken(accessToken) || !/^v[0-9]{1,2}\.[0-9]$/.test(version)) {
      fail(503, 'Instagram professional account ID, access token and Meta Graph API version are not configured correctly');
    }
    const isVideo = intent.mediaKind === 'reel' || intent.mediaKind === 'story_video';
    const mediaType = intent.mediaKind.startsWith('story_') ? 'STORIES' : intent.mediaKind === 'reel' ? 'REELS' : null;
    const params = new URLSearchParams({ access_token: accessToken, caption: intent.text });
    params.set(isVideo ? 'video_url' : 'image_url', intent.mediaUrl);
    if (mediaType) params.set('media_type', mediaType);
    if (intent.mediaKind === 'reel') params.set('share_to_feed', 'true');
    let create;
    try {
      create = await fetch(`https://graph.facebook.com/${version}/${accountId}/media`, {
        redirect: 'error',
        method: 'POST', headers: { 'content-type': 'application/x-www-form-urlencoded' },
        body: params, signal: AbortSignal.timeout(20000)
      });
    } catch { fail(502, 'Instagram media container could not be created'); }
    const container = await boundedProviderJson(create);
    if (!create.ok || typeof container.id !== 'string') fail(502, container.error?.message || 'Instagram did not accept the media container');
    if (isVideo) {
      let ready = false;
      for (let attempt = 0; attempt < 20; attempt++) {
        await new Promise(resolve => setTimeout(resolve, 3000));
        let poll;
        try {
          poll = await fetch(`https://graph.facebook.com/${version}/${container.id}?fields=status_code&access_token=${encodeURIComponent(accessToken)}`, {
            redirect: 'error',
            signal: AbortSignal.timeout(15000)
          });
        } catch { fail(502, 'Instagram video processing status could not be checked; do not blindly retry this container'); }
        const state = await boundedProviderJson(poll);
        if (!poll.ok || state.status_code === 'ERROR' || state.status_code === 'EXPIRED') fail(502, state.error?.message || 'Instagram video processing failed');
        if (state.status_code === 'FINISHED') { ready = true; break; }
      }
      if (!ready) fail(504, 'Instagram video is still processing. Check the account before retrying.');
    }
    let publish;
    try {
      publish = await fetch(`https://graph.facebook.com/${version}/${accountId}/media_publish`, {
        redirect: 'error',
        method: 'POST', headers: { 'content-type': 'application/x-www-form-urlencoded' },
        body: new URLSearchParams({ creation_id: container.id, access_token: accessToken }),
        signal: AbortSignal.timeout(20000)
      });
    } catch { fail(502, 'Instagram publish request outcome is unknown; check the account before retrying'); }
    const result = await boundedProviderJson(publish);
    if (!publish.ok || typeof result.id !== 'string') fail(502, result.error?.message || 'Instagram did not publish the media');
    return { ok: true, platform: 'instagram', mediaKind: intent.mediaKind, postId: result.id, confirmedPreview: true };
  }

  if (intent.platform === 'bluesky') {
    const credentials = (() => {
      try { return validateBlueskyCredentials(env.BLUESKY_IDENTIFIER || '', env.BLUESKY_APP_PASSWORD || ''); }
      catch (error) { fail(503, error.message); }
    })();
    try {
      const login = await fetch('https://bsky.social/xrpc/com.atproto.server.createSession', {
        redirect: 'error',
        method: 'POST', headers: { 'content-type': 'application/json' }, signal: AbortSignal.timeout(15000),
        body: JSON.stringify({ identifier: credentials.identifier, password: credentials.appPassword })
      });
      const session = await boundedProviderJson(login);
      if (!login.ok || !isValidProviderToken(session.accessJwt) || !validBlueskyDid(session.did)) {
        fail(502, 'Bluesky authentication failed; check the app password and identifier');
      }
      const post = await fetch('https://bsky.social/xrpc/com.atproto.repo.createRecord', {
        redirect: 'error',
        method: 'POST', headers: { authorization: 'Bearer ' + session.accessJwt, 'content-type': 'application/json' },
        signal: AbortSignal.timeout(15000),
        body: JSON.stringify({ repo: session.did, collection: 'app.bsky.feed.post', record: { '$type': 'app.bsky.feed.post', text: intent.text, createdAt: new Date().toISOString() } })
      });
      const result = await boundedProviderJson(post);
      if (!post.ok || !validBlueskyRecordUri(result.uri, session.did)) {
        fail(502, 'Bluesky did not return a valid post reference');
      }
      return { ok: true, platform: 'bluesky', postId: result.uri, url: result.uri, confirmedPreview: true };
    } catch (error) {
      if (error.statusCode) throw error;
      fail(502, 'Bluesky service could not be reached');
    }
  }

  if (intent.platform === 'x' && body.mediaBase64 !== undefined) {
    if (intent.mediaKind === 'video' || intent.mediaKind === 'gif') return publishXVideoOrGifPost(body, intent, env);
    return publishXImagePost(body, intent, env);
  }

  if (intent.platform === 'x') {
    const accessToken = env.X_USER_ACCESS_TOKEN || '';
    if (!isValidProviderToken(accessToken)) {
      fail(503, 'X_USER_ACCESS_TOKEN must be configured as an OAuth 2.0 user access token with tweet.write permission');
    }
    let upstream;
    try {
      upstream = await fetch('https://api.x.com/2/tweets', {
        redirect: 'error',
        method: 'POST',
        headers: { authorization: 'Bearer ' + accessToken, 'content-type': 'application/json' },
        signal: AbortSignal.timeout(20000),
        body: JSON.stringify({ text: intent.text })
      });
    } catch {
      fail(502, 'X publish outcome is unknown; inspect the X account before creating another request');
    }
    const result = await boundedProviderJson(upstream);
    const postId = result.data?.id;
    if (!upstream.ok || !validNumericProviderId(postId)) {
      fail(502, result.errors?.[0]?.message || 'X did not accept the post', { status: upstream.status });
    }
    return { ok: true, platform: 'x', postId, url: 'https://x.com/i/web/status/' + postId, confirmedPreview: true };
  }

  if (intent.platform === 'linkedin') {
    const accessToken = env.LINKEDIN_ACCESS_TOKEN || '';
    let author, version;
    try { author = validateLinkedInAuthor(env.LINKEDIN_AUTHOR_URN || ''); version = validateLinkedInVersion(env.LINKEDIN_VERSION || ''); }
    catch (error) { fail(503, error.message); }
    if (!isValidProviderToken(accessToken)) fail(503, 'LINKEDIN_ACCESS_TOKEN is not configured on the server');
    let upstream;
    try {
      upstream = await fetch('https://api.linkedin.com/rest/posts', {
        redirect: 'error',
        method: 'POST',
        headers: { authorization: 'Bearer ' + accessToken, 'content-type': 'application/json', 'Linkedin-Version': version, 'X-Restli-Protocol-Version': '2.0.0' },
        signal: AbortSignal.timeout(20000),
        body: JSON.stringify({ author, commentary: intent.text, visibility: 'PUBLIC', distribution: { feedDistribution: 'MAIN_FEED', targetEntities: [], thirdPartyDistributionChannels: [] }, lifecycleState: 'PUBLISHED', isReshare: false })
      });
    } catch { fail(502, 'LinkedIn service could not be reached'); }
    const result = await boundedProviderJson(upstream);
    const postId = upstream.headers.get('x-restli-id') || result.id || result.urn;
    if (!upstream.ok || typeof postId !== 'string') fail(502, 'LinkedIn did not accept the post', { status: upstream.status });
    return { ok: true, platform: 'linkedin', postId, confirmedPreview: true };
  }

  const base = env.MASTODON_BASE_URL || '';
  const accessToken = env.MASTODON_ACCESS_TOKEN || '';
  if (!base || !isValidProviderToken(accessToken)) fail(503, 'Mastodon server URL and access token are not configured on the server');
  let origin, visibility;
  try { origin = validateMastodonOrigin(base); visibility = mastodonVisibility(env.MASTODON_VISIBILITY); }
  catch (error) { fail(503, error.message); }
  const mastodonRequest = dependencies.mastodonRequest || pinnedHttpsJsonRequest;
  let mediaId;
  let mediaKind;
  if (body.mediaBase64 !== undefined) {
    const media = validateMediaAttachment(body, 'mastodon');
    const boundary = 'shraddha-' + randomBytes(18).toString('hex');
    const prefix = Buffer.from(`--${boundary}\r\nContent-Disposition: form-data; name="file"; filename="${media.fileName}"\r\nContent-Type: ${media.mimeType}\r\n\r\n`);
    const suffix = Buffer.from(`\r\n--${boundary}--\r\n`);
    const uploadBody = Buffer.concat([prefix, media.bytes, suffix]);
    media.bytes.fill(0);
    let upload;
    try {
      upload = await mastodonRequest(origin + '/api/v2/media', {
        maxResponseBytes: MAX_PROVIDER_RESPONSE_BYTES,
        method: 'POST',
        headers: { authorization: 'Bearer ' + accessToken, 'content-type': 'multipart/form-data; boundary=' + boundary, 'content-length': String(uploadBody.length) },
        body: uploadBody,
        timeoutMs: 45000
      });
    } catch {
      fail(502, 'Mastodon media upload could not be reached; check account before retrying');
    } finally {
      uploadBody.fill(0);
    }
    const uploaded = await boundedProviderJson(upload);
    if (!upload.ok || typeof uploaded.id !== 'string') fail(502, 'Mastodon did not accept the media upload');
    mediaId = uploaded.id; mediaKind = media.kind;
  }
  let upstream;
  try {
    upstream = await mastodonRequest(origin + '/api/v1/statuses', {
      maxResponseBytes: MAX_PROVIDER_RESPONSE_BYTES,
      method: 'POST',
      headers: { authorization: 'Bearer ' + accessToken, 'content-type': 'application/json' },
      body: JSON.stringify({ status: intent.text, visibility, ...(mediaId ? { media_ids: [mediaId] } : {}) }),
      timeoutMs: 20000
    });
  } catch { fail(502, 'Mastodon service could not be reached; check account before retrying'); }
  const result = await boundedProviderJson(upstream);
  if (!upstream.ok || typeof result.id !== 'string') fail(502, 'Mastodon did not accept the post');
  return { ok: true, platform: 'mastodon', ...(mediaKind ? { mediaKind } : {}), postId: result.id, url: typeof result.url === 'string' ? result.url : '', visibility, confirmedPreview: true };
}
