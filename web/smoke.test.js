import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const html = readFileSync(new URL('./index.html', import.meta.url), 'utf8');
const app = readFileSync(new URL('./app.js', import.meta.url), 'utf8');
const backend = readFileSync(new URL('../backend/server.js', import.meta.url), 'utf8');
const passwordAuth = readFileSync(new URL('../backend/password-auth.js', import.meta.url), 'utf8');

test('every ID-addressable interactive control has an app handler', () => {
  const ids = [...html.matchAll(/<button\b[^>]*\bid="([^"]+)"/g)].map(match => match[1]);
  for (const id of ids) assert.ok(app.includes("$('" + '#' + id + "')"), 'Missing handler reference for button #' + id);
  assert.ok(app.includes("querySelectorAll('.nav')"));
  assert.ok(app.includes("querySelectorAll('[data-prompt]')"));
  assert.ok(app.includes("querySelectorAll('[data-agent]')"));
  assert.ok(app.includes("querySelectorAll('[data-download-agent]')"));
  assert.ok(app.includes("$('#chatForm').addEventListener('submit'"));
  assert.ok(app.includes("$('#prompt').addEventListener('keydown'"));
});

test('Web login uses username/password and stores a tab-scoped session token', () => {
  assert.ok(html.includes('id="loginUsername"'));
  assert.ok(html.includes('id="loginPassword"'));
  assert.ok(html.includes('type="password"'));
  assert.ok(app.includes("'/api/auth/login'"));
  assert.ok(app.includes('sessionStorage.setItem(SESSION_KEY, sessionToken)'));
  assert.ok(app.includes("'Authorization': 'Bearer ' + sessionToken"));
  assert.ok(!app.includes('GoogleAuthProvider'));
  assert.ok(!app.includes('signInWithPopup'));
  assert.ok(!app.includes('currentUser.getIdToken'));
});

test('Web chat sends authenticated prompts to the secure relay without exposing provider secrets', () => {
  assert.ok(app.includes("'/api/chat'"));
  assert.ok(app.includes("provider: 'auto'"));
  assert.ok(!/AIzaSy[A-Za-z0-9_-]{20,}/.test(app));
  assert.ok(!app.includes('GEMINI_API_KEY'));
  assert.ok(!app.includes('GATEWAY_TOKEN'));
  assert.ok(!app.includes('function reply('));
});

test('relay password login verifies credentials and signs bounded sessions', () => {
  assert.ok(backend.includes("routePath === '/api/auth/login'"));
  assert.ok(backend.includes('verifyLoginPassword(suppliedPassword, passwordHash)'));
  assert.ok(backend.includes('issuePasswordSession(username, sessionSecret)'));
  assert.ok(backend.includes('verifyPasswordSession('));
  assert.ok(backend.includes('attempt.count > 8'));
  assert.ok(passwordAuth.includes('scryptSync'));
  assert.ok(passwordAuth.includes("createHmac('sha256'"));
});

test('Agent Library downloads profiles and calls authenticated expert endpoint', () => {
  assert.ok(html.includes('id="agentLibrary"'));
  assert.ok(html.includes('data-download-agent="creator"'));
  assert.ok(html.includes('id="expertForm"'));
  assert.ok(app.includes("'/api/expert/assist'"));
  assert.ok(app.includes("'Authorization': 'Bearer ' + sessionToken"));
  assert.ok(app.includes('URL.createObjectURL(new Blob([payload]'));
  assert.ok(backend.includes("if (!passwordChatSession && !gatewayAuthorized(req))"));
});
