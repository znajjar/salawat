import type { AuthPublicConfig, PublicConfigResponse, UserDto } from '../../types/api';
import { ApiError, type ApiClient } from '../api';
import {
  clearAuthTokens,
  getAuthExpiresAt,
  getAuthProvider,
  getAuthRefreshToken,
  getAuthSsoBound,
  getAuthToken,
  isAutoSsoSuppressed,
  isJwtToken,
  setAuthExpiresAt,
  setAuthProvider,
  setAuthRefreshToken,
  setAuthSsoBound,
  setAuthToken,
  setAutoSsoSuppressed,
  type AuthSsoBoundState,
} from '../storage';
import { clearSwAuthContext, saveSwAuthContext } from '../swAuthBridge';
import { BuiltinGoogleProvider } from './builtinGoogleProvider';
import { ExternalOidcProvider, pollExternalHandoff } from './externalOidcProvider';
import { clearPkceTransaction, parseJwtExpiryMs, parseJwtSubject } from './pkce';
import { mintCookieSsoToken } from './refresh';
import {
  AuthRefreshError,
  type AuthProvider,
  type AuthProviderContext,
  type AuthProviderRegistration,
  type AuthSessionTokens,
  type CookieSessionCheckResult,
  type HandoffPollResult,
  type HandoffStartResult,
} from './types';

export const PENDING_HANDOFF_STORAGE_KEY = 'salawat_oauth_handoff';
const PROACTIVE_REFRESH_WINDOW_MS = 60_000;

/**
 * Normalizes `GET /api/config` into a complete `AuthPublicConfig`.
 * Synthesizes a `builtin` descriptor when talking to older Salawat backends
 * that do not yet return the nested `auth` object.
 */
export function normalizeAuthConfig(config: PublicConfigResponse | null): AuthPublicConfig {
  if (config?.auth) {
    return config.auth;
  }

  const googleClientId = config?.google_client_id?.trim() || null;
  const builtinGoogle = Boolean(config?.google_auth_enabled && googleClientId);

  return {
    mode: 'builtin',
    provider_name: 'Google',
    issuer: null,
    scopes: 'openid profile email',
    google_client_id: googleClientId,
    clients: {
      web: null,
      android: null,
    },
    endpoints: {
      authorize_url: null,
      token_url: null,
      refresh_url: null,
      logout_url: null,
      handoff_url: null,
      session_check_url: null,
      session_token_url: null,
      native_google_url: null,
      native_login_url: null,
      native_register_url: null,
      account_url: null,
    },
    protocol: {
      token_request_format: 'form',
      refresh_request_format: 'form',
    },
    features: {
      pkce_web: false,
      pkce_android: false,
      pwa_handoff: false,
      cookie_sso: false,
      native_google: false,
      native_password: false,
      native_register: false,
      builtin_google: builtinGoogle,
      dev_auth: Boolean(config?.dev_auth_enabled),
    },
  };
}

// --- Extensible AuthProvider Registry ---

const DEFAULT_REGISTRATIONS: readonly AuthProviderRegistration[] = [
  {
    id: 'oidc',
    priority: 0,
    matches: (authConfig) => authConfig.mode === 'oidc',
    factory: (ctx) => new ExternalOidcProvider(ctx),
  },
  {
    id: 'builtin',
    priority: 0,
    matches: (authConfig) => authConfig.mode === 'builtin',
    factory: (ctx) => new BuiltinGoogleProvider(ctx),
  },
];

let providerRegistry: AuthProviderRegistration[] = [...DEFAULT_REGISTRATIONS];

/**
 * Registers a custom `AuthProvider` implementation (or overrides an existing one by `id`).
 * Custom registrations default to `priority: 10`, taking precedence over built-ins (`0`).
 */
export function registerAuthProvider(registration: AuthProviderRegistration): void {
  const normalized: AuthProviderRegistration = {
    ...registration,
    priority: registration.priority ?? 10,
  };
  const existingIdx = providerRegistry.findIndex((r) => r.id === normalized.id);
  if (existingIdx >= 0) {
    providerRegistry[existingIdx] = normalized;
  } else {
    providerRegistry.push(normalized);
  }
}

/**
 * Removes a previously registered provider by `id`.
 */
