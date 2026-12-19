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

function normalizeBaseUrl(raw: unknown): string {
  if (typeof raw !== 'string') {
    return '';
  }
  return raw.trim().replace(/\/+$/, '').trim();
}

/**
 * Resolves the backend API base URL using the following precedence:
 * 1. Runtime Docker config injected via `/config.js` (`window.__SALAWAT_CONFIG__.apiBaseUrl`)
 * 2. Build-time Vite env (`import.meta.env.VITE_API_BASE_URL`)
 * 3. Same-origin fallback (`''`)
 *
 * Surrounding whitespace and trailing slashes are stripped.
 */
export function getApiBaseUrl(): string {
  const runtimeUrl =
    typeof window !== 'undefined'
      ? normalizeBaseUrl(window.__SALAWAT_CONFIG__?.apiBaseUrl)
      : '';
  if (runtimeUrl) {
    return runtimeUrl;
  }

  const buildTimeUrl = normalizeBaseUrl(import.meta.env?.VITE_API_BASE_URL);
  if (buildTimeUrl) {
    return buildTimeUrl;
  }

  return '';
}
