pub mod auth;
pub mod config;
pub mod db;
pub mod error;
pub mod models;
pub mod prayer_times;
pub mod routes;
pub mod scoring;

use auth::JwksCache;
use config::Config;
use db::Db;
use routes::AppState;

pub fn build_app_state(db: Db, config: Config) -> AppState {
    AppState {
        db,
        config,
        http_client: reqwest::Client::new(),
        jwks_cache: JwksCache::new(),
    }
}
