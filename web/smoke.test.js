import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const html = readFileSync(new URL('./index.html', import.meta.url), 'utf8');
const app = readFileSync(new URL('./app.js', import.meta.url), 'utf8');
const backend = readFileSync(new URL('../backend/server.js', import.meta.url), 'utf8');
const passwordAuth = readFileSync(new URL('../backend/password-auth.js', import.meta.url), 'utf8');

test('every ID-addressable interactive control has an app handler', () => {
  const ids = [...html.matchAll(/<button\\b[^>]*\\bid="([^"]+)"/g)].map(match => match[1]);
  for (const id of ids) assert.ok(app.includes("$('#" + id + "')"), 'Missing handler reference for button #' + id);
  assert.match(app, /querySelectorAll\\('\.nav'\\).*addEventListener/s);
  assert.match(app, /querySelectorAll\\('\[data-prompt\]'\\).*addEventListener/s);
  assert.match(app, /querySelectorAll\\('\[data-tool\]'\\).*addEventListener/s);
  assert.match(app, /#chatForm'\\)\\.addEventListener\\('submit'/);
  assert.match(app, /#prompt'\\)\\.addEventListener\\('keydown'/);
});

test('Web login uses username/password and stores only a tab-scoped session token', () => {
  assert.match(html, /id="loginUsername"[^>]*type="text"/);
  assert.match(html, /id="loginPassword"[^>]*type="password"/);
  assert.match(app, /fetch\\(RELAY_URL \\+ '\\/api\\/auth\\/login'/);
  assert.match(app, /sessionStorage\\.setItem\\(SESSION_KEY, sessionToken\\)/);
  assert.match(app, /Authorization': 'Bearer ' \\+ sessionToken/);
  assert.doesNotMatch(app, /GoogleAuthProvider|signInWithPopup|currentUser\\.getIdToken/);
});

test('Web chat sends authenticated prompts to the secure relay, never provider secrets', () => {
  assert.match(app, /fetch\\(RELAY_URL \\+ '\\/api\\/chat'/);
  assert.match(app, /provider: 'auto'/);
  assert.doesNotMatch(app, /AIzaSy[A-Za-z0-9_-]{20,}|GEMINI_API_KEY|GATEWAY_TOKEN/);
  assert.doesNotMatch(app, /function reply\\(/);
});

test('relay password login verifies credentials and signs bounded sessions', () => {
  assert.match(backend, /routePath === '\\/api\\/auth\\/login'/);
  assert.match(backend, /verifyLoginPassword\\(suppliedPassword, passwordHash\\)/);
  assert.match(backend, /issuePasswordSession\\(username, sessionSecret\\)/);
  assert.match(backend, /verifyPasswordSession\\(/);
  assert.match(backend, /attempt\\.count > 8/);
  assert.match(passwordAuth, /scryptSync/);
  assert.match(passwordAuth, /createHmac\\('sha256'/);
});
