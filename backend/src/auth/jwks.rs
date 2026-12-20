use std::sync::Arc;
use std::time::{Duration, Instant};

use jsonwebtoken::{decode, decode_header, Algorithm, DecodingKey, Validation};
use serde::{Deserialize, Deserializer};
use tokio::sync::{Mutex, RwLock};

use crate::auth::{BoxFuture, TokenVerifier, VerifiedIdentity};
use crate::error::AppError;

pub const DEFAULT_UNKNOWN_KID_COOLDOWN_SECS: u64 = 15;
const JWKS_HTTP_TIMEOUT_SECS: u64 = 5;

#[derive(Debug, Clone, Deserialize)]
pub struct Jwk {
    pub kty: String,
    #[serde(default)]
    pub kid: Option<String>,
    #[serde(rename = "use", default)]
    pub use_: Option<String>,
    #[serde(default)]
    pub alg: Option<String>,
    // RSA components
    #[serde(default)]
    pub n: Option<String>,
    #[serde(default)]
    pub e: Option<String>,
    // EC components
    #[serde(default)]
    pub crv: Option<String>,
    #[serde(default)]
    pub x: Option<String>,
    #[serde(default)]
    pub y: Option<String>,
}

impl Jwk {
    fn is_signing_key(&self) -> bool {
        match self.use_.as_deref() {
            None => true,
            Some(u) => u.eq_ignore_ascii_case("sig"),
        }
    }

    fn matches_algorithm(&self, alg: Algorithm) -> bool {
        if !self.is_signing_key() {
            return false;
        }
        if let Some(jwk_alg) = self.alg.as_deref() {
            let expected = match alg {
                Algorithm::ES256 => "ES256",
                Algorithm::RS256 => "RS256",
                _ => return false,
            };
            if !jwk_alg.eq_ignore_ascii_case(expected) {
                return false;
            }
        }
        match alg {
            Algorithm::ES256 => {
                self.kty == "EC"
                    && self.crv.as_deref() == Some("P-256")
                    && self.x.as_deref().map(|s| !s.is_empty()).unwrap_or(false)
                    && self.y.as_deref().map(|s| !s.is_empty()).unwrap_or(false)
            }
            Algorithm::RS256 => {
                self.kty == "RSA"
                    && self.n.as_deref().map(|s| !s.is_empty()).unwrap_or(false)
                    && self.e.as_deref().map(|s| !s.is_empty()).unwrap_or(false)
            }
            _ => false,
        }
    }

    pub fn to_decoding_key(&self, alg: Algorithm) -> Result<DecodingKey, AppError> {
        if !self.matches_algorithm(alg) {
            return Err(AppError::Unauthorized(
                "Signing key does not match JWT algorithm".to_string(),
            ));
        }

        match alg {
            Algorithm::ES256 => {
                let x = self.x.as_deref().ok_or_else(|| {
                    AppError::ServiceUnavailable("EC JWK missing x coordinate".to_string())
                })?;
                let y = self.y.as_deref().ok_or_else(|| {
                    AppError::ServiceUnavailable("EC JWK missing y coordinate".to_string())
                })?;
                DecodingKey::from_ec_components(x, y).map_err(|e| {
                    AppError::ServiceUnavailable(format!("Invalid EC P-256 JWK: {e}"))
                })
            }
            Algorithm::RS256 => {
                let n = self.n.as_deref().ok_or_else(|| {
                    AppError::ServiceUnavailable("RSA JWK missing modulus n".to_string())
                })?;
                let e = self.e.as_deref().ok_or_else(|| {
                    AppError::ServiceUnavailable("RSA JWK missing exponent e".to_string())
                })?;
                DecodingKey::from_rsa_components(n, e).map_err(|e| {
                    AppError::ServiceUnavailable(format!("Invalid RSA JWK: {e}"))
                })
            }
            _ => Err(AppError::Unauthorized(
                "Unsupported JWT signing algorithm".to_string(),
            )),
        }
    }
}

#[derive(Debug, Clone, Deserialize)]
struct JwksResponse {
    keys: Vec<Jwk>,
}

#[derive(Debug, Clone)]
struct CachedJwks {
    keys: Vec<Jwk>,
    fetched_at: Instant,
    expires_at: Instant,
}

