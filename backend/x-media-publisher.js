import { validateMediaAttachment } from './social-publishing.js';

function fail(status, message) {
  const safeMessage = (typeof message === 'string' ? message : 'X media request failed')
    .replace(/[\p{Cc}\p{Cf}]/gu, ' ')
    .replace(/\s+/g, ' ')
    .replace(/https?:\/\/[^\s]+/gi, '[URL redacted]')
    .replace(/\b(access[_-]?token|refresh[_-]?token|api[_-]?key|password|secret|authorization)\s*[:=]\s*[^\s,;]+/gi, '$1=[redacted]')
    .replace(/\bBearer\s+[^\s,;]+/gi, 'Bearer [redacted]')
    .trim().slice(0, 240) || 'X media request failed';
  const error = new Error(safeMessage);
  error.statusCode = status;
  throw error;
}

function isValidXAccessToken(value) {
  return typeof value === 'string' && value.length >= 20 && value.length <= 8192 &&
    /^[!-~]+$/.test(value);
}

const MAX_X_PROVIDER_RESPONSE_BYTES = 64 * 1024;

async function readBoundedResponse(response, maxBytes = MAX_X_PROVIDER_RESPONSE_BYTES) {
  const declared = Number(response.headers?.get?.('content-length'));
  if (Number.isFinite(declared) && declared > maxBytes) {
    fail(502, 'X returned an oversized provider response');
  }
  const chunks = [];
  let total = 0;
  let reader = null;
  const append = chunk => {
    const bytes = Buffer.from(chunk);
    if (total + bytes.length > maxBytes) {
      bytes.fill(0);
      fail(502, 'X returned an oversized provider response');
    }
    total += bytes.length;
    chunks.push(bytes);
  };
  try {
    if (response.body?.getReader) {
      reader = response.body.getReader();
      while (true) {
        const { done, value } = await reader.read();
        if (done) break;
        append(value);
      }
    } else if (response.body?.[Symbol.asyncIterator]) {
      for await (const chunk of response.body) append(chunk);
    } else if (typeof response.text === 'function') {
      append(await response.text());
    } else {
      fail(502, 'X returned an unreadable provider response');
    }
    return Buffer.concat(chunks, total);
  } catch (error) {
    await reader?.cancel?.().catch(() => {});
    throw error;
  } finally {
    reader?.releaseLock?.();
    chunks.forEach(chunk => chunk.fill(0));
  }
}

async function boundedJson(response) {
  const bytes = await readBoundedResponse(response);
  try {
    const value = JSON.parse(bytes.toString('utf8') || '{}');
    if (!value || typeof value !== 'object' || Array.isArray(value)) {
      fail(502, 'X returned an invalid provider response');
    }
    return value;
  } catch (error) {
    if (error?.statusCode) throw error;
    fail(502, 'X returned an invalid provider response');
  } finally {
    bytes.fill(0);
  }
}

async function boundedText(response, maxBytes = 8 * 1024) {
  const bytes = await readBoundedResponse(response, maxBytes);
  try { return bytes.toString('utf8').slice(0, maxBytes); }
  finally { bytes.fill(0); }
}

/**
 * Publish an approved X image post using the official v2 media upload and
 * tweet endpoints. OAuth credentials remain server-side. Image uploads are
 * bounded by validateMediaAttachment (8 MiB).
 */
export async function publishXImagePost(body, intent, env = process.env) {
  const accessToken = env.X_USER_ACCESS_TOKEN || '';
  if (!isValidXAccessToken(accessToken)) {
    fail(503, 'X_USER_ACCESS_TOKEN must be configured with media.write and tweet.write permissions');
  }
  const media = validateMediaAttachment(body, 'x');
  try {
    const form = new FormData();
    const uploadBlob = new Blob([media.bytes], { type: media.mimeType });
    media.bytes.fill(0);
    form.set('media', uploadBlob, media.fileName);
    form.set('media_category', 'tweet_image');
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
    const uploaded = await boundedJson(upload);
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
    const result = await boundedJson(publish);
    const postId = result.data?.id;
    if (!publish.ok || typeof postId !== 'string' || !/^[0-9]{1,40}$/.test(postId)) {
      fail(502, result.errors?.[0]?.message || 'X did not return a valid image post identifier');
    }
    return {
      ok: true,
      platform: 'x',
      mediaKind: 'image',
      postId,
      url: 'https://x.com/i/web/status/' + postId,
      confirmedPreview: true
    };
  } finally {
    media.bytes.fill(0);
  }
}

async function waitForXMediaProcessing(endpoint, mediaId, processing, accessToken, label) {
  for (let attempt = 0; processing && processing.state !== 'succeeded' && attempt < 12; attempt++) {
    if (processing.state === 'failed') fail(502, processing.error?.message || 'X ' + label + ' processing failed');
    await new Promise(resolve => setTimeout(resolve, Math.min(Math.max(Number(processing.check_after_secs) || 1, 1), 30) * 1000));
    const statusUrl = new URL(endpoint);
    statusUrl.searchParams.set('command', 'STATUS');
    statusUrl.searchParams.set('media_id', mediaId);
    let status;
    try {
      status = await fetch(statusUrl, {
        method: 'GET', redirect: 'error',
        headers: { authorization: 'Bearer ' + accessToken },
        signal: AbortSignal.timeout(15000)
      });
    } catch { fail(502, 'X ' + label + ' processing status is unknown; inspect the account before retrying'); }
    const statusData = await boundedJson(status);
    if (!status.ok) fail(502, statusData.errors?.[0]?.message || 'X ' + label + ' status check failed');
    if (!statusData.data?.processing_info || typeof statusData.data.processing_info.state !== 'string') {
      fail(502, 'X ' + label + ' status response omitted processing state; inspect the account before retrying');
    }
    processing = statusData.data.processing_info;
  }
  if (processing && processing.state !== 'succeeded') {
    fail(504, 'X is still processing the ' + label + '. Check the account before retrying.');
  }
}