export function unregisterAuthProvider(id: string): void {
  providerRegistry = providerRegistry.filter((r) => r.id !== id);
}

/**
 * Restores the provider registry back to Salawat's default `oidc` and `builtin` providers.
 */
export function resetAuthProviderRegistry(): void {
  providerRegistry = [...DEFAULT_REGISTRATIONS];
}

export function listRegisteredAuthProviders(): readonly AuthProviderRegistration[] {
  return [...providerRegistry];
}

/**
 * Resolves and instantiates the highest-priority matching `AuthProvider` for `config`.
 */
export function resolveAuthProvider(
  config: PublicConfigResponse,
  api: ApiClient,
  options?: {
    fetchImpl?: typeof fetch;
    origin?: string;
    navigate?: (url: string) => void;
  }
): AuthProvider {
  const authConfig = normalizeAuthConfig(config);
  const ctx: AuthProviderContext = {
    config,
    authConfig,
    api,
    fetchImpl: options?.fetchImpl,
    origin: options?.origin,
    navigate: options?.navigate,
  };

  const candidates = [...providerRegistry].sort(
    (a, b) => (b.priority ?? 0) - (a.priority ?? 0)
  );

  for (const reg of candidates) {
    const matched = reg.matches ? reg.matches(authConfig, config) : authConfig.mode === reg.id;
    if (matched) {
      return reg.factory(ctx);
    }
  }

  return new BuiltinGoogleProvider(ctx);
}

// --- Unified Pending Standalone PWA Handoff Persistence ---

function safeRemoveStorageKey(storage: Storage | undefined, key: string): void {
  try {
    storage?.removeItem(key);
  } catch {
    // Non-fatal in restricted storage modes
  }
}

function getLocalStorage(): Storage | undefined {
  try {
    return typeof localStorage !== 'undefined' ? localStorage : undefined;
  } catch {
    return undefined;
  }
}

function getSessionStorage(): Storage | undefined {
  try {
    return typeof sessionStorage !== 'undefined' ? sessionStorage : undefined;
  } catch {
    return undefined;
  }
}

function parsePendingHandoff(raw: string, nowMs: number): HandoffStartResult | null {
  try {
    const parsed = JSON.parse(raw) as Partial<HandoffStartResult> & { expiresAt?: number };
    const expiresAtMs =
      typeof parsed.expiresAtMs === 'number'
        ? parsed.expiresAtMs
        : typeof parsed.expiresAt === 'number'
          ? parsed.expiresAt
          : 0;
    if (!parsed?.handoffId || !parsed?.pollSecret || nowMs >= expiresAtMs) {
      return null;
    }
    const provider =
      parsed.provider === 'oidc' || parsed.provider === 'builtin' || parsed.provider === 'dev'
        ? parsed.provider
        : 'builtin';
    return {
      handoffId: parsed.handoffId,
      pollSecret: parsed.pollSecret,
      loginUrl: typeof parsed.loginUrl === 'string' ? parsed.loginUrl : '',
      expiresAtMs,
      provider,
      handoffUrl: typeof parsed.handoffUrl === 'string' ? parsed.handoffUrl : undefined,
    };
  } catch {
    return null;
  }
}

/**
 * Persists (or clears when `null`) a pending standalone PWA handoff session in
 * `localStorage` so it survives iOS/iPadOS background PWA eviction while the user
 * signs in via Safari, falling back gracefully to `sessionStorage` if `localStorage`
 * throws or is unavailable.
 */
export function savePendingHandoff(session: HandoffStartResult | null): void {
  const local = getLocalStorage();
  const sessionStore = getSessionStorage();

  if (!session) {
    safeRemoveStorageKey(local, PENDING_HANDOFF_STORAGE_KEY);
    safeRemoveStorageKey(sessionStore, PENDING_HANDOFF_STORAGE_KEY);
    return;
  }

  const serialized = JSON.stringify(session);
  if (local) {
    try {
      local.setItem(PENDING_HANDOFF_STORAGE_KEY, serialized);
      // Clear any legacy sessionStorage entry so only one authoritative copy remains
      safeRemoveStorageKey(sessionStore, PENDING_HANDOFF_STORAGE_KEY);
      return;
    } catch {
      // Fall back to sessionStorage below
    }
  }

  if (sessionStore) {
    try {
      sessionStore.setItem(PENDING_HANDOFF_STORAGE_KEY, serialized);
    } catch {
      // Non-fatal
    }
  }
}

