import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { PublicConfigResponse } from '../../../types/api';
import { ApiClient } from '../../api';
import { setAutoSsoSuppressed } from '../../storage';
import {
  ExternalOidcProvider,
  exchangeOidcPkceCallback,
} from '../externalOidcProvider';
import {
  base64UrlEncode,
  computeCodeChallenge,
  loadPkceTransaction,
  savePkceTransaction,
} from '../pkce';
import { mintCookieSsoToken, refreshOidcTokens } from '../refresh';
import { AuthRefreshError } from '../types';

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

function buildOidcConfig(
  overrides: Partial<NonNullable<PublicConfigResponse['auth']>> = {}
): PublicConfigResponse {
  const baseAuth: NonNullable<PublicConfigResponse['auth']> = {
    mode: 'oidc',
    provider_name: 'Single Sign-On',
    issuer: 'https://auth.example.com',
    scopes: 'openid profile email',
    google_client_id: null,
    clients: {
      web: 'salawat-web',
      android: 'salawat-android',
    },
    endpoints: {
      authorize_url: 'https://auth.example.com/oauth/authorize',
      token_url: 'https://auth.example.com/oauth/token',
      refresh_url: 'https://auth.example.com/api/auth/refresh',
      logout_url: 'https://auth.example.com/api/auth/logout',
      handoff_url: 'https://auth.example.com/api/handoff',
      session_check_url: 'https://auth.example.com/api/session',
      session_token_url: 'https://auth.example.com/api/session/token',
      native_google_url: null,
      native_login_url: null,
      native_register_url: null,
      account_url: 'https://auth.example.com/account',
    },
    protocol: {
      token_request_format: 'form',
      refresh_request_format: 'json',
    },
    features: {
      pkce_web: true,
      pkce_android: true,
      pwa_handoff: true,
      cookie_sso: true,
      native_google: false,
      native_password: false,
      native_register: false,
      builtin_google: false,
      dev_auth: false,
    },
  };

  const auth = {
    ...baseAuth,
    ...overrides,
    endpoints: { ...baseAuth.endpoints, ...(overrides.endpoints ?? {}) },
    protocol: { ...baseAuth.protocol, ...(overrides.protocol ?? {}) },
    features: { ...baseAuth.features, ...(overrides.features ?? {}) },
    clients: { ...baseAuth.clients, ...(overrides.clients ?? {}) },
  };

  return {
    google_auth_enabled: false,
    dev_auth_enabled: false,
    public_base_url: 'https://app.example.com',
    google_client_id: null,
    auth_base_url: 'https://auth.example.com',
    auth_client_id: 'salawat-web',
    auth,
  };
}

