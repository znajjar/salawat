import { afterEach, describe, expect, it, vi } from 'vitest';
import { getApiBaseUrl } from '../runtimeConfig';

describe('getApiBaseUrl', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
    vi.unstubAllEnvs();
  });

  it('prefers runtime window.__SALAWAT_CONFIG__.apiBaseUrl over build-time VITE_API_BASE_URL', () => {
    vi.stubGlobal('window', {
      __SALAWAT_CONFIG__: { apiBaseUrl: 'https://hudhud.znajjar.dev' },
    });
    vi.stubEnv('VITE_API_BASE_URL', 'https://build-time.example.com');

    expect(getApiBaseUrl()).toBe('https://hudhud.znajjar.dev');
  });

  it('falls back to build-time VITE_API_BASE_URL when runtime config is missing or empty', () => {
    vi.stubEnv('VITE_API_BASE_URL', 'https://hudhud.znajjar.dev');

    // No window at all (Node/SSR)
    expect(getApiBaseUrl()).toBe('https://hudhud.znajjar.dev');

    // window exists without __SALAWAT_CONFIG__
    vi.stubGlobal('window', {});
    expect(getApiBaseUrl()).toBe('https://hudhud.znajjar.dev');

    // Runtime config exists with empty string (default Docker ENV API_BASE_URL="")
    vi.stubGlobal('window', { __SALAWAT_CONFIG__: { apiBaseUrl: '' } });
    expect(getApiBaseUrl()).toBe('https://hudhud.znajjar.dev');

    // Runtime config exists with whitespace-only string
    vi.stubGlobal('window', { __SALAWAT_CONFIG__: { apiBaseUrl: '   ' } });
    expect(getApiBaseUrl()).toBe('https://hudhud.znajjar.dev');
  });

  it('returns empty string for same-origin fallback when neither runtime nor build-time value is set', () => {
    vi.stubGlobal('window', { __SALAWAT_CONFIG__: {} });
    vi.stubEnv('VITE_API_BASE_URL', '');

    expect(getApiBaseUrl()).toBe('');
  });

  it('returns empty string when values are only whitespace or slashes', () => {
    vi.stubGlobal('window', { __SALAWAT_CONFIG__: { apiBaseUrl: '  ///  ' } });
    vi.stubEnv('VITE_API_BASE_URL', ' / ');

    expect(getApiBaseUrl()).toBe('');
  });

  it('strips surrounding whitespace and trailing slashes from runtime config', () => {
    vi.stubGlobal('window', {
      __SALAWAT_CONFIG__: { apiBaseUrl: '  https://hudhud.znajjar.dev///  ' },
    });

    expect(getApiBaseUrl()).toBe('https://hudhud.znajjar.dev');
  });

  it('strips surrounding whitespace and trailing slashes from build-time env', () => {
    vi.stubGlobal('window', { __SALAWAT_CONFIG__: {} });
    vi.stubEnv('VITE_API_BASE_URL', '  https://hudhud.znajjar.dev/  ');

    expect(getApiBaseUrl()).toBe('https://hudhud.znajjar.dev');
  });

  it('preserves path prefixes while trimming trailing slashes', () => {
    vi.stubGlobal('window', {
      __SALAWAT_CONFIG__: { apiBaseUrl: 'https://hudhud.znajjar.dev/salawat/' },
    });

    expect(getApiBaseUrl()).toBe('https://hudhud.znajjar.dev/salawat');
  });

  it('ignores non-string runtime apiBaseUrl values and falls back cleanly', () => {
    vi.stubGlobal('window', {
      __SALAWAT_CONFIG__: { apiBaseUrl: 123 as unknown as string },
    });
    vi.stubEnv('VITE_API_BASE_URL', 'https://hudhud.znajjar.dev/');

    expect(getApiBaseUrl()).toBe('https://hudhud.znajjar.dev');
  });
});
