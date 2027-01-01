/**
 * Offline Web Audio Bluetooth A2DP Keep-Alive Engine.
 *
 * Bluetooth earbuds/headphones enter low-power sleep after 1–3 seconds of silence,
 * clipping the first 250–600ms of short TTS utterances (swallowing entire words).
 *
 * Playing an imperceptible sub-threshold dither carrier (-92 dBFS, amplitude 2.5e-5)
 * keeps the OS audio pipeline & Bluetooth A2DP transport awake during active study,
 * and auto-pauses when the tab goes hidden or after 90s of inactivity to save battery.
 */

const IDLE_TIMEOUT_MS = 90_000;
const WARMUP_READY_MS = 380;

let ctx: AudioContext | null = null;
let sourceNode: AudioBufferSourceNode | null = null;
let gainNode: GainNode | null = null;
let isRunning = false;
let startedAt = 0;
let idleTimer: number | null = null;
let visibilityBound = false;

function getAudioContextCtor(): typeof AudioContext | null {
  if (typeof window === 'undefined') return null;
  return (
    window.AudioContext ||
    (window as unknown as { webkitAudioContext?: typeof AudioContext }).webkitAudioContext ||
    null
  );
}

function bindVisibilityAutoPause() {
  if (visibilityBound || typeof document === 'undefined') return;
  visibilityBound = true;
  document.addEventListener('visibilitychange', () => {
    if (document.visibilityState === 'hidden') {
      stopAudioKeepAlive();
    }
  });
}

function resetIdleTimer() {
  if (typeof window === 'undefined') return;
  if (idleTimer !== null) {
    window.clearTimeout(idleTimer);
  }
  idleTimer = window.setTimeout(() => {
    stopAudioKeepAlive();
  }, IDLE_TIMEOUT_MS);
}

/**
 * Start (or refresh) the inaudible Bluetooth keep-alive carrier.
 * Safe to call synchronously inside any user click/touch/keydown gesture.
 * Returns whether the pipeline was ALREADY warm before this call.
 */
export function ensureAudioKeepAlive(enabled: boolean = true): boolean {
  if (!enabled) {
    stopAudioKeepAlive();
    return true;
  }

  bindVisibilityAutoPause();
  resetIdleTimer();

  const wasWarm =
    isRunning &&
    ctx !== null &&
    ctx.state === 'running' &&
    Date.now() - startedAt >= WARMUP_READY_MS;

  const Ctor = getAudioContextCtor();
  if (!Ctor) return true;

  try {
    if (!ctx || ctx.state === 'closed') {
      ctx = new Ctor();
      sourceNode = null;
      gainNode = null;
      isRunning = false;
    }

    if (ctx.state === 'suspended') {
      void ctx.resume().catch(() => {});
    }

    if (!isRunning || !sourceNode) {
      const sampleRate = ctx.sampleRate || 44100;
      const length = sampleRate * 2; // 2-second loop
      const buffer = ctx.createBuffer(1, length, sampleRate);
      const channel = buffer.getChannelData(0);

      // Imperceptible -92 dBFS sub-threshold dither so OS mixers don't optimize away all-zero PCM
      for (let i = 0; i < length; i++) {
        channel[i] = (Math.random() * 2 - 1) * 0.000025;
      }

      const src = ctx.createBufferSource();
      src.buffer = buffer;
      src.loop = true;

      const gain = ctx.createGain();
      gain.gain.value = 1.0;

      src.connect(gain);
      gain.connect(ctx.destination);
      src.start(0);

      sourceNode = src;
      gainNode = gain;
      isRunning = true;
      startedAt = Date.now();
    }
  } catch {
    // Gracefully ignore restricted audio context environments
    return true;
  }

  return wasWarm;
}

/**
 * Stop the Bluetooth keep-alive carrier and suspend AudioContext to conserve battery.
 */
export function stopAudioKeepAlive(): void {
  if (idleTimer !== null && typeof window !== 'undefined') {
    window.clearTimeout(idleTimer);
    idleTimer = null;
  }
  if (sourceNode) {
    try {
      sourceNode.stop();
      sourceNode.disconnect();
    } catch {
      // Ignore already-stopped node errors
    }
    sourceNode = null;
  }
  if (gainNode) {
    try {
      gainNode.disconnect();
    } catch {
      // Ignore
    }
    gainNode = null;
  }
  isRunning = false;
  startedAt = 0;
  if (ctx && ctx.state === 'running') {
    void ctx.suspend().catch(() => {});
  }
}

export function isAudioKeepAliveWarm(): boolean {
  return (
    isRunning &&
    ctx !== null &&
    ctx.state === 'running' &&
    Date.now() - startedAt >= WARMUP_READY_MS
  );
}
