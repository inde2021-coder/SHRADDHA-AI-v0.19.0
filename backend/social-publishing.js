import { isIP } from 'node:net';

const VISIBILITIES = new Set(['public', 'unlisted', 'private', 'direct']);

export function validatePublishIntent(body) {
  if (!body || typeof body !== 'object' || Array.isArray(body)) throw new Error('Invalid publish request');
  if (body.confirmed !== true || typeof body.preview !== 'string' || body.preview !== body.text) {
    throw new Error('Explicit confirmation of the exact post preview is required');
  }
  if (typeof body.text !== 'string' || !body.text.trim() || body.text.length > 5000) {
    throw new Error('Post text must be 1-5000 characters');
  }
  const hasUnsafeTextControl = [...body.text].some(character => {
    const code = character.codePointAt(0);
    if ([9, 10, 13, 0x200C, 0x200D].includes(code)) return false;
    return /[\\p{Cc}\\p{Cf}]/u.test(character);
  });
  if (hasUnsafeTextControl) throw new Error('Post text cannot contain hidden control or direction-formatting characters');
  const platform = String(body.platform || '').toLowerCase();
  if (!['telegram', 'mastodon', 'bluesky', 'linkedin', 'facebook', 'instagram', 'x', 'youtube'].includes(platform)) throw new Error('Unsupported social platform');
  const text = body.text;
  if (platform === 'bluesky' && [...text].length > 300) throw new Error('Bluesky posts must be at most 300 characters');
  if (platform === 'x' && [...text].length > 280) throw new Error('X posts must be at most 280 Unicode code points');
  if (platform === 'linkedin' && text.length > 3000) throw new Error('LinkedIn posts must be at most 3000 characters');
  if (platform === 'youtube') {
    if ([...text].length > 100) throw new Error('YouTube video titles must be at most 100 characters');
    if (String(body.mediaKind || '').toLowerCase() !== 'video') throw new Error('YouTube publishing requires an MP4 video attachment');
    const privacyStatus = String(body.privacyStatus || 'private').toLowerCase();
    if (!['private', 'unlisted', 'public'].includes(privacyStatus)) throw new Error('YouTube privacy must be private, unlisted or public');
    return {
      platform, text, title: text.trim(), mediaKind: 'video',
      mediaUrl: validateInstagramMediaUrl(body.mediaUrl), privacyStatus
    };
  }
  if (platform === 'instagram') {
    if (text.length > 2200) throw new Error('Instagram captions must be at most 2200 characters');
    const mediaKind = String(body.mediaKind || '').toLowerCase();
    if (!['image', 'reel', 'story_image', 'story_video'].includes(mediaKind)) throw new Error('Choose an Instagram image, Reel, or Story media type');
    return { platform, text, mediaKind, mediaUrl: validateInstagramMediaUrl(body.mediaUrl) };
  }
  if (platform === 'facebook' && (body.mediaUrl !== undefined || body.mediaKind !== undefined)) {
    const mediaKind = String(body.mediaKind || '').toLowerCase();
    if (!['image', 'video'].includes(mediaKind)) throw new Error('Choose a Facebook Page image or video post');
    return { platform, text, mediaKind, mediaUrl: validateInstagramMediaUrl(body.mediaUrl) };
  }
  if (body.mediaBase64 !== undefined) {
    if (!['telegram', 'mastodon', 'x'].includes(platform)) throw new Error('Binary media uploads are supported only for Telegram, Mastodon and X image posts');
    if (body.mediaUrl !== undefined) throw new Error('Binary media uploads cannot include a public media URL');
    const mediaKind = String(body.mediaKind || '').toLowerCase();
    if (!['image', 'video', 'gif'].includes(mediaKind)) throw new Error('Choose an image, video or GIF attachment');
    if (platform === 'x' && mediaKind === 'gif' && String(body.mimeType || '').toLowerCase() !== 'image/gif') throw new Error('X GIF posts require an image/gif attachment');
    return { platform, text, mediaKind };
  }
  if (body.mediaUrl !== undefined || body.mediaKind !== undefined) throw new Error('Public media URLs are only supported for Facebook and Instagram');
  return { platform, text };
}

