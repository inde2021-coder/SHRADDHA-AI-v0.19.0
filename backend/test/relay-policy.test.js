import test from 'node:test';
import assert from 'node:assert/strict';
import { canShareVisualFrame, consumeVisualFrameBudget, clearPendingRemoteActionsForDevice, revokePairedDevice, matchesPendingRemoteActionResult, ALLOWED_E2E_MESSAGE_KINDS } from '../relay-policy.js';

test('relay permits both authenticated remote workflow control message kinds', () => {
  assert.equal(ALLOWED_E2E_MESSAGE_KINDS.has('remote_workflow_control'), true);
  assert.equal(ALLOWED_E2E_MESSAGE_KINDS.has('remote_workflow_control_result'), true);
  assert.equal(ALLOWED_E2E_MESSAGE_KINDS.has('remote_workflow_control_unlisted'), false);
});

test('visual frame permission is opt-in and fails closed', () => {
  assert.equal(canShareVisualFrame({}, 1), false);
  assert.equal(canShareVisualFrame({ screen: 'true' }, 1), false);
  assert.equal(canShareVisualFrame({ screen: true }, 1), true);
  assert.equal(canShareVisualFrame({ camera: true }, 2), true);
  assert.equal(canShareVisualFrame({ screen: true }, 2), false);
  assert.equal(canShareVisualFrame({ screen: true, camera: true }, 3), false);
  assert.equal(canShareVisualFrame(null, 1), false);
});

test('visual frame budget permits at most ten frames per second', () => {
  const device = {};
  for (let i = 0; i < 10; i += 1) assert.equal(consumeVisualFrameBudget(device, 1000, 10), true);
  assert.equal(consumeVisualFrameBudget(device, 1000, 10), false);
  assert.equal(device.frameCount, 10);
});

test('visual frame budget resets on next window and clock rollback', () => {
  const device = { frameWindowStart: 1000, frameCount: 10 };
  assert.equal(consumeVisualFrameBudget(device, 2000, 10), true);
  assert.equal(device.frameCount, 1);
  assert.equal(consumeVisualFrameBudget(device, 1500, 10), true);
  assert.equal(device.frameWindowStart, 1500);
  assert.equal(device.frameCount, 1);
});

test('invalid budget inputs fail closed', () => {
  assert.equal(consumeVisualFrameBudget(null, 0, 10), false);
  assert.equal(consumeVisualFrameBudget({}, 0, 0), false);
});


test('pending action results remain valid after the original control grant expires', () => {
  const pending = {
    requesterId: 'requester-device',
    actionKind: 'open_app',
    expiresAt: 5000,
  };
  assert.equal(matchesPendingRemoteActionResult(
    pending, 'requester-device', 'action_123456', 'open_app', 4999
  ), true);
  assert.equal(matchesPendingRemoteActionResult(
    pending, 'requester-device', 'action_123456', 'open_app', 5000
  ), false);
  assert.equal(matchesPendingRemoteActionResult(
    pending, 'other-requester', 'action_123456', 'open_app', 4999
  ), false);
  assert.equal(matchesPendingRemoteActionResult(
    pending, 'requester-device', 'action_123456', 'tap', 4999
  ), false);
  assert.equal(matchesPendingRemoteActionResult(
    pending, 'requester-device', 'bad-id', 'open_app', 4999
  ), false);
});

test('disconnect cleanup removes pending remote actions in both directions', () => {
  const target = { pendingRemoteActions: new Map([
    ['from-other', { requesterId: 'other', actionKind: 'tap', expiresAt: 5000 }],
    ['from-device', { requesterId: 'device-a', actionKind: 'open_app', expiresAt: 5000 }],
  ]) };
  const peer = { pendingRemoteActions: new Map([
    ['to-device', { requesterId: 'device-a', actionKind: 'tap', expiresAt: 5000 }],
    ['to-other', { requesterId: 'other', actionKind: 'tap', expiresAt: 5000 }],
  ]) };
  const session = { devices: new Map([['device-a', target], ['peer-b', peer]]) };

  assert.equal(clearPendingRemoteActionsForDevice(session, 'device-a'), 3);
  assert.equal(target.pendingRemoteActions.size, 0);
  assert.equal(peer.pendingRemoteActions.has('to-device'), false);
  assert.equal(peer.pendingRemoteActions.has('to-other'), true);
});

test('only an owner can revoke a peer and revocation clears correlations', () => {
  let closeArgs = null;
  const owner = { role: 'owner' };
  const member = { role: 'member' };
  const target = {
    controlGrants: new Map([['device-a', true]]),
    pendingControlRequests: new Map([['request-1', true]]),
    grants: new Map([['grant-1', true]]),
    incomingTransfers: new Map([['transfer-1', true]]),
    pendingTaskHandoffs: new Map([['task-1', true]]),
    pendingRemoteActions: new Map([['action-1', { requesterId: 'owner', actionKind: 'tap', expiresAt: 5000 }]]),
    socket: { close: (...args) => { closeArgs = args; } },
  };
  const session = { devices: new Map([['owner', owner], ['member', member], ['target', target]]) };

  assert.equal(revokePairedDevice(session, 'target', 'member'), false);
  assert.equal(session.devices.has('target'), true);
  assert.equal(revokePairedDevice(session, 'target', 'owner'), true);
  assert.equal(session.devices.has('target'), false);
  assert.deepEqual(closeArgs, [4003, 'Device revoked by owner']);
  assert.equal(target.pendingRemoteActions.size, 0);
});
