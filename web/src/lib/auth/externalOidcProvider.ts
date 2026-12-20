import type { AuthMode, AuthPublicConfig } from '../../types/api';
import { isAutoSsoSuppressed } from '../storage';
import {
  clearPkceTransaction,
  computeCodeChallenge,
  computeExpiresAtMs,
  generateCodeVerifier,
  generateState,
  loadPkceTransaction,
  savePkceTransaction,
} from './pkce';
import {
  extractOAuthErrorMessage,
  mintCookieSsoToken,
  refreshOidcTokens,
} from './refresh';
import {
  AuthRefreshError,
  type AuthCallbackResult,
  type AuthProvider,
  type AuthProviderContext,
  type AuthSessionTokens,
  type CookieSessionCheckResult,
  type HandoffPollResult,
  type HandoffStartResult,
} from './types';

function invokeFetch(
  fetchImpl: typeof fetch | undefined,
  input: RequestInfo | URL,
  init?: RequestInit
): Promise<Response> {
  return fetchImpl && fetchImpl !== globalThis.fetch
    ? fetchImpl(input, init)
    : globalThis.fetch(input, init);
}

function firstNonEmptyString(...values: unknown[]): string | undefined {
  for (const value of values) {
    if (typeof value === 'string' && value.trim().length > 0) {
      return value.trim();
    }
  }
  return undefined;
}

function parseCallbackParams(search: string, hash: string): {
  code: string | null;
  state: string | null;
  error: string | null;
  errorDescription: string | null;
} {
  const cleanSearch = search.startsWith('?') ? search.slice(1) : search;
  const cleanHash = hash.startsWith('#') ? hash.slice(1) : hash;
  const searchParams = new URLSearchParams(cleanSearch);
  const hashParams = new URLSearchParams(cleanHash);

  return {
    code: searchParams.get('code') || hashParams.get('code'),
    state: searchParams.get('state') || hashParams.get('state'),
    error: searchParams.get('error') || hashParams.get('error'),
    errorDescription:
      searchParams.get('error_description') || hashParams.get('error_description'),
  };
}

/**
 * Exchanges an OAuth2/OIDC PKCE authorization code using the `PkceTransaction`
 * stored in `sessionStorage` prior to redirect.
 *
 * Works independently of `serverConfig` so `/auth/callback` can finish sign-in
 * immediately on mount before `GET /api/config` has resolved.
 */
export async function exchangeOidcPkceCallback(params: {
  search: string;
  hash: string;
  fetchImpl?: typeof fetch;
  nowMs?: number;
}): Promise<AuthCallbackResult> {
  const parsed = parseCallbackParams(params.search, params.hash);
  if (parsed.error) {
    clearPkceTransaction();
    throw new Error(parsed.errorDescription || `Sign-in failed (${parsed.error}).`);
  }

  if (!parsed.code) {
    throw new Error('No authorization code was returned. Please try signing in again.');
  }

  const tx = loadPkceTransaction(params.nowMs);
  if (!tx) {
    throw new Error(
      'Sign-in session expired or was started in another tab. Please start sign-in again.'
    );
  }

  if (!parsed.state || parsed.state !== tx.state) {
    clearPkceTransaction();
    throw new Error('Sign-in verification state mismatch. Please start sign-in again.');
  }

  // Consume transaction before network call so codes cannot be replayed
  clearPkceTransaction();

  const headers: Record<string, string> = {
    Accept: 'application/json',
  };

  let body: string;
  if (tx.tokenRequestFormat === 'json') {
    headers['Content-Type'] = 'application/json';
    body = JSON.stringify({
      grant_type: 'authorization_code',
      code: parsed.code,
      redirect_uri: tx.redirectUri,
      client_id: tx.clientId,
      code_verifier: tx.codeVerifier,
    });
  } else {
    headers['Content-Type'] = 'application/x-www-form-urlencoded';
    const form = new URLSearchParams({
      grant_type: 'authorization_code',
      code: parsed.code,
      redirect_uri: tx.redirectUri,
      client_id: tx.clientId,
      code_verifier: tx.codeVerifier,
    });
    body = form.toString();
  }

  let resp: Response;
  try {
    resp = await invokeFetch(params.fetchImpl, tx.tokenUrl, {
      method: 'POST',
      headers,
      body,
    });
  } catch {
    throw new Error('Network unavailable while completing sign-in. Please try again.');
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
    throw new Error(
      extractOAuthErrorMessage(parsedJson, rawText, `Sign-in token exchange failed (${resp.status}).`)
    );
  }

  const data = (parsedJson ?? {}) as Record<string, unknown>;
  const accessToken =
    typeof data.access_token === 'string' && data.access_token.trim()
      ? data.access_token.trim()
      : null;

  if (!accessToken) {
    throw new Error('Identity provider did not return an access token.');
  }

  const refreshToken =
    typeof data.refresh_token === 'string' && data.refresh_token.trim()
      ? data.refresh_token.trim()
      : null;

  const expiresAtMs = computeExpiresAtMs(data.expires_in, accessToken, params.nowMs);

  return {
    kind: 'authenticated',
    tokens: {
      accessToken,
      refreshToken,
      expiresAtMs,
      provider: 'oidc',
      ssoBound: null,
    },
  };
}

