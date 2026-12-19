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

  // Safari on iOS/iPadOS/macOS excludes Chrome (CriOS), Firefox (FxiOS), Edge (EdgiOS), Opera (OPiOS), DuckDuckGo
  const isOtherBrowserOnApple = /CriOS|FxiOS|EdgiOS|OPiOS|Edg\/|Chrome\/|Chromium\/|Firefox\//i.test(ua);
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

// Chromium `beforeinstallprompt` event store
export interface BeforeInstallPromptEvent extends Event {
  readonly platforms: string[];
  readonly userChoice: Promise<{ outcome: 'accepted' | 'dismissed'; platform: string }>;
  prompt(): Promise<void>;
}

let deferredPrompt: BeforeInstallPromptEvent | null = null;
const promptListeners = new Set<(available: boolean) => void>();

export function initInstallPromptListener(): void {
  if (typeof window === 'undefined') return;
  window.addEventListener('beforeinstallprompt', (event) => {
    event.preventDefault();
    deferredPrompt = event as BeforeInstallPromptEvent;
    promptListeners.forEach((cb) => cb(true));
  });
  window.addEventListener('appinstalled', () => {
    deferredPrompt = null;
    promptListeners.forEach((cb) => cb(false));
  });
}

export function hasNativeInstallPrompt(): boolean {
  return deferredPrompt !== null;
}

export function subscribeNativeInstallPrompt(cb: (available: boolean) => void): () => void {
  promptListeners.add(cb);
  cb(deferredPrompt !== null);
  return () => {
    promptListeners.delete(cb);
  };
}

export async function triggerNativeInstallPrompt(): Promise<'accepted' | 'dismissed' | 'unavailable'> {
  if (!deferredPrompt) return 'unavailable';
  const evt = deferredPrompt;
  deferredPrompt = null;
  promptListeners.forEach((cb) => cb(false));
  try {
    await evt.prompt();
    const { outcome } = await evt.userChoice;
    return outcome;
  } catch {
    return 'dismissed';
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
