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

        Self {
            host,
            port,
            db_path,
            public_base_url,
            pwa_base_url,
            google_client_id,
            allow_dev_auth,
            static_dir,
        }
    }

    pub fn effective_pwa_base_url(&self) -> &str {
        self.pwa_base_url
            .as_deref()
            .map(|s| s.trim().trim_end_matches('/'))
            .filter(|s| !s.is_empty())
            .unwrap_or(self.public_base_url.as_str())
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
