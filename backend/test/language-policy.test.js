import test from 'node:test';
import assert from 'node:assert/strict';
import { buildLanguagePolicyPrompt, normalizeLanguagePreference, normalizePawariLocality } from '../language-policy.js';
import {
  normalizeLanguagePreference as normalizeWebLanguagePreference,
  speechRecognitionLocale,
  speechSynthesisLocale,
  selectSpeechVoice,
  detectLanguage
} from '../../web/language.js';

test('normalizes configured language names and aliases', () => {
  assert.equal(normalizeLanguagePreference('auto-detect'), 'AUTO');
  assert.equal(normalizeWebLanguagePreference('auto-detect'), 'AUTO');
  assert.equal(normalizeLanguagePreference('hi-IN'), 'HINDI');
  assert.equal(normalizeLanguagePreference('hi-en'), 'HINGLISH');
  assert.equal(normalizeLanguagePreference('mr'), 'MARATHI');
  assert.equal(normalizeLanguagePreference('mr_IN'), 'MARATHI');
  assert.equal(normalizeWebLanguagePreference('hindi_english'), 'HINGLISH');
  assert.equal(normalizeLanguagePreference('en-US'), 'ENGLISH');
  assert.equal(normalizeWebLanguagePreference('mr-MH'), 'MARATHI');
  assert.equal(normalizeLanguagePreference('hi-Latn'), 'HINDI');
  assert.equal(normalizeLanguagePreference('sa-IN'), 'SANSKRIT');
  for (const [alias, expected] of [['hin', 'HINDI'], ['eng', 'ENGLISH'], ['mar', 'MARATHI'], ['san', 'SANSKRIT'], ['hindi-english', 'HINGLISH'], ['hindi english', 'HINGLISH'], ['hindi+english', 'HINGLISH']]) {
    assert.equal(normalizeLanguagePreference(alias), expected);
    assert.equal(normalizeWebLanguagePreference(alias), expected);
  }
  assert.equal(normalizeLanguagePreference('pwr'), 'PAWARI');
  assert.equal(normalizeLanguagePreference('pawri'), 'PAWARI');
  assert.equal(normalizeLanguagePreference('पोवारी'), 'PAWARI');
  assert.equal(normalizeWebLanguagePreference('pawaro'), 'PAWARI');
  assert.equal(normalizeLanguagePreference('not-a-language'), 'AUTO');
});

test('auto policy mirrors only configured languages and preserves code switching', () => {
  const prompt = buildLanguagePolicyPrompt('नमस्ते hello, kaise ho?', 'AUTO');
  assert.match(prompt, /mirror only those languages/);
  assert.match(prompt, /Romanized Hindi\/Marathi\/Powari is not automatically English/);
  assert.match(prompt, /The following is the user message/);
  assert.ok(prompt.endsWith('नमस्ते hello, kaise ho?'));
  assert.ok(!prompt.includes('\\\\n\\\\n'));
});

test('AUTO policy mirrors clear code-switching without unnecessary clarification', () => {
  const prompt = buildLanguagePolicyPrompt('नमस्ते hello, kaise ho?', 'AUTO');
  assert.match(prompt, /When two configured languages are clearly present/);
  assert.match(prompt, /do not ask which language the user meant/);
  assert.match(prompt, /distinguish transliteration or script conversion from translation/);
  assert.match(prompt, /literal translation, natural translation/);
  assert.match(prompt, /DICTIONARY POLICY/);
  assert.match(prompt, /Never invent an entry/);
  assert.match(prompt, /keep those words unchanged/);
});

test('explicit language modes are enforced by the backend chat route policy', () => {
  assert.match(buildLanguagePolicyPrompt('hello', 'MARATHI'), /Reply entirely in natural Marathi/);
  assert.match(buildLanguagePolicyPrompt('hello', 'SANSKRIT'), /Reply in Sanskrit when capable/);
  assert.match(buildLanguagePolicyPrompt('hello', 'HINGLISH'), /natural conversational Hinglish/);
  assert.match(buildLanguagePolicyPrompt('hello', 'HINGLISH'), /do not force extra English when the user writes only Romanized Hindi/);
});

test('Web mixed-language replies do not use a single-language speech voice', () => {
  assert.equal(speechSynthesisLocale('AUTO', 'नमस्ते hello'), null);
  assert.equal(speechSynthesisLocale('AUTO', 'hello bhai'), null);
  assert.equal(speechSynthesisLocale('AUTO', 'mala hello'), null);
});

test('browser speech voice selection only returns a matching language voice', () => {
  const hindi = { name: 'Hindi voice', lang: 'hi-IN' };
  const english = { name: 'English voice', lang: 'en-US' };
  assert.equal(selectSpeechVoice([english, hindi], 'English voice', 'hi-IN'), hindi);
  assert.equal(selectSpeechVoice([english], 'Hindi voice', 'hi-IN'), null);
  assert.equal(selectSpeechVoice([english], 'English voice', 'en-IN'), english);
  assert.equal(selectSpeechVoice([english], 'English voice', null), null);
});

