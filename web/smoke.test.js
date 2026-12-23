import test from 'node:test';
import assert from 'node:assert/strict';
import { detectLanguage, normalizeLanguagePreference, speechRecognitionLocale, speechSynthesisLocale } from './language.js';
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


test('Web language selector normalizes only the configured language choices', () => {
  for (const language of ['AUTO', 'HINDI', 'HINGLISH', 'ENGLISH', 'MARATHI', 'SANSKRIT', 'PAWARI']) {
    assert.equal(normalizeLanguagePreference(language.toLowerCase()), language);
  }
  assert.equal(normalizeLanguagePreference('unknown-language'), 'AUTO');
});

test('Web language detection mirrors Android and PC configured marker policy', () => {
  assert.equal(detectLanguage('theek ho mujhe batao').language, 'HINGLISH');
  assert.equal(detectLanguage('tumhe kya chahiye').language, 'HINGLISH');
  assert.equal(detectLanguage('hello please help me').language, 'ENGLISH');
  assert.equal(detectLanguage('नमस्ते, मुझे मदद चाहिए').language, 'HINDI');
  assert.equal(detectLanguage('मला मदत पाहिजे').language, 'MARATHI');
  assert.equal(detectLanguage('अहम् विद्यालयं गच्छामि').language, 'SANSKRIT');
  assert.equal(detectLanguage('नमस्ते hello').language, 'HINGLISH');
  assert.equal(detectLanguage('मला please help').language, 'UNKNOWN');
  assert.equal(detectLanguage('पावरी अज्ञात वाक्य').language, 'UNKNOWN');
  assert.equal(detectLanguage('unfamiliar roman words').language, 'UNKNOWN');
  assert.equal(detectLanguage('').language, 'UNKNOWN');
  assert.equal(detectLanguage('hello '.repeat(1001)).language, 'UNKNOWN');
});

test('Web speech recognition uses the selected locale and blocks unverified Powari ASR', () => {
  assert.equal(speechRecognitionLocale('HINDI', 'en-US'), 'hi-IN');
  assert.equal(speechRecognitionLocale('MARATHI', 'en-US'), 'mr-IN');
  assert.equal(speechRecognitionLocale('SANSKRIT', 'en-US'), 'sa-IN');
  assert.equal(speechRecognitionLocale('AUTO', 'en-US'), 'en-IN');
  assert.equal(speechRecognitionLocale('PAWARI', 'hi-IN'), null);
});

test('Web speech synthesis does not substitute another language for Powari', () => {
  assert.equal(speechSynthesisLocale('PAWARI', 'नमस्ते'), null);
  assert.equal(speechSynthesisLocale('MARATHI', 'मला पाणी पाहिजे'), 'mr-IN');
  assert.equal(speechSynthesisLocale('SANSKRIT', 'अहम् विद्यालयं गच्छामि'), 'sa-IN');
  assert.equal(speechSynthesisLocale('HINGLISH', 'kya haal hai'), null);
  assert.equal(speechSynthesisLocale('AUTO', 'अस्पष्ट देवनागरी पाठ'), null);
  assert.equal(speechSynthesisLocale('AUTO', 'unfamiliar roman text'), null);
});
