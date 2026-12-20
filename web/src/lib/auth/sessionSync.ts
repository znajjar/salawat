import type { AuthPublicConfig, PublicConfigResponse, UserDto } from '../../types/api';
import type { ApiClient } from '../api';
import {
  getAuthProvider,
  getAuthSsoBound,
  getAuthToken,
  isAutoSsoSuppressed,
  isJwtToken,
} from '../storage';
import { normalizeAuthConfig, type AuthManager } from './authManager';
import { parseJwtSubject } from './pkce';
import type { AuthSessionTokens } from './types';

export const COOKIE_SSO_SYNC_THROTTLE_MS = 10_000;
export const COOKIE_SSO_RESUME_DEDUPE_MS = 1_500;
export const SESSION_REVALIDATE_THROTTLE_MS = 30_000;

export interface SessionLifecycleSyncOptions {
  authManager: AuthManager;
  api: ApiClient;
  isStandalone: boolean;
  isOnline?: () => boolean;
  now?: () => number;
  ensureConfig?: () => Promise<PublicConfigResponse | null>;
  onUnauthorized: () => void;
  onAccountSwitched: (tokens: AuthSessionTokens) => Promise<void>;
  onUserRefreshed: (user: UserDto) => void;
}

export interface BootstrapSyncResult {
  token: string | null;
  signedInViaSilentSso: boolean;
  skipSilentSso: boolean;
}

export type ResumeSyncOutcome =
  | 'skipped'
  | 'cookie_ok'
  | 'cookie_signed_out'
  | 'cookie_switched'
  | 'cookie_indeterminate'
  | 'probed'
  | 'revalidated'
  | 'revalidation_failed';

/**
 * Coordinates OIDC session lifecycle synchronization on bootstrap and tab/app resume
 * (`visibilitychange` / `window.focus`):
 *
 * - Case 1 (`ssoBound === '1'` & `features.cookie_sso`): throttled (>=10s) IdP cookie-session
 *   check supporting sign-out propagation and IdP account switches without touching cookies on
 *   local token revocation and without suppressing future auto-SSO.
 * - Case 2 (`ssoBound === null` & OIDC JWT & `features.cookie_sso`): one-time online promotion
 *   probe for PKCE logins (never forces logout on first probe).
 * - Case 3 (non-SSO-bound OIDC JWT): throttled (>=30s) silent `GET /api/me` revalidation on
 *   resume so server-side session revocation takes effect promptly while ignoring transient errors.
 *
 * Legacy 64-char opaque sessions, `builtin`, `dev`, and `ssoBound === '0'` sessions NEVER run
 * cookie-SSO sign-out checks.
 */
export class SessionLifecycleSync {
  private readonly authManager: AuthManager;
  private readonly api: ApiClient;
  private readonly isStandalone: boolean;
  private readonly isOnlineFn: () => boolean;
  private readonly nowFn: () => number;
  private readonly ensureConfig?: () => Promise<PublicConfigResponse | null>;
  private readonly onUnauthorized: () => void;
  private readonly onAccountSwitched: (tokens: AuthSessionTokens) => Promise<void>;
  private readonly onUserRefreshed: (user: UserDto) => void;

  private inFlight = false;
  private lastCookieSsoCheckAt = Number.NEGATIVE_INFINITY;
  private tabWasHidden = false;
  private lastRevalidateAt = Number.NEGATIVE_INFINITY;
  private probedToken: string | null = null;

  constructor(options: SessionLifecycleSyncOptions) {
    this.authManager = options.authManager;
    this.api = options.api;
    this.isStandalone = options.isStandalone;
    this.isOnlineFn =
      options.isOnline ?? (() => (typeof navigator === 'undefined' ? true : navigator.onLine));
    this.nowFn = options.now ?? (() => Date.now());
    this.ensureConfig = options.ensureConfig;
    this.onUnauthorized = options.onUnauthorized;
    this.onAccountSwitched = options.onAccountSwitched;
    this.onUserRefreshed = options.onUserRefreshed;
  }

  markRevalidated(): void {
    this.lastRevalidateAt = this.nowFn();
  }

  markCookieSsoChecked(): void {
    this.lastCookieSsoCheckAt = this.nowFn();
    this.tabWasHidden = false;
  }

  markProbed(token: string): void {
    this.probedToken = token;
  }

