pub mod auth;
pub mod groups;
pub mod invite_page;
pub mod leaderboard;
pub mod prayers;
pub mod reminders;

use axum::{
    extract::Request,
    http::{
        header::{self, HeaderName, HeaderValue},
        StatusCode,
    },
    middleware::{self, Next},
    response::Response,
    routing::{delete, get, patch, post},
    Router,
};
use tower_http::{
    cors::{AllowHeaders, CorsLayer},
    services::{ServeDir, ServeFile},
    trace::TraceLayer,
};

use crate::error::AppError;
pub use crate::state::AppState;

async fn api_not_found() -> AppError {
    AppError::NotFound("Not found".to_string())
}

async fn pwa_static_headers(req: Request, next: Next) -> Response {
    let path = req.uri().path().to_string();
    let mut response = next.run(req).await;

    if path == "/api" || path.starts_with("/api/") {
        return response;
    }

    let is_html_content = response
        .headers()
        .get(header::CONTENT_TYPE)
        .and_then(|v| v.to_str().ok())
        .map(|ct| ct.starts_with("text/html"))
        .unwrap_or(false);

    let is_success = response.status().is_success();
    let is_cacheable_ok = is_success || response.status() == StatusCode::NOT_MODIFIED;
    let headers = response.headers_mut();

    if path.starts_with("/assets/") && !is_html_content && is_cacheable_ok {
        headers.insert(
            header::CACHE_CONTROL,
            HeaderValue::from_static("public, max-age=31536000, immutable"),
        );
    } else if path == "/sw.js" && !is_html_content {
        headers.insert(header::CACHE_CONTROL, HeaderValue::from_static("no-cache"));
        headers.insert(
            HeaderName::from_static("service-worker-allowed"),
            HeaderValue::from_static("/"),
        );
    } else if path == "/registerSW.js" && !is_html_content {
        headers.insert(header::CACHE_CONTROL, HeaderValue::from_static("no-cache"));
    } else if path == "/manifest.webmanifest" && !is_html_content {
        headers.insert(header::CACHE_CONTROL, HeaderValue::from_static("no-cache"));
        if is_success {
            headers.insert(
                header::CONTENT_TYPE,
                HeaderValue::from_static("application/manifest+json"),
            );
        }
    } else if path == "/" || path == "/index.html" || is_html_content {
        headers.insert(header::CACHE_CONTROL, HeaderValue::from_static("no-cache"));
        headers.insert(
            HeaderName::from_static("cross-origin-opener-policy"),
            HeaderValue::from_static("same-origin-allow-popups"),
        );
    }

    response
}

pub fn build_router(state: AppState) -> Router {
    let api_router = Router::new()
        .route("/health", get(auth::health))
        .route("/config", get(auth::public_config))
        .route("/auth/google", post(auth::google_login))
        .route("/auth/dev", post(auth::dev_login))
        .route("/auth/handoff", post(auth::create_auth_handoff))
        .route("/auth/handoff/{handoff_id}", get(auth::poll_auth_handoff))
        .route(
            "/auth/handoff/{handoff_id}/complete",
            post(auth::complete_auth_handoff),
        )
        .route("/auth/logout", post(auth::logout))
        .route("/me", get(auth::me).patch(auth::update_me))
        .route(
            "/me/location",
            get(prayers::get_my_location).patch(prayers::update_my_location),
        )
        .route("/me/schedule", get(prayers::get_schedule))
        .route("/me/schedule/upcoming", get(prayers::get_upcoming_schedule))
        .route("/me/streak", get(prayers::get_streak))
        .route("/me/logs", get(prayers::list_logs).post(prayers::upsert_log))
        .route("/me/logs/{log_id}", delete(prayers::delete_log))
        .route(
            "/me/reminders",
            get(reminders::get_reminder_settings).patch(reminders::update_reminder_settings),
        )
        .route("/me/reminders/test", post(reminders::send_test_reminder))
        .route(
            "/me/spectator-alerts",
            get(reminders::get_spectator_alert_settings),
        )
        .route(
            "/me/spectator-alerts/groups/{group_id}",
            patch(reminders::update_spectator_group_alert),
        )
        .route(
            "/me/spectator-alerts/test",
            post(reminders::send_test_spectator_alert),
        )
        .route(
            "/me/spectator-alerts/upcoming",
            get(reminders::get_upcoming_spectator_alerts),
        )
        .route(
            "/me/spectator-alerts/check",
            get(reminders::check_spectator_alert),
        )
        .route(
            "/me/push-subscriptions",
            post(reminders::upsert_push_subscription).delete(reminders::delete_push_subscription),
        )
        .route("/groups", get(groups::list_groups).post(groups::create_group))
        .route(
            "/groups/{group_id}",
            get(groups::get_group).patch(groups::update_group),
        )
        .route("/groups/{group_id}/leave", post(groups::leave_group))
        .route(
            "/groups/{group_id}/members/{user_id}",
            delete(groups::kick_member),
        )
        .route(
            "/groups/{group_id}/members/{user_id}/role",
            patch(groups::update_member_role),
        )
        .route("/groups/{group_id}/scoring", patch(groups::update_scoring))
        .route("/groups/{group_id}/invites", post(groups::create_invite))
        .route("/invites/{code}", get(groups::preview_invite))
        .route("/invites/{code}/join", post(groups::join_invite))
        .route(
            "/groups/{group_id}/leaderboard",
            get(leaderboard::get_leaderboard),
        )
        .route(
            "/groups/{group_id}/leaderboard/logs",
            get(leaderboard::get_leaderboard_logs),
        )
        .fallback(api_not_found);

    let mut app = Router::new().nest("/api", api_router);

    if let Some(static_dir) = state.config.static_dir.clone() {
        let index_file = static_dir.join("index.html");
        let spa_service = ServeDir::new(&static_dir).fallback(ServeFile::new(index_file));
        app = app
            .fallback_service(spa_service)
            .layer(middleware::from_fn(pwa_static_headers));
    } else {
        app = app.route("/join/{code}", get(invite_page::invite_landing));
    }

    app.layer(CorsLayer::permissive().allow_headers(AllowHeaders::mirror_request()))
        .layer(TraceLayer::new_for_http())
        .with_state(state)
}