#[derive(Clone)]
pub struct JwksCache {
    inner: Arc<RwLock<Option<CachedJwks>>>,
    refresh_lock: Arc<Mutex<()>>,
}

impl Default for JwksCache {
    fn default() -> Self {
        Self::new()
    }
}

impl JwksCache {
    pub fn new() -> Self {
        Self {
            inner: Arc::new(RwLock::new(None)),
            refresh_lock: Arc::new(Mutex::new(())),
        }
    }

    pub async fn get_key(
        &self,
        client: &reqwest::Client,
        jwks_url: &str,
        kid: Option<&str>,
        alg: Algorithm,
        default_ttl: Duration,
        unknown_kid_cooldown: Duration,
    ) -> Result<Jwk, AppError> {
        if let Some(result) = self.try_cached(kid, alg, unknown_kid_cooldown).await {
            return result;
        }

        let _refresh_guard = self.refresh_lock.lock().await;

        // Re-check cache after acquiring refresh lock in case another task just refreshed.
        if let Some(result) = self.try_cached(kid, alg, unknown_kid_cooldown).await {
            return result;
        }

        let resp = client
            .get(jwks_url)
            .timeout(Duration::from_secs(JWKS_HTTP_TIMEOUT_SECS))
            .send()
            .await
            .map_err(|e| {
                AppError::ServiceUnavailable(format!("Failed to fetch JWKS from {jwks_url}: {e}"))
            })?;

        if !resp.status().is_success() {
            return Err(AppError::ServiceUnavailable(format!(
                "JWKS endpoint returned {}",
                resp.status()
            )));
        }

        let ttl = resp
            .headers()
            .get(reqwest::header::CACHE_CONTROL)
            .and_then(|v| v.to_str().ok())
            .and_then(parse_max_age)
            .map(Duration::from_secs)
            .unwrap_or(default_ttl);

        let jwks = resp.json::<JwksResponse>().await.map_err(|e| {
            AppError::ServiceUnavailable(format!("Failed to parse JWKS payload: {e}"))
        })?;

        let now = Instant::now();
        let found = select_matching_key(&jwks.keys, kid, alg);

        {
            let mut guard = self.inner.write().await;
            *guard = Some(CachedJwks {
                keys: jwks.keys,
                fetched_at: now,
                expires_at: now + ttl,
            });
        }

        found.ok_or_else(|| AppError::Unauthorized("Unknown signing key".to_string()))
    }

    async fn try_cached(
        &self,
        kid: Option<&str>,
        alg: Algorithm,
        unknown_kid_cooldown: Duration,
    ) -> Option<Result<Jwk, AppError>> {
        let guard = self.inner.read().await;
        let cached = guard.as_ref()?;
        let now = Instant::now();
        if now >= cached.expires_at {
            return None;
        }
        if let Some(found) = select_matching_key(&cached.keys, kid, alg) {
            return Some(Ok(found));
        }
        if now.saturating_duration_since(cached.fetched_at) < unknown_kid_cooldown {
            return Some(Err(AppError::Unauthorized(
                "Unknown signing key".to_string(),
            )));
        }
        None
    }
}

fn select_matching_key(keys: &[Jwk], kid: Option<&str>, alg: Algorithm) -> Option<Jwk> {
    if let Some(target_kid) = kid {
        keys.iter()
            .find(|k| k.kid.as_deref() == Some(target_kid) && k.matches_algorithm(alg))
            .cloned()
    } else {
        let mut matches = keys.iter().filter(|k| k.matches_algorithm(alg));
        let first = matches.next()?;
        if matches.next().is_some() {
            // Ambiguous when JWT omits `kid` and multiple compatible signing keys exist.
            return None;
        }
        Some(first.clone())
    }
}

pub(crate) fn parse_max_age(cache_control: &str) -> Option<u64> {
    for part in cache_control.split(',') {
        let trimmed = part.trim();
        if let Some((directive, value)) = trimmed.split_once('=') {
            if directive.trim().eq_ignore_ascii_case("max-age") {
                let clean = value.trim().trim_matches('"');
                if let Ok(secs) = clean.parse::<u64>() {
                    if secs > 0 {
                        return Some(secs);
                    }
                }
            }
        }
    }
    None
}

#[derive(Debug, Clone, Deserialize)]
#[serde(untagged)]
pub(crate) enum StringOrInt {
    Str(String),
    Int(i64),
    UInt(u64),
}

