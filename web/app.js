const RELAY_URL = 'https://shraddha-ai-secure-relay-2bvz.onrender.com';
const SESSION_KEY = 'shraddha_password_session';
const $ = selector => document.querySelector(selector);
const views = { chat: $('#chatView'), voice: $('#voiceView'), tools: $('#toolsView'), about: $('#aboutView') };
let lastReply = '';
let sessionToken = sessionStorage.getItem(SESSION_KEY) || '';
let busy = false;
let voiceReplyEnabled = false;
let pendingVoicePrompt = '';
const AVATAR_DB_NAME = 'shraddha-hero-media';
const AVATAR_STORE_NAME = 'media';
const AUTO_SPEAK_STORAGE_KEY = 'shraddha_auto_speak';
const VOICE_STORAGE_KEY = 'shraddha_voice_name';
let heroAvatarObjectUrl = '';

function openAvatarDatabase() {
  return new Promise((resolve, reject) => {
    if (!('indexedDB' in window)) return reject(new Error('इस browser में local media storage उपलब्ध नहीं है।'));
    const request = indexedDB.open(AVATAR_DB_NAME, 1);
    request.onupgradeneeded = () => {
      const database = request.result;
      if (!database.objectStoreNames.contains(AVATAR_STORE_NAME)) database.createObjectStore(AVATAR_STORE_NAME);
    };
    request.onsuccess = () => resolve(request.result);
    request.onerror = () => reject(request.error || new Error('Avatar storage नहीं खुल पाया।'));
  });
}

async function readSavedHeroAvatar() {
  const database = await openAvatarDatabase();
  return new Promise((resolve, reject) => {
    const transaction = database.transaction(AVATAR_STORE_NAME, 'readonly');
    const request = transaction.objectStore(AVATAR_STORE_NAME).get('current');
    request.onsuccess = () => { const value = request.result || null; database.close(); resolve(value); };
    request.onerror = () => { database.close(); reject(request.error || new Error('Avatar पढ़ा नहीं जा सका।')); };
  });
}

async function saveHeroAvatar(file) {
  const database = await openAvatarDatabase();
  return new Promise((resolve, reject) => {
    const transaction = database.transaction(AVATAR_STORE_NAME, 'readwrite');
    transaction.objectStore(AVATAR_STORE_NAME).put({ blob: file, type: file.type, name: file.name }, 'current');
    transaction.oncomplete = () => { database.close(); resolve(); };
    transaction.onerror = () => { database.close(); reject(transaction.error || new Error('Avatar सेव नहीं हुआ।')); };
    transaction.onabort = () => { database.close(); reject(transaction.error || new Error('Avatar सेव करना रद्द हुआ।')); };
  });
}

async function removeSavedHeroAvatar() {
  const database = await openAvatarDatabase();
  return new Promise((resolve, reject) => {
    const transaction = database.transaction(AVATAR_STORE_NAME, 'readwrite');
    transaction.objectStore(AVATAR_STORE_NAME).delete('current');
    transaction.oncomplete = () => { database.close(); resolve(); };
    transaction.onerror = () => { database.close(); reject(transaction.error || new Error('Avatar हटाया नहीं जा सका।')); };
    transaction.onabort = () => { database.close(); reject(transaction.error || new Error('Avatar हटाना रद्द हुआ।')); };
  });
}

function displayHeroAvatar(record) {
  if (!record?.blob) return;
  if (heroAvatarObjectUrl) URL.revokeObjectURL(heroAvatarObjectUrl);
  heroAvatarObjectUrl = URL.createObjectURL(record.blob);
  const image = $('#heroAvatarImage');
  const video = $('#heroAvatarVideo');
  const fallback = $('#heroAvatarFallback');
  video.pause();
  video.removeAttribute('src');
  video.load();
  image.removeAttribute('src');
  const mediaType = String(record.type || record.blob.type || '').toLowerCase();
  const videoByExtension = /\\.(3gp|avi|m4v|mkv|mov|mp4|mpeg|mpg|ts|webm)$/i.test(record.name || '');
  if (mediaType.startsWith('video/') || videoByExtension) {
    image.hidden = true;
    video.hidden = false;
    video.src = heroAvatarObjectUrl;
    video.load();
    video.play().catch(() => {});
  } else {
    video.hidden = true;
    image.hidden = false;
    image.src = heroAvatarObjectUrl;
  }
  fallback.hidden = true;
}

