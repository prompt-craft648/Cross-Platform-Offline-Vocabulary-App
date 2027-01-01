import { ensureAudioKeepAlive, stopAudioKeepAlive } from './audioKeepAlive';

let cachedVoices: SpeechSynthesisVoice[] = [];
let voicesInitialized = false;
const voiceListeners = new Set<() => void>();

export interface SpeechRuntimeConfig {
  voiceURI: string;
  bluetoothKeepAlive: boolean;
  bluetoothPreRollMs: number;
}

let runtimeConfig: SpeechRuntimeConfig = {
  voiceURI: '',
  bluetoothKeepAlive: true,
  bluetoothPreRollMs: 350,
};

let pendingSpeakTimer: number | null = null;
let fallbackWatchdogTimer: number | null = null;
let speakGeneration = 0;

/**
 * Sync user speech & Bluetooth settings into the global speech module
 * so every speakWord() call across the entire app benefits automatically.
 */
export function configureSpeechRuntime(patch: Partial<SpeechRuntimeConfig>): void {
  runtimeConfig = { ...runtimeConfig, ...patch };
  if (!runtimeConfig.bluetoothKeepAlive) {
    stopAudioKeepAlive();
  }
}

export function isSpeechSupported(): boolean {
  return typeof window !== 'undefined' && 'speechSynthesis' in window;
}

function normalizeLangTag(lang: string): string {
  return lang.replace('_', '-').toLowerCase();
}

