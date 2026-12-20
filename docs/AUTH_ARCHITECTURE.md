# Salawat Modular Authentication Architecture

Salawat uses a **server-driven, modular authentication architecture** so self-hosters and open-source developers can choose between:

1. **Built-in Google Auth** (`AUTH_MODE=builtin`) — default zero-extra-infrastructure mode using Google ID tokens and SQLite sessions.
2. **Any Standard OIDC / OAuth2 PKCE Provider** (`AUTH_MODE=oidc`) — plug in Keycloak, Authentik, Authelia, Auth0, Pocket ID, Zitadel, or similar with **zero code changes** via backend environment variables.
3. **Custom External Auth Services** (`AUTH_MODE=oidc`) — verify JWTs via local JWKS (`ES256`/`RS256`) or HTTP introspection (`/internal/verify`), with optional extensions for iOS standalone PWA handoff, zero-redirect cookie SSO, and native Android Google / email-password screens.

---

## 1. Architecture Overview

Neither the Web/PWA client nor the Android app hardcodes an identity provider. On startup, every client calls `GET /api/config` on the Salawat backend and configures its sign-in UI, OAuth2 PKCE endpoints, token refresh format, and optional features dynamically from the `auth` descriptor.

```text
+--------------------+        1. GET /api/config        +------------------------+
|  Web/PWA / Android | -------------------------------> |    Salawat Backend     |
|  (AuthManager /    | <------------------------------- | (Rust / Axum / SQLite) |
|   TokenManager)    |   auth.{mode, endpoints,         +------------------------+
+--------------------+         clients, features}                  ^
          |                                                        |
          | 2. PKCE S256 / Handoff /                               | 3. Authorization: Bearer <token>
          |    Cookie SSO / Native Auth                            |    -> AuthUser extractor
          v                                                        |    -> TokenVerifier (JWKS or Introspect)
+--------------------+                                             |    -> 4-step User Resolver -> GET /api/me
| External IdP /     | <---- JWKS (/.well-known/jwks.json) --------+
| OIDC Provider      |       or HTTP GET /internal/verify
+--------------------+       (optional private AUTH_INTERNAL_URL)
```

### Canonical `GET /api/config` Contract

Salawat preserves all original top-level fields (`google_auth_enabled`, `google_client_id`, `dev_auth_enabled`, `public_base_url`, `vapid_public_key`) for backward compatibility with older clients, and adds optional top-level `auth_base_url` / `auth_client_id` (omitted when unset) alongside the structured `auth` object:

```json
{
  "google_auth_enabled": true,
  "google_client_id": "123456.apps.googleusercontent.com",
  "dev_auth_enabled": false,
  "public_base_url": "https://api.example.com",
  "vapid_public_key": "...",
  "auth_base_url": "https://auth.example.com",
  "auth_client_id": "salawat-web",
  "auth": {
    "mode": "oidc",
    "provider_name": "Account",
    "issuer": "https://auth.example.com",
    "scopes": "openid profile email",
    "google_client_id": "123456.apps.googleusercontent.com",
    "clients": {
      "web": "salawat-web",
      "android": "salawat-android"
    },
    "endpoints": {
      "authorize_url": "https://auth.example.com/oauth/authorize",
      "token_url": "https://auth.example.com/oauth/token",
      "refresh_url": "https://auth.example.com/api/auth/refresh",
      "logout_url": "https://auth.example.com/api/auth/logout",
      "handoff_url": "https://auth.example.com/api/handoff",
      "session_check_url": "https://auth.example.com/api/session",
      "session_token_url": "https://auth.example.com/api/session/token",
      "native_google_url": "https://auth.example.com/api/auth/google",
      "native_login_url": "https://auth.example.com/api/auth/login",
      "native_register_url": "https://auth.example.com/api/auth/register",
      "account_url": null
    },
    "protocol": {
      "token_request_format": "form",
      "refresh_request_format": "json"
    },
    "features": {
      "pkce_web": true,
      "pkce_android": true,
      "pwa_handoff": true,
      "cookie_sso": true,
      "native_google": true,
      "native_password": true,
      "native_register": true,
      "builtin_google": true,
      "dev_auth": false
    }
  }
}
```

Key contract rules:

- **`auth.mode`**: `"builtin"` or `"oidc"`. In `"builtin"` mode, `issuer`, `clients.*`, and `endpoints.*` are `null`, and only `builtin_google` / `dev_auth` may be `true`.
- **`auth.protocol`**:
  - `token_request_format`: `"form"` (standard RFC 6749 `application/x-www-form-urlencoded`, default) or `"json"`.
  - `refresh_request_format`: defaults to `"form"` when `refresh_url` equals `token_url`, or `"json"` (`{ refresh_token, client_id }`) when `AUTH_REFRESH_URL` points to a distinct custom endpoint (overridable via `AUTH_REFRESH_FORMAT`).
