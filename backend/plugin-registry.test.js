import test from 'node:test';
import assert from 'node:assert/strict';
import { generateKeyPairSync, sign } from 'node:crypto';
import { canonicalPluginPayload, validatePluginManifest, verifyPluginManifest, authorizePluginAction } from './plugin-registry.js';

const { publicKey, privateKey } = generateKeyPairSync('ed25519');
const trustedKeys = { 'shraddha.core': publicKey.export({ type: 'spki', format: 'der' }).toString('base64') };
function signed(overrides = {}) {
  const payload = {
    id: 'sample.notes', name: 'Sample Notes', version: '1.0.0',
    capabilities: ['create_note'],
    actions: [{ type: 'create_note', title: 'Hello', body: 'A safe declarative note.' }],
    ...overrides
  };
  const manifest = { ...payload, keyId: 'shraddha.core' };
  manifest.signature = sign(null, canonicalPluginPayload(manifest), privateKey).toString('base64url');
  return manifest;
}

test('accepts a trusted Ed25519-signed declarative plugin', () => {
  const result = verifyPluginManifest(signed(), trustedKeys);
  assert.equal(result.verified, true);
  assert.equal(result.execution, 'declarative-allowlisted-only');
  assert.equal(result.id, 'sample.notes');
});

test('rejects modified payload after signing', () => {
  const manifest = signed();
  manifest.actions[0].body = 'tampered';
  assert.throws(() => verifyPluginManifest(manifest, trustedKeys), /signature verification failed/);
});

test('rejects unknown capabilities and arbitrary executable payloads', () => {
  assert.throws(() => validatePluginManifest(signed({ capabilities: ['shell_exec'] })), /unsupported capability/);
  assert.throws(() => validatePluginManifest(signed({ script: 'process.exit(0)' })), /Executable or remote/);
  assert.throws(() => validatePluginManifest(signed({ actions: [{ type: 'open_url' }] })), /not allowed/);
  assert.throws(() => validatePluginManifest(signed({ actions: [{ type: 'create_note', title: 'x', body: 'y', url: 'https://evil.example' }] })), /unsupported field/);
});

test('rejects untrusted keys and malformed manifests', () => {
  assert.throws(() => verifyPluginManifest(signed(), {}), /not trusted/);
  assert.throws(() => validatePluginManifest(signed({ id: '../bad' })), /id is invalid/);
  assert.throws(() => validatePluginManifest(signed({ version: 'latest' })), /semantic version/);
});

test('authorizes only an exact signed declarative action after explicit approval', () => {
  const manifest = signed();
  const result = authorizePluginAction(manifest, trustedKeys, 0, true);
  assert.equal(result.verified, true);
  assert.equal(result.execution, 'client-local-allowlisted');
  assert.deepEqual(result.action, manifest.actions[0]);
  assert.throws(() => authorizePluginAction(manifest, trustedKeys, 0, false), /Explicit user confirmation/);
  assert.throws(() => authorizePluginAction(manifest, trustedKeys, 4, true), /index is invalid/);
  const tampered = signed();
  tampered.actions[0].body = 'changed';
  assert.throws(() => authorizePluginAction(tampered, trustedKeys, 0, true), /signature verification failed/);
});

test('supports approved clipboard and public HTTPS actions but rejects unsafe URLs', () => {
  const copy = signed({ capabilities: ['copy_text'], actions: [{ type: 'copy_text', title: 'Copy', body: 'Approved text' }] });
  assert.equal(verifyPluginManifest(copy, trustedKeys).actions[0].type, 'copy_text');
  const link = signed({ capabilities: ['open_https_url'], actions: [{ type: 'open_https_url', title: 'Open docs', url: 'https://developer.android.com' }] });
  assert.equal(verifyPluginManifest(link, trustedKeys).actions[0].type, 'open_https_url');
  for (const url of [
    'http://example.com',
    'https://localhost',
    'https://127.0.0.1',
    'https://127.1',
    'https://2130706433',
    'https://0x7f000001',
    'https://0177.0.0.1',
    'https://user:pass@example.com',
    'https://service.internal/page',
    'https://service.example.com:8443/page',
    'https://docs.example.com/page?access_token=abc',
    'https://docs.example.com/page?api_key=abc',
    'https://docs.example.com/page?session=abc',
    'https://docs.example.com/page?state=abc',
    'https://docs.example.com/page?nonce=abc',
    'https://docs.example.com/page?jwt=abc'
  ]) {
    assert.throws(() => validatePluginManifest(signed({ capabilities: ['open_https_url'], actions: [{ type: 'open_https_url', title: 'Unsafe', url }] })), /public HTTPS/);
  }
});
test('rejects hidden Unicode controls in plugin identity and action display text', () => {
  assert.throws(() => validatePluginManifest(signed({ name: 'Sample\u202ENotes' })), /name is invalid/);
  assert.throws(() => validatePluginManifest(signed({
    actions: [{ type: 'create_note', title: 'Hello\u2066', body: 'safe body' }]
  })), /note action is invalid/);
  assert.throws(() => validatePluginManifest(signed({
    actions: [{ type: 'create_note', title: 'Hello', body: 'unsafe\u0000body' }]
  })), /note action is invalid/);
  assert.doesNotThrow(() => validatePluginManifest(signed({
    actions: [{ type: 'create_note', title: 'Hello', body: 'line one\nline two' }]
  })));
});

test('rejects private suffixes and ambiguous URL authorities in signed plugin links', () => {
  for (const url of [
    'https://printer.home.arpa',
    'https://service.corp',
    'https://service.intranet',
    'https://hidden.onion',
    'https://developer.android.com:',
    'https://developer.android.com/#',
    'https://developer\\.android.com'
  ]) {
    assert.throws(() => validatePluginManifest(signed({
      capabilities: ['open_https_url'],
      actions: [{ type: 'open_https_url', title: 'Unsafe', url }]
    })), /public HTTPS/);
  }
});

test('rejects actions whose capability was not declared', () => {
  const manifest = signed({
    capabilities: ['create_note'],
    actions: [{ type: 'copy_text', title: 'Copy', body: 'Approved text' }]
  });
  assert.throws(
    () => validatePluginManifest(manifest),
    /capability not declared/
  );
});

test('rejects unused capabilities and unknown action or manifest fields', () => {
  assert.throws(() => validatePluginManifest(signed({ capabilities: ['read_memory'] })), /unsupported capability/);
  assert.throws(() => validatePluginManifest(signed({ actions: [{ type: 'create_note', title: 'x', body: 'y', extra: true }] })), /unsupported field/);
  assert.throws(() => validatePluginManifest(signed({ displayUrl: 'https://example.com' })), /unsupported field/);
});