/**
 * Loads the pending standalone PWA handoff session from `localStorage` (falling
 * back to any legacy/fallback `sessionStorage` entry), returning `null` and
 * clearing the stored key if missing, malformed, or expired.
 */
export function loadPendingHandoff(nowMs: number = Date.now()): HandoffStartResult | null {
  const local = getLocalStorage();
  if (local) {
    try {
      const raw = local.getItem(PENDING_HANDOFF_STORAGE_KEY);
      if (raw) {
        const parsed = parsePendingHandoff(raw, nowMs);
        if (parsed) return parsed;
        safeRemoveStorageKey(local, PENDING_HANDOFF_STORAGE_KEY);
      }
    } catch {
      // Fall through to sessionStorage fallback
    }
  }

  const sessionStore = getSessionStorage();
  if (sessionStore) {
    try {
      const raw = sessionStore.getItem(PENDING_HANDOFF_STORAGE_KEY);
      if (raw) {
        const parsed = parsePendingHandoff(raw, nowMs);
        if (parsed) return parsed;
        safeRemoveStorageKey(sessionStore, PENDING_HANDOFF_STORAGE_KEY);
      }
    } catch {
      return null;
    }
  }

  return null;
}

// --- AuthManager (Registry + Single-Flight Refresh + Canonical Hydration) ---

export interface AuthManagerOptions {
  apiBaseUrl: string;
  fetchImpl?: typeof fetch;
  origin?: string;
  navigate?: (url: string) => void;
  proactiveRefreshWindowMs?: number;
}

/**
 * Central web auth coordinator:
 * - Resolves the active `AuthProvider` from server `/api/config`
 * - Deduplicates concurrent token refreshes via a single-flight promise
 * - Persists tokens to `localStorage` and mirrors refresh metadata to IndexedDB for `sw.ts`
 * - Hydrates Salawat's canonical `UserDto` via `GET /api/me` after external logins
 */
export class AuthManager {
  private readonly apiBaseUrl: string;
  private readonly fetchImpl?: typeof fetch;
  private readonly origin?: string;
  private readonly navigate?: (url: string) => void;
  private readonly proactiveWindowMs: number;

  private api: ApiClient | null = null;
  private config: PublicConfigResponse | null = null;
  private provider: AuthProvider | null = null;
  private refreshInFlight: Promise<string | null> | null = null;
  private probeSsoInFlight: Promise<AuthSsoBoundState> | null = null;
  private lastCookieProbeStatus: CookieSessionCheckResult['status'] | null = null;

  constructor(options: AuthManagerOptions) {
    this.apiBaseUrl = options.apiBaseUrl.replace(/\/+$/, '');
    this.fetchImpl = options.fetchImpl;
    this.origin = options.origin;
    this.navigate = options.navigate;
    this.proactiveWindowMs = options.proactiveRefreshWindowMs ?? PROACTIVE_REFRESH_WINDOW_MS;
  }

  setApi(api: ApiClient): void {
    this.api = api;
    if (this.config) {
      this.provider = resolveAuthProvider(this.config, api, {
        fetchImpl: this.fetchImpl,
        origin: this.origin,
        navigate: this.navigate,
      });
    }
  }

  setConfig(config: PublicConfigResponse | null): void {
    this.config = config;
    if (config && this.api) {
      this.provider = resolveAuthProvider(config, this.api, {
        fetchImpl: this.fetchImpl,
        origin: this.origin,
        navigate: this.navigate,
      });
    } else {
      this.provider = null;
    }
  }

  getConfig(): PublicConfigResponse | null {
    return this.config;
  }

  getAuthConfig(): AuthPublicConfig {
    return normalizeAuthConfig(this.config);
  }

  getProvider(): AuthProvider | null {
    if (!this.provider && this.config && this.api) {
      this.provider = resolveAuthProvider(this.config, this.api, {
        fetchImpl: this.fetchImpl,
        origin: this.origin,
        navigate: this.navigate,
      });
    }
    return this.provider;
  }

