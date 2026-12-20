import type { AuthRequestFormat } from '../../types/api';
import { computeExpiresAtMs } from './pkce';
import { AuthRefreshError, type AuthSessionTokens } from './types';

export interface OidcRefreshParams {
  refreshUrl: string;
  refreshFormat: AuthRequestFormat;
  clientId?: string | null;
  refreshToken: string;
  fetchImpl?: typeof fetch;
  nowMs?: number;
}

export function extractOAuthErrorMessage(
  parsedJson: unknown,
  rawText: string,
  fallback: string
): string {
  if (parsedJson && typeof parsedJson === 'object') {
    const record = parsedJson as Record<string, unknown>;
    if (typeof record.error_description === 'string' && record.error_description.trim()) {
      return record.error_description.trim();
    }
    if (typeof record.error === 'string' && record.error.trim()) {
      return record.error.trim();
    }
    if (typeof record.message === 'string' && record.message.trim()) {
      return record.message.trim();
    }
  }
  const trimmed = rawText.trim();
  if (trimmed.length > 0 && trimmed.length < 240 && !trimmed.startsWith('<')) {
    return trimmed;
  }
  return fallback;
}

/**
 * Pure, DOM-free OAuth2/OIDC refresh token exchange helper shared by both
 * `ExternalOidcProvider` (main window) and `sw.ts` (Service Worker background actions).
 *
 * - Supports both `'json'` (`{ refresh_token, client_id }`) and `'form'`
 *   (`grant_type=refresh_token&refresh_token=...&client_id=...`).
 * - Preserves refresh token rotation (`resp.refresh_token || prevRefresh`).
 * - Computes `expiresAtMs` from `expires_in` with fallback to JWT `exp`.
 * - Throws `AuthRefreshError('auth_terminal', ...)` ONLY for HTTP `400`/`401`/`403`;
 *   throws `AuthRefreshError('transient', ...)` for offline / network / `5xx` errors.
 */
function invokeFetch(
  fetchImpl: typeof fetch | undefined,
  input: RequestInfo | URL,
  init?: RequestInit
): Promise<Response> {
  return fetchImpl && fetchImpl !== globalThis.fetch
    ? fetchImpl(input, init)
    : globalThis.fetch(input, init);
}

export async function refreshOidcTokens(params: OidcRefreshParams): Promise<AuthSessionTokens> {
  const headers: Record<string, string> = {
    Accept: 'application/json',
  };

  let body: string;
  if (params.refreshFormat === 'form') {
    headers['Content-Type'] = 'application/x-www-form-urlencoded';
    const form = new URLSearchParams({
      grant_type: 'refresh_token',
      refresh_token: params.refreshToken,
    });
    if (params.clientId && params.clientId.trim()) {
      form.set('client_id', params.clientId.trim());
    }
    body = form.toString();
  } else {
    headers['Content-Type'] = 'application/json';
    const payload: Record<string, string> = {
      refresh_token: params.refreshToken,
    };
    if (params.clientId && params.clientId.trim()) {
      payload.client_id = params.clientId.trim();
    }
    body = JSON.stringify(payload);
  }

  let resp: Response;
  try {
    resp = await invokeFetch(params.fetchImpl, params.refreshUrl, {
      method: 'POST',
      headers,
      body,
    });
  } catch {
    throw new AuthRefreshError(
      'transient',
      0,
      'Network unavailable while refreshing your session.'
    );
  }

  const rawText = await resp.text();
  let parsedJson: unknown = null;
  if (rawText.trim().length > 0) {
    try {
      parsedJson = JSON.parse(rawText);
    } catch {
      parsedJson = null;
    }
  }

  if (!resp.ok) {
    const message = extractOAuthErrorMessage(
      parsedJson,
      rawText,
      `Session refresh failed (${resp.status})`
    );
    if (resp.status === 400 || resp.status === 401 || resp.status === 403) {
      throw new AuthRefreshError('auth_terminal', resp.status, message);
    }
    throw new AuthRefreshError('transient', resp.status, message);
  }

  const data = (parsedJson ?? {}) as Record<string, unknown>;
  const accessToken =
    typeof data.access_token === 'string' && data.access_token.trim()
      ? data.access_token.trim()
      : null;

  if (!accessToken) {
    throw new AuthRefreshError(
      'transient',
      resp.status,
      'Auth server returned an invalid token refresh response.'
    );
  }

  const rotatedRefresh =
    typeof data.refresh_token === 'string' && data.refresh_token.trim()
      ? data.refresh_token.trim()
      : params.refreshToken;

  const expiresAtMs = computeExpiresAtMs(data.expires_in, accessToken, params.nowMs);

  return {
    accessToken,
    refreshToken: rotatedRefresh,
    expiresAtMs,
    provider: 'oidc',
  };
}

