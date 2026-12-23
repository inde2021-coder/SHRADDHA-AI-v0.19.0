"""Optional, local-only language runtimes for Shraddha's Windows companion.

Model files are user-installed, never auto-downloaded, and are loaded from local paths.
This module deliberately fails closed for unsupported language/model combinations.
"""
from __future__ import annotations

import array
import os
import re
import unicodedata
import wave
import threading
import tempfile
from pathlib import Path
from typing import Optional

SUPPORTED_TRANSLATION = {"hi": "hin_Deva", "en": "eng_Latn", "mr": "mar_Deva", "sa": "san_Deva"}
SUPPORTED_ASR = {"hi", "mr", "en"}
SUPPORTED_INDICF5_TTS = {"hi", "mr"}

# Keep these conservative marker sets aligned with Android LanguageDetector.
# Script alone is never sufficient evidence; ambiguous and code-switched
# Marathi/English or Sanskrit/English turns remain unresolved.
_HI_LATIN = {
    "hai", "hain", "ho", "kya", "kyun", "kaise", "haan", "mujhe", "tumhe",
    "aap", "mera", "meri", "mere", "yaar", "bhai", "accha", "theek",
    "matlab", "karna", "karo", "raha", "rahi", "rahe", "chahiye", "batao",
    "suno", "dekho", "abhi", "phir", "lekin", "bahut", "thoda", "kuch",
    "sab", "wala", "wali", "wale", "hoga", "hogi", "hoge", "bolo",
    "samjha", "arre", "namaste", "dost", "kaun", "kab", "kahan", "bhi",
    "toh", "aur", "pe", "se", "ko", "ne", "ka", "ki", "ke",
}
_MR_LATIN = {
    "ahe", "aahe", "aahes", "aahat", "aahot", "mala", "tula", "tumhi",
    "majha", "majhi", "majhe", "majhya", "tumhala", "aapan", "kay",
    "kaay", "kasa", "kashi", "kuthe", "kiti", "ithe", "tithe", "ata",
    "udya", "pahije", "nako", "zala", "zali", "zale", "kar", "kara",
    "pan", "mhanje", "mhanun", "chhan", "bara", "kas",
}
_EN_LATIN = {
    "hello", "hi", "hey", "what", "what's", "when", "where", "why", "how",
    "who", "which", "the", "is", "are", "am", "was", "were", "be", "been",
    "being", "can", "could", "would", "should", "will", "please", "thanks",
    "thank", "you", "your", "we", "they", "he", "she", "this", "that",
    "these", "those", "have", "has", "had", "do", "does", "did", "open",
    "show", "tell", "find", "help", "need", "want", "like", "weather",
    "today", "tomorrow", "yesterday", "good", "great", "bad", "time",
    "name", "app", "for", "with", "from", "about", "because", "and", "but", "or",
}
_HI_DEV = {
    "आप", "कैसे", "हैं", "क्या", "है", "नमस्ते", "नहीं", "मुझे", "मैं",
    "तुम", "कहाँ", "क्यों", "करना", "करो", "बताओ", "अभी", "फिर", "बहुत",
    "चाहिए", "मेरा", "मेरी", "मेरे", "और", "लेकिन", "कौन", "कब",
}
_MR_DEV = {
    "आहे", "आहेत", "नाही", "मला", "तुला", "तुम्ही", "माझा", "माझी",
    "माझे", "काय", "कसा", "कशी", "कुठे", "पाहिजे", "पण", "म्हणजे",
    "आणि", "झाले", "होते", "करा", "करतो", "करते", "आहोत",
}
_SA_DEV = {
    "अस्ति", "भवति", "भवन्ति", "अहम्", "त्वम्", "भवान्", "भवती", "किम्",
    "कथम्", "कुत्र", "गच्छामि", "करोति", "विद्या", "धर्मः", "नमः",
    "अस्मि", "वदतु", "पठति",
}


