export interface SalawatRuntimeConfig {
  apiBaseUrl?: string;
}

declare global {
  interface Window {
    __SALAWAT_CONFIG__?: SalawatRuntimeConfig;
  }

  interface ImportMetaEnv {
    readonly VITE_API_BASE_URL?: string;
  }
}

export const LAST_API_BASE_URL_STORAGE_KEY = 'salawat_last_api_base_url';

function normalizeBaseUrl(raw: unknown): string {
  if (typeof raw !== 'string') {
    return '';
  }
  return raw.trim().replace(/\/+$/, '').trim();
}

function safeStorageGet(key: string): string | null {
  try {
    if (typeof localStorage === 'undefined') return null;
    return localStorage.getItem(key);
  } catch {
    return null;
  }
}

function safeStorageSet(key: string, value: string | null): void {
  try {
    if (typeof localStorage === 'undefined') return;
    if (value === null) {
      localStorage.removeItem(key);
    } else {
      localStorage.setItem(key, value);
    }
  } catch {
    // Non-fatal in restricted or private browsing environments
  }
}

/**
 * Resolves the backend API base URL using the following precedence:
 * 1. Runtime Docker config injected via `/config.js` (`window.__SALAWAT_CONFIG__.apiBaseUrl`)
 * 2. Build-time Vite env (`import.meta.env.VITE_API_BASE_URL`)
 * 3. Last valid cached runtime URL in `localStorage` (`salawat_last_api_base_url`) when
 *    `window.__SALAWAT_CONFIG__` is missing (e.g., transient `/config.js` fetch miss offline)
 * 4. Same-origin fallback (`''`)
 *
 * Surrounding whitespace and trailing slashes are stripped.
 */
export function getApiBaseUrl(): string {
  const hasRuntimeConfig =
    typeof window !== 'undefined' &&
    window.__SALAWAT_CONFIG__ !== undefined &&
    window.__SALAWAT_CONFIG__ !== null;

  const runtimeUrl = hasRuntimeConfig
    ? normalizeBaseUrl(window.__SALAWAT_CONFIG__?.apiBaseUrl)
    : '';
  if (runtimeUrl) {
    safeStorageSet(LAST_API_BASE_URL_STORAGE_KEY, runtimeUrl);
    return runtimeUrl;
  }

  const buildTimeUrl = normalizeBaseUrl(import.meta.env?.VITE_API_BASE_URL);
  if (buildTimeUrl) {
    return buildTimeUrl;
  }

  if (hasRuntimeConfig) {
    // `/config.js` loaded cleanly with an empty `apiBaseUrl` (same-origin mode):
    // clear any stale cached cross-origin URL rather than overriding fresh runtime config.
    safeStorageSet(LAST_API_BASE_URL_STORAGE_KEY, null);
    return '';
  }

  if (typeof window !== 'undefined') {
    const cachedUrl = normalizeBaseUrl(safeStorageGet(LAST_API_BASE_URL_STORAGE_KEY));
    if (cachedUrl) {
      return cachedUrl;
    }
  }

  return '';
}
