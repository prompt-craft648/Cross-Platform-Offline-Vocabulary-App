/**
 * Trigger subtle tactile feedback on supported mobile devices without ever throwing.
 */
export function triggerHaptic(type: 'light' | 'success' | 'warning' = 'light'): void {
  if (typeof navigator === 'undefined' || typeof navigator.vibrate !== 'function') {
    return;
  }
  try {
    if (type === 'light') {
      navigator.vibrate(8);
    } else if (type === 'success') {
      navigator.vibrate([10, 30, 14]);
    } else {
      navigator.vibrate([16, 24, 16]);
    }
  } catch {
    // Ignore unsupported or blocked vibration calls
  }
}