/**
 * Polls an external iOS/iPadOS standalone PWA handoff session once.
 * Uses `GET {handoffUrl}/{handoffId}` with header `X-Handoff-Secret: <pollSecret>`.
 */
export async function pollExternalHandoff(params: {
  handoffUrl: string;
  handoffId: string;
  pollSecret: string;
  fetchImpl?: typeof fetch;
  nowMs?: number;
}): Promise<HandoffPollResult> {
  const base = params.handoffUrl.replace(/\/+$/, '');
  const url = `${base}/${encodeURIComponent(params.handoffId)}`;

  const resp = await invokeFetch(params.fetchImpl, url, {
    method: 'GET',
    headers: {
      Accept: 'application/json',
      'X-Handoff-Secret': params.pollSecret,
    },
  });

  if (resp.status === 202) {
    return { status: 'pending' };
  }

  if (resp.status === 403 || resp.status === 404 || resp.status === 410) {
    return { status: 'expired', message: 'Sign-in session expired. Please try again.' };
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
    throw new Error(
      extractOAuthErrorMessage(parsedJson, rawText, `Handoff polling failed (${resp.status})`)
    );
  }

  const data = (parsedJson ?? {}) as Record<string, unknown>;
  if (data.status === 'pending') {
    return { status: 'pending' };
  }

  const accessToken =
    typeof data.access_token === 'string' && data.access_token.trim()
      ? data.access_token.trim()
      : null;

  if (!accessToken) {
    throw new Error('Handoff completed without returning an access token.');
  }

  const refreshToken =
    typeof data.refresh_token === 'string' && data.refresh_token.trim()
      ? data.refresh_token.trim()
      : null;

  const expiresAtMs = computeExpiresAtMs(data.expires_in, accessToken, params.nowMs);

  return {
    status: 'completed',
    tokens: {
      accessToken,
      refreshToken,
      expiresAtMs,
      provider: 'oidc',
      ssoBound: '0',
    },
  };
}

/**
 * Standard, provider-neutral OAuth2 / OIDC PKCE `S256` AuthProvider.
 *
 * Works with any compliant OIDC server (Keycloak, Authentik, Authelia, Zitadel,
 * Pocket ID, Auth0, or custom external identity services) driven purely by the
 * server's `GET /api/config` `auth` descriptor.
 */
export class ExternalOidcProvider implements AuthProvider {
  readonly id = 'oidc';
  readonly mode: AuthMode = 'oidc';
  readonly displayName: string;

  private readonly authConfig: AuthPublicConfig;
  private readonly fetchFn: typeof fetch;
  private readonly origin?: string;
  private readonly navigateFn?: (url: string) => void;

  constructor(ctx: AuthProviderContext) {
    this.authConfig = ctx.authConfig;
    this.displayName = ctx.authConfig.provider_name?.trim() || 'Account';
    const customFetch = ctx.fetchImpl;
    // Always invoke fetch via an arrow closure (never bind native window.fetch as a
    // property method, which throws `TypeError: Illegal invocation` in real browsers).
    this.fetchFn = (input, init) => invokeFetch(customFetch, input, init);
    this.origin = ctx.origin;
    const customNavigate = ctx.navigate;
    this.navigateFn = customNavigate ? (url) => customNavigate(url) : undefined;
  }

