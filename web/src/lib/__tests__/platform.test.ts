import { afterEach, describe, expect, it, vi } from 'vitest';
import { detectPlatform, resolvePwaInstallEligibility } from '../platform';
import { isInstallBannerDismissed, setInstallBannerDismissed } from '../storage';

describe('detectPlatform (iOS & iPadOS detection)', () => {
  it('detects iPhone Safari', () => {
    const info = detectPlatform({
      userAgent:
        'Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1',
      platform: 'iPhone',
      maxTouchPoints: 5,
    });
    expect(info.isIOS).toBe(true);
    expect(info.isIPhone).toBe(true);
    expect(info.isIPad).toBe(false);
    expect(info.isSafari).toBe(true);
    expect(info.isStandalone).toBe(false);
  });

  it('detects iPadOS 13+ desktop-class Safari (MacIntel + maxTouchPoints > 1)', () => {
    const info = detectPlatform({
      userAgent:
        'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Safari/605.1.15',
      platform: 'MacIntel',
      maxTouchPoints: 5,
      standaloneNavigator: true,
    });
    expect(info.isIOS).toBe(true);
    expect(info.isIPad).toBe(true);
    expect(info.isIPhone).toBe(false);
    expect(info.isSafari).toBe(true);
    expect(info.isStandalone).toBe(true);
  });

  it('does NOT misclassify desktop macOS Safari as iPad', () => {
    const info = detectPlatform({
      userAgent:
        'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Safari/605.1.15',
      platform: 'MacIntel',
      maxTouchPoints: 0,
    });
    expect(info.isIOS).toBe(false);
    expect(info.isIPad).toBe(false);
    expect(info.isSafari).toBe(true);
  });

  it('detects Chrome on iOS as non-Safari iOS', () => {
    const info = detectPlatform({
      userAgent:
        'Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) CriOS/130.0.0.0 Mobile/15E148 Safari/604.1',
      platform: 'iPhone',
      maxTouchPoints: 5,
    });
    expect(info.isIOS).toBe(true);
    expect(info.isSafari).toBe(false);
  });

  it('detects iOS in-app browsers (Instagram / Facebook / DuckDuckGo) as non-Safari iOS', () => {
    const instagram = detectPlatform({
      userAgent:
        'Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148 Instagram 350.0.0.0 Safari/604.1',
      platform: 'iPhone',
      maxTouchPoints: 5,
    });
    expect(instagram.isIOS).toBe(true);
    expect(instagram.isSafari).toBe(false);

    const facebook = detectPlatform({
      userAgent:
        'Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148 [FBAN/FBIOS;FBAV/480.0] Safari/604.1',
      platform: 'iPhone',
      maxTouchPoints: 5,
    });
    expect(facebook.isIOS).toBe(true);
    expect(facebook.isSafari).toBe(false);
  });

  it('detects Android Chrome', () => {
    const info = detectPlatform({
      userAgent:
        'Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36',
      platform: 'Linux armv8l',
      maxTouchPoints: 5,
      standaloneMedia: true,
    });
    expect(info.isAndroid).toBe(true);
    expect(info.isIOS).toBe(false);
    expect(info.isSafari).toBe(false);
    expect(info.isStandalone).toBe(true);
  });
});

describe('resolvePwaInstallEligibility (Cabin-style PWA prompt logic)', () => {
  it('shows banner when Chromium native install prompt is available and not dismissed', () => {
    const status = resolvePwaInstallEligibility({
      platform: { isIOS: false, isSafari: false, isStandalone: false },
      hasNativePrompt: true,
      dismissed: false,
    });
    expect(status.canInstall).toBe(true);
    expect(status.shouldShowBanner).toBe(true);
    expect(status.hasNativePrompt).toBe(true);
    expect(status.isIOSSafari).toBe(false);
  });

  it('hides banner when dismissed, while keeping canInstall true for manual triggers', () => {
    const status = resolvePwaInstallEligibility({
      platform: { isIOS: false, isSafari: false, isStandalone: false },
      hasNativePrompt: true,
      dismissed: true,
    });
    expect(status.canInstall).toBe(true);
    expect(status.shouldShowBanner).toBe(false);
    expect(status.dismissed).toBe(true);
  });

  it('shows banner on iOS Safari without native prompt and sets isIOSSafari=true', () => {
    const status = resolvePwaInstallEligibility({
      platform: { isIOS: true, isSafari: true, isStandalone: false },
      hasNativePrompt: false,
      dismissed: false,
    });
    expect(status.canInstall).toBe(true);
    expect(status.shouldShowBanner).toBe(true);
    expect(status.isIOS).toBe(true);
    expect(status.isIOSSafari).toBe(true);
  });

  it('shows banner on non-Safari iOS (for open-in-Safari guide) with isIOSSafari=false', () => {
    const status = resolvePwaInstallEligibility({
      platform: { isIOS: true, isSafari: false, isStandalone: false },
      hasNativePrompt: false,
      dismissed: false,
    });
    expect(status.canInstall).toBe(true);
    expect(status.shouldShowBanner).toBe(true);
    expect(status.isIOSSafari).toBe(false);
  });

  it('hides everything on non-iOS browsers when no native prompt is available', () => {
    const status = resolvePwaInstallEligibility({
      platform: { isIOS: false, isSafari: false, isStandalone: false },
      hasNativePrompt: false,
      dismissed: false,
    });
    expect(status.canInstall).toBe(false);
    expect(status.shouldShowBanner).toBe(false);
  });

  it('hides everything when already running in standalone mode or installed during session', () => {
    const standalone = resolvePwaInstallEligibility({
      platform: { isIOS: true, isSafari: true, isStandalone: true },
      hasNativePrompt: true,
      dismissed: false,
    });
    expect(standalone.isStandalone).toBe(true);
    expect(standalone.canInstall).toBe(false);
    expect(standalone.shouldShowBanner).toBe(false);

    const installedMidSession = resolvePwaInstallEligibility({
      platform: { isIOS: false, isSafari: false, isStandalone: false },
      hasNativePrompt: true,
      dismissed: false,
      installedDuringSession: true,
    });
    expect(installedMidSession.isStandalone).toBe(true);
    expect(installedMidSession.canInstall).toBe(false);
    expect(installedMidSession.shouldShowBanner).toBe(false);
  });
});

describe('install banner dismissal persistence', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('persists and clears dismissal in localStorage', () => {
    const store = new Map<string, string>();
    vi.stubGlobal('localStorage', {
      getItem: (k: string) => store.get(k) ?? null,
      setItem: (k: string, v: string) => {
        store.set(k, v);
      },
      removeItem: (k: string) => {
        store.delete(k);
      },
      clear: () => store.clear(),
      key: () => null,
      length: 0,
    });

    expect(isInstallBannerDismissed()).toBe(false);
    setInstallBannerDismissed(true);
    expect(isInstallBannerDismissed()).toBe(true);
    setInstallBannerDismissed(false);
    expect(isInstallBannerDismissed()).toBe(false);
  });
});
