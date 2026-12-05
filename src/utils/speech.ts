let cachedVoices: SpeechSynthesisVoice[] = [];
let voicesInitialized = false;
const voiceListeners = new Set<() => void>();

export function isSpeechSupported(): boolean {
  return typeof window !== 'undefined' && 'speechSynthesis' in window;
}

function normalizeLangTag(lang: string): string {
  return lang.replace('_', '-').toLowerCase();
}

function refreshVoices() {
  if (!isSpeechSupported()) return;
  try {
    const list = window.speechSynthesis.getVoices();
    if (list.length > 0) {
      cachedVoices = list;
    }
    for (const fn of voiceListeners) {
      fn();
    }
  } catch {
    // Ignore browser speech synthesis access errors
  }
}

function ensureVoicesListener() {
  if (voicesInitialized || !isSpeechSupported()) return;
  voicesInitialized = true;
  refreshVoices();
  try {
    const synth = window.speechSynthesis;
    if (typeof synth.addEventListener === 'function') {
      synth.addEventListener('voiceschanged', refreshVoices);
    } else if ('onvoiceschanged' in synth) {
      synth.onvoiceschanged = refreshVoices;
    }
  } catch {
    // Ignore listener errors
  }
}

function getAvailableVoices(): SpeechSynthesisVoice[] {
  ensureVoicesListener();
  if (!isSpeechSupported()) return [];
  try {
    const current = window.speechSynthesis.getVoices();
    if (current.length > 0) {
      cachedVoices = current;
    }
  } catch {
    // Ignore
  }
  return cachedVoices;
}

function pickBestVoice(
  voices: SpeechSynthesisVoice[],
  lang: 'en-US' | 'en-GB'
): SpeechSynthesisVoice | undefined {
  const target = normalizeLangTag(lang);
  const exactLocal = voices.find(
    (v) => normalizeLangTag(v.lang) === target && v.localService
  );
  const exactAny = voices.find((v) => normalizeLangTag(v.lang) === target);
  const prefixLocal = voices.find(
    (v) => normalizeLangTag(v.lang).startsWith('en') && v.localService
  );
  const prefixAny = voices.find((v) => normalizeLangTag(v.lang).startsWith('en'));
  return exactLocal ?? exactAny ?? prefixLocal ?? prefixAny;
}

export interface SpeechVoiceStatus {
  supported: boolean;
  voiceCount: number;
  hasTargetLang: boolean;
  hasLocalVoice: boolean;
  selectedName: string;
}

export function getSpeechVoiceStatus(lang: 'en-US' | 'en-GB'): SpeechVoiceStatus {
  if (!isSpeechSupported()) {
    return {
      supported: false,
      voiceCount: 0,
      hasTargetLang: false,
      hasLocalVoice: false,
      selectedName: '',
    };
  }
  const voices = getAvailableVoices();
  const target = normalizeLangTag(lang);
  const enVoices = voices.filter((v) => normalizeLangTag(v.lang).startsWith('en'));
  const hasTargetLang = voices.some((v) => normalizeLangTag(v.lang) === target);
  const hasLocalVoice = enVoices.some((v) => v.localService);
  const chosen = pickBestVoice(voices, lang);

  return {
    supported: true,
    voiceCount: enVoices.length,
    hasTargetLang,
    hasLocalVoice,
    selectedName: chosen?.name ?? '',
  };
}

export function subscribeVoicesChanged(listener: () => void): () => void {
  ensureVoicesListener();
  voiceListeners.add(listener);
  return () => {
    voiceListeners.delete(listener);
  };
}

/**
 * Speak text synchronously using the device's built-in offline Web Speech API TTS.
 */
export function speakWord(
  text: string,
  lang: 'en-US' | 'en-GB' = 'en-US',
  rate: number = 1.0
): boolean {
  if (!isSpeechSupported() || !text.trim()) return false;

  try {
    const synth = window.speechSynthesis;
    synth.cancel();

    const utterance = new SpeechSynthesisUtterance(text.trim());
    utterance.lang = lang;
    utterance.rate = Math.max(0.6, Math.min(1.5, rate));

    const voices = getAvailableVoices();
    if (voices.length > 0) {
      const chosen = pickBestVoice(voices, lang);
      if (chosen) utterance.voice = chosen;
    }

    synth.speak(utterance);
    return true;
  } catch {
    return false;
  }
}
