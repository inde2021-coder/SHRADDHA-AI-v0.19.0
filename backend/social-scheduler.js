import { randomUUID } from 'node:crypto';
import { isIP } from 'node:net';
import { validateScheduleIntent } from './social-publishing.js';

const DISPATCH_LEASE_MS = 5 * 60 * 1000;
const SUPPORTED_PLATFORMS = new Set([
  'telegram', 'mastodon', 'bluesky', 'linkedin', 'facebook', 'instagram', 'x'
]);

const RESULT_STRING_LIMITS = Object.freeze({
  platform: 24,
  postId: 512,
  url: 2048,
  messageId: 128,
  mediaKind: 24
});

function boundedStoredText(value, maxLength) {
  return typeof value === 'string' && value.length <= maxLength &&
    !/[\p{Cc}\p{Cf}]/u.test(value) ? value : '';
}

function trustedProviderResultUrl(value, platform) {
  if (typeof value !== 'string' || value.length < 8 || value.length > 2048 ||
      /[\s\p{Cc}\p{Cf}\\]/u.test(value)) return '';
  if (platform === 'bluesky') {
    return /^at:\/\/did:[a-z0-9]+:[A-Za-z0-9._:%-]+\/app\.bsky\.feed\.post\/[A-Za-z0-9]+$/.test(value)
      ? value : '';
  }
  try {
    const url = new URL(value);
    const host = url.hostname.toLowerCase();
    const blocked = ['.localhost', '.local', '.internal', '.lan', '.home', '.test', '.invalid', '.example'];
    const allowedHosts = {
      x: ['x.com', 'www.x.com', 'twitter.com', 'www.twitter.com'],
      facebook: ['facebook.com', 'www.facebook.com', 'm.facebook.com'],
      instagram: ['instagram.com', 'www.instagram.com'],
      linkedin: ['linkedin.com', 'www.linkedin.com']
    };
    const allowed = allowedHosts[platform];
    if (url.protocol !== 'https:' || url.username || url.password || url.hash ||
        (url.port && url.port !== '443') || !host.includes('.') || host.endsWith('.') ||
        host.startsWith('[') || isIP(host) !== 0 || blocked.some(suffix => host.endsWith(suffix)) ||
        (platform === 'mastodon' ? false : !allowed || !allowed.includes(host))) return '';
    return url.toString();
  } catch {
    return '';
  }
}

function trustedPublicMediaUrl(value) {
  if (typeof value !== 'string' || value.length < 8 || value.length > 2048 ||
      /[\s\p{Cc}\p{Cf}\\]/u.test(value)) return '';
  try {
    const url = new URL(value);
    const host = url.hostname.toLowerCase();
    const blocked = ['.localhost', '.local', '.internal', '.lan', '.home', '.test', '.invalid', '.example'];
    if (url.protocol !== 'https:' || url.username || url.password || url.hash ||
        (url.port && url.port !== '443') || !host.includes('.') || host.endsWith('.') ||
        host.startsWith('[') || isIP(host) !== 0 || blocked.some(suffix => host.endsWith(suffix))) return '';
    return url.toString();
  } catch {
    return '';
  }
}

function boundedPublishResult(value, expectedPlatform) {
  const source = value && typeof value === 'object' && !Array.isArray(value) ? value : {};
  const result = { ok: source.ok === true, platform: expectedPlatform };
  for (const [key, maxLength] of Object.entries(RESULT_STRING_LIMITS)) {
    if (key === 'platform') continue;
    const field = source[key];
    if (key === 'messageId' && Number.isSafeInteger(field) && field >= 0) {
      result[key] = String(field);
    } else if (key === 'url') {
      const trustedUrl = trustedProviderResultUrl(field, expectedPlatform);
      if (trustedUrl) result[key] = trustedUrl;
    } else if (typeof field === 'string' && field.length > 0 && field.length <= maxLength &&
        !/[\p{Cc}\p{Cf}]/u.test(field)) {
      result[key] = field;
    }
  }
  if (source.confirmedPreview === true) result.confirmedPreview = true;
  return result;
}

function requireOwnerUid(uid) {
  if (typeof uid !== 'string' || !/^[A-Za-z0-9_-]{10,128}$/.test(uid)) {
    throw new Error('Authenticated Firebase user is required');
  }
  return uid;
}

