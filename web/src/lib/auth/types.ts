import type {
  AuthMode,
  AuthPublicConfig,
  AuthRequestFormat,
  PublicConfigResponse,
  UserDto,
} from '../../types/api';
import type { ApiClient } from '../api';
import type { AuthSsoBoundState, StoredAuthProvider } from '../storage';

/**
 * Normalized session credential bundle produced by any AuthProvider
 * (OIDC PKCE, external PWA handoff, silent Cookie SSO, built-in Google, or dev auth).
 */
export interface AuthSessionTokens {
  accessToken: string;
  refreshToken?: string | null;
  expiresAtMs?: number | null;
  provider: StoredAuthProvider;
  /**
   * Optional SSO-cookie binding state associated with this credential bundle:
   * - `'1'`: bound to the IdP browser session cookie (e.g. Cookie SSO or probed PKCE)
   * - `'0'`: explicitly unbound (e.g. iOS standalone PWA handoff, built-in Google, dev auth)
   * - `null`: unknown / awaiting one-time online cookie-session probe (fresh PKCE login)
   */
  ssoBound?: AuthSsoBoundState;
  /**
   * Optional user object returned directly by Salawat's built-in auth endpoints.
   * External OIDC providers leave this unset so AuthManager always hydrates the
   * canonical Salawat user profile via `GET /api/me`.
   */
  user?: UserDto | null;
}

/**
 * Persisted OAuth2 PKCE (RFC 7636 S256) authorization transaction stored in
 * `localStorage` (with `sessionStorage` fallback) before redirecting out to the
 * identity provider so `/auth/callback` can complete code exchange even if
 * `serverConfig` is null on mount or iPadOS evicts the backgrounded PWA.
 */
export interface PkceTransaction {
  state: string;
  codeVerifier: string;
  redirectUri: string;
  tokenUrl: string;
  tokenRequestFormat: AuthRequestFormat;
  clientId: string;
  createdAtMs: number;
}

/**
 * Active standalone PWA sign-in handoff session (used on iOS/iPadOS installed PWAs
 * where SFSafariViewController does not share storage with the home-screen app).
 */
export interface HandoffStartResult {
  handoffId: string;
  pollSecret: string;
  loginUrl: string;
  expiresAtMs: number;
  provider: StoredAuthProvider;
  /** Base handoff URL for external OIDC polling across reloads. */
  handoffUrl?: string;
}

export type HandoffPollResult =
  | { status: 'pending' }
  | { status: 'completed'; tokens: AuthSessionTokens }
  | { status: 'expired'; message?: string };

export type AuthCallbackResult =
  | { kind: 'authenticated'; tokens: AuthSessionTokens }
  | { kind: 'handoff-complete'; user: UserDto };

/**
 * Result of checking an optional IdP cookie-backed session endpoint (`session_check_url`).
 * - `'authenticated'`: the IdP confirmed an active cookie session (with optional subject id).
 * - `'unauthenticated'`: the IdP explicitly confirmed no active cookie session (`401` or `authenticated: false`).
 * - `'indeterminate'`: offline, network/CORS error, `5xx`, malformed payload, or feature disabled;
 *   callers MUST NEVER log the user out on `'indeterminate'`.
 */
export type CookieSessionCheckResult =
  | { status: 'authenticated'; subject?: string }
  | { status: 'unauthenticated' }
  | { status: 'indeterminate' };

export type AuthRefreshErrorKind = 'auth_terminal' | 'transient' | 'unsupported';

/**
 * Typed error thrown by token refresh operations so callers (`ApiClient`, `AuthManager`,
 * Service Worker) can cleanly distinguish terminal credential rejection (`400`/`401`/`403`)
 * from transient offline / `5xx` outages and never log users out while offline.
 */
export class AuthRefreshError extends Error {
  readonly kind: AuthRefreshErrorKind;
  readonly status: number;

  constructor(kind: AuthRefreshErrorKind, status: number, message: string) {
    super(message);
    this.name = 'AuthRefreshError';
    this.kind = kind;
    this.status = status;
  }

  /** True when the refresh token was explicitly rejected (`400`/`401`/`403`). */
  get isTerminal(): boolean {
    return this.kind === 'auth_terminal';
  }
}

/**
 * Runtime dependencies passed to an `AuthProviderFactory` when instantiating a provider.
 */
export interface AuthProviderContext {
  config: PublicConfigResponse;
  authConfig: AuthPublicConfig;
  api: ApiClient;
  fetchImpl?: typeof fetch;
  origin?: string;
  navigate?: (url: string) => void;
}

/**
 * Modular Web/PWA Authentication Provider contract.
 *
 * Salawat ships with two built-in implementations:
 * - `ExternalOidcProvider` (`mode: 'oidc'`): standard OAuth2/OIDC PKCE S256 + optional
 *   iOS PWA handoff, silent Cookie SSO, refresh token rotation, and upstream logout.
 * - `BuiltinGoogleProvider` (`mode: 'builtin'`): wraps Salawat's native Google Sign-In
 *   and built-in backend handoff flow.
 *
 * Developers integrating a custom identity provider can implement this interface and
 * register it via `registerAuthProvider(...)` without modifying app screens or `ApiClient`.
 */
export interface AuthProvider {
  /** Stable identifier for this provider (e.g. `'oidc'`, `'builtin'`, or custom key). */
  readonly id: string;
  /** Backend auth mode handled by this provider. */
  readonly mode: AuthMode;
  /** Public human-readable name shown on the Sign-In screen. */
  readonly displayName: string;

  /** Starts an interactive top-level sign-in flow (e.g., PKCE redirect). */
  startSignIn(options?: { redirectUri?: string }): Promise<void>;

  /** Processes an OAuth/OIDC redirect callback at `/auth/callback`. */
  handleCallback(params: {
    search: string;
    hash: string;
    isStandalone?: boolean;
  }): Promise<AuthCallbackResult>;

  /** Optional: initializes an iOS/iPadOS standalone PWA handoff session. */
  startHandoff?(): Promise<HandoffStartResult>;

  /** Optional: polls an active standalone PWA handoff session once. */
  pollHandoff?(session: HandoffStartResult): Promise<HandoffPollResult>;

  /** Optional: attempts zero-redirect silent SSO on unauthenticated bootstrap. */
  trySilentSso?(): Promise<AuthSessionTokens | null>;

  /** Optional: inspects the IdP's cookie-backed session state without forcing redirects. */
  checkCookieSession?(): Promise<CookieSessionCheckResult>;

  /** Optional: exchanges a refresh token for a fresh access token (preserving rotation). */
  refreshAccessToken?(refreshToken: string): Promise<AuthSessionTokens>;

  /** Performs best-effort upstream/backend logout for the active session. */
  logout(params: {
    accessToken: string | null;
    refreshToken: string | null;
    omitCredentials?: boolean;
  }): Promise<void>;
}

export type AuthProviderFactory = (ctx: AuthProviderContext) => AuthProvider;

export interface AuthProviderRegistration {
  /** Unique registration identifier (e.g. `'oidc'`, `'builtin'`, or a custom provider id). */
  id: string;
  /**
   * Optional predicate selecting when this provider handles a server config.
   * Defaults to `authConfig.mode === id`.
   */
  matches?: (authConfig: AuthPublicConfig, config: PublicConfigResponse) => boolean;
  /**
   * Resolution priority (higher wins). Built-in providers register at priority `0`;
   * custom registrations default to `10` so they cleanly override built-ins when matched.
   */
  priority?: number;
  /** Factory function that creates the provider instance for the resolved config. */
  factory: AuthProviderFactory;
}
