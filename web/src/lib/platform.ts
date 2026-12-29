import { isInstallBannerDismissed, setInstallBannerDismissed } from './storage';

export interface PlatformInfo {
  isIOS: boolean;
  isIPad: boolean;
  isIPhone: boolean;
  isAndroid: boolean;
  isSafari: boolean;
  isStandalone: boolean;
  isMobileOrTablet: boolean;
}

export interface PlatformDetectionInput {
  userAgent: string;
  platform: string;
  maxTouchPoints: number;
  standaloneNavigator?: boolean;
  standaloneMedia?: boolean;
}

export interface PwaInstallEligibilityInput {
  platform: Pick<PlatformInfo, 'isIOS' | 'isSafari' | 'isStandalone'>;
  hasNativePrompt: boolean;
  dismissed: boolean;
  installedDuringSession?: boolean;
}

export interface PwaInstallStatus {
  isStandalone: boolean;
  isIOS: boolean;
  isIOSSafari: boolean;
  hasNativePrompt: boolean;
  dismissed: boolean;
  canInstall: boolean;
  shouldShowBanner: boolean;
}

/**
 * Pure platform detector (testable in Node/Vitest without browser globals).
 * Accurately handles iPadOS 13+ desktop Safari UA (`MacIntel` + `maxTouchPoints > 1`).
 */
export function detectPlatform(input: PlatformDetectionInput): PlatformInfo {
  const ua = input.userAgent || '';
  const plat = input.platform || '';
  const touchPoints = input.maxTouchPoints || 0;

  const isIPhone = /iPhone|iPod/i.test(ua);
  const isLegacyIPad = /iPad/i.test(ua);
  const isModernIPad =
    (plat === 'MacIntel' || /Macintosh/i.test(ua)) && touchPoints > 1;
  const isIPad = isLegacyIPad || isModernIPad;
  const isIOS = isIPhone || isIPad;
  const isAndroid = /Android/i.test(ua);

  // Safari on iOS/iPadOS/macOS excludes Chrome (CriOS), Firefox (FxiOS), Edge (EdgiOS),
  // Opera (OPiOS), DuckDuckGo, and social in-app WebViews (FBAN/FBAV/Instagram/Line)
  const isOtherBrowserOnApple =
    /CriOS|FxiOS|EdgiOS|OPiOS|DuckDuckGo|FBAN|FBAV|Instagram|Line\/|Edg\/|Chrome\/|Chromium\/|Firefox\//i.test(
      ua
    );
  const isSafari = /Safari/i.test(ua) && !isOtherBrowserOnApple;

  const isStandalone = Boolean(input.standaloneNavigator || input.standaloneMedia);
  const isMobileOrTablet = isIOS || isAndroid || touchPoints > 1;

  return {
    isIOS,
    isIPad,
    isIPhone,
    isAndroid,
    isSafari,
    isStandalone,
    isMobileOrTablet,
  };
}

/**
 * Pure PWA install prompt eligibility resolver (Cabin-style logic, testable without browser globals).
 */
export function resolvePwaInstallEligibility(input: PwaInstallEligibilityInput): PwaInstallStatus {
  const isStandalone = Boolean(input.platform.isStandalone || input.installedDuringSession);
  const isIOS = Boolean(input.platform.isIOS);
  const isIOSSafari = isIOS && Boolean(input.platform.isSafari);
  const hasNativePrompt = Boolean(input.hasNativePrompt);
  const dismissed = Boolean(input.dismissed);
  const canInstall = !isStandalone && (hasNativePrompt || isIOS);
  const shouldShowBanner = canInstall && !dismissed;

  return {
    isStandalone,
    isIOS,
    isIOSSafari,
    hasNativePrompt,
    dismissed,
    canInstall,
    shouldShowBanner,
  };
}

export function getPlatformInfo(): PlatformInfo {
  if (typeof window === 'undefined' || typeof navigator === 'undefined') {
    return {
      isIOS: false,
      isIPad: false,
      isIPhone: false,
      isAndroid: false,
      isSafari: false,
      isStandalone: false,
      isMobileOrTablet: false,
    };
  }

  const standaloneMedia =
    typeof window.matchMedia === 'function' &&
    window.matchMedia('(display-mode: standalone)').matches;

  return detectPlatform({
    userAgent: navigator.userAgent,
    platform: navigator.platform || '',
    maxTouchPoints: navigator.maxTouchPoints || 0,
    standaloneNavigator: navigator.standalone === true,
    standaloneMedia,
  });
}

// Chromium `beforeinstallprompt` event store + reactive Cabin-style PWA status
export interface BeforeInstallPromptEvent extends Event {
  readonly platforms: string[];
  readonly userChoice: Promise<{ outcome: 'accepted' | 'dismissed'; platform: string }>;
  prompt(): Promise<void>;
}

let deferredPrompt: BeforeInstallPromptEvent | null = null;
let installedDuringSession = false;
let installListenerInitialized = false;
const promptListeners = new Set<(available: boolean) => void>();
const statusListeners = new Set<(status: PwaInstallStatus) => void>();
const appInstalledListeners = new Set<() => void>();

