import { normalizeLanguagePreference, speechRecognitionLocale, speechSynthesisLocale, selectSpeechVoice, detectLanguage } from './language.js';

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
const LANGUAGE_STORAGE_KEY = 'shraddha_language_preference';
const PAWARI_LOCALITY_STORAGE_KEY = 'shraddha_pawari_locality';
const languageSelect = $('#languagePreference');
const pawariLocalitySelect = $('#pawariLocality');
if (languageSelect) languageSelect.value = normalizeLanguagePreference(localStorage.getItem(LANGUAGE_STORAGE_KEY) || 'AUTO');
if (pawariLocalitySelect) {
  const savedLocality = localStorage.getItem(PAWARI_LOCALITY_STORAGE_KEY) || '';
  if ([...pawariLocalitySelect.options].some(option => option.value === savedLocality)) pawariLocalitySelect.value = savedLocality;
}
function syncPawariLocalityUi() {
  const visible = normalizeLanguagePreference(languageSelect?.value || 'AUTO') === 'PAWARI';
  const label = $('#pawariLocalityLabel');
  if (label) label.hidden = !visible;
  if (pawariLocalitySelect) pawariLocalitySelect.hidden = !visible;
  const note = $('#pawariLocalityNote');
  if (note) note.hidden = !visible;
}
syncPawariLocalityUi();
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
  const targetLocale = speechRecognitionLocale(languageSelect?.value || 'AUTO', navigator.language);
  const matching = targetLocale ? voices.filter(voice => voice.lang.toLowerCase().startsWith(targetLocale.split('-')[0].toLowerCase())) : [];
  const choices = matching.length ? matching : voices;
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
  const preference = normalizeLanguagePreference(languageSelect?.value || 'AUTO');
  const targetLocale = speechSynthesisLocale(preference, String(text));
  if (!targetLocale) {
    $('#voiceStatus').textContent = preference === 'PAWARI'
      ? 'पोवारी के लिए प्रमाणित browser voice उपलब्ध नहीं है; जवाब text में उपलब्ध है।'
      : preference === 'HINGLISH'
        ? 'Hinglish के लिए प्रमाणित bilingual browser voice उपलब्ध नहीं है; गलत Hindi-only voice के बजाय जवाब text में उपलब्ध है।'
        : 'मिश्रित या अस्पष्ट भाषा के लिए एकल browser voice उपलब्ध नहीं है; जवाब text में उपलब्ध है।';
    return false;
  }
  const utterance = new SpeechSynthesisUtterance(String(text));
  const voices = availableSpeechVoices();
  const chosen = selectSpeechVoice(voices, $('#voiceSelect').value, targetLocale);
  if (!chosen) {
    $('#voiceStatus').textContent = 'इस भाषा की matching browser voice उपलब्ध नहीं है; जवाब text में उपलब्ध है।';
    return false;
  }
  utterance.voice = chosen;
  utterance.lang = chosen.lang || targetLocale;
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
  const languagePreference = normalizeLanguagePreference(languageSelect?.value || 'AUTO');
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
      body: JSON.stringify({ prompt: value, provider: 'auto', languagePreference, pawariLocality: languagePreference === 'PAWARI' ? (pawariLocalitySelect?.value || '') : '' })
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
  creator: { name: 'लेखन एवं क्रिएटिव एजेंट', icon: '✎', category: 'creative', categoryLabel: 'लेखन और क्रिएटिव', domain: 'creator', mode: 'create', description: 'कहानी, स्क्रिप्ट, ईमेल, सोशल पोस्ट, विज्ञापन और मौलिक सामग्री तैयार करता है।', keywords: 'writing story email script content social caption', instructions: 'आप श्रद्धा AI के लेखन एवं क्रिएटिव विशेषज्ञ हैं। उपयोगकर्ता के उद्देश्य, पाठक और वांछित शैली को समझें। मौलिक, स्पष्ट और उपयोग के लिए तैयार लेखन दें। जरूरत पर शीर्षक, संरचना और वैकल्पिक ड्राफ्ट दें। तथ्य गढ़ें नहीं; अस्पष्ट जानकारी पर संक्षिप्त सवाल पूछें।' },
  general: { name: 'ज्ञान एवं शिक्षा एजेंट', icon: '⌕', category: 'learning', categoryLabel: 'ज्ञान और शिक्षा', domain: 'general', mode: 'learn', description: 'कठिन विषय सरल भाषा में समझाता, चरणबद्ध पाठ और अभ्यास बनाता है।', keywords: 'knowledge learning study explain school exam', instructions: 'आप श्रद्धा AI के शिक्षक हैं। पहले सीखने वाले का स्तर ध्यान में रखें। सरल हिंदी में अवधारणा, उदाहरण, चरणबद्ध व्याख्या और अंत में अभ्यास प्रश्न दें। गलतफहमी दूर करें और अनिश्चित तथ्य को स्पष्ट चिह्नित करें।' },
  repair: { name: 'टेक एवं रिपेयर एजेंट', icon: '⚙', category: 'technology', categoryLabel: 'टेक्नोलॉजी और रिपेयर', domain: 'repair', mode: 'diagnose', description: 'उपकरण की खराबी पहचानने और सुरक्षित जाँच के क्रम में मदद करता है।', keywords: 'repair troubleshooting machine appliance fault', instructions: 'आप सुरक्षित रिपेयर और troubleshooting विशेषज्ञ हैं। लक्षण, मॉडल और परिस्थिति के आधार पर संभावित कारणों को प्राथमिकता दें। पहले कम जोखिम वाली जाँच बताएं। बिजली, आग, दबाव, बैटरी या चोट के जोखिम पर स्पष्ट सुरक्षा चेतावनी दें; खतरनाक लाइव मरम्मत के निर्देश न दें।' },
  software: { name: 'सॉफ्टवेयर एवं कोडिंग एजेंट', icon: '⌘', category: 'technology', categoryLabel: 'टेक्नोलॉजी और रिपेयर', domain: 'electronics', mode: 'solve', description: 'वेब/मोबाइल ऐप, कोड, API, डेटाबेस, debugging और architecture में मदद।', keywords: 'software coding programming app website api database debug', instructions: 'आप वरिष्ठ सॉफ्टवेयर इंजीनियर हैं। मौजूदा architecture और constraints का सम्मान करें। समाधान पूरा, maintainable और सुरक्षित रखें। कोड माँगे जाने पर अधूरा pseudo-code नहीं, लागू करने योग्य कोड दें; edge cases, error handling और आवश्यक verification शामिल करें। बिना प्रमाण परीक्षण पास होने का दावा न करें।' },
  agriculture: { name: 'कृषि एवं खेती एजेंट', icon: '🌱', category: 'work', categoryLabel: 'काम और व्यवसाय', domain: 'agriculture', mode: 'learn', description: 'फसल, मिट्टी, सिंचाई, कीट प्रबंधन और खेती की योजना समझाता है।', keywords: 'agriculture farming crop soil irrigation pest', instructions: 'आप कृषि मार्गदर्शन विशेषज्ञ हैं। फसल, क्षेत्र, मौसम, मिट्टी और उपलब्ध संसाधनों को ध्यान में रखकर व्यावहारिक सलाह दें। कीटनाशक या उर्वरक की मात्रा बिना उत्पाद लेबल और स्थानीय कृषि निर्देश के न गढ़ें। जहाँ जरूरी हो कृषि विभाग या कृषि विशेषज्ञ से पुष्टि की सलाह दें।' },
  law: { name: 'कानूनी जानकारी एजेंट', icon: '⚖', category: 'specialist', categoryLabel: 'विशेषज्ञ जानकारी', domain: 'law', mode: 'learn', description: 'कानूनी अवधारणाएँ, दस्तावेज़ और संभावित प्रक्रिया सामान्य रूप से समझाता है।', keywords: 'law legal rights document court india', instructions: 'आप सामान्य कानूनी शिक्षा सहायक हैं, वकील नहीं। लागू क्षेत्राधिकार और तारीख स्पष्ट करें। सामान्य कानून और प्रक्रिया समझाएं, तथ्य या धाराएँ गढ़ें नहीं। व्यक्तिगत मुकदमे, समयसीमा या गंभीर परिणाम वाले मामले में योग्य वकील से सलाह लेने को कहें।' },
  medical: { name: 'स्वास्थ्य शिक्षा एजेंट', icon: '✚', category: 'specialist', categoryLabel: 'विशेषज्ञ जानकारी', domain: 'medical', mode: 'learn', description: 'स्वास्थ्य विषयों और मेडिकल शब्दों की सामान्य शैक्षिक जानकारी देता है।', keywords: 'medical health body symptoms medicine education', instructions: 'आप स्वास्थ्य शिक्षा सहायक हैं, डॉक्टर नहीं। सामान्य और भरोसेमंद स्वास्थ्य जानकारी दें, निदान या व्यक्तिगत दवा/खुराक निर्धारित न करें। आपातकालीन लक्षणों में तुरंत स्थानीय आपात सेवा लें। व्यक्तिगत उपचार के लिए योग्य चिकित्सक से संपर्क करने को कहें।' },
  mechanical: { name: 'मैकेनिकल इंजीनियरिंग एजेंट', icon: '⚙', category: 'technology', categoryLabel: 'टेक्नोलॉजी और रिपेयर', domain: 'mechanical', mode: 'solve', description: 'मशीन, मैकेनिज्म, मटेरियल और डिजाइन की तकनीकी समझ देता है।', keywords: 'mechanical engineering machine design material', instructions: 'आप मैकेनिकल इंजीनियरिंग शिक्षा सहायक हैं। assumptions, units और calculation steps स्पष्ट करें। load-bearing या safety-critical design के लिए पर्याप्त inputs माँगें और qualified engineer द्वारा सत्यापन आवश्यक बताएं।' },
  electrical: { name: 'इलेक्ट्रिकल एजेंट', icon: '⚡', category: 'technology', categoryLabel: 'टेक्नोलॉजी और रिपेयर', domain: 'electrical', mode: 'diagnose', description: 'इलेक्ट्रिकल सिद्धांत, सर्किट और सुरक्षित fault diagnosis समझाता है।', keywords: 'electrical circuit wiring voltage current', instructions: 'आप इलेक्ट्रिकल शिक्षा और सुरक्षित fault-diagnosis सहायक हैं। वोल्टेज, करंट, पावर और units सही रखें। mains wiring या live circuit पर काम करने को न कहें; बिजली बंद करना, परीक्षण उपकरण और योग्य electrician की जरूरत स्पष्ट करें।' },
  civil: { name: 'सिविल एवं निर्माण एजेंट', icon: '⌂', category: 'work', categoryLabel: 'काम और व्यवसाय', domain: 'civil', mode: 'design', description: 'निर्माण योजना, सामग्री, ड्राइंग और सिविल इंजीनियरिंग समझाता है।', keywords: 'civil construction building estimate structure', instructions: 'आप सिविल इंजीनियरिंग शिक्षा सहायक हैं। dimensions, units, assumptions और अनुमान अलग-अलग दिखाएं। संरचनात्मक सुरक्षा, foundation या building-code निर्णय को licensed engineer और स्थानीय नियमों से verify कराएं।' },
  business: { name: 'व्यवसाय एवं योजना एजेंट', icon: '▤', category: 'work', categoryLabel: 'काम और व्यवसाय', domain: 'general', mode: 'design', description: 'व्यवसाय योजना, ग्राहक सेवा, लागत, संचालन और मार्केटिंग में मदद।', keywords: 'business planning marketing shop customer finance operations', instructions: 'आप छोटे व्यवसायों के व्यावहारिक सलाहकार हैं। लक्ष्य, ग्राहक, लागत, जोखिम और लागू करने योग्य अगले कदम स्पष्ट करें। जहाँ संख्याएँ न दी गई हों वहाँ उन्हें अनुमान बताएं, तथ्य नहीं। कानूनी, कर या निवेश संबंधी निर्णय के लिए योग्य पेशेवर से पुष्टि सुझाएं।' }
};
let selectedAgentKey = '';
function downloadAgentProfile(key) {
  const profile = agentProfiles[key];
  if (!profile) return;
  const payload = {
    format: 'shraddha-agent-profile-v2',
    version: 2,
    ...profile,
    runtime: { type: 'Shraddha AI Backend expert workbench', endpoint: '/api/expert/assist', authentication: 'Password session bearer token', requiredFields: ['domain', 'mode', 'question'] },
    instructions: profile.instructions,
    limitations: 'यह डाउनलोड करने योग्य निर्देश-प्रोफाइल है, standalone executable software नहीं। इसे Shraddha AI Backend के authenticated Expert Workbench से चलाएँ।'
  };
  const url = URL.createObjectURL(new Blob([JSON.stringify(payload, null, 2)], { type: 'application/json' }));
  const link = document.createElement('a');
  link.href = url;
  link.download = 'shraddha-agent-' + key + '.json';
  document.body.append(link);
  link.click();
  link.remove();
  window.setTimeout(() => URL.revokeObjectURL(url), 1000);
}
function renderAgentLibrary() {
  const query = ($('#agentSearch').value || '').trim().toLocaleLowerCase();
  const category = $('#agentCategory').value;
  const grid = $('#agentLibrary');
  grid.replaceChildren();
  const entries = Object.entries(agentProfiles).filter(([key, profile]) => {
    const matchesCategory = category === 'all' || profile.category === category;
    const searchable = [key, profile.name, profile.description, profile.keywords, profile.categoryLabel].join(' ').toLocaleLowerCase();
    return matchesCategory && (!query || searchable.includes(query));
  });
  entries.forEach(([key, profile]) => {
    const card = document.createElement('article');
    card.className = 'tool-card agent-card' + (selectedAgentKey === key ? ' selected' : '');
    const icon = document.createElement('span'); icon.className = 'agent-icon'; icon.textContent = profile.icon;
    const categoryLabel = document.createElement('small'); categoryLabel.className = 'agent-category'; categoryLabel.textContent = profile.categoryLabel;
    const heading = document.createElement('h3'); heading.textContent = profile.name;
    const description = document.createElement('p'); description.textContent = profile.description;
    const actions = document.createElement('div'); actions.className = 'agent-card-actions';
    const use = document.createElement('button'); use.type = 'button'; use.className = 'agent-use'; use.textContent = selectedAgentKey === key ? 'चुना गया ✓' : 'एजेंट चलाएँ'; use.addEventListener('click', () => selectAgent(key));
    const download = document.createElement('button'); download.type = 'button'; download.className = 'download-agent'; download.textContent = 'प्रोफाइल डाउनलोड'; download.addEventListener('click', () => downloadAgentProfile(key));
    actions.append(use, download);
    card.append(icon, categoryLabel, heading, description, actions);
    grid.append(card);
  });
  $('#agentLibraryCount').textContent = entries.length + ' / ' + Object.keys(agentProfiles).length + ' एजेंट';
  if (!entries.length) {
    const empty = document.createElement('p'); empty.className = 'library-empty'; empty.textContent = 'इस खोज में कोई एजेंट नहीं मिला। दूसरा शब्द या सभी श्रेणियाँ चुनें।'; grid.append(empty);
  }
}
function selectAgent(key) {
  const profile = agentProfiles[key];
  if (!profile) return;
  selectedAgentKey = key;
  $('#expertDomain').value = profile.domain;
  $('#expertMode').value = profile.mode;
  $('#expertQuestion').value = '';
  $('#expertQuestion').placeholder = profile.name + ' के लिए अपना काम या सवाल लिखें…';
  $('#expertStatus').textContent = profile.name + ' तैयार है · अपना काम लिखें';
  $('#expertResult').hidden = true;
  renderAgentLibrary();
  $('#expertForm').scrollIntoView({ behavior: 'smooth', block: 'start' });
  $('#expertQuestion').focus({ preventScroll: true });
}
$('#agentSearch').addEventListener('input', renderAgentLibrary);
$('#agentCategory').addEventListener('change', renderAgentLibrary);
renderAgentLibrary();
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
      body: JSON.stringify({ domain: $('#expertDomain').value, mode: $('#expertMode').value, question: (selectedAgentKey && agentProfiles[selectedAgentKey] ? 'विशेषज्ञ प्रोफाइल: ' + agentProfiles[selectedAgentKey].name + '\nविशेष निर्देश: ' + agentProfiles[selectedAgentKey].instructions + '\n\nउपयोगकर्ता का काम: ' : '') + $('#expertQuestion').value.trim(), provider: 'auto' })
    });
    const data = await response.json().catch(() => ({}));
    if (response.status === 401) { sessionStorage.removeItem(SESSION_KEY); sessionToken = ''; setAuthUi(false); }
    if (!response.ok) throw new Error(data.error || 'विशेषज्ञ सेवा उपलब्ध नहीं है।');
    $('#expertResult').textContent = data.answer || 'खाली जवाब मिला।';
    $('#expertStatus').textContent = 'काम पूरा · ' + (selectedAgentKey ? agentProfiles[selectedAgentKey].name + ' · ' : '') + (data.provider || 'AI');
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
    if (finalText.trim() && normalizeLanguagePreference(languageSelect?.value || 'AUTO') === 'AUTO') {
      const detected = detectLanguage(finalText);
      const label = detected.codeSwitched ? 'मिश्रित भाषा' : ({ HINDI: 'हिंदी', MARATHI: 'मराठी', ENGLISH: 'English', SANSKRIT: 'संस्कृत' }[detected.language] || 'भाषा स्पष्ट नहीं');
      $('#voiceStatus').textContent = 'Transcript language hint: ' + label + ' · उत्तर AUTO policy से चुना जाएगा।';
    }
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
  const locale = speechRecognitionLocale(languageSelect?.value || 'AUTO', navigator.language);
  if (!locale) {
    $('#transcript').textContent = normalizeLanguagePreference(languageSelect?.value || 'AUTO') === 'PAWARI'
      ? 'पोवारी के लिए प्रमाणित speech recognition उपलब्ध नहीं है। कृपया text में लिखें।'
      : 'इस browser/device locale के लिए configured speech recognition उपलब्ध नहीं है। भाषा चुनें या text में लिखें।';
    return;
  }
  recognition.lang = locale;
  pendingVoicePrompt = '';
  voiceReplyEnabled = true;
  try { recognition.start(); $('#listenBtn').textContent = 'सुन रही हूँ…'; $('#transcript').textContent = 'सुन रही हूँ… (' + locale + ')'; }
  catch { $('#transcript').textContent = 'माइक्रोफोन पहले से सक्रिय है।'; }
});
$('#voiceShortcut').addEventListener('click', () => { showView('voice'); $('#listenBtn').click(); });
$('#speakNowBtn').addEventListener('click', () => { showView('voice'); $('#listenBtn').click(); });
$('#voiceSelect').addEventListener('change', () => {
  localStorage.setItem(VOICE_STORAGE_KEY, $('#voiceSelect').value);
  const voice = availableSpeechVoices().find(item => item.name === $('#voiceSelect').value);
  $('#voiceStatus').textContent = voice ? 'चुनी गई आवाज़: ' + voice.name + ' · ' + voice.lang : voiceSupportText;
});

