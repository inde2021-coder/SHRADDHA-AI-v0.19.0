import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const html = readFileSync(new URL('./index.html', import.meta.url), 'utf8');
const app = readFileSync(new URL('./app.js', import.meta.url), 'utf8');
const config = readFileSync(new URL('./firebase-config.js', import.meta.url), 'utf8');
const backend = readFileSync(new URL('../backend/server.js', import.meta.url), 'utf8');

test('every ID-addressable interactive control has an app handler', () => {
  const ids = [...html.matchAll(/<button\\b[^>]*\\bid="([^"]+)"/g)].map(match => match[1]);
  for (const id of ids) assert.ok(app.includes("$('" + '#' + id + "')"), 'Missing handler reference for button #' + id);
  assert.match(app, /querySelectorAll\\('\.nav'\\).*addEventListener/s);
  assert.match(app, /querySelectorAll\\('\[data-prompt\\]'\\).*addEventListener/s);
  assert.match(app, /querySelectorAll\\('\[data-tool\\]'\\).*addEventListener/s);
  assert.match(app, /#chatForm'\\)\\.addEventListener\\('submit'/);
  assert.match(app, /#prompt'\\)\\.addEventListener\\('keydown'/);
});

test('chat sends authenticated prompts to the real relay instead of canned replies', () => {
  assert.match(app, /fetch\\(RELAY_URL \\+ '\\/api\\/chat'/);
  assert.match(app, /X-Firebase-ID-Token/);
  assert.match(app, /currentUser\\.getIdToken\\(\\)/);
  assert.doesNotMatch(app, /function reply\\(/);
  assert.doesNotMatch(app, /setTimeout\\(\\(\\) => \\{\\s*lastReply = reply/);
});

test('Firebase configuration fails closed until the real Web API key is supplied', () => {
  assert.match(config, /apiKey: ''/);
  assert.doesNotMatch(app, /AIzaSyDUMMY/);
});

test('relay allows the Web origin and verifies Firebase ID tokens for web chat', () => {
  assert.match(backend, /Access-Control-Allow-Origin/);
  assert.match(backend, /if \\(req\\.method === 'OPTIONS'\\)/);
  assert.match(backend, /authenticatedFirebaseUid\\(req\\)/);
  assert.match(backend, /X-Firebase-ID-Token/);
});
