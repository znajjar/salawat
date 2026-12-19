pub mod auth;
pub mod groups;
pub mod invite_page;
pub mod leaderboard;
pub mod prayers;

use axum::{
    routing::{delete, get, patch, post},
    Router,
};
use tower_http::{cors::CorsLayer, trace::TraceLayer};

use crate::auth::JwksCache;
use crate::config::Config;
use crate::db::Db;

#[derive(Clone)]
pub struct AppState {
    pub db: Db,
    pub config: Config,
    pub http_client: reqwest::Client,
    pub jwks_cache: JwksCache,
}

pub fn build_router(state: AppState) -> Router {
    Router::new()
        .route("/api/health", get(auth::health))
        .route("/api/config", get(auth::public_config))
        .route("/api/auth/google", post(auth::google_login))
        .route("/api/auth/dev", post(auth::dev_login))
        .route("/api/auth/logout", post(auth::logout))
        .route("/api/me", get(auth::me).patch(auth::update_me))
        .route("/api/groups", get(groups::list_groups).post(groups::create_group))
        .route(
            "/api/groups/{group_id}",
            get(groups::get_group).patch(groups::update_group),
        )
        .route(
            "/api/groups/{group_id}/my-location",
            patch(groups::update_my_location).delete(groups::reset_my_location),
        )
        .route("/api/groups/{group_id}/scoring", patch(groups::update_scoring))
        .route("/api/groups/{group_id}/invites", post(groups::create_invite))
        .route("/api/invites/{code}/join", post(groups::join_invite))
        .route("/api/groups/{group_id}/schedule", get(prayers::get_schedule))
        .route(
            "/api/groups/{group_id}/logs",
            get(prayers::list_logs).post(prayers::upsert_log),
        )
        .route(
            "/api/groups/{group_id}/logs/{log_id}",
            delete(prayers::delete_log),
        )
        .route(
            "/api/groups/{group_id}/leaderboard",
            get(leaderboard::get_leaderboard),
        )
        .route("/join/{code}", get(invite_page::invite_landing))
        .layer(CorsLayer::permissive())
        .layer(TraceLayer::new_for_http())
        .with_state(state)
}
