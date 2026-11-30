import test from 'node:test';
import assert from 'node:assert/strict';
import { createHmac } from 'node:crypto';
import {
  extractWhatsAppStatusEvents,
  shouldApplyWhatsAppStatus,
  verifyMetaWebhookSignature
} from '../whatsapp-cloud-webhook.js';

const secret = 'meta-webhook-test-secret';
const raw = JSON.stringify({ object: 'whatsapp_business_account', entry: [] });
const signature = 'sha256=' + createHmac('sha256', secret).update(raw).digest('hex');

test('Meta webhook signature is verified against the exact raw body', () => {
  assert.equal(verifyMetaWebhookSignature(raw, signature, secret), true);
  assert.equal(verifyMetaWebhookSignature(raw + ' ', signature, secret), false);
  assert.equal(verifyMetaWebhookSignature(raw, signature, ''), false);
  assert.equal(verifyMetaWebhookSignature(raw, 'sha1=' + signature.slice(7), secret), false);
});

test('WhatsApp status parser extracts supported wamid events and ignores malformed rows', () => {
  const payload = {
    object: 'whatsapp_business_account',
    entry: [{ changes: [{ field: 'messages', value: { statuses: [
      { id: 'wamid.ABCDEFGHIJK12345', status: 'sent', timestamp: '1730000000' },
      { id: 'wamid.ABCDEFGHIJK12345', status: 'delivered', timestamp: '1730000001' },
      { id: 'not-a-message-id', status: 'read', timestamp: '1730000002' },
      { id: 'wamid.BAD', status: 'unknown', timestamp: '1730000002' }
    ] } }] }]
  };
  assert.deepEqual(extractWhatsAppStatusEvents(payload), [
    { messageId: 'wamid.ABCDEFGHIJK12345', status: 'sent', timestamp: 1730000000, errorCode: '' },
    { messageId: 'wamid.ABCDEFGHIJK12345', status: 'delivered', timestamp: 1730000001, errorCode: '' }
  ]);
  assert.throws(() => extractWhatsAppStatusEvents({ object: 'wrong', entry: [] }), /envelope/i);
});

test('WhatsApp status updates are idempotent, ordered, and never downgrade read', () => {
  assert.equal(shouldApplyWhatsAppStatus(null, { status: 'sent', timestamp: 10 }), true);
  assert.equal(shouldApplyWhatsAppStatus({ status: 'delivered', providerTimestamp: 20 },
    { status: 'sent', timestamp: 19 }), false);
  assert.equal(shouldApplyWhatsAppStatus({ status: 'delivered', providerTimestamp: 20 },
    { status: 'sent', timestamp: 21 }), false);
  assert.equal(shouldApplyWhatsAppStatus({ status: 'delivered', providerTimestamp: 20 },
    { status: 'delivered', timestamp: 21 }), false);
  assert.equal(shouldApplyWhatsAppStatus({ status: 'read', providerTimestamp: 20 },
    { status: 'failed', timestamp: 21 }), false);
  assert.equal(shouldApplyWhatsAppStatus({ status: 'sent', providerTimestamp: 20 },
    { status: 'delivered', timestamp: 20 }), true);
  assert.equal(shouldApplyWhatsAppStatus({ status: 'sent', providerTimestamp: 20 },
    { status: 'failed', timestamp: 21 }), true);
  assert.equal(shouldApplyWhatsAppStatus({ status: 'failed', providerTimestamp: 21 },
    { status: 'delivered', timestamp: 22 }), false);
  assert.equal(shouldApplyWhatsAppStatus({ status: 'delivered', providerTimestamp: 21 },
    { status: 'failed', timestamp: 22 }), false);
  assert.equal(shouldApplyWhatsAppStatus({ status: 'delivered', providerTimestamp: 21 },
    { status: 'read', timestamp: 22 }), true);
  assert.equal(shouldApplyWhatsAppStatus({ status: 'failed', providerTimestamp: 21 },
    { status: 'read', timestamp: 22 }), false);
  assert.equal(shouldApplyWhatsAppStatus({ status: 'read', providerTimestamp: 20 },
    { status: 'delivered', timestamp: 20 }), false);
});


test('failed delivery receipts retain the Meta error code and reject malformed timestamps', () => {
  const payload = {
    object: 'whatsapp_business_account',
    entry: [{ changes: [{ value: { statuses: [
      { id: 'wamid.FAILURE123456', status: 'failed', timestamp: '1730000003', errors: [{ code: 131026 }] },
      { id: 'wamid.INVALID123456', status: 'delivered', timestamp: 'not-a-time' }
    ] } }] }]
  };
  assert.deepEqual(extractWhatsAppStatusEvents(payload), [
    { messageId: 'wamid.FAILURE123456', status: 'failed', timestamp: 1730000003, errorCode: '131026' }
  ]);
});
