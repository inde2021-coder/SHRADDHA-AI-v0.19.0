const RELAY_URL = 'https://shraddha-ai-secure-relay-2bvz.onrender.com';
const SESSION_KEY = 'shraddha_password_session';
const $ = selector => document.querySelector(selector);
const views = { chat: $('#chatView'), voice: $('#voiceView'), tools: $('#toolsView'), about: $('#aboutView') };
let lastReply = '';
let sessionToken = sessionStorage.getItem(SESSION_KEY) || '';
let busy = false;

function showView(name) {
  Object.entries(views).forEach(([key, view]) => view.classList.toggle('active', key === name));
  document.querySelectorAll('.nav').forEach(button => button.classList.toggle('active', button.dataset.view === name));
  $('#pageTitle').textContent = ({ chat: 'बातचीत', voice: 'आवाज़', tools: 'सुविधाएँ', about: 'जानकारी' })[name];
  $('#sidebar').classList.remove('open');
}
function addMessage(text, who) {
  const element = document.createElement('div');
  element.className = 'message ' + who;
  element.textContent = text;
  $('#messages').append(element);
  $('#welcome').style.display = 'none';
  element.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
}
function setAuthUi(signedIn) {
  $('#authStatus').textContent = signedIn ? 'पासवर्ड से साइन इन' : 'साइन इन नहीं';
  $('#authBtn').textContent = signedIn ? 'साइन आउट' : 'पासवर्ड से लॉगिन';
  $('#passwordStatus').textContent = signedIn ? 'Password Login सक्रिय' : 'Password Login आवश्यक';
  $('#chatStatus').textContent = signedIn ? 'साइन इन; AI सेवा तैयार' : 'साइन इन आवश्यक';
}
function showLoginError(message) {
  $('#loginError').textContent = String(message || 'लॉगिन नहीं हो सका।').slice(0, 220);
}
setAuthUi(Boolean(sessionToken));
$('#authBtn').addEventListener('click', () => {
  if (sessionToken) {
    sessionStorage.removeItem(SESSION_KEY);
    sessionToken = '';
    setAuthUi(false);
    addMessage('आप साइन आउट हो गए हैं।', 'assistant');
    return;
  }
  showLoginError('');
  $('#loginDialog').showModal();
  $('#loginUsername').focus();
});
$('#cancelLogin').addEventListener('click', () => $('#loginDialog').close());
$('#loginForm').addEventListener('submit', async event => {
  event.preventDefault();
  const button = $('#loginSubmit');
  button.disabled = true;
  showLoginError('');
  try {
    const response = await fetch(RELAY_URL + '/api/auth/login', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ username: $('#loginUsername').value.trim(), password: $('#loginPassword').value })
    });
    const data = await response.json().catch(() => ({}));
    if (!response.ok || !data.token) throw new Error(data.error || 'यूज़रनेम या पासवर्ड गलत है।');
    sessionToken = String(data.token);
    sessionStorage.setItem(SESSION_KEY, sessionToken);
    $('#loginPassword').value = '';
    $('#loginDialog').close();
    setAuthUi(true);
    addMessage('लॉगिन सफल। अब आप श्रद्धा AI से बातचीत कर सकते हैं।', 'assistant');
  } catch (error) {
    showLoginError(error instanceof TypeError ? 'Backend से कनेक्शन नहीं बन पाया। इंटरनेट जाँचें।' : error.message);
  } finally {
    button.disabled = false;
  }
});

