import test from 'node:test';
import assert from 'node:assert/strict';
import { canShareVisualFrame, consumePairingCode, resolveControlApproval, validFileTransferManifest, validFileTransferChunk, validRemoteActionEnvelope, revokePairedDevice, ALLOWED_REMOTE_ACTION_KINDS, canUseRemoteControl, validMissingTransferIndexes, pruneExpiredDeviceState, resolveFileTransferCancellation, canQueueRelayPayload, canCompleteFileTransfer, recordPersistedFileTransferChunks, canStartFileTransfer, consumeProactiveReturnBudget, validVoiceCallSignalEnvelope, authorizeVoiceCallSignal, clearVoiceCallsForDevice, clearPendingRemoteActionsForDevice, matchesPendingRemoteActionCancellation } from './relay-policy.js';

test('screen frames require explicit screen permission', () => {
  assert.equal(canShareVisualFrame({}, 1), false);
  assert.equal(canShareVisualFrame({ screen: false, camera: true }, 1), false);
  assert.equal(canShareVisualFrame({ screen: true }, 1), true);
});

test('camera frames require explicit camera permission', () => {
  assert.equal(canShareVisualFrame({}, 2), false);
  assert.equal(canShareVisualFrame({ camera: false, screen: true }, 2), false);
  assert.equal(canShareVisualFrame({ camera: true }, 2), true);
});

test('unknown frame types are always rejected', () => {
  assert.equal(canShareVisualFrame({ screen: true, camera: true }, 0), false);
  assert.equal(canShareVisualFrame({ screen: true, camera: true }, 3), false);
  assert.equal(canShareVisualFrame(null, 2), false);
});



test('pairing codes are single-use and expire closed', () => {
  const pairs = new Map([['123456', { sessionId: 's1', expiresAt: 200 }]]);
  assert.deepEqual(consumePairingCode(pairs, '123456', 100), { sessionId: 's1', expiresAt: 200 });
  assert.equal(pairs.has('123456'), false);
  assert.equal(consumePairingCode(pairs, '123456', 100), null);
  pairs.set('654321', { sessionId: 's2', expiresAt: 100 });
  assert.equal(consumePairingCode(pairs, '654321', 100), null);
  assert.equal(pairs.has('654321'), false);
  assert.equal(consumePairingCode(pairs, 'bad', 0), null);
});

test('control approval requires an unexpired request from the same requester', () => {
  const pending = new Map([['device-A', { expiresAt: 200 }]]);
  assert.equal(resolveControlApproval(pending, 'device-B', true, 100), false);
  assert.equal(pending.has('device-A'), true);
  assert.equal(resolveControlApproval(pending, 'device-A', true, 100), true);
  assert.equal(resolveControlApproval(pending, 'device-A', true, 100), false);
  pending.set('device-C', { expiresAt: 100 });
  assert.equal(resolveControlApproval(pending, 'device-C', true, 100), false);
  pending.set('device-D', { expiresAt: 200 });
  assert.equal(resolveControlApproval(pending, 'device-D', false, 100), false);
});

test('large file manifests are bounded and chunk counts must match', () => {
  const digest = 'a'.repeat(64), id = 'transfer_12345678';
  assert.equal(validFileTransferManifest(100000, 3, digest, id), true);
  assert.equal(validFileTransferManifest(100000, 2, digest, id), false);
  assert.equal(validFileTransferManifest(101 * 1024 * 1024, 2200, digest, id), false);
  assert.equal(validFileTransferManifest(100000, 3, 'bad', id), false);
});

test('file transfer chunks must have exact bounded lengths', () => {
  assert.equal(validFileTransferChunk(0, 2, 48 * 1024, 50000), true);
  assert.equal(validFileTransferChunk(1, 2, 848, 50000), true);
  assert.equal(validFileTransferChunk(1, 2, 847, 50000), false);
  assert.equal(validFileTransferChunk(2, 2, 10, 50000), false);
});

