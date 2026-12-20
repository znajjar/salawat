use std::collections::HashMap;
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use rand::RngCore;

use crate::auth::{JwksCache, TokenVerifier};
use crate::config::Config;
use crate::db::Db;
use crate::error::AppError;
use crate::models::AuthResponse;
use crate::web_push::VapidKeys;

pub const HANDOFF_TTL_SECS: u64 = 300;
const MAX_PENDING_HANDOFFS: usize = 1024;

#[derive(Debug, Clone)]
pub struct PendingAuthHandoff {
    pub poll_secret: String,
    pub expires_at: Instant,
    pub completed: Option<AuthResponse>,
}

#[derive(Debug, Clone)]
pub enum HandoffPollOutcome {
    Pending,
    Completed(AuthResponse),
}

#[derive(Clone)]
pub struct AppState {
    pub db: Db,
    pub config: Config,
    pub http_client: reqwest::Client,
    pub jwks_cache: JwksCache,
    pub token_verifier: Option<Arc<dyn TokenVerifier>>,
    pub auth_handoffs: Arc<Mutex<HashMap<String, PendingAuthHandoff>>>,
    pub vapid_keys: VapidKeys,
}

impl AppState {
    pub fn create_handoff(&self) -> Result<(String, String), AppError> {
        self.create_handoff_at(Instant::now())
    }

    pub fn ensure_handoff_pending(&self, handoff_id: &str) -> Result<(), AppError> {
        self.ensure_handoff_pending_at(handoff_id, Instant::now())
    }

    pub fn complete_handoff(&self, handoff_id: &str, auth: AuthResponse) -> Result<(), AppError> {
        self.complete_handoff_at(handoff_id, auth, Instant::now())
    }

    pub fn poll_handoff(
        &self,
        handoff_id: &str,
        provided_secret: Option<&str>,
    ) -> Result<HandoffPollOutcome, AppError> {
        self.poll_handoff_at(handoff_id, provided_secret, Instant::now())
    }

    fn create_handoff_at(&self, now: Instant) -> Result<(String, String), AppError> {
        let handoff_id = random_hex::<16>();
        let poll_secret = random_hex::<32>();
        let expires_at = now + Duration::from_secs(HANDOFF_TTL_SECS);

        let mut map = self
            .auth_handoffs
            .lock()
            .map_err(|_| AppError::Internal("Auth handoff store lock poisoned".to_string()))?;

        purge_expired(&mut map, now);

        if map.len() >= MAX_PENDING_HANDOFFS {
            if let Some(oldest_key) = map
                .iter()
                .min_by_key(|(_, entry)| entry.expires_at)
                .map(|(key, _)| key.clone())
            {
                map.remove(&oldest_key);
            }
        }

        map.insert(
            handoff_id.clone(),
            PendingAuthHandoff {
                poll_secret: poll_secret.clone(),
                expires_at,
                completed: None,
            },
        );

        Ok((handoff_id, poll_secret))
    }

    fn ensure_handoff_pending_at(&self, handoff_id: &str, now: Instant) -> Result<(), AppError> {
        let mut map = self
            .auth_handoffs
            .lock()
            .map_err(|_| AppError::Internal("Auth handoff store lock poisoned".to_string()))?;

        purge_expired(&mut map, now);

        match map.get(handoff_id) {
            Some(entry) if entry.completed.is_none() => Ok(()),
            _ => Err(AppError::NotFound(
                "Auth handoff not found or expired".to_string(),
            )),
        }
    }

    fn complete_handoff_at(
        &self,
        handoff_id: &str,
        auth: AuthResponse,
        now: Instant,
    ) -> Result<(), AppError> {
        let mut map = self
            .auth_handoffs
            .lock()
            .map_err(|_| AppError::Internal("Auth handoff store lock poisoned".to_string()))?;

        purge_expired(&mut map, now);

        match map.get_mut(handoff_id) {
            Some(entry) if entry.completed.is_none() => {
                entry.completed = Some(auth);
                Ok(())
            }
            _ => Err(AppError::NotFound(
                "Auth handoff not found or expired".to_string(),
            )),
        }
    }

    fn poll_handoff_at(
        &self,
        handoff_id: &str,
        provided_secret: Option<&str>,
        now: Instant,
    ) -> Result<HandoffPollOutcome, AppError> {
        let mut map = self
            .auth_handoffs
            .lock()
            .map_err(|_| AppError::Internal("Auth handoff store lock poisoned".to_string()))?;

        purge_expired(&mut map, now);

        let is_completed = {
            let Some(entry) = map.get(handoff_id) else {
                return Err(AppError::NotFound(
                    "Auth handoff not found or expired".to_string(),
                ));
            };

            let valid_secret = provided_secret
                .map(|secret| constant_time_eq(secret.as_bytes(), entry.poll_secret.as_bytes()))
                .unwrap_or(false);
            if !valid_secret {
                return Err(AppError::Forbidden("Invalid handoff secret".to_string()));
            }

            entry.completed.is_some()
        };

        if is_completed {
            let auth = map
                .remove(handoff_id)
                .and_then(|entry| entry.completed)
                .ok_or_else(|| {
                    AppError::NotFound("Auth handoff not found or expired".to_string())
                })?;
            Ok(HandoffPollOutcome::Completed(auth))
        } else {
            Ok(HandoffPollOutcome::Pending)
        }
    }
}