async function restoreHeroAvatar() {
  try {
    const saved = await readSavedHeroAvatar();
    if (saved) {
      displayHeroAvatar(saved);
      $('#avatarMediaStatus').textContent = 'आपका चुना हुआ अवतार सेव है।';
      $('#resetAvatarMedia').hidden = false;
    }
  } catch {
    $('#avatarMediaStatus').textContent = 'इस browser में अवतार स्थायी रूप से सेव नहीं हो सकता।';
  }
}

function resetHeroAvatarDisplay() {
  if (heroAvatarObjectUrl) URL.revokeObjectURL(heroAvatarObjectUrl);
  heroAvatarObjectUrl = '';
  const image = $('#heroAvatarImage');
  const video = $('#heroAvatarVideo');
  image.removeAttribute('src');
  image.hidden = true;
  video.pause();
  video.removeAttribute('src');
  video.load();
  video.hidden = true;
  $('#heroAvatarFallback').hidden = false;
  $('#resetAvatarMedia').hidden = true;
}

function showView(name) {
  Object.entries(views).forEach(([key, view]) => view.classList.toggle('active', key === name));
  document.querySelectorAll('.nav').forEach(button => button.classList.toggle('active', button.dataset.view === name));
  $('#pageTitle').textContent = ({ chat: 'Home', voice: 'Assistant', tools: 'Experts', about: 'More' })[name];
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
  $('#authStatus').textContent = signedIn ? 'Password session active' : 'साइन इन नहीं';
  $('#authBtn').textContent = signedIn ? 'साइन आउट' : 'Password Login';
  $('#passwordStatus').textContent = signedIn ? 'Password Login सक्रिय' : 'Password Login आवश्यक';
  $('#chatStatus').textContent = signedIn ? 'साइन इन; AI सेवा तैयार' : 'साइन इन आवश्यक';
}
function showLoginError(message) {
  $('#loginError').textContent = String(message || 'लॉगिन नहीं हो सका।').slice(0, 220);
}
function friendlyError(error) {
  const message = String(error?.message || 'अनजान त्रुटि हुई।').trim();
  if (/rate limit|too many requests/i.test(message)) return 'बहुत अधिक अनुरोध हुए हैं। थोड़ी देर बाद फिर कोशिश करें।';
  if (/provider.*not configured|no provider/i.test(message)) return 'Backend पर Gemini provider उपलब्ध नहीं है। Server configuration जाँचें।';
  if (/unauthorized|session|401/i.test(message)) return 'Password session समाप्त हो गया है। दोबारा लॉगिन करें।';
  return message.slice(0, 220);
}
setAuthUi(Boolean(sessionToken));
$('#autoSpeakToggle').checked = localStorage.getItem(AUTO_SPEAK_STORAGE_KEY) === 'true';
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

$('#avatarMediaInput').addEventListener('change', async event => {
  const file = event.target.files?.[0];
  if (!file) return;
  if (!(file.type.startsWith('image/') || file.type.startsWith('video/'))) {
    $('#avatarMediaStatus').textContent = 'केवल फोटो, GIF या वीडियो फ़ाइल चुनें।';
    event.target.value = '';
    return;
  }
  if (file.size > 100 * 1024 * 1024) {
    $('#avatarMediaStatus').textContent = 'फ़ाइल 100 MB से छोटी चुनें।';
    event.target.value = '';
    return;
  }
  displayHeroAvatar({ blob: file, type: file.type });
  $('#avatarMediaStatus').textContent = 'अवतार सेव हो रहा है…';
  try {
    await saveHeroAvatar(file);
    $('#avatarMediaStatus').textContent = 'अवतार सेव हो गया; अगली बार खोलने पर भी दिखेगा।';
    $('#resetAvatarMedia').hidden = false;
  } catch {
    $('#avatarMediaStatus').textContent = 'अवतार अभी दिख रहा है, लेकिन browser storage में सेव नहीं हो पाया।';
    $('#resetAvatarMedia').hidden = false;
  }
  event.target.value = '';
});