  /**
   * Called when the tab/app becomes hidden (`document.visibilityState === 'hidden'`).
   * Relaxes the steady-state 10s throttle down to `COOKIE_SSO_RESUME_DEDUPE_MS` (1.5s)
   * on the next resume so quick switches to the IdP tab to sign out are detected
   * immediately on return while still deduping simultaneous `visibilitychange` + `focus`.
   */
  notifyTabHidden(): void {
    this.tabWasHidden = true;
  }

  reset(): void {
    this.lastCookieSsoCheckAt = Number.NEGATIVE_INFINITY;
    this.tabWasHidden = false;
    this.lastRevalidateAt = Number.NEGATIVE_INFINITY;
    this.probedToken = null;
  }

  async syncOnBootstrap(
    authCfg: AuthPublicConfig | null,
    isCancelled?: () => boolean
  ): Promise<BootstrapSyncResult> {
    const token = getAuthToken();
    if (!token) {
      return { token: null, signedInViaSilentSso: false, skipSilentSso: false };
    }

    if (!isJwtToken(token) || getAuthProvider() !== 'oidc') {
      return { token, signedInViaSilentSso: false, skipSilentSso: true };
    }

    if (!this.isOnlineFn()) {
      return { token, signedInViaSilentSso: false, skipSilentSso: true };
    }

    if (!authCfg || authCfg.mode !== 'oidc' || !authCfg.features.cookie_sso) {
      return { token, signedInViaSilentSso: false, skipSilentSso: true };
    }

    const ssoBound = getAuthSsoBound();
    if (ssoBound === '0') {
      return { token, signedInViaSilentSso: false, skipSilentSso: true };
    }

    if (ssoBound === '1') {
      this.lastCookieSsoCheckAt = this.nowFn();
      this.tabWasHidden = false;
      const check = await this.authManager.checkCookieSession();
      if (isCancelled?.() || getAuthToken() !== token) {
        return { token: getAuthToken(), signedInViaSilentSso: false, skipSilentSso: true };
      }

      if (check.status === 'unauthenticated') {
        await this.authManager.revokeLocalTokensOnly();
        if (isCancelled?.() || getAuthToken() !== token) {
          return { token: getAuthToken(), signedInViaSilentSso: false, skipSilentSso: true };
        }
        this.onUnauthorized();
        return { token: null, signedInViaSilentSso: false, skipSilentSso: true };
      }

      if (check.status === 'authenticated') {
        const currentSub = parseJwtSubject(token);
        if (check.subject && currentSub && check.subject !== currentSub) {
          await this.authManager.revokeLocalTokensOnly();
          if (isCancelled?.() || getAuthToken() !== token) {
            return { token: getAuthToken(), signedInViaSilentSso: false, skipSilentSso: true };
          }
          this.onUnauthorized();
          if (!isAutoSsoSuppressed()) {
            const switched = await this.authManager.trySilentSso();
            if (switched && !isCancelled?.() && getAuthToken() === null) {
              this.authManager.persistTokens(switched);
              this.lastCookieSsoCheckAt = this.nowFn();
              this.tabWasHidden = false;
              return {
                token: switched.accessToken,
                signedInViaSilentSso: true,
                skipSilentSso: true,
              };
            }
          }
          return { token: null, signedInViaSilentSso: false, skipSilentSso: true };
        }
      }

      return { token, signedInViaSilentSso: false, skipSilentSso: true };
    }

    // Case 2: ssoBound === null (e.g., PKCE login) -> promotion check, never logs out.
    // Only mark probed on definitive outcomes so transient `indeterminate` errors can retry.
    const bound = await this.authManager.probeAndBindCookieSso({ isStandalone: this.isStandalone });
    if (bound === '1' || bound === '0') {
      this.probedToken = token;
      if (bound === '1') {
        this.lastCookieSsoCheckAt = this.nowFn();
        this.tabWasHidden = false;
      }
    } else {
      const probeStatus = this.authManager.getLastCookieProbeStatus?.() ?? null;
      if (probeStatus === 'authenticated' || probeStatus === 'unauthenticated') {
        this.probedToken = token;
      }
    }
    return { token: getAuthToken(), signedInViaSilentSso: false, skipSilentSso: true };
  }

