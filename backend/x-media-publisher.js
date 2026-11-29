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
