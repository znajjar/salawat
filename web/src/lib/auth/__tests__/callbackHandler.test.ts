import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { PublicConfigResponse, UserDto } from '../../../types/api';
import { ApiClient } from '../../api';
import { BuiltinGoogleProvider } from '../builtinGoogleProvider';
import {
  PREPARED_HANDOFF_LAUNCH_GUARD_MS,
  PREPARED_HANDOFF_MIN_REMAINING_MS,
  decideBuiltinGoogleCallback,
  executeBuiltinGoogleCallback,
  getPreparedHandoffTimerPlan,
  isPreparedHandoffUsable,
} from '../callbackHandler';
import type { HandoffStartResult } from '../types';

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

const SAMPLE_USER: UserDto = {
  id: 'usr-ipad-1',
  email: 'member@example.com',
  display_name: 'Family Member',
  avatar_url: 'https://api.dicebear.com/9.x/thumbs/svg?seed=member',
  location: null,
  role: 'member',
  is_owner: false,
};

const SAMPLE_BUILTIN_CONFIG: PublicConfigResponse = {
  google_auth_enabled: true,
  dev_auth_enabled: false,
  public_base_url: 'https://app.example.com',
  google_client_id: '123456.apps.googleusercontent.com',
  auth: {
    mode: 'builtin',
    provider_name: 'Google',
    issuer: null,
    scopes: 'openid profile email',
    google_client_id: '123456.apps.googleusercontent.com',
    clients: { web: null, android: null },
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
      builtin_google: true,
      dev_auth: false,
    },
  },
};