$('#resetAvatarMedia').addEventListener('click', async () => {
  resetHeroAvatarDisplay();
  $('#avatarMediaStatus').textContent = 'डिफ़ॉल्ट अवतार दिखाया जा रहा है।';
  try { await removeSavedHeroAvatar(); }
  catch { $('#avatarMediaStatus').textContent = 'डिफ़ॉल्ट अवतार दिख रहा है; पुरानी सेव फ़ाइल browser storage में रह सकती है।'; }
});

restoreHeroAvatar();
function availableSpeechVoices() {
  return 'speechSynthesis' in window ? speechSynthesis.getVoices() : [];
}
function populateVoiceOptions() {
  const select = $('#voiceSelect');
  if (!select) return;
  const voices = availableSpeechVoices();
  const previous = select.value || localStorage.getItem(VOICE_STORAGE_KEY) || '';
  select.replaceChildren();
  const hindi = voices.filter(voice => /^hi(?:-|$)/i.test(voice.lang));
  const choices = hindi.length ? hindi : voices;
  if (!choices.length) {
    const option = document.createElement('option');
    option.value = '';
    option.textContent = 'इस browser में आवाज़ उपलब्ध नहीं';
    select.append(option);
    return;
  }
  choices.forEach((voice, index) => {
    const option = document.createElement('option');
    option.value = voice.name;
    option.textContent = voice.name + ' · ' + voice.lang;
    select.append(option);
    if (voice.name === previous) select.value = previous;
  });
}
function speakText(text) {
  if (!('speechSynthesis' in window)) {
    $('#transcript').textContent = 'इस browser में बोलने की सुविधा उपलब्ध नहीं है।';
    return false;
  }
  if (!String(text || '').trim()) return false;
  const utterance = new SpeechSynthesisUtterance(String(text));
  const chosen = availableSpeechVoices().find(voice => voice.name === $('#voiceSelect').value);
  utterance.voice = chosen || availableSpeechVoices().find(voice => /^hi(?:-|$)/i.test(voice.lang)) || null;
  utterance.lang = chosen?.lang || 'hi-IN';
  speechSynthesis.cancel();
  speechSynthesis.speak(utterance);
  return true;
}
function speakReply() {
  if (!lastReply) {
    $('#transcript').textContent = 'पहले बातचीत में AI जवाब प्राप्त करें।';
    return;
  }
  speakText(lastReply);
}
async function send(prompt) {
  const value = String(prompt || '').trim();
  if (!value || busy) return;
  if (!sessionToken) {
    voiceReplyEnabled = false;
    addMessage('बातचीत शुरू करने से पहले Password Login करें।', 'assistant');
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
    if (voiceReplyEnabled || $('#autoSpeakToggle').checked) speakReply();
  } catch (error) {
    pending.remove();
    const message = error instanceof TypeError ? 'Relay तक browser connection नहीं बन पाया। CORS और network जाँचें।' : friendlyError(error);
    addMessage('अभी जवाब नहीं मिल सका: ' + message, 'assistant');
    $('#chatStatus').textContent = 'AI सेवा उपलब्ध नहीं';
  } finally {
    busy = false;
    $('#chatForm').querySelector('[type="submit"]').disabled = false;
    voiceReplyEnabled = false;
  }
}
$('#chatForm').addEventListener('submit', event => { event.preventDefault(); send($('#prompt').value); });
$('#prompt').addEventListener('keydown', event => {
  if (event.key === 'Enter' && !event.shiftKey) { event.preventDefault(); $('#chatForm').requestSubmit(); }
});
document.querySelectorAll('[data-prompt]').forEach(button => button.addEventListener('click', () => send(button.dataset.prompt)));
const agentProfiles = {
  creator: { name: 'लेखन विशेषज्ञ', domain: 'creator', mode: 'create', description: 'Original writing, scripts, captions and creative production.' },
  general: { name: 'ज्ञान शिक्षक', domain: 'general', mode: 'learn', description: 'Structured learning and clear explanations.' },
  repair: { name: 'टेक एवं रिपेयर', domain: 'repair', mode: 'diagnose', description: 'Safe troubleshooting and repair guidance.' },
  electronics: { name: 'टेक्नोलॉजी विशेषज्ञ', domain: 'electronics', mode: 'solve', description: 'Electronics, software and technical problem solving.' },
  agriculture: { name: 'कृषि विशेषज्ञ', domain: 'agriculture', mode: 'learn', description: 'Crop planning and agricultural education.' },
  law: { name: 'कानूनी जानकारी', domain: 'law', mode: 'learn', description: 'General legal education and issue spotting.' }
};
function selectAgent(key) {
  const profile = agentProfiles[key];
  if (!profile) return;
  $('#expertDomain').value = profile.domain;
  $('#expertMode').value = profile.mode;
  $('#expertQuestion').focus();
  $('#expertStatus').textContent = profile.name + ' चुना गया';
}
document.querySelectorAll('[data-agent]').forEach(button => button.addEventListener('click', () => selectAgent(button.dataset.agent)));
document.querySelectorAll('[data-download-agent]').forEach(button => button.addEventListener('click', () => {
  const profile = agentProfiles[button.dataset.downloadAgent];
  if (!profile) return;
  const payload = JSON.stringify({ format: 'shraddha-agent-profile-v1', ...profile, endpoint: '/api/expert/assist', note: 'This is a prompt profile, not executable software. Requires a connected Shraddha AI backend and password session.' }, null, 2);
  const url = URL.createObjectURL(new Blob([payload], { type: 'application/json' }));
  const link = document.createElement('a');
  link.href = url; link.download = 'shraddha-' + profile.domain + '-agent.json';
  document.body.append(link); link.click(); link.remove(); URL.revokeObjectURL(url);
}));
$('#expertForm').addEventListener('submit', async event => {
  event.preventDefault();
  if (!sessionToken) { $('#expertStatus').textContent = 'पहले Password Login करें।'; $('#authBtn').click(); return; }
  const button = $('#expertSubmit');
  button.disabled = true;
  $('#expertResult').hidden = false;
  $('#expertResult').textContent = 'विशेषज्ञ काम कर रहा है…';
  $('#expertStatus').textContent = 'सुरक्षित Backend से उत्तर लिया जा रहा है';
  try {
    const response = await fetch(RELAY_URL + '/api/expert/assist', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'Authorization': 'Bearer ' + sessionToken },
      body: JSON.stringify({ domain: $('#expertDomain').value, mode: $('#expertMode').value, question: $('#expertQuestion').value.trim(), provider: 'auto' })
    });
    const data = await response.json().catch(() => ({}));
    if (response.status === 401) { sessionStorage.removeItem(SESSION_KEY); sessionToken = ''; setAuthUi(false); }
    if (!response.ok) throw new Error(data.error || 'विशेषज्ञ सेवा उपलब्ध नहीं है।');
    $('#expertResult').textContent = data.answer || 'खाली जवाब मिला।';
    $('#expertStatus').textContent = 'उत्तर मिला · ' + (data.provider || 'AI');
  } catch (error) {
    $('#expertResult').textContent = friendlyError(error);
    $('#expertStatus').textContent = 'अनुरोध पूरा नहीं हुआ';
  } finally { button.disabled = false; }
});