def detect_language(text: str) -> str | None:
    """Mirror Android's conservative identity labels; None means do not guess."""
    if not isinstance(text, str) or not text.strip() or len(text) > 5000:
        return None
    value = unicodedata.normalize("NFC", text.strip()).lower()
    has_devanagari = any(0x0900 <= ord(char) <= 0x097F for char in value)
    has_latin = any(unicodedata.name(char, "").startswith("LATIN ") for char in value)
    has_unsupported_script = any(
        char.isalpha()
        and not unicodedata.name(char, "").startswith("LATIN ")
        and not unicodedata.name(char, "").startswith("DEVANAGARI ")
        for char in value
    )
    # Match Android's fail-closed behavior: a recognized English fragment
    # must not cause a Japanese/Arabic/etc. message to be mislabeled English.
    if has_unsupported_script:
        return None
    words = re.findall(r"[a-z']+|[ऀ-ॿ]+", value)

    hindi_markers = sum(word in _HI_DEV or word in _HI_LATIN for word in words)
    marathi_markers = sum(word in _MR_DEV or word in _MR_LATIN for word in words)
    sanskrit_markers = sum(word in _SA_DEV for word in words)
    english_markers = sum(word in _EN_LATIN for word in words)

    # Romanized Hindi is text-first Hinglish. A clear Hindi-English mix is
    # Hinglish only when Marathi/Sanskrit evidence does not compete.
    if hindi_markers and not has_devanagari and has_latin and not marathi_markers and not sanskrit_markers:
        return "hinglish"
    if hindi_markers and english_markers and not marathi_markers and not sanskrit_markers:
        return "hinglish"
    if has_devanagari and has_latin:
        return None

    if has_devanagari:
        scores = {"sa": sanskrit_markers, "mr": marathi_markers, "hi": hindi_markers}
    elif has_latin:
        scores = {
            "mr": marathi_markers,
            "hi": hindi_markers,
            "en": english_markers,
        }
    else:
        return None
    ranked = sorted(scores.items(), key=lambda item: item[1], reverse=True)
    return ranked[0][0] if ranked[0][1] > 0 and ranked[1][1] == 0 else None


_LANGUAGE_ALIASES = {
    "hi": "hi", "hin": "hi", "hindi": "hi", "hi-in": "hi",
    "en": "en", "eng": "en", "english": "en", "en-in": "en", "en-us": "en", "en-gb": "en",
    "mr": "mr", "mar": "mr", "marathi": "mr", "mr-in": "mr", "mr-mh": "mr",
    "sa": "sa", "san": "sa", "sanskrit": "sa",
    "hinglish": "hinglish", "hindi-english": "hinglish", "hindi english": "hinglish",
    "hindi+english": "hinglish", "powari": "pav", "pawari": "pav", "pav": "pav", "pwr": "pav",
}


def normalize_language(value: str) -> str | None:
    """Normalize supported display names, ISO codes and BCP-47 locale tags."""
    if not isinstance(value, str):
        return None
    key = value.strip().lower().replace("_", "-")
    if not key or len(key) > 64:
        return None
    exact = _LANGUAGE_ALIASES.get(key)
    if exact:
        return exact
    # BCP-47 variants such as mr-Deva-IN, hi-Latn and en-AU share
    # the language identity while preserving unsupported languages as unknown.
    parts = key.split("-")
    if len(parts) >= 2 and all(part.isalnum() and 1 <= len(part) <= 8 for part in parts):
        base = _LANGUAGE_ALIASES.get(parts[0])
        if base in {"hi", "en", "mr", "sa"}:
            return base
    return None


def resolve_reply_language(text: str, preference: str = "auto") -> str | None:
    """Return a safe reply language; None means preserve/ask rather than guess."""
    raw_preference = preference.strip().lower() if isinstance(preference, str) else ""
    if raw_preference and raw_preference != "auto":
        return normalize_language(raw_preference)
    return detect_language(text)