  async startSignIn(options?: { redirectUri?: string }): Promise<void> {
    const authorizeUrl = this.authConfig.endpoints.authorize_url?.trim();
    const tokenUrl = this.authConfig.endpoints.token_url?.trim();
    const clientId = this.authConfig.clients.web?.trim();

    if (!authorizeUrl || !tokenUrl || !clientId) {
      throw new Error('External OIDC sign-in is not fully configured on this server.');
    }

    const baseOrigin = (
      this.origin ?? (typeof window !== 'undefined' ? window.location.origin : '')
    ).replace(/\/+$/, '');
    const redirectUri = options?.redirectUri ?? `${baseOrigin}/auth/callback`;

    const codeVerifier = generateCodeVerifier();
    const codeChallenge = await computeCodeChallenge(codeVerifier);
    const state = generateState();

    savePkceTransaction({
      state,
      codeVerifier,
      redirectUri,
      tokenUrl,
      tokenRequestFormat: this.authConfig.protocol.token_request_format,
      clientId,
      createdAtMs: Date.now(),
    });

    const url = new URL(authorizeUrl);
    url.searchParams.set('client_id', clientId);
    url.searchParams.set('redirect_uri', redirectUri);
    url.searchParams.set('response_type', 'code');
    url.searchParams.set('code_challenge', codeChallenge);
    url.searchParams.set('code_challenge_method', 'S256');
    url.searchParams.set('scope', this.authConfig.scopes?.trim() || 'openid profile email');
    url.searchParams.set('state', state);

    const target = url.toString();
    if (this.navigateFn) {
      this.navigateFn(target);
    } else if (typeof window !== 'undefined') {
      window.location.assign(target);
    }
  }

  handleCallback(params: { search: string; hash: string }): Promise<AuthCallbackResult> {
    return exchangeOidcPkceCallback({
      search: params.search,
      hash: params.hash,
      fetchImpl: this.fetchFn,
    });
  }

  async startHandoff(): Promise<HandoffStartResult> {
    const handoffUrl = this.authConfig.endpoints.handoff_url?.trim();
    const clientId = this.authConfig.clients.web?.trim();

    if (!this.authConfig.features.pwa_handoff || !handoffUrl || !clientId) {
      throw new Error('Standalone PWA sign-in handoff is not enabled on this server.');
    }

    let resp: Response;
    try {
      resp = await this.fetchFn(handoffUrl, {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          Accept: 'application/json',
        },
        body: JSON.stringify({ client_id: clientId }),
      });
    } catch {
      throw new Error('Network unavailable while starting sign-in handoff.');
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
      throw new Error(
        extractOAuthErrorMessage(parsedJson, rawText, `Failed to start sign-in handoff (${resp.status})`)
      );
    }

    const data = (parsedJson ?? {}) as Record<string, unknown>;
    const handoffId = typeof data.handoff_id === 'string' ? data.handoff_id.trim() : '';
    const pollSecret = typeof data.poll_secret === 'string' ? data.poll_secret.trim() : '';
    const loginUrl = typeof data.login_url === 'string' ? data.login_url.trim() : '';
    const rawExpires =
      typeof data.expires_in_seconds === 'number'
        ? data.expires_in_seconds
        : typeof data.expires_in === 'number'
          ? data.expires_in
          : 300;
    const expiresInSeconds = Number.isFinite(rawExpires) && rawExpires > 0 ? rawExpires : 300;

    if (!handoffId || !pollSecret || !loginUrl) {
      throw new Error('Auth service returned an incomplete handoff payload.');
    }

