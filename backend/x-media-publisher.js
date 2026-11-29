import { validateMediaAttachment } from './social-publishing.js';

function fail(status, message) {
  const error = new Error(message);
  error.statusCode = status;
  throw error;
}

/**
 * Publish an approved X image post using the official v2 media upload and
 * tweet endpoints. OAuth credentials remain server-side. The upload is
 * deliberately image-only and bounded by validateMediaAttachment (8 MiB).
 */
export async function publishXImagePost(body, intent, env = process.env) {
  const accessToken = env.X_USER_ACCESS_TOKEN || '';
  if (accessToken.length < 20 || accessToken.length > 8192 || /\\s/.test(accessToken)) {
    fail(503, 'X_USER_ACCESS_TOKEN must be configured with media.write and tweet.write permissions');
  }
  const media = validateMediaAttachment(body, 'x');
  const form = new FormData();
  form.set('media', new Blob([media.bytes], { type: media.mimeType }), media.fileName);
  form.set('media_category', 'tweet_image');
  form.set('media_type', media.mimeType);
  let upload;
  try {
    upload = await fetch('https://api.x.com/2/media/upload', {
      redirect: 'error',
      method: 'POST',
      headers: { authorization: 'Bearer ' + accessToken },
      body: form,
      signal: AbortSignal.timeout(45000)
    });
  } catch {
    fail(502, 'X media upload outcome is unknown; inspect the account before retrying');
  }
  const uploaded = await upload.json().catch(() => ({}));
  const mediaId = uploaded.data?.id;
  if (!upload.ok || typeof mediaId !== 'string' || !/^[0-9]{1,40}$/.test(mediaId)) {
    fail(502, uploaded.errors?.[0]?.message || 'X did not accept the image upload');
  }

  let publish;
  try {
    publish = await fetch('https://api.x.com/2/tweets', {
      redirect: 'error',
      method: 'POST',
      headers: {
        authorization: 'Bearer ' + accessToken,
        'content-type': 'application/json'
      },
      body: JSON.stringify({ text: intent.text, media: { media_ids: [mediaId] } }),
      signal: AbortSignal.timeout(20000)
    });
  } catch {
    fail(502, 'X image post outcome is unknown; inspect the account before retrying');
  }
  const result = await publish.json().catch(() => ({}));
  const postId = result.data?.id;
  if (!publish.ok || typeof postId !== 'string') {
    fail(502, result.errors?.[0]?.message || 'X did not accept the image post');
  }
  return {
    ok: true,
    platform: 'x',
    mediaKind: 'image',
    postId,
    url: 'https://x.com/i/web/status/' + postId,
    confirmedPreview: true
  };
}