def same_language_reply_instruction(user_text: str, preference: str = "auto") -> str:
    """Prompt policy shared by PC-side conversational integrations."""
    language = resolve_reply_language(user_text, preference)
    if language == "hinglish":
        return ("Reply in natural Hinglish, preserving the user's Hindi-English mixture and script choices. "
                "Do not translate unless requested.")
    if language == "hi":
        return "Reply in Hindi, matching the user's script where practical. Do not switch to English unless requested."
    if language == "en":
        return "Reply in English. Do not switch languages unless requested."
    if language == "mr":
        return "Reply in Marathi, matching the user's script where practical. Do not substitute Hindi."
    if language == "sa":
        return "Reply in Sanskrit only when the requested content can be expressed reliably; state uncertainty rather than inventing grammar."
    if language == "pav":
        return ("Preserve the user's Powari wording and locality terms. Do not normalize it into Hindi or Marathi; "
                "ask which locality form applies only when necessary.")
    return ("The source language is mixed or uncertain. Preserve the user's wording and evident mixture; "
            "do not guess a single language. Ask briefly only if the reply language cannot be chosen safely.")


def apply_same_language_reply_policy(messages, user_text: str, preference: str = "auto") -> list[dict]:
    """Return a provider-neutral chat message list with an explicit language policy.

    Existing system/developer instructions are retained verbatim. The caller owns
    the provider request and conversation history; this helper never mutates input.
    """
    if not isinstance(messages, (list, tuple)) or len(messages) > 200:
        raise ValueError("Chat messages must be a list or tuple containing at most 200 entries.")
    if not isinstance(user_text, str) or not user_text.strip() or len(user_text) > 5000:
        raise ValueError("The latest user message must contain 1–5000 characters.")
    copied = []
    for item in messages:
        if not isinstance(item, dict):
            raise ValueError("Each chat message must be an object.")
        role, content = item.get("role"), item.get("content")
        if role not in {"system", "developer", "user", "assistant"}:
            raise ValueError("Chat message contains an unsupported role.")
        if not isinstance(content, str) or len(content) > 100_000:
            raise ValueError("Chat message content must be text up to 100,000 characters.")
        copied.append(dict(item))
    policy = same_language_reply_instruction(user_text, preference)
    # Place the policy after existing system/developer messages so it is visible
    # to common chat-completion providers without replacing application rules.
    insert_at = 0
    while insert_at < len(copied) and copied[insert_at].get("role") in {"system", "developer"}:
        insert_at += 1
    copied.insert(insert_at, {"role": "system", "content": "Language response policy: " + policy})
    return copied



class LanguageRuntimeError(RuntimeError):
    pass


def _required_file(env_name: str) -> Path:
    raw = os.environ.get(env_name, "").strip()
    if not raw:
        raise LanguageRuntimeError(f"{env_name} is not configured. Install the licensed model locally first.")
    candidate = Path(raw).expanduser()
    # Check before resolve(): resolving first would conceal a symlinked model file.
    if candidate.is_symlink():
        raise LanguageRuntimeError(f"{env_name} must point to a regular local file, not a symbolic link.")
    path = candidate.resolve()
    if not path.is_file():
        raise LanguageRuntimeError(f"Configured model file does not exist: {path}")
    return path


def _read_pcm16_mono(path: Path) -> tuple[array.array, int]:
    with wave.open(str(path), "rb") as wav:
        channels, width, rate = wav.getnchannels(), wav.getsampwidth(), wav.getframerate()
        frame_count = wav.getnframes()
        if width != 2 or channels not in (1, 2):
            raise LanguageRuntimeError("ASR input must be 16-bit PCM WAV with one or two channels.")
        if frame_count <= 0 or frame_count > rate * 600:
            raise LanguageRuntimeError("ASR audio must be between 0 and 10 minutes.")
        frames = wav.readframes(frame_count)
    samples = array.array("h")
    samples.frombytes(frames)
    if __import__("sys").byteorder != "little":
        samples.byteswap()
    if rate != 16000:
        raise LanguageRuntimeError(f"ASR input must be 16 kHz mono after downmix/resampling; file is {rate} Hz.")
    # Keep decoded audio in a packed float32 buffer. A Python list of millions
    # of boxed float objects can consume hundreds of MB for a permitted
    # 10-minute recording, before NumPy makes its own inference array.
    mono = array.array(
        "f",
        ((samples[i] + samples[i + 1]) / 65536.0 for i in range(0, len(samples), 2))
        if channels == 2
        else (sample / 32768.0 for sample in samples),
    )
    return mono, rate


