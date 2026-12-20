use std::future::Future;
use std::pin::Pin;
use std::sync::Arc;
use std::time::Duration;

use axum::extract::FromRequestParts;
use axum::http::request::Parts;
use chrono::{Duration as ChronoDuration, Utc};
use rand::RngCore;

use crate::config::{AuthMode, AuthVerifyMode, Config};
use crate::db::Db;
use crate::error::AppError;
use crate::models::{CalculationMethodDto, MadhabDto, UserDto, UserLocationDto};
use crate::routes::AppState;

pub mod google;
pub mod introspect;
pub mod jwks;
pub mod resolver;

pub use google::{verify_google_id_token, GoogleClaims, GoogleIdTokenVerifier};
pub use introspect::IntrospectVerifier;
pub use jwks::{JwksCache, JwksVerifier};
pub use resolver::resolve_external_user;

const SESSION_TTL_DAYS: i64 = 90;

pub type BoxFuture<'a, T> = Pin<Box<dyn Future<Output = T> + Send + 'a>>;

/// Normalized identity extracted from an external authentication provider.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct VerifiedIdentity {
    pub subject: String,
    pub email: Option<String>,
    pub email_verified: bool,
    pub display_name: Option<String>,
    pub avatar_url: Option<String>,
    pub google_sub: Option<String>,
    pub github_id: Option<String>,
    pub role: Option<String>,
    pub is_owner: Option<bool>,
}

/// Pluggable backend authentication verifier.
///
/// Built-in implementations include [`JwksVerifier`] (standard OIDC/JWT via ES256/RS256 JWKS)
/// and [`IntrospectVerifier`] (HTTP token/cookie verification against an external auth service).
/// Custom verifiers can be injected into [`AppState`] via [`crate::build_app_state_with_verifier`].
pub trait TokenVerifier: Send + Sync {
    fn verify_bearer<'a>(
        &'a self,
        token: &'a str,
    ) -> BoxFuture<'a, Result<VerifiedIdentity, AppError>>;

    fn verify_cookie<'a>(
        &'a self,
        _cookie_header: &'a str,
    ) -> BoxFuture<'a, Result<VerifiedIdentity, AppError>> {
        Box::pin(async {
            Err(AppError::Unauthorized(
                "Cookie authentication is not supported by this verifier".to_string(),
            ))
        })
    }

    fn supports_opaque_tokens(&self) -> bool {
        false
    }

    fn supports_cookie_auth(&self) -> bool {
        false
    }

    /// Optional specific cookie name required in the `Cookie` header before calling `verify_cookie`.
    fn cookie_name(&self) -> Option<&str> {
        None
    }

    fn verifier_name(&self) -> &'static str;
}

/// Build the configured external [`TokenVerifier`] from [`Config`], or `None` in `builtin` mode.
pub fn build_token_verifier(
    config: &Config,
    http_client: reqwest::Client,
) -> Option<Arc<dyn TokenVerifier>> {
    if config.auth.effective_mode() != AuthMode::Oidc {
        return None;
    }

    match config.auth.effective_verify_mode() {
        AuthVerifyMode::Jwks => {
            let Some(jwks_url) = config.auth.effective_jwks_url() else {
                tracing::error!(
                    "AUTH_MODE=oidc with JWKS verification requires AUTH_ISSUER, AUTH_INTERNAL_URL, or AUTH_JWKS_URL"
                );
                return None;
            };
            let Some(issuer) = config.auth.effective_issuer() else {
                tracing::error!("AUTH_MODE=oidc with JWKS verification requires AUTH_ISSUER");
                return None;
            };
            Some(Arc::new(JwksVerifier::new(
                http_client,
                jwks_url,
                issuer,
                config.auth.audiences.clone(),
                Duration::from_secs(config.auth.jwks_cache_ttl_secs),
            )))
        }
        AuthVerifyMode::Introspect => {
            let Some(verify_url) = config.auth.effective_verify_url() else {
                tracing::error!("AUTH_VERIFY_MODE=introspect requires AUTH_VERIFY_URL");
                return None;
            };
            Some(Arc::new(IntrospectVerifier::new(
                http_client,
                verify_url,
                config.auth.verify_cookie_name.clone(),
            )))
        }
    }
}

