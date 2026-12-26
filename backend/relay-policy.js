/** Explicit per-device consent policy for relayed visual frames. */
export function canShareVisualFrame(sharePermissions, frameType) {
  if (frameType !== 1 && frameType !== 2) return false;
  const category = frameType === 1 ? 'screen' : 'camera';
  return sharePermissions?.[category] === true;
}


/** Consume a pairing code exactly once; expired or malformed codes are removed. */
export function consumePairingCode(pairCodes, code, now = Date.now()) {
  if (!(pairCodes instanceof Map) || typeof code !== 'string' || !/^\d{6}$/.test(code)) return null;
  const entry = pairCodes.get(code);
  pairCodes.delete(code);
  if (!entry || !Number.isFinite(entry.expiresAt) || entry.expiresAt <= now) return null;
  return entry;
}

/** A remote-control approval must match a live request created by that requester. */
export function resolveControlApproval(pending, requesterId, approved, now = Date.now()) {
  if (!(pending instanceof Map) || typeof requesterId !== 'string' || !requesterId) return false;
  const request = pending.get(requesterId);
  pending.delete(requesterId);
  return Boolean(request && request.expiresAt > now && approved === true);
}

export function validFileTransferManifest(sizeBytes, chunkCount, sha256, transferId) {
  return Number.isSafeInteger(sizeBytes) && sizeBytes >= 1 && sizeBytes <= 100 * 1024 * 1024 &&
    Number.isSafeInteger(chunkCount) && chunkCount >= 1 && chunkCount <= 2200 &&
    chunkCount === Math.ceil(sizeBytes / (48 * 1024)) &&
    typeof sha256 === 'string' && /^[a-f0-9]{64}$/i.test(sha256) &&
    typeof transferId === 'string' && /^[A-Za-z0-9_-]{12,64}$/.test(transferId);
}

/** Resolve a cancellation only when the actor is the active sender or receiver. */
export function resolveFileTransferCancellation(actor, target, actorId, targetId, transferId, now = Date.now()) {
  if (!actor || !target || !(actor.incomingTransfers instanceof Map) ||
      !(target.incomingTransfers instanceof Map) ||
      typeof actorId !== 'string' || !actorId ||
      typeof targetId !== 'string' || !targetId || actorId === targetId ||
      typeof transferId !== 'string' || !/^[A-Za-z0-9_-]{12,64}$/.test(transferId) ||
      !Number.isFinite(now)) return null;
  const targetRecord = target.incomingTransfers.get(transferId);
  if (targetRecord?.fromDeviceId === actorId &&
      Number.isFinite(targetRecord.expiresAt) && targetRecord.expiresAt > now) return 'sender';
  const actorRecord = actor.incomingTransfers.get(transferId);
  if (actorRecord?.fromDeviceId === targetId &&
      Number.isFinite(actorRecord.expiresAt) && actorRecord.expiresAt > now) return 'receiver';
  return null;
}

export function validFileTransferChunk(index, chunkCount, byteLength, totalBytes) {
  if (!Number.isSafeInteger(index) || !Number.isSafeInteger(chunkCount) || !Number.isSafeInteger(byteLength) ||
      !Number.isSafeInteger(totalBytes) || index < 0 || index >= chunkCount || chunkCount < 1 || totalBytes < 1 || totalBytes > 100 * 1024 * 1024) return false;
  const expected = index === chunkCount - 1 ? totalBytes - index * 48 * 1024 : 48 * 1024;
  return expected > 0 && byteLength === expected;
}

export const ALLOWED_E2E_MESSAGE_KINDS = new Set([
  'remote_action','remote_action_cancel','remote_action_result','file_transfer_chunk','clipboard_payload',
  'data_share_payload','task_handoff','task_handoff_response','translation_request',
  'translation_response','presence_activity','wellbeing_settings_proposal',
  'remote_workflow_control','remote_workflow_control_result','proactive_return',
  'voice_call_invite','voice_call_accept','voice_call_reject','voice_call_busy',
  'voice_call_offer','voice_call_answer','voice_call_ice','voice_call_end'
]);

