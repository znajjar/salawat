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
pub mod web_push;

use std::collections::HashMap;
use std::sync::{Arc, Mutex};

use auth::JwksCache;
use config::Config;
use db::Db;
use state::AppState;
use web_push::load_or_create_vapid_keys;

pub fn build_app_state(db: Db, config: Config) -> AppState {
    let vapid_keys = load_or_create_vapid_keys(&db, &config)
        .expect("Failed to load or initialize VAPID keys");
    AppState {
        db,
        config,
        http_client: reqwest::Client::new(),
        jwks_cache: JwksCache::new(),
        auth_handoffs: Arc::new(Mutex::new(HashMap::new())),
        vapid_keys,
    }
}