/// Returns true if `token` has the standard 3 non-empty dot-separated JWT segments.
pub fn is_jwt_format(token: &str) -> bool {
    let mut parts = token.split('.');
    match (parts.next(), parts.next(), parts.next(), parts.next()) {
        (Some(h), Some(p), Some(s), None) => !h.is_empty() && !p.is_empty() && !s.is_empty(),
        _ => false,
    }
}

/// Returns true if a raw HTTP `Cookie` header contains `name` with a non-empty value.
pub fn cookie_header_has_name(cookie_header: &str, name: &str) -> bool {
    for pair in cookie_header.split(';') {
        if let Some((k, v)) = pair.split_once('=') {
            if k.trim() == name && !v.trim().is_empty() {
                return true;
            }
        }
    }
    false
}

pub fn create_session(db: &Db, user_id: &str) -> Result<String, AppError> {
    let mut bytes = [0u8; 32];
    rand::thread_rng().fill_bytes(&mut bytes);
    let token = bytes.iter().map(|b| format!("{b:02x}")).collect::<String>();
    let now = Utc::now();
    let expires_at = now + ChronoDuration::days(SESSION_TTL_DAYS);

    db.with_conn(|conn| {
        conn.execute(
            "INSERT INTO sessions (token, user_id, created_at, expires_at) VALUES (?1, ?2, ?3, ?4)",
            rusqlite::params![token, user_id, now.to_rfc3339(), expires_at.to_rfc3339()],
        )?;
        Ok(())
    })?;

    Ok(token)
}

pub fn user_location_from_columns(
    latitude: Option<f64>,
    longitude: Option<f64>,
    timezone: Option<String>,
    calculation_method: Option<String>,
    madhab: Option<String>,
) -> Option<UserLocationDto> {
    let (Some(lat), Some(lon), Some(tz_raw)) = (latitude, longitude, timezone) else {
        return None;
    };
    if !lat.is_finite()
        || !(-90.0..=90.0).contains(&lat)
        || !lon.is_finite()
        || !(-180.0..=180.0).contains(&lon)
    {
        return None;
    }
    let tz = tz_raw.trim().parse::<chrono_tz::Tz>().ok()?;
    let method = calculation_method
        .as_deref()
        .and_then(CalculationMethodDto::parse)
        .unwrap_or(CalculationMethodDto::MuslimWorldLeague);
    let madhab = madhab
        .as_deref()
        .and_then(MadhabDto::parse)
        .unwrap_or(MadhabDto::Shafi);

    Some(UserLocationDto {
        latitude: lat,
        longitude: lon,
        timezone: tz.name().to_string(),
        calculation_method: method,
        madhab,
    })
}

fn lookup_legacy_session(db: &Db, token: &str) -> Result<Option<UserDto>, AppError> {
    let now = Utc::now().to_rfc3339();
    db.with_conn(|conn| {
        let mut stmt = conn.prepare(
            "SELECT u.id, u.email, u.display_name, u.avatar_url,
                    u.latitude, u.longitude, u.timezone, u.calculation_method, u.madhab
             FROM sessions s
             JOIN users u ON u.id = s.user_id
             WHERE s.token = ?1 AND s.expires_at > ?2",
        )?;
        let mut rows = stmt.query(rusqlite::params![token, now])?;
        if let Some(row) = rows.next()? {
            let location = user_location_from_columns(
                row.get(4)?,
                row.get(5)?,
                row.get(6)?,
                row.get(7)?,
                row.get(8)?,
            );
            Ok(Some(UserDto {
                id: row.get(0)?,
                email: row.get(1)?,
                display_name: row.get(2)?,
                avatar_url: row.get(3)?,
                location,
                role: None,
                is_owner: None,
            }))
        } else {
            Ok(None)
        }
    })
}