test('remote action envelopes require a unique opaque id and allowlisted action', () => {
  assert.equal(validRemoteActionEnvelope('action_12345678', { kind: 'tap' }), true);
  assert.equal(validRemoteActionEnvelope('../bad', { kind: 'tap' }), false);
  assert.equal(validRemoteActionEnvelope('action_12345678', { kind: 'shell' }), false);
});

test('Android and Windows companion actions are relayed only from the explicit shared allowlist', () => {
  for (const kind of [
    'tap','double_click','right_click','swipe','scroll','key_press','back','home',
    'type','click_text','open_app','open_file','open_folder','folder_open',
    'ocr','ocr_click','ocr_double_click','ocr_right_click','ocr_drag',
    'file_list','file_read','file_search','file_write','file_open','folder_create',
    'file_manage','offline_chat','code_assistant','media_control','system_control',
    'screenshot','clipboard_transform','web_search','browser_open','browser_fill',
    'browser_choice','hardware_status','set_volume','set_brightness','power',
    'browser_workspace','browser_read','browser_extract','workspace_list',
    'workspace_read','workspace_create','find_file','list_folder','copy_file','move_file',
    'akkps_open','akkps_runner','akkps_inspect','akkps_module','akkps_workflow'
  ]) {
    assert.equal(ALLOWED_REMOTE_ACTION_KINDS.has(kind), true, kind);
    assert.equal(validRemoteActionEnvelope('action_12345678', { kind }), true, kind);
  }
  for (const kind of ['shell','powershell','delete_file','unknown','akkps_shell','akkps_admin_action','akkps_delete_record']) {
    assert.equal(ALLOWED_REMOTE_ACTION_KINDS.has(kind), false, kind);
    assert.equal(validRemoteActionEnvelope('action_12345678', { kind }), false, kind);
  }
});

test('remote action cancellation is limited to the original requester and exact live action', () => {
  const pending = { requesterId: 'phone_123', actionKind: 'click_text', expiresAt: 500 };
  assert.equal(matchesPendingRemoteActionCancellation(pending, 'phone_123', 'action_12345678', 'click_text', 100), true);
  assert.equal(matchesPendingRemoteActionCancellation(pending, 'other_123', 'action_12345678', 'click_text', 100), false);
  assert.equal(matchesPendingRemoteActionCancellation(pending, 'phone_123', '../bad', 'click_text', 100), false);
  assert.equal(matchesPendingRemoteActionCancellation(pending, 'phone_123', 'action_12345678', 'open_app', 100), false);
  assert.equal(matchesPendingRemoteActionCancellation(pending, 'phone_123', 'action_12345678', 'click_text', 500), false);
  assert.equal(matchesPendingRemoteActionCancellation(null, 'phone_123', 'action_12345678', 'click_text', 100), false);
});

test('pending remote action correlations are cleared when either peer leaves', () => {
  const target = { pendingRemoteActions: new Map([
    ['target-action', { requesterId: 'requester', actionKind: 'tap', expiresAt: 200 }]
  ]) };
  const requester = { pendingRemoteActions: new Map([
    ['requester-action', { requesterId: 'leaver', actionKind: 'tap', expiresAt: 200 }],
    ['other-action', { requesterId: 'other', actionKind: 'tap', expiresAt: 200 }]
  ]) };
  const session = { devices: new Map([['leaver', target], ['peer', requester]]) };
  assert.equal(clearPendingRemoteActionsForDevice(session, 'leaver'), 2);
  assert.equal(target.pendingRemoteActions.size, 0);
  assert.deepEqual([...requester.pendingRemoteActions.keys()], ['other-action']);
  assert.equal(clearPendingRemoteActionsForDevice(session, 'missing'), 0);
});

