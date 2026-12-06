import { registerSW } from 'virtual:pwa-register';

export type PwaOfflineStatus = 'checking' | 'ready' | 'unsupported';

type StatusListener = (status: PwaOfflineStatus) => void;
type UpdateListener = (needRefresh: boolean) => void;

let currentStatus: PwaOfflineStatus = 'checking';
let needRefresh = false;
const listeners = new Set<StatusListener>();
const updateListeners = new Set<UpdateListener>();
let initialized = false;
let updateSwFn: ((reloadPage?: boolean) => Promise<void>) | null = null;

function setStatus(next: PwaOfflineStatus) {
  if (currentStatus === next) return;
  currentStatus = next;
  for (const fn of listeners) {
    fn(next);
  }
}

function setNeedRefresh(next: boolean) {
  if (needRefresh === next) return;
  needRefresh = next;
  for (const fn of updateListeners) {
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

  updateSwFn = registerSW({
    immediate: true,
    onNeedRefresh() {
      setNeedRefresh(true);
    },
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

export function subscribePwaUpdate(listener: UpdateListener): () => void {
  updateListeners.add(listener);
  listener(needRefresh);
  return () => {
    updateListeners.delete(listener);
  };
}

export function applyPwaUpdate(): void {
  if (updateSwFn) {
    void updateSwFn(true);
  }
}
