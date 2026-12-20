export {
  AuthManager,
  listRegisteredAuthProviders,
  loadPendingHandoff,
  normalizeAuthConfig,
  registerAuthProvider,
  resetAuthProviderRegistry,
  resolveAuthProvider,
  savePendingHandoff,
  unregisterAuthProvider,
  type AuthManagerOptions,
} from './authManager';
export { BuiltinGoogleProvider } from './builtinGoogleProvider';
export {
  ExternalOidcProvider,
  exchangeOidcPkceCallback,
  pollExternalHandoff,
} from './externalOidcProvider';
export {
  PKCE_TX_STORAGE_KEY,
  base64UrlDecodeToString,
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
} from './pkce';
export {
  extractOAuthErrorMessage,
  mintCookieSsoToken,
  refreshOidcTokens,
  type CookieSsoTokenParams,
  type OidcRefreshParams,
} from './refresh';
export {
  COOKIE_SSO_SYNC_THROTTLE_MS,
  SESSION_REVALIDATE_THROTTLE_MS,
  SessionLifecycleSync,
  type BootstrapSyncResult,
  type ResumeSyncOutcome,
  type SessionLifecycleSyncOptions,
} from './sessionSync';
export {
  AuthRefreshError,
  type AuthCallbackResult,
  type AuthProvider,
  type AuthProviderContext,
  type AuthProviderFactory,
  type AuthProviderRegistration,
  type AuthRefreshErrorKind,
  type AuthSessionTokens,
  type CookieSessionCheckResult,
  type HandoffPollResult,
  type HandoffStartResult,
  type PkceTransaction,
} from './types';