- **`auth.features`** (computed strictly from non-empty backend config):
  - `pkce_web`: `mode == "oidc" && clients.web && endpoints.authorize_url && endpoints.token_url`
  - `pkce_android`: `mode == "oidc" && clients.android && endpoints.authorize_url && endpoints.token_url`
  - `pwa_handoff`: `mode == "oidc" && clients.web && endpoints.handoff_url`
  - `cookie_sso`: `mode == "oidc" && clients.web && endpoints.session_check_url && endpoints.session_token_url`
  - `native_google` / `native_password` / `native_register`: `mode == "oidc" && clients.android` and the matching `native_*_url` is set.
  - `builtin_google`: `GOOGLE_CLIENT_ID` is set.
  - `dev_auth`: `ALLOW_DEV_AUTH=true`.
- **`auth.google_client_id`**: Resolved from `AUTH_GOOGLE_CLIENT_ID` with fallback to `GOOGLE_CLIENT_ID`, letting Android Credential Manager fetch the Google Web Client ID dynamically without rebuilding the APK.
- **Canonical User Fetch Rule (Web & Android)**: External identity providers do not store Salawat's prayer location settings, custom display name, or DiceBear avatar overrides. After obtaining an `access_token` (and optional `refresh_token`) from any external endpoint, clients store the tokens and call Salawat `GET /api/me` to trigger 4-step user resolution and hydrate the canonical `UserDto` (which may also carry optional `role` and `is_owner` fields when provided by the external verifier, omitted for legacy sessions).

---

## 2. Plugging In an Existing OIDC / OAuth2 Provider (Zero Code Changes)

Copy `backend/.env.example` to `backend/.env` and configure the `AUTH_*` variables for your provider.

### Environment Variable Reference