impl StringOrInt {
    pub(crate) fn into_non_empty_string(self) -> Option<String> {
        let s = match self {
            Self::Str(v) => v.trim().to_string(),
            Self::Int(v) => v.to_string(),
            Self::UInt(v) => v.to_string(),
        };
        if s.is_empty() {
            None
        } else {
            Some(s)
        }
    }
}

pub(crate) fn deserialize_opt_bool<'de, D>(deserializer: D) -> Result<Option<bool>, D::Error>
where
    D: Deserializer<'de>,
{
    #[derive(Deserialize)]
    #[serde(untagged)]
    enum BoolOrString {
        Bool(bool),
        Str(String),
    }

    let opt = Option::<BoolOrString>::deserialize(deserializer)?;
    Ok(match opt {
        None => None,
        Some(BoolOrString::Bool(b)) => Some(b),
        Some(BoolOrString::Str(s)) => match s.trim().to_ascii_lowercase().as_str() {
            "true" | "1" => Some(true),
            "false" | "0" => Some(false),
            _ => None,
        },
    })
}

#[derive(Debug, Default, Deserialize)]
struct JwtGoogleProvider {
    #[serde(default)]
    sub: Option<String>,
}

#[derive(Debug, Default, Deserialize)]
struct JwtGithubProvider {
    #[serde(default)]
    id: Option<StringOrInt>,
}

#[derive(Debug, Default, Deserialize)]
struct JwtProviders {
    #[serde(default)]
    google: Option<JwtGoogleProvider>,
    #[serde(default)]
    github: Option<JwtGithubProvider>,
}

#[derive(Debug, Deserialize)]
struct ExternalJwtClaims {
    sub: String,
    #[serde(default)]
    email: Option<String>,
    #[serde(default, deserialize_with = "deserialize_opt_bool")]
    email_verified: Option<bool>,
    #[serde(default)]
    display_name: Option<String>,
    #[serde(default)]
    name: Option<String>,
    #[serde(default)]
    avatar_url: Option<String>,
    #[serde(default)]
    picture: Option<String>,
    #[serde(default)]
    google_sub: Option<String>,
    #[serde(default)]
    github_id: Option<StringOrInt>,
    #[serde(default)]
    role: Option<String>,
    #[serde(default, deserialize_with = "deserialize_opt_bool")]
    is_owner: Option<bool>,
    #[serde(default)]
    providers: Option<JwtProviders>,
}

fn trim_non_empty(opt: Option<String>) -> Option<String> {
    opt.map(|s| s.trim().to_string()).filter(|s| !s.is_empty())
}

/// Standard OIDC / JWT verifier using an upstream JWKS endpoint.
///
/// Supports ES256 (EC P-256) and RS256 (RSA) signing keys, strict algorithm allowlisting,
/// issuer validation, optional audience validation, JWKS caching, and unknown-`kid` refresh cooldown.
#[derive(Clone)]
pub struct JwksVerifier {
    http_client: reqwest::Client,
    jwks_url: String,
    issuer: String,
    audiences: Vec<String>,
    default_ttl: Duration,
    unknown_kid_cooldown: Duration,
    cache: JwksCache,
}

impl JwksVerifier {
    pub fn new(
        http_client: reqwest::Client,
        jwks_url: String,
        issuer: String,
        audiences: Vec<String>,
        default_ttl: Duration,
    ) -> Self {
        Self {
            http_client,
            jwks_url,
            issuer,
            audiences,
            default_ttl,
            unknown_kid_cooldown: Duration::from_secs(DEFAULT_UNKNOWN_KID_COOLDOWN_SECS),
            cache: JwksCache::new(),
        }
    }

    pub fn with_unknown_kid_cooldown(mut self, cooldown: Duration) -> Self {
        self.unknown_kid_cooldown = cooldown;
        self
    }

