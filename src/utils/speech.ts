export function isSpeechSupported(): boolean {
  return typeof window !== 'undefined' && 'speechSynthesis' in window;
}

/**
 * Speak text using the device's built-in offline Web Speech API TTS.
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

    const voices = synth.getVoices();
    if (voices.length > 0) {
      const exactLocal = voices.find((v) => v.lang === lang && v.localService);
      const exactAny = voices.find((v) => v.lang === lang);
      const prefixLocal = voices.find((v) => v.lang.startsWith('en') && v.localService);
      const prefixAny = voices.find((v) => v.lang.startsWith('en'));
      const chosen = exactLocal ?? exactAny ?? prefixLocal ?? prefixAny;
      if (chosen) utterance.voice = chosen;
    }

    synth.speak(utterance);
    return true;
  } catch {
    return false;
  }
}
