const LANGUAGE_ALIASES = new Map([
  ['AUTO', 'AUTO'], ['AUTO-DETECT', 'AUTO'],
  ['HINDI', 'HINDI'], ['HI', 'HINDI'], ['HI-IN', 'HINDI'], ['HIN', 'HINDI'],
  ['HINGLISH', 'HINGLISH'], ['HI-EN', 'HINGLISH'], ['HINDI-ENGLISH', 'HINGLISH'], ['HINDI ENGLISH', 'HINGLISH'], ['HINDI+ENGLISH', 'HINGLISH'],
  ['ENGLISH', 'ENGLISH'], ['EN', 'ENGLISH'], ['EN-IN', 'ENGLISH'], ['ENG', 'ENGLISH'],
  ['MARATHI', 'MARATHI'], ['MR', 'MARATHI'], ['MR-IN', 'MARATHI'], ['MAR', 'MARATHI'],
  ['SANSKRIT', 'SANSKRIT'], ['SA', 'SANSKRIT'], ['SA-IN', 'SANSKRIT'], ['SAN', 'SANSKRIT'],
  ['PAWARI', 'PAWARI'], ['PAWRI', 'PAWARI'], ['POWARI', 'PAWARI'], ['POWRI', 'PAWARI'],
  ['PAWARO', 'PAWARI'], ['POWARO', 'PAWARI'], ['PAV', 'PAWARI'], ['PWR', 'PAWARI'],
  ['पवारी', 'PAWARI'], ['पोवारी', 'PAWARI']
]);

const HINDI_LATIN = new Set([
  'hai','hain','ho','kya','kyun','kaise','haan','mujhe','tumhe','aap','mera','meri','mere',
  'yaar','bhai','accha','theek','matlab','karna','karo','raha','rahi','rahe','chahiye',
  'batao','suno','dekho','abhi','phir','lekin','bahut','thoda','kuch','sab','wala','wali',
  'wale','hoga','hogi','hoge','bolo','samjha','arre','namaste','dost','kaun','kab','kahan',
  'bhi','toh','aur','pe','se','ko','ne','ka','ki','ke'
]);
const ENGLISH_LATIN = new Set([
  'hello','hi','hey','what',"what's",'when','where','why','how','who','which','the','is','are',
  'am','was','were','be','been','being','can','could','would','should','will','please','thanks',
  'thank','you','your','we','they','he','she','this','that','these','those','have','has','had',
  'do','does','did','open','show','tell','find','help','need','want','like','weather','today',
  'tomorrow','yesterday','good','great','bad','time','name','app','for','with','from','about',
  'because','and','but','or'
]);
const MARATHI_LATIN = new Set([
  'ahe','aahe','aahes','aahat','aahot','mala','tula','tumhi','majha','majhi','majhe','majhya',
  'tumhala','aapan','kay','kaay','kasa','kashi','kuthe','kiti','ithe','tithe','ata','udya',
  'pahije','nako','zala','zali','zale','kar','kara','pan','mhanje','mhanun','chhan','bara','kas'
]);
const HINDI_DEVANAGARI = new Set([
  'आप','कैसे','हैं','क्या','है','नमस्ते','नहीं','मुझे','मैं','तुम','कहाँ','क्यों','करना','करो',
  'बताओ','अभी','फिर','बहुत','चाहिए','मेरा','मेरी','मेरे','और','लेकिन','कौन','कब'
]);
const MARATHI_DEVANAGARI = new Set([
  'आहे','आहेत','नाही','मला','तुला','तुम्ही','माझा','माझी','माझे','काय','कसा','कशी','कुठे',
  'पाहिजे','पण','म्हणजे','आणि','झाले','होते','करा','करतो','करते','आहोत'
]);
const SANSKRIT_DEVANAGARI = new Set([
  'अस्ति','भवति','भवन्ति','अहम्','त्वम्','भवान्','भवती','किम्','कथम्','कुत्र','गच्छामि',
  'करोति','विद्या','धर्मः','नमः','अस्मि','वदतु','पठति','रामः'
]);