test('only the owner can revoke another paired device and revocation clears grants and remote actions', () => {
  const owner = { role: 'owner' }, member = { role: 'member' };
  const grants = new Map([['peer', { expiresAt: Date.now() + 1000 }]]);
  const target = {
    role: 'member', grants,
    controlGrants: new Map([['peer', Date.now()+1000]]),
    pendingControlRequests: new Map([['peer', {}]]),
    pendingRemoteActions: new Map([['outgoing', { requesterId: 'other', actionKind: 'tap', expiresAt: Date.now()+1000 }]]),
    incomingTransfers: new Map(), socket: { close() {} }
  };
  const peer = { pendingRemoteActions: new Map([
    ['from-revoked', { requesterId: 'member', actionKind: 'tap', expiresAt: Date.now()+1000 }],
    ['from-live', { requesterId: 'owner', actionKind: 'tap', expiresAt: Date.now()+1000 }]
  ]) };
  const session = { devices: new Map([['owner', owner], ['member', target], ['peer', peer]]) };
  assert.equal(revokePairedDevice(session, 'member', 'member'), false);
  assert.equal(revokePairedDevice(session, 'owner', 'member'), false);
  assert.equal(revokePairedDevice(session, 'member', 'owner'), true);
  assert.equal(session.devices.has('member'), false);
  assert.equal(grants.size, 0);
  assert.equal(target.pendingRemoteActions.size, 0);
  assert.deepEqual([...peer.pendingRemoteActions.keys()], ['from-live']);
});


test('remote control authorization rechecks target opt-in, expiry, identity and current master-only mode', () => {
  const owner = { role: 'owner' };
  const member = { role: 'member' };
  const target = {
    role: 'member',
    sharePermissions: { remote_control: true },
    controlGrants: new Map([['owner', 500], ['member', 500]])
  };
  const session = { controlMode: 'mutual', devices: new Map([['owner', owner], ['member', member], ['target', target]]) };
  assert.equal(canUseRemoteControl(session, 'owner', 'target', 100), true);
  assert.equal(canUseRemoteControl(session, 'member', 'target', 100), true);
  assert.equal(canUseRemoteControl(session, 'member', 'target', 500), false);
  assert.equal(canUseRemoteControl(session, 'missing', 'target', 100), false);
  assert.equal(canUseRemoteControl(session, 'member', 'member', 100), false);
  target.sharePermissions.remote_control = false;
  assert.equal(canUseRemoteControl(session, 'owner', 'target', 100), false);
  target.sharePermissions.remote_control = true;
  session.controlMode = 'master';
  assert.equal(canUseRemoteControl(session, 'owner', 'target', 100), true);
  assert.equal(canUseRemoteControl(session, 'member', 'target', 100), false);
  session.controlMode = 'unknown';
  assert.equal(canUseRemoteControl(session, 'owner', 'target', 100), false);
});


test('receiver-owned resume index manifests are bounded, unique and in range', () => {
  assert.equal(validMissingTransferIndexes([0, 2, 4], 5), true);
  assert.equal(validMissingTransferIndexes([], 5), true);
  assert.equal(validMissingTransferIndexes([0, 0], 5), false);
  assert.equal(validMissingTransferIndexes([-1], 5), false);
  assert.equal(validMissingTransferIndexes([5], 5), false);
  assert.equal(validMissingTransferIndexes(Array(2201).fill(0).map((_, i) => i), 2201), false);
  assert.equal(validMissingTransferIndexes('0,1', 2), false);
  assert.equal(validMissingTransferIndexes([0], 0), false);
});


test('resume chunk indexes must be bounded, unique and within the active manifest', () => {
  assert.equal(validMissingTransferIndexes([0, 2, 4], 5), true);
  assert.equal(validMissingTransferIndexes([], 5), true);
  assert.equal(validMissingTransferIndexes([5], 5), false);
  assert.equal(validMissingTransferIndexes([-1], 5), false);
  assert.equal(validMissingTransferIndexes([1, 1], 5), false);
  assert.equal(validMissingTransferIndexes(Array(2201).fill(0), 2201), false);
  assert.equal(validMissingTransferIndexes([0], 5), true);
  assert.equal(validMissingTransferIndexes('0', 5), false);
});


