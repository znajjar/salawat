import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { PublicConfigResponse, UserDto } from '../../../types/api';
import { ApiClient, ApiError } from '../../api';
import {
  getAuthRefreshToken,
  getAuthSsoBound,
  getAuthToken,
  isAutoSsoSuppressed,
  setAuthExpiresAt,
  setAuthProvider,
  setAuthRefreshToken,
  setAuthSsoBound,
  setAuthToken,
  setAutoSsoSuppressed,
} from '../../storage';
import {
  AuthManager,
  PENDING_HANDOFF_STORAGE_KEY,
  loadPendingHandoff,
  normalizeAuthConfig,
  registerAuthProvider,
  resetAuthProviderRegistry,
  resolveAuthProvider,
  savePendingHandoff,
  unregisterAuthProvider,
} from '../authManager';
import { BuiltinGoogleProvider } from '../builtinGoogleProvider';
import { ExternalOidcProvider } from '../externalOidcProvider';
import { base64UrlEncode, loadPkceTransaction, savePkceTransaction } from '../pkce';
import { AuthRefreshError, type AuthProvider, type HandoffStartResult } from '../types';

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

function makeFakeJwt(payload: Record<string, unknown>): string {
  const encodeJson = (obj: Record<string, unknown>) =>
    base64UrlEncode(new TextEncoder().encode(JSON.stringify(obj)));
  return `${encodeJson({ alg: 'ES256', typ: 'JWT' })}.${encodeJson(payload)}.sig`;
}

function jsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

const SAMPLE_OIDC_CONFIG: PublicConfigResponse = {
  google_auth_enabled: false,
  dev_auth_enabled: false,
  public_base_url: 'https://app.example.com',
  google_client_id: null,
  auth_base_url: 'https://auth.example.com',
  auth_client_id: 'salawat-web',
  auth: {
    mode: 'oidc',
    provider_name: 'Account',
    issuer: 'https://auth.example.com',
    scopes: 'openid profile email',
    google_client_id: null,
    clients: { web: 'salawat-web', android: 'salawat-android' },
    endpoints: {
      authorize_url: 'https://auth.example.com/oauth/authorize',
      token_url: 'https://auth.example.com/oauth/token',
      refresh_url: 'https://auth.example.com/api/auth/refresh',
      logout_url: 'https://auth.example.com/api/auth/logout',
      handoff_url: 'https://auth.example.com/api/handoff',
      session_check_url: null,
      session_token_url: null,
      native_google_url: null,
      native_login_url: null,
      native_register_url: null,
      account_url: null,
    },
    protocol: {
      token_request_format: 'form',
      refresh_request_format: 'json',
    },
    features: {
      pkce_web: true,
      pkce_android: true,
      pwa_handoff: true,
      cookie_sso: false,
      native_google: false,
      native_password: false,
      native_register: false,
      builtin_google: false,
      dev_auth: false,
    },
  },
};

const SAMPLE_LEGACY_CONFIG: PublicConfigResponse = {
  google_auth_enabled: true,
  dev_auth_enabled: true,
  public_base_url: 'https://app.example.com',
  google_client_id: '123456.apps.googleusercontent.com',
};

const SAMPLE_USER: UserDto = {
  id: 'usr-1',
  email: 'user@example.com',
  display_name: 'Salawat Member',
  avatar_url: 'https://api.dicebear.com/9.x/thumbs/svg?seed=salawat',
  location: {
    latitude: 31.9539,
    longitude: 35.9106,
    timezone: 'Asia/Amman',
    calculation_method: 'jordan_awqaf',
    madhab: 'shafi',
  },
  role: 'member',
  is_owner: false,
};

describe('AuthProvider resolution & custom registration', () => {
  beforeEach(() => {
    resetAuthProviderRegistry();
    vi.stubGlobal('localStorage', createMemoryStorage());
    vi.stubGlobal('sessionStorage', createMemoryStorage());
  });

  afterEach(() => {
    resetAuthProviderRegistry();
    vi.unstubAllGlobals();
  });

  it('resolves ExternalOidcProvider for oidc mode and BuiltinGoogleProvider for builtin/legacy configs', () => {
    const api = new ApiClient({ getToken: () => null });

    const oidcProvider = resolveAuthProvider(SAMPLE_OIDC_CONFIG, api);
    expect(oidcProvider).toBeInstanceOf(ExternalOidcProvider);
    expect(oidcProvider.mode).toBe('oidc');

    const legacyNormalized = normalizeAuthConfig(SAMPLE_LEGACY_CONFIG);
    expect(legacyNormalized.mode).toBe('builtin');
    expect(legacyNormalized.features.builtin_google).toBe(true);
    expect(legacyNormalized.features.dev_auth).toBe(true);

    const builtinProvider = resolveAuthProvider(SAMPLE_LEGACY_CONFIG, api);
    expect(builtinProvider).toBeInstanceOf(BuiltinGoogleProvider);
    expect(builtinProvider.mode).toBe('builtin');
  });

  it('supports registering and unregistering a custom AuthProvider', () => {
    const api = new ApiClient({ getToken: () => null });

    const customProvider: AuthProvider = {
      id: 'custom-sso',
      mode: 'oidc',
      displayName: 'Custom Enterprise SSO',
      startSignIn: async () => {},
      handleCallback: async () => ({
        kind: 'authenticated',
        tokens: { accessToken: 'custom-tok', provider: 'oidc' },
      }),
      logout: async () => {},
    };

    registerAuthProvider({
      id: 'custom-sso',
      matches: (authConfig) => authConfig.issuer === 'https://auth.example.com',
      factory: () => customProvider,
    });

    const resolved = resolveAuthProvider(SAMPLE_OIDC_CONFIG, api);
    expect(resolved.id).toBe('custom-sso');
    expect(resolved.displayName).toBe('Custom Enterprise SSO');

    unregisterAuthProvider('custom-sso');
    const fallback = resolveAuthProvider(SAMPLE_OIDC_CONFIG, api);
    expect(fallback).toBeInstanceOf(ExternalOidcProvider);
  });
});