  /**
   * Persists session tokens to `localStorage` and synchronizes the Service Worker
   * IndexedDB bridge with refresh metadata so background actions survive JWT expiry.
   */
  persistTokens(tokens: AuthSessionTokens): void {
    setAuthToken(tokens.accessToken);
    setAuthRefreshToken(tokens.refreshToken ?? null);
    const expiresAtMs = tokens.expiresAtMs ?? parseJwtExpiryMs(tokens.accessToken);
    setAuthExpiresAt(expiresAtMs);
    setAuthProvider(tokens.provider);
    if (tokens.provider === 'builtin' || tokens.provider === 'dev') {
      setAuthSsoBound('0');
    } else if (tokens.ssoBound !== undefined) {
      setAuthSsoBound(tokens.ssoBound);
    }
    void this.syncSwAuthBridge();
  }

  /**
   * Mirrors the current access token + optional OIDC refresh & Cookie SSO metadata
   * to IndexedDB for `web/src/sw.ts` background notification actions.
   */
  async syncSwAuthBridge(): Promise<void> {
    const token = getAuthToken();
    if (!token) {
      await clearSwAuthContext();
      return;
    }

    const authConfig = this.config ? normalizeAuthConfig(this.config) : null;
    const isOidc = authConfig?.mode === 'oidc';
    const refreshUrl = isOidc
      ? authConfig.endpoints.refresh_url?.trim() || authConfig.endpoints.token_url?.trim() || null
      : null;
    const ssoBound =
      isOidc &&
      authConfig.features.cookie_sso &&
      getAuthSsoBound() === '1' &&
      !isAutoSsoSuppressed();
    const sessionTokenUrl =
      isOidc && authConfig.features.cookie_sso
        ? authConfig.endpoints.session_token_url?.trim() || null
        : null;

    await saveSwAuthContext(this.apiBaseUrl, token, {
      refreshToken: getAuthRefreshToken(),
      expiresAtMs: getAuthExpiresAt() ?? parseJwtExpiryMs(token),
      refreshUrl,
      refreshFormat: isOidc ? authConfig.protocol.refresh_request_format : null,
      clientId: isOidc ? authConfig.clients.web : null,
      ssoBound,
      sessionTokenUrl,
    });
  }

  private canRenewViaCookieSso(token: string | null): boolean {
    if (!token || !isJwtToken(token)) return false;
    if (getAuthProvider() !== 'oidc') return false;
    if (getAuthSsoBound() !== '1') return false;
    if (isAutoSsoSuppressed()) return false;
    if (this.config) {
      const authConfig = normalizeAuthConfig(this.config);
      return Boolean(
        authConfig.mode === 'oidc' &&
          authConfig.features.cookie_sso &&
          authConfig.endpoints.session_token_url?.trim() &&
          authConfig.clients.web?.trim()
      );
    }
    // Config not loaded yet: allow refreshAccessToken() to fetch /api/config first
    return true;
  }

  /**
   * Returns a valid access token for authenticated API calls.
   *
   * - For legacy opaque tokens (no refresh token and not Cookie-SSO bound): returns stored token synchronously.
   * - For JWTs with a refresh token OR SSO-cookie-bound sessions nearing expiry (default 60s):
   *   proactively refreshes via single-flight `refreshAccessToken()`.
   * - On transient (offline / 5xx) refresh errors: returns the existing token so
   *   offline caches continue working without logging the user out.
   * - On terminal (`400`/`401`/`403`) refresh errors: rethrows `AuthRefreshError`
   *   so `ApiClient` clears the dead session once.
   */
  async getValidAccessToken(nowMs: number = Date.now()): Promise<string | null> {
    const token = getAuthToken();
    if (!token) return null;

    const refreshToken = getAuthRefreshToken();
    const canCookieRenew = !refreshToken && this.canRenewViaCookieSso(token);
    if (!refreshToken && !canCookieRenew) {
      return token;
    }

    const expiresAtMs = getAuthExpiresAt() ?? parseJwtExpiryMs(token);
    if (expiresAtMs === null || nowMs + this.proactiveWindowMs < expiresAtMs) {
      return token;
    }

    try {
      const refreshed = await this.refreshAccessToken(token);
      return refreshed ?? token;
    } catch (err) {
      if (err instanceof AuthRefreshError && !err.isTerminal) {
        // Offline or upstream 5xx: keep existing token so ApiClient can hit network/offline cache
        return token;
      }
      throw err;
    }
  }