test('expired device grants and pending relay work are pruned by their expiresAt fields', () => {
  const device = {
    pendingControlRequests: new Map([['old-control', { expiresAt: 99 }], ['live-control', { expiresAt: 101 }]]),
    pendingDataShares: new Map([['old-share', { expiresAt: 99 }]]),
    pendingRemoteActions: new Map([['old-action', { requesterId: 'peer', expiresAt: 99 }], ['live-action', { expiresAt: 101 }]]),
    incomingTransfers: new Map([['old-transfer', { expiresAt: 99 }]]),
    pendingTaskHandoffs: new Map([['old-task', { expiresAt: 99 }]]),
    controlGrants: new Map([['old-control-grant', 99], ['live-control-grant', 101]]),
    grants: new Map([['old-data-grant', { requestId: 'r', expiresAt: 99 }], ['live-data-grant', { requestId: 'r2', expiresAt: 101 }]])
  };
  assert.equal(pruneExpiredDeviceState(device, 100), 7);
  assert.deepEqual([...device.pendingControlRequests.keys()], ['live-control']);
  assert.deepEqual([...device.pendingRemoteActions.keys()], ['live-action']);
  assert.deepEqual([...device.controlGrants.keys()], ['live-control-grant']);
  assert.deepEqual([...device.grants.keys()], ['live-data-grant']);
});

test('malformed expiry entries fail closed and do not poison future remote actions', () => {
  const device = { pendingRemoteActions: new Map([['bad', {}], ['valid', { expiresAt: 200 }]]) };
  assert.equal(pruneExpiredDeviceState(device, 100), 1);
  assert.equal(device.pendingRemoteActions.has('bad'), false);
  assert.equal(device.pendingRemoteActions.has('valid'), true);
});


test('file transfer cancellation is limited to the active sender or receiver', () => {
  const transferId = 'transfer_12345678';
  const sender = { incomingTransfers: new Map() };
  const receiver = { incomingTransfers: new Map([[transferId, { fromDeviceId: 'sender', expiresAt: 500 }]]) };
  assert.equal(resolveFileTransferCancellation(sender, receiver, 'sender', 'receiver', transferId, 100), 'sender');
  assert.equal(resolveFileTransferCancellation(receiver, sender, 'receiver', 'sender', transferId, 100), 'receiver');
  assert.equal(resolveFileTransferCancellation({ incomingTransfers: new Map() }, receiver, 'other', 'receiver', transferId, 100), null);
  assert.equal(resolveFileTransferCancellation(sender, receiver, 'sender', 'receiver', transferId, 500), null);
  assert.equal(resolveFileTransferCancellation(sender, receiver, 'sender', 'receiver', '../escape', 100), null);
});


test('relay output backpressure rejects payloads that exceed the bounded peer queue', () => {
  const limit = 8 * 1024 * 1024;
  assert.equal(canQueueRelayPayload(0, 2 * 1024 * 1024), true);
  assert.equal(canQueueRelayPayload(limit - 1024, 1024), true);
  assert.equal(canQueueRelayPayload(limit - 1023, 1024), false);
  assert.equal(canQueueRelayPayload(0, limit + 1), false);
  assert.equal(canQueueRelayPayload(-1, 1), false);
  assert.equal(canQueueRelayPayload(1, -1), false);
});


