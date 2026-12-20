import { registerSW } from 'virtual:pwa-register';

export interface SwStatus {
  needRefresh: boolean;
  offlineReady: boolean;
}

type SwListener = (status: SwStatus) => void;

let currentStatus: SwStatus = {
  needRefresh: false,
  offlineReady: false,
};

let updateSwFn: ((reloadPage?: boolean) => Promise<void>) | null = null;
const listeners = new Set<SwListener>();
let initialized = false;

function notify() {
  listeners.forEach((cb) => cb({ ...currentStatus }));
}

function isAuthCallbackPath(): boolean {
  if (typeof window === 'undefined') return false;
  const pathname = window.location.pathname;
  return pathname === '/auth/callback' || pathname.startsWith('/auth/callback/');
}

export function initServiceWorker(): void {
  if (initialized || typeof window === 'undefined' || !('serviceWorker' in navigator)) {
    return;
  }
  initialized = true;

  updateSwFn = registerSW({
    immediate: true,
    onNeedReload() {
      // Never interrupt an active OAuth/OIDC callback exchange mid-flight;
      // defer to the reload banner once the user finishes signing in.
      if (isAuthCallbackPath()) {
        currentStatus = { ...currentStatus, needRefresh: true };
        notify();
        return;
      }
      window.location.reload();
    },
    onNeedRefresh() {
      currentStatus = { ...currentStatus, needRefresh: true };
      notify();
    },
    onOfflineReady() {
      currentStatus = { ...currentStatus, offlineReady: true };
      notify();
    },
    onRegisteredSW(_swUrl, registration) {
      if (!registration) return;
      // Check for updates periodically & whenever standalone iOS PWA returns to foreground
      const checkUpdate = () => {
        registration.update().catch(() => {});
      };
      window.addEventListener('focus', checkUpdate);
      document.addEventListener('visibilitychange', () => {
        if (!document.hidden) checkUpdate();
      });
    },
  });
}

export function subscribeSwStatus(listener: SwListener): () => void {
  listeners.add(listener);
  listener({ ...currentStatus });
  return () => {
    listeners.delete(listener);
  };
}

export async function applyServiceWorkerUpdate(): Promise<void> {
  if (updateSwFn) {
    await updateSwFn(true);
  }
  if (typeof window !== 'undefined') {
    window.location.reload();
  }
}

export function dismissServiceWorkerUpdate(): void {
  currentStatus = { ...currentStatus, needRefresh: false };
  notify();
}
