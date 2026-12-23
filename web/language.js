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

const HINDI_LATIN = new Set(['hai', 'hain', 'kya', 'kaise', 'kyun', 'mujhe', 'aap', 'bhai', 'yaar', 'haan', 'mera', 'meri', 'raha', 'rahi', 'chahiye']);
const MARATHI_LATIN = new Set(['mala', 'majha', 'majhi', 'majhe', 'ahe', 'aahe', 'aahat', 'tumhi', 'kuthe', 'pahije', 'udya', 'nako', 'mhanje']);
const MARATHI_DEVANAGARI = ['मला', 'माझा', 'माझी', 'माझे', 'आहे', 'आहेत', 'नाही', 'तुम्ही', 'कुठे', 'पाहिजे', 'म्हणजे', 'आणि'];
const SANSKRIT_DEVANAGARI = ['अहम्', 'त्वम्', 'अस्ति', 'भवति', 'गच्छामि', 'करोति', 'कथम्', 'कुत्र', 'नमः'];
const HINDI_DEVANAGARI = ['आप', 'कैसे', 'हैं', 'क्या', 'है', 'नमस्ते', 'नहीं', 'मुझे', 'मैं', 'तुम', 'कहाँ', 'क्यों', 'करना', 'करो', 'बताओ', 'अभी', 'फिर', 'बहुत', 'चाहिए', 'मेरा', 'मेरी', 'और', 'लेकिन'];
const ENGLISH_LATIN = new Set(['hello', 'hey', 'what', 'when', 'where', 'why', 'how', 'the', 'is', 'are', 'can', 'please', 'thanks', 'you', 'your', 'this', 'that', 'have', 'do', 'does', 'open', 'show', 'tell', 'help', 'need', 'want', 'weather', 'today', 'and', 'but']);

/**
 * Conservative per-message language analysis. Romanised Hindi/Marathi is
 * distinguished from English by markers; mixed/unknown/Powari stays unknown.
 */
export function detectLanguage(text) {
  const value = String(text || '').normalize('NFC').toLowerCase().trim();
  if (!value || value.length > 5000) return { language: 'UNKNOWN', languages: [], codeSwitched: false };
  const words = value.match(/[a-z']+|\p{Script=Devanagari}+/gu) || [];
  const devanagari = /\\p{Script=Devanagari}/u.test(value);
  const latin = /[a-z]/i.test(value);
  const scores = {
    HINDI: words.filter(word => HINDI_LATIN.has(word) || HINDI_DEVANAGARI.includes(word)).length,
    MARATHI: words.filter(word => MARATHI_LATIN.has(word) || MARATHI_DEVANAGARI.includes(word)).length,
    ENGLISH: words.filter(word => ENGLISH_LATIN.has(word)).length,
    SANSKRIT: words.filter(word => SANSKRIT_DEVANAGARI.includes(word)).length
  };
  const ranked = Object.entries(scores).filter(([, score]) => score > 0).sort((a, b) => b[1] - a[1]);
  if (!ranked.length) return { language: 'UNKNOWN', languages: [], codeSwitched: false };
  const languages = ranked.map(([language]) => language);
  // Only label a mixture Hinglish when Hindi and English both have explicit
  // markers and no third configured language is evidenced. Script mixing alone
  // remains insufficient, and Marathi-English stays a generic mixed turn.
  if (scores.HINDI > 0 && scores.ENGLISH > 0 && scores.MARATHI === 0 && scores.SANSKRIT === 0) {
    return { language: 'HINGLISH', languages: ['HINDI', 'ENGLISH'], codeSwitched: true };
  }
  if (!devanagari && scores.HINDI > 0 && scores.ENGLISH === 0 && scores.MARATHI === 0 && scores.SANSKRIT === 0) {
    return { language: 'HINGLISH', languages: ['HINGLISH'], codeSwitched: false };
  }
  if (languages.length > 1 || (devanagari && latin)) {
    return { language: 'UNKNOWN', languages, codeSwitched: true };
  }
  return { language: languages[0], languages, codeSwitched: false };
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