/** X API v2 media upload for approved MP4 video and animated GIF posts. */
export async function publishXVideoOrGifPost(body, intent, env = process.env) {
  const accessToken = env.X_USER_ACCESS_TOKEN || '';
  if (!isValidXAccessToken(accessToken)) {
    fail(503, 'X_USER_ACCESS_TOKEN must be an OAuth 2.0 user token with media.write and tweet.write scopes');
  }
  const media = validateMediaAttachment(body, 'x');
  try {
  if (!['video', 'gif'].includes(media.kind)) fail(400, 'Choose an MP4 video or GIF for this X upload.');
  const endpoint = 'https://api.x.com/2/media/upload';
  let mediaId;

  if (media.kind === 'gif') {
    // GIFs use the regular v2 media upload endpoint (tweet_gif category).
    const form = new FormData();
    form.set('media', new Blob([media.bytes], { type: media.mimeType }), media.fileName);
    form.set('media_category', 'tweet_gif');
    let upload;
    try {
      upload = await fetch(endpoint, {
        method: 'POST', redirect: 'error',
        headers: { authorization: 'Bearer ' + accessToken },
        body: form, signal: AbortSignal.timeout(45000)
      });
    } catch { fail(502, 'X GIF upload outcome is unknown; inspect the account before retrying'); }
    const uploaded = await boundedJson(upload);
    mediaId = uploaded.data?.id;
    if (!upload.ok || typeof mediaId !== 'string' || !/^[0-9]{1,40}$/.test(mediaId)) {
      fail(502, uploaded.errors?.[0]?.message || 'X did not accept the GIF upload');
    }
    await waitForXMediaProcessing(endpoint, mediaId, uploaded.data?.processing_info, accessToken, 'GIF');
  } else {
    // The current X API v2 protocol uses dedicated initialize/append/finalize paths.
    let initialized;
    try {
      const init = await fetch(endpoint + '/initialize', {
        method: 'POST', redirect: 'error',
        headers: { authorization: 'Bearer ' + accessToken, 'content-type': 'application/json' },
        body: JSON.stringify({
          media_type: 'video/mp4',
          total_bytes: media.bytes.length,
          media_category: 'tweet_video'
        }),
        signal: AbortSignal.timeout(20000)
      });
      initialized = await boundedJson(init);
      if (!init.ok) fail(502, initialized.errors?.[0]?.message || 'X did not initialize the video upload');
    } catch (error) {
      if (error.statusCode) throw error;
      fail(502, 'X video initialization outcome is unknown; inspect the account before retrying');
    }
    mediaId = initialized.data?.id;
    if (typeof mediaId !== 'string' || !/^[0-9]{1,40}$/.test(mediaId)) fail(502, 'X returned an invalid video media ID');

    const chunkSize = 4 * 1024 * 1024;
    for (let offset = 0, segment = 0; offset < media.bytes.length; offset += chunkSize, segment++) {
      const chunk = media.bytes.subarray(offset, Math.min(offset + chunkSize, media.bytes.length));
      const form = new FormData();
      form.set('segment_index', String(segment));
      form.set('media', new Blob([chunk], { type: 'application/octet-stream' }), 'chunk');
      let appended;
      try {
        appended = await fetch(endpoint + '/' + encodeURIComponent(mediaId) + '/append', {
          method: 'POST', redirect: 'error',
          headers: { authorization: 'Bearer ' + accessToken },
          body: form, signal: AbortSignal.timeout(30000)
        });
      } catch { fail(502, 'X video chunk outcome is unknown; inspect the account before retrying'); }
      if (!appended.ok) fail(502, (await boundedText(appended).catch(() => '')).slice(0, 300) || 'X rejected a video upload chunk');
    }

    let finalized;
    try {
      finalized = await fetch(endpoint + '/' + encodeURIComponent(mediaId) + '/finalize', {
        method: 'POST', redirect: 'error',
        headers: { authorization: 'Bearer ' + accessToken },
        signal: AbortSignal.timeout(20000)
      });
    } catch { fail(502, 'X video finalization outcome is unknown; inspect the account before retrying'); }
    const finalData = await boundedJson(finalized);
    if (!finalized.ok) fail(502, finalData.errors?.[0]?.message || 'X could not finalize the video upload');

    await waitForXMediaProcessing(endpoint, mediaId, finalData.data?.processing_info, accessToken, 'video');
  }

  let publish;
  try {
    publish = await fetch('https://api.x.com/2/tweets', {
      method: 'POST', redirect: 'error',
      headers: { authorization: 'Bearer ' + accessToken, 'content-type': 'application/json' },
      body: JSON.stringify({ text: intent.text, media: { media_ids: [mediaId] } }),
      signal: AbortSignal.timeout(20000)
    });
  } catch { fail(502, 'X post outcome is unknown; inspect the account before retrying'); }
  const result = await boundedJson(publish);
  const postId = result.data?.id;
  if (!publish.ok || typeof postId !== 'string' || !/^[0-9]{1,40}$/.test(postId)) {
    fail(502, result.errors?.[0]?.message || 'X did not return a valid media post identifier');
  }
  return { ok: true, platform: 'x', mediaKind: media.kind, postId, url: 'https://x.com/i/web/status/' + postId, confirmedPreview: true };
  } finally {
    media.bytes.fill(0);
  }
}