class IndicConformerRuntime:
    """Sherpa-ONNX CTC adapter for local IndicConformer exports and English FastConformer."""

    def __init__(self, language: str):
        self.language = language.lower()
        if self.language not in SUPPORTED_ASR:
            raise LanguageRuntimeError(f"No verified ASR model is configured for language '{language}'.")
        self.model = _required_file("SHRADDHA_ASR_MODEL_" + self.language.upper())
        self.tokens = _required_file(
            "SHRADDHA_ASR_TOKENS_EN" if self.language == "en" else "SHRADDHA_ASR_TOKENS_INDIC"
        )
        try:
            import sherpa_onnx
        except ImportError as exc:
            raise LanguageRuntimeError("sherpa-onnx is not installed. Install pc_companion/requirements-language.txt.") from exc
        self._recognizer = sherpa_onnx.OfflineRecognizer.from_nemo_ctc(
            model=str(self.model),
            tokens=str(self.tokens),
            num_threads=max(1, min(4, os.cpu_count() or 2)),
            decoding_method="greedy_search",
        )

    def transcribe_wav(self, wav_path: str | Path) -> str:
        try:
            import numpy as np
        except ImportError as exc:
            raise LanguageRuntimeError("NumPy is required by the Sherpa-ONNX runtime.") from exc
        audio, sample_rate = _read_pcm16_mono(Path(wav_path))
        stream = self._recognizer.create_stream()
        stream.accept_waveform(sample_rate, np.asarray(audio, dtype="float32"))
        self._recognizer.decode_stream(stream)
        result = stream.result.text.strip()
        if not result:
            raise LanguageRuntimeError("ASR returned an empty transcript. Try a clearer recording.")
        return result


