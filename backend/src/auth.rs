use std::sync::Arc;
use std::time::{Duration, Instant};

use axum::extract::FromRequestParts;
use axum::http::request::Parts;
use chrono::{Duration as ChronoDuration, Utc};
use jsonwebtoken::{decode, decode_header, Algorithm, DecodingKey, Validation};
use rand::RngCore;
use serde::Deserialize;
use tokio::sync::RwLock;

use crate::db::Db;
use crate::error::AppError;
use crate::models::{CalculationMethodDto, MadhabDto, UserDto, UserLocationDto};
use crate::routes::AppState;

const GOOGLE_JWKS_URL: &str = "https://www.googleapis.com/oauth2/v3/certs";
const DEFAULT_JWKS_TTL_SECS: u64 = 3600;
const SESSION_TTL_DAYS: i64 = 90;

#[derive(Debug, Deserialize)]
pub struct GoogleClaims {
    pub sub: String,
    pub email: Option<String>,
    pub name: Option<String>,
    pub picture: Option<String>,
}

#[derive(Debug, Clone, Deserialize)]
struct Jwk {
    kid: String,
    n: String,
    e: String,
}

#[derive(Debug, Clone, Deserialize)]
struct JwksResponse {
    keys: Vec<Jwk>,
}

#[derive(Debug, Clone)]
struct CachedJwks {
    keys: Vec<Jwk>,
    expires_at: Instant,
}

#[derive(Clone, Default)]
pub struct JwksCache(Arc<RwLock<Option<CachedJwks>>>);

impl JwksCache {
    pub fn new() -> Self {
        Self(Arc::new(RwLock::new(None)))
    }

    async fn get_key(
        &self,
        client: &reqwest::Client,
        kid: &str,
    ) -> Result<Jwk, AppError> {
        {
            let guard = self.0.read().await;
            if let Some(cached) = guard.as_ref() {
                if Instant::now() < cached.expires_at {
                    if let Some(found) = cached.keys.iter().find(|k| k.kid == kid) {
                        return Ok(found.clone());
                    }
                }
            }
        }

        // Cache miss, expired, or unknown kid -> refresh from Google JWKS endpoint
        let resp = client
            .get(GOOGLE_JWKS_URL)
            .send()
            .await
            .map_err(|e| AppError::Internal(format!("Failed to fetch Google JWKS: {e}")))?;

        if !resp.status().is_success() {
            return Err(AppError::Internal(format!(
                "Google JWKS endpoint returned {}",
                resp.status()
            )));
        }

        let ttl_secs = resp
            .headers()
            .get(reqwest::header::CACHE_CONTROL)
            .and_then(|v| v.to_str().ok())
            .and_then(parse_max_age)
            .unwrap_or(DEFAULT_JWKS_TTL_SECS);

        let jwks = resp
            .json::<JwksResponse>()
            .await
            .map_err(|e| AppError::Internal(format!("Failed to parse Google JWKS: {e}")))?;

        let found = jwks
            .keys
            .iter()
            .find(|k| k.kid == kid)
            .cloned()
            .ok_or_else(|| AppError::Unauthorized("Unknown Google signing key".to_string()))?;

        let mut guard = self.0.write().await;
        *guard = Some(CachedJwks {
            keys: jwks.keys,
            expires_at: Instant::now() + Duration::from_secs(ttl_secs),
        });

        Ok(found)
    }
}

fn parse_max_age(cache_control: &str) -> Option<u64> {
    for part in cache_control.split(',') {
        let trimmed = part.trim();
        if let Some(val) = trimmed.strip_prefix("max-age=") {
            if let Ok(secs) = val.parse::<u64>() {
                return Some(secs.max(60));
            }
        }
    }
    None
}

pub async fn verify_google_id_token(
    state: &AppState,
    id_token: &str,
) -> Result<GoogleClaims, AppError> {
    let client_id = state.config.google_client_id.as_deref().ok_or_else(|| {
        AppError::NotImplemented(
            "Google Sign-In is not configured on this server (set GOOGLE_CLIENT_ID)".to_string(),
        )
    })?;

    let header = decode_header(id_token)
        .map_err(|e| AppError::Unauthorized(format!("Invalid Google ID token header: {e}")))?;
    let kid = header
        .kid
        .ok_or_else(|| AppError::Unauthorized("Google ID token missing kid".to_string()))?;

    let jwk = state
        .jwks_cache
        .get_key(&state.http_client, &kid)
        .await?;

    let decoding_key = DecodingKey::from_rsa_components(&jwk.n, &jwk.e)
        .map_err(|e| AppError::Internal(format!("Invalid RSA key from Google JWKS: {e}")))?;

    let mut validation = Validation::new(Algorithm::RS256);
    validation.set_audience(&[client_id]);
    validation.set_issuer(&["https://accounts.google.com", "accounts.google.com"]);

    let data = decode::<GoogleClaims>(id_token, &decoding_key, &validation)
        .map_err(|e| AppError::Unauthorized(format!("Google ID token rejected: {e}")))?;

    Ok(data.claims)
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
        let header = parts
            .headers
            .get(axum::http::header::AUTHORIZATION)
            .and_then(|v| v.to_str().ok())
            .ok_or_else(|| AppError::Unauthorized("Missing Authorization header".to_string()))?;

        let token = header
            .strip_prefix("Bearer ")
            .or_else(|| header.strip_prefix("bearer "))
            .map(str::trim)
            .filter(|t| !t.is_empty())
            .ok_or_else(|| AppError::Unauthorized("Invalid Bearer token".to_string()))?
            .to_string();

        let now = Utc::now().to_rfc3339();
        let user = state.db.with_conn(|conn| {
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
                Ok(UserDto {
                    id: row.get(0)?,
                    email: row.get(1)?,
                    display_name: row.get(2)?,
                    avatar_url: row.get(3)?,
                    location,
                })
            } else {
                Err(AppError::Unauthorized(
                    "Invalid or expired session".to_string(),
                ))
            }
        })?;

        Ok(AuthUser { token, user })
    }
}
