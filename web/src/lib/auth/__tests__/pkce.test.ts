import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import {
  PKCE_TX_STORAGE_KEY,
  base64UrlEncode,
  clearPkceTransaction,
  computeCodeChallenge,
  computeExpiresAtMs,
  generateCodeVerifier,
  generateState,
  loadPkceTransaction,
  parseJwtExpiryMs,
  parseJwtSubject,
  savePkceTransaction,
} from '../pkce';
import {
  clearAuthStorage,
  clearAuthTokens,
  getAuthExpiresAt,
  getAuthProvider,
  getAuthRefreshToken,
  getAuthSsoBound,
  getAuthToken,
  getPendingInviteCode,
  getThemeMode,
  getTimeFormatMode,
  isAutoSsoSuppressed,
  isJwtToken,
  setAuthExpiresAt,
  setAuthProvider,
  setAuthRefreshToken,
  setAuthSsoBound,
  setAuthToken,
  setAutoSsoSuppressed,
  setPendingInviteCode,
  setThemeMode,
  setTimeFormatMode,
} from '../../storage';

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
  return `${encodeJson({ alg: 'ES256', typ: 'JWT' })}.${encodeJson(payload)}.signature_segment`;
}

describe('PKCE & JWT utilities', () => {
  beforeEach(() => {
    vi.stubGlobal('sessionStorage', createMemoryStorage());
    vi.stubGlobal('localStorage', createMemoryStorage());
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('generates cryptographically random URL-safe code_verifier (43-64 chars)', () => {
    const v1 = generateCodeVerifier();
    const v2 = generateCodeVerifier();
    const vShort = generateCodeVerifier(32);

    expect(v1.length).toBeGreaterThanOrEqual(43);
    expect(v1.length).toBeLessThanOrEqual(64);
    expect(v1).toMatch(/^[A-Za-z0-9_-]+$/);
    expect(v1).not.toBe(v2);

    expect(vShort.length).toBe(43);
    expect(vShort).toMatch(/^[A-Za-z0-9_-]+$/);
  });

  it('computes RFC 7636 S256 code_challenge matching the official test vector', async () => {
    // RFC 7636 Appendix B test vector
    const verifier = 'dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk';
    const expectedChallenge = 'E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM';

    const challenge = await computeCodeChallenge(verifier);
    expect(challenge).toBe(expectedChallenge);
  });

  it('generates random URL-safe OAuth state strings', () => {
    const s1 = generateState();
    const s2 = generateState();
    expect(s1.length).toBeGreaterThanOrEqual(22);
    expect(s1).toMatch(/^[A-Za-z0-9_-]+$/);
    expect(s1).not.toBe(s2);
  });

  it('parses JWT exp claim into milliseconds and handles non-JWT / malformed inputs safely', () => {
    const jwt = makeFakeJwt({ sub: 'user-1', name: 'Amina أمينة', exp: 1_800_000_000 });
    expect(parseJwtExpiryMs(jwt)).toBe(1_800_000_000_000);

    const noExpJwt = makeFakeJwt({ sub: 'user-1' });
    expect(parseJwtExpiryMs(noExpJwt)).toBeNull();

    // Legacy 64-char hex session token
    expect(parseJwtExpiryMs('a'.repeat(64))).toBeNull();
    expect(parseJwtExpiryMs('not.a.valid-base64-json')).toBeNull();
    expect(parseJwtExpiryMs(null)).toBeNull();
    expect(parseJwtExpiryMs('')).toBeNull();
  });

  it('parses JWT sub claim cleanly and returns null for missing/malformed/non-JWT tokens', () => {
    const validJwt = makeFakeJwt({ sub: 'usr_01ABC', name: 'Amina أمينة' });
    expect(parseJwtSubject(validJwt)).toBe('usr_01ABC');

    const paddedSubJwt = makeFakeJwt({ sub: '  user-42  ' });
    expect(parseJwtSubject(paddedSubJwt)).toBe('user-42');

    const unicodeSubJwt = makeFakeJwt({ sub: 'مستخدم-1' });
    expect(parseJwtSubject(unicodeSubJwt)).toBe('مستخدم-1');

    expect(parseJwtSubject(makeFakeJwt({ sub: '   ' }))).toBeNull();
    expect(parseJwtSubject(makeFakeJwt({ sub: 12345 }))).toBeNull();
    expect(parseJwtSubject(makeFakeJwt({ email: 'a@example.com' }))).toBeNull();
    expect(parseJwtSubject('a'.repeat(64))).toBeNull();
    expect(parseJwtSubject('not.a.valid-base64-json')).toBeNull();
    expect(parseJwtSubject('only.two')).toBeNull();
    expect(parseJwtSubject('a..c')).toBeNull();
    expect(parseJwtSubject(null)).toBeNull();
    expect(parseJwtSubject(undefined)).toBeNull();
    expect(parseJwtSubject('')).toBeNull();
  });

  it('computes expiresAtMs from expires_in with fallback to JWT exp', () => {
    const now = 1_700_000_000_000;
    const jwt = makeFakeJwt({ sub: 'u1', exp: 1_700_003_600 });

    expect(computeExpiresAtMs(900, jwt, now)).toBe(now + 900_000);
    expect(computeExpiresAtMs('600', jwt, now)).toBe(now + 600_000);
    expect(computeExpiresAtMs(undefined, jwt, now)).toBe(1_700_003_600_000);
    expect(computeExpiresAtMs(0, jwt, now)).toBe(1_700_003_600_000);
    expect(computeExpiresAtMs(undefined, 'a'.repeat(64), now)).toBeNull();
  });

  it('persists, loads, expires, and clears PKCE transactions in localStorage (surviving sessionStorage eviction)', () => {
    const now = 1_700_000_000_000;
    const tx = {
      state: 'state-123',
      codeVerifier: 'verifier-abc',
      redirectUri: 'https://app.example.com/auth/callback',
      tokenUrl: 'https://auth.example.com/oauth/token',
      tokenRequestFormat: 'form' as const,
      clientId: 'salawat-web',
      createdAtMs: now,
    };

    savePkceTransaction(tx);
    expect(localStorage.getItem(PKCE_TX_STORAGE_KEY)).not.toBeNull();
    expect(sessionStorage.getItem(PKCE_TX_STORAGE_KEY)).toBeNull();

    // Simulate iPadOS evicting the backgrounded PWA (sessionStorage wiped)
    sessionStorage.clear();
    expect(loadPkceTransaction(now + 60_000)).toEqual(tx);

    // Expired after 15 minutes -> returns null and cleans up localStorage
    expect(loadPkceTransaction(now + 16 * 60_000)).toBeNull();
    expect(localStorage.getItem(PKCE_TX_STORAGE_KEY)).toBeNull();
    expect(sessionStorage.getItem(PKCE_TX_STORAGE_KEY)).toBeNull();

    // Clearing removes from both localStorage and any legacy sessionStorage copy
    savePkceTransaction(tx);
    sessionStorage.setItem(PKCE_TX_STORAGE_KEY, JSON.stringify(tx));
    clearPkceTransaction();
    expect(localStorage.getItem(PKCE_TX_STORAGE_KEY)).toBeNull();
    expect(sessionStorage.getItem(PKCE_TX_STORAGE_KEY)).toBeNull();
    expect(loadPkceTransaction(now)).toBeNull();
  });

  it('falls back gracefully to sessionStorage when localStorage throws and migrates legacy sessionStorage entries', () => {
    const now = 1_700_000_000_000;
    const tx = {
      state: 'state-fallback',
      codeVerifier: 'verifier-fallback',
      redirectUri: 'https://app.example.com/auth/callback',
      tokenUrl: 'https://auth.example.com/oauth/token',
      tokenRequestFormat: 'json' as const,
      clientId: 'salawat-web',
      createdAtMs: now,
    };

    // 1. Legacy sessionStorage migration when localStorage is empty
    sessionStorage.setItem(PKCE_TX_STORAGE_KEY, JSON.stringify(tx));
    expect(loadPkceTransaction(now + 30_000)).toEqual(tx);

    // Expired legacy sessionStorage entry is cleaned up
    expect(loadPkceTransaction(now + 16 * 60_000)).toBeNull();
    expect(sessionStorage.getItem(PKCE_TX_STORAGE_KEY)).toBeNull();

    // Saving a new transaction to localStorage removes any stale legacy sessionStorage copy
    sessionStorage.setItem(PKCE_TX_STORAGE_KEY, JSON.stringify({ ...tx, state: 'stale' }));
    savePkceTransaction(tx);
    expect(localStorage.getItem(PKCE_TX_STORAGE_KEY)).not.toBeNull();
    expect(sessionStorage.getItem(PKCE_TX_STORAGE_KEY)).toBeNull();

    // 2. Graceful fallback to sessionStorage when localStorage throws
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

    savePkceTransaction(tx);
    expect(sessionStorage.getItem(PKCE_TX_STORAGE_KEY)).not.toBeNull();
    expect(loadPkceTransaction(now + 10_000)).toEqual(tx);

    // Expiry cleanup still works in fallback storage
    expect(loadPkceTransaction(now + 16 * 60_000)).toBeNull();
    expect(sessionStorage.getItem(PKCE_TX_STORAGE_KEY)).toBeNull();

    // Clear removes from fallback storage even when localStorage throws
    savePkceTransaction(tx);
    clearPkceTransaction();
    expect(sessionStorage.getItem(PKCE_TX_STORAGE_KEY)).toBeNull();
  });
});

describe('Auth storage helpers & isJwtToken', () => {
  beforeEach(() => {
    vi.stubGlobal('sessionStorage', createMemoryStorage());
    vi.stubGlobal('localStorage', createMemoryStorage());
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('distinguishes 3-segment JWTs from legacy 64-char opaque tokens', () => {
    const jwt = makeFakeJwt({ sub: 'user-1', exp: 1_900_000_000 });
    expect(isJwtToken(jwt)).toBe(true);
    expect(isJwtToken('0123456789abcdef'.repeat(4))).toBe(false);
    expect(isJwtToken('two.segments')).toBe(false);
    expect(isJwtToken('empty..segment')).toBe(false);
    expect(isJwtToken('has space.in.token')).toBe(false);
    expect(isJwtToken(null)).toBe(false);
  });

  it('infers auth provider from token format when salawat_auth_provider is unset', () => {
    expect(getAuthProvider()).toBeNull();

    // Legacy 64-char token without provider key
    setAuthToken('f'.repeat(64));
    expect(getAuthProvider()).toBe('builtin');

    // External JWT without provider key
    setAuthToken(makeFakeJwt({ sub: 'ext-1' }));
    expect(getAuthProvider()).toBe('oidc');

    // Explicit provider takes precedence
    setAuthProvider('dev');
    expect(getAuthProvider()).toBe('dev');
  });

  it('clears auth tokens cleanly while clearAuthStorage preserves pending_invite & theme_mode', () => {
    setAuthToken(makeFakeJwt({ sub: 'u1' }));
    setAuthRefreshToken('refresh-token-1');
    setAuthExpiresAt(1_900_000_000_000);
    setAuthProvider('oidc');
    setAuthSsoBound('1');
    setPendingInviteCode('FAMILY42');
    setThemeMode('dark');
    expect(getTimeFormatMode()).toBe('system');
    setTimeFormatMode('12h');

    expect(getAuthRefreshToken()).toBe('refresh-token-1');
    expect(getAuthExpiresAt()).toBe(1_900_000_000_000);
    expect(getAuthSsoBound()).toBe('1');

    clearAuthTokens();
    expect(getAuthToken()).toBeNull();
    expect(getAuthRefreshToken()).toBeNull();
    expect(getAuthExpiresAt()).toBeNull();
    expect(getAuthProvider()).toBeNull();
    expect(getAuthSsoBound()).toBeNull();

    setAuthToken('legacy-token');
    setAuthSsoBound('0');
    expect(getAuthSsoBound()).toBe('0');
    clearAuthStorage();
    expect(getAuthToken()).toBeNull();
    expect(getAuthSsoBound()).toBeNull();
    expect(getPendingInviteCode()).toBe('FAMILY42');
    expect(getThemeMode()).toBe('dark');
    expect(getTimeFormatMode()).toBe('12h');
  });

  it('normalizes invalid salawat_auth_sso_bound values to null', () => {
    expect(getAuthSsoBound()).toBeNull();
    localStorage.setItem('salawat_auth_sso_bound', 'unexpected');
    expect(getAuthSsoBound()).toBeNull();
    setAuthSsoBound('1');
    expect(localStorage.getItem('salawat_auth_sso_bound')).toBe('1');
    expect(getAuthSsoBound()).toBe('1');
    setAuthSsoBound('0');
    expect(localStorage.getItem('salawat_auth_sso_bound')).toBe('0');
    expect(getAuthSsoBound()).toBe('0');
    setAuthSsoBound(null);
    expect(localStorage.getItem('salawat_auth_sso_bound')).toBeNull();
    expect(getAuthSsoBound()).toBeNull();
  });

  it('persists and clears salawat_suppress_auto_sso in sessionStorage', () => {
    expect(isAutoSsoSuppressed()).toBe(false);
    setAutoSsoSuppressed(true);
    expect(isAutoSsoSuppressed()).toBe(true);
    expect(sessionStorage.getItem('salawat_suppress_auto_sso')).toBe('1');
    setAutoSsoSuppressed(false);
    expect(isAutoSsoSuppressed()).toBe(false);
  });
});