export const ALLOWED_REMOTE_ACTION_KINDS = new Set([
  // Shared relay vocabulary is the union of the explicit Android, PC Hardware
  // Agent, and Desktop Companion receiver allowlists. Payload validation and
  // user-consent gates remain enforced independently by each receiver.
  'tap','double_click','right_click','swipe','scroll','key_press','back','home',
  'type','click_text','open_app','open_file','open_folder','folder_open',
  'ocr','ocr_click','ocr_double_click','ocr_right_click','ocr_drag',
  'file_list','file_read','file_search','file_write','file_open','folder_create',
  'file_manage','offline_chat','code_assistant','media_control','system_control',
  'screenshot','clipboard_transform','web_search','browser_open','browser_fill',
  'browser_choice','hardware_status','set_volume','set_brightness','power',
  'browser_workspace','browser_read','browser_extract','workspace_list',
  'workspace_read','workspace_create','find_file','list_folder','copy_file','move_file',
  // AKKPS Runner actions remain separately allow-listed by the receiver.
  'akkps_open','akkps_runner','akkps_inspect','akkps_module','akkps_workflow'
]);

export function validRemoteActionEnvelope(actionId, action, now = Date.now()) {
  return typeof actionId === 'string' && /^[A-Za-z0-9_-]{12,64}$/.test(actionId) &&
    action && typeof action === 'object' && !Array.isArray(action) &&
    ALLOWED_REMOTE_ACTION_KINDS.has(action.kind) &&
    Number.isFinite(now);
}

/** Validate a result against its accepted request, independent of later grant expiry.
 * The request was authorized before it entered pendingRemoteActions; disconnect/revoke
 * explicitly clears that record. Rechecking the short-lived grant here can discard a
 * legitimate result after the target has already executed the approved action.
 */
export function matchesPendingRemoteActionResult(pending, requesterId, actionId, actionKind, now = Date.now()) {
  return !!pending && typeof pending === 'object' &&
    typeof requesterId === 'string' && requesterId.length > 0 &&
    typeof actionId === 'string' && /^[A-Za-z0-9_-]{12,64}$/.test(actionId) &&
    typeof actionKind === 'string' && actionKind.length > 0 && actionKind.length <= 32 &&
    pending.requesterId === requesterId &&
    pending.actionKind === actionKind &&
    Number.isFinite(pending.expiresAt) && pending.expiresAt > now &&
    Number.isFinite(now);
}

/** A cancel may only be relayed by the original requester for the exact live action. */
export function matchesPendingRemoteActionCancellation(pending, requesterId, actionId, actionKind, now = Date.now()) {
  return !!pending && typeof pending === 'object' &&
    typeof requesterId === 'string' && requesterId.length > 0 &&
    typeof actionId === 'string' && /^[A-Za-z0-9_-]{12,64}$/.test(actionId) &&
    typeof actionKind === 'string' && actionKind.length > 0 && actionKind.length <= 32 &&
    pending.requesterId === requesterId && pending.actionKind === actionKind &&
    Number.isFinite(pending.expiresAt) && pending.expiresAt > now && Number.isFinite(now);
}

export function clearPendingRemoteActionsForDevice(session, deviceId) {
  if (!session?.devices || !(session.devices instanceof Map) ||
      typeof deviceId !== 'string' || !deviceId) return 0;
  let removed = 0;
  const target = session.devices.get(deviceId);
  if (target?.pendingRemoteActions instanceof Map) {
    removed += target.pendingRemoteActions.size;
    target.pendingRemoteActions.clear();
  }
  // A disconnected/revoked device may also be the requester for work stored
  // on peers. Remove those correlations so no late result can be relayed.
  for (const peer of session.devices.values()) {
    if (peer === target || !(peer.pendingRemoteActions instanceof Map)) continue;
    for (const [actionId, pending] of peer.pendingRemoteActions) {
      if (pending?.requesterId === deviceId) {
        peer.pendingRemoteActions.delete(actionId);
        removed += 1;
      }
    }
  }
  return removed;
}

export function revokePairedDevice(session, deviceId, actorId) {
  if (!session?.devices || typeof deviceId !== 'string' || !deviceId || deviceId === actorId) return false;
  const actor = session.devices.get(actorId);
  const target = session.devices.get(deviceId);
  if (!actor || !target || actor.role !== 'owner') return false;
  target.controlGrants?.clear(); target.pendingControlRequests?.clear(); target.grants?.clear();
  target.incomingTransfers?.clear(); target.pendingTaskHandoffs?.clear();
  clearPendingRemoteActionsForDevice(session, deviceId);
  try { target.socket?.close(4003, 'Device revoked by owner'); } catch {}
  session.devices.delete(deviceId);
  return true;
}

