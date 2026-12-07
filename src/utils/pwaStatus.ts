import { registerSW } from 'virtual:pwa-register';

export type PwaOfflineStatus = 'checking' | 'ready' | 'unsupported';

interface BeforeInstallPromptEvent extends Event {
  prompt: () => Promise<void>;
  userChoice: Promise<{ outcome: 'accepted' | 'dismissed'; platform: string }>;
}

type StatusListener = (status: PwaOfflineStatus) => void;
type UpdateListener = (needRefresh: boolean) => void;
type InstallListener = (canInstall: boolean) => void;

let currentStatus: PwaOfflineStatus = 'checking';
let needRefresh = false;
let deferredPrompt: BeforeInstallPromptEvent | null = null;

const listeners = new Set<StatusListener>();
const updateListeners = new Set<UpdateListener>();
const installListeners = new Set<InstallListener>();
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

function notifyInstallListeners() {
  const canInstall = deferredPrompt !== null;
  for (const fn of installListeners) {
    fn(canInstall);
  }
}

export function initPwaRegistration(): void {
  if (initialized) return;
  initialized = true;

  if (typeof window !== 'undefined') {
    window.addEventListener('beforeinstallprompt', (e) => {
      e.preventDefault();
      deferredPrompt = e as BeforeInstallPromptEvent;
      notifyInstallListeners();
    });

    window.addEventListener('appinstalled', () => {
      deferredPrompt = null;
      notifyInstallListeners();
    });
  }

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

export function subscribeInstallPrompt(listener: InstallListener): () => void {
  installListeners.add(listener);
  listener(deferredPrompt !== null);
  return () => {
    installListeners.delete(listener);
  };
}

export async function triggerInstallPrompt(): Promise<'accepted' | 'dismissed' | 'unavailable'> {
  if (!deferredPrompt) return 'unavailable';
  try {
    await deferredPrompt.prompt();
    const { outcome } = await deferredPrompt.userChoice;
    deferredPrompt = null;
    notifyInstallListeners();
    return outcome;
  } catch {
    return 'unavailable';
  }
}

export function applyPwaUpdate(): void {
  if (updateSwFn) {
    void updateSwFn(true);
  }
}
