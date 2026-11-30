import { createHmac, timingSafeEqual } from 'node:crypto';

const STATUS_RANK = Object.freeze({ sent: 1, failed: 2, delivered: 2, read: 3 });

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

  const currentStatus = current.status;
  // Failed and read are terminal outcomes. A later callback cannot turn a
  // failed send into a delivered one, or move a read receipt backwards.
  if (currentStatus === 'failed' || currentStatus === 'read') return false;
  if (currentStatus === 'delivered') return incoming.status === 'read';
  if (currentStatus !== 'sent') return false;
  return ['failed', 'delivered', 'read'].includes(incoming.status);
}