  /**
   * Single-flight token refresh deduplicated across concurrent API requests.
   *
   * - If `failedAccessToken` was already replaced by another concurrent refresh,
   *   immediately returns the fresher stored token without making a second request.
   * - Uses `refresh_token` when present, or falls back to Cookie-SSO token re-minting
   *   (`POST {session_token_url}`) when `ssoBound === '1'`, `features.cookie_sso`, and
   *   auto-SSO is not suppressed.
   * - Returns `null` when no refresh mechanism exists (e.g., legacy 64-char opaque sessions).
   * - Rethrows `AuthRefreshError` (`isTerminal` for 400/401/403 vs transient for offline/5xx).
   */
  async refreshAccessToken(failedAccessToken?: string | null): Promise<string | null> {
    const currentToken = getAuthToken();
    if (failedAccessToken && currentToken && currentToken !== failedAccessToken) {
      return currentToken;
    }

    if (this.refreshInFlight) {
      return this.refreshInFlight;
    }

    const refreshToken = getAuthRefreshToken();
    const canCookieRenew = !refreshToken && this.canRenewViaCookieSso(currentToken);
    if (!refreshToken && !canCookieRenew) {
      return null;
    }

    const run = (async (): Promise<string | null> => {
      let provider = this.getProvider();

      if (!provider && !this.config) {
        if (this.api) {
          try {
            const fetchedConfig = await this.api.getConfig();
            this.setConfig(fetchedConfig);
            provider = this.getProvider();
          } catch {
            throw new AuthRefreshError(
              'transient',
              0,
              'Unable to load server auth configuration while refreshing your session.'
            );
          }
        } else {
          throw new AuthRefreshError(
            'transient',
            0,
            'Server auth configuration is temporarily unavailable.'
          );
        }
      }

      if (refreshToken) {
        if (!provider?.refreshAccessToken) {
          return null;
        }

        const next = await provider.refreshAccessToken(refreshToken);
        this.persistTokens({
          accessToken: next.accessToken,
          refreshToken: next.refreshToken ?? refreshToken,
          expiresAtMs: next.expiresAtMs ?? parseJwtExpiryMs(next.accessToken),
          provider: next.provider,
          ssoBound: getAuthSsoBound(),
        });
        return next.accessToken;
      }

      const authConfig = this.config ? normalizeAuthConfig(this.config) : null;
      const sessionTokenUrl = authConfig?.endpoints.session_token_url?.trim();
      const clientId = authConfig?.clients.web?.trim();
      if (
        !authConfig ||
        authConfig.mode !== 'oidc' ||
        !authConfig.features.cookie_sso ||
        !sessionTokenUrl ||
        !clientId ||
        getAuthSsoBound() !== '1' ||
        isAutoSsoSuppressed()
      ) {
        return null;
      }

      const next = await mintCookieSsoToken({
        sessionTokenUrl,
        clientId,
        fetchImpl: this.fetchImpl,
      });

      const prevSub = parseJwtSubject(currentToken);
      const nextSub = parseJwtSubject(next.accessToken);
      if (prevSub && nextSub && nextSub !== prevSub) {
        // Never persist or revoke `next` (it belongs to the new cookie session's user);
        // abort as terminal auth error so ApiClient clears the stale session instead of
        // retrying User A's request under User B's credentials.
        throw new AuthRefreshError(
          'auth_terminal',
          401,
          'Signed-in account changed. Please reload or sign in again.'
        );
      }

      if (getAuthToken() !== currentToken) {
        return getAuthToken();
      }

      this.persistTokens({
        accessToken: next.accessToken,
        refreshToken: next.refreshToken ?? null,
        expiresAtMs: next.expiresAtMs ?? parseJwtExpiryMs(next.accessToken),
        provider: next.provider,
        ssoBound: '1',
      });
      return next.accessToken;
    })();

    this.refreshInFlight = run;
    try {
      return await run;
    } finally {
      if (this.refreshInFlight === run) {
        this.refreshInFlight = null;
      }
    }
  }