document.querySelectorAll('.nav').forEach(button => button.addEventListener('click', () => showView(button.dataset.view)));
$('#menuBtn').addEventListener('click', () => $('#sidebar').classList.toggle('open'));
$('#newChat').addEventListener('click', () => {
  $('#messages').replaceChildren();
  $('#welcome').style.display = 'block';
  lastReply = '';
  showView('chat');
});
async function send(prompt) {
  const value = String(prompt || '').trim();
  if (!value || busy) return;
  if (!sessionToken) {
    addMessage('बातचीत शुरू करने से पहले ऊपर Password Login करें।', 'assistant');
    $('#authBtn').click();
    return;
  }
  addMessage(value, 'user');
  $('#prompt').value = '';
  busy = true;
  $('#chatForm').querySelector('[type="submit"]').disabled = true;
  const pending = document.createElement('div');
  pending.className = 'message assistant pending';
  pending.textContent = 'श्रद्धा सोच रही है…';
  $('#messages').append(pending);
  try {
    const response = await fetch(RELAY_URL + '/api/chat', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'Authorization': 'Bearer ' + sessionToken },
      body: JSON.stringify({ prompt: value, provider: 'auto' })
    });
    const data = await response.json().catch(() => ({}));
    if (response.status === 401) { sessionStorage.removeItem(SESSION_KEY); sessionToken = ''; setAuthUi(false); }
    if (!response.ok) throw new Error(data.error || ('AI सेवा त्रुटि (' + response.status + ')'));
    lastReply = String(data.answer || '').trim();
    if (!lastReply) throw new Error('AI सेवा से खाली जवाब मिला।');
    pending.remove();
    addMessage(lastReply, 'assistant');
    $('#chatStatus').textContent = 'AI सेवा उत्तर दे रही है';
  } catch (error) {
    pending.remove();
    const message = error instanceof TypeError
      ? 'Relay तक browser connection नहीं बन पाया। CORS और network जाँचें।'
      : friendlyError(error);
    addMessage('अभी जवाब नहीं मिल सका: ' + message, 'assistant');
    $('#chatStatus').textContent = 'AI सेवा उपलब्ध नहीं';
  } finally {
    busy = false;
    $('#chatForm').querySelector('[type="submit"]').disabled = false;
  }
}
$('#chatForm').addEventListener('submit', event => { event.preventDefault(); send($('#prompt').value); });
$('#prompt').addEventListener('keydown', event => {
  if (event.key === 'Enter' && !event.shiftKey) { event.preventDefault(); $('#chatForm').requestSubmit(); }
});
document.querySelectorAll('[data-prompt]').forEach(button => button.addEventListener('click', () => send(button.dataset.prompt)));
document.querySelectorAll('[data-tool]').forEach(button => button.addEventListener('click', () => {
  showView('chat');
  send(button.dataset.tool + ' में मेरी मदद करो।');
}));

const SpeechRecognition = window.SpeechRecognition || window.webkitSpeechRecognition;
$('#voiceStatus').textContent = SpeechRecognition ? 'ब्राउज़र उपलब्ध' : 'ब्राउज़र सपोर्ट नहीं';
let recognition;
if (SpeechRecognition) {
  recognition = new SpeechRecognition();
  recognition.lang = 'hi-IN';
  recognition.interimResults = true;
  recognition.onresult = event => {
    let transcript = '';
    for (let i = event.resultIndex; i < event.results.length; i++) transcript += event.results[i][0].transcript;
    $('#transcript').textContent = transcript;
    $('#prompt').value = transcript;
  };
  recognition.onerror = event => { $('#transcript').textContent = 'माइक्रोफोन त्रुटि: ' + event.error; };
  recognition.onend = () => { $('#listenBtn').textContent = '🎙 फिर से सुनें'; };
} else {
  $('#listenBtn').disabled = true;
  $('#transcript').textContent = 'इस ब्राउज़र में Speech Recognition उपलब्ध नहीं है।';
}
$('#listenBtn').addEventListener('click', () => {
  if (!recognition) return;
  try { recognition.start(); $('#listenBtn').textContent = 'सुन रही हूँ…'; }
  catch { $('#transcript').textContent = 'माइक्रोफोन पहले से सक्रिय है।'; }
});
$('#voiceShortcut').addEventListener('click', () => { showView('voice'); $('#listenBtn').click(); });
$('#speakBtn').addEventListener('click', () => {
  if (!('speechSynthesis' in window)) { $('#transcript').textContent = 'इस ब्राउज़र में आवाज़ उपलब्ध नहीं है।'; return; }
  if (!lastReply) { $('#transcript').textContent = 'पहले बातचीत में AI जवाब प्राप्त करें।'; return; }
  const utterance = new SpeechSynthesisUtterance(lastReply);
  utterance.lang = 'hi-IN';
  speechSynthesis.cancel();
  speechSynthesis.speak(utterance);
});

async function health() {
  try {
    const response = await fetch(RELAY_URL + '/health', { cache: 'no-store' });
    if (!response.ok) throw new Error('HTTP ' + response.status);
    const result = await response.json();
    if (!result.ok) throw new Error('Relay health check failed');
    $('#statusDot').className = 'status-dot ok';
    $('#connectionText').textContent = 'Relay ऑनलाइन';
    $('#relayPillText').textContent = 'Relay ऑनलाइन';
    $('#relayStatus').textContent = 'ऑनलाइन';
  } catch {
    $('#statusDot').className = 'status-dot bad';
    $('#connectionText').textContent = 'Relay उपलब्ध नहीं';
    $('#relayPillText').textContent = 'Relay ऑफलाइन';
    $('#relayStatus').textContent = 'जाँच नहीं हो सकी';
  }
}
health();
