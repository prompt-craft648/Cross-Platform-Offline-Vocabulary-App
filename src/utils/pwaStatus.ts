import { registerSW } from 'virtual:pwa-register';

export type PwaOfflineStatus = 'checking' | 'ready' | 'unsupported';

type StatusListener = (status: PwaOfflineStatus) => void;

let currentStatus: PwaOfflineStatus = 'checking';
const listeners = new Set<StatusListener>();
let initialized = false;

function setStatus(next: PwaOfflineStatus) {
  if (currentStatus === next) return;
  currentStatus = next;
  for (const fn of listeners) {
    fn(next);
  }
}

export function initPwaRegistration(): void {
  if (initialized) return;
  initialized = true;

  if (typeof window === 'undefined' || !('serviceWorker' in navigator)) {
    setStatus('unsupported');
    return;
  }

  // Non-HTTPS non-localhost origins cannot register a Service Worker
  if (!window.isSecureContext) {
    setStatus('unsupported');
    return;
  }

  if (navigator.serviceWorker.controller) {
    setStatus('ready');
  }

  registerSW({
    immediate: true,
    onOfflineReady() {
      setStatus('ready');
    },
    onRegisteredSW(_swUrl, registration) {
      if (registration?.active) {
        setStatus('ready');
      }
    },
    onRegisterError() {
      setStatus('unsupported');
    },
  });
}

export function subscribePwaStatus(listener: StatusListener): () => void {
  listeners.add(listener);
  listener(currentStatus);
  return () => {
    listeners.delete(listener);
  };
}