  /**
   * Canonical post-login hydration rule:
   * External OIDC tokens do not carry Salawat's per-user `location`, DiceBear avatar,
   * or `PATCH /api/me` overrides. Persist tokens and call `GET /api/me` to trigger
   * backend 4-step user resolution and retrieve the canonical `UserDto`.
   */
  async hydrateCanonicalUser(tokens: AuthSessionTokens, apiOverride?: ApiClient): Promise<UserDto> {
    const api = apiOverride ?? this.api;
    if (!api) {
      throw new Error('ApiClient is not attached to AuthManager.');
    }

    const normalizedTokens: AuthSessionTokens =
      tokens.provider === 'oidc'
        ? { ...tokens, ssoBound: tokens.ssoBound ?? null }
        : { ...tokens, ssoBound: '0' };

    this.persistTokens(normalizedTokens);

    if (normalizedTokens.user && normalizedTokens.provider !== 'oidc') {
      return normalizedTokens.user;
    }

    try {
      return await api.getMe();
    } catch (err) {
      if (!(err instanceof ApiError && err.isNetworkError)) {
        clearAuthTokens();
        void clearSwAuthContext();
      }
      throw err;
    }
  }

  async startSignIn(options?: { redirectUri?: string }): Promise<void> {
    const provider = this.getProvider();
    if (!provider) {
      throw new Error('Server configuration is not loaded yet.');
    }
    setAutoSsoSuppressed(false);
    await provider.startSignIn(options);
  }

  /**
   * Lazily creates a standalone PWA handoff session for a synchronous `<a target="_blank">`
   * launch link without starting polling or mutating `salawat_suppress_auto_sso`.
   */
  async prepareHandoff(): Promise<HandoffStartResult> {
    const provider = this.getProvider();
    if (!provider?.startHandoff) {
      throw new Error('Standalone PWA sign-in handoff is not supported by the active provider.');
    }
    return provider.startHandoff();
  }

  async startHandoff(): Promise<HandoffStartResult> {
    const provider = this.getProvider();
    if (!provider?.startHandoff) {
      throw new Error('Standalone PWA sign-in handoff is not supported by the active provider.');
    }
    setAutoSsoSuppressed(false);
    return provider.startHandoff();
  }

  async pollHandoff(session: HandoffStartResult): Promise<HandoffPollResult> {
    const markUnbound = (res: HandoffPollResult): HandoffPollResult =>
      res.status === 'completed'
        ? {
            status: 'completed',
            tokens: {
              ...res.tokens,
              ssoBound: '0',
            },
          }
        : res;

    if (session.provider === 'oidc' && session.handoffUrl) {
      const res = await pollExternalHandoff({
        handoffUrl: session.handoffUrl,
        handoffId: session.handoffId,
        pollSecret: session.pollSecret,
        fetchImpl: this.fetchImpl,
      });
      return markUnbound(res);
    }

    const provider = this.getProvider();
    if (provider?.pollHandoff) {
      const res = await provider.pollHandoff(session);
      return markUnbound(res);
    }

    if (session.provider === 'builtin' && this.api) {
      try {
        const res = await this.api.pollAuthHandoff(session.handoffId, session.pollSecret);
        if (res.status === 'completed') {
          return {
            status: 'completed',
            tokens: {
              accessToken: res.token,
              refreshToken: null,
              expiresAtMs: null,
              provider: 'builtin',
              ssoBound: '0',
              user: res.user,
            },
          };
        }
        return { status: 'pending' };
      } catch (err) {
        if (err instanceof ApiError && (err.status === 403 || err.status === 404)) {
          return { status: 'expired', message: 'Sign-in session expired. Please try again.' };
        }
        throw err;
      }
    }

    return { status: 'expired', message: 'Sign-in handoff is no longer active.' };
  }

  async trySilentSso(): Promise<AuthSessionTokens | null> {
    const provider = this.getProvider();
    if (!provider?.trySilentSso) {
      return null;
    }
    const tokens = await provider.trySilentSso();
    if (!tokens) {
      return null;
    }
    return {
      ...tokens,
      ssoBound: '1',
    };
  }