    async fn verify_jwt(&self, token: &str) -> Result<VerifiedIdentity, AppError> {
        let header = decode_header(token)
            .map_err(|e| AppError::Unauthorized(format!("Invalid JWT header: {e}")))?;

        let alg = match header.alg {
            Algorithm::ES256 => Algorithm::ES256,
            Algorithm::RS256 => Algorithm::RS256,
            other => {
                return Err(AppError::Unauthorized(format!(
                    "Unsupported JWT signing algorithm: {other:?}"
                )));
            }
        };

        let jwk = self
            .cache
            .get_key(
                &self.http_client,
                &self.jwks_url,
                header.kid.as_deref(),
                alg,
                self.default_ttl,
                self.unknown_kid_cooldown,
            )
            .await?;

        let decoding_key = jwk.to_decoding_key(alg)?;

        let mut validation = Validation::new(alg);
        validation.validate_exp = true;
        validation.set_required_spec_claims(&["exp", "sub", "iss"]);
        validation.set_issuer(&[self.issuer.as_str()]);
        if self.audiences.is_empty() {
            validation.validate_aud = false;
        } else {
            validation.validate_aud = true;
            let aud_refs: Vec<&str> = self.audiences.iter().map(String::as_str).collect();
            validation.set_audience(&aud_refs);
        }

        let token_data = decode::<ExternalJwtClaims>(token, &decoding_key, &validation)
            .map_err(|e| AppError::Unauthorized(format!("JWT verification failed: {e}")))?;
        let claims = token_data.claims;

        let subject = claims.sub.trim().to_string();
        if subject.is_empty() {
            return Err(AppError::Unauthorized("JWT sub claim is empty".to_string()));
        }

        let provider_google_sub = claims
            .providers
            .as_ref()
            .and_then(|p| p.google.as_ref())
            .and_then(|g| trim_non_empty(g.sub.clone()));
        let provider_github_id = claims
            .providers
            .and_then(|p| p.github)
            .and_then(|g| g.id)
            .and_then(StringOrInt::into_non_empty_string);

        Ok(VerifiedIdentity {
            subject,
            email: trim_non_empty(claims.email),
            email_verified: claims.email_verified.unwrap_or(false),
            display_name: trim_non_empty(claims.display_name)
                .or_else(|| trim_non_empty(claims.name)),
            avatar_url: trim_non_empty(claims.avatar_url)
                .or_else(|| trim_non_empty(claims.picture)),
            google_sub: trim_non_empty(claims.google_sub).or(provider_google_sub),
            github_id: claims
                .github_id
                .and_then(StringOrInt::into_non_empty_string)
                .or(provider_github_id),
            role: trim_non_empty(claims.role),
            is_owner: claims.is_owner,
        })
    }
}

impl TokenVerifier for JwksVerifier {
    fn verify_bearer<'a>(
        &'a self,
        token: &'a str,
    ) -> BoxFuture<'a, Result<VerifiedIdentity, AppError>> {
        Box::pin(async move { self.verify_jwt(token).await })
    }

    fn verifier_name(&self) -> &'static str {
        "jwks"
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parse_max_age_handles_standard_and_quoted_values() {
        assert_eq!(parse_max_age("public, max-age=300"), Some(300));
        assert_eq!(parse_max_age("MAX-AGE=\"120\", must-revalidate"), Some(120));
        assert_eq!(parse_max_age("no-cache, max-age=0"), None);
        assert_eq!(parse_max_age("no-store"), None);
    }

    #[test]
    fn select_matching_key_falls_back_to_single_compatible_sig_key_when_kid_omitted() {
        let ec_key = Jwk {
            kty: "EC".to_string(),
            kid: Some("ec-1".to_string()),
            use_: Some("sig".to_string()),
            alg: Some("ES256".to_string()),
            n: None,
            e: None,
            crv: Some("P-256".to_string()),
            x: Some("xval".to_string()),
            y: Some("yval".to_string()),
        };
        let enc_key = Jwk {
            kty: "EC".to_string(),
            kid: Some("ec-enc".to_string()),
            use_: Some("enc".to_string()),
            alg: None,
            n: None,
            e: None,
            crv: Some("P-256".to_string()),
            x: Some("xval".to_string()),
            y: Some("yval".to_string()),
        };

        let keys = vec![ec_key.clone(), enc_key];
        let found = select_matching_key(&keys, None, Algorithm::ES256).unwrap();
        assert_eq!(found.kid.as_deref(), Some("ec-1"));

        // Two compatible sig keys without kid -> ambiguous -> None
        let mut ec_key2 = ec_key.clone();
        ec_key2.kid = Some("ec-2".to_string());
        assert!(select_matching_key(&[ec_key, ec_key2], None, Algorithm::ES256).is_none());
    }
}