function isOnline(): boolean {
  if (typeof navigator === 'undefined') return true;
  return navigator.onLine !== false;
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

const NOVELTY_OR_ROBOTIC_PATTERNS = [
  /\balbert\b/i,
  /\bbad news\b/i,
  /\bbahh\b/i,
  /\bbells\b/i,
  /\bboing\b/i,
  /\bbubbles\b/i,
  /\bcellos\b/i,
  /\bfred\b/i,
  /\bgood news\b/i,
  /\bjester\b/i,
  /\bjunior\b/i,
  /\bkathy\b/i,
  /\borgan\b/i,
  /\bralph\b/i,
  /\bsuperstar\b/i,
  /\btrinoids\b/i,
  /\bwhisper\b/i,
  /\bwobble\b/i,
  /\bzarvox\b/i,
  /\bespeak\b/i,
  /\bfestival\b/i,
];

const PREMIUM_VOICE_PATTERNS = [
  /\bnatural\b/i,
  /\bneural\b/i,
  /\bpremium\b/i,
  /\benhanced\b/i,
  /\bsiri\b/i,
  /\bwavenet\b/i,
];

const CLEAR_HUMAN_NAME_PATTERNS = [
  /\baria\b/i,
  /\bjenny\b/i,
  /\bguy\b/i,
  /\bsonia\b/i,
  /\blibby\b/i,
  /\bryan\b/i,
  /\bava\b/i,
  /\bzoe\b/i,
  /\bemma\b/i,
  /\bandrew\b/i,
  /\bbrian\b/i,
  /\bsteffan\b/i,
  /\bmichelle\b/i,
  /\bchristopher\b/i,
  /\bserena\b/i,
  /\bsamantha\b/i,
  /\bdaniel\b/i,
  /\bkaren\b/i,
  /\bmoira\b/i,
  /\balex\b/i,
];

export type VoiceLike = Pick<
  SpeechSynthesisVoice,
  'name' | 'lang' | 'localService' | 'voiceURI'
>;

export type VoiceQualityTier = 'natural' | 'clear' | 'standard' | 'robotic';

/**
 * Score an English voice by real-world acoustic clarity & naturalness,
 * instead of blindly grabbing the first localService robotic SAPI voice.
 */
export function scoreEnglishVoice(
  voice: VoiceLike,
  targetLang: 'en-US' | 'en-GB',
  preferOfflineOnly: boolean = false
): { score: number; tier: VoiceQualityTier } {
  const lang = normalizeLangTag(voice.lang);
  const target = normalizeLangTag(targetLang);
  const name = voice.name || '';

  if (!lang.startsWith('en')) {
    return { score: -1000, tier: 'robotic' };
  }

  let score = 0;

  // Language/accent match
  if (lang === target) {
    score += 45;
  } else if (lang === 'en-us' || lang === 'en-gb') {
    score += 20;
  } else {
    score += 10;
  }

  // Strongly penalize novelty / robotic voices (macOS Fred/Albert/Zarvox, Linux eSpeak)
  if (NOVELTY_OR_ROBOTIC_PATTERNS.some((re) => re.test(name))) {
    return { score: score - 220, tier: 'robotic' };
  }

  // Offline handling: if device is offline, remote cloud voices cannot play
  if (preferOfflineOnly && !voice.localService) {
    score -= 180;
  }

  let tier: VoiceQualityTier = 'standard';

  // Top tier: Neural / Natural / Enhanced / Premium / Siri voices
  if (PREMIUM_VOICE_PATTERNS.some((re) => re.test(name))) {
    score += 110;
    tier = 'natural';
  } else if (/google\s+(us|uk)\s+english/i.test(name)) {
    score += 85;
    tier = 'natural';
  } else if (/google/i.test(name)) {
    score += 62;
    tier = 'clear';
  }

  // Bonus for known clear human voice names
  if (CLEAR_HUMAN_NAME_PATTERNS.some((re) => re.test(name))) {
    score += 32;
    if (tier === 'standard') tier = 'clear';
  }

  // Windows legacy SAPI voices: Zira / Mark / Hazel / George are noticeably clearer than David
  if (/microsoft\s+(zira|mark|hazel|george|susan)/i.test(name)) {
    score += 24;
    if (tier === 'standard') tier = 'clear';
  } else if (/microsoft\s+david/i.test(name)) {
    score -= 18;
  }

  // Penalize low-bitrate compact voices if enhanced/normal exist
  if (/\bcompact\b/i.test(name)) {
    score -= 22;
  }

  // Small tie-breaker bonus for local offline voices of equivalent quality
  if (voice.localService) {
    score += 8;
  }

  return { score, tier };
}

export interface RankedVoiceOption {
  voiceURI: string;
  name: string;
  lang: string;
  localService: boolean;
  tier: VoiceQualityTier;
  score: number;
}

/**
 * Return all available English voices sorted from most natural/clear to least.
 */
export function listRankedEnglishVoices(
  lang: 'en-US' | 'en-GB',
  voicesOverride?: VoiceLike[]
): RankedVoiceOption[] {
  const voices = voicesOverride ?? getAvailableVoices();
  const offline = !isOnline();
  return voices
    .filter((v) => normalizeLangTag(v.lang).startsWith('en'))
    .map((v) => {
      const { score, tier } = scoreEnglishVoice(v, lang, offline);
      return {
        voiceURI: v.voiceURI,
        name: v.name,
        lang: v.lang,
        localService: v.localService,
        tier,
        score,
      };
    })
    .sort((a, b) => b.score - a.score || a.name.localeCompare(b.name));
}

export function pickBestVoice<T extends VoiceLike>(
  voices: T[],
  lang: 'en-US' | 'en-GB',
  options?: { preferredVoiceURI?: string; localOnly?: boolean }
): T | undefined {
  if (voices.length === 0) return undefined;
  const localOnly = Boolean(options?.localOnly) || !isOnline();

  if (options?.preferredVoiceURI) {
    const manual = voices.find((v) => v.voiceURI === options.preferredVoiceURI);
    if (manual && (!localOnly || manual.localService)) {
      return manual;
    }
  }

  let best: T | undefined;
  let bestScore = -Infinity;

  for (const v of voices) {
    if (!normalizeLangTag(v.lang).startsWith('en')) continue;
    if (localOnly && !v.localService) continue;
    const { score } = scoreEnglishVoice(v, lang, localOnly);
    if (score > bestScore) {
      bestScore = score;
      best = v;
    }
  }

  if (best) return best;
  // Last-resort fallback if localOnly had no local English voices
  return voices.find((v) => normalizeLangTag(v.lang).startsWith('en'));
}

export interface SpeechVoiceStatus {
  supported: boolean;
  voiceCount: number;
  hasTargetLang: boolean;
  hasLocalVoice: boolean;
  hasNaturalVoice: boolean;
  selectedName: string;
  selectedTier: VoiceQualityTier;
  selectedIsLocal: boolean;
}

export function getSpeechVoiceStatus(
  lang: 'en-US' | 'en-GB',
  preferredVoiceURI: string = runtimeConfig.voiceURI
): SpeechVoiceStatus {
  if (!isSpeechSupported()) {
    return {
      supported: false,
      voiceCount: 0,
      hasTargetLang: false,
      hasLocalVoice: false,
      hasNaturalVoice: false,
      selectedName: '',
      selectedTier: 'standard',
      selectedIsLocal: false,
    };
  }
  const voices = getAvailableVoices();
  const target = normalizeLangTag(lang);
  const enVoices = voices.filter((v) => normalizeLangTag(v.lang).startsWith('en'));
  const hasTargetLang = voices.some((v) => normalizeLangTag(v.lang) === target);
  const hasLocalVoice = enVoices.some((v) => v.localService);
  const ranked = listRankedEnglishVoices(lang, voices);
  const hasNaturalVoice = ranked.some((v) => v.tier === 'natural');
  const chosen = pickBestVoice(voices, lang, { preferredVoiceURI });
  const chosenMeta = chosen
    ? scoreEnglishVoice(chosen, lang, !isOnline())
    : { tier: 'standard' as VoiceQualityTier };

  return {
    supported: true,
    voiceCount: enVoices.length,
    hasTargetLang,
    hasLocalVoice,
    hasNaturalVoice,
    selectedName: chosen?.name ?? '',
    selectedTier: chosenMeta.tier,
    selectedIsLocal: chosen?.localService ?? false,
  };
}

export function subscribeVoicesChanged(listener: () => void): () => void {
  ensureVoicesListener();
  voiceListeners.add(listener);
  return () => {
    voiceListeners.delete(listener);
  };
}

function clearTimers() {
  if (pendingSpeakTimer !== null) {
    window.clearTimeout(pendingSpeakTimer);
    pendingSpeakTimer = null;
  }
  if (fallbackWatchdogTimer !== null) {
    window.clearTimeout(fallbackWatchdogTimer);
    fallbackWatchdogTimer = null;
  }
}

export function stopSpeaking(): void {
  speakGeneration++;
  clearTimers();
  if (!isSpeechSupported()) return;
  try {
    const synth = window.speechSynthesis;
    if (synth.speaking || synth.pending) {
      synth.cancel();
    }
  } catch {
    // Ignore
  }
}

function pickChineseVoice(voices: SpeechSynthesisVoice[]): SpeechSynthesisVoice | undefined {
  const localOnly = !isOnline();
  const zhVoices = voices.filter((v) => normalizeLangTag(v.lang).startsWith('zh'));
  if (zhVoices.length === 0) return undefined;

  let best: SpeechSynthesisVoice | undefined;
  let bestScore = -Infinity;
  for (const v of zhVoices) {
    if (localOnly && !v.localService) continue;
    let score = 0;
    if (/natural|neural|xiaoxiao|yunxi|xiaoyi|enhanced|premium|tingting/i.test(v.name)) {
      score += 80;
    }
    if (normalizeLangTag(v.lang) === 'zh-cn') score += 30;
    if (v.localService) score += 10;
    if (score > bestScore) {
      bestScore = score;
      best = v;
    }
  }
  return best ?? zhVoices[0];
}

export interface SpeakOptions {
  voiceURI?: string;
  slow?: boolean;
  skipPreRoll?: boolean;
}

/**
 * Speak English text with:
 * - Acoustic quality voice ranking (Natural/Neural/Enhanced over legacy robotic voices)
 * - Automatic offline fallback when a remote voice errors or stalls
 * - Bluetooth A2DP keep-alive + cold-start pre-roll to prevent clipped first words
 * - Chromium synth.cancel() race-condition guard
 */
export function speakWord(
  text: string,
  lang: 'en-US' | 'en-GB' = 'en-US',
  rate: number = 0.95,
  options?: SpeakOptions
): boolean {
  const trimmed = text.trim();
  if (!isSpeechSupported() || !trimmed) return false;

  try {
    const synth = window.speechSynthesis;
    const gen = ++speakGeneration;
    clearTimers();

    // Activate Bluetooth keep-alive synchronously inside the user gesture
    const wasWarm = ensureAudioKeepAlive(runtimeConfig.bluetoothKeepAlive);

    const effectiveRate = options?.slow
      ? Math.max(0.62, Math.min(0.82, rate * 0.72))
      : Math.max(0.6, Math.min(1.5, rate));

    const needsCancel = synth.speaking || synth.pending;
    if (needsCancel) {
      synth.cancel();
    }

    // Unlock iOS Safari speech queue synchronously if we need a pre-roll delay
    const preRollMs =
      !options?.skipPreRoll && runtimeConfig.bluetoothKeepAlive && !wasWarm
        ? Math.max(0, Math.min(700, runtimeConfig.bluetoothPreRollMs))
        : 0;
    const cancelSettleMs = needsCancel ? 55 : 0;
    const delayMs = Math.max(preRollMs, cancelSettleMs);

    if (delayMs > 0) {
      try {
        const unlock = new SpeechSynthesisUtterance('');
        unlock.volume = 0;
        synth.speak(unlock);
      } catch {
        // Ignore unlock errors
      }
    }

    const doSpeak = (forceLocalOnly: boolean) => {
      if (gen !== speakGeneration) return;
      const voices = getAvailableVoices();
      const preferredURI = options?.voiceURI ?? runtimeConfig.voiceURI;
      const chosen = pickBestVoice(voices, lang, {
        preferredVoiceURI: forceLocalOnly ? '' : preferredURI,
        localOnly: forceLocalOnly,
      });

      const utterance = new SpeechSynthesisUtterance(trimmed);
      utterance.lang = chosen?.lang || lang;
      utterance.rate = effectiveRate;
      if (chosen) {
        utterance.voice = chosen;
      }

      // If a non-local voice stalls or errors (e.g. offline/captive WiFi), fall back to best local voice
      if (chosen && !chosen.localService && !forceLocalOnly) {
        let started = false;
        const triggerFallback = () => {
          if (started || gen !== speakGeneration) return;
          started = true;
          clearTimers();
          try {
            synth.cancel();
          } catch {
            // Ignore
          }
          window.setTimeout(() => doSpeak(true), 45);
        };

        utterance.onstart = () => {
          started = true;
          if (fallbackWatchdogTimer !== null) {
            window.clearTimeout(fallbackWatchdogTimer);
            fallbackWatchdogTimer = null;
          }
        };
        utterance.onerror = triggerFallback;
        fallbackWatchdogTimer = window.setTimeout(triggerFallback, 950);
      }

      synth.speak(utterance);
    };

    if (delayMs > 0) {
      pendingSpeakTimer = window.setTimeout(() => {
        pendingSpeakTimer = null;
        doSpeak(false);
      }, delayMs);
    } else {
      doSpeak(false);
    }

    return true;
  } catch {
    return false;
  }
}

/**
 * Speak Chinese meaning text using built-in offline Web Speech API.
 */
export function speakChinese(text: string, rate: number = 1.0): boolean {
  const trimmed = text.trim();
  if (!isSpeechSupported() || !trimmed) return false;
  try {
    ensureAudioKeepAlive(runtimeConfig.bluetoothKeepAlive);
    const synth = window.speechSynthesis;
    if (synth.speaking || synth.pending) {
      synth.cancel();
    }
    const utterance = new SpeechSynthesisUtterance(trimmed);
    utterance.lang = 'zh-CN';
    utterance.rate = Math.max(0.7, Math.min(1.5, rate));
    const voices = getAvailableVoices();
    const chosen = pickChineseVoice(voices);
    if (chosen) utterance.voice = chosen;
    synth.speak(utterance);
    return true;
  } catch {
    return false;
  }
}

/**
 * Promise-based speech helper for sequential Walkman audio playback,
 * with Bluetooth keep-alive warmup, offline fallback, and safety timeout.
 */
export function speakUtteranceAsync(
  text: string,
  lang: 'en-US' | 'en-GB' | 'zh-CN',
  rate: number = 0.95,
  signal?: AbortSignal
): Promise<void> {
  return new Promise((resolve) => {
    const trimmed = text.trim();
    if (signal?.aborted || !isSpeechSupported() || !trimmed) {
      resolve();
      return;
    }

    const wasWarm = ensureAudioKeepAlive(runtimeConfig.bluetoothKeepAlive);
    const preRollMs =
      runtimeConfig.bluetoothKeepAlive && !wasWarm
        ? Math.max(0, Math.min(700, runtimeConfig.bluetoothPreRollMs))
        : 0;

    let settled = false;
    let startTimer: number | null = null;
    let fallbackTimer: number | null = null;
    let safetyTimer: number | null = null;

    const cleanup = () => {
      if (startTimer !== null) window.clearTimeout(startTimer);
      if (fallbackTimer !== null) window.clearTimeout(fallbackTimer);
      if (safetyTimer !== null) window.clearTimeout(safetyTimer);
      signal?.removeEventListener('abort', onAbort);
    };

    const finish = () => {
      if (settled) return;
      settled = true;
      cleanup();
      resolve();
    };

    const onAbort = () => {
      stopSpeaking();
      finish();
    };

    const estimatedMs = Math.max(5000, Math.min(22_000, trimmed.length * 165)) + preRollMs;
    safetyTimer = window.setTimeout(finish, estimatedMs);

    if (signal) {
      signal.addEventListener('abort', onAbort, { once: true });
    }

    const launch = (forceLocalOnly: boolean) => {
      if (settled || signal?.aborted) return;
      try {
        const synth = window.speechSynthesis;
        if (synth.speaking || synth.pending) {
          synth.cancel();
        }
        const voices = getAvailableVoices();
        const chosen =
          lang === 'zh-CN'
            ? pickChineseVoice(voices)
            : pickBestVoice(voices, lang, {
                preferredVoiceURI: forceLocalOnly ? '' : runtimeConfig.voiceURI,
                localOnly: forceLocalOnly,
              });

        const utterance = new SpeechSynthesisUtterance(trimmed);
        utterance.lang = chosen?.lang || lang;
        utterance.rate = Math.max(0.6, Math.min(1.5, rate));
        if (chosen) utterance.voice = chosen;

        let started = false;
        utterance.onstart = () => {
          started = true;
          if (fallbackTimer !== null) {
            window.clearTimeout(fallbackTimer);
            fallbackTimer = null;
          }
        };
        utterance.onend = finish;
        utterance.onerror = () => {
          if (!started && chosen && !chosen.localService && !forceLocalOnly) {
            window.setTimeout(() => launch(true), 45);
          } else {
            finish();
          }
        };

        if (chosen && !chosen.localService && !forceLocalOnly) {
          fallbackTimer = window.setTimeout(() => {
            if (!started && !settled && !signal?.aborted) {
              try {
                synth.cancel();
              } catch {
                // Ignore
              }
              window.setTimeout(() => launch(true), 45);
            }
          }, 950);
        }

        synth.speak(utterance);
      } catch {
        finish();
      }
    };

    if (preRollMs > 0) {
      startTimer = window.setTimeout(() => launch(false), preRollMs);
    } else {
      launch(false);
    }
  });
}