const SpeechRecognition = window.SpeechRecognition || window.webkitSpeechRecognition;
const voiceSupportText = SpeechRecognition ? 'Browser voice input उपलब्ध' : 'इस browser में speech recognition उपलब्ध नहीं';
$('#voiceStatus').textContent = voiceSupportText;
$('#voiceStatusAbout').textContent = voiceSupportText;
let recognition;
if (SpeechRecognition) {
  recognition = new SpeechRecognition();
  recognition.lang = 'hi-IN';
  recognition.interimResults = true;
  recognition.continuous = false;
  recognition.onresult = event => {
    let interim = '';
    let finalText = '';
    for (let i = event.resultIndex; i < event.results.length; i++) {
      const result = event.results[i];
      if (result.isFinal) finalText += result[0].transcript;
      else interim += result[0].transcript;
    }
    if (finalText.trim()) pendingVoicePrompt = (pendingVoicePrompt + ' ' + finalText).trim();
    $('#transcript').textContent = (pendingVoicePrompt + ' ' + interim).trim() || 'सुन रही हूँ…';
  };
  recognition.onerror = event => {
    $('#transcript').textContent = 'माइक्रोफोन त्रुटि: ' + event.error;
    pendingVoicePrompt = '';
    voiceReplyEnabled = false;
  };
  recognition.onend = () => {
    $('#listenBtn').textContent = '🎙 फिर से सुनें';
    const prompt = pendingVoicePrompt.trim();
    pendingVoicePrompt = '';
    if (prompt) {
      $('#prompt').value = prompt;
      voiceReplyEnabled = true;
      showView('chat');
      send(prompt);
    } else {
      voiceReplyEnabled = false;
    }
  };
} else {
  $('#listenBtn').disabled = true;
  $('#transcript').textContent = voiceSupportText;
}
$('#listenBtn').addEventListener('click', () => {
  if (!recognition) return;
  pendingVoicePrompt = '';
  voiceReplyEnabled = true;
  try { recognition.start(); $('#listenBtn').textContent = 'सुन रही हूँ…'; $('#transcript').textContent = 'सुन रही हूँ…'; }
  catch { $('#transcript').textContent = 'माइक्रोफोन पहले से सक्रिय है।'; }
});
$('#voiceShortcut').addEventListener('click', () => { showView('voice'); $('#listenBtn').click(); });
$('#speakNowBtn').addEventListener('click', () => { showView('voice'); $('#listenBtn').click(); });
$('#voiceSelect').addEventListener('change', () => {
  localStorage.setItem(VOICE_STORAGE_KEY, $('#voiceSelect').value);
  const voice = availableSpeechVoices().find(item => item.name === $('#voiceSelect').value);
  $('#voiceStatus').textContent = voice ? 'चुनी गई आवाज़: ' + voice.name + ' · ' + voice.lang : voiceSupportText;
});
$('#autoSpeakToggle').addEventListener('change', event => {
  localStorage.setItem(AUTO_SPEAK_STORAGE_KEY, String(event.target.checked));
  voiceReplyEnabled = false;
  $('#voiceStatus').textContent = event.target.checked ? 'AI के जवाब अपने-आप बोले जाएँगे।' : 'Auto voice बंद है।';
});
$('#voicePreviewBtn').addEventListener('click', () => {
  const sample = 'नमस्ते! मैं श्रद्धा हूँ। आपकी सहायता के लिए तैयार हूँ।';
  if (speakText(sample)) $('#voiceStatus').textContent = 'आवाज़ का नमूना चल रहा है।';
});
if ('speechSynthesis' in window) {
  populateVoiceOptions();
  speechSynthesis.addEventListener?.('voiceschanged', populateVoiceOptions);
}
$('#speakBtn').addEventListener('click', () => {
  if (!('speechSynthesis' in window)) { $('#transcript').textContent = 'इस browser में आवाज़ उपलब्ध नहीं है।'; return; }
  if (!lastReply) { $('#transcript').textContent = 'पहले बातचीत में AI जवाब प्राप्त करें।'; return; }
  speakReply();
});

async function health() {
  try {
    const response = await fetch(RELAY_URL + '/health', { cache: 'no-store' });
    if (!response.ok) throw new Error('HTTP ' + response.status);
    const result = await response.json();
    if (!result.ok) throw new Error('Relay health check failed');
    $('#statusDot').className = 'status-dot ok';
    $('#connectionText').textContent = 'Backend ऑनलाइन';
    $('#relayPillText').textContent = 'Backend ऑनलाइन';
    $('#relayStatus').textContent = 'ऑनलाइन';
  } catch {
    $('#statusDot').className = 'status-dot bad';
    $('#connectionText').textContent = 'Backend उपलब्ध नहीं';
    $('#relayPillText').textContent = 'Backend ऑफलाइन';
    $('#relayStatus').textContent = 'जाँच नहीं हो सकी';
  }
}
health();