export function validateInstagramMediaUrl(value) {
  if (typeof value !== 'string' || value.length > 2048 || !value.trim() || value !== value.trim() ||
      /[\s\p{Cc}\p{Cf}\\]/u.test(value)) {
    throw new Error('Media URL must be a public HTTPS URL up to 2048 characters');
  }
  let url;
  try { url = new URL(value); } catch { throw new Error('Media URL is invalid'); }
  const host = url.hostname.toLowerCase();
  const authority = value.match(/^https:\/\/([^/?#]+)/i)?.[1] || '';
  const blockedSuffixes = ['.localhost', '.local', '.internal', '.lan', '.home', '.test', '.invalid', '.example'];
  if (url.protocol !== 'https:' || url.username || url.password || url.hash ||
      (url.port && url.port !== '443') || !host.includes('.') || host.endsWith('.') ||
      host.startsWith('[') || isIP(host) !== 0 ||
      blockedSuffixes.some(suffix => host.endsWith(suffix)) ||
      !(authority.toLowerCase() === host || authority.toLowerCase() === host + ':443')) {
    throw new Error('Media URL must use a public HTTPS hostname without credentials, local hosts, IP addresses or nonstandard ports');
  }
  return url.toString();
}

export function validateBlueskyCredentials(identifier, appPassword) {
  if (typeof identifier !== 'string' || identifier.length < 3 || identifier.length > 253 ||
      /[\s\p{Cc}\p{Cf}]/u.test(identifier)) {
    throw new Error('BLUESKY_IDENTIFIER must be a handle or email');
  }
  if (typeof appPassword !== 'string' || appPassword.length < 16 || appPassword.length > 64 ||
      !/^[A-Za-z0-9-]+$/.test(appPassword) ||
      !/^[A-Za-z0-9]{16,64}$/.test(appPassword.replace(/-/g, ''))) {
    throw new Error('BLUESKY_APP_PASSWORD must be a 16-64 character app password');
  }
  return { identifier, appPassword };
}

export function validateLinkedInAuthor(value) {
  if (typeof value !== 'string' || !/^urn:li:(person|organization):[A-Za-z0-9_-]{3,80}$/.test(value)) throw new Error('LINKEDIN_AUTHOR_URN must be a valid person or organization URN');
  return value;
}

export function validateLinkedInVersion(value) {
  if (typeof value !== 'string' || !/^20[0-9]{4}$/.test(value)) throw new Error('LINKEDIN_VERSION must use YYYYMM format');
  const month = Number(value.slice(4, 6));
  if (month < 1 || month > 12) throw new Error('LINKEDIN_VERSION month must be 01-12');
  return value;
}

export function validateMastodonOrigin(value) {
  if (typeof value !== 'string' || value.length > 512 || value !== value.trim() ||
      /[\s\p{Cc}\p{Cf}\\]/u.test(value)) {
    throw new Error('MASTODON_BASE_URL must be a valid HTTPS origin');
  }
  let url;
  try { url = new URL(value); } catch { throw new Error('MASTODON_BASE_URL must be a valid HTTPS origin'); }
  const host = url.hostname.toLowerCase();
  const authority = value.match(/^https:\/\/([^/?#]+)/i)?.[1] || '';
  const blockedSuffixes = ['.localhost', '.local', '.internal', '.lan', '.home', '.test', '.invalid', '.example'];
  if (url.protocol !== 'https:' || url.username || url.password ||
      (url.port && url.port !== '443') || url.search || url.hash ||
      (url.pathname !== '' && url.pathname !== '/') ||
      !host.includes('.') || host.endsWith('.') || host.startsWith('[') || isIP(host) !== 0 ||
      blockedSuffixes.some(suffix => host.endsWith(suffix)) ||
      !(authority.toLowerCase() === host || authority.toLowerCase() === host + ':443')) {
    throw new Error('MASTODON_BASE_URL must be a public HTTPS origin without credentials, path, query, local host, port or IP address');
  }
  return url.origin;
}

export function mastodonVisibility(value) {
  const visibility = String(value || 'unlisted').toLowerCase();
  if (!VISIBILITIES.has(visibility)) throw new Error('MASTODON_VISIBILITY must be public, unlisted, private or direct');
  return visibility;
}

function hasExpectedMediaSignature(mimeType, bytes) {
  const ascii = (offset, value) => offset >= 0 && offset + value.length <= bytes.length &&
    value.split('').every((char, index) => bytes[offset + index] === char.charCodeAt(0));
  switch (mimeType) {
    case 'image/jpeg': return bytes.length >= 3 && bytes[0] === 0xff && bytes[1] === 0xd8 && bytes[2] === 0xff;
    case 'image/png': return bytes.length >= 8 &&
      Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]).equals(bytes.subarray(0, 8));
    case 'image/webp': return bytes.length >= 12 && ascii(0, 'RIFF') && ascii(8, 'WEBP');
    case 'image/gif': return bytes.length >= 6 && (ascii(0, 'GIF87a') || ascii(0, 'GIF89a'));
    case 'video/mp4': return bytes.length >= 8 && ascii(4, 'ftyp');
    case 'video/quicktime': return bytes.length >= 12 && ascii(4, 'ftyp') && ascii(8, 'qt  ');
    default: return false;
  }
}

export function validateMediaAttachment(body, platform) {
  if (!body || typeof body !== 'object') throw new Error('Media request is invalid');
  if (!['telegram', 'mastodon', 'x'].includes(platform)) throw new Error('Media publishing is not enabled for this platform');
  const mimeType = String(body.mimeType || '').toLowerCase();
  const kind = String(body.mediaKind || '').toLowerCase();
  const allowed = kind === 'image'
    ? (platform === 'telegram' || platform === 'x' ? new Set(['image/jpeg', 'image/png']) : new Set(['image/jpeg', 'image/png', 'image/webp']))
    : kind === 'video'
      ? (platform === 'telegram' ? new Set(['video/mp4']) : platform === 'mastodon' ? new Set(['video/mp4', 'video/quicktime']) : platform === 'x' ? new Set(['video/mp4']) : new Set())
      : kind === 'gif' && platform === 'x'
        ? new Set(['image/gif'])
        : new Set();
  if (!allowed.has(mimeType)) throw new Error('Media type and MIME type are not supported');
  if (typeof body.mediaBase64 !== 'string' || body.mediaBase64.length < 8 ||
      body.mediaBase64.length > 11_200_000 || body.mediaBase64.length % 4 !== 0) {
    throw new Error('Media must be valid Base64 and no larger than 8 MiB');
  }
  const bytes = Buffer.from(body.mediaBase64, 'base64');
  try {
    if (bytes.length === 0 || bytes.toString('base64') !== body.mediaBase64) {
      throw new Error('Media must be valid canonical Base64');
    }
    if (!hasExpectedMediaSignature(mimeType, bytes)) {
      throw new Error('Media bytes do not match the declared MIME type');
    }
    const maxBytes = platform === 'x' && kind === 'image' ? 5 * 1024 * 1024 : 8 * 1024 * 1024;
    if (bytes.length < 1 || bytes.length > maxBytes) {
      throw new Error(platform === 'x' && kind === 'image'
        ? 'X image attachments must be no larger than 5 MiB'
        : 'Media must be between 1 byte and 8 MiB in this app flow');
    }
    const extensionByMime = {
      'image/jpeg': 'jpg',
      'image/png': 'png',
      'image/webp': 'webp',
      'image/gif': 'gif',
      'video/mp4': 'mp4',
      'video/quicktime': 'mov'
    };
    const extension = extensionByMime[mimeType];
    if (!extension) throw new Error('Media MIME type has no safe filename extension');
    const suppliedName = typeof body.fileName === 'string' ? body.fileName.trim() : '';
    const safeBaseName = suppliedName
      .replace(/\.[^.]*$/, '')
      .replace(/[^A-Za-z0-9_-]/g, '_')
      .slice(0, 80);
    return { kind, mimeType, bytes, fileName: (safeBaseName || 'upload') + '.' + extension };
  } catch (error) {
    bytes.fill(0);
    throw error;
  }
}

export function validateScheduleIntent(body, now = Date.now()) {
  const intent = validatePublishIntent(body);
  if (intent.platform === 'youtube') throw new Error('YouTube scheduling is not enabled; publish the video directly with the resumable YouTube uploader.');
  if (body.mediaBase64 !== undefined) throw new Error('Binary media uploads cannot be stored in the schedule queue. Use a public HTTPS media URL for Facebook/Instagram or schedule a text-only post.');
  if (['instagram', 'facebook', 'youtube'].includes(intent.platform) && (!intent.mediaKind || !intent.mediaUrl)) throw new Error(intent.platform + ' scheduled media posts require a media type and public HTTPS media URL.');
  if (!['instagram', 'facebook', 'youtube'].includes(intent.platform) && (body.mediaUrl !== undefined || body.mediaKind !== undefined)) throw new Error('Media URL scheduling is currently supported only for Facebook and Instagram.');
  const idempotencyKey = String(body.idempotencyKey || '');
  if (!/^[A-Za-z0-9_-]{16,80}$/.test(idempotencyKey)) throw new Error('idempotencyKey must contain 16-80 safe characters');
  const scheduledAt = String(body.scheduledAt || '');
  if (!/(?:Z|[+-][0-9]{2}:[0-9]{2})$/.test(scheduledAt)) throw new Error('scheduledAt must be an ISO-8601 timestamp with timezone');
  const scheduledAtMs = Date.parse(scheduledAt);
  if (!Number.isFinite(scheduledAtMs) || scheduledAtMs < now + 60_000 || scheduledAtMs > now + 90 * 24 * 60 * 60_000) {
    throw new Error('Schedule time must be at least 1 minute and no more than 90 days in the future');
  }
  return { ...intent, idempotencyKey, scheduledAt: new Date(scheduledAtMs).toISOString(), scheduledAtMs };
}


export function assertSocialPublisherOwner(uid, configuredOwnerUid) {
  const ownerUid = typeof configuredOwnerUid === 'string' ? configuredOwnerUid.trim() : '';
  if (!ownerUid || ownerUid.length > 128) {
    const error = new Error('SOCIAL_PUBLISHER_OWNER_UID must be configured before social publishing is enabled');
    error.statusCode = 503;
    throw error;
  }
  if (typeof uid !== 'string' || !uid || uid !== ownerUid) {
    const error = new Error('This account is not authorized to publish to the configured social accounts');
    error.statusCode = 403;
    throw error;
  }
  return uid;
}
