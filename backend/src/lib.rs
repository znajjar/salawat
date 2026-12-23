pub mod auth;
pub mod config;
pub mod db;
pub mod error;
pub mod models;
pub mod prayer_times;
pub mod reminders;
pub mod routes;
pub mod scoring;
pub mod state;
pub mod streaks;
pub mod web_push;

use std::collections::HashMap;
use std::sync::{Arc, Mutex};

use auth::{build_token_verifier, JwksCache, TokenVerifier};
use config::Config;
use db::Db;
use state::AppState;
use web_push::load_or_create_vapid_keys;

pub fn build_app_state(db: Db, config: Config) -> AppState {
    let http_client = reqwest::Client::new();
    let token_verifier = build_token_verifier(&config, http_client.clone());
    build_app_state_with_verifier(db, config, http_client, token_verifier)
}

/// Construct [`AppState`] with an explicit custom [`TokenVerifier`] implementation.
pub fn build_app_state_with_verifier(
    db: Db,
    config: Config,
    http_client: reqwest::Client,
    token_verifier: Option<Arc<dyn TokenVerifier>>,
) -> AppState {
    let vapid_keys = load_or_create_vapid_keys(&db, &config)
        .expect("Failed to load or initialize VAPID keys");
    AppState {
        db,
        config,
        http_client,
        jwks_cache: JwksCache::new(),
        token_verifier,
        auth_handoffs: Arc::new(Mutex::new(HashMap::new())),
        vapid_keys,
    }
}