describe('Built-in Google callback decision & standalone PWA re-entry handling', () => {
  beforeEach(() => {
    vi.stubGlobal('sessionStorage', createMemoryStorage());
    vi.stubGlobal('localStorage', createMemoryStorage());
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('decides direct authentication (never handoff-complete) when state=handoff:<id> lands inside a standalone PWA', () => {
    const decision = decideBuiltinGoogleCallback(
      {
        idToken: 'google-id-token-123',
        state: 'handoff:ho-abc',
        error: null,
        errorDescription: null,
        handoffId: 'ho-abc',
        isValidRedirectState: true,
      },
      true
    );

    expect(decision).toEqual({
      action: 'authenticate-direct',
      idToken: 'google-id-token-123',
      fromStandaloneHandoffReentry: true,
    });
  });

  it('decides handoff completion when state=handoff:<id> lands inside non-standalone Safari / SFSafariViewController', () => {
    const decision = decideBuiltinGoogleCallback(
      {
        idToken: 'google-id-token-123',
        state: 'handoff:ho-abc',
        error: null,
        errorDescription: null,
        handoffId: 'ho-abc',
        isValidRedirectState: true,
      },
      false
    );

    expect(decision).toEqual({
      action: 'complete-handoff',
      handoffId: 'ho-abc',
      idToken: 'google-id-token-123',
    });
  });

  it('handles standard non-handoff redirects, OAuth errors, missing tokens, and state mismatches cleanly', () => {
    expect(
      decideBuiltinGoogleCallback(
        {
          idToken: 'tok-regular',
          state: 'redirect:abc',
          error: null,
          errorDescription: null,
          handoffId: null,
          isValidRedirectState: true,
        },
        false
      )
    ).toEqual({
      action: 'authenticate-direct',
      idToken: 'tok-regular',
      fromStandaloneHandoffReentry: false,
    });

    expect(
      decideBuiltinGoogleCallback(
        {
          idToken: null,
          state: null,
          error: 'access_denied',
          errorDescription: 'User cancelled',
          handoffId: null,
          isValidRedirectState: true,
        },
        true
      )
    ).toEqual({
      action: 'error',
      message: 'User cancelled',
    });

    expect(
      decideBuiltinGoogleCallback(
        {
          idToken: null,
          state: 'handoff:ho-1',
          error: null,
          errorDescription: null,
          handoffId: 'ho-1',
          isValidRedirectState: true,
        },
        true
      )
    ).toEqual({
      action: 'error',
      message: 'No sign-in credentials were returned. Please try signing in again.',
    });

    expect(
      decideBuiltinGoogleCallback(
        {
          idToken: 'tok-bad-state',
          state: 'redirect:tampered',
          error: null,
          errorDescription: null,
          handoffId: null,
          isValidRedirectState: false,
        },
        false
      )
    ).toEqual({
      action: 'error',
      message: 'Sign-in verification state mismatch. Please start sign-in again.',
    });
  });

  it('executeBuiltinGoogleCallback signs in directly via authGoogle and NEVER calls completeAuthHandoff when isStandalone is true', async () => {
    const authGoogle = vi.fn(async (idToken: string) => ({
      token: 'opaque-session-token-standalone',
      user: SAMPLE_USER,
      received: idToken,
    }));
    const completeAuthHandoff = vi.fn(async () => ({
      ok: true,
      user: SAMPLE_USER,
    }));

    const result = await executeBuiltinGoogleCallback({
      api: { authGoogle, completeAuthHandoff },
      hash: '#id_token=google-tok-standalone&state=handoff%3Aho-999',
      search: '',
      isStandalone: true,
    });

    expect(completeAuthHandoff).not.toHaveBeenCalled();
    expect(authGoogle).toHaveBeenCalledTimes(1);
    expect(authGoogle).toHaveBeenCalledWith('google-tok-standalone');
    expect(result).toEqual({
      kind: 'authenticated',
      tokens: {
        accessToken: 'opaque-session-token-standalone',
        refreshToken: null,
        expiresAtMs: null,
        provider: 'builtin',
        ssoBound: '0',
        user: SAMPLE_USER,
      },
      cancelPendingHandoff: true,
    });
  });

  it('executeBuiltinGoogleCallback calls completeAuthHandoff and preserves idToken for Safari fallback when isStandalone is false', async () => {
    const authGoogle = vi.fn(async () => ({
      token: 'should-not-be-called',
      user: SAMPLE_USER,
    }));
    const completeAuthHandoff = vi.fn(async () => ({
      ok: true,
      user: SAMPLE_USER,
    }));

    const result = await executeBuiltinGoogleCallback({
      api: { authGoogle, completeAuthHandoff },
      hash: '#id_token=google-tok-safari&state=handoff%3Aho-888',
      search: '',
      isStandalone: false,
    });

    expect(authGoogle).not.toHaveBeenCalled();
    expect(completeAuthHandoff).toHaveBeenCalledTimes(1);
    expect(completeAuthHandoff).toHaveBeenCalledWith('ho-888', 'google-tok-safari');
    expect(result).toEqual({
      kind: 'handoff-complete',
      user: SAMPLE_USER,
      idToken: 'google-tok-safari',
    });
  });

  it('BuiltinGoogleProvider.handleCallback respects isStandalone=true vs isStandalone=false', async () => {
    const calledUrls: string[] = [];
    const fetchMock = vi.fn(async (url: RequestInfo | URL) => {
      const target = String(url);
      calledUrls.push(target);
      if (target.endsWith('/api/auth/google')) {
        return new Response(
          JSON.stringify({ token: 'direct-tok-1', user: SAMPLE_USER }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        );
      }
      if (target.endsWith('/api/auth/handoff/ho-55/complete')) {
        return new Response(
          JSON.stringify({ ok: true, user: SAMPLE_USER }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        );
      }
      throw new Error(`Unexpected URL ${target}`);
    });

    const api = new ApiClient({
      baseUrl: 'https://api.example.com',
      getToken: () => null,
      fetchImpl: fetchMock as typeof fetch,
    });
    const provider = new BuiltinGoogleProvider({
      config: SAMPLE_BUILTIN_CONFIG,
      authConfig: SAMPLE_BUILTIN_CONFIG.auth!,
      api,
    });

    // Standalone PWA re-entry -> direct auth, zero /complete calls
    const standaloneRes = await provider.handleCallback({
      search: '',
      hash: '#id_token=id-standalone&state=handoff%3Aho-55',
      isStandalone: true,
    });
    expect(standaloneRes.kind).toBe('authenticated');
    expect(calledUrls).toEqual(['https://api.example.com/api/auth/google']);

    // Non-standalone Safari -> completes handoff
    calledUrls.length = 0;
    const safariRes = await provider.handleCallback({
      search: '',
      hash: '#id_token=id-safari&state=handoff%3Aho-55',
      isStandalone: false,
    });
    expect(safariRes).toEqual({ kind: 'handoff-complete', user: SAMPLE_USER });
    expect(calledUrls).toEqual(['https://api.example.com/api/auth/handoff/ho-55/complete']);
  });
});

describe('isPreparedHandoffUsable', () => {
  const now = 1_700_000_000_000;
  const makeSession = (overrides: Partial<HandoffStartResult> = {}): HandoffStartResult => ({
    handoffId: 'ho-ready',
    pollSecret: 'sec-ready',
    loginUrl: 'https://auth.example.com/login?handoff=ho-ready',
    expiresAtMs: now + 300_000,
    provider: 'oidc',
    handoffUrl: 'https://auth.example.com/api/handoff',
    ...overrides,
  });

  it('accepts fresh matching sessions and rejects near-expiry, mismatched, or incomplete sessions', () => {
    expect(isPreparedHandoffUsable(makeSession(), 'oidc', now)).toBe(true);
    expect(isPreparedHandoffUsable(makeSession({ provider: 'builtin' }), 'builtin', now)).toBe(
      true
    );

    // Near expiry (<= 60s remaining) triggers proactive refresh
    expect(
      isPreparedHandoffUsable(
        makeSession({ expiresAtMs: now + PREPARED_HANDOFF_MIN_REMAINING_MS }),
        'oidc',
        now
      )
    ).toBe(false);
    expect(
      isPreparedHandoffUsable(
        makeSession({ expiresAtMs: now + PREPARED_HANDOFF_MIN_REMAINING_MS + 1 }),
        'oidc',
        now
      )
    ).toBe(true);

    // Provider mismatch
    expect(isPreparedHandoffUsable(makeSession({ provider: 'oidc' }), 'builtin', now)).toBe(false);

    // Missing URL / credentials / null
    expect(isPreparedHandoffUsable(makeSession({ loginUrl: '   ' }), 'oidc', now)).toBe(false);
    expect(isPreparedHandoffUsable(makeSession({ handoffId: '' }), 'oidc', now)).toBe(false);
    expect(isPreparedHandoffUsable(null, 'oidc', now)).toBe(false);
  });

  it('getPreparedHandoffTimerPlan schedules proactive refresh for normal TTLs and expire-only (no loop) for short <=60s TTLs', () => {
    // Normal 300s TTL -> refresh at 240s (60s before expiry)
    expect(getPreparedHandoffTimerPlan(makeSession({ expiresAtMs: now + 300_000 }), now)).toEqual({
      action: 'refresh',
      delayMs: 240_000,
    });

    // Short 45s TTL (<= 60s) -> expire-only at 35s (never enters a tight refresh loop)
    expect(getPreparedHandoffTimerPlan(makeSession({ expiresAtMs: now + 45_000 }), now)).toEqual({
      action: 'expire-only',
      delayMs: 35_000,
    });

    // Exact 60s boundary -> expire-only at 50s
    expect(
      getPreparedHandoffTimerPlan(
        makeSession({ expiresAtMs: now + PREPARED_HANDOFF_MIN_REMAINING_MS }),
        now
      )
    ).toEqual({
      action: 'expire-only',
      delayMs: PREPARED_HANDOFF_MIN_REMAINING_MS - PREPARED_HANDOFF_LAUNCH_GUARD_MS,
    });

    // Within 10s launch guard or expired or null -> none
    expect(
      getPreparedHandoffTimerPlan(
        makeSession({ expiresAtMs: now + PREPARED_HANDOFF_LAUNCH_GUARD_MS }),
        now
      )
    ).toEqual({ action: 'none' });
    expect(getPreparedHandoffTimerPlan(makeSession({ expiresAtMs: now - 1_000 }), now)).toEqual({
      action: 'none',
    });
    expect(getPreparedHandoffTimerPlan(null, now)).toEqual({ action: 'none' });
  });
});
