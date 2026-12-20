import type { PkceTransaction } from './types';

export const PKCE_TX_STORAGE_KEY = 'salawat_oidc_pkce_tx';
const PKCE_TX_MAX_AGE_MS = 15 * 60 * 1000; // 15 minutes

/**
 * Encodes arbitrary bytes to RFC 4648 URL-safe Base64 without padding (`=`).
 */
export function base64UrlEncode(bytes: Uint8Array): string {
  let binary = '';
  for (let i = 0; i < bytes.length; i += 1) {
    binary += String.fromCharCode(bytes[i]);
  }
  return btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/g, '');
}

/**
 * Decodes an unpadded or padded URL-safe Base64 string to UTF-8 text.
 */
export function base64UrlDecodeToString(input: string): string {
  const normalized = input.replace(/-/g, '+').replace(/_/g, '/');
  const padLen = (4 - (normalized.length % 4)) % 4;
  const padded = normalized + '='.repeat(padLen);
  const binary = atob(padded);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i += 1) {
    bytes[i] = binary.charCodeAt(i);
  }
  return new TextDecoder().decode(bytes);
}

function fillRandomBytes(length: number): Uint8Array {
  const bytes = new Uint8Array(length);
  if (typeof globalThis.crypto !== 'undefined' && typeof globalThis.crypto.getRandomValues === 'function') {
    globalThis.crypto.getRandomValues(bytes);
    return bytes;
  }
  throw new Error('Cryptographically secure random number generator is unavailable.');
}

/**
 * Generates a cryptographically secure PKCE `code_verifier` (43–64 URL-safe chars).
 * Default 48 random bytes produces exactly 64 base64url characters (RFC 7636 compliant).
 */
export function generateCodeVerifier(byteLength = 48): string {
  const clampedBytes = Math.min(48, Math.max(32, Math.floor(byteLength)));
  return base64UrlEncode(fillRandomBytes(clampedBytes));
}

/**
 * Computes the PKCE `S256` `code_challenge` = BASE64URL(SHA256(ASCII(code_verifier)))
 * using Web Crypto `crypto.subtle.digest('SHA-256', ...)`.
 */
export async function computeCodeChallenge(codeVerifier: string): Promise<string> {
  const subtle = globalThis.crypto?.subtle;
  if (!subtle) {
    throw new Error('Web Crypto SubtleCrypto is required for PKCE S256.');
  }
  const encoded = new TextEncoder().encode(codeVerifier);
  const digest = await subtle.digest('SHA-256', encoded);
  return base64UrlEncode(new Uint8Array(digest));
}

/**
 * Generates a cryptographically random URL-safe OAuth2 `state` parameter.
 */
export function generateState(byteLength = 24): string {
  const safeLen = Math.max(16, Math.floor(byteLength));
  return base64UrlEncode(fillRandomBytes(safeLen));
}

/**
 * Decodes the JWT payload without signature verification (client-side expiry inspection only)
 * and returns the `exp` claim in milliseconds since Unix epoch, or `null` if unavailable.
 */
export function parseJwtExpiryMs(token: string | null | undefined): number | null {
  if (!token) return null;
  const trimmed = token.trim();
  const parts = trimmed.split('.');
  if (parts.length !== 3 || parts.some((p) => p.length === 0)) {
    return null;
  }
  try {
    const payloadText = base64UrlDecodeToString(parts[1]);
    const payload = JSON.parse(payloadText) as { exp?: unknown };
    if (typeof payload?.exp === 'number' && Number.isFinite(payload.exp) && payload.exp > 0) {
      return Math.round(payload.exp * 1000);
    }
    return null;
  } catch {
    return null;
  }
}

/**
 * Decodes the JWT payload without signature verification (client-side subject comparison only)
 * and returns the non-empty `sub` claim, or `null` if unavailable or malformed.
 */
export function parseJwtSubject(token: string | null | undefined): string | null {
  if (!token) return null;
  const trimmed = token.trim();
  const parts = trimmed.split('.');
  if (parts.length !== 3 || parts.some((p) => p.length === 0)) {
    return null;
  }
  try {
    const payloadText = base64UrlDecodeToString(parts[1]);
    const payload = JSON.parse(payloadText) as { sub?: unknown } | null;
    if (typeof payload?.sub === 'string' && payload.sub.trim().length > 0) {
      return payload.sub.trim();
    }
    return null;
  } catch {
    return null;
  }
}

/**
 * Computes token expiry timestamp in epoch milliseconds from an OAuth2 `expires_in`
 * duration (seconds), falling back to decoding the JWT `exp` claim when omitted.
 */