describe('AuthManager single-flight refresh, hydration & ApiClient 401 handling', () => {
  beforeEach(() => {
    resetAuthProviderRegistry();
    vi.stubGlobal('localStorage', createMemoryStorage());
    vi.stubGlobal('sessionStorage', createMemoryStorage());
  });

  afterEach(() => {
    resetAuthProviderRegistry();
    vi.unstubAllGlobals();
  });

  it('deduplicates concurrent refreshAccessToken calls into a single upstream request', async () => {
    const expiredJwt = makeFakeJwt({ sub: 'u1', exp: Math.floor(Date.now() / 1000) - 60 });
    const freshJwt = makeFakeJwt({ sub: 'u1', exp: Math.floor(Date.now() / 1000) + 900 });

    setAuthToken(expiredJwt);
    setAuthRefreshToken('rt-old');
    setAuthExpiresAt(Date.now() - 60_000);
    setAuthProvider('oidc');

    let resolveRefresh!: (resp: Response) => void;
    const refreshCalls: string[] = [];
    const fetchMock = vi.fn((url: RequestInfo | URL) => {
      refreshCalls.push(String(url));
      return new Promise<Response>((resolve) => {
        resolveRefresh = resolve;
      });
    });

    const manager = new AuthManager({
      apiBaseUrl: 'https://api.example.com',
      fetchImpl: fetchMock as typeof fetch,
    });
    const api = new ApiClient({
      baseUrl: 'https://api.example.com',
      getToken: () => manager.getValidAccessToken(),
      refreshToken: (failed) => manager.refreshAccessToken(failed),
      fetchImpl: fetchMock as typeof fetch,
    });
    manager.setApi(api);
    manager.setConfig(SAMPLE_OIDC_CONFIG);

    const pending = Promise.all([
      manager.refreshAccessToken(expiredJwt),
      manager.refreshAccessToken(expiredJwt),
      manager.refreshAccessToken(expiredJwt),
      manager.refreshAccessToken(expiredJwt),
    ]);

    expect(refreshCalls).toHaveLength(1);
    resolveRefresh(
      jsonResponse({
        access_token: freshJwt,
        refresh_token: 'rt-rotated',
        expires_in: 900,
      })
    );

    const results = await pending;
    expect(results).toEqual([freshJwt, freshJwt, freshJwt, freshJwt]);
    expect(getAuthToken()).toBe(freshJwt);
    expect(getAuthRefreshToken()).toBe('rt-rotated');

    // A late caller presenting the old failed token gets the fresh token without another HTTP request
    const shortCircuited = await manager.refreshAccessToken(expiredJwt);
    expect(shortCircuited).toBe(freshJwt);
    expect(refreshCalls).toHaveLength(1);
  });

  it('retries once on ApiClient 401 after refresh and does not trigger onUnauthorized', async () => {
    const initialJwt = makeFakeJwt({ sub: 'u1', exp: Math.floor(Date.now() / 1000) + 600 });
    const refreshedJwt = makeFakeJwt({ sub: 'u1', exp: Math.floor(Date.now() / 1000) + 1800 });

    setAuthToken(initialJwt);
    setAuthRefreshToken('rt-1');
    setAuthExpiresAt(Date.now() + 600_000);
    setAuthProvider('oidc');

    const onUnauthorized = vi.fn();
    let meAttempts = 0;

    const fetchMock = vi.fn(async (url: RequestInfo | URL, init?: RequestInit) => {
      const target = String(url);
      if (target === 'https://api.example.com/api/me') {
        meAttempts += 1;
        const headers = init?.headers as Record<string, string>;
        if (headers.Authorization === `Bearer ${initialJwt}`) {
          return jsonResponse({ error: 'Token expired' }, 401);
        }
        expect(headers.Authorization).toBe(`Bearer ${refreshedJwt}`);
        return jsonResponse(SAMPLE_USER);
      }
      if (target === 'https://auth.example.com/api/auth/refresh') {
        return jsonResponse({
          access_token: refreshedJwt,
          refresh_token: 'rt-2',
          expires_in: 1800,
        });
      }
      throw new Error(`Unexpected URL ${target}`);
    });

    const manager = new AuthManager({
      apiBaseUrl: 'https://api.example.com',
      fetchImpl: fetchMock as typeof fetch,
    });
    const api = new ApiClient({
      baseUrl: 'https://api.example.com',
      getToken: () => manager.getValidAccessToken(),
      refreshToken: (failed) => manager.refreshAccessToken(failed),
      onUnauthorized,
      fetchImpl: fetchMock as typeof fetch,
    });
    manager.setApi(api);
    manager.setConfig(SAMPLE_OIDC_CONFIG);

    const user = await api.getMe();
    expect(user.id).toBe(SAMPLE_USER.id);
    expect(meAttempts).toBe(2);
    expect(onUnauthorized).not.toHaveBeenCalled();
    expect(getAuthToken()).toBe(refreshedJwt);
    expect(getAuthRefreshToken()).toBe('rt-2');
  });

  it('does NOT call onUnauthorized when refresh fails with transient 503 outage, but DOES call on 401', async () => {
    const activeJwt = makeFakeJwt({ sub: 'u1', exp: Math.floor(Date.now() / 1000) + 600 });
    setAuthToken(activeJwt);
    setAuthRefreshToken('rt-1');
    setAuthExpiresAt(Date.now() + 600_000);
    setAuthProvider('oidc');

    const onUnauthorized = vi.fn();
    let refreshStatus = 503;

    const fetchMock = vi.fn(async (url: RequestInfo | URL) => {
      const target = String(url);
      if (target === 'https://api.example.com/api/me') {
        return jsonResponse({ error: 'Unauthorized' }, 401);
      }
      if (target === 'https://auth.example.com/api/auth/refresh') {
        return jsonResponse({ error: refreshStatus === 503 ? 'upstream_down' : 'invalid_grant' }, refreshStatus);
      }
      throw new Error(`Unexpected URL ${target}`);
    });

    const manager = new AuthManager({
      apiBaseUrl: 'https://api.example.com',
      fetchImpl: fetchMock as typeof fetch,
    });
    const api = new ApiClient({
      baseUrl: 'https://api.example.com',
      getToken: () => manager.getValidAccessToken(),
      refreshToken: (failed) => manager.refreshAccessToken(failed),
      onUnauthorized,
      fetchImpl: fetchMock as typeof fetch,
    });
    manager.setApi(api);
    manager.setConfig(SAMPLE_OIDC_CONFIG);

    // Transient 503: must NOT log user out
    await expect(api.getMe()).rejects.toSatisfy((err: unknown) => {
      expect(err).toBeInstanceOf(ApiError);
      expect((err as ApiError).status).toBe(503);
      return true;
    });
    expect(onUnauthorized).not.toHaveBeenCalled();
    expect(getAuthToken()).toBe(activeJwt);

    // Terminal 401 from refresh endpoint: MUST trigger onUnauthorized
    refreshStatus = 401;
    await expect(api.getMe()).rejects.toSatisfy((err: unknown) => {
      expect(err).toBeInstanceOf(ApiError);
      expect((err as ApiError).status).toBe(401);
      return true;
    });
    expect(onUnauthorized).toHaveBeenCalledTimes(1);
  });

  it('keeps legacy 64-char opaque tokens working with zero refresh requests', async () => {
    const legacyToken = 'a'.repeat(64);
    setAuthToken(legacyToken);

    const onUnauthorized = vi.fn();
    const fetchMock = vi.fn(async () => jsonResponse({ error: 'Session expired' }, 401));

    const manager = new AuthManager({
      apiBaseUrl: 'https://api.example.com',
      fetchImpl: fetchMock as typeof fetch,
    });
    const api = new ApiClient({
      baseUrl: 'https://api.example.com',
      getToken: () => manager.getValidAccessToken(),
      refreshToken: (failed) => manager.refreshAccessToken(failed),
      onUnauthorized,
      fetchImpl: fetchMock as typeof fetch,
    });
    manager.setApi(api);
    manager.setConfig(SAMPLE_LEGACY_CONFIG);

    await expect(api.getMe()).rejects.toBeInstanceOf(ApiError);
    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(onUnauthorized).toHaveBeenCalledTimes(1);
  });

  it('hydrates canonical Salawat UserDto via GET /api/me after external OIDC login', async () => {
    const jwt = makeFakeJwt({ sub: 'ext-1', exp: Math.floor(Date.now() / 1000) + 900 });
    const fetchMock = vi.fn(async (url: RequestInfo | URL, init?: RequestInit) => {
      expect(String(url)).toBe('https://api.example.com/api/me');
      const headers = init?.headers as Record<string, string>;
      expect(headers.Authorization).toBe(`Bearer ${jwt}`);
      return jsonResponse(SAMPLE_USER);
    });

    const manager = new AuthManager({
      apiBaseUrl: 'https://api.example.com',
      fetchImpl: fetchMock as typeof fetch,
    });
    const api = new ApiClient({
      baseUrl: 'https://api.example.com',
      getToken: () => manager.getValidAccessToken(),
      fetchImpl: fetchMock as typeof fetch,
    });
    manager.setApi(api);
    manager.setConfig(SAMPLE_OIDC_CONFIG);

    const hydrated = await manager.hydrateCanonicalUser({
      accessToken: jwt,
      refreshToken: 'rt-new',
      expiresAtMs: Date.now() + 900_000,
      provider: 'oidc',
    });

    expect(hydrated).toEqual(SAMPLE_USER);
    expect(getAuthToken()).toBe(jwt);
    expect(getAuthRefreshToken()).toBe('rt-new');
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it('does NOT call onUnauthorized when config is null and GET /api/config fails transiently for a refreshable session', async () => {
    const activeJwt = makeFakeJwt({ sub: 'u1', exp: Math.floor(Date.now() / 1000) + 600 });
    setAuthToken(activeJwt);
    setAuthRefreshToken('rt-valid');
    setAuthExpiresAt(Date.now() + 600_000);
    setAuthProvider('oidc');

    const onUnauthorized = vi.fn();
    const fetchMock = vi.fn(async (url: RequestInfo | URL) => {
      const target = String(url);
      if (target === 'https://api.example.com/api/me') {
        return jsonResponse({ error: 'Unauthorized' }, 401);
      }
      if (target === 'https://api.example.com/api/config') {
        return jsonResponse({ error: 'Backend temporarily unavailable' }, 503);
      }
      throw new Error(`Unexpected URL ${target}`);
    });

    const manager = new AuthManager({
      apiBaseUrl: 'https://api.example.com',
      fetchImpl: fetchMock as typeof fetch,
    });
    const api = new ApiClient({
      baseUrl: 'https://api.example.com',
      getToken: () => manager.getValidAccessToken(),
      refreshToken: (failed) => manager.refreshAccessToken(failed),
      onUnauthorized,
      fetchImpl: fetchMock as typeof fetch,
    });
    manager.setApi(api);
    // Deliberately leave manager.setConfig unset (null) to simulate startup /api/config outage

    await expect(api.getMe()).rejects.toSatisfy((err: unknown) => {
      expect(err).toBeInstanceOf(ApiError);
      expect((err as ApiError).isNetworkError).toBe(true);
      return true;
    });

    expect(onUnauthorized).not.toHaveBeenCalled();
    expect(getAuthToken()).toBe(activeJwt);
    expect(getAuthRefreshToken()).toBe('rt-valid');
  });

  it('recovers when config is initially null by fetching GET /api/config inside refreshAccessToken', async () => {
    const staleJwt = makeFakeJwt({ sub: 'u1', exp: Math.floor(Date.now() / 1000) + 600 });
    const freshJwt = makeFakeJwt({ sub: 'u1', exp: Math.floor(Date.now() / 1000) + 1800 });
    setAuthToken(staleJwt);
    setAuthRefreshToken('rt-1');
    setAuthExpiresAt(Date.now() + 600_000);
    setAuthProvider('oidc');

    const onUnauthorized = vi.fn();
    const fetchMock = vi.fn(async (url: RequestInfo | URL, init?: RequestInit) => {
      const target = String(url);
      if (target === 'https://api.example.com/api/me') {
        const headers = init?.headers as Record<string, string>;
        if (headers.Authorization === `Bearer ${staleJwt}`) {
          return jsonResponse({ error: 'Expired' }, 401);
        }
        expect(headers.Authorization).toBe(`Bearer ${freshJwt}`);
        return jsonResponse(SAMPLE_USER);
      }
      if (target === 'https://api.example.com/api/config') {
        return jsonResponse(SAMPLE_OIDC_CONFIG);
      }
      if (target === 'https://auth.example.com/api/auth/refresh') {
        return jsonResponse({
          access_token: freshJwt,
          refresh_token: 'rt-2',
          expires_in: 1800,
        });
      }
      throw new Error(`Unexpected URL ${target}`);
    });

    const manager = new AuthManager({
      apiBaseUrl: 'https://api.example.com',
      fetchImpl: fetchMock as typeof fetch,
    });
    const api = new ApiClient({
      baseUrl: 'https://api.example.com',
      getToken: () => manager.getValidAccessToken(),
      refreshToken: (failed) => manager.refreshAccessToken(failed),
      onUnauthorized,
      fetchImpl: fetchMock as typeof fetch,
    });
    manager.setApi(api);
    // Deliberately leave manager.setConfig unset (null)

    const user = await api.getMe();
    expect(user).toEqual(SAMPLE_USER);
    expect(onUnauthorized).not.toHaveBeenCalled();
    expect(getAuthToken()).toBe(freshJwt);
    expect(getAuthRefreshToken()).toBe('rt-2');
  });
});

const SAMPLE_COOKIE_SSO_CONFIG: PublicConfigResponse = {
  ...SAMPLE_OIDC_CONFIG,
  auth: {
    ...SAMPLE_OIDC_CONFIG.auth!,
    endpoints: {
      ...SAMPLE_OIDC_CONFIG.auth!.endpoints,
      session_check_url: 'https://auth.example.com/api/session',
      session_token_url: 'https://auth.example.com/api/session/token',
    },
    features: {
      ...SAMPLE_OIDC_CONFIG.auth!.features,
      cookie_sso: true,
    },
  },
};

describe('AuthManager Cookie-SSO renewal, ssoBound tracking & probeAndBindCookieSso', () => {
  beforeEach(() => {
    resetAuthProviderRegistry();
    vi.stubGlobal('localStorage', createMemoryStorage());
    vi.stubGlobal('sessionStorage', createMemoryStorage());
  });

  afterEach(() => {
    resetAuthProviderRegistry();
    vi.unstubAllGlobals();
  });

  it('proactively and reactively renews Cookie-SSO JWT when refreshToken is null and ssoBound === 1', async () => {
    const nowMs = Date.now();
    const expiringJwt = makeFakeJwt({ sub: 'u-sso', exp: Math.floor((nowMs + 30_000) / 1000) });
    const renewedJwt = makeFakeJwt({ sub: 'u-sso', exp: Math.floor((nowMs + 3_600_000) / 1000) });
    const renewedJwt2 = makeFakeJwt({ sub: 'u-sso', exp: Math.floor((nowMs + 7_200_000) / 1000) });

    setAuthToken(expiringJwt);
    setAuthRefreshToken(null);
    setAuthExpiresAt(nowMs + 30_000);
    setAuthProvider('oidc');
    setAuthSsoBound('1');

    let mintCount = 0;
    let meCalls = 0;
    const onUnauthorized = vi.fn();
    const fetchMock = vi.fn(async (url: RequestInfo | URL, init?: RequestInit) => {
      const target = String(url);
      if (target === 'https://auth.example.com/api/session/token') {
        expect(init?.credentials).toBe('include');
        expect(JSON.parse(String(init?.body))).toEqual({ client_id: 'salawat-web' });
        mintCount += 1;
        return jsonResponse({
          access_token: mintCount === 1 ? renewedJwt : renewedJwt2,
          expires_in: 3600,
        });
      }
      if (target === 'https://api.example.com/api/me') {
        meCalls += 1;
        const authHeader = (init?.headers as Record<string, string>).Authorization;
        if (authHeader === `Bearer ${renewedJwt}`) {
          return jsonResponse({ error: 'Expired' }, 401);
        }
        expect(authHeader).toBe(`Bearer ${renewedJwt2}`);
        return jsonResponse(SAMPLE_USER);
      }
      throw new Error(`Unexpected URL ${target}`);
    });

    const manager = new AuthManager({
      apiBaseUrl: 'https://api.example.com',
      fetchImpl: fetchMock as typeof fetch,
    });
    const api = new ApiClient({
      baseUrl: 'https://api.example.com',
      getToken: () => manager.getValidAccessToken(nowMs),
      refreshToken: (failed) => manager.refreshAccessToken(failed),
      onUnauthorized,
      fetchImpl: fetchMock as typeof fetch,
    });
    manager.setApi(api);
    manager.setConfig(SAMPLE_COOKIE_SSO_CONFIG);

    // 1. Proactive renewal within 60s window
    const proactiveToken = await manager.getValidAccessToken(nowMs);
    expect(proactiveToken).toBe(renewedJwt);
    expect(getAuthToken()).toBe(renewedJwt);
    expect(getAuthRefreshToken()).toBeNull();
    expect(getAuthSsoBound()).toBe('1');
    expect(mintCount).toBe(1);

    // 2. Reactive renewal on 401 via ApiClient
    const user = await api.getMe();
    expect(user).toEqual(SAMPLE_USER);
    expect(mintCount).toBe(2);
    expect(meCalls).toBe(2);
    expect(onUnauthorized).not.toHaveBeenCalled();
    expect(getAuthToken()).toBe(renewedJwt2);
    expect(getAuthSsoBound()).toBe('1');
  });

  it('does NOT renew via Cookie-SSO when ssoBound is 0, null, or autoSsoSuppressed is true', async () => {
    const nowMs = Date.now();
    const expiredJwt = makeFakeJwt({ sub: 'u-1', exp: Math.floor((nowMs - 10_000) / 1000) });
    const fetchMock = vi.fn(async () => jsonResponse({ access_token: 'should-not-happen' }));

    const manager = new AuthManager({
      apiBaseUrl: 'https://api.example.com',
      fetchImpl: fetchMock as typeof fetch,
    });
    const api = new ApiClient({
      baseUrl: 'https://api.example.com',
      getToken: () => manager.getValidAccessToken(nowMs),
      fetchImpl: fetchMock as typeof fetch,
    });
    manager.setApi(api);
    manager.setConfig(SAMPLE_COOKIE_SSO_CONFIG);

    // ssoBound === '0' (handoff / isolated session)
    setAuthToken(expiredJwt);
    setAuthRefreshToken(null);
    setAuthExpiresAt(nowMs - 10_000);
    setAuthProvider('oidc');
    setAuthSsoBound('0');
    expect(await manager.getValidAccessToken(nowMs)).toBe(expiredJwt);
    expect(await manager.refreshAccessToken(expiredJwt)).toBeNull();

    // ssoBound === null (unbound PKCE)
    setAuthSsoBound(null);
    expect(await manager.getValidAccessToken(nowMs)).toBe(expiredJwt);
    expect(await manager.refreshAccessToken(expiredJwt)).toBeNull();

    // ssoBound === '1' but autoSsoSuppressed === true
    setAuthSsoBound('1');
    setAutoSsoSuppressed(true);
    expect(await manager.getValidAccessToken(nowMs)).toBe(expiredJwt);
    expect(await manager.refreshAccessToken(expiredJwt)).toBeNull();

    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('deduplicates concurrent Cookie-SSO renewals and distinguishes transient 503 from terminal 401', async () => {
    const nowMs = Date.now();
    const expiredJwt = makeFakeJwt({ sub: 'u-sso', exp: Math.floor((nowMs - 10_000) / 1000) });
    const freshJwt = makeFakeJwt({ sub: 'u-sso', exp: Math.floor((nowMs + 3_600_000) / 1000) });

    setAuthToken(expiredJwt);
    setAuthRefreshToken(null);
    setAuthExpiresAt(nowMs - 10_000);
    setAuthProvider('oidc');
    setAuthSsoBound('1');

    let resolveMint!: (resp: Response) => void;
    let mintCalls = 0;
    const fetchConcurrent = vi.fn(() => {
      mintCalls += 1;
      return new Promise<Response>((resolve) => {
        resolveMint = resolve;
      });
    });

    const manager = new AuthManager({
      apiBaseUrl: 'https://api.example.com',
      fetchImpl: fetchConcurrent as typeof fetch,
    });
    const api = new ApiClient({
      baseUrl: 'https://api.example.com',
      getToken: () => manager.getValidAccessToken(nowMs),
      refreshToken: (failed) => manager.refreshAccessToken(failed),
      fetchImpl: fetchConcurrent as typeof fetch,
    });
    manager.setApi(api);
    manager.setConfig(SAMPLE_COOKIE_SSO_CONFIG);

    const pending = Promise.all([
      manager.refreshAccessToken(expiredJwt),
      manager.refreshAccessToken(expiredJwt),
      manager.refreshAccessToken(expiredJwt),
    ]);
    expect(mintCalls).toBe(1);
    resolveMint(jsonResponse({ access_token: freshJwt, expires_in: 3600 }));
    expect(await pending).toEqual([freshJwt, freshJwt, freshJwt]);

    // Now verify 503 keeps session alive while 401 triggers onUnauthorized
    const onUnauthorized = vi.fn();
    let mintStatus = 503;
    const fetchOutage = vi.fn(async (url: RequestInfo | URL) => {
      if (String(url) === 'https://api.example.com/api/me') {
        return jsonResponse({ error: 'Expired' }, 401);
      }
      if (String(url) === 'https://auth.example.com/api/session/token') {
        return jsonResponse({ error: 'error' }, mintStatus);
      }
      throw new Error(`Unexpected URL ${String(url)}`);
    });

    const manager2 = new AuthManager({
      apiBaseUrl: 'https://api.example.com',
      fetchImpl: fetchOutage as typeof fetch,
    });
    const api2 = new ApiClient({
      baseUrl: 'https://api.example.com',
      getToken: () => manager2.getValidAccessToken(nowMs),
      refreshToken: (failed) => manager2.refreshAccessToken(failed),
      onUnauthorized,
      fetchImpl: fetchOutage as typeof fetch,
    });
    manager2.setApi(api2);
    manager2.setConfig(SAMPLE_COOKIE_SSO_CONFIG);

    await expect(api2.getMe()).rejects.toBeInstanceOf(ApiError);
    expect(onUnauthorized).not.toHaveBeenCalled();
    expect(getAuthToken()).toBe(freshJwt);

    mintStatus = 401;
    await expect(api2.getMe()).rejects.toBeInstanceOf(ApiError);
    expect(onUnauthorized).toHaveBeenCalledTimes(1);
  });

  it('rejects Cookie-SSO renewal with AuthRefreshError(auth_terminal, 401) on cross-account subject mismatch without persisting User B token or retrying User A request', async () => {
    const nowMs = Date.now();
    const userAJwt = makeFakeJwt({ sub: 'user-A', exp: Math.floor((nowMs + 3_600_000) / 1000) });
    const userBJwt = makeFakeJwt({ sub: 'user-B', exp: Math.floor((nowMs + 3_600_000) / 1000) });

    setAuthToken(userAJwt);
    setAuthRefreshToken(null);
    setAuthExpiresAt(nowMs + 3_600_000);
    setAuthProvider('oidc');
    setAuthSsoBound('1');

    const onUnauthorized = vi.fn(() => {
      setAuthToken(null);
    });
    let meCalls = 0;
    let logoutCalls = 0;

    const fetchMock = vi.fn(async (url: RequestInfo | URL, init?: RequestInit) => {
      const target = String(url);
      if (target === 'https://api.example.com/api/me/logs') {
        meCalls += 1;
        // Must only ever be called once with User A's token — NEVER retried with User B's token
        expect((init?.headers as Record<string, string>).Authorization).toBe(`Bearer ${userAJwt}`);
        return jsonResponse({ error: 'Token revoked' }, 401);
      }
      if (target === 'https://auth.example.com/api/session/token') {
        return jsonResponse({ access_token: userBJwt, expires_in: 3600 });
      }
      if (target === 'https://auth.example.com/api/auth/logout') {
        logoutCalls += 1;
        return jsonResponse({ ok: true });
      }
      throw new Error(`Unexpected URL ${target}`);
    });

    const manager = new AuthManager({
      apiBaseUrl: 'https://api.example.com',
      fetchImpl: fetchMock as typeof fetch,
    });
    const api = new ApiClient({
      baseUrl: 'https://api.example.com',
      getToken: () => manager.getValidAccessToken(nowMs),
      refreshToken: (failed) => manager.refreshAccessToken(failed),
      onUnauthorized,
      fetchImpl: fetchMock as typeof fetch,
    });
    manager.setApi(api);
    manager.setConfig(SAMPLE_COOKIE_SSO_CONFIG);

    // Direct refreshAccessToken rejects with terminal AuthRefreshError and does NOT persist User B's JWT
    await expect(manager.refreshAccessToken(userAJwt)).rejects.toSatisfy((err: unknown) => {
      expect(err).toBeInstanceOf(AuthRefreshError);
      expect((err as AuthRefreshError).kind).toBe('auth_terminal');
      expect((err as AuthRefreshError).isTerminal).toBe(true);
      expect((err as AuthRefreshError).status).toBe(401);
      return true;
    });
    expect(getAuthToken()).toBe(userAJwt);

    // Through ApiClient mutation: aborts without retrying under User B, triggers onUnauthorized, never revokes User B's cookie
    await expect(
      api.logPrayer({ prayer_date: '2026-12-20', prayer: 'fajr', prayed_at: null })
    ).rejects.toSatisfy((err: unknown) => {
      expect(err).toBeInstanceOf(ApiError);
      expect((err as ApiError).status).toBe(401);
      return true;
    });
    expect(meCalls).toBe(1);
    expect(logoutCalls).toBe(0);
    expect(onUnauthorized).toHaveBeenCalledTimes(1);
    expect(getAuthToken()).toBeNull();
  });

  it('tracks ssoBound across trySilentSso (1), pollHandoff (0), builtin/dev (0), and PKCE (null)', async () => {
    const ssoJwt = makeFakeJwt({ sub: 'u-sso', exp: Math.floor(Date.now() / 1000) + 3600 });
    const handoffJwt = makeFakeJwt({ sub: 'u-ios', exp: Math.floor(Date.now() / 1000) + 3600 });

    const fetchMock = vi.fn(async (url: RequestInfo | URL) => {
      const target = String(url);
      if (target === 'https://auth.example.com/api/session') {
        return jsonResponse({ authenticated: true, user: { id: 'u-sso' } });
      }
      if (target === 'https://auth.example.com/api/session/token') {
        return jsonResponse({ access_token: ssoJwt, expires_in: 3600 });
      }
      if (target === 'https://auth.example.com/api/handoff/ho-1') {
        return jsonResponse({ access_token: handoffJwt, refresh_token: 'rt-ios', expires_in: 3600 });
      }
      if (target === 'https://api.example.com/api/me') {
        return jsonResponse(SAMPLE_USER);
      }
      throw new Error(`Unexpected URL ${target}`);
    });

    const manager = new AuthManager({
      apiBaseUrl: 'https://api.example.com',
      fetchImpl: fetchMock as typeof fetch,
    });
    const api = new ApiClient({
      baseUrl: 'https://api.example.com',
      getToken: () => manager.getValidAccessToken(),
      fetchImpl: fetchMock as typeof fetch,
    });
    manager.setApi(api);
    manager.setConfig(SAMPLE_COOKIE_SSO_CONFIG);

    // 1. trySilentSso -> ssoBound = '1'
    const ssoTokens = await manager.trySilentSso();
    expect(ssoTokens?.ssoBound).toBe('1');
    manager.persistTokens(ssoTokens!);
    expect(getAuthSsoBound()).toBe('1');

    // 2. pollHandoff -> ssoBound = '0'
    const poll = await manager.pollHandoff({
      handoffId: 'ho-1',
      pollSecret: 'sec-1',
      loginUrl: 'https://auth.example.com/login',
      expiresAtMs: Date.now() + 60_000,
      provider: 'oidc',
      handoffUrl: 'https://auth.example.com/api/handoff',
    });
    expect(poll.status).toBe('completed');
    if (poll.status === 'completed') {
      expect(poll.tokens.ssoBound).toBe('0');
      await manager.hydrateCanonicalUser(poll.tokens);
      expect(getAuthSsoBound()).toBe('0');
    }

    // 3. builtin / dev -> ssoBound = '0'
    manager.persistTokens({
      accessToken: 'a'.repeat(64),
      refreshToken: null,
      expiresAtMs: null,
      provider: 'builtin',
    });
    expect(getAuthSsoBound()).toBe('0');

    manager.persistTokens({
      accessToken: 'b'.repeat(64),
      refreshToken: null,
      expiresAtMs: null,
      provider: 'dev',
    });
    expect(getAuthSsoBound()).toBe('0');

    // 4. Fresh PKCE tokens -> ssoBound = null
    await manager.hydrateCanonicalUser({
      accessToken: ssoJwt,
      refreshToken: 'rt-pkce',
      expiresAtMs: Date.now() + 3600_000,
      provider: 'oidc',
      ssoBound: null,
    });
    expect(getAuthSsoBound()).toBeNull();
  });

  it('probeAndBindCookieSso promotes null -> 1 on matching subject or missing subject, and NEVER promotes on mismatch/unauthenticated/indeterminate', async () => {
    const pkceJwt = makeFakeJwt({ sub: 'user-A', exp: Math.floor(Date.now() / 1000) + 3600 });

    const runProbe = async (
      sessionResp: () => Promise<Response>,
      options?: { isStandalone?: boolean }
    ) => {
      localStorage.clear();
      setAuthToken(pkceJwt);
      setAuthRefreshToken('rt-pkce');
      setAuthProvider('oidc');
      setAuthSsoBound(null);

      const fetchMock = vi.fn(sessionResp);
      const manager = new AuthManager({
        apiBaseUrl: 'https://api.example.com',
        fetchImpl: fetchMock as typeof fetch,
      });
      const api = new ApiClient({
        baseUrl: 'https://api.example.com',
        getToken: () => manager.getValidAccessToken(),
        fetchImpl: fetchMock as typeof fetch,
      });
      manager.setApi(api);
      manager.setConfig(SAMPLE_COOKIE_SSO_CONFIG);

      const bound = await manager.probeAndBindCookieSso(options);
      return { bound, tokenAfter: getAuthToken(), storedBound: getAuthSsoBound() };
    };

    // Matching subject -> promoted to '1'
    const matchRes = await runProbe(async () =>
      jsonResponse({ authenticated: true, user: { id: 'user-A' } })
    );
    expect(matchRes).toEqual({ bound: '1', tokenAfter: pkceJwt, storedBound: '1' });

    // Authenticated without subject -> promoted to '1'
    const noSubRes = await runProbe(async () => jsonResponse({ authenticated: true }));
    expect(noSubRes).toEqual({ bound: '1', tokenAfter: pkceJwt, storedBound: '1' });

    // Subject mismatch -> stays null, never logs out
    const mismatchRes = await runProbe(async () =>
      jsonResponse({ authenticated: true, user: { id: 'user-B' } })
    );
    expect(mismatchRes).toEqual({ bound: null, tokenAfter: pkceJwt, storedBound: null });

    // Unauthenticated (regular browser / blocked cookies) -> stays null, NEVER logs out
    const unauthRes = await runProbe(async () => jsonResponse({ authenticated: false }));
    expect(unauthRes).toEqual({ bound: null, tokenAfter: pkceJwt, storedBound: null });

    // Unauthenticated in standalone PWA -> marked '0', NEVER logs out
    const standaloneRes = await runProbe(
      async () => jsonResponse({ authenticated: false }),
      { isStandalone: true }
    );
    expect(standaloneRes).toEqual({ bound: '0', tokenAfter: pkceJwt, storedBound: '0' });

    // Indeterminate (503) -> stays null, NEVER logs out
    const indetRes = await runProbe(async () => jsonResponse({ error: 'down' }, 503));
    expect(indetRes).toEqual({ bound: null, tokenAfter: pkceJwt, storedBound: null });
  });

  it('revokeLocalTokensOnly revokes via logout_url with credentials: omit without suppressing auto-SSO', async () => {
    const jwt = makeFakeJwt({ sub: 'u-1', exp: Math.floor(Date.now() / 1000) + 3600 });
    setAuthToken(jwt);
    setAuthRefreshToken('rt-1');
    setAuthProvider('oidc');
    setAuthSsoBound('1');

    let capturedInit: RequestInit | undefined;
    const fetchMock = vi.fn(async (_url: RequestInfo | URL, init?: RequestInit) => {
      capturedInit = init;
      return jsonResponse({ ok: true });
    });

    const manager = new AuthManager({
      apiBaseUrl: 'https://api.example.com',
      fetchImpl: fetchMock as typeof fetch,
    });
    const api = new ApiClient({
      baseUrl: 'https://api.example.com',
      getToken: () => manager.getValidAccessToken(),
      fetchImpl: fetchMock as typeof fetch,
    });
    manager.setApi(api);
    manager.setConfig(SAMPLE_COOKIE_SSO_CONFIG);

    await manager.revokeLocalTokensOnly();
    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(capturedInit?.credentials).toBe('omit');
    expect((capturedInit?.headers as Record<string, string>).Authorization).toBe(`Bearer ${jwt}`);
    expect(JSON.parse(String(capturedInit?.body))).toEqual({ refresh_token: 'rt-1' });
    expect(isAutoSsoSuppressed()).toBe(false);
  });
});

describe('Standalone PWA handoff persistence (localStorage + fallback), prepareHandoff & logout cleanup', () => {
  beforeEach(() => {
    resetAuthProviderRegistry();
    vi.stubGlobal('localStorage', createMemoryStorage());
    vi.stubGlobal('sessionStorage', createMemoryStorage());
  });

  afterEach(() => {
    resetAuthProviderRegistry();
    vi.unstubAllGlobals();
  });

  const sampleHandoff = (expiresAtMs: number): HandoffStartResult => ({
    handoffId: 'ho-ipad-1',
    pollSecret: 'secret-xyz',
    loginUrl: 'https://auth.example.com/login?handoff=ho-ipad-1',
    expiresAtMs,
    provider: 'oidc',
    handoffUrl: 'https://auth.example.com/api/handoff',
  });

  it('persists salawat_oauth_handoff in localStorage, survives sessionStorage eviction, expires cleanly, and clears both storages', () => {
    const now = 1_700_000_000_000;
    const session = sampleHandoff(now + 300_000);

    savePendingHandoff(session);
    expect(localStorage.getItem(PENDING_HANDOFF_STORAGE_KEY)).not.toBeNull();
    expect(sessionStorage.getItem(PENDING_HANDOFF_STORAGE_KEY)).toBeNull();

    // Simulate iPadOS evicting the backgrounded PWA (sessionStorage wiped)
    sessionStorage.clear();
    expect(loadPendingHandoff(now + 60_000)).toEqual(session);

    // At or past expiresAtMs -> returns null and cleans up localStorage
    expect(loadPendingHandoff(now + 300_000)).toBeNull();
    expect(localStorage.getItem(PENDING_HANDOFF_STORAGE_KEY)).toBeNull();

    // Clearing removes from both localStorage and any legacy sessionStorage copy
    savePendingHandoff(session);
    sessionStorage.setItem(PENDING_HANDOFF_STORAGE_KEY, JSON.stringify(session));
    savePendingHandoff(null);
    expect(localStorage.getItem(PENDING_HANDOFF_STORAGE_KEY)).toBeNull();
    expect(sessionStorage.getItem(PENDING_HANDOFF_STORAGE_KEY)).toBeNull();
  });

  it('falls back to sessionStorage when localStorage throws and migrates legacy sessionStorage entries', () => {
    const now = 1_700_000_000_000;
    const session = sampleHandoff(now + 300_000);

    // Legacy sessionStorage entry (including older expiresAt field shape)
    sessionStorage.setItem(
      PENDING_HANDOFF_STORAGE_KEY,
      JSON.stringify({
        handoffId: 'ho-legacy',
        pollSecret: 'sec-legacy',
        expiresAt: now + 120_000,
      })
    );
    expect(loadPendingHandoff(now + 10_000)).toEqual({
      handoffId: 'ho-legacy',
      pollSecret: 'sec-legacy',
      loginUrl: '',
      expiresAtMs: now + 120_000,
      provider: 'builtin',
      handoffUrl: undefined,
    });

    // Expired legacy entry is removed
    expect(loadPendingHandoff(now + 120_000)).toBeNull();
    expect(sessionStorage.getItem(PENDING_HANDOFF_STORAGE_KEY)).toBeNull();

    // Saving to localStorage cleans up any stale legacy sessionStorage entry
    sessionStorage.setItem(PENDING_HANDOFF_STORAGE_KEY, JSON.stringify(session));
    savePendingHandoff(session);
    expect(localStorage.getItem(PENDING_HANDOFF_STORAGE_KEY)).not.toBeNull();
    expect(sessionStorage.getItem(PENDING_HANDOFF_STORAGE_KEY)).toBeNull();

    // Throwing localStorage falls back cleanly to sessionStorage
    const throwingLocalStorage: Storage = {
      get length() {
        return 0;
      },
      clear() {
        throw new Error('QuotaExceededError');
      },
      getItem() {
        throw new Error('SecurityError');
      },
      key() {
        return null;
      },
      removeItem() {
        throw new Error('SecurityError');
      },
      setItem() {
        throw new Error('QuotaExceededError');
      },
    };
    vi.stubGlobal('localStorage', throwingLocalStorage);

    savePendingHandoff(session);
    expect(sessionStorage.getItem(PENDING_HANDOFF_STORAGE_KEY)).not.toBeNull();
    expect(loadPendingHandoff(now + 10_000)).toEqual(session);

    // Expiry cleanup still works in fallback storage
    expect(loadPendingHandoff(now + 300_000)).toBeNull();
    expect(sessionStorage.getItem(PENDING_HANDOFF_STORAGE_KEY)).toBeNull();

    // Clear removes from fallback storage even when localStorage throws
    savePendingHandoff(session);
    savePendingHandoff(null);
    expect(sessionStorage.getItem(PENDING_HANDOFF_STORAGE_KEY)).toBeNull();
  });

  it('prepareHandoff preserves salawat_suppress_auto_sso while startHandoff clears it, and logout cleans up handoff + PKCE state', async () => {
    const fetchMock = vi.fn(async (url: RequestInfo | URL, init?: RequestInit) => {
      const target = String(url);
      if (target === 'https://auth.example.com/api/handoff' && init?.method === 'POST') {
        return jsonResponse({
          handoff_id: 'ho-prep',
          poll_secret: 'sec-prep',
          login_url: 'https://auth.example.com/login?handoff=ho-prep',
          expires_in_seconds: 300,
        });
      }
      if (target === 'https://auth.example.com/api/auth/logout') {
        return jsonResponse({ ok: true });
      }
      throw new Error(`Unexpected URL ${target}`);
    });

    const manager = new AuthManager({
      apiBaseUrl: 'https://api.example.com',
      fetchImpl: fetchMock as typeof fetch,
    });
    const api = new ApiClient({
      baseUrl: 'https://api.example.com',
      getToken: () => manager.getValidAccessToken(),
      fetchImpl: fetchMock as typeof fetch,
    });
    manager.setApi(api);
    manager.setConfig(SAMPLE_OIDC_CONFIG);

    // Background prefetch after sign-out must NOT clear auto-SSO suppression
    setAutoSsoSuppressed(true);
    const prepared = await manager.prepareHandoff();
    expect(prepared.handoffId).toBe('ho-prep');
    expect(isAutoSsoSuppressed()).toBe(true);

    // Explicit startHandoff clears auto-SSO suppression
    await manager.startHandoff();
    expect(isAutoSsoSuppressed()).toBe(false);

    // Logout removes any persisted handoff and PKCE transaction
    const now = Date.now();
    savePendingHandoff(sampleHandoff(now + 300_000));
    savePkceTransaction({
      state: 'st-logout',
      codeVerifier: 'ver-logout',
      redirectUri: 'https://app.example.com/auth/callback',
      tokenUrl: 'https://auth.example.com/oauth/token',
      tokenRequestFormat: 'form',
      clientId: 'salawat-web',
      createdAtMs: now,
    });

    await manager.logout();
    expect(loadPendingHandoff(now)).toBeNull();
    expect(loadPkceTransaction(now)).toBeNull();
    expect(isAutoSsoSuppressed()).toBe(true);
  });
});
