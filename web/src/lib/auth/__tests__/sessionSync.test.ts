import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { PublicConfigResponse, UserDto } from '../../../types/api';
import { ApiClient } from '../../api';
import {
  clearAuthTokens,
  getAuthSsoBound,
  getAuthToken,
  isAutoSsoSuppressed,
  setAuthExpiresAt,
  setAuthProvider,
  setAuthRefreshToken,
  setAuthSsoBound,
  setAuthToken,
} from '../../storage';
import { AuthManager, resetAuthProviderRegistry } from '../authManager';
import { base64UrlEncode } from '../pkce';
import {
  COOKIE_SSO_RESUME_DEDUPE_MS,
  COOKIE_SSO_SYNC_THROTTLE_MS,
  SESSION_REVALIDATE_THROTTLE_MS,
  SessionLifecycleSync,
} from '../sessionSync';
import type { AuthSessionTokens } from '../types';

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

const COOKIE_SSO_CONFIG: PublicConfigResponse = {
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
      session_check_url: 'https://auth.example.com/api/session',
      session_token_url: 'https://auth.example.com/api/session/token',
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
      cookie_sso: true,
      native_google: false,
      native_password: false,
      native_register: false,
      builtin_google: false,
      dev_auth: false,
    },
  },
};

const USER_A: UserDto = {
  id: 'user-A',
  email: 'a@example.com',
  display_name: 'User A',
  avatar_url: null,
  location: null,
};

