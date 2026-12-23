import test from 'node:test';
import assert from 'node:assert/strict';
import { buildLanguagePolicyPrompt, normalizeLanguagePreference } from '../language-policy.js';
import {
  normalizeLanguagePreference as normalizeWebLanguagePreference,
  speechRecognitionLocale,
  speechSynthesisLocale,
  selectSpeechVoice
} from '../../web/language.js';

test('normalizes configured language names and aliases', () => {
  assert.equal(normalizeLanguagePreference('hi-IN'), 'HINDI');
  assert.equal(normalizeLanguagePreference('hi-en'), 'HINGLISH');
  assert.equal(normalizeLanguagePreference('mr'), 'MARATHI');
  assert.equal(normalizeLanguagePreference('sa-IN'), 'SANSKRIT');
  assert.equal(normalizeLanguagePreference('pwr'), 'PAWARI');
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

test('explicit language modes are enforced by the backend chat route policy', () => {
  assert.match(buildLanguagePolicyPrompt('hello', 'MARATHI'), /Reply entirely in natural Marathi/);
  assert.match(buildLanguagePolicyPrompt('hello', 'SANSKRIT'), /Reply in Sanskrit when capable/);
  assert.match(buildLanguagePolicyPrompt('hello', 'HINGLISH'), /natural conversational Hinglish/);
});

test('Powari remains text-first and never silently falls back to Hindi or Marathi', () => {
  const prompt = buildLanguagePolicyPrompt('मला मदत कर', 'POWARI');
  assert.match(prompt, /36-kul Parmar\/Powar\/Panwar community/);
  assert.match(prompt, /Do not silently substitute Hindi, Marathi or Hinglish/);
  assert.match(prompt, /verified Powari ASR, TTS and translation are not available/);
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
  assert.equal(speechRecognitionLocale('PAWARI', 'hi-IN'), null);
});

test('Web auto voice output uses language markers and fails closed on ambiguous text', () => {
  assert.equal(speechSynthesisLocale('AUTO', 'मुझे मदद चाहिए'), 'hi-IN');
  assert.equal(speechSynthesisLocale('AUTO', 'मला पाणी पाहिजे'), 'mr-IN');
  assert.equal(speechSynthesisLocale('AUTO', 'अहम् विद्यालयं गच्छामि'), 'sa-IN');
  assert.equal(speechSynthesisLocale('AUTO', 'hello, what can you do'), 'en-IN');
  assert.equal(speechSynthesisLocale('AUTO', 'unfamiliar roman text'), null);
  assert.equal(speechSynthesisLocale('AUTO', 'अस्पष्ट देवनागरी पाठ'), null);
  assert.equal(speechSynthesisLocale('PAWARI', 'मदत'), null);
});

test('Web speech output never uses a manually selected voice from the wrong language', () => {
  const hindi = { name: 'Hindi Voice', lang: 'hi-IN' };
  const marathi = { name: 'Marathi Voice', lang: 'mr-IN' };
  const english = { name: 'English Voice', lang: 'en-IN' };
  const voices = [hindi, marathi, english];
  assert.equal(selectSpeechVoice(voices, 'Hindi Voice', 'mr-IN'), marathi);
  assert.equal(selectSpeechVoice(voices, 'Marathi Voice', 'mr-IN'), marathi);
  assert.equal(selectSpeechVoice(voices, 'Hindi Voice', 'en-IN'), english);
  assert.equal(selectSpeechVoice(voices, 'Hindi Voice', null), null);
});