#[derive(Debug, Clone)]
pub struct AuthUser {
    pub token: String,
    pub user: UserDto,
}

impl FromRequestParts<AppState> for AuthUser {
    type Rejection = AppError;

    async fn from_request_parts(
        parts: &mut Parts,
        state: &AppState,
    ) -> Result<Self, Self::Rejection> {
        if let Some(auth_header_val) = parts.headers.get(axum::http::header::AUTHORIZATION) {
            let header = auth_header_val
                .to_str()
                .map_err(|_| AppError::Unauthorized("Invalid Authorization header".to_string()))?;

            let token = header
                .strip_prefix("Bearer ")
                .or_else(|| header.strip_prefix("bearer "))
                .map(str::trim)
                .filter(|t| !t.is_empty())
                .ok_or_else(|| AppError::Unauthorized("Invalid Bearer token".to_string()))?
                .to_string();

            // Route 1: 3-segment JWT -> external TokenVerifier ONLY (never fall back to sessions).
            if is_jwt_format(&token) {
                let verifier = state.token_verifier.as_ref().ok_or_else(|| {
                    AppError::Unauthorized("External JWT authentication is not enabled".to_string())
                })?;
                let identity = verifier.verify_bearer(&token).await?;
                let user = resolve_external_user(&state.db, &identity)?;
                return Ok(AuthUser { token, user });
            }

            // Route 2: Non-JWT Bearer token -> local sessions table first, then opaque verifier.
            if let Some(user) = lookup_legacy_session(&state.db, &token)? {
                return Ok(AuthUser { token, user });
            }

            if let Some(verifier) = &state.token_verifier {
                if verifier.supports_opaque_tokens() {
                    let identity = verifier.verify_bearer(&token).await?;
                    let user = resolve_external_user(&state.db, &identity)?;
                    return Ok(AuthUser { token, user });
                }
            }

            return Err(AppError::Unauthorized(
                "Invalid or expired session".to_string(),
            ));
        }

        // Route 3: No Authorization header -> Cookie auth if enabled on the verifier.
        if let Some(verifier) = &state.token_verifier {
            if verifier.supports_cookie_auth() {
                if let Some(cookie_header) = parts
                    .headers
                    .get(axum::http::header::COOKIE)
                    .and_then(|v| v.to_str().ok())
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                {
                    let cookie_matches = match verifier.cookie_name() {
                        Some(name) => cookie_header_has_name(cookie_header, name),
                        None => true,
                    };
                    if cookie_matches {
                        let identity = verifier.verify_cookie(cookie_header).await?;
                        let user = resolve_external_user(&state.db, &identity)?;
                        return Ok(AuthUser {
                            token: String::new(),
                            user,
                        });
                    }
                }
            }
        }

        Err(AppError::Unauthorized(
            "Missing Authorization header".to_string(),
        ))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn is_jwt_format_distinguishes_jwt_from_hex_tokens() {
        assert!(is_jwt_format("eyJhbGciOiJFUzI1NiJ9.eyJzdWIiOiIxIn0.sig"));
        assert!(!is_jwt_format(
            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        ));
        assert!(!is_jwt_format("a.b"));
        assert!(!is_jwt_format("a.b.c.d"));
        assert!(!is_jwt_format("a..c"));
        assert!(!is_jwt_format(".b.c"));
        assert!(!is_jwt_format("a.b."));
    }

    #[test]
    fn cookie_header_has_name_matches_exact_non_empty_cookie() {
        assert!(cookie_header_has_name(
            "theme=dark; auth_session=abc123; foo=bar",
            "auth_session"
        ));
        assert!(!cookie_header_has_name(
            "theme=dark; my_auth_session=abc123",
            "auth_session"
        ));
        assert!(!cookie_header_has_name("auth_session=", "auth_session"));
        assert!(!cookie_header_has_name("auth_session=   ", "auth_session"));
    }
}
