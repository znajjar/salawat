use std::env;
use std::path::PathBuf;

use crate::models::{
    PublicAuthClientsDto, PublicAuthConfigDto, PublicAuthEndpointsDto, PublicAuthFeaturesDto,
    PublicAuthProtocolDto, PublicConfigDto,
};

pub const DEFAULT_AUTH_PROVIDER_NAME: &str = "Account";
pub const DEFAULT_AUTH_SCOPES: &str = "openid profile email";
pub const DEFAULT_AUTH_JWKS_CACHE_TTL_SECS: u64 = 300;

#[derive(Clone, Copy, Debug, PartialEq, Eq, Default)]
pub enum AuthModeSetting {
    #[default]
    Auto,
    Builtin,
    Oidc,
}

impl AuthModeSetting {
    pub fn parse(raw: &str) -> Self {
        match raw.trim().to_ascii_lowercase().as_str() {
            "builtin" => Self::Builtin,
            "oidc" => Self::Oidc,
            _ => Self::Auto,
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum AuthMode {
    Builtin,
    Oidc,
}

impl AuthMode {
    pub fn as_str(&self) -> &'static str {
        match self {
            Self::Builtin => "builtin",
            Self::Oidc => "oidc",
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Default)]
pub enum AuthVerifyModeSetting {
    #[default]
    Auto,
    Jwks,
    Introspect,
}

impl AuthVerifyModeSetting {
    pub fn parse(raw: &str) -> Self {
        match raw.trim().to_ascii_lowercase().as_str() {
            "jwks" => Self::Jwks,
            "introspect" => Self::Introspect,
            _ => Self::Auto,
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum AuthVerifyMode {
    Jwks,
    Introspect,
}

impl AuthVerifyMode {
    pub fn as_str(&self) -> &'static str {
        match self {
            Self::Jwks => "jwks",
            Self::Introspect => "introspect",
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Default)]
pub enum AuthRequestFormat {
    #[default]
    Form,
    Json,
}

impl AuthRequestFormat {
    pub fn parse(raw: &str) -> Option<Self> {
        match raw.trim().to_ascii_lowercase().as_str() {
            "form" => Some(Self::Form),
            "json" => Some(Self::Json),
            _ => None,
        }
    }

    pub fn as_str(&self) -> &'static str {
        match self {
            Self::Form => "form",
            Self::Json => "json",
        }
    }
}

#[derive(Clone, Debug)]
pub struct AuthConfig {
    pub mode: AuthModeSetting,
    pub verify_mode: AuthVerifyModeSetting,
    pub provider_name: String,
    /// Exact JWT `iss` claim value (verbatim; trailing `/` stripped only when deriving endpoint defaults).
    pub issuer: Option<String>,
    pub public_url: Option<String>,
    /// Backend-only internal Docker/LAN URL; NEVER exposed in `/api/config`.
    pub internal_url: Option<String>,
    pub jwks_url: Option<String>,
    pub jwks_cache_ttl_secs: u64,
    pub audiences: Vec<String>,
    pub verify_url: Option<String>,
    pub verify_cookie_name: Option<String>,
    pub web_client_id: Option<String>,
    pub android_client_id: Option<String>,
    pub google_client_id: Option<String>,
    pub scopes: String,
    pub authorize_url: Option<String>,
    pub token_url: Option<String>,
    pub token_format: AuthRequestFormat,
    pub refresh_url: Option<String>,
    pub refresh_format: Option<AuthRequestFormat>,
    pub logout_url: Option<String>,
    pub handoff_url: Option<String>,
    pub session_check_url: Option<String>,
    pub session_token_url: Option<String>,
    pub native_google_url: Option<String>,
    pub native_login_url: Option<String>,
    pub native_register_url: Option<String>,
    pub account_url: Option<String>,
}

impl Default for AuthConfig {
    fn default() -> Self {
        Self {
            mode: AuthModeSetting::Auto,
            verify_mode: AuthVerifyModeSetting::Auto,
            provider_name: DEFAULT_AUTH_PROVIDER_NAME.to_string(),
            issuer: None,
            public_url: None,
            internal_url: None,
            jwks_url: None,
            jwks_cache_ttl_secs: DEFAULT_AUTH_JWKS_CACHE_TTL_SECS,
            audiences: Vec::new(),
            verify_url: None,
            verify_cookie_name: None,
            web_client_id: None,
            android_client_id: None,
            google_client_id: None,
            scopes: DEFAULT_AUTH_SCOPES.to_string(),
            authorize_url: None,
            token_url: None,
            token_format: AuthRequestFormat::Form,
            refresh_url: None,
            refresh_format: None,
            logout_url: None,
            handoff_url: None,
            session_check_url: None,
            session_token_url: None,
            native_google_url: None,
            native_login_url: None,
            native_register_url: None,
            account_url: None,
        }
    }
}

impl AuthConfig {
    pub fn from_lookup(mut lookup: impl FnMut(&str) -> Option<String>) -> Self {
        let opt_trimmed = |val: Option<String>| -> Option<String> {
            val.map(|s| s.trim().to_string()).filter(|s| !s.is_empty())
        };
        let opt_base_url = |val: Option<String>| -> Option<String> {
            val.and_then(|s| normalize_optional_base_url(&s))
        };

        let mode = opt_trimmed(lookup("AUTH_MODE"))
            .map(|v| AuthModeSetting::parse(&v))
            .unwrap_or(AuthModeSetting::Auto);
        let verify_mode = opt_trimmed(lookup("AUTH_VERIFY_MODE"))
            .map(|v| AuthVerifyModeSetting::parse(&v))
            .unwrap_or(AuthVerifyModeSetting::Auto);
        let provider_name = opt_trimmed(lookup("AUTH_PROVIDER_NAME"))
            .unwrap_or_else(|| DEFAULT_AUTH_PROVIDER_NAME.to_string());
        let issuer = opt_trimmed(lookup("AUTH_ISSUER"));
        let public_url = opt_base_url(lookup("AUTH_PUBLIC_URL"));
        let internal_url = opt_base_url(lookup("AUTH_INTERNAL_URL"));
        let jwks_url = opt_trimmed(lookup("AUTH_JWKS_URL"));
        let jwks_cache_ttl_secs = opt_trimmed(lookup("AUTH_JWKS_CACHE_TTL_SECS"))
            .and_then(|v| v.parse::<u64>().ok())
            .filter(|&secs| secs > 0)
            .unwrap_or(DEFAULT_AUTH_JWKS_CACHE_TTL_SECS);
        let audiences = opt_trimmed(lookup("AUTH_AUDIENCES"))
            .map(|raw| {
                raw.split(',')
                    .map(|part| part.trim().to_string())
                    .filter(|part| !part.is_empty())
                    .collect::<Vec<_>>()
            })
            .unwrap_or_default();
        let verify_url = opt_trimmed(lookup("AUTH_VERIFY_URL"));
        let verify_cookie_name = opt_trimmed(lookup("AUTH_VERIFY_COOKIE_NAME"));
        let web_client_id = opt_trimmed(lookup("AUTH_WEB_CLIENT_ID"));
        let android_client_id = opt_trimmed(lookup("AUTH_ANDROID_CLIENT_ID"));
        let google_client_id = opt_trimmed(lookup("AUTH_GOOGLE_CLIENT_ID"));
        let scopes = opt_trimmed(lookup("AUTH_SCOPES"))
            .unwrap_or_else(|| DEFAULT_AUTH_SCOPES.to_string());
        let authorize_url = opt_trimmed(lookup("AUTH_AUTHORIZE_URL"));
        let token_url = opt_trimmed(lookup("AUTH_TOKEN_URL"));
        let token_format = opt_trimmed(lookup("AUTH_TOKEN_FORMAT"))
            .and_then(|v| AuthRequestFormat::parse(&v))
            .unwrap_or(AuthRequestFormat::Form);
        let refresh_url = opt_trimmed(lookup("AUTH_REFRESH_URL"));
        let refresh_format =
            opt_trimmed(lookup("AUTH_REFRESH_FORMAT")).and_then(|v| AuthRequestFormat::parse(&v));
        let logout_url = opt_trimmed(lookup("AUTH_LOGOUT_URL"));
        let handoff_url = opt_base_url(lookup("AUTH_HANDOFF_URL"));
        let session_check_url = opt_trimmed(lookup("AUTH_SESSION_CHECK_URL"));
        let session_token_url = opt_trimmed(lookup("AUTH_SESSION_TOKEN_URL"));
        let native_google_url = opt_trimmed(lookup("AUTH_NATIVE_GOOGLE_URL"));
        let native_login_url = opt_trimmed(lookup("AUTH_NATIVE_LOGIN_URL"));
        let native_register_url = opt_trimmed(lookup("AUTH_NATIVE_REGISTER_URL"));
        let account_url = opt_trimmed(lookup("AUTH_ACCOUNT_URL"));

        Self {
            mode,
            verify_mode,
            provider_name,
            issuer,
            public_url,
            internal_url,
            jwks_url,
            jwks_cache_ttl_secs,
            audiences,
            verify_url,
            verify_cookie_name,
            web_client_id,
            android_client_id,
            google_client_id,
            scopes,
            authorize_url,
            token_url,
            token_format,
            refresh_url,
            refresh_format,
            logout_url,
            handoff_url,
            session_check_url,
            session_token_url,
            native_google_url,
            native_login_url,
            native_register_url,
            account_url,
        }
    }

    pub fn effective_mode(&self) -> AuthMode {
        match self.mode {
            AuthModeSetting::Builtin => AuthMode::Builtin,
            AuthModeSetting::Oidc => AuthMode::Oidc,
            AuthModeSetting::Auto => {
                if self.effective_issuer().is_some() || self.effective_verify_url().is_some() {
                    AuthMode::Oidc
                } else {
                    AuthMode::Builtin
                }
            }
        }
    }

    pub fn effective_verify_mode(&self) -> AuthVerifyMode {
        match self.verify_mode {
            AuthVerifyModeSetting::Jwks => AuthVerifyMode::Jwks,
            AuthVerifyModeSetting::Introspect => AuthVerifyMode::Introspect,
            AuthVerifyModeSetting::Auto => {
                if self.effective_issuer().is_some() || self.explicit_jwks_url().is_some() {
                    AuthVerifyMode::Jwks
                } else if self.effective_verify_url().is_some() {
                    AuthVerifyMode::Introspect
                } else {
                    AuthVerifyMode::Jwks
                }
            }
        }
    }

    pub fn effective_issuer(&self) -> Option<String> {
        trim_non_empty(self.issuer.as_deref())
    }

    pub fn effective_public_url(&self) -> Option<String> {
        self.public_url
            .as_deref()
            .and_then(normalize_optional_base_url)
            .or_else(|| self.issuer.as_deref().and_then(normalize_optional_base_url))
    }

    pub fn effective_jwks_url(&self) -> Option<String> {
        if let Some(explicit) = self.explicit_jwks_url() {
            return Some(explicit);
        }
        let base = self
            .internal_url
            .as_deref()
            .and_then(normalize_optional_base_url)
            .or_else(|| self.issuer.as_deref().and_then(normalize_optional_base_url))?;
        Some(format!("{base}/.well-known/jwks.json"))
    }

    fn explicit_jwks_url(&self) -> Option<String> {
        trim_non_empty(self.jwks_url.as_deref())
    }

    pub fn effective_verify_url(&self) -> Option<String> {
        trim_non_empty(self.verify_url.as_deref())
    }

    pub fn effective_authorize_url(&self) -> Option<String> {
        trim_non_empty(self.authorize_url.as_deref())
            .or_else(|| self.effective_public_url().map(|b| format!("{b}/oauth/authorize")))
    }

    pub fn effective_token_url(&self) -> Option<String> {
        trim_non_empty(self.token_url.as_deref())
            .or_else(|| self.effective_public_url().map(|b| format!("{b}/oauth/token")))
    }

    pub fn effective_refresh_url(&self, token_url: Option<&str>) -> Option<String> {
        trim_non_empty(self.refresh_url.as_deref()).or_else(|| token_url.map(str::to_string))
    }

    pub fn effective_refresh_format(&self, token_url: Option<&str>) -> AuthRequestFormat {
        if let Some(explicit) = self.refresh_format {
            return explicit;
        }
        if let Some(custom_refresh) = trim_non_empty(self.refresh_url.as_deref()) {
            if token_url != Some(custom_refresh.as_str()) {
                return AuthRequestFormat::Json;
            }
        }
        AuthRequestFormat::Form
    }
}

#[derive(Clone, Debug)]
pub struct Config {
    pub host: String,
    pub port: u16,
    pub db_path: String,
    pub public_base_url: String,
    pub pwa_base_url: Option<String>,
    pub google_client_id: Option<String>,
    pub allow_dev_auth: bool,
    pub static_dir: Option<PathBuf>,
    pub vapid_public_key: Option<String>,
    pub vapid_private_key: Option<String>,
    pub vapid_subject: Option<String>,
    pub auth: AuthConfig,
}

fn trim_non_empty(raw: Option<&str>) -> Option<String> {
    raw.map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string)
}

fn normalize_optional_base_url(raw: &str) -> Option<String> {
    let normalized = raw.trim().trim_end_matches('/').trim();
    if normalized.is_empty() {
        None
    } else {
        Some(normalized.to_string())
    }
}

impl Config {
    pub fn from_env() -> Self {
        let _ = dotenvy::dotenv();
        Self::from_lookup(|key| env::var(key).ok())
    }

    pub fn from_lookup(mut lookup: impl FnMut(&str) -> Option<String>) -> Self {
        let host = lookup("HOST").unwrap_or_else(|| "0.0.0.0".to_string());
        let port = lookup("PORT")
            .and_then(|v| v.parse::<u16>().ok())
            .unwrap_or(8080);
        let db_path = lookup("DB_PATH").unwrap_or_else(|| "./data/salawat.db".to_string());
        let public_base_url = lookup("PUBLIC_BASE_URL")
            .unwrap_or_else(|| format!("http://localhost:{port}"))
            .trim_end_matches('/')
            .to_string();

        let pwa_base_url = lookup("PWA_BASE_URL").and_then(|s| normalize_optional_base_url(&s));

        let google_client_id = lookup("GOOGLE_CLIENT_ID")
            .map(|s| s.trim().to_string())
            .filter(|s| !s.is_empty());

        let allow_dev_auth = lookup("ALLOW_DEV_AUTH")
            .map(|v| {
                let lower = v.trim().to_ascii_lowercase();
                lower == "true" || lower == "1" || lower == "yes"
            })
            .unwrap_or(false);

        let static_dir = lookup("STATIC_DIR")
            .map(|s| s.trim().to_string())
            .filter(|s| !s.is_empty())
            .map(PathBuf::from);

        let vapid_public_key = lookup("VAPID_PUBLIC_KEY")
            .map(|s| s.trim().to_string())
            .filter(|s| !s.is_empty());

        let vapid_private_key = lookup("VAPID_PRIVATE_KEY")
            .map(|s| s.trim().to_string())
            .filter(|s| !s.is_empty());

        let vapid_subject = lookup("VAPID_SUBJECT")
            .map(|s| s.trim().to_string())
            .filter(|s| !s.is_empty());

        let auth = AuthConfig::from_lookup(&mut lookup);

        Self {
            host,
            port,
            db_path,
            public_base_url,
            pwa_base_url,
            google_client_id,
            allow_dev_auth,
            static_dir,
            vapid_public_key,
            vapid_private_key,
            vapid_subject,
            auth,
        }
    }

    pub fn effective_pwa_base_url(&self) -> &str {
        self.pwa_base_url
            .as_deref()
            .map(|s| s.trim().trim_end_matches('/'))
            .filter(|s| !s.is_empty())
            .unwrap_or(self.public_base_url.as_str())
    }

    pub fn effective_vapid_subject(&self) -> String {
        if let Some(sub) = self.vapid_subject.as_deref() {
            if sub.starts_with("mailto:") || sub.starts_with("https://") {
                return sub.to_string();
            }
        }
        let base = self.effective_pwa_base_url();
        if base.starts_with("https://") {
            return base.to_string();
        }
        "mailto:notifications@salawat.app".to_string()
    }

    pub fn effective_auth_google_client_id(&self) -> Option<String> {
        trim_non_empty(self.auth.google_client_id.as_deref())
            .or_else(|| trim_non_empty(self.google_client_id.as_deref()))
    }

    /// Build the public `GET /api/config` DTO.
    ///
    /// Strictly omits backend-only settings such as `AUTH_INTERNAL_URL`, `AUTH_JWKS_URL`,
    /// `AUTH_VERIFY_URL`, and `AUTH_VERIFY_COOKIE_NAME`.
    pub fn to_public_config(&self, vapid_public_key: Option<String>) -> PublicConfigDto {
        let mode = self.auth.effective_mode();
        let builtin_google = trim_non_empty(self.google_client_id.as_deref()).is_some();
        let dev_auth = self.allow_dev_auth;
        let auth_google_client_id = self.effective_auth_google_client_id();
        let provider_name = trim_non_empty(Some(self.auth.provider_name.as_str()))
            .unwrap_or_else(|| DEFAULT_AUTH_PROVIDER_NAME.to_string());
        let scopes = trim_non_empty(Some(self.auth.scopes.as_str()))
            .unwrap_or_else(|| DEFAULT_AUTH_SCOPES.to_string());

        let (auth_base_url, auth_client_id, auth) = match mode {
            AuthMode::Builtin => (
                None,
                None,
                PublicAuthConfigDto {
                    mode: mode.as_str().to_string(),
                    provider_name,
                    issuer: None,
                    scopes,
                    google_client_id: auth_google_client_id,
                    clients: PublicAuthClientsDto {
                        web: None,
                        android: None,
                    },
                    endpoints: PublicAuthEndpointsDto {
                        authorize_url: None,
                        token_url: None,
                        refresh_url: None,
                        logout_url: None,
                        handoff_url: None,
                        session_check_url: None,
                        session_token_url: None,
                        native_google_url: None,
                        native_login_url: None,
                        native_register_url: None,
                        account_url: None,
                    },
                    protocol: PublicAuthProtocolDto {
                        token_request_format: AuthRequestFormat::Form.as_str().to_string(),
                        refresh_request_format: AuthRequestFormat::Form.as_str().to_string(),
                    },
                    features: PublicAuthFeaturesDto {
                        pkce_web: false,
                        pkce_android: false,
                        pwa_handoff: false,
                        cookie_sso: false,
                        native_google: false,
                        native_password: false,
                        native_register: false,
                        builtin_google,
                        dev_auth,
                    },
                },
            ),
            AuthMode::Oidc => {
                let web = trim_non_empty(self.auth.web_client_id.as_deref());
                let android = trim_non_empty(self.auth.android_client_id.as_deref());
                let authorize_url = self.auth.effective_authorize_url();
                let token_url = self.auth.effective_token_url();
                let refresh_url = self.auth.effective_refresh_url(token_url.as_deref());
                let refresh_format = self.auth.effective_refresh_format(token_url.as_deref());
                let logout_url = trim_non_empty(self.auth.logout_url.as_deref());
                let handoff_url = self
                    .auth
                    .handoff_url
                    .as_deref()
                    .and_then(normalize_optional_base_url);
                let session_check_url = trim_non_empty(self.auth.session_check_url.as_deref());
                let session_token_url = trim_non_empty(self.auth.session_token_url.as_deref());
                let native_google_url = trim_non_empty(self.auth.native_google_url.as_deref());
                let native_login_url = trim_non_empty(self.auth.native_login_url.as_deref());
                let native_register_url = trim_non_empty(self.auth.native_register_url.as_deref());
                let account_url = trim_non_empty(self.auth.account_url.as_deref());

                let features = PublicAuthFeaturesDto {
                    pkce_web: web.is_some() && authorize_url.is_some() && token_url.is_some(),
                    pkce_android: android.is_some()
                        && authorize_url.is_some()
                        && token_url.is_some(),
                    pwa_handoff: web.is_some() && handoff_url.is_some(),
                    cookie_sso: web.is_some()
                        && session_check_url.is_some()
                        && session_token_url.is_some(),
                    native_google: android.is_some() && native_google_url.is_some(),
                    native_password: android.is_some() && native_login_url.is_some(),
                    native_register: android.is_some() && native_register_url.is_some(),
                    builtin_google,
                    dev_auth,
                };

                (
                    self.auth.effective_public_url(),
                    web.clone(),
                    PublicAuthConfigDto {
                        mode: mode.as_str().to_string(),
                        provider_name,
                        issuer: self.auth.effective_issuer(),
                        scopes,
                        google_client_id: auth_google_client_id,
                        clients: PublicAuthClientsDto { web, android },
                        endpoints: PublicAuthEndpointsDto {
                            authorize_url,
                            token_url,
                            refresh_url,
                            logout_url,
                            handoff_url,
                            session_check_url,
                            session_token_url,
                            native_google_url,
                            native_login_url,
                            native_register_url,
                            account_url,
                        },
                        protocol: PublicAuthProtocolDto {
                            token_request_format: self.auth.token_format.as_str().to_string(),
                            refresh_request_format: refresh_format.as_str().to_string(),
                        },
                        features,
                    },
                )
            }
        };

        PublicConfigDto {
            google_auth_enabled: builtin_google,
            google_client_id: trim_non_empty(self.google_client_id.as_deref()),
            dev_auth_enabled: dev_auth,
            public_base_url: self.public_base_url.clone(),
            vapid_public_key,
            auth_base_url,
            auth_client_id,
            auth,
        }
    }
}

#[cfg(test)]
mod tests {
    use std::collections::HashMap;

    use super::*;

    fn sample_config(public_base_url: &str, pwa_base_url: Option<&str>) -> Config {
        Config {
            host: "127.0.0.1".to_string(),
            port: 8080,
            db_path: ":memory:".to_string(),
            public_base_url: public_base_url.to_string(),
            pwa_base_url: pwa_base_url.map(|s| s.to_string()),
            google_client_id: None,
            allow_dev_auth: false,
            static_dir: None,
            vapid_public_key: None,
            vapid_private_key: None,
            vapid_subject: None,
            auth: AuthConfig::default(),
        }
    }

    fn config_from_pairs(pairs: &[(&str, &str)]) -> Config {
        let map: HashMap<String, String> = pairs
            .iter()
            .map(|(k, v)| ((*k).to_string(), (*v).to_string()))
            .collect();
        Config::from_lookup(|k| map.get(k).cloned())
    }

    #[test]
    fn normalize_optional_base_url_trims_whitespace_and_slashes() {
        assert_eq!(normalize_optional_base_url(""), None);
        assert_eq!(normalize_optional_base_url("   "), None);
        assert_eq!(normalize_optional_base_url("///"), None);
        assert_eq!(
            normalize_optional_base_url("  https://salawat.znajjar.dev///  "),
            Some("https://salawat.znajjar.dev".to_string())
        );
    }

    #[test]
    fn effective_pwa_base_url_prefers_pwa_base_url_or_falls_back() {
        let same_origin = sample_config("https://hudhud.znajjar.dev", None);
        assert_eq!(
            same_origin.effective_pwa_base_url(),
            "https://hudhud.znajjar.dev"
        );

        let split_origin = sample_config(
            "https://hudhud.znajjar.dev",
            Some("https://salawat.znajjar.dev"),
        );
        assert_eq!(
            split_origin.effective_pwa_base_url(),
            "https://salawat.znajjar.dev"
        );

        let trailing_slash = sample_config(
            "https://hudhud.znajjar.dev",
            Some("https://salawat.znajjar.dev/"),
        );
        assert_eq!(
            trailing_slash.effective_pwa_base_url(),
            "https://salawat.znajjar.dev"
        );
    }

    #[test]
    fn auth_config_auto_defaults_to_builtin_when_no_external_auth_vars() {
        let cfg = config_from_pairs(&[
            ("GOOGLE_CLIENT_ID", "123.apps.googleusercontent.com"),
            ("ALLOW_DEV_AUTH", "true"),
        ]);
        assert_eq!(cfg.auth.effective_mode(), AuthMode::Builtin);
        let pub_cfg = cfg.to_public_config(Some("vapid-pub".to_string()));
        assert_eq!(pub_cfg.auth.mode, "builtin");
        assert!(pub_cfg.auth_base_url.is_none());
        assert!(pub_cfg.auth_client_id.is_none());
        assert!(pub_cfg.auth.issuer.is_none());
        assert_eq!(
            pub_cfg.auth.google_client_id.as_deref(),
            Some("123.apps.googleusercontent.com")
        );
        assert!(pub_cfg.auth.clients.web.is_none());
        assert!(pub_cfg.auth.endpoints.authorize_url.is_none());
        assert!(!pub_cfg.auth.features.pkce_web);
        assert!(pub_cfg.auth.features.builtin_google);
        assert!(pub_cfg.auth.features.dev_auth);
    }

    #[test]
    fn auth_config_oidc_derives_endpoints_and_hides_internal_url() {
        let cfg = config_from_pairs(&[
            ("AUTH_ISSUER", "https://auth.example.com/"),
            ("AUTH_INTERNAL_URL", "http://auth-internal:8080/"),
            ("AUTH_AUDIENCES", "salawat-web, salawat-android"),
            ("AUTH_WEB_CLIENT_ID", "salawat-web"),
            ("AUTH_ANDROID_CLIENT_ID", "salawat-android"),
            ("AUTH_REFRESH_URL", "https://auth.example.com/api/auth/refresh"),
            ("AUTH_HANDOFF_URL", "https://auth.example.com/api/handoff/"),
            ("AUTH_SESSION_CHECK_URL", "https://auth.example.com/api/session"),
            ("AUTH_SESSION_TOKEN_URL", "https://auth.example.com/api/session/token"),
            ("AUTH_NATIVE_GOOGLE_URL", "https://auth.example.com/api/auth/google"),
            ("AUTH_NATIVE_LOGIN_URL", "https://auth.example.com/api/auth/login"),
            ("AUTH_NATIVE_REGISTER_URL", "https://auth.example.com/api/auth/register"),
            ("AUTH_GOOGLE_CLIENT_ID", "custom-google.apps.googleusercontent.com"),
            ("GOOGLE_CLIENT_ID", "legacy-google.apps.googleusercontent.com"),
        ]);

        assert_eq!(cfg.auth.effective_mode(), AuthMode::Oidc);
        assert_eq!(cfg.auth.effective_verify_mode(), AuthVerifyMode::Jwks);
        // Issuer preserves exact trailing slash verbatim for JWT `iss` validation
        assert_eq!(
            cfg.auth.effective_issuer().as_deref(),
            Some("https://auth.example.com/")
        );
        // JWKS uses backend-only AUTH_INTERNAL_URL
        assert_eq!(
            cfg.auth.effective_jwks_url().as_deref(),
            Some("http://auth-internal:8080/.well-known/jwks.json")
        );
        assert_eq!(cfg.auth.audiences, vec!["salawat-web", "salawat-android"]);

        let pub_cfg = cfg.to_public_config(None);
        let serialized = serde_json::to_string(&pub_cfg).unwrap();
        assert!(!serialized.contains("auth-internal"));
        assert!(!serialized.contains("jwks.json"));

        assert_eq!(
            pub_cfg.auth_base_url.as_deref(),
            Some("https://auth.example.com")
        );
        assert_eq!(pub_cfg.auth_client_id.as_deref(), Some("salawat-web"));
        assert_eq!(
            pub_cfg.auth.issuer.as_deref(),
            Some("https://auth.example.com/")
        );
        assert_eq!(
            pub_cfg.auth.google_client_id.as_deref(),
            Some("custom-google.apps.googleusercontent.com")
        );
        assert_eq!(
            pub_cfg.auth.endpoints.authorize_url.as_deref(),
            Some("https://auth.example.com/oauth/authorize")
        );
        assert_eq!(
            pub_cfg.auth.endpoints.token_url.as_deref(),
            Some("https://auth.example.com/oauth/token")
        );
        assert_eq!(
            pub_cfg.auth.endpoints.refresh_url.as_deref(),
            Some("https://auth.example.com/api/auth/refresh")
        );
        assert_eq!(
            pub_cfg.auth.endpoints.handoff_url.as_deref(),
            Some("https://auth.example.com/api/handoff")
        );
        assert_eq!(pub_cfg.auth.protocol.token_request_format, "form");
        assert_eq!(pub_cfg.auth.protocol.refresh_request_format, "json");
        assert!(pub_cfg.auth.features.pkce_web);
        assert!(pub_cfg.auth.features.pkce_android);
        assert!(pub_cfg.auth.features.pwa_handoff);
        assert!(pub_cfg.auth.features.cookie_sso);
        assert!(pub_cfg.auth.features.native_google);
        assert!(pub_cfg.auth.features.native_password);
        assert!(pub_cfg.auth.features.native_register);
        assert!(pub_cfg.auth.features.builtin_google);
    }

    #[test]
    fn auth_config_generic_oidc_defaults_refresh_to_token_url_form() {
        let cfg = config_from_pairs(&[
            ("AUTH_MODE", "oidc"),
            ("AUTH_ISSUER", "https://idp.example.com/realms/main"),
            ("AUTH_AUTHORIZE_URL", "https://idp.example.com/realms/main/protocol/openid-connect/auth"),
            ("AUTH_TOKEN_URL", "https://idp.example.com/realms/main/protocol/openid-connect/token"),
            ("AUTH_WEB_CLIENT_ID", "salawat-web"),
        ]);

        let pub_cfg = cfg.to_public_config(None);
        assert_eq!(pub_cfg.auth.endpoints.refresh_url, pub_cfg.auth.endpoints.token_url);
        assert_eq!(pub_cfg.auth.protocol.token_request_format, "form");
        assert_eq!(pub_cfg.auth.protocol.refresh_request_format, "form");
        assert!(pub_cfg.auth.features.pkce_web);
        assert!(!pub_cfg.auth.features.pkce_android);
        assert!(!pub_cfg.auth.features.pwa_handoff);
        assert!(!pub_cfg.auth.features.cookie_sso);
        assert!(!pub_cfg.auth.features.native_google);
    }

    #[test]
    fn auth_config_verify_only_auto_selects_oidc_and_introspect() {
        let cfg = config_from_pairs(&[
            ("AUTH_VERIFY_URL", "http://auth-internal:8080/internal/verify"),
            ("AUTH_VERIFY_COOKIE_NAME", "session_id"),
        ]);
        assert_eq!(cfg.auth.effective_mode(), AuthMode::Oidc);
        assert_eq!(cfg.auth.effective_verify_mode(), AuthVerifyMode::Introspect);
        assert_eq!(cfg.auth.verify_cookie_name.as_deref(), Some("session_id"));
    }
}