  async syncOnResume(): Promise<ResumeSyncOutcome> {
    if (this.inFlight || !this.isOnlineFn()) {
      return 'skipped';
    }

    const token = getAuthToken();
    if (!token || !isJwtToken(token) || getAuthProvider() !== 'oidc') {
      return 'skipped';
    }

    this.inFlight = true;
    try {
      const cfg = this.authManager.getConfig() ?? (await this.ensureConfig?.()) ?? null;
      const authCfg = cfg ? normalizeAuthConfig(cfg) : null;
      const ssoBound = getAuthSsoBound();

      // Case 1: SSO-cookie-bound OIDC session
      if (ssoBound === '1' && authCfg?.mode === 'oidc' && authCfg.features.cookie_sso) {
        const now = this.nowFn();
        const throttleMs = this.tabWasHidden
          ? COOKIE_SSO_RESUME_DEDUPE_MS
          : COOKIE_SSO_SYNC_THROTTLE_MS;
        if (now - this.lastCookieSsoCheckAt < throttleMs) {
          return 'skipped';
        }
        this.tabWasHidden = false;
        this.lastCookieSsoCheckAt = now;

        const check = await this.authManager.checkCookieSession();
        if (getAuthToken() !== token) {
          return 'skipped';
        }

        if (check.status === 'unauthenticated') {
          await this.authManager.revokeLocalTokensOnly();
          if (getAuthToken() !== token) {
            return 'skipped';
          }
          this.onUnauthorized();
          return 'cookie_signed_out';
        }

        if (check.status === 'authenticated') {
          const currentSub = parseJwtSubject(token);
          if (check.subject && currentSub && check.subject !== currentSub) {
            await this.authManager.revokeLocalTokensOnly();
            if (getAuthToken() !== token) {
              return 'skipped';
            }
            this.onUnauthorized();
            if (!isAutoSsoSuppressed()) {
              const switched = await this.authManager.trySilentSso();
              if (switched && getAuthToken() === null) {
                try {
                  await this.onAccountSwitched(switched);
                  this.lastCookieSsoCheckAt = this.nowFn();
                  this.tabWasHidden = false;
                  return 'cookie_switched';
                } catch {
                  this.onUnauthorized();
                  return 'cookie_signed_out';
                }
              }
            }
            return 'cookie_signed_out';
          }
          return 'cookie_ok';
        }

        return 'cookie_indeterminate';
      }

      // Case 2: PKCE / unbound-unknown OIDC JWT with cookie_sso enabled -> promotion probe
      if (
        ssoBound === null &&
        authCfg?.mode === 'oidc' &&
        authCfg.features.cookie_sso &&
        this.probedToken !== token
      ) {
        const now = this.nowFn();
        if (now - this.lastCookieSsoCheckAt < COOKIE_SSO_RESUME_DEDUPE_MS) {
          return 'skipped';
        }
        this.tabWasHidden = false;
        this.lastCookieSsoCheckAt = now;

        const bound = await this.authManager.probeAndBindCookieSso({
          isStandalone: this.isStandalone,
        });
        if (bound === '1' || bound === '0') {
          this.probedToken = token;
          if (bound === '1') {
            this.lastCookieSsoCheckAt = this.nowFn();
            this.tabWasHidden = false;
          }
        } else {
          const probeStatus = this.authManager.getLastCookieProbeStatus?.() ?? null;
          if (probeStatus === 'authenticated' || probeStatus === 'unauthenticated') {
            this.probedToken = token;
          }
        }
        return 'probed';
      }

      // If ssoBound === '1' but server config could not be fetched yet, wait rather than misrouting
      if (ssoBound === '1' && !cfg) {
        return 'skipped';
      }

      // Case 3: Non-SSO-bound OIDC JWT (iOS standalone PWA, generic OIDC without cookie SSO,
      // or cookie-blocked browser) -> throttled silent GET /api/me revalidation
      const now = this.nowFn();
      if (now - this.lastRevalidateAt < SESSION_REVALIDATE_THROTTLE_MS) {
        return 'skipped';
      }
      this.lastRevalidateAt = now;

      try {
        const freshUser = await this.api.getMe();
        if (getAuthToken() !== null) {
          this.onUserRefreshed(freshUser);
        }
        return 'revalidated';
      } catch {
        // ApiClient handles 401 -> refresh -> onUnauthorized automatically;
        // swallow transient/offline/5xx errors silently so the user stays signed in.
        return 'revalidation_failed';
      }
    } finally {
      this.inFlight = false;
    }
  }
}