describe('SessionLifecycleSync', () => {
  beforeEach(() => {
    resetAuthProviderRegistry();
    vi.stubGlobal('localStorage', createMemoryStorage());
    vi.stubGlobal('sessionStorage', createMemoryStorage());
  });

  afterEach(() => {
    resetAuthProviderRegistry();
    vi.unstubAllGlobals();
  });

  function setupHarness(opts: {
    fetchImpl: typeof fetch;
    config?: PublicConfigResponse;
    isStandalone?: boolean;
    isOnline?: () => boolean;
    now?: () => number;
  }) {
    const onUnauthorized = vi.fn(() => {
      clearAuthTokens();
    });
    const onAccountSwitched = vi.fn(async (tokens: AuthSessionTokens) => {
      manager.persistTokens(tokens);
    });
    const onUserRefreshed = vi.fn();

    const manager = new AuthManager({
      apiBaseUrl: 'https://api.example.com',
      fetchImpl: opts.fetchImpl,
    });
    const api = new ApiClient({
      baseUrl: 'https://api.example.com',
      getToken: () => manager.getValidAccessToken(),
      refreshToken: (failed) => manager.refreshAccessToken(failed),
      onUnauthorized,
      fetchImpl: opts.fetchImpl,
    });
    manager.setApi(api);
    manager.setConfig(opts.config ?? COOKIE_SSO_CONFIG);

    const sync = new SessionLifecycleSync({
      authManager: manager,
      api,
      isStandalone: opts.isStandalone ?? false,
      isOnline: opts.isOnline ?? (() => true),
      now: opts.now ?? (() => 100_000),
      onUnauthorized,
      onAccountSwitched,
      onUserRefreshed,
    });

    return { manager, api, sync, onUnauthorized, onAccountSwitched, onUserRefreshed };
  }

  it('Case 1: signs out on unauthenticated cookie check, revokes local tokens with credentials: omit, and does NOT suppress auto-SSO', async () => {
    const jwt = makeFakeJwt({ sub: 'user-A', exp: Math.floor(Date.now() / 1000) + 3600 });
    setAuthToken(jwt);
    setAuthRefreshToken('rt-pkce');
    setAuthProvider('oidc');
    setAuthSsoBound('1');

    let logoutCredentials: RequestCredentials | undefined;
    const fetchMock = vi.fn(async (url: RequestInfo | URL, init?: RequestInit) => {
      if (String(url) === 'https://auth.example.com/api/session') {
        return jsonResponse({ authenticated: false });
      }
      if (String(url) === 'https://auth.example.com/api/auth/logout') {
        logoutCredentials = init?.credentials;
        return jsonResponse({ ok: true });
      }
      throw new Error(`Unexpected URL ${String(url)}`);
    });

    const { sync, onUnauthorized } = setupHarness({ fetchImpl: fetchMock as typeof fetch });
    const outcome = await sync.syncOnResume();

    expect(outcome).toBe('cookie_signed_out');
    expect(logoutCredentials).toBe('omit');
    expect(onUnauthorized).toHaveBeenCalledTimes(1);
    expect(getAuthToken()).toBeNull();
    expect(isAutoSsoSuppressed()).toBe(false);
  });

  it('Case 1: switches accounts cleanly when IdP cookie subject differs from current JWT sub', async () => {
    const jwtA = makeFakeJwt({ sub: 'user-A', exp: Math.floor(Date.now() / 1000) + 3600 });
    const jwtB = makeFakeJwt({ sub: 'user-B', exp: Math.floor(Date.now() / 1000) + 3600 });
    setAuthToken(jwtA);
    setAuthRefreshToken('rt-A');
    setAuthProvider('oidc');
    setAuthSsoBound('1');

    let logoutCredentials: RequestCredentials | undefined;
    const fetchMock = vi.fn(async (url: RequestInfo | URL, init?: RequestInit) => {
      if (String(url) === 'https://auth.example.com/api/session') {
        return jsonResponse({ authenticated: true, user: { id: 'user-B' } });
      }
      if (String(url) === 'https://auth.example.com/api/auth/logout') {
        logoutCredentials = init?.credentials;
        return jsonResponse({ ok: true });
      }
      if (String(url) === 'https://auth.example.com/api/session/token') {
        return jsonResponse({ access_token: jwtB, expires_in: 3600 });
      }
      throw new Error(`Unexpected URL ${String(url)}`);
    });

    const { sync, onUnauthorized, onAccountSwitched } = setupHarness({
      fetchImpl: fetchMock as typeof fetch,
    });
    const outcome = await sync.syncOnResume();

    expect(outcome).toBe('cookie_switched');
    expect(logoutCredentials).toBe('omit');
    expect(onUnauthorized).toHaveBeenCalledTimes(1);
    expect(onAccountSwitched).toHaveBeenCalledTimes(1);
    expect(getAuthToken()).toBe(jwtB);
    expect(getAuthSsoBound()).toBe('1');
  });

  it('Case 1: keeps user signed in on indeterminate cookie check and enforces >=10s throttle', async () => {
    const jwt = makeFakeJwt({ sub: 'user-A', exp: Math.floor(Date.now() / 1000) + 3600 });
    setAuthToken(jwt);
    setAuthProvider('oidc');
    setAuthSsoBound('1');

    let now = 50_000;
    const fetchMock = vi.fn(async () => jsonResponse({ error: 'unavailable' }, 503));
    const { sync, onUnauthorized } = setupHarness({
      fetchImpl: fetchMock as typeof fetch,
      now: () => now,
    });

    expect(await sync.syncOnResume()).toBe('cookie_indeterminate');
    expect(onUnauthorized).not.toHaveBeenCalled();
    expect(getAuthToken()).toBe(jwt);
    expect(fetchMock).toHaveBeenCalledTimes(1);

    // Within 10s throttle window -> skipped
    now += COOKIE_SSO_SYNC_THROTTLE_MS - 1;
    expect(await sync.syncOnResume()).toBe('skipped');
    expect(fetchMock).toHaveBeenCalledTimes(1);

    // At >=10s -> allowed again
    now += 1;
    expect(await sync.syncOnResume()).toBe('cookie_indeterminate');
    expect(fetchMock).toHaveBeenCalledTimes(2);
  });

  it('Case 2: runs one-time PKCE binding probe on bootstrap without logging out on unauthenticated', async () => {
    const jwt = makeFakeJwt({ sub: 'user-A', exp: Math.floor(Date.now() / 1000) + 3600 });
    setAuthToken(jwt);
    setAuthRefreshToken('rt-pkce');
    setAuthProvider('oidc');
    setAuthSsoBound(null);

    const fetchMock = vi.fn(async () => jsonResponse({ authenticated: false }));
    const { sync, onUnauthorized } = setupHarness({ fetchImpl: fetchMock as typeof fetch });

    const res = await sync.syncOnBootstrap(COOKIE_SSO_CONFIG.auth!);
    expect(res.token).toBe(jwt);
    expect(onUnauthorized).not.toHaveBeenCalled();
    expect(getAuthSsoBound()).toBeNull();
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it('Case 3: revalidates non-SSO-bound OIDC sessions via GET /api/me with >=30s throttle and swallows 5xx errors', async () => {
    const jwt = makeFakeJwt({ sub: 'user-A', exp: Math.floor(Date.now() / 1000) + 3600 });
    setAuthToken(jwt);
    setAuthRefreshToken('rt-ios');
    setAuthExpiresAt(Date.now() + 3_600_000);
    setAuthProvider('oidc');
    setAuthSsoBound('0');

    let now = 100_000;
    let meStatus = 200;
    const fetchMock = vi.fn(async (url: RequestInfo | URL) => {
      expect(String(url)).toBe('https://api.example.com/api/me');
      if (meStatus === 200) return jsonResponse(USER_A);
      return jsonResponse({ error: 'upstream_down' }, meStatus);
    });

    const { sync, onUnauthorized, onUserRefreshed } = setupHarness({
      fetchImpl: fetchMock as typeof fetch,
      now: () => now,
    });

    // First resume -> 200 OK updates user
    expect(await sync.syncOnResume()).toBe('revalidated');
    expect(onUserRefreshed).toHaveBeenCalledWith(USER_A);
    expect(fetchMock).toHaveBeenCalledTimes(1);

    // Within 30s -> skipped
    now += SESSION_REVALIDATE_THROTTLE_MS - 1;
    expect(await sync.syncOnResume()).toBe('skipped');
    expect(fetchMock).toHaveBeenCalledTimes(1);

    // At >=30s with 503 -> swallowed silently, user stays signed in
    now += 1;
    meStatus = 503;
    expect(await sync.syncOnResume()).toBe('revalidation_failed');
    expect(onUnauthorized).not.toHaveBeenCalled();
    expect(getAuthToken()).toBe(jwt);
  });

  it('Case 3: revokes session cleanly via ApiClient when GET /api/me returns 401 and refresh fails terminally', async () => {
    const jwt = makeFakeJwt({ sub: 'user-A', exp: Math.floor(Date.now() / 1000) + 3600 });
    setAuthToken(jwt);
    setAuthRefreshToken('rt-revoked');
    setAuthExpiresAt(Date.now() + 3_600_000);
    setAuthProvider('oidc');
    setAuthSsoBound('0');

    const fetchMock = vi.fn(async (url: RequestInfo | URL) => {
      if (String(url) === 'https://api.example.com/api/me') {
        return jsonResponse({ error: 'Session revoked' }, 401);
      }
      if (String(url) === 'https://auth.example.com/api/auth/refresh') {
        return jsonResponse({ error: 'invalid_grant' }, 401);
      }
      throw new Error(`Unexpected URL ${String(url)}`);
    });

    const { sync, onUnauthorized } = setupHarness({ fetchImpl: fetchMock as typeof fetch });
    expect(await sync.syncOnResume()).toBe('revalidation_failed');
    expect(onUnauthorized).toHaveBeenCalledTimes(1);
    expect(getAuthToken()).toBeNull();
  });

  it('Case 1 on bootstrap: switches accounts via silent SSO when IdP subject changed', async () => {
    const jwtA = makeFakeJwt({ sub: 'user-A', exp: Math.floor(Date.now() / 1000) + 3600 });
    const jwtB = makeFakeJwt({ sub: 'user-B', exp: Math.floor(Date.now() / 1000) + 3600 });
    setAuthToken(jwtA);
    setAuthRefreshToken('rt-A');
    setAuthProvider('oidc');
    setAuthSsoBound('1');

    const fetchMock = vi.fn(async (url: RequestInfo | URL, init?: RequestInit) => {
      if (String(url) === 'https://auth.example.com/api/session') {
        return jsonResponse({ authenticated: true, user: { id: 'user-B' } });
      }
      if (String(url) === 'https://auth.example.com/api/auth/logout') {
        expect(init?.credentials).toBe('omit');
        return jsonResponse({ ok: true });
      }
      if (String(url) === 'https://auth.example.com/api/session/token') {
        return jsonResponse({ access_token: jwtB, expires_in: 3600 });
      }
      throw new Error(`Unexpected URL ${String(url)}`);
    });

    const { sync, onUnauthorized } = setupHarness({ fetchImpl: fetchMock as typeof fetch });
    const result = await sync.syncOnBootstrap(COOKIE_SSO_CONFIG.auth!);

    expect(result).toEqual({
      token: jwtB,
      signedInViaSilentSso: true,
      skipSilentSso: true,
    });
    expect(onUnauthorized).toHaveBeenCalledTimes(1);
    expect(getAuthToken()).toBe(jwtB);
    expect(getAuthSsoBound()).toBe('1');
  });

  it('deduplicates concurrent syncOnResume calls (rapid visibilitychange + focus) into 1 probe and 1 logout', async () => {
    const jwt = makeFakeJwt({ sub: 'user-A', exp: Math.floor(Date.now() / 1000) + 3600 });
    setAuthToken(jwt);
    setAuthRefreshToken('rt-pkce');
    setAuthProvider('oidc');
    setAuthSsoBound('1');

    let resolveCheck!: (resp: Response) => void;
    let checkCalls = 0;
    let logoutCalls = 0;
    const fetchMock = vi.fn((url: RequestInfo | URL) => {
      if (String(url) === 'https://auth.example.com/api/session') {
        checkCalls += 1;
        return new Promise<Response>((resolve) => {
          resolveCheck = resolve;
        });
      }
      if (String(url) === 'https://auth.example.com/api/auth/logout') {
        logoutCalls += 1;
        return Promise.resolve(jsonResponse({ ok: true }));
      }
      throw new Error(`Unexpected URL ${String(url)}`);
    });

    const { sync, onUnauthorized } = setupHarness({ fetchImpl: fetchMock as typeof fetch });

    const pending = Promise.all([sync.syncOnResume(), sync.syncOnResume()]);
    expect(checkCalls).toBe(1);
    resolveCheck(jsonResponse({ authenticated: false }));

    const outcomes = await pending;
    expect(outcomes).toEqual(['cookie_signed_out', 'skipped']);
    expect(checkCalls).toBe(1);
    expect(logoutCalls).toBe(1);
    expect(onUnauthorized).toHaveBeenCalledTimes(1);
  });

  it('preserves Cookie-SSO throttle immediately after PKCE promotion and after account switch', async () => {
    const jwtA = makeFakeJwt({ sub: 'user-A', exp: Math.floor(Date.now() / 1000) + 3600 });
    const jwtB = makeFakeJwt({ sub: 'user-B', exp: Math.floor(Date.now() / 1000) + 3600 });
    setAuthToken(jwtA);
    setAuthRefreshToken('rt-pkce');
    setAuthProvider('oidc');
    setAuthSsoBound(null);

    let now = 200_000;
    let sessionSub = 'user-A';
    let sessionChecks = 0;
    const fetchMock = vi.fn(async (url: RequestInfo | URL) => {
      if (String(url) === 'https://auth.example.com/api/session') {
        sessionChecks += 1;
        return jsonResponse({ authenticated: true, user: { id: sessionSub } });
      }
      if (String(url) === 'https://auth.example.com/api/auth/logout') {
        return jsonResponse({ ok: true });
      }
      if (String(url) === 'https://auth.example.com/api/session/token') {
        return jsonResponse({ access_token: jwtB, expires_in: 3600 });
      }
      throw new Error(`Unexpected URL ${String(url)}`);
    });

    const { sync } = setupHarness({
      fetchImpl: fetchMock as typeof fetch,
      now: () => now,
    });

    // 1. Bootstrap probes and promotes PKCE null -> '1'
    await sync.syncOnBootstrap(COOKIE_SSO_CONFIG.auth!);
    expect(getAuthSsoBound()).toBe('1');
    expect(sessionChecks).toBe(1);

    // Immediate focus within 10s must be throttled
    now += COOKIE_SSO_SYNC_THROTTLE_MS - 1;
    expect(await sync.syncOnResume()).toBe('skipped');
    expect(sessionChecks).toBe(1);

    // 2. After >=10s, IdP switches to user-B -> account switch succeeds and re-stamps throttle
    now += 1;
    sessionSub = 'user-B';
    expect(await sync.syncOnResume()).toBe('cookie_switched');
    expect(getAuthToken()).toBe(jwtB);
    const checksAfterSwitch = sessionChecks;

    // Immediate focus after account switch must be throttled
    now += COOKIE_SSO_SYNC_THROTTLE_MS - 1;
    expect(await sync.syncOnResume()).toBe('skipped');
    expect(sessionChecks).toBe(checksAfterSwitch);
  });

  it('NEVER runs cookie-SSO sign-out checks for legacy 64-char hex, builtin, dev, or ssoBound === 0 sessions', async () => {
    const fetchMock = vi.fn(async () => jsonResponse({ authenticated: false }));
    const { sync, onUnauthorized } = setupHarness({ fetchImpl: fetchMock as typeof fetch });

    // Legacy 64-char hex token
    setAuthToken('f'.repeat(64));
    expect(await sync.syncOnBootstrap(COOKIE_SSO_CONFIG.auth!)).toEqual({
      token: 'f'.repeat(64),
      signedInViaSilentSso: false,
      skipSilentSso: true,
    });
    expect(await sync.syncOnResume()).toBe('skipped');

    // Explicit dev session
    setAuthToken('d'.repeat(64));
    setAuthProvider('dev');
    setAuthSsoBound('0');
    expect((await sync.syncOnBootstrap(COOKIE_SSO_CONFIG.auth!)).token).toBe('d'.repeat(64));
    expect(await sync.syncOnResume()).toBe('skipped');

    // OIDC JWT with ssoBound === '0' on bootstrap -> never touches session_check_url
    const iosJwt = makeFakeJwt({ sub: 'ios-u', exp: Math.floor(Date.now() / 1000) + 3600 });
    setAuthToken(iosJwt);
    setAuthProvider('oidc');
    setAuthSsoBound('0');
    expect((await sync.syncOnBootstrap(COOKIE_SSO_CONFIG.auth!)).token).toBe(iosJwt);

    expect(fetchMock).not.toHaveBeenCalled();
    expect(onUnauthorized).not.toHaveBeenCalled();
  });

  it('fast <10s tab hide -> return triggers immediate cookie check and sign-out detection while deduping visibilitychange + focus', async () => {
    const jwt = makeFakeJwt({ sub: 'user-A', exp: Math.floor(Date.now() / 1000) + 3600 });
    setAuthToken(jwt);
    setAuthRefreshToken('rt-pkce');
    setAuthProvider('oidc');
    setAuthSsoBound('1');

    let now = 500_000;
    let authenticated = true;
    let sessionChecks = 0;
    let logoutCalls = 0;

    const fetchMock = vi.fn(async (url: RequestInfo | URL, init?: RequestInit) => {
      if (String(url) === 'https://auth.example.com/api/session') {
        sessionChecks += 1;
        return jsonResponse(
          authenticated
            ? { authenticated: true, user: { id: 'user-A' } }
            : { authenticated: false, user: null }
        );
      }
      if (String(url) === 'https://auth.example.com/api/auth/logout') {
        expect(init?.credentials).toBe('omit');
        logoutCalls += 1;
        return jsonResponse({ ok: true });
      }
      throw new Error(`Unexpected URL ${String(url)}`);
    });

    const { sync, onUnauthorized } = setupHarness({
      fetchImpl: fetchMock as typeof fetch,
      now: () => now,
    });

    // 1. Initial bootstrap check succeeds at T=0
    await sync.syncOnBootstrap(COOKIE_SSO_CONFIG.auth!);
    expect(sessionChecks).toBe(1);

    // 2. Without hiding the tab, focus at T+3s stays throttled under the 10s window
    now += 3_000;
    expect(await sync.syncOnResume()).toBe('skipped');
    expect(sessionChecks).toBe(1);

    // 3. User switches away to IdP tab (`notifyTabHidden`) and returns 2s later (still <10s since T=0)
    sync.notifyTabHidden();
    now += 2_000;
    // Rapid visibilitychange + focus firing together (even sequentially after fast resolve) dedupes to 1 call
    expect(await sync.syncOnResume()).toBe('cookie_ok');
    expect(sessionChecks).toBe(2);
    now += 50;
    expect(await sync.syncOnResume()).toBe('skipped');
    expect(sessionChecks).toBe(2);

    // 4. Rapid flicker (< COOKIE_SSO_RESUME_DEDUPE_MS) stays deduped
    sync.notifyTabHidden();
    now += COOKIE_SSO_RESUME_DEDUPE_MS - 200;
    expect(await sync.syncOnResume()).toBe('skipped');
    expect(sessionChecks).toBe(2);

    // 5. User switches to IdP tab, signs out, and returns 2s after last check (<10s) -> immediate sign-out!
    authenticated = false;
    now += 1_000; // now > COOKIE_SSO_RESUME_DEDUPE_MS since T+5s check, still <10s
    expect(await sync.syncOnResume()).toBe('cookie_signed_out');
    expect(sessionChecks).toBe(3);
    expect(logoutCalls).toBe(1);
    expect(onUnauthorized).toHaveBeenCalledTimes(1);
    expect(getAuthToken()).toBeNull();
  });

  it('allows PKCE binding probe to retry on resume after a transient indeterminate error during initial probe', async () => {
    const jwt = makeFakeJwt({ sub: 'user-A', exp: Math.floor(Date.now() / 1000) + 3600 });
    setAuthToken(jwt);
    setAuthRefreshToken('rt-pkce');
    setAuthProvider('oidc');
    setAuthSsoBound(null);

    let now = 300_000;
    let phase: 'indeterminate' | 'authenticated' | 'signed_out' = 'indeterminate';
    let sessionChecks = 0;

    const fetchMock = vi.fn(async (url: RequestInfo | URL) => {
      if (String(url) === 'https://auth.example.com/api/session') {
        sessionChecks += 1;
        if (phase === 'indeterminate') {
          return jsonResponse({ error: 'temporarily_unavailable' }, 503);
        }
        if (phase === 'authenticated') {
          return jsonResponse({ authenticated: true, user: { id: 'user-A' } });
        }
        return jsonResponse({ authenticated: false, user: null });
      }
      if (String(url) === 'https://auth.example.com/api/auth/logout') {
        return jsonResponse({ ok: true });
      }
      throw new Error(`Unexpected URL ${String(url)}`);
    });

    const { sync, onUnauthorized } = setupHarness({
      fetchImpl: fetchMock as typeof fetch,
      now: () => now,
    });

    // 1. Initial bootstrap PKCE probe hits transient 503 (indeterminate) -> does NOT lock out retries
    const bootRes = await sync.syncOnBootstrap(COOKIE_SSO_CONFIG.auth!);
    expect(bootRes.token).toBe(jwt);
    expect(getAuthSsoBound()).toBeNull();
    expect(onUnauthorized).not.toHaveBeenCalled();
    expect(sessionChecks).toBe(1);

    // 2. On next resume when IdP recovers -> retries probe and promotes ssoBound to '1'
    phase = 'authenticated';
    now += 2_000;
    expect(await sync.syncOnResume()).toBe('probed');
    expect(getAuthSsoBound()).toBe('1');
    expect(sessionChecks).toBe(2);

    // 3. Subsequent fast tab switch to IdP sign-out now detects unauthenticated immediately
    phase = 'signed_out';
    sync.notifyTabHidden();
    now += 2_000;
    expect(await sync.syncOnResume()).toBe('cookie_signed_out');
    expect(sessionChecks).toBe(3);
    expect(onUnauthorized).toHaveBeenCalledTimes(1);
    expect(getAuthToken()).toBeNull();
  });
});