function syncEarlyDeferredPrompt(): void {
  if (typeof window === 'undefined') return;
  const early = window.__pwaDeferredPrompt as BeforeInstallPromptEvent | null | undefined;
  if (early && deferredPrompt !== early) {
    deferredPrompt = early;
  }
}

export function getPwaInstallStatus(): PwaInstallStatus {
  syncEarlyDeferredPrompt();
  return resolvePwaInstallEligibility({
    platform: getPlatformInfo(),
    hasNativePrompt: deferredPrompt !== null,
    dismissed: isInstallBannerDismissed(),
    installedDuringSession,
  });
}

function notifyPwaInstallListeners(): void {
  const available = deferredPrompt !== null;
  promptListeners.forEach((cb) => cb(available));
  const status = getPwaInstallStatus();
  statusListeners.forEach((cb) => cb(status));
}

export function initInstallPromptListener(): void {
  if (typeof window === 'undefined') return;
  syncEarlyDeferredPrompt();
  if (installListenerInitialized) {
    notifyPwaInstallListeners();
    return;
  }
  installListenerInitialized = true;

  window.addEventListener('pwa:prompt-ready', () => {
    syncEarlyDeferredPrompt();
    notifyPwaInstallListeners();
  });

  window.addEventListener('beforeinstallprompt', (event) => {
    event.preventDefault();
    const promptEvt = event as BeforeInstallPromptEvent;
    if (deferredPrompt !== promptEvt) {
      deferredPrompt = promptEvt;
      window.__pwaDeferredPrompt = promptEvt;
      notifyPwaInstallListeners();
    }
  });

  window.addEventListener('appinstalled', () => {
    deferredPrompt = null;
    window.__pwaDeferredPrompt = null;
    installedDuringSession = true;
    setInstallBannerDismissed(true);
    notifyPwaInstallListeners();
    appInstalledListeners.forEach((cb) => cb());
  });

  if (typeof window.matchMedia === 'function') {
    const mq = window.matchMedia('(display-mode: standalone)');
    const onMqChange = () => notifyPwaInstallListeners();
    if (typeof mq.addEventListener === 'function') {
      mq.addEventListener('change', onMqChange);
    } else if (typeof mq.addListener === 'function') {
      mq.addListener(onMqChange);
    }
  }

  notifyPwaInstallListeners();
}

export function hasNativeInstallPrompt(): boolean {
  syncEarlyDeferredPrompt();
  return deferredPrompt !== null;
}

export function subscribeNativeInstallPrompt(cb: (available: boolean) => void): () => void {
  syncEarlyDeferredPrompt();
  promptListeners.add(cb);
  cb(deferredPrompt !== null);
  return () => {
    promptListeners.delete(cb);
  };
}

export function subscribePwaInstallStatus(cb: (status: PwaInstallStatus) => void): () => void {
  statusListeners.add(cb);
  cb(getPwaInstallStatus());
  return () => {
    statusListeners.delete(cb);
  };
}

export function subscribeAppInstalled(cb: () => void): () => void {
  appInstalledListeners.add(cb);
  return () => {
    appInstalledListeners.delete(cb);
  };
}

export function dismissInstallPromptBanner(): void {
  setInstallBannerDismissed(true);
  notifyPwaInstallListeners();
}

export async function triggerNativeInstallPrompt(): Promise<
  'accepted' | 'dismissed' | 'unavailable' | 'error'
> {
  syncEarlyDeferredPrompt();
  if (!deferredPrompt) return 'unavailable';
  const evt = deferredPrompt;
  deferredPrompt = null;
  if (typeof window !== 'undefined') {
    window.__pwaDeferredPrompt = null;
  }
  try {
    await evt.prompt();
    const { outcome } = await evt.userChoice;
    if (outcome === 'accepted') {
      setInstallBannerDismissed(true);
    }
    return outcome;
  } catch {
    return 'error';
  } finally {
    notifyPwaInstallListeners();
  }
}

export async function copyToClipboard(text: string): Promise<boolean> {
  if (typeof navigator !== 'undefined' && navigator.clipboard?.writeText) {
    try {
      await navigator.clipboard.writeText(text);
      return true;
    } catch {
      // Fall through to execCommand fallback
    }
  }
  if (typeof document === 'undefined') return false;
  try {
    const textarea = document.createElement('textarea');
    textarea.value = text;
    textarea.setAttribute('readonly', '');
    textarea.style.position = 'fixed';
    textarea.style.opacity = '0';
    document.body.appendChild(textarea);
    textarea.select();
    const ok = document.execCommand('copy');
    document.body.removeChild(textarea);
    return ok;
  } catch {
    return false;
  }
}

export async function shareOrCopy(payload: {
  title: string;
  text: string;
  url?: string;
}): Promise<'shared' | 'copied' | 'failed'> {
  if (typeof navigator !== 'undefined' && typeof navigator.share === 'function') {
    try {
      await navigator.share(payload);
      return 'shared';
    } catch (err) {
      if (err instanceof DOMException && err.name === 'AbortError') {
        return 'shared';
      }
      // Fallback to clipboard
    }
  }
  const fallbackText = payload.url
    ? `${payload.text}\n${payload.url}`
    : payload.text;
  const copied = await copyToClipboard(fallbackText);
  return copied ? 'copied' : 'failed';
}