/** Per-device visual relay budget. Clock rollback starts a fresh bounded window. */
export function consumeVisualFrameBudget(device, now = Date.now(), limit = 10) {
  if (!device || typeof device !== 'object' || !Number.isFinite(now) ||
      !Number.isSafeInteger(limit) || limit < 1 || limit > 60) return false;
  if (!Number.isFinite(device.frameWindowStart) || now < device.frameWindowStart ||
      now - device.frameWindowStart >= 1000) {
    device.frameWindowStart = now;
    device.frameCount = 0;
  }
  if (!Number.isSafeInteger(device.frameCount) || device.frameCount < 0) device.frameCount = 0;
  if (device.frameCount >= limit) return false;
  device.frameCount += 1;
  return true;
}

/** Strict schema validation for the legacy, local UI-action vocabulary. */
export function validRemoteAction(action) {
  if (!action || typeof action !== 'object' || Array.isArray(action)) return false;
  const inRange = value => Number.isFinite(value) && value >= 0 && value <= 10000;
  switch (action.kind) {
    case 'tap':
      return inRange(action.x) && inRange(action.y);
    case 'swipe':
      return inRange(action.x1) && inRange(action.y1) && inRange(action.x2) && inRange(action.y2);
    case 'type':
      return typeof action.text === 'string' && action.text.trim().length > 0 && action.text.length <= 2000;
    case 'click_text':
      return typeof action.text === 'string' && action.text.trim().length > 0 && action.text.length <= 120;
    case 'open_app':
      return typeof action.appName === 'string' && action.appName.trim().length > 0 && action.appName.length <= 80;
    default:
      return false;
  }
}


/**
 * Fail-closed authorization for an already-approved remote-control action.
 * The target's current opt-in and the session's current control mode are
 * checked on every action, not only when the original request was approved.
 */
export function canUseRemoteControl(session, requesterId, targetId, now = Date.now()) {
  if (!session?.devices || !(session.devices instanceof Map) ||
      typeof requesterId !== 'string' || typeof targetId !== 'string' ||
      !requesterId || !targetId || requesterId === targetId || !Number.isFinite(now)) return false;
  if (session.controlMode !== 'mutual' && session.controlMode !== 'master') return false;
  const requester = session.devices.get(requesterId);
  const target = session.devices.get(targetId);
  if (!requester || !target || target.sharePermissions?.remote_control !== true) return false;
  if (session.controlMode === 'master' && requester.role !== 'owner') return false;
  const expiresAt = target.controlGrants instanceof Map ? target.controlGrants.get(requesterId) : 0;
  return Number.isFinite(expiresAt) && expiresAt > now;
}


export function validMissingTransferIndexes(indexes, chunkCount) {
  if (!Array.isArray(indexes) || !Number.isSafeInteger(chunkCount) || chunkCount < 1 || chunkCount > 2200 ||
      indexes.length > chunkCount || indexes.length > 2200) return false;
  const seen = new Set();
  for (const index of indexes) {
    if (!Number.isSafeInteger(index) || index < 0 || index >= chunkCount || seen.has(index)) return false;
    seen.add(index);
  }
  return true;
}


/**
 * Remove expired or malformed per-device grants and in-flight work.
 * Some entries carry numeric expiries; request/transfer records carry
 * an object with an expiresAt field. Invalid expiry data fails closed.
 */
export function canCompleteFileTransfer(transfer, ok) {
  if (!transfer || ok !== true || !Number.isSafeInteger(transfer.chunkCount) ||
      transfer.chunkCount < 1 || transfer.chunkCount > 2200 ||
      !(transfer.chunks instanceof Map) || transfer.chunks.size !== transfer.chunkCount) return false;
  for (let index = 0; index < transfer.chunkCount; index += 1) {
    if (transfer.chunks.get(index) !== true) return false;
  }
  return true;
}

