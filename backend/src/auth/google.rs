use std::time::Duration;

use jsonwebtoken::{decode, decode_header, Algorithm, Validation};
use serde::Deserialize;

use crate::auth::jwks::{JwksCache, DEFAULT_UNKNOWN_KID_COOLDOWN_SECS};
use crate::error::AppError;
use crate::routes::AppState;

pub const GOOGLE_JWKS_URL: &str = "https://www.googleapis.com/oauth2/v3/certs";
const DEFAULT_GOOGLE_JWKS_TTL_SECS: u64 = 3600;

#[derive(Debug, Deserialize)]
pub struct GoogleClaims {
    pub sub: String,
    pub email: Option<String>,
    pub name: Option<String>,
    pub picture: Option<String>,
}

/// Built-in Google ID token verifier preserved for self-hosted Google Sign-In
/// and legacy Android APKs calling `POST /api/auth/google`.
#[derive(Clone)]
pub struct GoogleIdTokenVerifier {
    http_client: reqwest::Client,
    jwks_cache: JwksCache,
    client_id: String,
    jwks_url: String,
}

impl GoogleIdTokenVerifier {
    pub fn new(http_client: reqwest::Client, jwks_cache: JwksCache, client_id: String) -> Self {
        Self::with_jwks_url(http_client, jwks_cache, client_id, GOOGLE_JWKS_URL.to_string())
    }

    pub fn with_jwks_url(
        http_client: reqwest::Client,
        jwks_cache: JwksCache,
        client_id: String,
        jwks_url: String,
    ) -> Self {
        Self {
            http_client,
            jwks_cache,
            client_id,
            jwks_url,
        }
    }

    pub async fn verify(&self, id_token: &str) -> Result<GoogleClaims, AppError> {
        let header = decode_header(id_token)
            .map_err(|e| AppError::Unauthorized(format!("Invalid Google ID token header: {e}")))?;

        if header.alg != Algorithm::RS256 {
            return Err(AppError::Unauthorized(
                "Google ID token must use RS256".to_string(),
            ));
        }

        let kid = header
            .kid
            .ok_or_else(|| AppError::Unauthorized("Google ID token missing kid".to_string()))?;

        let jwk = self
            .jwks_cache
            .get_key(
                &self.http_client,
                &self.jwks_url,
                Some(&kid),
                Algorithm::RS256,
                Duration::from_secs(DEFAULT_GOOGLE_JWKS_TTL_SECS),
                Duration::from_secs(DEFAULT_UNKNOWN_KID_COOLDOWN_SECS),
            )
            .await?;

        let decoding_key = jwk.to_decoding_key(Algorithm::RS256)?;

        let mut validation = Validation::new(Algorithm::RS256);
        validation.set_audience(&[self.client_id.as_str()]);
        validation.set_issuer(&["https://accounts.google.com", "accounts.google.com"]);

        let data = decode::<GoogleClaims>(id_token, &decoding_key, &validation)
            .map_err(|e| AppError::Unauthorized(format!("Google ID token rejected: {e}")))?;

        Ok(data.claims)
    }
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

    let verifier = GoogleIdTokenVerifier::new(
        state.http_client.clone(),
        state.jwks_cache.clone(),
        client_id.to_string(),
    );
    verifier.verify(id_token).await
}