describe('ExternalOidcProvider & OIDC flows', () => {
  beforeEach(() => {
    vi.stubGlobal('sessionStorage', createMemoryStorage());
    vi.stubGlobal('localStorage', createMemoryStorage());
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('starts PKCE S256 sign-in redirect and persists PkceTransaction before navigating', async () => {
    const config = buildOidcConfig();
    let navigatedUrl = '';
    const provider = new ExternalOidcProvider({
      config,
      authConfig: config.auth!,
      api: new ApiClient({ getToken: () => null }),
      origin: 'https://app.example.com',
      navigate: (url) => {
        navigatedUrl = url;
      },
    });

    await provider.startSignIn();

    const parsed = new URL(navigatedUrl);
    expect(parsed.origin + parsed.pathname).toBe('https://auth.example.com/oauth/authorize');
    expect(parsed.searchParams.get('client_id')).toBe('salawat-web');
    expect(parsed.searchParams.get('redirect_uri')).toBe('https://app.example.com/auth/callback');
    expect(parsed.searchParams.get('response_type')).toBe('code');
    expect(parsed.searchParams.get('code_challenge_method')).toBe('S256');
    expect(parsed.searchParams.get('scope')).toBe('openid profile email');

    const storedTx = loadPkceTransaction();
    expect(storedTx).not.toBeNull();
    expect(storedTx!.state).toBe(parsed.searchParams.get('state'));
    expect(storedTx!.tokenUrl).toBe('https://auth.example.com/oauth/token');
    expect(storedTx!.tokenRequestFormat).toBe('form');
    expect(storedTx!.clientId).toBe('salawat-web');

    const expectedChallenge = await computeCodeChallenge(storedTx!.codeVerifier);
    expect(parsed.searchParams.get('code_challenge')).toBe(expectedChallenge);
  });

  it('exchanges PKCE authorization code in form format without needing serverConfig', async () => {
    savePkceTransaction({
      state: 'state-xyz',
      codeVerifier: 'verifier-secret-123',
      redirectUri: 'https://app.example.com/auth/callback',
      tokenUrl: 'https://auth.example.com/oauth/token',
      tokenRequestFormat: 'form',
      clientId: 'salawat-web',
      createdAtMs: 1_700_000_000_000,
    });

    const issuedJwt = makeFakeJwt({ sub: 'u-123', exp: 1_700_001_000 });
    const fetchMock = vi.fn(async (_url: RequestInfo | URL, init?: RequestInit) => {
      const headers = init?.headers as Record<string, string>;
      expect(headers['Content-Type']).toBe('application/x-www-form-urlencoded');
      const params = new URLSearchParams(String(init?.body));
      expect(params.get('grant_type')).toBe('authorization_code');
      expect(params.get('code')).toBe('auth-code-999');
      expect(params.get('redirect_uri')).toBe('https://app.example.com/auth/callback');
      expect(params.get('client_id')).toBe('salawat-web');
      expect(params.get('code_verifier')).toBe('verifier-secret-123');
      return jsonResponse({
        access_token: issuedJwt,
        refresh_token: 'refresh-init-1',
        expires_in: 900,
      });
    });

    const result = await exchangeOidcPkceCallback({
      search: '?code=auth-code-999&state=state-xyz',
      hash: '',
      fetchImpl: fetchMock as typeof fetch,
      nowMs: 1_700_000_010_000,
    });

    expect(result.kind).toBe('authenticated');
    if (result.kind === 'authenticated') {
      expect(result.tokens.accessToken).toBe(issuedJwt);
      expect(result.tokens.refreshToken).toBe('refresh-init-1');
      expect(result.tokens.expiresAtMs).toBe(1_700_000_010_000 + 900_000);
      expect(result.tokens.provider).toBe('oidc');
    }
    // Transaction must be consumed after exchange
    expect(loadPkceTransaction(1_700_000_010_000)).toBeNull();
  });

  it('exchanges PKCE authorization code in json format and falls back to JWT exp', async () => {
    savePkceTransaction({
      state: 'json-state',
      codeVerifier: 'json-verifier',
      redirectUri: 'https://app.example.com/auth/callback',
      tokenUrl: 'https://auth.example.com/oauth/token',
      tokenRequestFormat: 'json',
      clientId: 'salawat-web',
      createdAtMs: 1_700_000_000_000,
    });

    const issuedJwt = makeFakeJwt({ sub: 'u-json', exp: 1_700_007_200 });
    const fetchMock = vi.fn(async (_url: RequestInfo | URL, init?: RequestInit) => {
      const headers = init?.headers as Record<string, string>;
      expect(headers['Content-Type']).toBe('application/json');
      const parsedBody = JSON.parse(String(init?.body));
      expect(parsedBody).toEqual({
        grant_type: 'authorization_code',
        code: 'code-json',
        redirect_uri: 'https://app.example.com/auth/callback',
        client_id: 'salawat-web',
        code_verifier: 'json-verifier',
      });
      return jsonResponse({ access_token: issuedJwt });
    });

    const result = await exchangeOidcPkceCallback({
      search: '?code=code-json&state=json-state',
      hash: '',
      fetchImpl: fetchMock as typeof fetch,
      nowMs: 1_700_000_010_000,
    });

    expect(result.kind).toBe('authenticated');
    if (result.kind === 'authenticated') {
      expect(result.tokens.accessToken).toBe(issuedJwt);
      expect(result.tokens.refreshToken).toBeNull();
      expect(result.tokens.expiresAtMs).toBe(1_700_007_200_000);
    }
  });

  it('rejects callback state mismatch and clears stored PKCE transaction', async () => {
    savePkceTransaction({
      state: 'expected-state',
      codeVerifier: 'v1',
      redirectUri: 'https://app.example.com/auth/callback',
      tokenUrl: 'https://auth.example.com/oauth/token',
      tokenRequestFormat: 'form',
      clientId: 'salawat-web',
      createdAtMs: Date.now(),
    });

    await expect(
      exchangeOidcPkceCallback({
        search: '?code=abc&state=wrong-state',
        hash: '',
      })
    ).rejects.toThrow(/state mismatch/i);

    expect(loadPkceTransaction()).toBeNull();
  });

  it('refreshes tokens in JSON format with refresh token rotation', async () => {
    const newJwt = makeFakeJwt({ sub: 'u-1', exp: 1_700_009_000 });
    const fetchMock = vi.fn(async (url: RequestInfo | URL, init?: RequestInit) => {
      expect(String(url)).toBe('https://auth.example.com/api/auth/refresh');
      const headers = init?.headers as Record<string, string>;
      expect(headers['Content-Type']).toBe('application/json');
      expect(JSON.parse(String(init?.body))).toEqual({
        refresh_token: 'rt-1',
        client_id: 'salawat-web',
      });
      return jsonResponse({
        access_token: newJwt,
        refresh_token: 'rt-2-rotated',
        expires_in: 600,
      });
    });

    const res = await refreshOidcTokens({
      refreshUrl: 'https://auth.example.com/api/auth/refresh',
      refreshFormat: 'json',
      clientId: 'salawat-web',
      refreshToken: 'rt-1',
      fetchImpl: fetchMock as typeof fetch,
      nowMs: 1_700_000_000_000,
    });

    expect(res.accessToken).toBe(newJwt);
    expect(res.refreshToken).toBe('rt-2-rotated');
    expect(res.expiresAtMs).toBe(1_700_000_600_000);
  });

  it('refreshes tokens in form format and preserves previous refresh token when omitted in response', async () => {
    const newJwt = makeFakeJwt({ sub: 'u-2', exp: 1_700_004_000 });
    const fetchMock = vi.fn(async (_url: RequestInfo | URL, init?: RequestInit) => {
      const headers = init?.headers as Record<string, string>;
      expect(headers['Content-Type']).toBe('application/x-www-form-urlencoded');
      const form = new URLSearchParams(String(init?.body));
      expect(form.get('grant_type')).toBe('refresh_token');
      expect(form.get('refresh_token')).toBe('rt-keep');
      expect(form.get('client_id')).toBe('salawat-web');
      return jsonResponse({ access_token: newJwt });
    });

    const res = await refreshOidcTokens({
      refreshUrl: 'https://auth.example.com/oauth/token',
      refreshFormat: 'form',
      clientId: 'salawat-web',
      refreshToken: 'rt-keep',
      fetchImpl: fetchMock as typeof fetch,
    });

    expect(res.accessToken).toBe(newJwt);
    expect(res.refreshToken).toBe('rt-keep');
    expect(res.expiresAtMs).toBe(1_700_004_000_000);
  });

  it('classifies refresh HTTP 400/401/403 as terminal and HTTP 503/network errors as transient', async () => {
    for (const status of [400, 401, 403]) {
      const fetchTerminal = vi.fn(async () =>
        jsonResponse({ error: 'invalid_grant', error_description: 'Token revoked' }, status)
      );
      await expect(
        refreshOidcTokens({
          refreshUrl: 'https://auth.example.com/api/auth/refresh',
          refreshFormat: 'json',
          refreshToken: 'rt-dead',
          fetchImpl: fetchTerminal as typeof fetch,
        })
      ).rejects.toSatisfy((err: unknown) => {
        expect(err).toBeInstanceOf(AuthRefreshError);
        expect((err as AuthRefreshError).isTerminal).toBe(true);
        expect((err as AuthRefreshError).status).toBe(status);
        return true;
      });
    }

    const fetch503 = vi.fn(async () => jsonResponse({ error: 'temporarily_unavailable' }, 503));
    await expect(
      refreshOidcTokens({
        refreshUrl: 'https://auth.example.com/api/auth/refresh',
        refreshFormat: 'json',
        refreshToken: 'rt-ok',
        fetchImpl: fetch503 as typeof fetch,
      })
    ).rejects.toSatisfy((err: unknown) => {
      expect(err).toBeInstanceOf(AuthRefreshError);
      expect((err as AuthRefreshError).isTerminal).toBe(false);
      expect((err as AuthRefreshError).status).toBe(503);
      return true;
    });

    const fetchOffline = vi.fn(async () => {
      throw new TypeError('Failed to fetch');
    });
    await expect(
      refreshOidcTokens({
        refreshUrl: 'https://auth.example.com/api/auth/refresh',
        refreshFormat: 'json',
        refreshToken: 'rt-ok',
        fetchImpl: fetchOffline as typeof fetch,
      })
    ).rejects.toSatisfy((err: unknown) => {
      expect(err).toBeInstanceOf(AuthRefreshError);
      expect((err as AuthRefreshError).isTerminal).toBe(false);
      expect((err as AuthRefreshError).status).toBe(0);
      return true;
    });
  });

  it('starts and polls external standalone PWA handoff (202 pending -> 200 completed -> 404 expired)', async () => {
    const config = buildOidcConfig();
    const jwt = makeFakeJwt({ sub: 'ios-user', exp: 1_800_000_000 });
    let pollCount = 0;

    const fetchMock = vi.fn(async (url: RequestInfo | URL, init?: RequestInit) => {
      const target = String(url);
      if (target === 'https://auth.example.com/api/handoff' && init?.method === 'POST') {
        expect(JSON.parse(String(init.body))).toEqual({ client_id: 'salawat-web' });
        return jsonResponse({
          handoff_id: 'ho-42',
          poll_secret: 'sec-99',
          login_url: 'https://auth.example.com/login?handoff=ho-42',
          expires_in_seconds: 300,
        });
      }
      if (target === 'https://auth.example.com/api/handoff/ho-42' && init?.method === 'GET') {
        const headers = init.headers as Record<string, string>;
        expect(headers['X-Handoff-Secret']).toBe('sec-99');
        pollCount += 1;
        if (pollCount === 1) {
          return new Response('', { status: 202 });
        }
        if (pollCount === 2) {
          return jsonResponse({
            access_token: jwt,
            refresh_token: 'rt-ios-1',
            expires_in: 1200,
          });
        }
        return jsonResponse({ error: 'expired' }, 404);
      }
      throw new Error(`Unexpected fetch ${target}`);
    });

    const provider = new ExternalOidcProvider({
      config,
      authConfig: config.auth!,
      api: new ApiClient({ getToken: () => null }),
      fetchImpl: fetchMock as typeof fetch,
    });

    const started = await provider.startHandoff();
    expect(started.handoffId).toBe('ho-42');
    expect(started.pollSecret).toBe('sec-99');
    expect(started.loginUrl).toBe('https://auth.example.com/login?handoff=ho-42');
    expect(started.handoffUrl).toBe('https://auth.example.com/api/handoff');

    const p1 = await provider.pollHandoff(started);
    expect(p1).toEqual({ status: 'pending' });

    const p2 = await provider.pollHandoff(started);
    expect(p2.status).toBe('completed');
    if (p2.status === 'completed') {
      expect(p2.tokens.accessToken).toBe(jwt);
      expect(p2.tokens.refreshToken).toBe('rt-ios-1');
      expect(p2.tokens.provider).toBe('oidc');
    }

    const p3 = await provider.pollHandoff(started);
    expect(p3.status).toBe('expired');
  });

  it('performs silent Cookie SSO and respects salawat_suppress_auto_sso flag', async () => {
    const config = buildOidcConfig();
    const ssoJwt = makeFakeJwt({ sub: 'sso-user', exp: 1_900_000_000 });
    const fetchMock = vi.fn(async (url: RequestInfo | URL, init?: RequestInit) => {
      expect(init?.credentials).toBe('include');
      if (String(url) === 'https://auth.example.com/api/session') {
        return jsonResponse({ authenticated: true });
      }
      if (String(url) === 'https://auth.example.com/api/session/token') {
        expect(JSON.parse(String(init?.body))).toEqual({ client_id: 'salawat-web' });
        return jsonResponse({ access_token: ssoJwt, refresh_token: 'rt-sso', expires_in: 900 });
      }
      throw new Error(`Unexpected URL ${String(url)}`);
    });

    const provider = new ExternalOidcProvider({
      config,
      authConfig: config.auth!,
      api: new ApiClient({ getToken: () => null }),
      fetchImpl: fetchMock as typeof fetch,
    });

    const tokens = await provider.trySilentSso();
    expect(tokens).not.toBeNull();
    expect(tokens!.accessToken).toBe(ssoJwt);
    expect(tokens!.refreshToken).toBe('rt-sso');
    expect(tokens!.ssoBound).toBe('1');
    expect(fetchMock).toHaveBeenCalledTimes(2);

    // When suppressed (after explicit sign-out), must not call network at all
    fetchMock.mockClear();
    setAutoSsoSuppressed(true);
    const suppressed = await provider.trySilentSso();
    expect(suppressed).toBeNull();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('calls upstream logout with Bearer + refresh_token and falls back from include to omit on CORS TypeError', async () => {
    const config = buildOidcConfig();
    const calls: Array<{ credentials: RequestCredentials | undefined; auth: string; body: string }> =
      [];

    const fetchMock = vi.fn(async (_url: RequestInfo | URL, init?: RequestInit) => {
      const headers = init?.headers as Record<string, string>;
      calls.push({
        credentials: init?.credentials,
        auth: headers.Authorization,
        body: String(init?.body),
      });
      if (init?.credentials === 'include') {
        throw new TypeError('CORS blocked');
      }
      return jsonResponse({ ok: true });
    });

    const provider = new ExternalOidcProvider({
      config,
      authConfig: config.auth!,
      api: new ApiClient({ getToken: () => null }),
      fetchImpl: fetchMock as typeof fetch,
    });

    await provider.logout({ accessToken: 'jwt-abc', refreshToken: 'rt-xyz' });

    expect(calls).toHaveLength(2);
    expect(calls[0].credentials).toBe('include');
    expect(calls[1].credentials).toBe('omit');
    expect(calls[1].auth).toBe('Bearer jwt-abc');
    expect(JSON.parse(calls[1].body)).toEqual({ refresh_token: 'rt-xyz' });
  });

  it('supports omitCredentials on logout so local revocation does not touch IdP cookies', async () => {
    const config = buildOidcConfig();
    const calls: Array<{ credentials: RequestCredentials | undefined; auth: string }> = [];

    const fetchMock = vi.fn(async (_url: RequestInfo | URL, init?: RequestInit) => {
      const headers = init?.headers as Record<string, string>;
      calls.push({ credentials: init?.credentials, auth: headers.Authorization });
      return jsonResponse({ ok: true });
    });

    const provider = new ExternalOidcProvider({
      config,
      authConfig: config.auth!,
      api: new ApiClient({ getToken: () => null }),
      fetchImpl: fetchMock as typeof fetch,
    });

    await provider.logout({
      accessToken: 'jwt-local',
      refreshToken: 'rt-local',
      omitCredentials: true,
    });

    expect(calls).toHaveLength(1);
    expect(calls[0].credentials).toBe('omit');
    expect(calls[0].auth).toBe('Bearer jwt-local');
  });

  it('checkCookieSession handles authenticated (with subject extraction), unauthenticated (false/401), and indeterminate (5xx/network/malformed)', async () => {
    const config = buildOidcConfig();

    const makeProvider = (fetchImpl: typeof fetch, cfg: PublicConfigResponse = config) =>
      new ExternalOidcProvider({
        config: cfg,
        authConfig: cfg.auth!,
        api: new ApiClient({ getToken: () => null }),
        fetchImpl,
      });

    // 200 authenticated with user.id
    const fetchUserId = vi.fn(async (url: RequestInfo | URL, init?: RequestInit) => {
      expect(String(url)).toBe('https://auth.example.com/api/session');
      expect(init?.method).toBe('GET');
      expect(init?.credentials).toBe('include');
      expect((init?.headers as Record<string, string>).Accept).toBe('application/json');
      return jsonResponse({ authenticated: true, user: { id: 'usr-100', sub: 'ignored' } });
    });
    expect(await makeProvider(fetchUserId as typeof fetch).checkCookieSession()).toEqual({
      status: 'authenticated',
      subject: 'usr-100',
    });

    // 200 authenticated with user.sub fallback
    const fetchUserSub = vi.fn(async () =>
      jsonResponse({ authenticated: true, user: { sub: 'sub-200' } })
    );
    expect(await makeProvider(fetchUserSub as typeof fetch).checkCookieSession()).toEqual({
      status: 'authenticated',
      subject: 'sub-200',
    });

    // 200 authenticated with top-level sub fallback
    const fetchTopSub = vi.fn(async () => jsonResponse({ authenticated: true, sub: 'top-300' }));
    expect(await makeProvider(fetchTopSub as typeof fetch).checkCookieSession()).toEqual({
      status: 'authenticated',
      subject: 'top-300',
    });

    // 200 authenticated with no subject
    const fetchNoSub = vi.fn(async () => jsonResponse({ authenticated: true }));
    expect(await makeProvider(fetchNoSub as typeof fetch).checkCookieSession()).toEqual({
      status: 'authenticated',
    });

    // 200 authenticated: false -> unauthenticated
    const fetchFalse = vi.fn(async () => jsonResponse({ authenticated: false }));
    expect(await makeProvider(fetchFalse as typeof fetch).checkCookieSession()).toEqual({
      status: 'unauthenticated',
    });

    // 401 -> unauthenticated
    const fetch401 = vi.fn(async () => jsonResponse({ error: 'unauthorized' }, 401));
    expect(await makeProvider(fetch401 as typeof fetch).checkCookieSession()).toEqual({
      status: 'unauthenticated',
    });

    // 503 -> indeterminate
    const fetch503 = vi.fn(async () => jsonResponse({ error: 'down' }, 503));
    expect(await makeProvider(fetch503 as typeof fetch).checkCookieSession()).toEqual({
      status: 'indeterminate',
    });

    // Network / CORS failure -> indeterminate
    const fetchNetworkErr = vi.fn(async () => {
      throw new TypeError('Failed to fetch');
    });
    expect(await makeProvider(fetchNetworkErr as typeof fetch).checkCookieSession()).toEqual({
      status: 'indeterminate',
    });

    // Malformed non-JSON body -> indeterminate
    const fetchMalformed = vi.fn(async () => new Response('<html>502</html>', { status: 200 }));
    expect(await makeProvider(fetchMalformed as typeof fetch).checkCookieSession()).toEqual({
      status: 'indeterminate',
    });

    // Missing authenticated boolean -> indeterminate
    const fetchMissingFlag = vi.fn(async () => jsonResponse({ ok: true }));
    expect(await makeProvider(fetchMissingFlag as typeof fetch).checkCookieSession()).toEqual({
      status: 'indeterminate',
    });

    // Disabled cookie_sso -> indeterminate without calling fetch
    const noCookieCfg = buildOidcConfig({
      features: { ...config.auth!.features, cookie_sso: false },
    });
    const fetchShouldNotRun = vi.fn(async () => jsonResponse({ authenticated: false }));
    expect(
      await makeProvider(fetchShouldNotRun as typeof fetch, noCookieCfg).checkCookieSession()
    ).toEqual({ status: 'indeterminate' });
    expect(fetchShouldNotRun).not.toHaveBeenCalled();
  });

  it('mintCookieSsoToken mints tokens on 200 and maps 400/401/403 to auth_terminal vs 5xx/network to transient', async () => {
    const freshJwt = makeFakeJwt({ sub: 'u-sso', exp: 1_700_003_600 });
    const fetchOk = vi.fn(async (url: RequestInfo | URL, init?: RequestInit) => {
      expect(String(url)).toBe('https://auth.example.com/api/session/token');
      expect(init?.method).toBe('POST');
      expect(init?.credentials).toBe('include');
      expect((init?.headers as Record<string, string>)['Content-Type']).toBe('application/json');
      expect(JSON.parse(String(init?.body))).toEqual({ client_id: 'salawat-web' });
      return jsonResponse({ access_token: freshJwt, expires_in: 3600 });
    });

    const minted = await mintCookieSsoToken({
      sessionTokenUrl: 'https://auth.example.com/api/session/token',
      clientId: 'salawat-web',
      fetchImpl: fetchOk as typeof fetch,
      nowMs: 1_700_000_000_000,
    });
    expect(minted).toEqual({
      accessToken: freshJwt,
      refreshToken: null,
      expiresAtMs: 1_700_003_600_000,
      provider: 'oidc',
      ssoBound: '1',
    });

    // Terminal 400 / 401 / 403
    for (const status of [400, 401, 403]) {
      const fetchTerminal = vi.fn(async () =>
        jsonResponse({ error: 'session_expired' }, status)
      );
      await expect(
        mintCookieSsoToken({
          sessionTokenUrl: 'https://auth.example.com/api/session/token',
          clientId: 'salawat-web',
          fetchImpl: fetchTerminal as typeof fetch,
        })
      ).rejects.toSatisfy((err: unknown) => {
        expect(err).toBeInstanceOf(AuthRefreshError);
        expect((err as AuthRefreshError).kind).toBe('auth_terminal');
        expect((err as AuthRefreshError).isTerminal).toBe(true);
        expect((err as AuthRefreshError).status).toBe(status);
        return true;
      });
    }

    // Transient 503
    const fetch503 = vi.fn(async () => jsonResponse({ error: 'unavailable' }, 503));
    await expect(
      mintCookieSsoToken({
        sessionTokenUrl: 'https://auth.example.com/api/session/token',
        clientId: 'salawat-web',
        fetchImpl: fetch503 as typeof fetch,
      })
    ).rejects.toSatisfy((err: unknown) => {
      expect(err).toBeInstanceOf(AuthRefreshError);
      expect((err as AuthRefreshError).kind).toBe('transient');
      expect((err as AuthRefreshError).isTerminal).toBe(false);
      expect((err as AuthRefreshError).status).toBe(503);
      return true;
    });

    // Transient network error
    const fetchOffline = vi.fn(async () => {
      throw new TypeError('Failed to fetch');
    });
    await expect(
      mintCookieSsoToken({
        sessionTokenUrl: 'https://auth.example.com/api/session/token',
        clientId: 'salawat-web',
        fetchImpl: fetchOffline as typeof fetch,
      })
    ).rejects.toSatisfy((err: unknown) => {
      expect(err).toBeInstanceOf(AuthRefreshError);
      expect((err as AuthRefreshError).kind).toBe('transient');
      expect((err as AuthRefreshError).status).toBe(0);
      return true;
    });
  });

  it('never triggers WebIDL Illegal invocation on native global fetch or injected strict fetch across all ExternalOidcProvider methods', async () => {
    const config = buildOidcConfig();
    const ssoJwt = makeFakeJwt({ sub: 'webidl-user', exp: 1_900_000_000 });
    const refreshedJwt = makeFakeJwt({ sub: 'webidl-user', exp: 1_900_003_600 });
    const callbackJwt = makeFakeJwt({ sub: 'webidl-user', exp: 1_900_007_200 });
    const handoffJwt = makeFakeJwt({ sub: 'webidl-user', exp: 1_900_010_800 });

    const createStrictWebIdlFetch = (calledUrls: string[]): typeof fetch => {
      return function strictFetch(
        this: unknown,
        input: RequestInfo | URL,
        init?: RequestInit
      ): Promise<Response> {
        if (this !== undefined && this !== globalThis) {
          throw new TypeError("Failed to execute 'fetch' on 'Window': Illegal invocation");
        }
        const url = String(input);
        calledUrls.push(`${init?.method ?? 'GET'} ${url}`);

        if (url === 'https://auth.example.com/api/session') {
          return Promise.resolve(jsonResponse({ authenticated: true, user: { id: 'webidl-user' } }));
        }
        if (url === 'https://auth.example.com/api/session/token') {
          return Promise.resolve(jsonResponse({ access_token: ssoJwt, expires_in: 900 }));
        }
        if (url === 'https://auth.example.com/api/auth/logout') {
          return Promise.resolve(jsonResponse({ ok: true }));
        }
        if (url === 'https://auth.example.com/api/handoff' && init?.method === 'POST') {
          return Promise.resolve(
            jsonResponse({
              handoff_id: 'ho-webidl',
              poll_secret: 'sec-webidl',
              login_url: 'https://auth.example.com/login?handoff=ho-webidl',
              expires_in_seconds: 300,
            })
          );
        }
        if (url === 'https://auth.example.com/api/handoff/ho-webidl' && init?.method === 'GET') {
          return Promise.resolve(
            jsonResponse({
              access_token: handoffJwt,
              refresh_token: 'rt-handoff',
              expires_in: 900,
            })
          );
        }
        if (url === 'https://auth.example.com/oauth/token') {
          return Promise.resolve(
            jsonResponse({
              access_token: callbackJwt,
              refresh_token: 'rt-callback',
              expires_in: 900,
            })
          );
        }
        if (url === 'https://auth.example.com/api/auth/refresh') {
          return Promise.resolve(
            jsonResponse({
              access_token: refreshedJwt,
              refresh_token: 'rt-refreshed',
              expires_in: 900,
            })
          );
        }
        return Promise.reject(new Error(`Unexpected URL ${url}`));
      } as typeof fetch;
    };

    for (const mode of ['global-default', 'explicit-fetchImpl'] as const) {
      const calledUrls: string[] = [];
      const strictFetch = createStrictWebIdlFetch(calledUrls);

      if (mode === 'global-default') {
        vi.stubGlobal('fetch', strictFetch);
      }

      const provider = new ExternalOidcProvider({
        config,
        authConfig: config.auth!,
        api: new ApiClient({ getToken: () => null }),
        ...(mode === 'explicit-fetchImpl' ? { fetchImpl: strictFetch } : {}),
      });

      // 1. checkCookieSession
      expect(await provider.checkCookieSession()).toEqual({
        status: 'authenticated',
        subject: 'webidl-user',
      });

      // 2. trySilentSso (calls checkCookieSession + mintCookieSsoToken)
      setAutoSsoSuppressed(false);
      const silent = await provider.trySilentSso();
      expect(silent?.accessToken).toBe(ssoJwt);
      expect(silent?.ssoBound).toBe('1');

      // 3. logout (credentialed + omitCredentials)
      await provider.logout({ accessToken: ssoJwt, refreshToken: 'rt-1' });
      await provider.logout({
        accessToken: ssoJwt,
        refreshToken: 'rt-1',
        omitCredentials: true,
      });

      // 4. startHandoff
      const started = await provider.startHandoff();
      expect(started.handoffId).toBe('ho-webidl');

      // 5. pollHandoff
      const polled = await provider.pollHandoff(started);
      expect(polled.status).toBe('completed');
      if (polled.status === 'completed') {
        expect(polled.tokens.accessToken).toBe(handoffJwt);
      }

      // 6. handleCallback
      savePkceTransaction({
        state: 'webidl-state',
        codeVerifier: 'webidl-verifier',
        redirectUri: 'https://app.example.com/auth/callback',
        tokenUrl: 'https://auth.example.com/oauth/token',
        tokenRequestFormat: 'form',
        clientId: 'salawat-web',
        createdAtMs: Date.now(),
      });
      const cb = await provider.handleCallback({
        search: '?code=webidl-code&state=webidl-state',
        hash: '',
      });
      expect(cb.kind).toBe('authenticated');
      if (cb.kind === 'authenticated') {
        expect(cb.tokens.accessToken).toBe(callbackJwt);
      }

      // 7. refreshAccessToken
      const refreshed = await provider.refreshAccessToken('rt-1');
      expect(refreshed.accessToken).toBe(refreshedJwt);
      expect(refreshed.refreshToken).toBe('rt-refreshed');

      // Verify every single upstream request actually fired (none swallowed by Illegal invocation)
      expect(calledUrls).toEqual([
        'GET https://auth.example.com/api/session',
        'GET https://auth.example.com/api/session',
        'POST https://auth.example.com/api/session/token',
        'POST https://auth.example.com/api/auth/logout',
        'POST https://auth.example.com/api/auth/logout',
        'POST https://auth.example.com/api/handoff',
        'GET https://auth.example.com/api/handoff/ho-webidl',
        'POST https://auth.example.com/oauth/token',
        'POST https://auth.example.com/api/auth/refresh',
      ]);
    }
  });
});