fn purge_expired(map: &mut HashMap<String, PendingAuthHandoff>, now: Instant) {
    map.retain(|_, entry| entry.expires_at > now);
}

fn random_hex<const N: usize>() -> String {
    let mut bytes = [0u8; N];
    rand::thread_rng().fill_bytes(&mut bytes);
    bytes.iter().map(|b| format!("{b:02x}")).collect()
}

pub fn constant_time_eq(a: &[u8], b: &[u8]) -> bool {
    if a.len() != b.len() {
        return false;
    }
    let mut diff = 0u8;
    for (&x, &y) in a.iter().zip(b.iter()) {
        diff |= x ^ y;
    }
    diff == 0
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::models::UserDto;

    fn sample_state() -> AppState {
        let db = Db::open(":memory:").expect("open in-memory db");
        let config = Config {
            host: "127.0.0.1".to_string(),
            port: 0,
            db_path: ":memory:".to_string(),
            public_base_url: "http://localhost:8080".to_string(),
            pwa_base_url: None,
            google_client_id: None,
            allow_dev_auth: true,
            static_dir: None,
            vapid_public_key: None,
            vapid_private_key: None,
            vapid_subject: None,
            auth: crate::config::AuthConfig::default(),
        };
        let vapid_keys = crate::web_push::load_or_create_vapid_keys(&db, &config)
            .expect("create vapid keys");
        AppState {
            db,
            config,
            http_client: reqwest::Client::new(),
            jwks_cache: JwksCache::new(),
            token_verifier: None,
            auth_handoffs: Arc::new(Mutex::new(HashMap::new())),
            vapid_keys,
        }
    }

    fn sample_auth() -> AuthResponse {
        AuthResponse {
            token: "session-token-123".to_string(),
            user: UserDto {
                id: "user-1".to_string(),
                email: Some("aisha@example.com".to_string()),
                display_name: "Aisha".to_string(),
                avatar_url: None,
                location: None,
                role: None,
                is_owner: None,
            },
        }
    }

    #[test]
    fn constant_time_eq_checks_exact_bytes() {
        assert!(constant_time_eq(b"abcdef0123", b"abcdef0123"));
        assert!(!constant_time_eq(b"abcdef0123", b"abcdef0124"));
        assert!(!constant_time_eq(b"abcdef", b"abcdef0"));
        assert!(constant_time_eq(b"", b""));
    }

    #[test]
    fn handoff_lifecycle_single_use_and_secret_validation() {
        let state = sample_state();
        let t0 = Instant::now();
        let (id, secret) = state.create_handoff_at(t0).unwrap();
        assert_eq!(id.len(), 32);
        assert_eq!(secret.len(), 64);

        // Wrong or missing secret rejected with Forbidden
        assert!(matches!(
            state.poll_handoff_at(&id, None, t0),
            Err(AppError::Forbidden(_))
        ));
        assert!(matches!(
            state.poll_handoff_at(&id, Some("wrong-secret"), t0),
            Err(AppError::Forbidden(_))
        ));

        // Valid secret before completion returns Pending
        assert!(matches!(
            state.poll_handoff_at(&id, Some(&secret), t0),
            Ok(HandoffPollOutcome::Pending)
        ));

        // Complete handoff once; second complete rejected with NotFound
        state.complete_handoff_at(&id, sample_auth(), t0).unwrap();
        assert!(matches!(
            state.complete_handoff_at(&id, sample_auth(), t0),
            Err(AppError::NotFound(_))
        ));

        // Valid poll consumes entry and returns Completed
        match state.poll_handoff_at(&id, Some(&secret), t0).unwrap() {
            HandoffPollOutcome::Completed(auth) => {
                assert_eq!(auth.token, "session-token-123");
                assert_eq!(auth.user.display_name, "Aisha");
            }
            HandoffPollOutcome::Pending => panic!("expected completed handoff"),
        }

        // Subsequent poll fails with NotFound (single-use)
        assert!(matches!(
            state.poll_handoff_at(&id, Some(&secret), t0),
            Err(AppError::NotFound(_))
        ));
    }

    #[test]
    fn handoff_expires_after_ttl() {
        let state = sample_state();
        let t0 = Instant::now();
        let (id, secret) = state.create_handoff_at(t0).unwrap();

        let after_ttl = t0 + Duration::from_secs(HANDOFF_TTL_SECS + 1);
        assert!(matches!(
            state.ensure_handoff_pending_at(&id, after_ttl),
            Err(AppError::NotFound(_))
        ));
        assert!(matches!(
            state.poll_handoff_at(&id, Some(&secret), after_ttl),
            Err(AppError::NotFound(_))
        ));
    }
}