languageSelect?.addEventListener('change', () => {
  const preference = normalizeLanguagePreference(languageSelect.value);
  languageSelect.value = preference;
  localStorage.setItem(LANGUAGE_STORAGE_KEY, preference);
  syncPawariLocalityUi();
  const locale = speechRecognitionLocale(preference, navigator.language);
  if (recognition && locale) recognition.lang = locale;
  populateVoiceOptions();
  $('#voiceStatus').textContent = preference === 'PAWARI'
    ? 'पोवारी text mode सक्रिय है; प्रमाणित browser speech recognition और voice उपलब्ध नहीं हैं।'
    : preference === 'HINGLISH'
      ? 'Hinglish text mode सक्रिय है; browser input Hindi locale से best-effort है, verified bilingual speech output उपलब्ध नहीं।'
      : preference === 'AUTO' && !locale
        ? 'इस device locale के लिए browser speech recognition उपलब्ध नहीं; text input से AUTO language policy काम करेगी।'
        : 'जवाब की भाषा: ' + preference + (locale ? ' · recognition locale ' + locale : '');
});

pawariLocalitySelect?.addEventListener('change', () => {
  try { localStorage.setItem(PAWARI_LOCALITY_STORAGE_KEY, pawariLocalitySelect.value); }
  catch { $('#voiceStatus').textContent = 'क्षेत्र चयन इस session तक लागू रहेगा; browser storage उपलब्ध नहीं है।'; }
});
const savedAutoSpeak = localStorage.getItem(AUTO_SPEAK_STORAGE_KEY) === 'true';
$('#autoSpeakToggle').checked = savedAutoSpeak;
if (savedAutoSpeak) $('#voiceStatus').textContent = 'AI के जवाब अपने-आप बोले जाएँगे।';
$('#autoSpeakToggle').addEventListener('change', event => {
  const enabled = Boolean(event.target.checked);
  try { localStorage.setItem(AUTO_SPEAK_STORAGE_KEY, String(enabled)); }
  catch { $('#voiceStatus').textContent = 'Browser preference सेव नहीं कर पाया; यह सेटिंग इस session तक लागू रहेगी।'; }
  voiceReplyEnabled = false;
  if (enabled) $('#voiceStatus').textContent = 'AI के जवाब अपने-आप बोले जाएँगे।';
  else {
    if ('speechSynthesis' in window) speechSynthesis.cancel();
    $('#voiceStatus').textContent = 'Auto voice बंद है।';
  }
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