class IndicTrans2Runtime:
    """Local IndicTrans2 adapter with the correct checkpoint per translation direction."""

    MODEL_ENV = {
        "en-indic": "SHRADDHA_TRANSLATION_EN_INDIC_MODEL_DIR",
        "indic-en": "SHRADDHA_TRANSLATION_INDIC_EN_MODEL_DIR",
        "indic-indic": "SHRADDHA_TRANSLATION_INDIC_INDIC_MODEL_DIR",
    }

    def __init__(self, model_dir: str | Path | None = None):
        self.root_dir = Path(model_dir).expanduser() if model_dir else None
        self._loaded_key: str | None = None
        self._model = None
        self._tokenizer = None
        self._processor = None
        self._torch = None
        self._device = "cpu"
        self._lock = threading.RLock()

    def _checkpoint_dir(self, direction: str) -> Path:
        configured = os.environ.get(self.MODEL_ENV[direction], "").strip()
        if configured:
            candidate = Path(configured).expanduser()
        elif self.root_dir is not None:
            candidate = self.root_dir / direction
        else:
            raise LanguageRuntimeError(
                f"{self.MODEL_ENV[direction]} is not configured. Install the matching local IndicTrans2 checkpoint first."
            )
        # Check the configured entry point before resolving it: resolve() would hide
        # a symlinked checkpoint directory and make the later check ineffective.
        if candidate.is_symlink():
            raise LanguageRuntimeError("IndicTrans2 checkpoint directory must not be a symbolic link.")
        path = candidate.resolve()
        if not path.is_dir():
            raise LanguageRuntimeError(f"Local IndicTrans2 {direction} checkpoint directory is missing: {path}")
        # Require safe tensor weights up front; never let Transformers fall back to pickle .bin files.
        config = path / "config.json"
        safe_weights = tuple(path.glob("*.safetensors"))
        if not config.is_file() or not safe_weights:
            raise LanguageRuntimeError(
                f"Local IndicTrans2 {direction} checkpoint must contain config.json and at least one .safetensors weight file: {path}"
            )
        # Reject symlinks anywhere in the checkpoint tree, not only the top-level
        # config/weights. Tokenizer assets and nested shard indexes are also opened
        # by Transformers and must not be able to escape the approved local folder.
        for current_root, directory_names, file_names in os.walk(path, followlinks=False):
            current = Path(current_root)
            for name in directory_names:
                if (current / name).is_symlink():
                    raise LanguageRuntimeError("IndicTrans2 checkpoint directories must not contain symbolic links.")
            for name in file_names:
                if (current / name).is_symlink():
                    raise LanguageRuntimeError("IndicTrans2 checkpoint files must not contain symbolic links.")
        return path

    def _load_direction(self, direction: str) -> None:
        with self._lock:
            self._load_direction_locked(direction)

    def _load_direction_locked(self, direction: str) -> None:
        path = self._checkpoint_dir(direction)
        key = f"{direction}:{path}"
        if self._loaded_key == key and self._model is not None:
            return
        try:
            import gc
            import torch
            from transformers import AutoModelForSeq2SeqLM, AutoTokenizer
            from IndicTransToolkit import IndicProcessor
        except ImportError as exc:
            raise LanguageRuntimeError(
                "Install transformers, sentencepiece, torch and IndicTransToolkit from requirements-language.txt."
            ) from exc
        self._model = None
        self._tokenizer = None
        self._processor = None
        self._loaded_key = None
        gc.collect()
        try:
            device = "cuda" if torch.cuda.is_available() else "cpu"
            tokenizer = AutoTokenizer.from_pretrained(str(path), local_files_only=True)
            model = AutoModelForSeq2SeqLM.from_pretrained(
                str(path), local_files_only=True, use_safetensors=True
            ).to(device)
            model.eval()
            self._torch = torch
            self._device = device
            self._tokenizer = tokenizer
            self._model = model
            self._processor = IndicProcessor(inference=True)
            self._loaded_key = key
        except Exception as exc:
            raise LanguageRuntimeError(f"Could not load local IndicTrans2 {direction} checkpoint: {exc}") from exc

    def translate(self, text: str, source: str, target: str) -> str:
        with self._lock:
            return self._translate_locked(text, source, target)

    def _translate_locked(self, text: str, source: str, target: str) -> str:
        source_key = normalize_language(source) or (source.strip().lower() if isinstance(source, str) else "")
        target_key = normalize_language(target) or (target.strip().lower() if isinstance(target, str) else "")
        if source_key in {"auto", "detect"}:
            detected = detect_language(text)
            if detected not in SUPPORTED_TRANSLATION:
                raise LanguageRuntimeError(
                    "Source language is mixed, ambiguous or not supported for automatic translation (including Hinglish/Powari). Choose Hindi, English, Marathi or Sanskrit manually only when it is genuinely that language."
                )
            source_key = detected
        source_code = SUPPORTED_TRANSLATION.get(source_key)
        target_code = SUPPORTED_TRANSLATION.get(target_key)
        if not source_code or not target_code:
            raise LanguageRuntimeError("Supported languages: Hindi, English, Marathi and Sanskrit. Pawari remains disabled until community validation.")
        if not isinstance(text, str) or not text.strip() or len(text) > 5000 or "\x00" in text:
            raise LanguageRuntimeError("Translation text must contain 1–5000 valid characters.")
        if source_key == target_key:
            return text.strip()
        direction = "en-indic" if source_key == "en" else "indic-en" if target_key == "en" else "indic-indic"
        self._load_direction(direction)
        # Check the actual local checkpoint vocabulary before preprocessing. A
        # language in our UI/policy list does not prove this installed checkpoint supports it.
        vocabulary = self._tokenizer.get_vocab()
        required_language_tokens = (f"__{source_code}__", f"__{target_code}__")
        missing_language_tokens = [token for token in required_language_tokens if token not in vocabulary]
        if missing_language_tokens:
            raise LanguageRuntimeError(
                "The installed local IndicTrans2 checkpoint does not advertise support for "
                + ", ".join(missing_language_tokens)
                + ". Install a checkpoint whose tokenizer explicitly includes both language codes; no substitute language will be used."
            )
        try:
            batch = self._processor.preprocess_batch([text.strip()], src_lang=source_code, tgt_lang=target_code)
            # Never silently truncate a long sentence: truncation can reverse or
            # omit meaning in legal, agricultural and form-entry text. Fail closed
            # with a clear limit before allocating the generation tensors.
            encoded = self._tokenizer(batch, truncation=False, padding="longest", return_tensors="pt")
            token_count = int(encoded["input_ids"].shape[-1])
            if token_count > 1024:
                raise LanguageRuntimeError(
                    f"Translation input is too long for this local checkpoint ({token_count} tokens; limit 1024). Split it into smaller passages."
                )
            inputs = encoded.to(self._device)
            with self._torch.inference_mode():
                generated = self._model.generate(**inputs, num_beams=5, num_return_sequences=1, max_new_tokens=512)
            decoded = self._tokenizer.batch_decode(generated, skip_special_tokens=True, clean_up_tokenization_spaces=True)
            output = self._processor.postprocess_batch(decoded, lang=target_code)
            result = output[0].strip() if output else ""
            if not result:
                raise LanguageRuntimeError("IndicTrans2 returned an empty translation.")
            if len(result) > 20_000:
                raise LanguageRuntimeError("IndicTrans2 output exceeded the 20,000-character safety limit.")
            return result
        except LanguageRuntimeError:
            raise
        except Exception as exc:
            raise LanguageRuntimeError(f"IndicTrans2 translation failed: {exc}") from exc

