use std::env;
use std::path::PathBuf;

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

        let host = env::var("HOST").unwrap_or_else(|_| "0.0.0.0".to_string());
        let port = env::var("PORT")
            .ok()
            .and_then(|v| v.parse::<u16>().ok())
            .unwrap_or(8080);
        let db_path = env::var("DB_PATH").unwrap_or_else(|_| "./data/salawat.db".to_string());
        let public_base_url = env::var("PUBLIC_BASE_URL")
            .unwrap_or_else(|_| format!("http://localhost:{port}"))
            .trim_end_matches('/')
            .to_string();

        let pwa_base_url = env::var("PWA_BASE_URL")
            .ok()
            .and_then(|s| normalize_optional_base_url(&s));

        let google_client_id = env::var("GOOGLE_CLIENT_ID")
            .ok()
            .map(|s| s.trim().to_string())
            .filter(|s| !s.is_empty());

        let allow_dev_auth = env::var("ALLOW_DEV_AUTH")
            .ok()
            .map(|v| {
                let lower = v.trim().to_ascii_lowercase();
                lower == "true" || lower == "1" || lower == "yes"
            })
            .unwrap_or(false);

        let static_dir = env::var("STATIC_DIR")
            .ok()
            .map(|s| s.trim().to_string())
            .filter(|s| !s.is_empty())
            .map(PathBuf::from);

        let vapid_public_key = env::var("VAPID_PUBLIC_KEY")
            .ok()
            .map(|s| s.trim().to_string())
            .filter(|s| !s.is_empty());

        let vapid_private_key = env::var("VAPID_PRIVATE_KEY")
            .ok()
            .map(|s| s.trim().to_string())
            .filter(|s| !s.is_empty());

        let vapid_subject = env::var("VAPID_SUBJECT")
            .ok()
            .map(|s| s.trim().to_string())
            .filter(|s| !s.is_empty());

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
}

#[cfg(test)]
mod tests {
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
        }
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
}