export function canStartFileTransfer(device, transferId, maxActive = 1) {
  const transfers = device?.incomingTransfers;
  return transfers instanceof Map &&
    typeof transferId === 'string' && /^[A-Za-z0-9_-]{12,64}$/.test(transferId) &&
    Number.isSafeInteger(maxActive) && maxActive >= 1 && maxActive <= 16 &&
    transfers.size < maxActive && !transfers.has(transferId);
}

/** Synchronize relay ACK state with the receiver's persisted missing-chunk bitmap. */

export function recordPersistedFileTransferChunks(transfer, missingIndexes) {
  if (!transfer || !Number.isSafeInteger(transfer.chunkCount) ||
      !(transfer.chunks instanceof Map) ||
      !validMissingTransferIndexes(missingIndexes, transfer.chunkCount)) return false;
  const missing = new Set(missingIndexes);
  for (let index = 0; index < transfer.chunkCount; index += 1) {
    if (missing.has(index)) transfer.chunks.delete(index);
    else transfer.chunks.set(index, true);
  }
  return true;
}

export function pruneExpiredDeviceState(device, now = Date.now()) {
  if (!device || typeof device !== 'object' || !Number.isFinite(now)) return 0;
  let removed = 0;
  const prune = (map, numeric = false) => {
    if (!(map instanceof Map)) return;
    for (const [key, value] of map) {
      const expiresAt = numeric ? value : (typeof value === 'number' ? value : value?.expiresAt);
      if (!Number.isFinite(expiresAt) || expiresAt <= now) {
        map.delete(key);
        removed += 1;
      }
    }
  };
  prune(device.pendingControlRequests);
  prune(device.pendingDataShares);
  prune(device.pendingRemoteActions);
  prune(device.incomingTransfers);
  prune(device.pendingTaskHandoffs);
  prune(device.controlGrants, true);
  prune(device.grants);
  return removed;
}


/** Bound queued relay output so a slow paired device cannot grow server memory without limit. */
export function canQueueRelayPayload(bufferedAmount, payloadBytes, maxBufferedBytes = 8 * 1024 * 1024) {
  return Number.isSafeInteger(bufferedAmount) && bufferedAmount >= 0 &&
    Number.isSafeInteger(payloadBytes) && payloadBytes >= 0 &&
    Number.isSafeInteger(maxBufferedBytes) && maxBufferedBytes > 0 &&
    payloadBytes <= maxBufferedBytes && bufferedAmount <= maxBufferedBytes - payloadBytes;
}


/** Rate-limit privacy-preserving proactive return nudges per paired recipient. */
export function consumeProactiveReturnBudget(device, targetId, now = Date.now(), intervalMs = 5 * 60_000) {
  if (!device || typeof device !== 'object' ||
      typeof targetId !== 'string' || !/^[A-Za-z0-9_-]{8,128}$/.test(targetId) ||
      !Number.isFinite(now) || !Number.isSafeInteger(intervalMs) ||
      intervalMs < 60_000 || intervalMs > 60 * 60_000) return false;
  device.proactiveReturnSentAt ||= new Map();
  if (!(device.proactiveReturnSentAt instanceof Map)) return false;
  const lastSentAt = device.proactiveReturnSentAt.get(targetId);
  if (Number.isFinite(lastSentAt) && now >= lastSentAt && now - lastSentAt < intervalMs) return false;
  device.proactiveReturnSentAt.set(targetId, now);
  while (device.proactiveReturnSentAt.size > 128) {
    device.proactiveReturnSentAt.delete(device.proactiveReturnSentAt.keys().next().value);
  }
  return true;
}

// Authenticated paired-device voice-call signaling policy. Media never passes
// through this relay; only opaque E2E-encrypted SDP/ICE signaling is forwarded.
export const VOICE_CALL_SIGNAL_KINDS = new Set([
  'voice_call_invite','voice_call_accept','voice_call_reject','voice_call_busy',
  'voice_call_offer','voice_call_answer','voice_call_ice','voice_call_end'
]);

export function validVoiceCallSignalEnvelope(kind, callId, nonce, ciphertext) {
  return VOICE_CALL_SIGNAL_KINDS.has(kind) &&
    typeof callId === 'string' && /^[A-Za-z0-9_-]{16,64}$/.test(callId) &&
    typeof nonce === 'string' && /^[A-Za-z0-9+/]{16,24}={0,2}$/.test(nonce) &&
    typeof ciphertext === 'string' && ciphertext.length >= 22 &&
    ciphertext.length <= 128 * 1024 && /^[A-Za-z0-9+/]+=*$/.test(ciphertext);
}