export interface CookieSsoTokenParams {
  sessionTokenUrl: string;
  clientId: string;
  fetchImpl?: typeof fetch;
  nowMs?: number;
}

/**
 * Pure, DOM-free Cookie SSO token minting / renewal helper shared by
 * `ExternalOidcProvider`, `AuthManager` (main window), and `sw.ts` (Service Worker).
 *
 * - Sends `POST {sessionTokenUrl}` with `credentials: 'include'`, JSON `{ client_id }`.
 * - Parses `access_token`, optional `refresh_token`, and `expires_in` / JWT `exp`.
 * - Throws `AuthRefreshError('auth_terminal', status, ...)` ONLY for HTTP `400`/`401`/`403`;
 *   throws `AuthRefreshError('transient', ...)` for offline / network / `5xx` / malformed payloads.
 */
export async function mintCookieSsoToken(
  params: CookieSsoTokenParams
): Promise<AuthSessionTokens> {
  const sessionTokenUrl = params.sessionTokenUrl.trim();
  const clientId = params.clientId.trim();

  if (!sessionTokenUrl || !clientId) {
    throw new AuthRefreshError(
      'unsupported',
      0,
      'Cookie SSO token endpoint is not configured.'
    );
  }

  let resp: Response;
  try {
    resp = await invokeFetch(params.fetchImpl, sessionTokenUrl, {
      method: 'POST',
      credentials: 'include',
      headers: {
        'Content-Type': 'application/json',
        Accept: 'application/json',
      },
      body: JSON.stringify({ client_id: clientId }),
    });
  } catch {
    throw new AuthRefreshError(
      'transient',
      0,
      'Network unavailable while renewing your session.'
    );
  }

  const rawText = await resp.text();
  let parsedJson: unknown = null;
  if (rawText.trim().length > 0) {
    try {
      parsedJson = JSON.parse(rawText);
    } catch {
      parsedJson = null;
    }
  }

  if (!resp.ok) {
    const message = extractOAuthErrorMessage(
      parsedJson,
      rawText,
      `Session renewal failed (${resp.status})`
    );
    if (resp.status === 400 || resp.status === 401 || resp.status === 403) {
      throw new AuthRefreshError('auth_terminal', resp.status, message);
    }
    throw new AuthRefreshError('transient', resp.status, message);
  }

  const data = (parsedJson ?? {}) as Record<string, unknown>;
  const accessToken =
    typeof data.access_token === 'string' && data.access_token.trim()
      ? data.access_token.trim()
      : null;

  if (!accessToken) {
    throw new AuthRefreshError(
      'transient',
      resp.status,
      'Auth server returned an invalid session token response.'
    );
  }

  const refreshToken =
    typeof data.refresh_token === 'string' && data.refresh_token.trim()
      ? data.refresh_token.trim()
      : null;

  const expiresAtMs = computeExpiresAtMs(data.expires_in, accessToken, params.nowMs);

  return {
    accessToken,
    refreshToken,
    expiresAtMs,
    provider: 'oidc',
    ssoBound: '1',
  };
}
