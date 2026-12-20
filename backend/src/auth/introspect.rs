use std::time::Duration;

use reqwest::StatusCode;
use serde::Deserialize;

use crate::auth::jwks::{deserialize_opt_bool, StringOrInt};
use crate::auth::{BoxFuture, TokenVerifier, VerifiedIdentity};
use crate::error::AppError;

const INTROSPECT_HTTP_TIMEOUT_SECS: u64 = 5;

#[derive(Debug, Default, Deserialize)]
struct IntrospectGoogleProvider {
    #[serde(default)]
    sub: Option<String>,
}

#[derive(Debug, Default, Deserialize)]
struct IntrospectGithubProvider {
    #[serde(default)]
    id: Option<StringOrInt>,
}

#[derive(Debug, Default, Deserialize)]
struct IntrospectProviders {
    #[serde(default)]
    google: Option<IntrospectGoogleProvider>,
    #[serde(default)]
    github: Option<IntrospectGithubProvider>,
}

#[derive(Debug, Deserialize)]
struct IntrospectUser {
    #[serde(default)]
    id: Option<String>,
    #[serde(default)]
    sub: Option<String>,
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
    role: Option<String>,
    #[serde(default, deserialize_with = "deserialize_opt_bool")]
    is_owner: Option<bool>,
    #[serde(default)]
    google_sub: Option<String>,
    #[serde(default)]
    github_id: Option<StringOrInt>,
    #[serde(default)]
    providers: Option<IntrospectProviders>,
}

#[derive(Debug, Deserialize)]
struct IntrospectResponse {
    #[serde(default)]
    authenticated: bool,
    #[serde(default)]
    user: Option<IntrospectUser>,
}

fn trim_non_empty(opt: Option<String>) -> Option<String> {
    opt.map(|s| s.trim().to_string()).filter(|s| !s.is_empty())
}

/// HTTP verification backend (`GET {AUTH_VERIFY_URL}`).
///
/// Forwards `Authorization: Bearer ...` (and optionally `Cookie: ...` when
/// `AUTH_VERIFY_COOKIE_NAME` is configured) to an external auth service verification endpoint.
#[derive(Clone)]
pub struct IntrospectVerifier {
    http_client: reqwest::Client,
    verify_url: String,
    cookie_name: Option<String>,
    timeout: Duration,
}

impl IntrospectVerifier {
    pub fn new(
        http_client: reqwest::Client,
        verify_url: String,
        cookie_name: Option<String>,
    ) -> Self {
        Self {
            http_client,
            verify_url,
            cookie_name: trim_non_empty(cookie_name),
            timeout: Duration::from_secs(INTROSPECT_HTTP_TIMEOUT_SECS),
        }
    }

    pub fn with_timeout(mut self, timeout: Duration) -> Self {
        self.timeout = timeout;
        self
    }

    async fn send_verify_request(
        &self,
        header_name: reqwest::header::HeaderName,
        header_value: &str,
    ) -> Result<VerifiedIdentity, AppError> {
        let resp = self
            .http_client
            .get(&self.verify_url)
            .header(header_name, header_value)
            .timeout(self.timeout)
            .send()
            .await
            .map_err(|e| {
                AppError::ServiceUnavailable(format!(
                    "Auth verify service unavailable ({}): {e}",
                    self.verify_url
                ))
            })?;

        let status = resp.status();
        if status == StatusCode::UNAUTHORIZED || status == StatusCode::FORBIDDEN {
            return Err(AppError::Unauthorized(
                "External authentication rejected".to_string(),
            ));
        }

        if !status.is_success() {
            return Err(AppError::ServiceUnavailable(format!(
                "Auth verify service returned {status}"
            )));
        }

        let parsed = resp.json::<IntrospectResponse>().await.map_err(|e| {
            AppError::ServiceUnavailable(format!("Invalid auth verify response: {e}"))
        })?;

        if !parsed.authenticated {
            return Err(AppError::Unauthorized("Unauthenticated".to_string()));
        }

        let user = parsed.user.ok_or_else(|| {
            AppError::Unauthorized("Auth verify response missing user payload".to_string())
        })?;

        let subject = trim_non_empty(user.id)
            .or_else(|| trim_non_empty(user.sub))
            .ok_or_else(|| {
                AppError::Unauthorized("Auth verify user missing id".to_string())
            })?;

        let provider_google_sub = user
            .providers
            .as_ref()
            .and_then(|p| p.google.as_ref())
            .and_then(|g| trim_non_empty(g.sub.clone()));
        let provider_github_id = user
            .providers
            .and_then(|p| p.github)
            .and_then(|g| g.id)
            .and_then(StringOrInt::into_non_empty_string);

        Ok(VerifiedIdentity {
            subject,
            email: trim_non_empty(user.email),
            email_verified: user.email_verified.unwrap_or(false),
            display_name: trim_non_empty(user.display_name).or_else(|| trim_non_empty(user.name)),
            avatar_url: trim_non_empty(user.avatar_url).or_else(|| trim_non_empty(user.picture)),
            google_sub: trim_non_empty(user.google_sub).or(provider_google_sub),
            github_id: user
                .github_id
                .and_then(StringOrInt::into_non_empty_string)
                .or(provider_github_id),
            role: trim_non_empty(user.role),
            is_owner: user.is_owner,
        })
    }
}

impl TokenVerifier for IntrospectVerifier {
    fn verify_bearer<'a>(
        &'a self,
        token: &'a str,
    ) -> BoxFuture<'a, Result<VerifiedIdentity, AppError>> {
        Box::pin(async move {
            let value = format!("Bearer {token}");
            self.send_verify_request(reqwest::header::AUTHORIZATION, &value)
                .await
        })
    }

    fn verify_cookie<'a>(
        &'a self,
        cookie_header: &'a str,
    ) -> BoxFuture<'a, Result<VerifiedIdentity, AppError>> {
        Box::pin(async move {
            if self.cookie_name.is_none() {
                return Err(AppError::Unauthorized(
                    "Cookie authentication is not enabled".to_string(),
                ));
            }
            self.send_verify_request(reqwest::header::COOKIE, cookie_header)
                .await
        })
    }

    fn supports_opaque_tokens(&self) -> bool {
        true
    }

    fn supports_cookie_auth(&self) -> bool {
        self.cookie_name.is_some()
    }

    fn cookie_name(&self) -> Option<&str> {
        self.cookie_name.as_deref()
    }

    fn verifier_name(&self) -> &'static str {
        "introspect"
    }
}
