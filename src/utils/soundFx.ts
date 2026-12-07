export type SoundFxType = 'flip' | 'good' | 'again' | 'fuzzy' | 'celebrate';

let audioCtx: AudioContext | null = null;

function getAudioContext(): AudioContext | null {
  if (typeof window === 'undefined') return null;
  const Ctor =
    window.AudioContext ||
    (window as unknown as { webkitAudioContext?: typeof AudioContext }).webkitAudioContext;
  if (!Ctor) return null;
  if (!audioCtx) {
    try {
      audioCtx = new Ctor();
    } catch {
      return null;
    }
  }
  if (audioCtx.state === 'suspended') {
    void audioCtx.resume().catch(() => {});
  }
  return audioCtx;
}

function playTone(
  ctx: AudioContext,
  freq: number,
  startOffsetSec: number,
  durationSec: number,
  gainPeak: number,
  type: OscillatorType = 'sine'
) {
  const now = ctx.currentTime + startOffsetSec;
  const osc = ctx.createOscillator();
  const gain = ctx.createGain();
  osc.type = type;
  osc.frequency.setValueAtTime(freq, now);

  gain.gain.setValueAtTime(0.0001, now);
  gain.gain.exponentialRampToValueAtTime(gainPeak, now + 0.012);
  gain.gain.exponentialRampToValueAtTime(0.0001, now + durationSec);

  osc.connect(gain);
  gain.connect(ctx.destination);
  osc.start(now);
  osc.stop(now + durationSec + 0.02);
}

/**
 * Synthesize subtle offline Web Audio feedback chimes with zero external audio files.
 */
export function playSoundFx(kind: SoundFxType, enabled: boolean = true): void {
  if (!enabled) return;
  const ctx = getAudioContext();
  if (!ctx) return;

  try {
    if (kind === 'flip') {
      playTone(ctx, 520, 0, 0.055, 0.045, 'triangle');
    } else if (kind === 'good') {
      playTone(ctx, 587.33, 0, 0.09, 0.065, 'sine'); // D5
      playTone(ctx, 880, 0.065, 0.14, 0.075, 'sine'); // A5
    } else if (kind === 'fuzzy') {
      playTone(ctx, 440, 0, 0.09, 0.05, 'triangle');
      playTone(ctx, 415.3, 0.07, 0.1, 0.04, 'triangle');
    } else if (kind === 'again') {
      playTone(ctx, 311.13, 0, 0.11, 0.06, 'triangle');
      playTone(ctx, 246.94, 0.08, 0.14, 0.055, 'triangle');
    } else if (kind === 'celebrate') {
      playTone(ctx, 523.25, 0, 0.14, 0.07, 'sine'); // C5
      playTone(ctx, 659.25, 0.09, 0.14, 0.07, 'sine'); // E5
      playTone(ctx, 783.99, 0.18, 0.16, 0.075, 'sine'); // G5
      playTone(ctx, 1046.5, 0.27, 0.28, 0.085, 'sine'); // C6
    }
  } catch {
    // Ignore audio context errors on restricted browsers
  }
}