export function computeExpiresAtMs(
  expiresInSeconds?: unknown,
  accessToken?: string | null,
  nowMs: number = Date.now()
): number | null {
  if (
    typeof expiresInSeconds === 'number' &&
    Number.isFinite(expiresInSeconds) &&
    expiresInSeconds > 0
  ) {
    return Math.round(nowMs + expiresInSeconds * 1000);
  }
  if (typeof expiresInSeconds === 'string' && expiresInSeconds.trim()) {
    const parsed = Number(expiresInSeconds.trim());
    if (Number.isFinite(parsed) && parsed > 0) {
      return Math.round(nowMs + parsed * 1000);
    }
  }
  return parseJwtExpiryMs(accessToken);
}

function safeRemoveFromStorage(storage: Storage | undefined, key: string): void {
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

function parsePkceTransaction(raw: string, nowMs: number): PkceTransaction | null {
  try {
    const parsed = JSON.parse(raw) as Partial<PkceTransaction>;
    if (
      !parsed ||
      typeof parsed.state !== 'string' ||
      !parsed.state ||
      typeof parsed.codeVerifier !== 'string' ||
      !parsed.codeVerifier ||
      typeof parsed.redirectUri !== 'string' ||
      !parsed.redirectUri ||
      typeof parsed.tokenUrl !== 'string' ||
      !parsed.tokenUrl ||
      typeof parsed.clientId !== 'string' ||
      !parsed.clientId
    ) {
      return null;
    }
    const createdAtMs = typeof parsed.createdAtMs === 'number' ? parsed.createdAtMs : nowMs;
    if (nowMs - createdAtMs > PKCE_TX_MAX_AGE_MS) {
      return null;
    }
    const tokenRequestFormat = parsed.tokenRequestFormat === 'json' ? 'json' : 'form';
    return {
      state: parsed.state,
      codeVerifier: parsed.codeVerifier,
      redirectUri: parsed.redirectUri,
      tokenUrl: parsed.tokenUrl,
      tokenRequestFormat,
      clientId: parsed.clientId,
      createdAtMs,
    };
  } catch {
    return null;
  }
}

/**
 * Persists (or clears when `null`) a pending PKCE transaction in `localStorage`
 * so it survives iOS/iPadOS standalone PWA background eviction, falling back
 * gracefully to `sessionStorage` when `localStorage` is unavailable or throws.
 */
export function savePkceTransaction(tx: PkceTransaction | null): void {
  const local = getLocalStorage();
  const session = getSessionStorage();

  if (!tx) {
    safeRemoveFromStorage(local, PKCE_TX_STORAGE_KEY);
    safeRemoveFromStorage(session, PKCE_TX_STORAGE_KEY);
    return;
  }

  const serialized = JSON.stringify(tx);
  if (local) {
    try {
      local.setItem(PKCE_TX_STORAGE_KEY, serialized);
      // Clean any legacy sessionStorage copy so there is only one authoritative copy
      safeRemoveFromStorage(session, PKCE_TX_STORAGE_KEY);
      return;
    } catch {
      // Fall back to sessionStorage below
    }
  }

  if (session) {
    try {
      session.setItem(PKCE_TX_STORAGE_KEY, serialized);
    } catch {
      // Non-fatal in restricted storage modes
    }
  }
}

/**
 * Loads the pending PKCE transaction from `localStorage` (falling back to any
 * legacy/fallback `sessionStorage` entry), returning `null` and removing the
 * entry if missing, malformed, or expired.
 */
export function loadPkceTransaction(nowMs: number = Date.now()): PkceTransaction | null {
  const local = getLocalStorage();
  if (local) {
    try {
      const raw = local.getItem(PKCE_TX_STORAGE_KEY);
      if (raw) {
        const parsed = parsePkceTransaction(raw, nowMs);
        if (parsed) return parsed;
        safeRemoveFromStorage(local, PKCE_TX_STORAGE_KEY);
      }
    } catch {
      // Fall through to sessionStorage fallback
    }
  }

  const session = getSessionStorage();
  if (session) {
    try {
      const raw = session.getItem(PKCE_TX_STORAGE_KEY);
      if (raw) {
        const parsed = parsePkceTransaction(raw, nowMs);
        if (parsed) return parsed;
        safeRemoveFromStorage(session, PKCE_TX_STORAGE_KEY);
      }
    } catch {
      return null;
    }
  }

  return null;
}

export function clearPkceTransaction(): void {
  savePkceTransaction(null);
}