/** Mutating per-session call authorization with one caller/callee and bounded signaling. */
export function authorizeVoiceCallSignal(session, fromId, toId, kind, callId, now = Date.now()) {
  if (!session || !(session.devices instanceof Map) ||
      typeof fromId !== 'string' || typeof toId !== 'string' ||
      !fromId || !toId || fromId === toId ||
      !session.devices.has(fromId) || !session.devices.has(toId) ||
      !VOICE_CALL_SIGNAL_KINDS.has(kind) ||
      typeof callId !== 'string' || !/^[A-Za-z0-9_-]{16,64}$/.test(callId) ||
      !Number.isFinite(now)) return false;
  session.voiceCalls ||= new Map();
  session.voiceCallIds ||= new Map();
  for (const [id, call] of session.voiceCalls) {
    if (!call || !Number.isFinite(call.expiresAt) || call.expiresAt <= now || call.state === 'ended') {
      session.voiceCalls.delete(id);
    }
  }
  for (const [id, expiresAt] of session.voiceCallIds) {
    if (!Number.isFinite(expiresAt) || expiresAt <= now) session.voiceCallIds.delete(id);
  }
  const calls = session.voiceCalls;
  const call = calls.get(callId);
  if (kind === 'voice_call_invite') {
    // Keep a bounded replay tombstone after end/reject/expiry so a captured invite
    // cannot ring the same peer again with the same call ID.
    if (call || session.voiceCallIds.has(callId) || calls.size >= 100 ||
        session.voiceCallIds.size >= 1000) return false;
    for (const active of calls.values()) {
      if (active.callerId === fromId || active.calleeId === fromId ||
          active.callerId === toId || active.calleeId === toId) return false;
    }
    // Reserve the ID only after admission succeeds. A rejected busy invite must
    // not burn its call ID and prevent a legitimate retry after the active call ends.
    session.voiceCallIds.set(callId, now + 24 * 60 * 60 * 1000);
    calls.set(callId, { callerId: fromId, calleeId: toId, state: 'ringing',
      createdAt: now, expiresAt: now + 45_000, offerSent: false, answerSent: false, iceCounts: new Map() });
    return true;
  }
  if (!call || call.expiresAt <= now ||
      !((call.callerId === fromId && call.calleeId === toId) ||
        (call.calleeId === fromId && call.callerId === toId))) return false;
  const fromCallee = call.calleeId === fromId;
  if (kind === 'voice_call_accept') {
    if (!fromCallee || call.state !== 'ringing') return false;
    call.state = 'accepted'; call.expiresAt = now + 2 * 60 * 60 * 1000; return true;
  }
  if (kind === 'voice_call_reject' || kind === 'voice_call_busy') {
    if (!fromCallee || call.state !== 'ringing') return false;
    calls.delete(callId); return true;
  }
  if (kind === 'voice_call_offer') {
    if (fromCallee || call.state !== 'accepted' || call.offerSent) return false;
    call.offerSent = true; return true;
  }
  if (kind === 'voice_call_answer') {
    if (!fromCallee || call.state !== 'accepted' || !call.offerSent || call.answerSent) return false;
    call.answerSent = true; call.state = 'connected'; return true;
  }
  if (kind === 'voice_call_ice') {
    if (!['accepted','connected'].includes(call.state)) return false;
    const count = call.iceCounts.get(fromId) || 0;
    if (count >= 128) return false;
    call.iceCounts.set(fromId, count + 1); return true;
  }
  if (kind === 'voice_call_end') { calls.delete(callId); return true; }
  return false;
}

/** Release all in-memory voice-call leases involving a disconnected peer. */
export function clearVoiceCallsForDevice(session, deviceId) {
  if (!session || !(session.voiceCalls instanceof Map) ||
      typeof deviceId !== 'string' || !deviceId) return 0;
  let cleared = 0;
  for (const [callId, call] of session.voiceCalls) {
    if (call?.callerId === deviceId || call?.calleeId === deviceId) {
      session.voiceCalls.delete(callId); cleared++;
    }
  }
  return cleared;
}