def _atomic_write_wav(soundfile_module, target: Path, audio, sample_rate: int = 24000) -> Path:
    """Create a complete WAV beside the destination, then atomically publish it."""
    target = Path(target)
    target.parent.mkdir(parents=True, exist_ok=True)
    fd, temporary_name = tempfile.mkstemp(
        prefix=f".{target.stem}.", suffix=".wav", dir=str(target.parent)
    )
    os.close(fd)
    temporary = Path(temporary_name)
    try:
        soundfile_module.write(str(temporary), audio, samplerate=sample_rate)
        if not temporary.is_file() or temporary.stat().st_size <= 44:
            raise LanguageRuntimeError("Offline synthesis produced an empty WAV file.")
        os.replace(str(temporary), str(target))
        return target
    finally:
        try:
            temporary.unlink(missing_ok=True)
        except OSError:
            pass


class IndicF5Runtime:
    """Local IndicF5 adapter; requires a local checkpoint and a consented reference clip."""

    def __init__(self, model_dir: str | Path | None = None):
        configured = str(model_dir or os.environ.get("SHRADDHA_INDICF5_MODEL_DIR", "")).strip()
        if not configured:
            raise LanguageRuntimeError(
                "SHRADDHA_INDICF5_MODEL_DIR is not configured. Select a locally installed, licensed IndicF5 checkpoint."
            )
        candidate = Path(configured).expanduser()
        if candidate.is_symlink():
            raise LanguageRuntimeError("IndicF5 model directory must not be a symbolic link.")
        self.model_dir = candidate.resolve()
        if not self.model_dir.is_dir() or not any(self.model_dir.iterdir()):
            raise LanguageRuntimeError("Configured IndicF5 model directory is missing or empty.")
        # Transformers reads nested configuration/tokenizer assets as well as weights.
        # Reject links throughout the model tree so an asset cannot escape the approved folder.
        for current_root, directory_names, file_names in os.walk(self.model_dir, followlinks=False):
            current = Path(current_root)
            if any((current / name).is_symlink() for name in directory_names + file_names):
                raise LanguageRuntimeError("IndicF5 model files and directories must not contain symbolic links.")
        try:
            import torch
            from transformers import AutoModel
        except ImportError as exc:
            raise LanguageRuntimeError("Install the optional IndicF5 dependencies first.") from exc
        try:
            self.device = "cuda" if torch.cuda.is_available() else "cpu"
            # Remote model code is not trusted or executed by the desktop companion.
            self.model = AutoModel.from_pretrained(
                str(self.model_dir), local_files_only=True, use_safetensors=True
            ).to(self.device)
        except Exception as exc:
            raise LanguageRuntimeError(
                f"IndicF5 is not installed in the local model cache. Pre-stage licensed weights first: {exc}"
            ) from exc

    def synthesize(self, text: str, language: str, reference_audio: str | Path,
                   reference_transcript: str, output_wav: str | Path,
                   explicit_reference_voice_consent: bool = False) -> Path:
        require_reference_voice_consent(explicit_reference_voice_consent)
        language = language.lower()
        if language not in SUPPORTED_INDICF5_TTS:
            raise LanguageRuntimeError("IndicF5 in this integration is validated only for Hindi and Marathi; it does not provide English, Sanskrit or Pawari TTS.")
        if not isinstance(text, str) or not text.strip() or len(text) > 3000:
            raise LanguageRuntimeError("TTS text must contain 1–3000 characters.")
        reference_candidate = Path(reference_audio).expanduser()
        if reference_candidate.is_symlink():
            raise LanguageRuntimeError("Reference voice recording must be a regular local file, not a symbolic link.")
        reference = reference_candidate.resolve()
        if (not reference.is_file() or reference.stat().st_size > 25 * 1024 * 1024
                or not isinstance(reference_transcript, str) or not reference_transcript.strip()
                or len(reference_transcript.strip()) > 1000):
            raise LanguageRuntimeError("A local reference clip up to 25 MB and its exact transcript (1–1000 characters) are required.")
        target_candidate = Path(output_wav).expanduser()
        if target_candidate.is_symlink():
            raise LanguageRuntimeError("Output WAV must not be a symbolic link.")
        target = target_candidate.resolve()
        if target.suffix.lower() != ".wav":
            raise LanguageRuntimeError("Offline voice output must use a .wav filename.")
        if target == reference:
            raise LanguageRuntimeError("Output WAV must not overwrite the reference voice recording.")
        try:
            import numpy as np
            import soundfile as sf
            info = sf.info(str(reference))
            if info.format not in {"WAV", "FLAC"} or not 0.2 <= info.duration <= 60 or info.channels not in (1, 2) or not 8000 <= info.samplerate <= 96000:
                raise LanguageRuntimeError("Reference voice audio must be 0.2–60 seconds, mono/stereo WAV or FLAC, 8–96 kHz.")
            audio = np.asarray(self.model(
                text.strip(), ref_audio_path=str(reference), ref_text=reference_transcript.strip()
            ))
            if audio.dtype == np.int16:
                audio = audio.astype(np.float32) / 32768.0
            else:
                audio = audio.astype(np.float32)
            if audio.size == 0 or not np.isfinite(audio).all():
                raise LanguageRuntimeError("IndicF5 returned empty or non-finite audio.")
            return _atomic_write_wav(sf, target, audio, sample_rate=24000)
        except LanguageRuntimeError:
            raise
        except Exception as exc:
            raise LanguageRuntimeError(f"IndicF5 synthesis failed: {exc}") from exc


def require_reference_voice_consent(consented: bool) -> None:
    if consented is not True:
        raise LanguageRuntimeError("Explicit permission from the reference voice owner is required before voice synthesis.")