/** Conservative Android/PC-parity detector. Unknown and ambiguous text stays unknown. */
export function detectLanguage(text) {
  const value = String(text || '').normalize('NFC').toLowerCase().trim();
  if (!value || value.length > 5000) return { language: 'UNKNOWN', languages: [], codeSwitched: false };
  const words = value.match(/[a-z']+|[\u0900-\u097F]+/gu) || [];
  const devanagari = /[\u0900-\u097F]/u.test(value);
  const latin = /[a-z]/i.test(value);
  const unsupportedScript = /[^\u0000-\u024F\u0900-\u097F\s\p{P}\p{N}]/u.test(value);
  const scores = {
    HINGLISH: words.filter(word => HINDI_LATIN.has(word)).length,
    MARATHI: words.filter(word => MARATHI_LATIN.has(word) || MARATHI_DEVANAGARI.has(word)).length,
    ENGLISH: words.filter(word => ENGLISH_LATIN.has(word)).length,
    HINDI: words.filter(word => HINDI_DEVANAGARI.has(word)).length,
    SANSKRIT: words.filter(word => SANSKRIT_DEVANAGARI.has(word)).length
  };
  const hindiEvidence = scores.HINGLISH > 0 || scores.HINDI > 0;
  const englishEvidence = scores.ENGLISH > 0;
  const thirdLanguageEvidence = scores.MARATHI > 0 || scores.SANSKRIT > 0;
  if (unsupportedScript) return { language: 'UNKNOWN', languages: [], codeSwitched: false };
  if (hindiEvidence && englishEvidence && !thirdLanguageEvidence) {
    return { language: 'HINGLISH', languages: ['HINDI','ENGLISH'], codeSwitched: true };
  }
  if (!devanagari && latin && scores.HINGLISH > 0 && !thirdLanguageEvidence) {
    return { language: 'HINGLISH', languages: ['HINGLISH'], codeSwitched: false };
  }
  if (devanagari && latin) {
    return { language: 'UNKNOWN', languages: Object.entries(scores).filter(([,n])=>n>0).map(([k])=>k), codeSwitched: true };
  }
  const candidates = devanagari
    ? [['SANSKRIT',scores.SANSKRIT],['MARATHI',scores.MARATHI],['HINDI',scores.HINDI]]
    : [['MARATHI',scores.MARATHI],['HINGLISH',scores.HINGLISH],['ENGLISH',scores.ENGLISH]];
  const ranked = candidates.filter(([,score])=>score>0).sort((a,b)=>b[1]-a[1]);
  if (!ranked.length || (ranked[1] && ranked[0][1] === ranked[1][1])) {
    return { language: 'UNKNOWN', languages: ranked.map(([name])=>name), codeSwitched: ranked.length>1 };
  }
  const language = ranked[0][0] === 'HINGLISH' ? 'HINGLISH' : ranked[0][0];
  return { language, languages: ranked.map(([name])=>name), codeSwitched: false };
}
export function normalizeLanguagePreference(value) {
  const normalized = String(value || 'AUTO').trim().replaceAll('_', '-').toUpperCase();
  return LANGUAGE_ALIASES.get(normalized) || LANGUAGE_ALIASES.get(normalized.split('-')[0]) || 'AUTO';
}

export function speechRecognitionLocale(preference, deviceLocale = 'hi-IN') {
  const selected = normalizeLanguagePreference(preference);
  const locales = {
    HINDI: 'hi-IN', HINGLISH: 'hi-IN', ENGLISH: 'en-IN',
    MARATHI: 'mr-IN', SANSKRIT: 'sa-IN'
  };
  if (selected === 'PAWARI') return null;
  if (locales[selected]) return locales[selected];
  const deviceLanguage = String(deviceLocale || '').toLowerCase().split('-')[0];
  return ({ hi: 'hi-IN', en: 'en-IN', mr: 'mr-IN', sa: 'sa-IN' })[deviceLanguage] || null;
}

export function speechSynthesisLocale(preference, text = '') {
  const selected = normalizeLanguagePreference(preference);
  const locales = {
    HINDI: 'hi-IN', HINGLISH: 'hi-IN', ENGLISH: 'en-IN',
    MARATHI: 'mr-IN', SANSKRIT: 'sa-IN'
  };
  if (selected === 'PAWARI' || selected === 'HINGLISH') return null;
  if (locales[selected]) return locales[selected];

  const value = String(text || '').normalize('NFC').toLowerCase();
  const words = value.match(/[a-z']+|\p{Script=Devanagari}+/gu) || [];
  const hasDevanagari = /\p{Script=Devanagari}/u.test(value);
  const hasLatin = /[a-z]/i.test(value);
  // A single browser voice cannot faithfully render a code-switched reply.
  // Keep mixed-script output text-only rather than speaking it in one wrong locale.
  if (hasDevanagari && hasLatin) return null;
  if (hasDevanagari) {
    if (SANSKRIT_DEVANAGARI.some(marker => words.includes(marker))) return 'sa-IN';
    if (MARATHI_DEVANAGARI.some(marker => words.includes(marker))) return 'mr-IN';
    if (HINDI_DEVANAGARI.some(marker => words.includes(marker))) return 'hi-IN';
    return null;
  }
  if (hasLatin) {
    const hasMarathi = words.some(word => MARATHI_LATIN.has(word));
    const hasHindi = words.some(word => HINDI_LATIN.has(word));
    const hasEnglish = words.some(word => ENGLISH_LATIN.has(word));
    if ((hasMarathi || hasHindi) && hasEnglish) return null;
    if (hasMarathi) return 'mr-IN';
    // Romanized Hindi is handled as the text-first Hinglish mode; a Hindi-only
    // browser voice can distort Latin-script output, so AUTO remains text-only.
    if (hasHindi) return null;
    if (hasEnglish) return 'en-IN';
    return null;
  }
  return null;
}

export function selectSpeechVoice(voices, selectedVoiceName, targetLocale) {
  if (!targetLocale) return null;
  const language = String(targetLocale).toLowerCase().split('-')[0];
  const available = Array.isArray(voices) ? voices : [];
  const selected = available.find(voice => voice?.name === selectedVoiceName);
  if (selected && String(selected.lang || '').toLowerCase().startsWith(language)) return selected;
  return available.find(voice => String(voice?.lang || '').toLowerCase().startsWith(language)) || null;
}
