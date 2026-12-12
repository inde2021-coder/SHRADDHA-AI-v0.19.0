import { initializeApp } from 'https://www.gstatic.com/firebasejs/11.10.0/firebase-app.js';
import { getAuth, GoogleAuthProvider, signInWithPopup, signOut, onAuthStateChanged } from 'https://www.gstatic.com/firebasejs/11.10.0/firebase-auth.js';

const firebaseConfig = {
  ...(window.SHRADDHA_FIREBASE_CONFIG || {}),
  apiKey: window.SHRADDHA_FIREBASE_CONFIG?.apiKey || '',
  authDomain: 'shraddha-ai-1d3bf.firebaseapp.com',
  databaseURL: 'https://shraddha-ai-1d3bf-default-rtdb.firebaseio.com',
  projectId: 'shraddha-ai-1d3bf',
  storageBucket: 'shraddha-ai-1d3bf.firebasestorage.app',
  messagingSenderId: '478972450737',
  appId: '1:478972450737:web:50e2832157a531b23ccf90',
  measurementId: 'G-N4S5LETW33'
};

const RELAY_URL = 'https://shraddha-ai-secure-relay-2bvz.onrender.com';
const $ = selector => document.querySelector(selector);
const views = { chat: $('#chatView'), voice: $('#voiceView'), tools: $('#toolsView'), about: $('#aboutView') };
let lastReply = '';
let currentUser = null;
let busy = false;
let auth;
let authReady = false;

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
function setAuthUi(user) {
  currentUser = user;
  $('#authStatus').textContent = user ? (user.displayName || user.email || 'साइन इन') : 'साइन इन नहीं';
  $('#authBtn').textContent = user ? 'साइन आउट' : 'Google से साइन इन';
  $('#firebaseStatus').textContent = user ? 'साइन इन सफल' : (authReady ? 'साइन इन आवश्यक' : 'कॉन्फ़िगरेशन त्रुटि');
  $('#chatStatus').textContent = user ? 'साइन इन; AI सेवा जाँचें' : 'साइन इन आवश्यक';
}
function friendlyError(error) {
  const code = String(error?.code || '');
  if (code.includes('unauthorized-domain')) return 'यह Web domain Firebase Authorized domains में जोड़ना होगा।';
  if (code.includes('popup-blocked')) return 'ब्राउज़र ने Google login popup रोका। Popup अनुमति देकर फिर प्रयास करें।';
  if (code.includes('popup-closed')) return 'Google login popup बंद हो गया। फिर प्रयास करें।';
  if (code.includes('operation-not-allowed')) return 'Firebase Console में Google sign-in provider सक्षम करें।';
  if (code.includes('network-request-failed')) return 'नेटवर्क उपलब्ध नहीं है। इंटरनेट जाँचकर फिर प्रयास करें।';
  return String(error?.message || 'अनुरोध पूरा नहीं हुआ।').slice(0, 220);
}

try {
  if (!firebaseConfig.apiKey) throw new Error('Firebase Web API key is not configured. Set window.SHRADDHA_FIREBASE_CONFIG.apiKey in firebase-config.js.');
  const app = initializeApp(firebaseConfig);
  auth = getAuth(app);
  authReady = true;
  onAuthStateChanged(auth, setAuthUi, error => {
    $('#firebaseStatus').textContent = friendlyError(error);
    $('#authStatus').textContent = 'Login जाँच विफल';
  });
} catch (error) {
  $('#firebaseStatus').textContent = friendlyError(error);
  $('#authBtn').disabled = true;
}

$('#authBtn').addEventListener('click', async () => {
  if (!auth) return;
  $('#authBtn').disabled = true;
  try {
    if (currentUser) await signOut(auth);
    else {
      const provider = new GoogleAuthProvider();
      provider.setCustomParameters({ prompt: 'select_account' });
      await signInWithPopup(auth, provider);
    }
  } catch (error) {
    addMessage('साइन इन त्रुटि: ' + friendlyError(error), 'assistant');
  } finally {
    $('#authBtn').disabled = false;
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
  if (!currentUser) {
    addMessage('बातचीत शुरू करने से पहले ऊपर Google से साइन इन करें।', 'assistant');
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
    const idToken = await currentUser.getIdToken();
    const response = await fetch(RELAY_URL + '/api/chat', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'X-Firebase-ID-Token': idToken },
      body: JSON.stringify({ prompt: value, provider: 'auto' })
    });
    const data = await response.json().catch(() => ({}));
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