test('file-transfer completion requires positive acknowledgement for every chunk', () => {
  const transfer = { chunkCount: 3, chunks: new Map() };
  assert.equal(canCompleteFileTransfer(transfer, true), false);
  transfer.chunks.set(0, true);
  transfer.chunks.set(1, true);
  assert.equal(canCompleteFileTransfer(transfer, true), false);
  transfer.chunks.set(2, false);
  assert.equal(canCompleteFileTransfer(transfer, true), false);
  transfer.chunks.set(2, true);
  assert.equal(canCompleteFileTransfer(transfer, true), true);
  assert.equal(canCompleteFileTransfer(transfer, false), false);
  assert.equal(canCompleteFileTransfer({ chunkCount: 3, chunks: new Map([[0, true], [1, true], [2, true], [3, true]]) }, true), false);
  assert.equal(canCompleteFileTransfer({ chunkCount: 0, chunks: new Map() }, true), false);
  assert.equal(canCompleteFileTransfer({ chunkCount: 2201, chunks: new Map() }, true), false);
});

test('resume bitmap overwrites relay ACKs and restores only receiver-persisted chunks', () => {
  const transfer = { chunkCount: 3, chunks: new Map([[0, true], [1, true], [2, true]]) };
  assert.equal(recordPersistedFileTransferChunks(transfer, [1, 2]), true);
  assert.deepEqual([...transfer.chunks.entries()], [[0, true]]);
  assert.equal(recordPersistedFileTransferChunks(transfer, [2]), true);
  assert.deepEqual([...transfer.chunks.entries()], [[0, true], [1, true]]);
  assert.equal(recordPersistedFileTransferChunks(transfer, [1, 1]), false);
  assert.deepEqual([...transfer.chunks.entries()], [[0, true], [1, true]]);
});

test('file transfer admission rejects duplicate IDs and caps active receiver transfers', () => {
  const device = { incomingTransfers: new Map() };
  assert.equal(canStartFileTransfer(device, 'transfer_123456'), true);
  device.incomingTransfers.set('transfer_123456', { expiresAt: Date.now() + 60000 });
  assert.equal(canStartFileTransfer(device, 'transfer_123456'), false);
  assert.equal(canStartFileTransfer(device, 'transfer_654321'), false);
  assert.equal(canStartFileTransfer({}, 'transfer_123456'), false);
  assert.equal(canStartFileTransfer({ incomingTransfers: new Map() }, 'bad'), false);
  assert.equal(canStartFileTransfer({ incomingTransfers: new Map() }, 'transfer_123456', 0), false);
});

test('proactive return relay is bounded per paired recipient and fails closed', () => {
  const sender = {};
  assert.equal(consumeProactiveReturnBudget(sender, 'paired-device-01', 100_000), true);
  assert.equal(consumeProactiveReturnBudget(sender, 'paired-device-01', 100_001), false);
  assert.equal(consumeProactiveReturnBudget(sender, 'paired-device-02', 100_001), true);
  assert.equal(consumeProactiveReturnBudget(sender, 'paired-device-01', 400_000), true);
  assert.equal(consumeProactiveReturnBudget(sender, '../bad', 500_000), false);
  assert.equal(consumeProactiveReturnBudget(sender, 'paired-device-03', NaN), false);
  assert.equal(consumeProactiveReturnBudget(sender, 'paired-device-03', 500_000, 1), false);
  assert.equal(sender.proactiveReturnSentAt.size, 2);
});

test('voice-call envelopes accept only bounded encrypted signaling frames', () => {
  const nonce = 'abcdefghijklmnop', ciphertext = 'A'.repeat(22), id = 'call_123456789012';
  assert.equal(validVoiceCallSignalEnvelope('voice_call_invite', id, nonce, ciphertext), true);
  assert.equal(validVoiceCallSignalEnvelope('voice_call_offer', id, nonce, 'A'.repeat(128 * 1024)), true);
  assert.equal(validVoiceCallSignalEnvelope('remote_action', id, nonce, ciphertext), false);
  assert.equal(validVoiceCallSignalEnvelope('voice_call_invite', '../invalid-call-id', nonce, ciphertext), false);
  assert.equal(validVoiceCallSignalEnvelope('voice_call_ice', id, nonce, 'A'.repeat(128 * 1024 + 1)), false);
  assert.equal(validVoiceCallSignalEnvelope('voice_call_offer', id, 'short', ciphertext), false);
});

