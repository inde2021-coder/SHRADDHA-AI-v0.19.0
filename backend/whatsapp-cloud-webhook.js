import { createHmac, timingSafeEqual } from 'node:crypto';

const STATUS_RANK = Object.freeze({ sent: 1, failed: 2, delivered: 3, read: 4 });

export function verifyMetaWebhookSignature(rawBody, signatureHeader, appSecret) {
  if (typeof rawBody !== 'string' || !appSecret || typeof signatureHeader !== 'string') return false;
  const match = /^sha256=([a-f0-9]{64})$/i.exec(signatureHeader.trim());
  if (!match) return false;
  const expected = createHmac('sha256', appSecret).update(rawBody, 'utf8').digest();
  const supplied = Buffer.from(match[1], 'hex');
  return supplied.length === expected.length && timingSafeEqual(supplied, expected);
}

export function extractWhatsAppStatusEvents(payload) {
  if (!payload || typeof payload !== 'object' || Array.isArray(payload) ||
      payload.object !== 'whatsapp_business_account' || !Array.isArray(payload.entry)) {
    throw new Error('Invalid WhatsApp Cloud webhook envelope');
  }
  const events = [];
  for (const entry of payload.entry) {
    if (!entry || typeof entry !== 'object' || !Array.isArray(entry.changes)) continue;
    for (const change of entry.changes) {
      const statuses = change?.value?.statuses;
      if (!Array.isArray(statuses)) continue;
      for (const item of statuses) {
        const messageId = typeof item?.id === 'string' ? item.id : '';
        const status = typeof item?.status === 'string' ? item.status.toLowerCase() : '';
        const timestamp = typeof item?.timestamp === 'string' && /^\d{1,12}$/.test(item.timestamp)
          ? Number(item.timestamp) : NaN;
        const error = Array.isArray(item?.errors) ? item.errors[0] : null;
        const errorCode = error?.code === undefined || error?.code === null ? '' : String(error.code);
        if (!/^wamid\.[A-Za-z0-9._-]{8,200}$/.test(messageId) ||
            !Object.hasOwn(STATUS_RANK, status) ||
            !Number.isSafeInteger(timestamp) || timestamp <= 0 ||
            (errorCode && !/^\d{1,10}$/.test(errorCode))) {
          continue;
        }
        events.push({ messageId, status, timestamp, errorCode });
      }
    }
  }
  return events;
}

export function shouldApplyWhatsAppStatus(current, incoming) {
  if (!incoming || !Object.hasOwn(STATUS_RANK, incoming.status)) return false;
  if (!current) return true;
  const oldTimestamp = Number(current.providerTimestamp) || 0;
  if (incoming.timestamp < oldTimestamp) return false;
  const currentRank = STATUS_RANK[current.status] || 0;
  const incomingRank = STATUS_RANK[incoming.status];
  // Provider callbacks can be retried or arrive out of order. Never move a
  // message backwards in its lifecycle, even when a stale state has a newer clock.
  if (incomingRank < currentRank) return false;
  if (incomingRank === currentRank) return false;
  return true;
}
