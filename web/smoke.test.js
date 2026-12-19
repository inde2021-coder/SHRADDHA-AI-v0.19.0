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
  assert.ok(app.includes("$('#agentSearch').addEventListener('input', renderAgentLibrary)"));
  assert.ok(app.includes("$('#agentCategory').addEventListener('change', renderAgentLibrary)"));
  assert.ok(app.includes('function renderAgentLibrary()'));
  assert.ok(app.includes('function selectAgent(key)'));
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
  assert.ok(html.includes('id="agentSearch"'));
  assert.ok(html.includes('id="agentCategory"'));
  assert.ok(app.includes('const agentProfiles = {'));
  assert.ok(app.includes("creator: { name: 'लेखन एवं क्रिएटिव एजेंट'"));
  assert.ok(app.includes("business: { name: 'व्यवसाय एवं योजना एजेंट'"));
  assert.ok(app.includes("downloadAgentProfile(key)"));
  assert.ok(app.includes("URL.createObjectURL(new Blob([JSON.stringify(payload, null, 2)]"));
  assert.ok(app.includes("actions.append(use, download)"));
  assert.ok(app.includes("use.addEventListener('click', () => selectAgent(key))"));
  assert.ok(html.includes('id="expertForm"'));
  assert.ok(app.includes("'/api/expert/assist'"));
  assert.ok(app.includes("'Authorization': 'Bearer ' + sessionToken"));
  assert.ok(backend.includes("if (!passwordChatSession && !gatewayAuthorized(req))"));
});


test('responsive UI guardrails prevent narrow-screen clipping and fixed-height overflow', () => {
  const css = readFileSync(new URL('./styles.css', import.meta.url), 'utf8');
  assert.ok(css.includes('min-height: 100dvh'));
  assert.ok(css.includes('@media (max-width: 380px)'));
  assert.ok(css.includes('@media (max-height: 620px)'));
  assert.ok(css.includes('overflow-wrap: anywhere'));
  assert.ok(css.includes('.topbar { min-height: 62px; height: auto; flex-wrap: nowrap;'));
});