| Variable | Default | Description |
|---|---|---|
| `AUTH_MODE` | `auto` | `auto` \| `builtin` \| `oidc`. In `auto`, resolves to `oidc` when `AUTH_ISSUER` or `AUTH_VERIFY_URL` is set, else `builtin`. |
| `AUTH_VERIFY_MODE` | `auto` | `auto` \| `jwks` \| `introspect`. `auto` selects `jwks` when `AUTH_ISSUER` or `AUTH_JWKS_URL` is set, else `introspect` if `AUTH_VERIFY_URL` is set. |
| `AUTH_PROVIDER_NAME` | `Account` | Public label displayed on sign-in buttons (e.g., `Single Sign-On`, `Keycloak`). |
| `AUTH_ISSUER` | *(unset)* | Exact expected JWT `iss` claim value (**verbatim**; keep/omit trailing slash to match your IdP's tokens). |
| `AUTH_PUBLIC_URL` | `AUTH_ISSUER` (trimmed) | Public base URL used to derive default browser/mobile endpoint URLs. |
| `AUTH_INTERNAL_URL` | *(unset)* | **Backend-only** internal Docker/LAN URL (**never** exposed in `GET /api/config`). Default base for `AUTH_JWKS_URL`. |
| `AUTH_JWKS_URL` | `{AUTH_INTERNAL_URL or AUTH_ISSUER}/.well-known/jwks.json` | JWKS endpoint fetched by `JwksVerifier` (`ES256` P-256 and `RS256`). |
| `AUTH_JWKS_CACHE_TTL_SECS` | `300` | Fallback JWKS cache TTL in seconds when the upstream response omits `Cache-Control: max-age`. |
| `AUTH_AUDIENCES` | *(unset)* | Optional comma-separated list of allowed JWT `aud` values (e.g. `salawat-web,salawat-android`). If empty, audience checking is disabled. |
| `AUTH_VERIFY_URL` | *(unset)* | HTTP verification URL for `IntrospectVerifier` (`GET`, e.g. `http://auth-internal:8080/internal/verify`). Required when `AUTH_VERIFY_MODE=introspect`. |
| `AUTH_VERIFY_COOKIE_NAME` | *(unset)* | Optional cookie name that enables forwarding the `Cookie` header to `AUTH_VERIFY_URL` when `Authorization` is absent. |
| `AUTH_WEB_CLIENT_ID` | *(unset)* | Public OAuth2 PKCE client ID for the Web/PWA client. |
| `AUTH_ANDROID_CLIENT_ID` | *(unset)* | Public OAuth2 PKCE / native client ID for the Android app. |
| `AUTH_GOOGLE_CLIENT_ID` | `GOOGLE_CLIENT_ID` | Optional Google Web Client ID advertised for Android Credential Manager in `oidc` mode. |
| `AUTH_SCOPES` | `openid profile email` | Space-separated OAuth2 scopes requested by PKCE clients. |
| `AUTH_AUTHORIZE_URL` | `{AUTH_PUBLIC_URL}/oauth/authorize` | Browser / Custom Tab PKCE authorization endpoint. |
| `AUTH_TOKEN_URL` | `{AUTH_PUBLIC_URL}/oauth/token` | OAuth2 authorization-code exchange endpoint. |
| `AUTH_TOKEN_FORMAT` | `form` | Request encoding for `AUTH_TOKEN_URL`: `form` (RFC 6749) or `json`. |
| `AUTH_REFRESH_URL` | `{AUTH_TOKEN_URL}` | Token refresh endpoint override (e.g. `https://auth.example.com/api/auth/refresh`). |
| `AUTH_REFRESH_FORMAT` | auto (`json` if custom `AUTH_REFRESH_URL`, else `form`) | Request encoding for `AUTH_REFRESH_URL`: `form` or `json`. |
| `AUTH_LOGOUT_URL` | *(unset)* | Optional external logout endpoint (`POST` with Bearer token + `{ refresh_token }`). |
| `AUTH_HANDOFF_URL` | *(unset)* | Optional external iOS standalone PWA handoff base URL (e.g. `https://auth.example.com/api/handoff`). |
| `AUTH_SESSION_CHECK_URL` | *(unset)* | Optional zero-redirect cookie SSO check endpoint (`GET`, `credentials: "include"`). |
| `AUTH_SESSION_TOKEN_URL` | *(unset)* | Optional zero-redirect cookie SSO token mint endpoint (`POST { client_id }`, `credentials: "include"`). |
| `AUTH_NATIVE_GOOGLE_URL` | *(unset)* | Optional Android native Google ID-token exchange endpoint (`POST { id_token, client_id }`). |
| `AUTH_NATIVE_LOGIN_URL` | *(unset)* | Optional Android native email/password login endpoint (`POST { email, password, client_id }`). |
| `AUTH_NATIVE_REGISTER_URL` | *(unset)* | Optional Android native registration endpoint (`POST { email, password, display_name, client_id }`). |
| `AUTH_ACCOUNT_URL` | *(unset)* | Optional external account-management page link displayed in Settings. |
| `GOOGLE_CLIENT_ID` | *(unset)* | Built-in Google Web Client ID. Also stays active during rollout for legacy Android APKs. |
| `ALLOW_DEV_AUTH` | `false` | Enables `POST /api/auth/dev` for local development/testing. Always `false` in production. |

### Required Redirect URIs & CORS

Register two **public** (no client secret, PKCE `S256` enabled) OAuth2 clients in your identity provider:

- **Web/PWA client** (`AUTH_WEB_CLIENT_ID`):
  - Redirect URI: `https://<your-pwa-domain>/auth/callback` (and `http://localhost:5173/auth/callback` for local Vite dev)
  - Web Origin / CORS: allow `https://<your-pwa-domain>` on your provider's token & refresh endpoints (required for browser PKCE token exchange).
- **Android client** (`AUTH_ANDROID_CLIENT_ID`):
  - Redirect URI: `salawat://auth/callback` (and optionally `com.salawat.app://auth/callback`).

### Provider Configuration Examples

#### Keycloak

```env
AUTH_MODE=oidc
AUTH_VERIFY_MODE=jwks
AUTH_PROVIDER_NAME=Keycloak
AUTH_ISSUER=https://keycloak.example.com/realms/salawat
AUTH_JWKS_URL=https://keycloak.example.com/realms/salawat/protocol/openid-connect/certs
AUTH_AUTHORIZE_URL=https://keycloak.example.com/realms/salawat/protocol/openid-connect/auth
AUTH_TOKEN_URL=https://keycloak.example.com/realms/salawat/protocol/openid-connect/token
AUTH_LOGOUT_URL=https://keycloak.example.com/realms/salawat/protocol/openid-connect/logout
AUTH_ACCOUNT_URL=https://keycloak.example.com/realms/salawat/account
AUTH_WEB_CLIENT_ID=salawat-web
AUTH_ANDROID_CLIENT_ID=salawat-android
AUTH_SCOPES=openid profile email
ALLOW_DEV_AUTH=false
```

#### Authentik

> Note: Authentik includes a trailing slash in its JWT `iss` claim — preserve it verbatim in `AUTH_ISSUER`.

```env
AUTH_MODE=oidc
AUTH_VERIFY_MODE=jwks
AUTH_PROVIDER_NAME=Authentik
AUTH_ISSUER=https://auth.example.com/application/o/salawat/
AUTH_JWKS_URL=https://auth.example.com/application/o/salawat/jwks/
AUTH_AUTHORIZE_URL=https://auth.example.com/application/o/authorize/
AUTH_TOKEN_URL=https://auth.example.com/application/o/token/
AUTH_LOGOUT_URL=https://auth.example.com/application/o/salawat/end-session/
AUTH_WEB_CLIENT_ID=salawat-web
AUTH_ANDROID_CLIENT_ID=salawat-android
AUTH_AUDIENCES=salawat-web,salawat-android
ALLOW_DEV_AUTH=false
```

#### Auth0

```env
AUTH_MODE=oidc
AUTH_VERIFY_MODE=jwks
AUTH_PROVIDER_NAME=Auth0
AUTH_ISSUER=https://your-tenant.us.auth0.com/
AUTH_JWKS_URL=https://your-tenant.us.auth0.com/.well-known/jwks.json
AUTH_AUTHORIZE_URL=https://your-tenant.us.auth0.com/authorize
AUTH_TOKEN_URL=https://your-tenant.us.auth0.com/oauth/token
AUTH_LOGOUT_URL=https://your-tenant.us.auth0.com/v2/logout
AUTH_WEB_CLIENT_ID=your-web-client-id
AUTH_ANDROID_CLIENT_ID=your-android-client-id
AUTH_AUDIENCES=https://api.example.com
AUTH_SCOPES=openid profile email offline_access
ALLOW_DEV_AUTH=false
```

#### Pocket ID / Authelia / Zitadel

Any OIDC provider that issues `RS256` or `ES256` JWT access tokens with PKCE `S256` works identically — point `AUTH_ISSUER`, `AUTH_JWKS_URL`, `AUTH_AUTHORIZE_URL`, and `AUTH_TOKEN_URL` to the values from your provider's `/.well-known/openid-configuration`. For example, with **Pocket ID**:

```env
AUTH_MODE=oidc
AUTH_VERIFY_MODE=jwks
AUTH_PROVIDER_NAME=Pocket ID
AUTH_ISSUER=https://id.example.com
AUTH_JWKS_URL=https://id.example.com/.well-known/jwks.json
AUTH_AUTHORIZE_URL=https://id.example.com/authorize
AUTH_TOKEN_URL=https://id.example.com/api/oidc/token
AUTH_WEB_CLIENT_ID=your-pocketid-web-client-id
AUTH_ANDROID_CLIENT_ID=your-pocketid-android-client-id
AUTH_SCOPES=openid profile email
ALLOW_DEV_AUTH=false
```

#### Custom External Auth Service (With Optional PWA Handoff, Cookie SSO & Native Android)

If you operate a custom OAuth2/OIDC auth service on the same Docker network as Salawat, set `AUTH_INTERNAL_URL` so backend verification stays on the private network while clients receive only public `https://auth.example.com` URLs:

```env
AUTH_MODE=oidc
AUTH_VERIFY_MODE=jwks
AUTH_PROVIDER_NAME=Account
AUTH_ISSUER=https://auth.example.com
AUTH_PUBLIC_URL=https://auth.example.com
AUTH_INTERNAL_URL=http://auth-internal:8080
AUTH_AUDIENCES=salawat-web,salawat-android
AUTH_WEB_CLIENT_ID=salawat-web
AUTH_ANDROID_CLIENT_ID=salawat-android

AUTH_REFRESH_URL=https://auth.example.com/api/auth/refresh
AUTH_REFRESH_FORMAT=json
AUTH_LOGOUT_URL=https://auth.example.com/api/auth/logout

# Optional iOS/iPadOS standalone PWA handoff:
#   POST {AUTH_HANDOFF_URL}              { client_id } -> { handoff_id, poll_secret, login_url, expires_in_seconds }
#   GET  {AUTH_HANDOFF_URL}/{handoff_id} (header: X-Handoff-Secret) -> 202 pending | 200 { access_token, refresh_token, expires_in }
AUTH_HANDOFF_URL=https://auth.example.com/api/handoff

# Optional zero-redirect Cookie SSO:
AUTH_SESSION_CHECK_URL=https://auth.example.com/api/session
AUTH_SESSION_TOKEN_URL=https://auth.example.com/api/session/token

# Optional native Android auth endpoints:
AUTH_NATIVE_GOOGLE_URL=https://auth.example.com/api/auth/google
AUTH_NATIVE_LOGIN_URL=https://auth.example.com/api/auth/login
AUTH_NATIVE_REGISTER_URL=https://auth.example.com/api/auth/register
```

---

## 3. Backend Verification Modes & Zero-Data-Loss User Linking

### Request Token Routing (`AuthUser` Extractor)

Every protected endpoint uses the `AuthUser` extractor in `backend/src/auth/mod.rs`, which routes credentials deterministically:

1. **Bearer JWT** (3 non-empty `.`-separated segments):
   - Verified exclusively via `state.token_verifier` (`verify_bearer`), then passed to the 4-step user resolver.
   - Never falls back to the local `sessions` table. If no verifier is configured, returns `401 Unauthorized`.
2. **Non-JWT Bearer token** (e.g., legacy 64-character hex Salawat session token):
   - Checked against the local SQLite `sessions` table first (`expires_at > now`).
   - If not found locally and the active verifier implements `supports_opaque_tokens() == true` (such as `IntrospectVerifier`), forwarded to `verify_bearer` + 4-step user resolver.
3. **No `Authorization` header**:
   - If `AUTH_VERIFY_COOKIE_NAME` is configured, the active verifier implements `supports_cookie_auth() == true`, and the request includes that cookie, forwarded to `verify_cookie` + 4-step user resolver.
   - Otherwise returns `401 Unauthorized`.

### Verification Mode A: `jwks` (`JwksVerifier`)

Located in `backend/src/auth/jwks.rs`:

- **Supported key types**: EC P-256 (`kty: "EC"`, `crv: "P-256"` -> `ES256`) and RSA (`kty: "RSA"` -> `RS256`).
- **Strict algorithm allowlist**: Only `Algorithm::ES256` and `Algorithm::RS256` are accepted; `none`, `HS256`, and other algorithms are rejected with `401 Unauthorized`.
- **Caching & key rotation**: Caches JWKS respecting upstream `Cache-Control: max-age` (falling back to `AUTH_JWKS_CACHE_TTL_SECS`, default `300s`). Unknown `kid` values trigger an immediate refresh subject to a 15-second cooldown to prevent random-`kid` DoS amplification. If a token omits `kid`, falls back to a single matching `use: "sig"` key.
- **Claim validation & mapping**: Validates `exp`, exact `iss == AUTH_ISSUER`, and `aud` when `AUTH_AUDIENCES` is non-empty. Reads both standard OIDC claims (`name`, `picture`, `email`, `email_verified`) and custom claims (`display_name`, `avatar_url`, `google_sub`, `role`, `is_owner`).
- **Transient outage safety**: If the JWKS endpoint cannot be reached, returns `503 Service Unavailable` (never `401`) so clients do not discard valid user sessions during upstream outages.

### Verification Mode B: `introspect` (`IntrospectVerifier`)

Located in `backend/src/auth/introspect.rs`:

- Sends `GET {AUTH_VERIFY_URL}` with a 5-second timeout, forwarding `Authorization: Bearer <token>` (or `Cookie: ...` for cookie auth).
- Expects `200 OK` JSON with `authenticated: true` and a `user` payload:
  ```json
  {
    "authenticated": true,
    "user": {
      "id": "usr_01...",
      "email": "user@example.com",
      "email_verified": true,
      "display_name": "Amina",
      "avatar_url": "https://...",
      "role": "member",
      "is_owner": false,
      "providers": {
        "google": { "sub": "110248495921238986420" },
        "github": { "id": "12345678" }
      }
    }
  }
  ```
- Maps upstream `401`/`403` (or `authenticated: false`) to `401 Unauthorized`, and upstream `5xx` or network timeouts to `503 Service Unavailable`.

### Zero-Data-Loss 4-Step User Resolution (`backend/src/auth/resolver.rs`)

Salawat upgrades existing SQLite databases non-destructively in `backend/src/db.rs`:

```sql
-- Added via ensure_column without rebuilding `users` (all 7 FK child tables remain intact)
ALTER TABLE users ADD COLUMN auth_user_id TEXT;
CREATE UNIQUE INDEX IF NOT EXISTS idx_users_auth_user_id
    ON users (auth_user_id) WHERE auth_user_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_users_email_lower
    ON users (lower(email)) WHERE email IS NOT NULL;
```

All 4 resolution steps execute atomically inside a **single SQLite connection lock** (with a retry on `UNIQUE` race conflicts) so parallel initial requests (e.g., `Promise.all([getMe(), listGroups()])`) never create duplicate rows:

| Step | Lookup Rule | Action | Profile Preservation |
|---|---|---|---|
| **1. `auth_user_id`** | `WHERE auth_user_id = subject` | Return user; backfill `email` only if currently `NULL`, and optionally backfill `google_sub` if currently synthetic `auth:%` and unused. | **Never** overwrites `display_name` or DiceBear `avatar_url`. |
| **2. `google_sub`** | `WHERE google_sub = identity.google_sub AND auth_user_id IS NULL` | Attach `auth_user_id = subject` and backfill `email` if `NULL`. If the `google_sub` row is already bound to a *different* `auth_user_id`, abort with **`409 Conflict`** to prevent account takeover. | **Never** overwrites `display_name` or DiceBear `avatar_url`. |
| **3. Verified `email`** | Only when `identity.email_verified == true`: `WHERE lower(email) = lower(?) AND auth_user_id IS NULL` (deprioritizing `dev:` rows, oldest first) | Attach `auth_user_id = subject`. Unverified emails are **never** auto-linked. | **Never** overwrites `display_name` or DiceBear `avatar_url`. |
| **4. New User** | No match found | Insert new user with `id = subject` (UUIDv4 fallback if `id` collides), `auth_user_id = subject`, `google_sub = identity.google_sub ?? "auth:<subject>"` (preserving `google_sub TEXT UNIQUE NOT NULL`). | Initializes `display_name` (from claim, email prefix, or `"Salawat User"`) and `avatar_url` **only** on first insert. |

---

## 4. Zero-Disruption Migration & Legacy Compatibility

Switching an existing self-hosted Salawat instance from `AUTH_MODE=builtin` to `AUTH_MODE=oidc` requires **no database wipe and no forced logouts**:

1. **Keep `GOOGLE_CLIENT_ID` configured during rollout**:
   - Older Android APKs that do not yet understand `GET /api/config`'s `auth` object continue reading top-level `google_auth_enabled` / `google_client_id` and signing in via `POST /api/auth/google`.
   - In `oidc` mode, the Web/PWA sign-in screen shows only the external provider flow (avoiding duplicate Google buttons), while Android uses `auth.google_client_id` for native Google sign-in if `features.native_google` is enabled.
2. **Existing SQLite sessions keep working**:
   - Users already signed in with legacy 64-character hex tokens (`salawat_auth_token` in Web `localStorage`, `auth_token` in Android `SessionStore`) keep authenticating via the `sessions` table until their session expires or they sign out.
3. **Seamless first login on the new provider**:
   - When an existing Google user signs in through your OIDC provider, Step 2 (`google_sub`) or Step 3 (verified `email`) attaches `auth_user_id` to their existing `users` row. Their `user_id`, group memberships, admin permissions, prayer logs, prayer location, reminders, custom `display_name`, and DiceBear `avatar_url` remain untouched.
4. **Resilient background token refresh**:
   - **Web / PWA**: `web/src/lib/api.ts` deduplicates concurrent refreshes via single-flight locking, and `web/src/sw.ts` + `web/src/lib/swAuthBridge.ts` proactively/reactively refresh short-lived JWTs during background push notification *"Prayed Now"* actions, syncing rotated refresh tokens back to open tabs via `SALAWAT_AUTH_TOKEN_REFRESHED`.
   - **Android**: Process-wide singleton `TokenManager` (shared across `SalawatViewModel`, `ApiClient`, Home Screen widgets, and `AlarmManager` reminder receivers) uses a Kotlin coroutine `Mutex` to refresh tokens before expiry or on `401`.
   - **Offline / `5xx` protection**: Both Web and Android clear stored credentials **only** on terminal auth errors (`400`/`401`/`403` from the refresh endpoint), never on offline errors or `503` upstream outages.

---

## 5. Writing and Registering a Custom Auth Provider

Salawat exposes clean provider abstractions across all three codebases so you can add non-OIDC or custom authentication schemes without rewriting UI or API plumbing.

### Backend (`backend/src/auth/`)

Module structure:
- `backend/src/auth/mod.rs` — `TokenVerifier` trait, `BoxFuture`, `VerifiedIdentity`, `AuthUser` extractor, `build_token_verifier`
- `backend/src/auth/jwks.rs` — `JwksCache` & `JwksVerifier` (`ES256` / `RS256`)
- `backend/src/auth/introspect.rs` — `IntrospectVerifier` (`GET /internal/verify`)
- `backend/src/auth/google.rs` — `GoogleIdTokenVerifier` (built-in Google auth)
- `backend/src/auth/resolver.rs` — `resolve_external_user` (4-step zero-data-loss SQLite user resolver)

Implement `TokenVerifier` (`Send + Sync`, returning `BoxFuture` with no extra crate dependencies):

```rust
use std::sync::Arc;
use salawat_backend::auth::{BoxFuture, TokenVerifier, VerifiedIdentity};
use salawat_backend::error::AppError;

pub struct MyCustomVerifier {
    // HTTP client, shared secret, public key, etc.
}

impl TokenVerifier for MyCustomVerifier {
    fn verify_bearer<'a>(
        &'a self,
        token: &'a str,
    ) -> BoxFuture<'a, Result<VerifiedIdentity, AppError>> {
        Box::pin(async move {
            // 1. Validate `token` against your provider (return AppError::Unauthorized on
            //    invalid/expired tokens, AppError::ServiceUnavailable on upstream outages).
            // 2. Return a normalized `VerifiedIdentity`:
            Ok(VerifiedIdentity {
                subject: "custom-user-id".to_string(),
                email: Some("user@example.com".to_string()),
                email_verified: true,
                display_name: Some("Amina".to_string()),
                avatar_url: None,
                google_sub: None,
                github_id: None,
                role: None,
                is_owner: None,
            })
        })
    }

    fn verify_cookie<'a>(
        &'a self,
        _cookie_header: &'a str,
    ) -> BoxFuture<'a, Result<VerifiedIdentity, AppError>> {
        Box::pin(async { Err(AppError::Unauthorized("Cookie auth not supported".into())) })
    }

    fn supports_opaque_tokens(&self) -> bool {
        true // Set true if your tokens are non-JWT opaque strings
    }

    fn supports_cookie_auth(&self) -> bool {
        false // Override `cookie_name()` as well if returning true
    }

    fn verifier_name(&self) -> &'static str {
        "my_custom"
    }
}
```

Inject your verifier into `AppState` using `salawat_backend::build_app_state_with_verifier(db, config, http_client, Some(Arc::new(my_verifier)))` (in `backend/src/lib.rs`), or add a new branch inside `build_token_verifier` (`backend/src/auth/mod.rs`). Once wired, `AuthUser` and `resolve_external_user` handle user linking and every protected API route automatically.

### Web / PWA (`web/src/lib/auth/`)

Module structure:
- `web/src/lib/auth/types.ts` — `AuthProvider` (including optional `checkCookieSession?`), `CookieSessionCheckResult`, `AuthProviderContext`, `AuthProviderRegistration`, `AuthSessionTokens`, `AuthCallbackResult`, `AuthRefreshError`, `PkceTransaction`
- `web/src/lib/auth/pkce.ts` — Web Crypto `S256` PKCE, JWT `exp`/`sub` inspection helpers & `sessionStorage` transaction persistence
- `web/src/lib/auth/refresh.ts` — Pure DOM-free `refreshOidcTokens` and `mintCookieSsoToken` shared by `ExternalOidcProvider`, `AuthManager`, and `web/src/sw.ts`
- `web/src/lib/auth/externalOidcProvider.ts` — Standard OIDC PKCE, iOS PWA handoff, Cookie SSO (`trySilentSso` & `checkCookieSession`), refresh & logout
- `web/src/lib/auth/builtinGoogleProvider.ts` — Built-in Google Sign-In adapter
- `web/src/lib/auth/sessionSync.ts` — Bootstrap and tab-resume OIDC session lifecycle sync (Cookie SSO sign-out/account-switch propagation, one-time PKCE binding probe, and throttled `GET /api/me` revalidation)
- `web/src/lib/auth/authManager.ts` & `index.ts` — Provider registry (`registerAuthProvider`, `unregisterAuthProvider`, `resolveAuthProvider`) and `AuthManager` with single-flight refresh & Cookie-SSO token renewal

Implement `AuthProvider` and register an `AuthProviderRegistration` via `registerAuthProvider` (custom registrations default to `priority: 10`, taking precedence over the built-in `oidc`/`builtin` entries at priority `0`):

```ts
import {
  AuthRefreshError,
  registerAuthProvider,
  type AuthCallbackResult,
  type AuthProvider,
  type AuthProviderContext,
  type AuthSessionTokens,
  type CookieSessionCheckResult,
} from './lib/auth';

function createMyCustomProvider(ctx: AuthProviderContext): AuthProvider {
  return {
    id: 'my-custom',
    mode: 'oidc',
    displayName: ctx.authConfig.provider_name,

    async startSignIn(options?: { redirectUri?: string }) {
      // Redirect user or open custom sign-in flow using `ctx.authConfig`
      const redirectUri = options?.redirectUri ?? `${ctx.origin ?? window.location.origin}/auth/callback`;
      void redirectUri;
    },

    async handleCallback(params: { search: string; hash: string }): Promise<AuthCallbackResult> {
      // Exchange callback credential for tokens (leave `user` unset so AuthManager calls GET /api/me)
      void params;
      return {
        kind: 'authenticated',
        tokens: {
          accessToken: '...',
          refreshToken: '...',
          expiresAtMs: Date.now() + 900_000,
          provider: 'oidc',
        },
      };
    },

    async checkCookieSession(): Promise<CookieSessionCheckResult> {
      // Optional: inspect an IdP cookie session endpoint for SSO sign-out / account-switch sync.
      // Return 'indeterminate' on network/5xx/offline errors so users are never signed out spuriously.
      return { status: 'indeterminate' };
    },

    async refreshAccessToken(refreshToken: string): Promise<AuthSessionTokens> {
      // Throw AuthRefreshError('auth_terminal', status, msg) on 400/401/403,
      // or AuthRefreshError('transient', status, msg) on offline/5xx so sessions aren't wiped.
      if (!refreshToken) {
        throw new AuthRefreshError('auth_terminal', 401, 'Missing refresh token');
      }
      return { accessToken: '...', refreshToken, provider: 'oidc' };
    },

    async logout(params: {
      accessToken: string | null;
      refreshToken: string | null;
      omitCredentials?: boolean;
    }) {
      // Best-effort upstream session revocation (honor omitCredentials to avoid clearing IdP cookies)
      void params;
    },
  };
}

// Register at app startup before AuthManager resolves the active provider:
registerAuthProvider({
  id: 'my-custom',
  priority: 10,
  matches: (authConfig) => authConfig.mode === 'oidc' && authConfig.issuer === 'https://auth.example.com',
  factory: (ctx) => createMyCustomProvider(ctx),
});
```

After `handleCallback` returns `{ kind: 'authenticated', tokens }`, `AuthManager` persists tokens to `localStorage`, syncs refresh metadata to the Service Worker IndexedDB bridge, and calls `GET /api/me` to load the user's Salawat profile.

### Android (`android/app/src/main/java/com/salawat/app/auth/`)

Module structure:
- `AuthModels.kt` — `AuthConfig`, `AuthTokens`, `AuthSignInResult`, `PendingPkceAuth`, `BrowserAuthRequest`, `AuthRefreshResult`, `AuthTokenStore`, JWT helpers
- `PkceHelper.kt` — Pure-JVM PKCE `S256` generator (uses `java.util.Base64` + `SHA-256`)
- `AuthProvider.kt` — `AuthProvider` interface & `AuthProviderRegistry`
- `BuiltinGoogleAuthProvider.kt` — Built-in Google Sign-In adapter
- `ExternalOidcAuthProvider.kt` — OIDC PKCE Custom Tabs + optional native Google/email-password flows
- `TokenManager.kt` — Process-wide `Mutex`-synchronized token refresh singleton
- `CustomTabLauncher.kt` — Zero-dependency Chrome Custom Tabs launcher (`ACTION_VIEW` + `android.support.customtabs.extra.SESSION` extras) with standard browser fallback

Implement `AuthProvider` (only override the flows your provider supports; all methods have default stubs) and register it on an `AuthProviderRegistry` instance:

```kotlin
package com.salawat.app.auth

class MyCustomAuthProvider : AuthProvider {
    override val mode: String = "my-custom"

    override fun supports(config: AuthConfig): Boolean =
        config.mode.equals(mode, ignoreCase = true)

    override suspend fun signInWithGoogleIdToken(
        serverUrl: String,
        config: AuthConfig,
        idToken: String
    ): AuthSignInResult {
        TODO("Exchange Google ID token with your auth backend")
    }

    override suspend fun signInWithPassword(
        serverUrl: String,
        config: AuthConfig,
        email: String,
        password: String
    ): AuthSignInResult {
        TODO("Optional: exchange email & password")
    }

    override suspend fun registerWithPassword(
        serverUrl: String,
        config: AuthConfig,
        email: String,
        password: String,
        displayName: String
    ): AuthSignInResult {
        TODO("Optional: register new account")
    }

    override fun buildBrowserAuthIntent(
        config: AuthConfig,
        redirectUri: String,
        nowMillis: Long
    ): BrowserAuthRequest {
        val pending = PkceHelper.createPendingAuth(redirectUri, nowMillis)
        val challenge = PkceHelper.computeCodeChallenge(pending.codeVerifier)
        val url = PkceHelper.buildAuthorizeUrl(
            authorizeEndpoint = requireNotNull(config.endpoints.authorizeUrl),
            clientId = requireNotNull(config.clients.android),
            redirectUri = pending.redirectUri,
            scopes = config.scopes,
            state = pending.state,
            codeChallenge = challenge
        )
        return BrowserAuthRequest(authorizeUrl = url, pendingPkce = pending)
    }

    override suspend fun exchangeAuthorizationCode(
        config: AuthConfig,
        code: String,
        pendingPkce: PendingPkceAuth
    ): AuthSignInResult {
        TODO("Exchange authorization code for AuthSignInResult(tokens = AuthTokens(...))")
    }

    override suspend fun refreshTokens(
        config: AuthConfig,
        refreshToken: String
    ): AuthRefreshResult {
        TODO("Return Refreshed(tokens), SessionExpired(status, msg), TransientError(msg), or NotRefreshable")
    }

    override suspend fun logout(
        serverUrl: String,
        config: AuthConfig,
        accessToken: String?,
        refreshToken: String?
    ) {
        // Best-effort upstream logout
    }
}

// Register on your AuthProviderRegistry instance (passed to TokenManager / ViewModel):
val registry = AuthProviderRegistry()
registry.register(MyCustomAuthProvider())
```

---

## 6. Android Deep Links, Custom Tabs & Build Configuration

### Auth Callback Deep Links

`android/app/src/main/AndroidManifest.xml` registers two OAuth2 callback intent filters on `MainActivity` (`android:launchMode="singleTop"`), alongside `<queries>` for `android.support.customtabs.action.CustomTabsService`:

- `salawat://auth/callback` *(default `redirect_uri` sent by the Android PKCE flow)*
- `com.salawat.app://auth/callback` *(also accepted as an alternative callback URI)*

Implementation safeguards in `MainActivity.kt` and `SessionStore.kt`:

- Auth callback URIs are routed **before** invite URIs (`salawat://join`) so OAuth redirects are never misparsed as group invites.
- `intent.data` is cleared immediately after dispatch so configuration changes (e.g., screen rotation) never replay an already-consumed OAuth authorization `code`.
- Pending PKCE transactions (`state`, `code_verifier`, `redirect_uri`, timestamp) are persisted in `SessionStore` (`SharedPreferences`) so the callback completes cleanly even if Android kills the app process while the Chrome Custom Tab is open.

You can test the auth callback deep link directly via `adb`:

```bash
adb shell am start -a android.intent.action.VIEW -d "salawat://auth/callback?code=test_code&state=test_state"
```

### Gradle Build Properties (`android/local.properties`)

`android/app/build.gradle.kts` reads optional build-time defaults from `android/local.properties` using `propOrDefault(...)`:

```properties
sdk.dir=/path/to/Android/Sdk
DEFAULT_SERVER_URL=https://api.example.com
GOOGLE_WEB_CLIENT_ID=
```

- **`DEFAULT_SERVER_URL`**: Sets `BuildConfig.DEFAULT_SERVER_URL`, the initial Salawat backend URL before the user customizes it in the app.
- **`GOOGLE_WEB_CLIENT_ID`**: Optional build-time fallback for `BuildConfig.GOOGLE_WEB_CLIENT_ID`. At runtime, `GoogleAuthHelper` prefers `auth.google_client_id` (then top-level `google_client_id`) returned by `GET /api/config`, so switching Google OAuth Client IDs on the backend usually requires **no APK rebuild**.
