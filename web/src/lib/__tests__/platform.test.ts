import { describe, expect, it } from 'vitest';
import { detectPlatform } from '../platform';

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