test('paired voice calls enforce participant order, one offer-answer and bounded ICE', () => {
  const session = { devices: new Map([['caller', {}], ['callee', {}], ['other', {}]]) };
  const id = 'call_123456789012';
  assert.equal(authorizeVoiceCallSignal(session, 'caller', 'callee', 'voice_call_invite', id, 100), true);
  assert.equal(authorizeVoiceCallSignal(session, 'caller', 'callee', 'voice_call_invite', id, 101), false);
  assert.equal(authorizeVoiceCallSignal(session, 'other', 'callee', 'voice_call_accept', id, 102), false);
  assert.equal(authorizeVoiceCallSignal(session, 'callee', 'caller', 'voice_call_accept', id, 103), true);
  assert.equal(authorizeVoiceCallSignal(session, 'caller', 'callee', 'voice_call_offer', id, 104), true);
  assert.equal(authorizeVoiceCallSignal(session, 'caller', 'callee', 'voice_call_offer', id, 105), false);
  assert.equal(authorizeVoiceCallSignal(session, 'callee', 'caller', 'voice_call_answer', id, 106), true);
  assert.equal(authorizeVoiceCallSignal(session, 'callee', 'caller', 'voice_call_answer', id, 107), false);
  for (let i = 0; i < 128; i += 1) assert.equal(authorizeVoiceCallSignal(session, 'caller', 'callee', 'voice_call_ice', id, 108 + i), true);
  assert.equal(authorizeVoiceCallSignal(session, 'caller', 'callee', 'voice_call_ice', id, 300), false);
  assert.equal(authorizeVoiceCallSignal(session, 'caller', 'callee', 'voice_call_end', id, 301), true);
  assert.equal(session.voiceCalls.has(id), false);
  assert.equal(authorizeVoiceCallSignal(session, 'caller', 'callee', 'voice_call_invite', id, 302), false);
});

test('voice-call invite lease expires and disconnect clears every involved lease', () => {
  const session = { devices: new Map([['a', {}], ['b', {}], ['c', {}]]) };
  const first = 'call_123456789012', second = 'call_abcdefghijkl';
  assert.equal(authorizeVoiceCallSignal(session, 'a', 'b', 'voice_call_invite', first, 100), true);
  assert.equal(authorizeVoiceCallSignal(session, 'b', 'c', 'voice_call_invite', second, 101), false);
  assert.equal(authorizeVoiceCallSignal(session, 'b', 'a', 'voice_call_accept', first, 45_100), false);
  assert.equal(session.voiceCalls.size, 0);
  // The rejected busy invite did not consume the second call ID.
  assert.equal(authorizeVoiceCallSignal(session, 'b', 'c', 'voice_call_invite', second, 45_101), true);
  assert.equal(clearVoiceCallsForDevice(session, 'b'), 1);
  assert.equal(session.voiceCalls.size, 0);
  assert.equal(clearVoiceCallsForDevice(session, 'b'), 0);
});

test('remote action cancellation is bound to the original requester, action kind and live lease', () => {
  const pending = { requesterId: 'requester-A', actionKind: 'click_text', expiresAt: 200 };
  assert.equal(matchesPendingRemoteActionCancellation(pending, 'requester-A', 'action_12345678', 'click_text', 100), true);
  assert.equal(matchesPendingRemoteActionCancellation(pending, 'requester-B', 'action_12345678', 'click_text', 100), false);
  assert.equal(matchesPendingRemoteActionCancellation(pending, 'requester-A', 'action_12345678', 'type', 100), false);
  assert.equal(matchesPendingRemoteActionCancellation(pending, 'requester-A', '../invalid', 'click_text', 100), false);
  assert.equal(matchesPendingRemoteActionCancellation(pending, 'requester-A', 'action_12345678', 'click_text', 200), false);
  assert.equal(matchesPendingRemoteActionCancellation(null, 'requester-A', 'action_12345678', 'click_text', 100), false);
});
