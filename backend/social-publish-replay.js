import { createHash } from 'node:crypto';

const REQUEST_ID = /^[A-Za-z0-9_-]{16,80}$/;

export function isValidSocialPublishRequestId(value) {
  return typeof value === 'string' && REQUEST_ID.test(value);
}

/**
 * Fingerprint the exact provider-visible post intent without storing the post
 * text or media bytes in the replay collection. The digest is one-way.
 */
export function socialPublishFingerprint(intent, body = {}) {
  if (!intent || typeof intent.platform !== 'string' || typeof intent.text !== 'string') {
    throw new TypeError('A validated social publish intent is required');
  }
  const canonical = JSON.stringify({
    platform: intent.platform,
    text: intent.text,
    mediaKind: intent.mediaKind || null,
    mediaUrl: intent.mediaUrl || null,
    mediaBase64: typeof body.mediaBase64 === 'string' ? body.mediaBase64 : null,
    mimeType: typeof body.mimeType === 'string' ? body.mimeType : null,
    fileName: typeof body.fileName === 'string' ? body.fileName : null
  });
  return createHash('sha256').update(canonical).digest('hex');
}