test('Powari remains text-first and never silently falls back to Hindi or Marathi', () => {
  const prompt = buildLanguagePolicyPrompt('मला मदत कर', 'POWARI');
  assert.match(prompt, /36-kul Parmar\/Powar\/Panwar community/);
  assert.match(prompt, /Do not silently substitute Hindi, Marathi or Hinglish/);
  assert.match(prompt, /verified Powari ASR, TTS and translation are not available/);
});


test('Web detector recognizes a standalone Devanagari Hindi greeting', () => {
  assert.equal(detectLanguage('नमस्ते').language, 'HINDI');
});

test('Web language preference and speech locale helpers support configured languages only', () => {
  for (const language of ['AUTO', 'HINDI', 'HINGLISH', 'ENGLISH', 'MARATHI', 'SANSKRIT', 'PAWARI']) {
    assert.equal(normalizeWebLanguagePreference(language.toLowerCase()), language);
  }
  assert.equal(normalizeWebLanguagePreference('unsupported'), 'AUTO');
  assert.equal(speechRecognitionLocale('HINDI', 'en-US'), 'hi-IN');
  assert.equal(speechRecognitionLocale('MARATHI', 'en-US'), 'mr-IN');
  assert.equal(speechRecognitionLocale('SANSKRIT', 'en-US'), 'sa-IN');
  assert.equal(speechRecognitionLocale('AUTO', 'en-US'), 'en-IN');
  assert.equal(speechRecognitionLocale('AUTO', 'fr-FR'), null);
  assert.equal(speechRecognitionLocale('PAWARI', 'hi-IN'), null);
});

test('Web auto voice output uses language markers and fails closed on ambiguous text', () => {
  assert.equal(speechSynthesisLocale('AUTO', 'मुझे मदद चाहिए'), 'hi-IN');
  assert.equal(speechSynthesisLocale('AUTO', 'मला पाणी पाहिजे'), 'mr-IN');
  assert.equal(speechSynthesisLocale('AUTO', 'अहम् विद्यालयं गच्छामि'), 'sa-IN');
  assert.equal(speechSynthesisLocale('AUTO', 'hello, what can you do'), 'en-IN');
  assert.equal(speechSynthesisLocale('AUTO', 'unfamiliar roman text'), null);
  assert.equal(speechSynthesisLocale('AUTO', 'अस्पष्ट देवनागरी पाठ'), null);
  assert.equal(speechSynthesisLocale('AUTO', '12345'), null);
  assert.equal(speechSynthesisLocale('PAWARI', 'मदत'), null);
});

test('Web language detection preserves code-switching and avoids script-only guesses', () => {
  assert.equal(detectLanguage('मुझे मदद चाहिए').language, 'HINDI');
  assert.equal(detectLanguage('मला मदत पाहिजे').language, 'MARATHI');
  assert.equal(detectLanguage('mala pani pahije nahi').language, 'MARATHI');
  assert.equal(speechSynthesisLocale('AUTO', 'mala pani pahije nahi'), 'mr-IN');
  assert.equal(detectLanguage('अहम् विद्यालयं गच्छामि').language, 'SANSKRIT');
  assert.equal(detectLanguage('hello please help').language, 'ENGLISH');
  assert.equal(detectLanguage('mujhe madad chahiye').language, 'HINGLISH');
  assert.equal(speechSynthesisLocale('AUTO', 'mujhe madad chahiye'), null);
  assert.equal(speechSynthesisLocale('HINGLISH', 'hello bhai'), null);
  assert.equal(detectLanguage('hello bhai please help').codeSwitched, true);
  assert.equal(detectLanguage('नमस्ते hello').language, 'HINGLISH');
  assert.equal(detectLanguage('मुझे please help').language, 'HINGLISH');
  assert.equal(detectLanguage('मला please help').language, 'UNKNOWN');
  assert.equal(detectLanguage('hello bhai please help').language, 'HINGLISH');
  assert.equal(detectLanguage('अस्पष्ट देवनागरी पाठ').language, 'UNKNOWN');
  assert.equal(detectLanguage('पावरी बोली').language, 'UNKNOWN');
  assert.equal(detectLanguage('').language, 'UNKNOWN');
  assert.equal(detectLanguage('hello '.repeat(1001)).language, 'UNKNOWN');
});
test('Pawari locality is allowlisted and only affects selected Pawari prompts', () => {
  assert.equal(normalizePawariLocality('pawari-balaghat-mp'), 'pawari-balaghat-mp');
  assert.equal(normalizePawariLocality('unknown-village'), '');
  const prompt = buildLanguagePolicyPrompt('माझे शब्द जसे आहेत तसे ठेवा', 'PAWARI', 'powari-gondia-mh');
  assert.match(prompt, /Gondia, Maharashtra/);
  assert.match(prompt, /Treat it only as a locality hint/);
  const ignored = buildLanguagePolicyPrompt('hello', 'ENGLISH', 'pawari-balaghat-mp');
  assert.doesNotMatch(ignored, /Balaghat, Madhya Pradesh/);
});