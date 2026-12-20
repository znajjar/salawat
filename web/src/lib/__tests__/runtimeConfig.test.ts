import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { getApiBaseUrl, LAST_API_BASE_URL_STORAGE_KEY } from '../runtimeConfig';

function createMemoryStorage(): Storage {
  const store = new Map<string, string>();
  return {
    get length() {
      return store.size;
    },
    clear() {
      store.clear();
    },
    getItem(key: string) {
      return store.has(key) ? store.get(key)! : null;
    },
    key(index: number) {
      return Array.from(store.keys())[index] ?? null;
    },
    removeItem(key: string) {
      store.delete(key);
    },
    setItem(key: string, value: string) {
      store.set(key, String(value));
    },
  };
}

describe('getApiBaseUrl', () => {
  beforeEach(() => {
    vi.stubGlobal('localStorage', createMemoryStorage());
  });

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

  it('caches last valid runtime apiBaseUrl in localStorage and uses it when window.__SALAWAT_CONFIG__ is missing', () => {
    const storage = createMemoryStorage();
    vi.stubGlobal('localStorage', storage);
    vi.stubEnv('VITE_API_BASE_URL', '');

    // Normal load with /config.js populates localStorage cache
    vi.stubGlobal('window', {
      __SALAWAT_CONFIG__: { apiBaseUrl: 'https://api.example.com///' },
    });
    expect(getApiBaseUrl()).toBe('https://api.example.com');
    expect(storage.getItem(LAST_API_BASE_URL_STORAGE_KEY)).toBe('https://api.example.com');

    // Subsequent reload where /config.js failed to load (window.__SALAWAT_CONFIG__ missing)
    vi.stubGlobal('window', {});
    expect(getApiBaseUrl()).toBe('https://api.example.com');

    // Explicit build-time env still takes precedence over cached fallback when /config.js is missing
    vi.stubEnv('VITE_API_BASE_URL', 'https://build.example.com/');
    expect(getApiBaseUrl()).toBe('https://build.example.com');
  });

  it('clears cached apiBaseUrl when /config.js explicitly loads with empty same-origin config', () => {
    const storage = createMemoryStorage();
    storage.setItem(LAST_API_BASE_URL_STORAGE_KEY, 'https://api.example.com');
    vi.stubGlobal('localStorage', storage);
    vi.stubEnv('VITE_API_BASE_URL', '');

    vi.stubGlobal('window', {
      __SALAWAT_CONFIG__: { apiBaseUrl: '' },
    });
    expect(getApiBaseUrl()).toBe('');
    expect(storage.getItem(LAST_API_BASE_URL_STORAGE_KEY)).toBeNull();
  });

  it('handles restricted localStorage errors gracefully without throwing', () => {
    vi.stubGlobal('localStorage', {
      getItem: () => {
        throw new Error('SecurityError');
      },
      setItem: () => {
        throw new Error('SecurityError');
      },
      removeItem: () => {
        throw new Error('SecurityError');
      },
    });
    vi.stubEnv('VITE_API_BASE_URL', '');

    vi.stubGlobal('window', {
      __SALAWAT_CONFIG__: { apiBaseUrl: 'https://api.example.com' },
    });
    expect(getApiBaseUrl()).toBe('https://api.example.com');

    vi.stubGlobal('window', {});
    expect(getApiBaseUrl()).toBe('');
  });
});