    return {
      handoffId,
      pollSecret,
      loginUrl,
      expiresAtMs: Date.now() + expiresInSeconds * 1000,
      provider: 'oidc',
      handoffUrl: handoffUrl.replace(/\/+$/, ''),
    };
  }

  pollHandoff(session: HandoffStartResult): Promise<HandoffPollResult> {
    const handoffUrl = session.handoffUrl || this.authConfig.endpoints.handoff_url?.trim();
    if (!handoffUrl) {
      return Promise.resolve({
        status: 'expired',
        message: 'Handoff endpoint is unavailable. Please sign in again.',
      });
    }
    return pollExternalHandoff({
      handoffUrl,
      handoffId: session.handoffId,
      pollSecret: session.pollSecret,
      fetchImpl: this.fetchFn,
    });
  }

  async checkCookieSession(): Promise<CookieSessionCheckResult> {
    const sessionCheckUrl = this.authConfig.endpoints.session_check_url?.trim();
    if (
      this.authConfig.mode !== 'oidc' ||
      !this.authConfig.features.cookie_sso ||
      !sessionCheckUrl
    ) {
      return { status: 'indeterminate' };
    }

    let resp: Response;
    try {
      resp = await this.fetchFn(sessionCheckUrl, {
        method: 'GET',
        credentials: 'include',
        cache: 'no-store',
        headers: {
          Accept: 'application/json',
        },
      });
    } catch {
      return { status: 'indeterminate' };
    }

    if (resp.status === 401) {
      return { status: 'unauthenticated' };
    }

    if (resp.status !== 200) {
      return { status: 'indeterminate' };
    }

    let parsed: unknown;
    try {
      const rawText = await resp.text();
      parsed = rawText.trim().length > 0 ? JSON.parse(rawText) : null;
    } catch {
      return { status: 'indeterminate' };
    }

    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
      return { status: 'indeterminate' };
    }

    const data = parsed as Record<string, unknown>;
    if (data.authenticated === false) {
      return { status: 'unauthenticated' };
    }

    if (data.authenticated !== true) {
      return { status: 'indeterminate' };
    }

    const user =
      data.user && typeof data.user === 'object' && !Array.isArray(data.user)
        ? (data.user as Record<string, unknown>)
        : null;
    const subject = firstNonEmptyString(user?.id, user?.sub, data.sub);

    return subject ? { status: 'authenticated', subject } : { status: 'authenticated' };
  }

  async trySilentSso(): Promise<AuthSessionTokens | null> {
    if (isAutoSsoSuppressed()) {
      return null;
    }

    const sessionCheckUrl = this.authConfig.endpoints.session_check_url?.trim();
    const sessionTokenUrl = this.authConfig.endpoints.session_token_url?.trim();
    const clientId = this.authConfig.clients.web?.trim();

    if (!this.authConfig.features.cookie_sso || !sessionCheckUrl || !sessionTokenUrl || !clientId) {
      return null;
    }

    try {
      const check = await this.checkCookieSession();
      if (check.status !== 'authenticated') {
        return null;
      }

      const tokens = await mintCookieSsoToken({
        sessionTokenUrl,
        clientId,
        fetchImpl: this.fetchFn,
      });

      return {
        ...tokens,
        ssoBound: '1',
      };
    } catch {
      // Silent SSO must never fail bootstrap on CORS, network, or cookie-blocked browsers
      return null;
    }
  }

  async refreshAccessToken(refreshToken: string): Promise<AuthSessionTokens> {
    const refreshUrl =
      this.authConfig.endpoints.refresh_url?.trim() ||
      this.authConfig.endpoints.token_url?.trim();

    if (!refreshUrl) {
      throw new AuthRefreshError('unsupported', 0, 'Token refresh endpoint is not configured.');
    }

    return refreshOidcTokens({
      refreshUrl,
      refreshFormat: this.authConfig.protocol.refresh_request_format,
      clientId: this.authConfig.clients.web,
      refreshToken,
      fetchImpl: this.fetchFn,
    });
  }

  async logout(params: {
    accessToken: string | null;
    refreshToken: string | null;
    omitCredentials?: boolean;
  }): Promise<void> {
    const logoutUrl = this.authConfig.endpoints.logout_url?.trim();
    if (!logoutUrl) return;

    const headers: Record<string, string> = {
      'Content-Type': 'application/json',
      Accept: 'application/json',
    };
    if (params.accessToken) {
      headers.Authorization = `Bearer ${params.accessToken}`;
    }
    const body = JSON.stringify(
      params.refreshToken ? { refresh_token: params.refreshToken } : {}
    );

    const tryPost = (credentials: RequestCredentials) =>
      this.fetchFn(logoutUrl, {
        method: 'POST',
        headers,
        body,
        credentials,
      });

    try {
      if (this.authConfig.features.cookie_sso && !params.omitCredentials) {
        try {
          await tryPost('include');
          return;
        } catch (err) {
          // Some auth servers reject credentialed CORS on logout; fall back to 'omit'
          if (err instanceof TypeError) {
            await tryPost('omit');
            return;
          }
          return;
        }
      }
      await tryPost('omit');
    } catch {
      // Best-effort upstream logout must never block local sign-out
    }
  }
}