/** Firestore-backed queue. A claimed post is never blindly replayed after an ambiguous crash. */
export function createSocialScheduler({ collection, publish, now = () => Date.now() }) {
  if (!collection || typeof publish !== 'function') throw new Error('A durable collection and publisher are required');

  async function schedule(uid, body) {
    requireOwnerUid(uid);
    const currentTime = now();
    if (!Number.isSafeInteger(currentTime) || currentTime < 1) {
      throw new Error('Scheduler clock returned an invalid timestamp');
    }
    const intent = validateScheduleIntent(body, currentTime);
    const id = uid + '_' + intent.idempotencyKey;
    const ref = collection.doc(id);
    const db = collection.firestore;
    return db.runTransaction(async tx => {
      const existing = await tx.get(ref);
      if (existing.exists) {
        const saved = existing.data();
        if (saved.uid !== uid || saved.platform !== intent.platform || saved.text !== intent.text || saved.mediaKind !== (intent.mediaKind || null) || saved.mediaUrl !== (intent.mediaUrl || null) || saved.scheduledAtMs !== intent.scheduledAtMs) {
          throw new Error('Idempotency key was already used for a different scheduled post');
        }
        return { id, status: saved.status, scheduledAt: saved.scheduledAt, idempotent: true };
      }
      const record = {
        uid, platform: intent.platform, text: intent.text, preview: intent.text,
        mediaKind: intent.mediaKind || null, mediaUrl: intent.mediaUrl || null,
        scheduledAt: intent.scheduledAt, scheduledAtMs: intent.scheduledAtMs,
        idempotencyKey: intent.idempotencyKey, status: 'pending',
        createdAtMs: now(), claimToken: null, result: null, lastError: null
      };
      tx.create(ref, record);
      return { id, status: 'pending', scheduledAt: intent.scheduledAt, idempotent: false };
    });
  }

  async function list(uid, limit = 50) {
    requireOwnerUid(uid);
    if (!Number.isSafeInteger(limit) || limit < 1 || limit > 50) throw new Error('List limit must be 1-50');
    const snapshot = await collection.where('uid', '==', uid).orderBy('scheduledAtMs', 'desc').limit(limit).get();
    return snapshot.docs.map(doc => {
      const row = doc.data() || {};
      const status = ['pending', 'dispatching', 'published', 'failed', 'cancelled', 'needs_review'].includes(row.status)
        ? row.status : 'needs_review';
      const storedPlatform = boundedStoredText(row.platform, 24);
      const platform = SUPPORTED_PLATFORMS.has(storedPlatform) ? storedPlatform : '';
      const allowedMediaKinds = platform === 'instagram'
        ? ['image', 'reel', 'story_image', 'story_video']
        : platform === 'facebook' ? ['image', 'video'] : [];
      const storedMediaKind = boundedStoredText(row.mediaKind, 24);
      const mediaKind = allowedMediaKinds.includes(storedMediaKind) ? storedMediaKind : '';
      const mediaUrl = mediaKind
        ? trustedPublicMediaUrl(row.mediaUrl)
        : '';
      const scheduledAt = row.scheduledAt instanceof Date && Number.isFinite(row.scheduledAt.getTime())
        ? row.scheduledAt
        : row.scheduledAt && typeof row.scheduledAt.toDate === 'function'
          ? (() => {
              try {
                const date = row.scheduledAt.toDate();
                return date instanceof Date && Number.isFinite(date.getTime()) ? date : null;
              } catch {
                return null;
              }
            })()
          : null;
      return {
        id: boundedStoredText(doc.id, 220),
        platform,
        text: boundedStoredText(row.text, 5000),
        mediaKind: mediaKind || null,
        mediaUrl: mediaUrl || null,
        scheduledAt,
        status,
        result: status === 'published' ? boundedPublishResult(row.result, platform) : null,
        lastError: status === 'needs_review'
          ? 'The provider outcome is unknown. Verify the provider account before any manual retry.'
          : status === 'failed'
            ? 'The provider rejected the request. Review provider configuration and response details.'
            : null
      };
    });
  }

  async function cancel(uid, id) {
    requireOwnerUid(uid);
    if (typeof id !== 'string' || id.length > 220 ||
        !/^[A-Za-z0-9_-]{10,128}_[A-Za-z0-9_-]{8,128}$/.test(id)) {
      throw new Error('Scheduled post id is invalid');
    }
    if (!id.startsWith(uid + '_')) throw new Error('Scheduled post does not belong to this account');
    const ref = collection.doc(id);
    return collection.firestore.runTransaction(async tx => {
      const snap = await tx.get(ref);
      if (!snap.exists || snap.data().uid !== uid) throw new Error('Scheduled post was not found');
      if (snap.data().status !== 'pending') throw new Error('Only pending scheduled posts can be cancelled');
      tx.update(ref, { status: 'cancelled', cancelledAtMs: now() });
      return { id, status: 'cancelled' };
    });
  }

  async function reconcileStaleDispatches() {
    // Never replay an ambiguous provider call: mark expired claims for explicit human review.
    const currentTime = now();
    if (!Number.isSafeInteger(currentTime) || currentTime < 1) {
      throw new Error('Scheduler clock returned an invalid timestamp');
    }
    const cutoff = currentTime - DISPATCH_LEASE_MS;
    const snapshot = await collection.where('status', '==', 'dispatching').limit(100).get();
    let needsReview = 0;
    for (const candidate of snapshot.docs) {
      const candidateData = candidate.data();
      if (Number.isFinite(candidateData.dispatchStartedAtMs) &&
          candidateData.dispatchStartedAtMs > cutoff) continue;
      const ref = collection.doc(candidate.id);
      const updated = await collection.firestore.runTransaction(async tx => {
        const current = await tx.get(ref);
        const currentStartedAt = current.data()?.dispatchStartedAtMs;
        if (!current.exists || current.data().status !== 'dispatching' ||
            current.data().claimToken !== candidateData.claimToken ||
            (Number.isFinite(currentStartedAt) && currentStartedAt > cutoff)) return false;
        tx.update(ref, {
          status: 'needs_review',
          claimToken: null,
          reviewRequiredAtMs: now(),
          lastError: 'Publishing outcome is unknown after a worker interruption. Verify the provider account before manually retrying.'
        });
        return true;
      });
      if (updated) needsReview++;
    }
    return needsReview;
  }

  async function dispatchDue(limit = 10) {
    if (!Number.isSafeInteger(limit) || limit < 1 || limit > 25) throw new Error('Dispatch limit must be 1-25');
    const dispatchTime = now();
    if (!Number.isSafeInteger(dispatchTime) || dispatchTime < 1) {
      throw new Error('Scheduler clock returned an invalid timestamp');
    }
    const needsReview = await reconcileStaleDispatches();
    const due = await collection.where('status', '==', 'pending')
      .where('scheduledAtMs', '<=', dispatchTime).orderBy('scheduledAtMs', 'asc').limit(limit).get();
    const summary = { scanned: due.size, published: 0, failed: 0, skipped: 0, needsReview };
    for (const candidate of due.docs) {
      const ref = collection.doc(candidate.id);
      const claimToken = randomUUID();
      const claimed = await collection.firestore.runTransaction(async tx => {
        const current = await tx.get(ref);
        if (!current.exists || current.data().status !== 'pending' || current.data().scheduledAtMs > dispatchTime) return null;
        tx.update(ref, { status: 'dispatching', claimToken, dispatchStartedAtMs: now() });
        return current.data();
      });
      if (!claimed) { summary.skipped++; continue; }
      try {
        const body = { platform: claimed.platform, text: claimed.text, preview: claimed.preview, confirmed: true };
        if (claimed.mediaKind && claimed.mediaUrl) { body.mediaKind = claimed.mediaKind; body.mediaUrl = claimed.mediaUrl; }
        const result = await publish(body, claimed.uid);
        const receipt = boundedPublishResult(result, claimed.platform);
        const hasProviderReference = ['postId', 'url', 'uri', 'messageId']
          .some(key => typeof receipt[key] === 'string' && receipt[key].length > 0);
        if (!receipt.ok || receipt.confirmedPreview !== true || !hasProviderReference) {
          throw new Error('The provider did not return a confirmed publication receipt for the approved preview.');
        }
        const recorded = await collection.firestore.runTransaction(async tx => {
          const current = await tx.get(ref);
          if (!current.exists || current.data().claimToken !== claimToken || current.data().status !== 'dispatching') return false;
          tx.update(ref, { status: 'published', result: receipt, publishedAtMs: now(), claimToken: null });
          return true;
        });
        if (recorded) summary.published++;
        else summary.skipped++;
      } catch (error) {
        const needsManualReview = error?.ambiguousOutcome === true;
        const recorded = await collection.firestore.runTransaction(async tx => {
          const current = await tx.get(ref);
          if (!current.exists || current.data().claimToken !== claimToken || current.data().status !== 'dispatching') return false;
          tx.update(ref, {
            status: needsManualReview ? 'needs_review' : 'failed',
            lastError: needsManualReview
              ? 'The provider outcome is unknown. Verify the provider account before any manual retry.'
              : 'The provider rejected the request. Review provider configuration and response details.',
            failedAtMs: now(),
            claimToken: null
          });
          return true;
        });
        if (!recorded) summary.skipped++;
        else if (needsManualReview) summary.needsReview++;
        else summary.failed++;
      }
    }
    return summary;
  }

  return { schedule, list, cancel, dispatchDue, reconcileStaleDispatches };
}