/** Chunked X API v2 publisher for approved MP4 video and animated GIF posts. */
export async function publishXVideoOrGifPost(body, intent, env = process.env) {
  const accessToken = env.X_USER_ACCESS_TOKEN || '';
  if (accessToken.length < 20 || accessToken.length > 8192 || /\\s/.test(accessToken)) {
    fail(503, 'X_USER_ACCESS_TOKEN must be an OAuth 2.0 user token with media.write and tweet.write scopes');
  }
  const media = validateMediaAttachment(body, 'x');
  if (!['video', 'gif'].includes(media.kind)) fail(400, 'Choose an MP4 video or GIF for this X upload.');
  const category = media.kind === 'gif' ? 'tweet_gif' : 'tweet_video';
  const endpoint = 'https://api.x.com/2/media/upload';
  const initUrl = new URL(endpoint);
  initUrl.searchParams.set('command', 'INIT');
  initUrl.searchParams.set('media_type', media.mimeType);
  initUrl.searchParams.set('total_bytes', String(media.bytes.length));
  initUrl.searchParams.set('media_category', category);
  let init;
  try {
    init = await fetch(initUrl, { method: 'POST', redirect: 'error', headers: { authorization: 'Bearer ' + accessToken }, signal: AbortSignal.timeout(20000) });
  } catch { fail(502, 'X media initialization outcome is unknown; inspect the account before retrying'); }
  const initialized = await init.json().catch(() => ({}));
  const mediaId = initialized.data?.id;
  if (!init.ok || typeof mediaId !== 'string' || !/^[0-9]{1,40}$/.test(mediaId)) fail(502, initialized.errors?.[0]?.message || 'X did not initialize the media upload');

  const chunkSize = 4 * 1024 * 1024;
  for (let offset = 0, segment = 0; offset < media.bytes.length; offset += chunkSize, segment++) {
    const chunk = media.bytes.subarray(offset, Math.min(offset + chunkSize, media.bytes.length));
    const form = new FormData();
    form.set('command', 'APPEND'); form.set('media_id', mediaId); form.set('segment_index', String(segment));
    form.set('media', new Blob([chunk], { type: 'application/octet-stream' }), 'chunk');
    let appended;
    try {
      appended = await fetch(endpoint, { method: 'POST', redirect: 'error', headers: { authorization: 'Bearer ' + accessToken }, body: form, signal: AbortSignal.timeout(30000) });
    } catch { fail(502, 'X media chunk outcome is unknown; inspect the account before retrying'); }
    if (!appended.ok) fail(502, (await appended.text().catch(() => '')).slice(0, 300) || 'X rejected a media upload chunk');
  }

  const finalizeUrl = new URL(endpoint);
  finalizeUrl.searchParams.set('command', 'FINALIZE'); finalizeUrl.searchParams.set('media_id', mediaId);
  let finalized;
  try {
    finalized = await fetch(finalizeUrl, { method: 'POST', redirect: 'error', headers: { authorization: 'Bearer ' + accessToken }, signal: AbortSignal.timeout(20000) });
  } catch { fail(502, 'X media finalization outcome is unknown; inspect the account before retrying'); }
  let finalData = await finalized.json().catch(() => ({}));
  if (!finalized.ok) fail(502, finalData.errors?.[0]?.message || 'X could not finalize the media upload');
  let processing = finalData.data?.processing_info;
  for (let attempt = 0; processing && processing.state !== 'succeeded' && attempt < 12; attempt++) {
    if (processing.state === 'failed') fail(502, processing.error?.message || 'X media processing failed');
    await new Promise(resolve => setTimeout(resolve, Math.min(Math.max(Number(processing.check_after_secs) || 1, 1), 5) * 1000));
    const statusUrl = new URL(endpoint);
    statusUrl.searchParams.set('command', 'STATUS'); statusUrl.searchParams.set('media_id', mediaId);
    let status;
    try { status = await fetch(statusUrl, { method: 'GET', redirect: 'error', headers: { authorization: 'Bearer ' + accessToken }, signal: AbortSignal.timeout(15000) }); }
    catch { fail(502, 'X media processing status is unknown; inspect the account before retrying'); }
    const statusData = await status.json().catch(() => ({}));
    if (!status.ok) fail(502, statusData.errors?.[0]?.message || 'X media status check failed');
    processing = statusData.data?.processing_info;
  }
  if (processing && processing.state !== 'succeeded') fail(504, 'X is still processing the media. Check the account before retrying.');

  let publish;
  try {
    publish = await fetch('https://api.x.com/2/tweets', { method: 'POST', redirect: 'error',
      headers: { authorization: 'Bearer ' + accessToken, 'content-type': 'application/json' },
      body: JSON.stringify({ text: intent.text, media: { media_ids: [mediaId] } }), signal: AbortSignal.timeout(20000) });
  } catch { fail(502, 'X post outcome is unknown; inspect the account before retrying'); }
  const result = await publish.json().catch(() => ({}));
  const postId = result.data?.id;
  if (!publish.ok || typeof postId !== 'string') fail(502, result.errors?.[0]?.message || 'X did not accept the media post');
  return { ok: true, platform: 'x', mediaKind: media.kind, postId, url: 'https://x.com/i/web/status/' + postId, confirmedPreview: true };
}