  async checkCookieSession(): Promise<CookieSessionCheckResult> {
    const provider = this.getProvider();
    if (!provider?.checkCookieSession) {
      return { status: 'indeterminate' };
    }
    return provider.checkCookieSession();
  }

  getLastCookieProbeStatus(): CookieSessionCheckResult['status'] | null {
    return this.lastCookieProbeStatus;
  }

  /**
   * One-time online promotion check for fresh PKCE sessions (`ssoBound === null`).
   * Promotes `salawat_auth_sso_bound` to `'1'` ONLY when `checkCookieSession()` confirms
   * `{ status: 'authenticated' }` and either no subject is returned or `subject === parseJwtSubject(accessToken)`.
   * Never forces logout if cookies are blocked, cross-site, or isolated in a standalone PWA.
   */
  async probeAndBindCookieSso(options?: { isStandalone?: boolean }): Promise<AuthSsoBoundState> {
    const currentBound = getAuthSsoBound();
    if (currentBound !== null) {
      return currentBound;
    }

    if (this.probeSsoInFlight) {
      return this.probeSsoInFlight;
    }

    const token = getAuthToken();
    if (!token || !isJwtToken(token) || getAuthProvider() !== 'oidc') {
      this.lastCookieProbeStatus = null;
      return currentBound;
    }

    const authConfig = this.config ? normalizeAuthConfig(this.config) : null;
    if (!authConfig || authConfig.mode !== 'oidc' || !authConfig.features.cookie_sso) {
      this.lastCookieProbeStatus = null;
      return currentBound;
    }

    const provider = this.getProvider();
    if (!provider?.checkCookieSession) {
      this.lastCookieProbeStatus = null;
      return currentBound;
    }

    const run = (async (): Promise<AuthSsoBoundState> => {
      const result = await provider.checkCookieSession!();
      this.lastCookieProbeStatus = result.status;

      // Guard against concurrent sign-out or session switch while probe was in flight
      if (getAuthToken() !== token || getAuthSsoBound() !== null) {
        return getAuthSsoBound();
      }

      if (result.status === 'authenticated') {
        const tokenSub = parseJwtSubject(token);
        if (!result.subject || result.subject === tokenSub) {
          setAuthSsoBound('1');
          void this.syncSwAuthBridge();
          return '1';
        }
        return null;
      }

      if (result.status === 'unauthenticated' && options?.isStandalone) {
        setAuthSsoBound('0');
        return '0';
      }

      return null;
    })();

    this.probeSsoInFlight = run;
    try {
      return await run;
    } finally {
      if (this.probeSsoInFlight === run) {
        this.probeSsoInFlight = null;
      }
    }
  }

  /**
   * Best-effort revocation of Salawat's local OIDC token/refresh_token via `logout_url`
   * using `credentials: 'omit'` (never touches the browser's IdP session cookie and never
   * sets `salawat_suppress_auto_sso`).
   */
  async revokeLocalTokensOnly(): Promise<void> {
    const accessToken = getAuthToken();
    const refreshToken = getAuthRefreshToken();
    const provider = this.getProvider();
    if (!provider || (!accessToken && !refreshToken)) {
      return;
    }
    await provider
      .logout({
        accessToken,
        refreshToken,
        omitCredentials: true,
      })
      .catch(() => {});
  }

  /**
   * Executes provider logout + best-effort Salawat backend logout for legacy sessions.
   * Caller should set `setAutoSsoSuppressed(true)` and unsubscribe push beforehand.
   */
  async logout(): Promise<void> {
    setAutoSsoSuppressed(true);
    const accessToken = getAuthToken();
    const refreshToken = getAuthRefreshToken();
    const storedProvider = getAuthProvider();
    const provider = this.getProvider();

    if (provider) {
      await provider.logout({ accessToken, refreshToken }).catch(() => {});
    }

    // Ensure legacy opaque sessions are always revoked on Salawat's backend even
    // when the server has migrated to `oidc` mode.
    const isLegacySession =
      storedProvider === 'builtin' ||
      storedProvider === 'dev' ||
      (Boolean(accessToken) && !isJwtToken(accessToken));

    if (this.api && isLegacySession && provider?.id !== 'builtin') {
      await this.api.logout(false);
    }

    savePendingHandoff(null);
    clearPkceTransaction();
  }
}
