use std::path::PathBuf;

use axum::body::Body;
use axum::http::{HeaderMap, Method, Request, StatusCode};
use http_body_util::BodyExt;
use serde_json::{json, Value};
use tower::ServiceExt;
use uuid::Uuid;

use chrono::{DateTime, Duration, Utc};
use rusqlite::Connection;
use salawat_backend::build_app_state;
use salawat_backend::config::Config;
use salawat_backend::db::Db;
use salawat_backend::models::{AuthResponse, PrayerName, UserDto};
use salawat_backend::reminders::{
    build_spectator_alert_payload, collect_due_reminders, collect_due_spectator_alerts,
};
use salawat_backend::routes::build_router;
use salawat_backend::state::AppState;

fn base_config() -> Config {
    Config {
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
        auth: salawat_backend::config::AuthConfig::default(),
    }
}

fn test_app_with_config(config: Config) -> (AppState, axum::Router) {
    let db = Db::open(":memory:").expect("open in-memory db");
    let state = build_app_state(db, config);
    let app = build_router(state.clone());
    (state, app)
}

fn test_app() -> axum::Router {
    test_app_with_config(base_config()).1
}

async fn send_request(
    app: &axum::Router,
    method: Method,
    uri: &str,
    extra_headers: &[(&str, &str)],
    body: Option<Value>,
) -> (StatusCode, HeaderMap, Vec<u8>) {
    let mut builder = Request::builder().method(method).uri(uri);
    for (k, v) in extra_headers {
        builder = builder.header(*k, *v);
    }
    let req = if let Some(json_body) = body {
        builder
            .header("Content-Type", "application/json")
            .body(Body::from(json_body.to_string()))
            .unwrap()
    } else {
        builder.body(Body::empty()).unwrap()
    };

    let resp = app.clone().oneshot(req).await.unwrap();
    let status = resp.status();
    let headers = resp.headers().clone();
    let bytes = resp.into_body().collect().await.unwrap().to_bytes().to_vec();
    (status, headers, bytes)
}

async fn send_json(
    app: &axum::Router,
    method: Method,
    uri: &str,
    token: Option<&str>,
    body: Option<Value>,
) -> (StatusCode, Value) {
    let mut builder = Request::builder().method(method).uri(uri);
    if let Some(t) = token {
        builder = builder.header("Authorization", format!("Bearer {t}"));
    }
    let req = if let Some(json_body) = body {
        builder
            .header("Content-Type", "application/json")
            .body(Body::from(json_body.to_string()))
            .unwrap()
    } else {
        builder.body(Body::empty()).unwrap()
    };

    let resp = app.clone().oneshot(req).await.unwrap();
    let status = resp.status();
    let bytes = resp.into_body().collect().await.unwrap().to_bytes();
    let parsed: Value = serde_json::from_slice(&bytes).unwrap_or(Value::Null);
    (status, parsed)
}

#[tokio::test]
async fn full_group_invite_scoring_and_leaderboard_flow() {
    let app = test_app();

    // 1. Admin & Sibling sign in via dev auth
    let (status, admin_auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "Ahmad", "email": "ahmad@example.com" })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    let admin_token = admin_auth["token"].as_str().unwrap().to_string();

    let (status, sib_auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "Bilal", "email": "bilal@example.com" })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    let sib_token = sib_auth["token"].as_str().unwrap().to_string();

    // 2. Both users set their personal prayer location (Makkah / Asia/Riyadh)
    for token in [&admin_token, &sib_token] {
        let (status, loc_resp) = send_json(
            &app,
            Method::PATCH,
            "/api/me/location",
            Some(token),
            Some(json!({
                "latitude": 21.4225,
                "longitude": 39.8262,
                "timezone": "Asia/Riyadh",
                "calculation_method": "umm_al_qura",
                "madhab": "shafi"
            })),
        )
        .await;
        assert_eq!(status, StatusCode::OK);
        assert_eq!(loc_resp["configured"], true);
        assert_eq!(loc_resp["location"]["timezone"], "Asia/Riyadh");
    }

    // 3. Admin creates a group (and is automatically a competing member)
    let (status, group) = send_json(
        &app,
        Method::POST,
        "/api/groups",
        Some(&admin_token),
        Some(json!({
            "name": "Family Salawat",
            "timezone": "Asia/Riyadh"
        })),
    )
    .await;
    assert_eq!(status, StatusCode::CREATED);
    let group_id = group["id"].as_str().unwrap().to_string();
    assert_eq!(group["my_role"], "admin");
    assert_eq!(group["timezone"], "Asia/Riyadh");
    assert!(group.get("my_location").is_none());
    assert!(group.get("latitude").is_none());

    // 4. Admin configures Fajr scoring to 200 max / 50 min / 10m grace / linear
    let mut scoring = group["scoring_config"].clone();
    scoring["fajr"] = json!({
        "max_points": 200,
        "min_points": 50,
        "grace_minutes": 10,
        "curve": { "type": "linear" }
    });
    let (status, updated_group) = send_json(
        &app,
        Method::PATCH,
        &format!("/api/groups/{group_id}/scoring"),
        Some(&admin_token),
        Some(scoring),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(updated_group["scoring_config"]["fajr"]["max_points"], 200);

    // 5. Admin creates an invite link
    let (status, invite) = send_json(
        &app,
        Method::POST,
        &format!("/api/groups/{group_id}/invites"),
        Some(&admin_token),
        Some(json!({})),
    )
    .await;
    assert_eq!(status, StatusCode::CREATED);
    let code = invite["code"].as_str().unwrap().to_string();

    // 6. Sibling joins via invite and cannot update scoring
    let (status, _) = send_json(
        &app,
        Method::POST,
        &format!("/api/invites/{code}/join"),
        Some(&sib_token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);

    let (status, _) = send_json(
        &app,
        Method::PATCH,
        &format!("/api/groups/{group_id}/scoring"),
        Some(&sib_token),
        Some(updated_group["scoring_config"].clone()),
    )
    .await;
    assert_eq!(status, StatusCode::FORBIDDEN);

    // 7. Fetch per-user schedule for a past date so both can log earlier manual times
    let date = "2026-11-20";
    let (status, schedule) = send_json(
        &app,
        Method::GET,
        &format!("/api/me/schedule?date={date}"),
        Some(&admin_token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(schedule["location_configured"], true);
    assert_eq!(schedule["timezone"], "Asia/Riyadh");
    assert!(schedule.get("group_id").is_none());
    assert!(schedule.get("late_points").is_none());
    let fajr = &schedule["prayers"][0];
    assert!(fajr.get("rule").is_none());
    let fajr_start = fajr["window_start"].as_str().unwrap();
    let fajr_end = fajr["window_end"].as_str().unwrap();

    // Admin logs at exact Fajr start -> on-time (no points/group_id in log DTO)
    let (status, admin_log) = send_json(
        &app,
        Method::POST,
        "/api/me/logs",
        Some(&admin_token),
        Some(json!({
            "prayer_date": date,
            "prayer": "fajr",
            "prayed_at": fajr_start
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(admin_log["is_late"], false);
    assert!(admin_log.get("points").is_none());
    assert!(admin_log.get("group_id").is_none());

    // Sibling logs at Fajr window end -> on-time
    let (status, sib_log) = send_json(
        &app,
        Method::POST,
        "/api/me/logs",
        Some(&sib_token),
        Some(json!({
            "prayer_date": date,
            "prayer": "fajr",
            "prayed_at": fajr_end
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(sib_log["is_late"], false);

    // 8. Leaderboard dynamically scores admin (#1 with 200) and sibling (#2 with 50)
    let (status, lb) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}/leaderboard?month=2026-11"),
        Some(&sib_token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    let entries = lb["entries"].as_array().unwrap();
    assert_eq!(entries.len(), 2);
    assert_eq!(entries[0]["display_name"], "Ahmad");
    assert_eq!(entries[0]["role"], "admin");
    assert_eq!(entries[0]["total_points"], 200);
    assert_eq!(entries[1]["display_name"], "Bilal");
    assert_eq!(entries[1]["total_points"], 50);

    // 9. Legacy group-scoped schedule/logs/my-location routes are removed (404)
    for (method, path) in [
        (Method::GET, format!("/api/groups/{group_id}/schedule")),
        (
            Method::GET,
            format!("/api/groups/{group_id}/schedule/upcoming"),
        ),
        (Method::GET, format!("/api/groups/{group_id}/logs")),
        (Method::POST, format!("/api/groups/{group_id}/logs")),
        (
            Method::PATCH,
            format!("/api/groups/{group_id}/my-location"),
        ),
    ] {
        let (status, _) = send_json(&app, method, &path, Some(&admin_token), None).await;
        assert_eq!(status, StatusCode::NOT_FOUND, "expected 404 for {path}");
    }
}

#[tokio::test]
async fn per_participant_locations_warsaw_and_amman() {
    let app = test_app();

    let (_, admin_auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "Zeyad", "email": "zeyad@example.com" })),
    )
    .await;
    let admin_token = admin_auth["token"].as_str().unwrap().to_string();

    let (_, sib_auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "Omar", "email": "omar@example.com" })),
    )
    .await;
    let sib_token = sib_auth["token"].as_str().unwrap().to_string();

    // Zeyad sets personal location to Warsaw; Omar sets personal location to Amman
    let (status, _) = send_json(
        &app,
        Method::PATCH,
        "/api/me/location",
        Some(&admin_token),
        Some(json!({
            "latitude": 52.2297,
            "longitude": 21.0122,
            "timezone": "Europe/Warsaw",
            "calculation_method": "muslim_world_league",
            "madhab": "shafi"
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);

    let (status, _) = send_json(
        &app,
        Method::PATCH,
        "/api/me/location",
        Some(&sib_token),
        Some(json!({
            "latitude": 31.9500,
            "longitude": 35.9450,
            "timezone": "Asia/Amman",
            "calculation_method": "jordan_awqaf",
            "madhab": "shafi"
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);

    // Group only carries name + timezone (for leaderboard month boundaries)
    let (status, group) = send_json(
        &app,
        Method::POST,
        "/api/groups",
        Some(&admin_token),
        Some(json!({
            "name": "Family",
            "timezone": "Asia/Amman"
        })),
    )
    .await;
    assert_eq!(status, StatusCode::CREATED);
    let group_id = group["id"].as_str().unwrap().to_string();
    assert_eq!(group["timezone"], "Asia/Amman");

    let (_, invite) = send_json(
        &app,
        Method::POST,
        &format!("/api/groups/{group_id}/invites"),
        Some(&admin_token),
        Some(json!({})),
    )
    .await;
    let code = invite["code"].as_str().unwrap().to_string();
    let (status, joined) = send_json(
        &app,
        Method::POST,
        &format!("/api/invites/{code}/join"),
        Some(&sib_token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);

    // Group members expose each user's personal timezone (no has_custom_location)
    let members = joined["members"].as_array().unwrap();
    assert_eq!(members.len(), 2);
    assert_eq!(members[0]["timezone"], "Europe/Warsaw");
    assert_eq!(members[1]["timezone"], "Asia/Amman");
    assert!(members[0].get("has_custom_location").is_none());

    let date = "2025-12-18";
    let (status, warsaw_sched) = send_json(
        &app,
        Method::GET,
        &format!("/api/me/schedule?date={date}"),
        Some(&admin_token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(warsaw_sched["timezone"], "Europe/Warsaw");

    let (status, amman_sched) = send_json(
        &app,
        Method::GET,
        &format!("/api/me/schedule?date={date}"),
        Some(&sib_token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(amman_sched["timezone"], "Asia/Amman");

    let warsaw_fajr_start = warsaw_sched["prayers"][0]["window_start"].as_str().unwrap();
    let amman_fajr_start = amman_sched["prayers"][0]["window_start"].as_str().unwrap();
    assert_ne!(warsaw_fajr_start, amman_fajr_start);

    // Both pray at their own local Fajr start and both earn full 150 default points on leaderboard
    let (status, w_log) = send_json(
        &app,
        Method::POST,
        "/api/me/logs",
        Some(&admin_token),
        Some(json!({ "prayer_date": date, "prayer": "fajr", "prayed_at": warsaw_fajr_start })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(w_log["is_late"], false);

    let (status, a_log) = send_json(
        &app,
        Method::POST,
        "/api/me/logs",
        Some(&sib_token),
        Some(json!({ "prayer_date": date, "prayer": "fajr", "prayed_at": amman_fajr_start })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(a_log["is_late"], false);

    let (status, lb) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}/leaderboard?month=2025-12"),
        Some(&admin_token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    let entries = lb["entries"].as_array().unwrap();
    assert_eq!(entries.len(), 2);
    assert_eq!(entries[0]["total_points"], 150);
    assert_eq!(entries[1]["total_points"], 150);

    // Admin can update group name & timezone without needing location fields
    let (status, updated_group) = send_json(
        &app,
        Method::PATCH,
        &format!("/api/groups/{group_id}"),
        Some(&admin_token),
        Some(json!({ "name": "Family Abroad", "timezone": "Europe/Warsaw" })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(updated_group["name"], "Family Abroad");
    assert_eq!(updated_group["timezone"], "Europe/Warsaw");
}

#[tokio::test]
async fn update_dicebear_avatar_propagates_and_validates() {
    let app = test_app();

    // Sign in
    let (status, auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "Yusuf", "email": "yusuf@example.com" })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    let token = auth["token"].as_str().unwrap().to_string();

    // Update avatar_url alone (without resending display_name)
    let dicebear_url = "https://api.dicebear.com/9.x/adventurer/png?seed=Yusuf&size=256&backgroundType=solid&backgroundColor=a7f2d9";
    let (status, updated) = send_json(
        &app,
        Method::PATCH,
        "/api/me",
        Some(&token),
        Some(json!({ "avatar_url": dicebear_url })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(updated["display_name"], "Yusuf");
    assert_eq!(updated["avatar_url"], dicebear_url);

    // Reject invalid scheme
    let (status, _) = send_json(
        &app,
        Method::PATCH,
        "/api/me",
        Some(&token),
        Some(json!({ "avatar_url": "javascript:alert(1)" })),
    )
    .await;
    assert_eq!(status, StatusCode::BAD_REQUEST);

    // Re-login preserves custom avatar
    let (status, relogin) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "Yusuf", "email": "yusuf@example.com" })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(relogin["user"]["avatar_url"], dicebear_url);

    // Create group and check avatar appears in group detail & leaderboard
    let (status, group) = send_json(
        &app,
        Method::POST,
        "/api/groups",
        Some(&token),
        Some(json!({
            "name": "Avatar Group",
            "timezone": "Asia/Riyadh"
        })),
    )
    .await;
    assert_eq!(status, StatusCode::CREATED);
    assert_eq!(group["members"][0]["avatar_url"], dicebear_url);

    let group_id = group["id"].as_str().unwrap();
    let (status, lb) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}/leaderboard?month=2026-11"),
        Some(&token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(lb["entries"][0]["avatar_url"], dicebear_url);

    // Clearing avatar_url with empty string resets to null
    let (status, cleared) = send_json(
        &app,
        Method::PATCH,
        "/api/me",
        Some(&token),
        Some(json!({ "avatar_url": "" })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert!(cleared["avatar_url"].is_null());
}

#[tokio::test]
async fn public_config_exposes_google_client_id_and_unknown_api_returns_json_404() {
    let app_without_google = test_app();
    let (status, cfg) = send_json(&app_without_google, Method::GET, "/api/config", None, None).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(cfg["google_auth_enabled"], false);
    assert!(cfg["google_client_id"].is_null());
    assert_eq!(cfg["dev_auth_enabled"], true);

    let mut cfg_with_google = base_config();
    cfg_with_google.google_client_id = Some("123456.apps.googleusercontent.com".to_string());
    let (_, app_with_google) = test_app_with_config(cfg_with_google);
    let (status, cfg) = send_json(&app_with_google, Method::GET, "/api/config", None, None).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(cfg["google_auth_enabled"], true);
    assert_eq!(cfg["google_client_id"], "123456.apps.googleusercontent.com");

    let (status, missing_get) =
        send_json(&app_with_google, Method::GET, "/api/does-not-exist", None, None).await;
    assert_eq!(status, StatusCode::NOT_FOUND);
    assert_eq!(missing_get["error"], "Not found");

    let (status, missing_post) = send_json(
        &app_with_google,
        Method::POST,
        "/api/does-not-exist",
        None,
        Some(json!({})),
    )
    .await;
    assert_eq!(status, StatusCode::NOT_FOUND);
    assert_eq!(missing_post["error"], "Not found");

    // Bare /api (no trailing slash) also returns JSON 404
    let (status, missing_root_api) =
        send_json(&app_with_google, Method::GET, "/api", None, None).await;
    assert_eq!(status, StatusCode::NOT_FOUND);
    assert_eq!(missing_root_api["error"], "Not found");

    // CORS preflight echoes Authorization & X-Handoff-Secret rather than wildcard '*'
    let (status, headers, _) = send_request(
        &app_with_google,
        Method::OPTIONS,
        "/api/auth/handoff/abc",
        &[
            ("Origin", "https://hudhud.znajjar.dev"),
            ("Access-Control-Request-Method", "GET"),
            (
                "Access-Control-Request-Headers",
                "authorization, x-handoff-secret",
            ),
        ],
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(
        headers
            .get("access-control-allow-headers")
            .and_then(|v| v.to_str().ok()),
        Some("authorization, x-handoff-secret")
    );
}

#[tokio::test]
async fn invite_preview_returns_valid_invalid_and_404() {
    let app = test_app();

    let (status, missing) =
        send_json(&app, Method::GET, "/api/invites/UNKNOWN123", None, None).await;
    assert_eq!(status, StatusCode::NOT_FOUND);
    assert_eq!(missing["error"], "Invite not found");

    let (_, admin_auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "Admin", "email": "admin@example.com" })),
    )
    .await;
    let admin_token = admin_auth["token"].as_str().unwrap().to_string();

    let (_, member_auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "Member", "email": "member@example.com" })),
    )
    .await;
    let member_token = member_auth["token"].as_str().unwrap().to_string();

    let (_, group) = send_json(
        &app,
        Method::POST,
        "/api/groups",
        Some(&admin_token),
        Some(json!({
            "name": "Preview Family",
            "timezone": "Asia/Amman"
        })),
    )
    .await;
    let group_id = group["id"].as_str().unwrap();

    let (status, invite) = send_json(
        &app,
        Method::POST,
        &format!("/api/groups/{group_id}/invites"),
        Some(&admin_token),
        Some(json!({ "max_uses": 1 })),
    )
    .await;
    assert_eq!(status, StatusCode::CREATED);
    let code = invite["code"].as_str().unwrap().to_string();
    let lower_code = code.to_ascii_lowercase();

    let (status, preview) = send_json(
        &app,
        Method::GET,
        &format!("/api/invites/{lower_code}"),
        None,
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(preview["code"], code.as_str());
    assert_eq!(preview["group_name"], "Preview Family");
    assert_eq!(preview["valid"], true);
    assert!(preview["reason"].is_null());

    // Exhaust max_uses
    let (status, _) = send_json(
        &app,
        Method::POST,
        &format!("/api/invites/{code}/join"),
        Some(&member_token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);

    let (status, maxed_preview) = send_json(
        &app,
        Method::GET,
        &format!("/api/invites/{code}"),
        None,
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(maxed_preview["valid"], false);
    assert_eq!(maxed_preview["reason"], "max_uses");
}

#[tokio::test]
async fn auth_handoff_http_lifecycle_and_error_cases() {
    let (state, app) = test_app_with_config(base_config());

    let (status, create_headers, create_bytes) =
        send_request(&app, Method::POST, "/api/auth/handoff", &[], None).await;
    assert_eq!(status, StatusCode::CREATED);
    assert_eq!(
        create_headers
            .get("cache-control")
            .and_then(|v| v.to_str().ok()),
        Some("no-store")
    );
    let created: Value = serde_json::from_slice(&create_bytes).unwrap();
    let handoff_id = created["handoff_id"].as_str().unwrap().to_string();
    let poll_secret = created["poll_secret"].as_str().unwrap().to_string();
    assert_eq!(handoff_id.len(), 32);
    assert_eq!(poll_secret.len(), 64);
    assert_eq!(created["expires_in_seconds"], 300);

    // Missing or wrong secret -> 403
    let (status, _, _) = send_request(
        &app,
        Method::GET,
        &format!("/api/auth/handoff/{handoff_id}"),
        &[],
        None,
    )
    .await;
    assert_eq!(status, StatusCode::FORBIDDEN);

    let (status, _, _) = send_request(
        &app,
        Method::GET,
        &format!("/api/auth/handoff/{handoff_id}"),
        &[("X-Handoff-Secret", "wrong-secret")],
        None,
    )
    .await;
    assert_eq!(status, StatusCode::FORBIDDEN);

    // Valid secret while pending -> 202 with Cache-Control: no-store
    let (status, pending_headers, bytes) = send_request(
        &app,
        Method::GET,
        &format!("/api/auth/handoff/{handoff_id}"),
        &[("X-Handoff-Secret", poll_secret.as_str())],
        None,
    )
    .await;
    assert_eq!(status, StatusCode::ACCEPTED);
    assert_eq!(
        pending_headers
            .get("cache-control")
            .and_then(|v| v.to_str().ok()),
        Some("no-store")
    );
    let pending: Value = serde_json::from_slice(&bytes).unwrap();
    assert_eq!(pending["status"], "pending");

    // Missing handoff -> 404 on poll and complete
    let (status, _, _) = send_request(
        &app,
        Method::GET,
        "/api/auth/handoff/nonexistent",
        &[("X-Handoff-Secret", poll_secret.as_str())],
        None,
    )
    .await;
    assert_eq!(status, StatusCode::NOT_FOUND);

    let (status, _) = send_json(
        &app,
        Method::POST,
        "/api/auth/handoff/nonexistent/complete",
        None,
        Some(json!({ "id_token": "dummy" })),
    )
    .await;
    assert_eq!(status, StatusCode::NOT_FOUND);

    // Google auth disabled -> 501
    let (status, _) = send_json(
        &app,
        Method::POST,
        &format!("/api/auth/handoff/{handoff_id}/complete"),
        None,
        Some(json!({ "id_token": "dummy" })),
    )
    .await;
    assert_eq!(status, StatusCode::NOT_IMPLEMENTED);

    // Complete handoff in store, then verify replay rejection & single-use poll
    state
        .complete_handoff(
            &handoff_id,
            AuthResponse {
                token: "handoff-session-token".to_string(),
                user: UserDto {
                    id: "user-handoff".to_string(),
                    email: Some("umar@example.com".to_string()),
                    display_name: "Umar".to_string(),
                    avatar_url: None,
                    location: None,
                    role: None,
                    is_owner: None,
                },
            },
        )
        .unwrap();

    // Already completed -> 404 on complete
    let (status, _) = send_json(
        &app,
        Method::POST,
        &format!("/api/auth/handoff/{handoff_id}/complete"),
        None,
        Some(json!({ "id_token": "dummy" })),
    )
    .await;
    assert_eq!(status, StatusCode::NOT_FOUND);

    // Poll returns 200 completed with Cache-Control: no-store and consumes entry
    let (status, completed_headers, bytes) = send_request(
        &app,
        Method::GET,
        &format!("/api/auth/handoff/{handoff_id}"),
        &[("X-Handoff-Secret", poll_secret.as_str())],
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(
        completed_headers
            .get("cache-control")
            .and_then(|v| v.to_str().ok()),
        Some("no-store")
    );
    let completed: Value = serde_json::from_slice(&bytes).unwrap();
    assert_eq!(completed["status"], "completed");
    assert_eq!(completed["token"], "handoff-session-token");
    assert_eq!(completed["user"]["display_name"], "Umar");

    // Second poll -> 404 (single-use)
    let (status, _, _) = send_request(
        &app,
        Method::GET,
        &format!("/api/auth/handoff/{handoff_id}"),
        &[("X-Handoff-Secret", poll_secret.as_str())],
        None,
    )
    .await;
    assert_eq!(status, StatusCode::NOT_FOUND);

    // With Google auth enabled, malformed id_token -> 401
    let mut google_cfg = base_config();
    google_cfg.google_client_id = Some("test-client.apps.googleusercontent.com".to_string());
    let (_, google_app) = test_app_with_config(google_cfg);
    let (_, created2) = send_json(&google_app, Method::POST, "/api/auth/handoff", None, None).await;
    let handoff_id2 = created2["handoff_id"].as_str().unwrap();
    let (status, _) = send_json(
        &google_app,
        Method::POST,
        &format!("/api/auth/handoff/{handoff_id2}/complete"),
        None,
        Some(json!({ "id_token": "not-a-jwt" })),
    )
    .await;
    assert_eq!(status, StatusCode::UNAUTHORIZED);
}

#[tokio::test]
async fn static_dir_serves_pwa_assets_spa_fallback_and_headers() {
    struct TempDirGuard(PathBuf);
    impl Drop for TempDirGuard {
        fn drop(&mut self) {
            let _ = std::fs::remove_dir_all(&self.0);
        }
    }

    let root = TempDirGuard(
        std::env::temp_dir().join(format!("salawat-static-test-{}", Uuid::new_v4())),
    );
    std::fs::create_dir_all(root.0.join("assets")).unwrap();
    std::fs::write(
        root.0.join("index.html"),
        "<!doctype html><html><body>Salawat SPA</body></html>",
    )
    .unwrap();
    std::fs::write(root.0.join("sw.js"), "self.addEventListener('fetch', () => {});").unwrap();
    std::fs::write(
        root.0.join("manifest.webmanifest"),
        r#"{"name":"Salawat"}"#,
    )
    .unwrap();
    std::fs::write(root.0.join("assets/main-abc123.js"), "console.log('ok');").unwrap();

    let mut cfg = base_config();
    cfg.static_dir = Some(root.0.clone());
    let (_, app) = test_app_with_config(cfg);

    // Root serves index.html with no-cache and COOP
    let (status, headers, bytes) = send_request(&app, Method::GET, "/", &[], None).await;
    assert_eq!(status, StatusCode::OK);
    assert!(String::from_utf8_lossy(&bytes).contains("Salawat SPA"));
    assert_eq!(
        headers.get("cache-control").and_then(|v| v.to_str().ok()),
        Some("no-cache")
    );
    assert_eq!(
        headers
            .get("cross-origin-opener-policy")
            .and_then(|v| v.to_str().ok()),
        Some("same-origin-allow-popups")
    );

    // /join/{code} falls back to SPA index.html when static_dir is configured
    let (status, headers, bytes) =
        send_request(&app, Method::GET, "/join/TESTCODE", &[], None).await;
    assert_eq!(status, StatusCode::OK);
    assert!(String::from_utf8_lossy(&bytes).contains("Salawat SPA"));
    assert_eq!(
        headers.get("cache-control").and_then(|v| v.to_str().ok()),
        Some("no-cache")
    );
    assert_eq!(
        headers
            .get("cross-origin-opener-policy")
            .and_then(|v| v.to_str().ok()),
        Some("same-origin-allow-popups")
    );

    // Hashed assets get immutable cache header
    let (status, headers, _) =
        send_request(&app, Method::GET, "/assets/main-abc123.js", &[], None).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(
        headers.get("cache-control").and_then(|v| v.to_str().ok()),
        Some("public, max-age=31536000, immutable")
    );

    // sw.js gets no-cache and Service-Worker-Allowed
    let (status, headers, _) = send_request(&app, Method::GET, "/sw.js", &[], None).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(
        headers.get("cache-control").and_then(|v| v.to_str().ok()),
        Some("no-cache")
    );
    assert_eq!(
        headers
            .get("service-worker-allowed")
            .and_then(|v| v.to_str().ok()),
        Some("/")
    );

    // manifest.webmanifest gets no-cache and application/manifest+json
    let (status, headers, _) =
        send_request(&app, Method::GET, "/manifest.webmanifest", &[], None).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(
        headers.get("cache-control").and_then(|v| v.to_str().ok()),
        Some("no-cache")
    );
    assert_eq!(
        headers.get("content-type").and_then(|v| v.to_str().ok()),
        Some("application/manifest+json")
    );

    // Non-GET/HEAD on /assets/* returns 405 without immutable cache header
    let (status, headers, _) =
        send_request(&app, Method::POST, "/assets/main-abc123.js", &[], None).await;
    assert_eq!(status, StatusCode::METHOD_NOT_ALLOWED);
    assert!(headers.get("cache-control").is_none());

    // Unknown /api/* and bare /api still return JSON 404 (never index.html)
    let (status, _, bytes) =
        send_request(&app, Method::GET, "/api/does-not-exist", &[], None).await;
    assert_eq!(status, StatusCode::NOT_FOUND);
    let parsed: Value = serde_json::from_slice(&bytes).unwrap();
    assert_eq!(parsed["error"], "Not found");

    let (status, _, bytes) = send_request(&app, Method::GET, "/api", &[], None).await;
    assert_eq!(status, StatusCode::NOT_FOUND);
    let parsed: Value = serde_json::from_slice(&bytes).unwrap();
    assert_eq!(parsed["error"], "Not found");
}

#[tokio::test]
async fn separate_pwa_subdomain_invites_and_landing_page() {
    let mut cfg = base_config();
    cfg.public_base_url = "https://hudhud.znajjar.dev".to_string();
    cfg.pwa_base_url = Some("https://salawat.znajjar.dev".to_string());
    let (_, app) = test_app_with_config(cfg);

    let (status, admin_auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "Zeyad", "email": "zeyad@znajjar.dev" })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    let admin_token = admin_auth["token"].as_str().unwrap().to_string();

    let (status, group) = send_json(
        &app,
        Method::POST,
        "/api/groups",
        Some(&admin_token),
        Some(json!({
            "name": "Split Domain Family",
            "timezone": "Asia/Amman"
        })),
    )
    .await;
    assert_eq!(status, StatusCode::CREATED);
    let group_id = group["id"].as_str().unwrap().to_string();

    let (status, invite) = send_json(
        &app,
        Method::POST,
        &format!("/api/groups/{group_id}/invites"),
        Some(&admin_token),
        Some(json!({})),
    )
    .await;
    assert_eq!(status, StatusCode::CREATED);
    let code = invite["code"].as_str().unwrap().to_string();
    let expected_web_link = format!("https://salawat.znajjar.dev/join/{code}");
    let expected_app_link =
        format!("salawat://join?code={code}&server=https%3A%2F%2Fsalawat.znajjar.dev");
    assert_eq!(invite["web_link"], expected_web_link.as_str());
    assert_eq!(invite["app_link"], expected_app_link.as_str());

    // Fallback server-rendered GET /join/{code} (STATIC_DIR unset) links to both PWA and Android app
    let (status, _, bytes) =
        send_request(&app, Method::GET, &format!("/join/{code}"), &[], None).await;
    assert_eq!(status, StatusCode::OK);
    let html = String::from_utf8_lossy(&bytes);
    let expected_html_app_link =
        format!("salawat://join?code={code}&amp;server=https%3A%2F%2Fsalawat.znajjar.dev");
    assert!(html.contains(expected_web_link.as_str()));
    assert!(html.contains("Open in Salawat Web (iPhone / iPad)"));
    assert!(html.contains("Open in Salawat Android App"));
    assert!(html.contains(expected_html_app_link.as_str()));
    assert!(html.contains("https://hudhud.znajjar.dev"));
}

#[tokio::test]
async fn default_invite_links_and_landing_page_without_pwa_base_url() {
    let mut cfg = base_config();
    cfg.public_base_url = "https://hudhud.znajjar.dev".to_string();
    cfg.pwa_base_url = None;
    let (_, app) = test_app_with_config(cfg);

    let (status, admin_auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "Tariq", "email": "tariq@example.com" })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    let admin_token = admin_auth["token"].as_str().unwrap().to_string();

    let (status, group) = send_json(
        &app,
        Method::POST,
        "/api/groups",
        Some(&admin_token),
        Some(json!({
            "name": "Same Origin Family",
            "timezone": "Asia/Amman"
        })),
    )
    .await;
    assert_eq!(status, StatusCode::CREATED);
    let group_id = group["id"].as_str().unwrap().to_string();

    let (status, invite) = send_json(
        &app,
        Method::POST,
        &format!("/api/groups/{group_id}/invites"),
        Some(&admin_token),
        Some(json!({})),
    )
    .await;
    assert_eq!(status, StatusCode::CREATED);
    let code = invite["code"].as_str().unwrap().to_string();
    let expected_web_link = format!("https://hudhud.znajjar.dev/join/{code}");
    let expected_app_link =
        format!("salawat://join?code={code}&server=https%3A%2F%2Fhudhud.znajjar.dev");
    assert_eq!(invite["web_link"], expected_web_link.as_str());
    assert_eq!(invite["app_link"], expected_app_link.as_str());

    let (status, _, bytes) =
        send_request(&app, Method::GET, &format!("/join/{code}"), &[], None).await;
    assert_eq!(status, StatusCode::OK);
    let html = String::from_utf8_lossy(&bytes);
    let expected_html_app_link =
        format!("salawat://join?code={code}&amp;server=https%3A%2F%2Fhudhud.znajjar.dev");
    assert!(html.contains("Open in Salawat App"));
    assert!(!html.contains("Open in Salawat Web (iPhone / iPad)"));
    assert!(html.contains(expected_html_app_link.as_str()));
}

#[tokio::test]
async fn reminder_settings_push_subscriptions_and_upcoming_schedule_flow() {
    let app = test_app();

    // 1. Public config exposes auto-generated VAPID public key
    let (status, cfg) = send_json(&app, Method::GET, "/api/config", None, None).await;
    assert_eq!(status, StatusCode::OK);
    let vapid_pub = cfg["vapid_public_key"]
        .as_str()
        .expect("vapid_public_key should be present");
    assert!(vapid_pub.len() >= 80);

    // 2. Sign in & check default reminder settings
    let (status, auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "Nadia", "email": "nadia@example.com" })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    let token = auth["token"].as_str().unwrap().to_string();

    let (status, defaults) =
        send_json(&app, Method::GET, "/api/me/reminders", Some(&token), None).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(defaults["enabled"], false);
    assert_eq!(defaults["minutes_before_end"], 15);

    // 3. Reject out-of-range minutes_before_end
    let (status, _) = send_json(
        &app,
        Method::PATCH,
        "/api/me/reminders",
        Some(&token),
        Some(json!({ "minutes_before_end": 0 })),
    )
    .await;
    assert_eq!(status, StatusCode::BAD_REQUEST);

    let (status, _) = send_json(
        &app,
        Method::PATCH,
        "/api/me/reminders",
        Some(&token),
        Some(json!({ "minutes_before_end": 121 })),
    )
    .await;
    assert_eq!(status, StatusCode::BAD_REQUEST);

    // 4. Update reminder settings and verify persistence
    let (status, updated) = send_json(
        &app,
        Method::PATCH,
        "/api/me/reminders",
        Some(&token),
        Some(json!({ "enabled": true, "minutes_before_end": 25 })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(updated["enabled"], true);
    assert_eq!(updated["minutes_before_end"], 25);

    let (status, fetched) =
        send_json(&app, Method::GET, "/api/me/reminders", Some(&token), None).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(fetched["enabled"], true);
    assert_eq!(fetched["minutes_before_end"], 25);

    // 5. Push subscription validation & lifecycle
    // Valid uncompressed P-256 public key and 16-byte auth secret from RFC 8291 Section 5
    let valid_p256dh =
        "BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4";
    let valid_auth = "BTBZMqHH6r4Tts7J_aSIgg";

    // Reject non-HTTPS push endpoint
    let (status, _) = send_json(
        &app,
        Method::POST,
        "/api/me/push-subscriptions",
        Some(&token),
        Some(json!({
            "endpoint": "http://insecure.example/push",
            "keys": { "p256dh": valid_p256dh, "auth": valid_auth }
        })),
    )
    .await;
    assert_eq!(status, StatusCode::BAD_REQUEST);

    // Reject invalid key
    let (status, _) = send_json(
        &app,
        Method::POST,
        "/api/me/push-subscriptions",
        Some(&token),
        Some(json!({
            "endpoint": "https://web.push.apple.com/Qvalid",
            "keys": { "p256dh": "not-a-valid-key", "auth": valid_auth }
        })),
    )
    .await;
    assert_eq!(status, StatusCode::BAD_REQUEST);

    // Accept valid subscription
    let endpoint = "https://web.push.apple.com/Qsubscription123";
    let (status, sub_resp) = send_json(
        &app,
        Method::POST,
        "/api/me/push-subscriptions",
        Some(&token),
        Some(json!({
            "endpoint": endpoint,
            "keys": { "p256dh": valid_p256dh, "auth": valid_auth },
            "user_agent": "Safari iOS PWA"
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(sub_resp["ok"], true);

    // Delete subscription
    let (status, del_resp) = send_json(
        &app,
        Method::DELETE,
        "/api/me/push-subscriptions",
        Some(&token),
        Some(json!({ "endpoint": endpoint })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(del_resp["ok"], true);
    assert_eq!(del_resp["remaining_subscriptions"], 0);

    // Test reminder without any active push subscription returns 400
    let (status, _) = send_json(
        &app,
        Method::POST,
        "/api/me/reminders/test",
        Some(&token),
        Some(json!({})),
    )
    .await;
    assert_eq!(status, StatusCode::BAD_REQUEST);

    // 6. Upcoming multi-day schedule works with 0 groups: unconfigured first, then configured
    let (status, unconfigured_upcoming) = send_json(
        &app,
        Method::GET,
        "/api/me/schedule/upcoming?days=3",
        Some(&token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(unconfigured_upcoming["location_configured"], false);
    assert!(unconfigured_upcoming["timezone"].is_null());
    assert_eq!(unconfigured_upcoming["days"].as_array().unwrap().len(), 0);

    let (status, _) = send_json(
        &app,
        Method::PATCH,
        "/api/me/location",
        Some(&token),
        Some(json!({
            "latitude": 31.9500,
            "longitude": 35.9450,
            "timezone": "Asia/Amman",
            "calculation_method": "jordan_awqaf",
            "madhab": "shafi"
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);

    let (status, upcoming) = send_json(
        &app,
        Method::GET,
        "/api/me/schedule/upcoming?days=3",
        Some(&token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(upcoming["location_configured"], true);
    assert_eq!(upcoming["timezone"], "Asia/Amman");
    assert!(upcoming.get("group_id").is_none());
    assert!(upcoming.get("group_name").is_none());
    let days = upcoming["days"].as_array().unwrap();
    // Yesterday + 3 days = 4 daily schedules
    assert_eq!(days.len(), 4);
    for day in days {
        assert_eq!(day["location_configured"], true);
        assert_eq!(day["prayers"].as_array().unwrap().len(), 5);
    }
}

#[tokio::test]
async fn leave_group_and_admin_kick_member_flows() {
    let app = test_app();

    // Sign in three users: Admin (Omar), Member 1 (Zaid), Member 2 (Layla)
    let (_, omar_auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "Omar", "email": "omar@example.com" })),
    )
    .await;
    let omar_token = omar_auth["token"].as_str().unwrap().to_string();
    let omar_id = omar_auth["user"]["id"].as_str().unwrap().to_string();

    let (_, zaid_auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "Zaid", "email": "zaid@example.com" })),
    )
    .await;
    let zaid_token = zaid_auth["token"].as_str().unwrap().to_string();
    let zaid_id = zaid_auth["user"]["id"].as_str().unwrap().to_string();

    let (_, layla_auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "Layla", "email": "layla@example.com" })),
    )
    .await;
    let layla_token = layla_auth["token"].as_str().unwrap().to_string();
    let layla_id = layla_auth["user"]["id"].as_str().unwrap().to_string();

    // Omar creates a group and invites Zaid and Layla
    let (status, group) = send_json(
        &app,
        Method::POST,
        "/api/groups",
        Some(&omar_token),
        Some(json!({
            "name": "Siblings Circle",
            "timezone": "Asia/Amman"
        })),
    )
    .await;
    assert_eq!(status, StatusCode::CREATED);
    let group_id = group["id"].as_str().unwrap().to_string();

    let (status, invite) = send_json(
        &app,
        Method::POST,
        &format!("/api/groups/{group_id}/invites"),
        Some(&omar_token),
        Some(json!({})),
    )
    .await;
    assert_eq!(status, StatusCode::CREATED);
    let code = invite["code"].as_str().unwrap().to_string();

    let (status, _) = send_json(
        &app,
        Method::POST,
        &format!("/api/invites/{code}/join"),
        Some(&zaid_token),
        Some(json!({})),
    )
    .await;
    assert_eq!(status, StatusCode::OK);

    let (status, _) = send_json(
        &app,
        Method::POST,
        &format!("/api/invites/{code}/join"),
        Some(&layla_token),
        Some(json!({})),
    )
    .await;
    assert_eq!(status, StatusCode::OK);

    // 1. Non-admin cannot kick another member
    let (status, _) = send_json(
        &app,
        Method::DELETE,
        &format!("/api/groups/{group_id}/members/{layla_id}"),
        Some(&zaid_token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::FORBIDDEN);

    // 2. Admin cannot kick themselves
    let (status, _) = send_json(
        &app,
        Method::DELETE,
        &format!("/api/groups/{group_id}/members/{omar_id}"),
        Some(&omar_token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::BAD_REQUEST);

    // 3. Admin kicking unknown user returns 404
    let (status, _) = send_json(
        &app,
        Method::DELETE,
        &format!("/api/groups/{group_id}/members/non-existent-id"),
        Some(&omar_token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::NOT_FOUND);

    // 4. Admin kicks Layla -> removed from group detail, leaderboard, and loses access
    let (status, after_kick) = send_json(
        &app,
        Method::DELETE,
        &format!("/api/groups/{group_id}/members/{layla_id}"),
        Some(&omar_token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    let members = after_kick["members"].as_array().unwrap();
    assert_eq!(members.len(), 2);
    assert!(!members.iter().any(|m| m["user_id"] == layla_id));

    let (status, _) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}"),
        Some(&layla_token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::FORBIDDEN);

    // Layla rejoins via invite link, then voluntarily leaves
    let (status, _) = send_json(
        &app,
        Method::POST,
        &format!("/api/invites/{code}/join"),
        Some(&layla_token),
        Some(json!({})),
    )
    .await;
    assert_eq!(status, StatusCode::OK);

    // 5. Regular member leaves group
    let (status, leave_resp) = send_json(
        &app,
        Method::POST,
        &format!("/api/groups/{group_id}/leave"),
        Some(&layla_token),
        Some(json!({})),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(leave_resp["ok"], true);
    assert_eq!(leave_resp["group_deleted"], false);
    assert!(leave_resp["new_admin_user_id"].is_null());

    let (status, _) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}"),
        Some(&layla_token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::FORBIDDEN);

    // 6. Admin (Omar) leaves while Zaid remains -> Zaid is promoted to admin
    let (status, admin_leave) = send_json(
        &app,
        Method::POST,
        &format!("/api/groups/{group_id}/leave"),
        Some(&omar_token),
        Some(json!({})),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(admin_leave["ok"], true);
    assert_eq!(admin_leave["group_deleted"], false);
    assert_eq!(admin_leave["new_admin_user_id"], zaid_id);

    let (status, zaid_group) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}"),
        Some(&zaid_token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(zaid_group["my_role"], "admin");
    assert_eq!(zaid_group["members"].as_array().unwrap().len(), 1);

    // 7. Sole remaining member (Zaid) leaves -> group is deleted
    let (status, sole_leave) = send_json(
        &app,
        Method::POST,
        &format!("/api/groups/{group_id}/leave"),
        Some(&zaid_token),
        Some(json!({})),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(sole_leave["ok"], true);
    assert_eq!(sole_leave["group_deleted"], true);
    assert!(sole_leave["new_admin_user_id"].is_null());

    let (status, _) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}"),
        Some(&zaid_token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::NOT_FOUND);
}

#[tokio::test]
async fn solo_user_zero_groups_schedule_logging_and_reminders() {
    let (state, app) = test_app_with_config(base_config());

    // 1. Fresh user with 0 groups signs in
    let (status, auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "Solo Maryam", "email": "maryam@example.com" })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    let token = auth["token"].as_str().unwrap().to_string();
    let user_id = auth["user"]["id"].as_str().unwrap().to_string();
    assert!(auth["user"]["location"].is_null());

    // 2. GET /api/me/location & /api/me/schedule report unconfigured cleanly
    let (status, loc) = send_json(&app, Method::GET, "/api/me/location", Some(&token), None).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(loc["configured"], false);
    assert!(loc["location"].is_null());

    let (status, unconf_sched) = send_json(
        &app,
        Method::GET,
        "/api/me/schedule?date=2025-12-18",
        Some(&token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(unconf_sched["location_configured"], false);
    assert_eq!(unconf_sched["date"], "2025-12-18");
    assert!(unconf_sched["timezone"].is_null());
    assert!(unconf_sched["location"].is_null());
    assert_eq!(unconf_sched["prayers"].as_array().unwrap().len(), 0);

    // 3. Logging before location configured returns 400
    let (status, _) = send_json(
        &app,
        Method::POST,
        "/api/me/logs",
        Some(&token),
        Some(json!({
            "prayer_date": "2025-12-18",
            "prayer": "fajr",
            "prayed_at": "2025-12-18T04:00:00Z"
        })),
    )
    .await;
    assert_eq!(status, StatusCode::BAD_REQUEST);

    // Invalid location rejected with 400
    let (status, _) = send_json(
        &app,
        Method::PATCH,
        "/api/me/location",
        Some(&token),
        Some(json!({
            "latitude": 120.0,
            "longitude": 35.945,
            "timezone": "Asia/Amman",
            "calculation_method": "jordan_awqaf",
            "madhab": "shafi"
        })),
    )
    .await;
    assert_eq!(status, StatusCode::BAD_REQUEST);

    // 4. Configure personal location (still 0 groups)
    let (status, saved_loc) = send_json(
        &app,
        Method::PATCH,
        "/api/me/location",
        Some(&token),
        Some(json!({
            "latitude": 31.9500,
            "longitude": 35.9450,
            "timezone": "Asia/Amman",
            "calculation_method": "jordan_awqaf",
            "madhab": "shafi"
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(saved_loc["configured"], true);
    assert_eq!(saved_loc["location"]["timezone"], "Asia/Amman");
    assert_eq!(saved_loc["location"]["calculation_method"], "jordan_awqaf");

    // GET /api/me now includes personal location
    let (status, me) = send_json(&app, Method::GET, "/api/me", Some(&token), None).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(me["location"]["timezone"], "Asia/Amman");

    // 5. Fetch schedule, log prayer, reject pre-start log, edit to late, list & delete
    let date = "2025-12-18";
    let (status, sched) = send_json(
        &app,
        Method::GET,
        &format!("/api/me/schedule?date={date}"),
        Some(&token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(sched["location_configured"], true);
    assert_eq!(sched["prayers"].as_array().unwrap().len(), 5);

    let asr_start = DateTime::parse_from_rfc3339(sched["prayers"][2]["window_start"].as_str().unwrap())
        .unwrap()
        .with_timezone(&Utc);
    let asr_end = DateTime::parse_from_rfc3339(sched["prayers"][2]["window_end"].as_str().unwrap())
        .unwrap()
        .with_timezone(&Utc);

    // Before start time -> 400
    let (status, _) = send_json(
        &app,
        Method::POST,
        "/api/me/logs",
        Some(&token),
        Some(json!({
            "prayer_date": date,
            "prayer": "asr",
            "prayed_at": (asr_start - Duration::minutes(5)).to_rfc3339()
        })),
    )
    .await;
    assert_eq!(status, StatusCode::BAD_REQUEST);

    // On-time log -> 200, is_late = false
    let (status, on_time_log) = send_json(
        &app,
        Method::POST,
        "/api/me/logs",
        Some(&token),
        Some(json!({
            "prayer_date": date,
            "prayer": "asr",
            "prayed_at": (asr_start + Duration::minutes(10)).to_rfc3339()
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    let log_id = on_time_log["id"].as_str().unwrap().to_string();
    assert_eq!(on_time_log["is_late"], false);

    // Edit same prayer to after window_end -> preserves id, updates is_late = true
    let (status, late_log) = send_json(
        &app,
        Method::POST,
        "/api/me/logs",
        Some(&token),
        Some(json!({
            "prayer_date": date,
            "prayer": "asr",
            "prayed_at": (asr_end + Duration::minutes(10)).to_rfc3339()
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(late_log["id"], log_id);
    assert_eq!(late_log["is_late"], true);

    // GET /api/me/logs lists the log
    let (status, logs) = send_json(
        &app,
        Method::GET,
        "/api/me/logs?month=2025-12",
        Some(&token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(logs.as_array().unwrap().len(), 1);
    assert_eq!(logs[0]["id"], log_id);

    // 6. Reminders work for this 0-group user (Maghrib unlogged -> due; Asr logged -> not due)
    let (status, _) = send_json(
        &app,
        Method::PATCH,
        "/api/me/reminders",
        Some(&token),
        Some(json!({ "enabled": true, "minutes_before_end": 15 })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);

    let valid_p256dh =
        "BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4";
    let valid_auth = "BTBZMqHH6r4Tts7J_aSIgg";
    let (status, _) = send_json(
        &app,
        Method::POST,
        "/api/me/push-subscriptions",
        Some(&token),
        Some(json!({
            "endpoint": "https://web.push.apple.com/Qsolo",
            "keys": { "p256dh": valid_p256dh, "auth": valid_auth }
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);

    let maghrib_end =
        DateTime::parse_from_rfc3339(sched["prayers"][3]["window_end"].as_str().unwrap())
            .unwrap()
            .with_timezone(&Utc);
    let due_asr = state
        .db
        .with_conn(|conn| collect_due_reminders(conn, asr_end - Duration::minutes(10)))
        .unwrap();
    assert!(due_asr.is_empty(), "logged Asr must not trigger reminder");

    let due_maghrib = state
        .db
        .with_conn(|conn| collect_due_reminders(conn, maghrib_end - Duration::minutes(10)))
        .unwrap();
    assert_eq!(due_maghrib.len(), 1);
    assert_eq!(due_maghrib[0].user_id, user_id);
    assert_eq!(due_maghrib[0].prayer, PrayerName::Maghrib);

    // 7. Delete personal log -> 200, second delete -> 404
    let (status, del) = send_json(
        &app,
        Method::DELETE,
        &format!("/api/me/logs/{log_id}"),
        Some(&token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(del["ok"], true);

    let (status, _) = send_json(
        &app,
        Method::DELETE,
        &format!("/api/me/logs/{log_id}"),
        Some(&token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::NOT_FOUND);

    // 8. Creating a group without timezone inherits creator's personal timezone;
    // user without location defaults to UTC
    let (status, g_amman) = send_json(
        &app,
        Method::POST,
        "/api/groups",
        Some(&token),
        Some(json!({ "name": "Inherited TZ Group" })),
    )
    .await;
    assert_eq!(status, StatusCode::CREATED);
    assert_eq!(g_amman["timezone"], "Asia/Amman");

    let (_, no_loc_auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "NoLoc", "email": "noloc@example.com" })),
    )
    .await;
    let no_loc_token = no_loc_auth["token"].as_str().unwrap();
    let (status, g_utc) = send_json(
        &app,
        Method::POST,
        "/api/groups",
        Some(no_loc_token),
        Some(json!({ "name": "Default UTC Group" })),
    )
    .await;
    assert_eq!(status, StatusCode::CREATED);
    assert_eq!(g_utc["timezone"], "UTC");
    assert!(g_utc["members"][0]["timezone"].is_null());
}

#[tokio::test]
async fn single_prayer_log_scores_differently_across_two_groups_and_recalculates() {
    let app = test_app();

    let (_, auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "Kareem", "email": "kareem@example.com" })),
    )
    .await;
    let token = auth["token"].as_str().unwrap().to_string();

    // Configure location and log prayers BEFORE creating any groups (verifies no joined_at cutoff)
    let (status, _) = send_json(
        &app,
        Method::PATCH,
        "/api/me/location",
        Some(&token),
        Some(json!({
            "latitude": 31.9500,
            "longitude": 35.9450,
            "timezone": "Asia/Amman",
            "calculation_method": "jordan_awqaf",
            "madhab": "shafi"
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);

    let date = "2025-12-10";
    let (status, sched) = send_json(
        &app,
        Method::GET,
        &format!("/api/me/schedule?date={date}"),
        Some(&token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);

    let fajr_start = DateTime::parse_from_rfc3339(sched["prayers"][0]["window_start"].as_str().unwrap())
        .unwrap()
        .with_timezone(&Utc);
    let dhuhr_end = DateTime::parse_from_rfc3339(sched["prayers"][1]["window_end"].as_str().unwrap())
        .unwrap()
        .with_timezone(&Utc);

    // Log Fajr 20 minutes after start (on-time) and Dhuhr 15 minutes after end (late)
    let (status, fajr_log) = send_json(
        &app,
        Method::POST,
        "/api/me/logs",
        Some(&token),
        Some(json!({
            "prayer_date": date,
            "prayer": "fajr",
            "prayed_at": (fajr_start + Duration::minutes(20)).to_rfc3339()
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(fajr_log["is_late"], false);

    let (status, dhuhr_log) = send_json(
        &app,
        Method::POST,
        "/api/me/logs",
        Some(&token),
        Some(json!({
            "prayer_date": date,
            "prayer": "dhuhr",
            "prayed_at": (dhuhr_end + Duration::minutes(15)).to_rfc3339()
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(dhuhr_log["is_late"], true);
    let dhuhr_log_id = dhuhr_log["id"].as_str().unwrap().to_string();

    // Create Group A: Fajr 30m grace -> 200 pts, late_points = 10 -> total 210
    let (status, group_a) = send_json(
        &app,
        Method::POST,
        "/api/groups",
        Some(&token),
        Some(json!({
            "name": "Group A",
            "timezone": "Asia/Amman",
            "scoring_config": {
                "fajr": { "max_points": 200, "min_points": 40, "grace_minutes": 30, "curve": { "type": "linear" } },
                "dhuhr": { "max_points": 100, "min_points": 20, "grace_minutes": 15, "curve": { "type": "linear" } },
                "asr": { "max_points": 100, "min_points": 20, "grace_minutes": 15, "curve": { "type": "linear" } },
                "maghrib": { "max_points": 100, "min_points": 20, "grace_minutes": 15, "curve": { "type": "linear" } },
                "isha": { "max_points": 100, "min_points": 20, "grace_minutes": 15, "curve": { "type": "linear" } },
                "late_points": 10
            }
        })),
    )
    .await;
    assert_eq!(status, StatusCode::CREATED);
    let group_a_id = group_a["id"].as_str().unwrap().to_string();

    // Create Group B: Stepped Fajr (<=10m => 100, <=25m => 60, fallback 10), late_points = 0 -> total 60
    let (status, group_b) = send_json(
        &app,
        Method::POST,
        "/api/groups",
        Some(&token),
        Some(json!({
            "name": "Group B",
            "timezone": "Asia/Amman",
            "scoring_config": {
                "fajr": {
                    "max_points": 100,
                    "min_points": 10,
                    "grace_minutes": 0,
                    "curve": {
                        "type": "stepped",
                        "steps": [
                            { "within_minutes": 10, "points": 100 },
                            { "within_minutes": 25, "points": 60 }
                        ]
                    }
                },
                "dhuhr": { "max_points": 100, "min_points": 20, "grace_minutes": 15, "curve": { "type": "linear" } },
                "asr": { "max_points": 100, "min_points": 20, "grace_minutes": 15, "curve": { "type": "linear" } },
                "maghrib": { "max_points": 100, "min_points": 20, "grace_minutes": 15, "curve": { "type": "linear" } },
                "isha": { "max_points": 100, "min_points": 20, "grace_minutes": 15, "curve": { "type": "linear" } },
                "late_points": 0
            }
        })),
    )
    .await;
    assert_eq!(status, StatusCode::CREATED);
    let group_b_id = group_b["id"].as_str().unwrap().to_string();

    // Same personal logs produce different group scores
    let (status, lb_a) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_a_id}/leaderboard?month=2025-12"),
        Some(&token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(lb_a["entries"][0]["total_points"], 210);
    assert_eq!(lb_a["entries"][0]["per_prayer_points"]["fajr"], 200);
    assert_eq!(lb_a["entries"][0]["per_prayer_points"]["dhuhr"], 10);
    assert_eq!(lb_a["entries"][0]["on_time_count"], 1);
    assert_eq!(lb_a["entries"][0]["late_count"], 1);

    let (status, lb_b) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_b_id}/leaderboard?month=2025-12"),
        Some(&token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(lb_b["entries"][0]["total_points"], 60);
    assert_eq!(lb_b["entries"][0]["per_prayer_points"]["fajr"], 60);
    assert_eq!(lb_b["entries"][0]["per_prayer_points"]["dhuhr"], 0);
    assert_eq!(lb_b["entries"][0]["on_time_count"], 1);
    assert_eq!(lb_b["entries"][0]["late_count"], 1);

    // Updating Group B's scoring config immediately recalculates Group B's leaderboard without touching Group A
    let mut new_b_scoring = group_b["scoring_config"].clone();
    new_b_scoring["fajr"] = json!({
        "max_points": 300,
        "min_points": 300,
        "grace_minutes": 0,
        "curve": { "type": "flat" }
    });
    new_b_scoring["late_points"] = json!(25);

    let (status, _) = send_json(
        &app,
        Method::PATCH,
        &format!("/api/groups/{group_b_id}/scoring"),
        Some(&token),
        Some(new_b_scoring),
    )
    .await;
    assert_eq!(status, StatusCode::OK);

    let (status, lb_b2) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_b_id}/leaderboard?month=2025-12"),
        Some(&token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(lb_b2["entries"][0]["total_points"], 325);
    assert_eq!(lb_b2["entries"][0]["per_prayer_points"]["fajr"], 300);
    assert_eq!(lb_b2["entries"][0]["per_prayer_points"]["dhuhr"], 25);

    // Deleting Dhuhr log updates both leaderboards, and leaving Group A preserves personal logs for Group B
    let (status, _) = send_json(
        &app,
        Method::DELETE,
        &format!("/api/me/logs/{dhuhr_log_id}"),
        Some(&token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);

    let (status, leave_a) = send_json(
        &app,
        Method::POST,
        &format!("/api/groups/{group_a_id}/leave"),
        Some(&token),
        Some(json!({})),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(leave_a["group_deleted"], true);

    let (status, lb_b3) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_b_id}/leaderboard?month=2025-12"),
        Some(&token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(lb_b3["entries"][0]["total_points"], 300);
    assert_eq!(lb_b3["entries"][0]["prayers_logged"], 1);
}

#[test]
fn db_migration_v1_to_v2_deduplicates_logs_backfills_locations_rebuilds_sent_reminders_and_is_idempotent()
{
    struct TempFileGuard(PathBuf);
    impl Drop for TempFileGuard {
        fn drop(&mut self) {
            let _ = std::fs::remove_file(&self.0);
            let _ = std::fs::remove_file(format!("{}-wal", self.0.display()));
            let _ = std::fs::remove_file(format!("{}-shm", self.0.display()));
        }
    }

    let db_file = TempFileGuard(
        std::env::temp_dir().join(format!("salawat-migrate-v1-v2-{}.db", Uuid::new_v4())),
    );
    let db_path = db_file.0.to_string_lossy().to_string();

    // 1. Create a legacy v1 SQLite database directly
    {
        let conn = Connection::open(&db_path).unwrap();
        let scoring_json =
            serde_json::to_string(&salawat_backend::models::GroupScoringConfig::default()).unwrap();
        conn.execute_batch(
            "
            PRAGMA foreign_keys = ON;
            CREATE TABLE users (
                id TEXT PRIMARY KEY,
                google_sub TEXT UNIQUE NOT NULL,
                email TEXT,
                display_name TEXT NOT NULL,
                avatar_url TEXT,
                reminder_enabled INTEGER NOT NULL DEFAULT 0,
                reminder_minutes_before_end INTEGER NOT NULL DEFAULT 15,
                created_at TEXT NOT NULL
            );
            CREATE TABLE sessions (
                token TEXT PRIMARY KEY,
                user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                created_at TEXT NOT NULL,
                expires_at TEXT NOT NULL
            );
            CREATE TABLE groups (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                created_by TEXT NOT NULL REFERENCES users(id),
                latitude REAL NOT NULL,
                longitude REAL NOT NULL,
                timezone TEXT NOT NULL,
                calculation_method TEXT NOT NULL,
                madhab TEXT NOT NULL,
                scoring_config_json TEXT NOT NULL,
                created_at TEXT NOT NULL
            );
            CREATE TABLE group_members (
                group_id TEXT NOT NULL REFERENCES groups(id) ON DELETE CASCADE,
                user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                role TEXT NOT NULL CHECK(role IN ('admin', 'member')),
                joined_at TEXT NOT NULL,
                latitude REAL,
                longitude REAL,
                timezone TEXT,
                calculation_method TEXT,
                madhab TEXT,
                PRIMARY KEY (group_id, user_id)
            );
            CREATE TABLE group_invites (
                code TEXT PRIMARY KEY,
                group_id TEXT NOT NULL REFERENCES groups(id) ON DELETE CASCADE,
                created_by TEXT NOT NULL REFERENCES users(id),
                expires_at TEXT,
                max_uses INTEGER,
                uses INTEGER NOT NULL DEFAULT 0,
                revoked INTEGER NOT NULL DEFAULT 0,
                created_at TEXT NOT NULL
            );
            CREATE TABLE prayer_logs (
                id TEXT PRIMARY KEY,
                group_id TEXT NOT NULL REFERENCES groups(id) ON DELETE CASCADE,
                user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                prayer_date TEXT NOT NULL,
                prayer TEXT NOT NULL CHECK(prayer IN ('fajr', 'dhuhr', 'asr', 'maghrib', 'isha')),
                prayed_at TEXT NOT NULL,
                logged_at TEXT NOT NULL,
                window_start TEXT NOT NULL,
                window_end TEXT NOT NULL,
                points INTEGER NOT NULL,
                is_late INTEGER NOT NULL DEFAULT 0,
                UNIQUE (group_id, user_id, prayer_date, prayer)
            );
            CREATE INDEX idx_prayer_logs_group_date ON prayer_logs (group_id, prayer_date);
            CREATE TABLE app_meta (
                key TEXT PRIMARY KEY,
                value TEXT NOT NULL
            );
            CREATE TABLE push_subscriptions (
                id TEXT PRIMARY KEY,
                user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                endpoint TEXT UNIQUE NOT NULL,
                p256dh TEXT NOT NULL,
                auth TEXT NOT NULL,
                user_agent TEXT,
                created_at TEXT NOT NULL,
                updated_at TEXT NOT NULL
            );
            CREATE TABLE sent_reminders (
                group_id TEXT NOT NULL REFERENCES groups(id) ON DELETE CASCADE,
                user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                prayer_date TEXT NOT NULL,
                prayer TEXT NOT NULL CHECK(prayer IN ('fajr', 'dhuhr', 'asr', 'maghrib', 'isha')),
                sent_at TEXT NOT NULL,
                PRIMARY KEY (group_id, user_id, prayer_date, prayer)
            );
            ",
        )
        .unwrap();

        // Seed 3 users: u_custom (has custom Warsaw in g1, default in g2), u_default (g1 & g2 defaults), u_solo (0 groups)
        conn.execute(
            "INSERT INTO users (id, google_sub, email, display_name, created_at) VALUES
             ('u_custom', 'dev:custom', 'custom@example.com', 'Custom', '2026-01-01T00:00:00Z'),
             ('u_default', 'dev:default', 'default@example.com', 'Default', '2026-01-01T00:00:00Z'),
             ('u_solo', 'dev:solo', 'solo@example.com', 'Solo', '2026-01-01T00:00:00Z')",
            [],
        )
        .unwrap();

        conn.execute(
            "INSERT INTO groups (id, name, created_by, latitude, longitude, timezone, calculation_method, madhab, scoring_config_json, created_at) VALUES
             ('g1', 'Amman Group', 'u_custom', 31.95, 35.945, 'Asia/Amman', 'jordan_awqaf', 'shafi', ?1, '2026-01-01T00:00:00Z'),
             ('g2', 'Riyadh Group', 'u_default', 21.4225, 39.8262, 'Asia/Riyadh', 'umm_al_qura', 'hanafi', ?1, '2026-01-02T00:00:00Z')",
            rusqlite::params![scoring_json],
        )
        .unwrap();

        // u_custom has custom Warsaw override on g1 (joined earlier) and no override on g2 (joined later) -> Priority 1 picks Warsaw!
        // u_default has no overrides on g1 (joined Jan 1) or g2 (joined Jan 5) -> Priority 2 picks most recent group g2 (Riyadh)!
        conn.execute(
            "INSERT INTO group_members (group_id, user_id, role, joined_at, latitude, longitude, timezone, calculation_method, madhab) VALUES
             ('g1', 'u_custom', 'admin', '2026-01-01T00:00:00Z', 52.2297, 21.0122, 'Europe/Warsaw', 'muslim_world_league', 'shafi'),
             ('g2', 'u_custom', 'member', '2026-01-10T00:00:00Z', NULL, NULL, NULL, NULL, NULL),
             ('g1', 'u_default', 'member', '2026-01-01T00:00:00Z', NULL, NULL, NULL, NULL, NULL),
             ('g2', 'u_default', 'admin', '2026-01-05T00:00:00Z', NULL, NULL, NULL, NULL, NULL)",
            [],
        )
        .unwrap();

        // Multi-group duplicate logs for u_custom testing exact dedup priority:
        // 1) Fajr: on-time (l_fajr_ontime, is_late=0) vs late (l_fajr_late, is_late=1, newer logged_at) -> keeps l_fajr_ontime
        // 2) Dhuhr: both on-time, earlier prayed_at (l_dhuhr_early) vs later prayed_at (l_dhuhr_later) -> keeps l_dhuhr_early
        // 3) Asr: same is_late=0 & same prayed_at, newer logged_at (l_asr_newer) vs older (l_asr_older) -> keeps l_asr_newer
        conn.execute(
            "INSERT INTO prayer_logs (id, group_id, user_id, prayer_date, prayer, prayed_at, logged_at, window_start, window_end, points, is_late) VALUES
             ('l_fajr_ontime', 'g1', 'u_custom', '2026-02-01', 'fajr', '2026-02-01T04:10:00Z', '2026-02-01T04:10:05Z', '2026-02-01T04:00:00Z', '2026-02-01T05:30:00Z', 150, 0),
             ('l_fajr_late',   'g2', 'u_custom', '2026-02-01', 'fajr', '2026-02-01T06:00:00Z', '2026-02-01T06:00:05Z', '2026-02-01T04:00:00Z', '2026-02-01T05:30:00Z', 0, 1),
             ('l_dhuhr_later', 'g1', 'u_custom', '2026-02-01', 'dhuhr', '2026-02-01T10:30:00Z', '2026-02-01T10:30:05Z', '2026-02-01T10:00:00Z', '2026-02-01T13:00:00Z', 80, 0),
             ('l_dhuhr_early', 'g2', 'u_custom', '2026-02-01', 'dhuhr', '2026-02-01T10:10:00Z', '2026-02-01T10:40:00Z', '2026-02-01T10:00:00Z', '2026-02-01T13:00:00Z', 100, 0),
             ('l_asr_older',   'g1', 'u_custom', '2026-02-01', 'asr', '2026-02-01T13:15:00Z', '2026-02-01T13:15:05Z', '2026-02-01T13:00:00Z', '2026-02-01T15:30:00Z', 100, 0),
             ('l_asr_newer',   'g2', 'u_custom', '2026-02-01', 'asr', '2026-02-01T13:15:00Z', '2026-02-01T13:20:05Z', '2026-02-01T13:00:00Z', '2026-02-01T15:30:00Z', 100, 0)",
            [],
        )
        .unwrap();

        // Duplicate sent_reminders across g1 & g2 for same (user_id, prayer_date, prayer)
        conn.execute(
            "INSERT INTO sent_reminders (group_id, user_id, prayer_date, prayer, sent_at) VALUES
             ('g1', 'u_custom', '2026-02-01', 'maghrib', '2026-02-01T16:00:00Z'),
             ('g2', 'u_custom', '2026-02-01', 'maghrib', '2026-02-01T16:05:00Z')",
            [],
        )
        .unwrap();
    }

    // 2. Open via Db::open -> runs all v1->v2 migrations
    {
        let db = Db::open(&db_path).unwrap();
        db.with_conn(|conn| {
            // Verify user location backfill
            let (tz_custom, method_custom): (Option<String>, Option<String>) = conn.query_row(
                "SELECT timezone, calculation_method FROM users WHERE id = 'u_custom'",
                [],
                |r| Ok((r.get(0)?, r.get(1)?)),
            )?;
            assert_eq!(tz_custom.as_deref(), Some("Europe/Warsaw"));
            assert_eq!(method_custom.as_deref(), Some("muslim_world_league"));

            let (tz_default, madhab_default): (Option<String>, Option<String>) = conn.query_row(
                "SELECT timezone, madhab FROM users WHERE id = 'u_default'",
                [],
                |r| Ok((r.get(0)?, r.get(1)?)),
            )?;
            assert_eq!(tz_default.as_deref(), Some("Asia/Riyadh"));
            assert_eq!(madhab_default.as_deref(), Some("hanafi"));

            let tz_solo: Option<String> = conn.query_row(
                "SELECT timezone FROM users WHERE id = 'u_solo'",
                [],
                |r| r.get(0),
            )?;
            assert!(tz_solo.is_none());

            // Verify prayer_logs schema has no group_id or points
            let mut stmt = conn.prepare("PRAGMA table_info(prayer_logs)")?;
            let cols: Vec<String> = stmt
                .query_map([], |r| r.get::<_, String>(1))?
                .collect::<Result<Vec<_>, _>>()?;
            assert!(!cols.iter().any(|c| c == "group_id"));
            assert!(!cols.iter().any(|c| c == "points"));

            // Verify dedup winners
            let mut log_stmt = conn.prepare(
                "SELECT prayer, id, is_late FROM prayer_logs WHERE user_id = 'u_custom' ORDER BY prayer ASC",
            )?;
            let winners: Vec<(String, String, i64)> = log_stmt
                .query_map([], |r| {
                    Ok((
                        r.get::<_, String>(0)?,
                        r.get::<_, String>(1)?,
                        r.get::<_, i64>(2)?,
                    ))
                })?
                .collect::<Result<Vec<_>, _>>()?;
            assert_eq!(
                winners,
                vec![
                    ("asr".to_string(), "l_asr_newer".to_string(), 0),
                    ("dhuhr".to_string(), "l_dhuhr_early".to_string(), 0),
                    ("fajr".to_string(), "l_fajr_ontime".to_string(), 0),
                ]
            );

            // Verify sent_reminders schema & deduplicated row
            let mut sr_cols_stmt = conn.prepare("PRAGMA table_info(sent_reminders)")?;
            let sr_cols: Vec<String> = sr_cols_stmt
                .query_map([], |r| r.get::<_, String>(1))?
                .collect::<Result<Vec<_>, _>>()?;
            assert!(!sr_cols.iter().any(|c| c == "group_id"));

            let (sr_count, sr_sent_at): (i64, String) = conn.query_row(
                "SELECT COUNT(*), MAX(sent_at) FROM sent_reminders WHERE user_id = 'u_custom'",
                [],
                |r| Ok((r.get(0)?, r.get(1)?)),
            )?;
            assert_eq!(sr_count, 1);
            assert_eq!(sr_sent_at, "2026-02-01T16:05:00Z");

            // Update u_custom's location to London before re-opening to confirm backfill does NOT re-run
            conn.execute(
                "UPDATE users SET latitude = 51.5072, longitude = -0.1276, timezone = 'Europe/London' WHERE id = 'u_custom'",
                [],
            )?;
            Ok(())
        })
        .unwrap();
    }

    // 3. Re-open migrated DB -> must be completely idempotent
    {
        let db = Db::open(&db_path).unwrap();
        db.with_conn(|conn| {
            let tz_custom: Option<String> = conn.query_row(
                "SELECT timezone FROM users WHERE id = 'u_custom'",
                [],
                |r| r.get(0),
            )?;
            assert_eq!(tz_custom.as_deref(), Some("Europe/London"));

            let log_count: i64 =
                conn.query_row("SELECT COUNT(*) FROM prayer_logs", [], |r| r.get(0))?;
            assert_eq!(log_count, 3);

            let sr_count: i64 =
                conn.query_row("SELECT COUNT(*) FROM sent_reminders", [], |r| r.get(0))?;
            assert_eq!(sr_count, 1);
            Ok(())
        })
        .unwrap();
    }
}

// ---------------------------------------------------------------------------
// Modular Auth Integration Tests (JWKS ES256/RS256, Introspect, 4-Step Resolver, Config)
// ---------------------------------------------------------------------------

const TEST_RSA_PRIVATE_PEM: &str = "-----BEGIN PRIVATE KEY-----\n\
MIIEvQIBADANBgkqhkiG9w0BAQEFAASCBKcwggSjAgEAAoIBAQCwJnTgrtvGQnhr\n\
oEd1FheM8tou+voNMU1iY8lQ/OkwokEoMNIbp5K3/+/oz/T0dh/4+hs2tG9U8qfy\n\
oMAMPnewMFA4M4NvV8pkxX0zJm9jDFH9ceNcaio82Ke2u4n1l/jNbvXBF3p6ivD1\n\
ItLHrb6ccZE1KFkkw1ddI3xneEfPIIQqcFf76d+C5S5aqntuaU8976e8o8Ryvg88\n\
18cMgnDP2VnN/nLVCMZNrYjtY3tEgjKjN98EHHeW45oAssb5+FQreApUFBi0cNWC\n\
VxvZNuHCmQpjbLSqeT99iI0+DPFL+IwS2FfJNCp2Dth5N506Xo311fQAnKLv1RQL\n\
B8JfYVA3AgMBAAECggEAAmMDAmhcIfuUliC91yBNgWNpAWn1KWiZm9OuTqKepkIM\n\
j/bZYfaLTmLxZT4sG4PeOwlohP085PHExMzYzVGrXX/KFnjcNw4BeAwU/jRvHfB0\n\
y/JXGlF18Q0eeKNh4yoD/QSb39nplu97BFdMc9gu1P/U79t0GcNr058/eEdw8aWB\n\
Y7wgg25mMIQ4wMDNKmWXGVT0zjTunM9Bg5lClnYnRNJ60RwUMsoztrfHrsxK58dG\n\
HgW3cNQBCkyljm008xhP9V5R+tSlre+pCvv53e+BDztQqGusuXUYdAAvdBTLt3dr\n\
6rdBNNrmUoWC7jg3v0LS891JDp1Vpxm4ORFfqScUAQKBgQDUZAIySD84g/5TFBQv\n\
hlgf90BxpsXXA8Sg1k0zMUGPdxaaiw/RRONoykLq8JTKwCXI/LAH3u/NB9HhZ04M\n\
I/VafaaYFbfHk4HdL34R5No2fv6VGxoGDL8TZAYRq1+tvp+mdUjNJ3BHCVQ/FI+K\n\
4cgKJiJVsZZv9ZE4z4gstIx+dwKBgQDUUYZKuuYmJ7hdTQ7TDnrX8n0Cb0/aex7Q\n\
v7AAVUYlrZcIB0laZMmLX9COQNm63/wnjA5WaV7dyWTKKeTo4Aa1KIxx6WxQYkbn\n\
asUwnFO7xc06jENcana9FLaILkfYO7jJUtg2a4lQkIZJ5zVXr3yB4hVe6gKpoIAD\n\
8Tx94D1sQQKBgQDKTIPHDwegtiCNU0eyyLyxndk1J4uztHQaWmToCNeQZfcStrgX\n\
NQ2CZ3z7uLGQuRqEaSLmLFOur+8aSkKNz8ZILfx7Sdxl7Ts5yZ3EP34VgDrPHSRZ\n\
dNSfDJu3Qst8e2Antfjk59bK4rjq6JOczleySwZTJzbKZ1WujgX/xu03GwKBgAt0\n\
mppNmz1Tx07BaZtZnKcqHjSTbOuM2QzKSuS5tR8zToLQYdTOu1EZylbiiNzcWO6J\n\
T/y5krTEuPtvZzppW/NKTMmYno93vfuedyU4SgxHj9so1jmWRPHOvEp8tMOl9UJn\n\
heLpym7eXWB/aRFiFoWrfRux5JLiZgXQbkMcZjQBAoGAam8DboX89N4cFDtMGMxp\n\
znTOYHxVk0LZgm9O4p0VsLfSqXl/QZAjDLKbnCwDfP6RtOjwUYPfmvAynOVchz8s\n\
JCmzz3q124gEHqSbrYa9578oKQ0J6Cf12ihi93NszcsHNBbGyXNSBIr61oWDeQdq\n\
k1LIDpBdhVBHuMKCtug1SA0=\n\
-----END PRIVATE KEY-----\n";

const TEST_RSA_N: &str = "sCZ04K7bxkJ4a6BHdRYXjPLaLvr6DTFNYmPJUPzpMKJBKDDSG6eSt__v6M_09HYf-PobNrRvVPKn8qDADD53sDBQODODb1fKZMV9MyZvYwxR_XHjXGoqPNintruJ9Zf4zW71wRd6eorw9SLSx62-nHGRNShZJMNXXSN8Z3hHzyCEKnBX--nfguUuWqp7bmlPPe-nvKPEcr4PPNfHDIJwz9lZzf5y1QjGTa2I7WN7RIIyozffBBx3luOaALLG-fhUK3gKVBQYtHDVglcb2TbhwpkKY2y0qnk_fYiNPgzxS_iMEthXyTQqdg7YeTedOl6N9dX0AJyi79UUCwfCX2FQNw";
const TEST_RSA_E: &str = "AQAB";

struct TestEs256Key {
    kid: String,
    signing_key: p256::ecdsa::SigningKey,
}

impl TestEs256Key {
    fn generate(kid: &str) -> Self {
        let signing_key = p256::ecdsa::SigningKey::random(&mut rand::thread_rng());
        Self {
            kid: kid.to_string(),
            signing_key,
        }
    }

    fn jwk(&self) -> Value {
        use base64::engine::general_purpose::URL_SAFE_NO_PAD;
        use base64::Engine;

        let verifying_key = self.signing_key.verifying_key();
        let point = verifying_key.to_encoded_point(false);
        let x = URL_SAFE_NO_PAD.encode(point.x().expect("ec x coord"));
        let y = URL_SAFE_NO_PAD.encode(point.y().expect("ec y coord"));
        json!({
            "kty": "EC",
            "crv": "P-256",
            "use": "sig",
            "alg": "ES256",
            "kid": self.kid,
            "x": x,
            "y": y
        })
    }

    fn sign_jwt(&self, include_kid: bool, claims: &Value) -> String {
        use base64::engine::general_purpose::URL_SAFE_NO_PAD;
        use base64::Engine;
        use p256::ecdsa::signature::Signer;

        let header = if include_kid {
            json!({ "alg": "ES256", "typ": "JWT", "kid": self.kid })
        } else {
            json!({ "alg": "ES256", "typ": "JWT" })
        };
        let header_b64 = URL_SAFE_NO_PAD.encode(header.to_string().as_bytes());
        let payload_b64 = URL_SAFE_NO_PAD.encode(claims.to_string().as_bytes());
        let signing_input = format!("{header_b64}.{payload_b64}");
        let sig: p256::ecdsa::Signature = self.signing_key.sign(signing_input.as_bytes());
        let sig_b64 = URL_SAFE_NO_PAD.encode(sig.to_bytes());
        format!("{signing_input}.{sig_b64}")
    }
}

fn test_rsa_jwk(kid: &str) -> Value {
    json!({
        "kty": "RSA",
        "use": "sig",
        "alg": "RS256",
        "kid": kid,
        "n": TEST_RSA_N,
        "e": TEST_RSA_E
    })
}

fn sign_rs256_jwt(kid: Option<&str>, claims: &Value) -> String {
    let mut header = jsonwebtoken::Header::new(jsonwebtoken::Algorithm::RS256);
    header.kid = kid.map(str::to_string);
    let key = jsonwebtoken::EncodingKey::from_rsa_pem(TEST_RSA_PRIVATE_PEM.as_bytes())
        .expect("parse test rsa pem");
    jsonwebtoken::encode(&header, claims, &key).expect("encode rs256 jwt")
}

async fn spawn_mock_http_server(router: axum::Router) -> String {
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0")
        .await
        .expect("bind ephemeral mock server");
    let addr = listener.local_addr().expect("mock local addr");
    tokio::spawn(async move {
        let _ = axum::serve(listener, router).await;
    });
    format!("http://127.0.0.1:{}", addr.port())
}

#[tokio::test]
async fn jwks_es256_rs256_validation_alg_rejection_kid_rotation_and_503() {
    use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering};
    use std::sync::{Arc, Mutex};
    use std::time::Duration as StdDuration;

    use axum::http::header;
    use axum::routing::get;
    use base64::engine::general_purpose::URL_SAFE_NO_PAD;
    use base64::Engine;
    use salawat_backend::auth::{
        GoogleIdTokenVerifier, JwksCache, JwksVerifier, TokenVerifier,
    };
    use salawat_backend::error::AppError;

    let es_key1 = TestEs256Key::generate("es-key-1");
    let es_key2 = TestEs256Key::generate("es-key-2");
    let rsa_jwk = test_rsa_jwk("rsa-key-1");

    let jwks_keys = Arc::new(Mutex::new(vec![es_key1.jwk(), rsa_jwk.clone()]));
    let fail_jwks = Arc::new(AtomicBool::new(false));
    let fetch_count = Arc::new(AtomicUsize::new(0));

    let mock_router = axum::Router::new().route(
        "/.well-known/jwks.json",
        get({
            let jwks_keys = jwks_keys.clone();
            let fail_jwks = fail_jwks.clone();
            let fetch_count = fetch_count.clone();
            move || {
                let jwks_keys = jwks_keys.clone();
                let fail_jwks = fail_jwks.clone();
                let fetch_count = fetch_count.clone();
                async move {
                    fetch_count.fetch_add(1, Ordering::SeqCst);
                    if fail_jwks.load(Ordering::SeqCst) {
                        return (
                            StatusCode::INTERNAL_SERVER_ERROR,
                            [(header::CACHE_CONTROL, "no-store")],
                            axum::Json(json!({ "error": "upstream down" })),
                        );
                    }
                    let keys = jwks_keys.lock().unwrap().clone();
                    (
                        StatusCode::OK,
                        [(header::CACHE_CONTROL, "public, max-age=300")],
                        axum::Json(json!({ "keys": keys })),
                    )
                }
            }
        }),
    );

    let mock_base = spawn_mock_http_server(mock_router).await;
    let jwks_url = format!("{mock_base}/.well-known/jwks.json");
    let issuer = "https://auth.example.com";
    let exp = (Utc::now() + Duration::minutes(10)).timestamp();

    let verifier = JwksVerifier::new(
        reqwest::Client::new(),
        jwks_url.clone(),
        issuer.to_string(),
        vec!["salawat-web".to_string(), "salawat-android".to_string()],
        StdDuration::from_secs(300),
    )
    .with_unknown_kid_cooldown(StdDuration::from_millis(80));

    // 1. Valid ES256 JWT with kid & custom + standard claims
    let es_token = es_key1.sign_jwt(
        true,
        &json!({
            "sub": "ext-es-1",
            "iss": issuer,
            "aud": "salawat-web",
            "exp": exp,
            "email": "fatima@example.com",
            "email_verified": true,
            "display_name": "Fatima",
            "avatar_url": "https://auth.example.com/avatars/fatima.png",
            "google_sub": "g-sub-fatima",
            "github_id": 424242,
            "role": "admin",
            "is_owner": true
        }),
    );
    let identity = verifier.verify_bearer(&es_token).await.expect("es256 valid");
    assert_eq!(identity.subject, "ext-es-1");
    assert_eq!(identity.email.as_deref(), Some("fatima@example.com"));
    assert!(identity.email_verified);
    assert_eq!(identity.display_name.as_deref(), Some("Fatima"));
    assert_eq!(
        identity.avatar_url.as_deref(),
        Some("https://auth.example.com/avatars/fatima.png")
    );
    assert_eq!(identity.google_sub.as_deref(), Some("g-sub-fatima"));
    assert_eq!(identity.github_id.as_deref(), Some("424242"));
    assert_eq!(identity.role.as_deref(), Some("admin"));
    assert_eq!(identity.is_owner, Some(true));
    assert_eq!(fetch_count.load(Ordering::SeqCst), 1);

    // 2. ES256 JWT omitting `kid` falls back to single matching EC sig key (cached, 0 new fetches)
    let es_no_kid = es_key1.sign_jwt(
        false,
        &json!({
            "sub": "ext-es-nokid",
            "iss": issuer,
            "aud": "salawat-android",
            "exp": exp,
            "name": "No Kid User",
            "picture": "https://auth.example.com/pic.png"
        }),
    );
    let no_kid_id = verifier.verify_bearer(&es_no_kid).await.expect("single-key fallback");
    assert_eq!(no_kid_id.subject, "ext-es-nokid");
    assert_eq!(no_kid_id.display_name.as_deref(), Some("No Kid User"));
    assert_eq!(
        no_kid_id.avatar_url.as_deref(),
        Some("https://auth.example.com/pic.png")
    );
    assert_eq!(fetch_count.load(Ordering::SeqCst), 1);

    // 3. Valid RS256 JWT (served from same cached JWKS)
    let rsa_token = sign_rs256_jwt(
        Some("rsa-key-1"),
        &json!({
            "sub": "ext-rsa-1",
            "iss": issuer,
            "aud": "salawat-web",
            "exp": exp,
            "email": "hassan@example.com",
            "email_verified": true,
            "name": "Hassan"
        }),
    );
    let rsa_id = verifier.verify_bearer(&rsa_token).await.expect("rs256 valid");
    assert_eq!(rsa_id.subject, "ext-rsa-1");
    assert_eq!(rsa_id.display_name.as_deref(), Some("Hassan"));
    assert_eq!(fetch_count.load(Ordering::SeqCst), 1);

    // 4. GoogleIdTokenVerifier verifies RS256 Google ID token against mock JWKS
    let google_id_token = sign_rs256_jwt(
        Some("rsa-key-1"),
        &json!({
            "sub": "google-sub-9001",
            "iss": "https://accounts.google.com",
            "aud": "test-google-client.apps.googleusercontent.com",
            "exp": exp,
            "email": "legacy@example.com",
            "name": "Legacy Google User"
        }),
    );
    let google_verifier = GoogleIdTokenVerifier::with_jwks_url(
        reqwest::Client::new(),
        JwksCache::new(),
        "test-google-client.apps.googleusercontent.com".to_string(),
        jwks_url.clone(),
    );
    let g_claims = google_verifier
        .verify(&google_id_token)
        .await
        .expect("google rs256 valid");
    assert_eq!(g_claims.sub, "google-sub-9001");
    assert_eq!(g_claims.name.as_deref(), Some("Legacy Google User"));

    // 5. Issuer mismatch -> 401
    let bad_iss = es_key1.sign_jwt(
        true,
        &json!({
            "sub": "u1",
            "iss": "https://auth.example.com/",
            "aud": "salawat-web",
            "exp": exp
        }),
    );
    assert!(matches!(
        verifier.verify_bearer(&bad_iss).await,
        Err(AppError::Unauthorized(_))
    ));

    // 6. Audience mismatch -> 401
    let bad_aud = es_key1.sign_jwt(
        true,
        &json!({
            "sub": "u1",
            "iss": issuer,
            "aud": "wrong-client",
            "exp": exp
        }),
    );
    assert!(matches!(
        verifier.verify_bearer(&bad_aud).await,
        Err(AppError::Unauthorized(_))
    ));

    // 7. Expired JWT -> 401
    let expired = es_key1.sign_jwt(
        true,
        &json!({
            "sub": "u1",
            "iss": issuer,
            "aud": "salawat-web",
            "exp": (Utc::now() - Duration::minutes(5)).timestamp()
        }),
    );
    assert!(matches!(
        verifier.verify_bearer(&expired).await,
        Err(AppError::Unauthorized(_))
    ));

    // 8. Strict alg allowlist rejects alg=none and alg=HS256 -> 401
    let none_header = URL_SAFE_NO_PAD.encode(br#"{"alg":"none","typ":"JWT"}"#);
    let payload = URL_SAFE_NO_PAD.encode(
        json!({"sub":"u1","iss":issuer,"aud":"salawat-web","exp":exp})
            .to_string()
            .as_bytes(),
    );
    let none_jwt = format!("{none_header}.{payload}.sig");
    assert!(matches!(
        verifier.verify_bearer(&none_jwt).await,
        Err(AppError::Unauthorized(_))
    ));

    let hs256_jwt = jsonwebtoken::encode(
        &jsonwebtoken::Header::new(jsonwebtoken::Algorithm::HS256),
        &json!({"sub":"u1","iss":issuer,"aud":"salawat-web","exp":exp}),
        &jsonwebtoken::EncodingKey::from_secret(b"super-secret"),
    )
    .unwrap();
    assert!(matches!(
        verifier.verify_bearer(&hs256_jwt).await,
        Err(AppError::Unauthorized(_))
    ));

    // 9. Unknown kid cooldown prevents DoS refresh amplification, then rotates after cooldown
    let count_before = fetch_count.load(Ordering::SeqCst);
    {
        let mut keys = jwks_keys.lock().unwrap();
        keys.push(es_key2.jwk());
    }
    let rotated_token = es_key2.sign_jwt(
        true,
        &json!({
            "sub": "ext-rotated",
            "iss": issuer,
            "aud": "salawat-web",
            "exp": exp
        }),
    );
    // Immediately within 80ms cooldown: rejected WITHOUT hitting upstream JWKS
    assert!(matches!(
        verifier.verify_bearer(&rotated_token).await,
        Err(AppError::Unauthorized(_))
    ));
    assert_eq!(fetch_count.load(Ordering::SeqCst), count_before);

    // Wait past cooldown -> refreshes JWKS once and verifies with es-key-2
    tokio::time::sleep(StdDuration::from_millis(100)).await;
    let rotated_id = verifier
        .verify_bearer(&rotated_token)
        .await
        .expect("rotated key succeeds after cooldown");
    assert_eq!(rotated_id.subject, "ext-rotated");
    assert_eq!(fetch_count.load(Ordering::SeqCst), count_before + 1);

    // 10. Upstream JWKS HTTP 500 -> 503 ServiceUnavailable
    fail_jwks.store(true, Ordering::SeqCst);
    let fresh_verifier = JwksVerifier::new(
        reqwest::Client::new(),
        jwks_url,
        issuer.to_string(),
        vec![],
        StdDuration::from_secs(300),
    );
    assert!(matches!(
        fresh_verifier.verify_bearer(&es_token).await,
        Err(AppError::ServiceUnavailable(_))
    ));

    // 11. Unreachable JWKS endpoint -> 503 ServiceUnavailable
    let dead_verifier = JwksVerifier::new(
        reqwest::Client::new(),
        "http://127.0.0.1:1/.well-known/jwks.json".to_string(),
        issuer.to_string(),
        vec![],
        StdDuration::from_secs(300),
    );
    assert!(matches!(
        dead_verifier.verify_bearer(&es_token).await,
        Err(AppError::ServiceUnavailable(_))
    ));
}

#[tokio::test]
async fn introspect_verifier_bearer_opaque_cookie_and_error_handling() {
    use std::sync::atomic::{AtomicUsize, Ordering};
    use std::sync::{Arc, Mutex};

    use axum::routing::get;
    use salawat_backend::config::{AuthModeSetting, AuthVerifyModeSetting};

    #[derive(Clone)]
    struct MockBehavior {
        status: StatusCode,
        body: Value,
    }

    let behavior = Arc::new(Mutex::new(MockBehavior {
        status: StatusCode::OK,
        body: json!({
            "authenticated": true,
            "user": {
                "id": "introspect-u1",
                "email": "maryam@example.com",
                "email_verified": true,
                "display_name": "Maryam",
                "avatar_url": "https://auth.example.com/maryam.png",
                "role": "admin",
                "is_owner": true,
                "providers": {
                    "google": { "sub": "g-sub-maryam" },
                    "github": { "id": 1234567 }
                }
            }
        }),
    }));
    let last_auth = Arc::new(Mutex::new(None::<String>));
    let last_cookie = Arc::new(Mutex::new(None::<String>));
    let hits = Arc::new(AtomicUsize::new(0));

    let mock_router = axum::Router::new().route(
        "/internal/verify",
        get({
            let behavior = behavior.clone();
            let last_auth = last_auth.clone();
            let last_cookie = last_cookie.clone();
            let hits = hits.clone();
            move |headers: HeaderMap| {
                let behavior = behavior.clone();
                let last_auth = last_auth.clone();
                let last_cookie = last_cookie.clone();
                let hits = hits.clone();
                async move {
                    hits.fetch_add(1, Ordering::SeqCst);
                    *last_auth.lock().unwrap() = headers
                        .get("authorization")
                        .and_then(|v| v.to_str().ok())
                        .map(str::to_string);
                    *last_cookie.lock().unwrap() = headers
                        .get("cookie")
                        .and_then(|v| v.to_str().ok())
                        .map(str::to_string);
                    let b = behavior.lock().unwrap().clone();
                    (b.status, axum::Json(b.body))
                }
            }
        }),
    );

    let mock_base = spawn_mock_http_server(mock_router).await;
    let mut cfg = base_config();
    cfg.auth.mode = AuthModeSetting::Oidc;
    cfg.auth.verify_mode = AuthVerifyModeSetting::Introspect;
    cfg.auth.verify_url = Some(format!("{mock_base}/internal/verify"));
    cfg.auth.verify_cookie_name = Some("auth_session".to_string());

    let (_state, app) = test_app_with_config(cfg);

    // 1. Opaque non-JWT bearer token (not in local sessions) forwards to /internal/verify -> 200
    let (status, me) = send_json(
        &app,
        Method::GET,
        "/api/me",
        Some("opaque-external-session-token-xyz"),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(me["id"], "introspect-u1");
    assert_eq!(me["email"], "maryam@example.com");
    assert_eq!(me["display_name"], "Maryam");
    assert_eq!(me["role"], "admin");
    assert_eq!(me["is_owner"], true);
    assert_eq!(
        last_auth.lock().unwrap().as_deref(),
        Some("Bearer opaque-external-session-token-xyz")
    );

    // 2. Cookie forwarding when Authorization header is absent and configured cookie is present
    let (status, _, bytes) = send_request(
        &app,
        Method::GET,
        "/api/me",
        &[("Cookie", "theme=light; auth_session=cookie-val-999")],
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    let cookie_me: Value = serde_json::from_slice(&bytes).unwrap();
    assert_eq!(cookie_me["id"], "introspect-u1");
    assert_eq!(
        last_cookie.lock().unwrap().as_deref(),
        Some("theme=light; auth_session=cookie-val-999")
    );

    // 3. Request with unrelated cookie does NOT hit upstream verify endpoint -> 401
    let hits_before = hits.load(Ordering::SeqCst);
    let (status, _, _) = send_request(
        &app,
        Method::GET,
        "/api/me",
        &[("Cookie", "other_cookie=abc")],
        None,
    )
    .await;
    assert_eq!(status, StatusCode::UNAUTHORIZED);
    assert_eq!(hits.load(Ordering::SeqCst), hits_before);

    // 4. Upstream 401 -> 401 Unauthorized
    *behavior.lock().unwrap() = MockBehavior {
        status: StatusCode::UNAUTHORIZED,
        body: json!({ "authenticated": false }),
    };
    let (status, _) = send_json(&app, Method::GET, "/api/me", Some("bad.jwt.token"), None).await;
    assert_eq!(status, StatusCode::UNAUTHORIZED);

    // 5. Upstream 403 -> 401 Unauthorized
    *behavior.lock().unwrap() = MockBehavior {
        status: StatusCode::FORBIDDEN,
        body: json!({ "error": "forbidden" }),
    };
    let (status, _) = send_json(&app, Method::GET, "/api/me", Some("bad.jwt.token"), None).await;
    assert_eq!(status, StatusCode::UNAUTHORIZED);

    // 6. Upstream 200 with authenticated: false -> 401 Unauthorized
    *behavior.lock().unwrap() = MockBehavior {
        status: StatusCode::OK,
        body: json!({ "authenticated": false, "user": null }),
    };
    let (status, _) = send_json(&app, Method::GET, "/api/me", Some("bad.jwt.token"), None).await;
    assert_eq!(status, StatusCode::UNAUTHORIZED);

    // 7. Upstream 500 -> 503 Service Unavailable (so clients do not log users out)
    *behavior.lock().unwrap() = MockBehavior {
        status: StatusCode::INTERNAL_SERVER_ERROR,
        body: json!({ "error": "db down" }),
    };
    let (status, _) = send_json(&app, Method::GET, "/api/me", Some("some.jwt.token"), None).await;
    assert_eq!(status, StatusCode::SERVICE_UNAVAILABLE);

    // 8. Upstream network unreachable -> 503 Service Unavailable
    let mut dead_cfg = base_config();
    dead_cfg.auth.mode = AuthModeSetting::Oidc;
    dead_cfg.auth.verify_mode = AuthVerifyModeSetting::Introspect;
    dead_cfg.auth.verify_url = Some("http://127.0.0.1:1/internal/verify".to_string());
    let (_dead_state, dead_app) = test_app_with_config(dead_cfg);
    let (status, _) = send_json(&dead_app, Method::GET, "/api/me", Some("some.jwt.token"), None).await;
    assert_eq!(status, StatusCode::SERVICE_UNAVAILABLE);
}

#[tokio::test]
async fn external_auth_zero_data_loss_migration_coexistence_and_conflict() {
    use axum::routing::get;
    use salawat_backend::config::{AuthModeSetting, AuthVerifyModeSetting};

    // 1. Create a pre-migration legacy SQLite DB WITHOUT `auth_user_id` column
    let tmp_dir = std::env::temp_dir().join(format!("salawat-auth-mig-{}", Uuid::new_v4()));
    std::fs::create_dir_all(&tmp_dir).unwrap();
    let db_path = tmp_dir.join("legacy.db").to_string_lossy().to_string();

    {
        let conn = Connection::open(&db_path).unwrap();
        conn.execute_batch(
            "
            PRAGMA foreign_keys = ON;
            CREATE TABLE users (
                id TEXT PRIMARY KEY,
                google_sub TEXT UNIQUE NOT NULL,
                email TEXT,
                display_name TEXT NOT NULL,
                avatar_url TEXT,
                reminder_enabled INTEGER NOT NULL DEFAULT 0,
                reminder_minutes_before_end INTEGER NOT NULL DEFAULT 15,
                latitude REAL,
                longitude REAL,
                timezone TEXT,
                calculation_method TEXT,
                madhab TEXT,
                created_at TEXT NOT NULL
            );
            CREATE TABLE sessions (
                token TEXT PRIMARY KEY,
                user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                created_at TEXT NOT NULL,
                expires_at TEXT NOT NULL
            );
            CREATE TABLE groups (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                created_by TEXT NOT NULL REFERENCES users(id),
                latitude REAL NOT NULL,
                longitude REAL NOT NULL,
                timezone TEXT NOT NULL,
                calculation_method TEXT NOT NULL,
                madhab TEXT NOT NULL,
                scoring_config_json TEXT NOT NULL,
                created_at TEXT NOT NULL
            );
            CREATE TABLE group_members (
                group_id TEXT NOT NULL REFERENCES groups(id) ON DELETE CASCADE,
                user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                role TEXT NOT NULL CHECK(role IN ('admin', 'member')),
                joined_at TEXT NOT NULL,
                latitude REAL,
                longitude REAL,
                timezone TEXT,
                calculation_method TEXT,
                madhab TEXT,
                PRIMARY KEY (group_id, user_id)
            );
            CREATE TABLE prayer_logs (
                id TEXT PRIMARY KEY,
                user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                prayer_date TEXT NOT NULL,
                prayer TEXT NOT NULL CHECK(prayer IN ('fajr', 'dhuhr', 'asr', 'maghrib', 'isha')),
                prayed_at TEXT NOT NULL,
                logged_at TEXT NOT NULL,
                window_start TEXT NOT NULL,
                window_end TEXT NOT NULL,
                is_late INTEGER NOT NULL DEFAULT 0,
                UNIQUE (user_id, prayer_date, prayer)
            );
            ",
        )
        .unwrap();

        let dicebear = "https://api.dicebear.com/9.x/adventurer/png?seed=LegacyAhmad";
        let scoring_json = serde_json::to_string(&salawat_backend::models::GroupScoringConfig::default()).unwrap();
        let future_exp = (Utc::now() + Duration::days(30)).to_rfc3339();

        // Existing Google user with custom DiceBear avatar, location, group, and prayer log
        conn.execute(
            "INSERT INTO users (id, google_sub, email, display_name, avatar_url, latitude, longitude, timezone, calculation_method, madhab, created_at)
             VALUES ('legacy-ahmad-id', 'google-sub-ahmad', 'ahmad@example.com', 'Ahmad Custom', ?1, 31.95, 35.945, 'Asia/Amman', 'jordan_awqaf', 'shafi', '2025-06-01T00:00:00Z')",
            rusqlite::params![dicebear],
        )
        .unwrap();
        // Existing legacy 64-char hex session token for Ahmad
        conn.execute(
            "INSERT INTO sessions (token, user_id, created_at, expires_at)
             VALUES ('0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef', 'legacy-ahmad-id', '2026-01-01T00:00:00Z', ?1)",
            rusqlite::params![future_exp],
        )
        .unwrap();
        // Pathological 3-segment string in sessions table -> MUST NEVER be accepted via sessions fallback
        conn.execute(
            "INSERT INTO sessions (token, user_id, created_at, expires_at)
             VALUES ('fake.jwt.in_sessions', 'legacy-ahmad-id', '2026-01-01T00:00:00Z', ?1)",
            rusqlite::params![future_exp],
        )
        .unwrap();
        conn.execute(
            "INSERT INTO groups (id, name, created_by, latitude, longitude, timezone, calculation_method, madhab, scoring_config_json, created_at)
             VALUES ('g-family', 'Family Circle', 'legacy-ahmad-id', 31.95, 35.945, 'Asia/Amman', 'jordan_awqaf', 'shafi', ?1, '2025-06-01T00:00:00Z')",
            rusqlite::params![scoring_json],
        )
        .unwrap();
        conn.execute(
            "INSERT INTO group_members (group_id, user_id, role, joined_at)
             VALUES ('g-family', 'legacy-ahmad-id', 'admin', '2025-06-01T00:00:00Z')",
            [],
        )
        .unwrap();
        conn.execute(
            "INSERT INTO prayer_logs (id, user_id, prayer_date, prayer, prayed_at, logged_at, window_start, window_end, is_late)
             VALUES ('log-1', 'legacy-ahmad-id', '2026-11-15', 'fajr', '2026-11-15T04:15:00Z', '2026-11-15T04:15:00Z', '2026-11-15T04:00:00Z', '2026-11-15T05:30:00Z', 0)",
            [],
        )
        .unwrap();
        // Existing user for email-only linking test (plus an older dev: row with same email)
        conn.execute(
            "INSERT INTO users (id, google_sub, email, display_name, avatar_url, created_at)
             VALUES ('dev-layla-id', 'dev:layla@example.com', 'layla@example.com', 'Dev Layla', NULL, '2025-01-01T00:00:00Z')",
            [],
        )
        .unwrap();
        conn.execute(
            "INSERT INTO users (id, google_sub, email, display_name, avatar_url, created_at)
             VALUES ('real-layla-id', 'google-sub-layla', 'Layla@Example.COM', 'Layla Custom', 'https://api.dicebear.com/9.x/adventurer/png?seed=Layla', '2025-06-01T00:00:00Z')",
            [],
        )
        .unwrap();
    }

    // 2. Open DB via Db::open (runs non-destructive migration) + wire ES256 JWKS server
    let es_key = TestEs256Key::generate("es-main");
    let jwk = es_key.jwk();
    let jwks_router = axum::Router::new().route(
        "/.well-known/jwks.json",
        get(move || {
            let jwk = jwk.clone();
            async move { axum::Json(json!({ "keys": [jwk] })) }
        }),
    );
    let jwks_base = spawn_mock_http_server(jwks_router).await;

    let mut cfg = base_config();
    cfg.db_path = db_path.clone();
    cfg.auth.mode = AuthModeSetting::Oidc;
    cfg.auth.verify_mode = AuthVerifyModeSetting::Jwks;
    cfg.auth.issuer = Some("https://auth.example.com".to_string());
    cfg.auth.internal_url = Some(jwks_base);
    cfg.auth.audiences = vec!["salawat-web".to_string()];

    let db = Db::open(&db_path).expect("migrate legacy db");
    let state = build_app_state(db, cfg);
    let app = build_router(state.clone());

    // Confirm indexes were created cleanly
    state
        .db
        .with_conn(|conn| {
            let mut stmt = conn.prepare("PRAGMA index_list(users)")?;
            let names: Vec<String> = stmt
                .query_map([], |r| r.get::<_, String>(1))?
                .collect::<Result<Vec<_>, _>>()?;
            assert!(names.iter().any(|n| n == "idx_users_auth_user_id"));
            assert!(names.iter().any(|n| n == "idx_users_email_lower"));
            Ok(())
        })
        .unwrap();

    let exp = (Utc::now() + Duration::minutes(15)).timestamp();

    // 3. Legacy 64-char hex session token STILL works and omits role/is_owner
    let legacy_hex = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    let (status, legacy_me) = send_json(&app, Method::GET, "/api/me", Some(legacy_hex), None).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(legacy_me["id"], "legacy-ahmad-id");
    assert!(legacy_me.get("role").is_none());
    assert!(legacy_me.get("is_owner").is_none());

    // 4. 3-segment JWT string stored in `sessions` is NEVER accepted via sessions fallback
    let (status, _) =
        send_json(&app, Method::GET, "/api/me", Some("fake.jwt.in_sessions"), None).await;
    assert_eq!(status, StatusCode::UNAUTHORIZED);

    // 5. Existing Google user logs in with ES256 JWT -> zero data loss, preserves custom profile
    let ahmad_jwt = es_key.sign_jwt(
        true,
        &json!({
            "sub": "ext-ahmad-99",
            "iss": "https://auth.example.com",
            "aud": "salawat-web",
            "exp": exp,
            "email": "ahmad@example.com",
            "email_verified": true,
            "display_name": "Upstream Ahmad Should Not Overwrite",
            "avatar_url": "https://auth.example.com/should-not-overwrite.png",
            "google_sub": "google-sub-ahmad",
            "role": "admin",
            "is_owner": true
        }),
    );
    let (status, jwt_me) = send_json(&app, Method::GET, "/api/me", Some(&ahmad_jwt), None).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(jwt_me["id"], "legacy-ahmad-id");
    assert_eq!(jwt_me["display_name"], "Ahmad Custom");
    assert_eq!(
        jwt_me["avatar_url"],
        "https://api.dicebear.com/9.x/adventurer/png?seed=LegacyAhmad"
    );
    assert_eq!(jwt_me["location"]["timezone"], "Asia/Amman");
    assert_eq!(jwt_me["role"], "admin");
    assert_eq!(jwt_me["is_owner"], true);

    // Groups and prayer logs are 100% preserved under the migrated user
    let (status, groups) =
        send_json(&app, Method::GET, "/api/groups", Some(&ahmad_jwt), None).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(groups.as_array().unwrap().len(), 1);
    assert_eq!(groups[0]["id"], "g-family");

    let (status, logs) = send_json(
        &app,
        Method::GET,
        "/api/me/logs?month=2026-11",
        Some(&ahmad_jwt),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(logs.as_array().unwrap().len(), 1);
    assert_eq!(logs[0]["id"], "log-1");

    // PATCH /api/me works with JWT and preserves role/is_owner
    let (status, patched) = send_json(
        &app,
        Method::PATCH,
        "/api/me",
        Some(&ahmad_jwt),
        Some(json!({ "display_name": "Ahmad Updated" })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(patched["display_name"], "Ahmad Updated");
    assert_eq!(patched["role"], "admin");
    assert_eq!(patched["is_owner"], true);

    // Subsequent Step 1 call keeps Ahmad Updated
    let (status, again_me) = send_json(&app, Method::GET, "/api/me", Some(&ahmad_jwt), None).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(again_me["display_name"], "Ahmad Updated");

    // POST /api/auth/logout with JWT succeeds cleanly
    let (status, logout_resp) =
        send_json(&app, Method::POST, "/api/auth/logout", Some(&ahmad_jwt), None).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(logout_resp["ok"], true);

    // 6. Conflicting google_sub from a different external subject -> 409 Conflict
    let hijacker_jwt = es_key.sign_jwt(
        true,
        &json!({
            "sub": "ext-hijacker-77",
            "iss": "https://auth.example.com",
            "aud": "salawat-web",
            "exp": exp,
            "google_sub": "google-sub-ahmad"
        }),
    );
    let (status, _) = send_json(&app, Method::GET, "/api/me", Some(&hijacker_jwt), None).await;
    assert_eq!(status, StatusCode::CONFLICT);

    // 7. Unverified email does NOT link to existing Layla row
    let unverified_layla_jwt = es_key.sign_jwt(
        true,
        &json!({
            "sub": "ext-unverified-layla",
            "iss": "https://auth.example.com",
            "aud": "salawat-web",
            "exp": exp,
            "email": "layla@example.com",
            "email_verified": false,
            "display_name": "Unverified Layla"
        }),
    );
    let (status, unv_me) = send_json(
        &app,
        Method::GET,
        "/api/me",
        Some(&unverified_layla_jwt),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(unv_me["id"], "ext-unverified-layla");

    // 8. Verified email links to real non-dev Layla row and preserves display_name & DiceBear avatar
    let verified_layla_jwt = es_key.sign_jwt(
        true,
        &json!({
            "sub": "ext-verified-layla",
            "iss": "https://auth.example.com",
            "aud": "salawat-web",
            "exp": exp,
            "email": "layla@example.com",
            "email_verified": true,
            "display_name": "Should Not Overwrite",
            "avatar_url": "https://auth.example.com/nope.png"
        }),
    );
    let (status, ver_me) = send_json(
        &app,
        Method::GET,
        "/api/me",
        Some(&verified_layla_jwt),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(ver_me["id"], "real-layla-id");
    assert_eq!(ver_me["display_name"], "Layla Custom");
    assert_eq!(
        ver_me["avatar_url"],
        "https://api.dicebear.com/9.x/adventurer/png?seed=Layla"
    );

    // 9. Brand-new non-Google user gets synthetic `auth:<subject>` google_sub
    let fresh_jwt = es_key.sign_jwt(
        true,
        &json!({
            "sub": "ext-brand-new-42",
            "iss": "https://auth.example.com",
            "aud": "salawat-web",
            "exp": exp,
            "email": "bilal.new@example.com",
            "email_verified": true,
            "display_name": "Bilal New",
            "avatar_url": "https://auth.example.com/bilal.png"
        }),
    );
    let (status, fresh_me) =
        send_json(&app, Method::GET, "/api/me", Some(&fresh_jwt), None).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(fresh_me["id"], "ext-brand-new-42");
    assert_eq!(fresh_me["display_name"], "Bilal New");
    assert_eq!(fresh_me["avatar_url"], "https://auth.example.com/bilal.png");

    let stored_gsub: String = state
        .db
        .with_conn(|conn| {
            Ok(conn.query_row(
                "SELECT google_sub FROM users WHERE id = 'ext-brand-new-42'",
                [],
                |r| r.get(0),
            )?)
        })
        .unwrap();
    assert_eq!(stored_gsub, "auth:ext-brand-new-42");

    // 10. Legacy POST /api/auth/google remains wired (501 when GOOGLE_CLIENT_ID unset, 400 when empty)
    let (status, _) = send_json(
        &app,
        Method::POST,
        "/api/auth/google",
        None,
        Some(json!({ "id_token": "" })),
    )
    .await;
    assert_eq!(status, StatusCode::BAD_REQUEST);

    let (status, _) = send_json(
        &app,
        Method::POST,
        "/api/auth/google",
        None,
        Some(json!({ "id_token": "dummy.jwt.token" })),
    )
    .await;
    assert_eq!(status, StatusCode::NOT_IMPLEMENTED);

    let _ = std::fs::remove_dir_all(&tmp_dir);
}

#[tokio::test]
async fn public_config_builtin_and_oidc_modes_never_expose_internal_urls() {
    use salawat_backend::config::{AuthModeSetting, AuthRequestFormat, AuthVerifyModeSetting};

    // 1. Built-in mode
    let mut builtin_cfg = base_config();
    builtin_cfg.google_client_id = Some("builtin-gclient.apps.googleusercontent.com".to_string());
    builtin_cfg.allow_dev_auth = false;
    let (_, builtin_app) = test_app_with_config(builtin_cfg);

    let (status, body) = send_json(&builtin_app, Method::GET, "/api/config", None, None).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(body["google_auth_enabled"], true);
    assert_eq!(
        body["google_client_id"],
        "builtin-gclient.apps.googleusercontent.com"
    );
    assert_eq!(body["dev_auth_enabled"], false);
    assert!(body.get("auth_base_url").is_none());
    assert!(body.get("auth_client_id").is_none());
    assert_eq!(body["auth"]["mode"], "builtin");
    assert_eq!(body["auth"]["provider_name"], "Account");
    assert!(body["auth"]["issuer"].is_null());
    assert_eq!(
        body["auth"]["google_client_id"],
        "builtin-gclient.apps.googleusercontent.com"
    );
    assert!(body["auth"]["clients"]["web"].is_null());
    assert!(body["auth"]["clients"]["android"].is_null());
    assert!(body["auth"]["endpoints"]["authorize_url"].is_null());
    assert!(body["auth"]["endpoints"]["token_url"].is_null());
    assert!(body["auth"]["endpoints"]["refresh_url"].is_null());
    assert_eq!(body["auth"]["features"]["pkce_web"], false);
    assert_eq!(body["auth"]["features"]["pkce_android"], false);
    assert_eq!(body["auth"]["features"]["builtin_google"], true);
    assert_eq!(body["auth"]["features"]["dev_auth"], false);

    // 2. OIDC mode with backend-only internal URLs configured
    let mut oidc_cfg = base_config();
    oidc_cfg.google_client_id = Some("legacy-gclient.apps.googleusercontent.com".to_string());
    oidc_cfg.allow_dev_auth = false;
    oidc_cfg.auth.mode = AuthModeSetting::Oidc;
    oidc_cfg.auth.verify_mode = AuthVerifyModeSetting::Jwks;
    oidc_cfg.auth.provider_name = "Single Sign-On".to_string();
    oidc_cfg.auth.issuer = Some("https://auth.example.com".to_string());
    oidc_cfg.auth.internal_url = Some("http://secret-auth-internal:8080".to_string());
    oidc_cfg.auth.verify_url = Some("http://secret-auth-internal:8080/internal/verify".to_string());
    oidc_cfg.auth.verify_cookie_name = Some("secret_cookie_name".to_string());
    oidc_cfg.auth.web_client_id = Some("salawat-web".to_string());
    oidc_cfg.auth.android_client_id = Some("salawat-android".to_string());
    oidc_cfg.auth.token_format = AuthRequestFormat::Form;
    oidc_cfg.auth.refresh_url = Some("https://auth.example.com/api/auth/refresh".to_string());
    oidc_cfg.auth.logout_url = Some("https://auth.example.com/api/auth/logout".to_string());
    oidc_cfg.auth.handoff_url = Some("https://auth.example.com/api/handoff".to_string());
    oidc_cfg.auth.session_check_url = Some("https://auth.example.com/api/session".to_string());
    oidc_cfg.auth.session_token_url = Some("https://auth.example.com/api/session/token".to_string());
    oidc_cfg.auth.native_google_url = Some("https://auth.example.com/api/auth/google".to_string());
    oidc_cfg.auth.native_login_url = Some("https://auth.example.com/api/auth/login".to_string());
    oidc_cfg.auth.native_register_url = Some("https://auth.example.com/api/auth/register".to_string());

    let (_, oidc_app) = test_app_with_config(oidc_cfg);
    let (status, _, raw_bytes) = send_request(&oidc_app, Method::GET, "/api/config", &[], None).await;
    assert_eq!(status, StatusCode::OK);

    let raw_text = String::from_utf8(raw_bytes).unwrap();
    assert!(!raw_text.contains("secret-auth-internal"));
    assert!(!raw_text.contains("/internal/verify"));
    assert!(!raw_text.contains("secret_cookie_name"));
    assert!(!raw_text.contains("jwks.json"));

    let cfg_json: Value = serde_json::from_str(&raw_text).unwrap();
    assert_eq!(cfg_json["auth_base_url"], "https://auth.example.com");
    assert_eq!(cfg_json["auth_client_id"], "salawat-web");
    assert_eq!(cfg_json["auth"]["mode"], "oidc");
    assert_eq!(cfg_json["auth"]["provider_name"], "Single Sign-On");
    assert_eq!(cfg_json["auth"]["issuer"], "https://auth.example.com");
    assert_eq!(cfg_json["auth"]["clients"]["web"], "salawat-web");
    assert_eq!(cfg_json["auth"]["clients"]["android"], "salawat-android");
    assert_eq!(
        cfg_json["auth"]["endpoints"]["authorize_url"],
        "https://auth.example.com/oauth/authorize"
    );
    assert_eq!(
        cfg_json["auth"]["endpoints"]["token_url"],
        "https://auth.example.com/oauth/token"
    );
    assert_eq!(
        cfg_json["auth"]["endpoints"]["refresh_url"],
        "https://auth.example.com/api/auth/refresh"
    );
    assert_eq!(
        cfg_json["auth"]["endpoints"]["handoff_url"],
        "https://auth.example.com/api/handoff"
    );
    assert_eq!(cfg_json["auth"]["protocol"]["token_request_format"], "form");
    assert_eq!(cfg_json["auth"]["protocol"]["refresh_request_format"], "json");
    assert_eq!(cfg_json["auth"]["features"]["pkce_web"], true);
    assert_eq!(cfg_json["auth"]["features"]["pkce_android"], true);
    assert_eq!(cfg_json["auth"]["features"]["pwa_handoff"], true);
    assert_eq!(cfg_json["auth"]["features"]["cookie_sso"], true);
    assert_eq!(cfg_json["auth"]["features"]["native_google"], true);
    assert_eq!(cfg_json["auth"]["features"]["native_password"], true);
    assert_eq!(cfg_json["auth"]["features"]["native_register"], true);
    assert_eq!(cfg_json["auth"]["features"]["builtin_google"], true);
    assert_eq!(cfg_json["auth"]["features"]["dev_auth"], false);
}

#[tokio::test]
async fn custom_token_verifier_plugs_in_via_build_app_state_with_verifier() {
    use std::sync::Arc;

    use salawat_backend::auth::{BoxFuture, TokenVerifier, VerifiedIdentity};
    use salawat_backend::build_app_state_with_verifier;
    use salawat_backend::error::AppError;

    struct CustomHeaderVerifier;

    impl TokenVerifier for CustomHeaderVerifier {
        fn verify_bearer<'a>(
            &'a self,
            token: &'a str,
        ) -> BoxFuture<'a, Result<VerifiedIdentity, AppError>> {
            Box::pin(async move {
                if token == "custom.jwt.ok" {
                    Ok(VerifiedIdentity {
                        subject: "custom-sub-1".to_string(),
                        email: Some("custom@example.com".to_string()),
                        email_verified: true,
                        display_name: Some("Custom Verifier User".to_string()),
                        role: Some("owner".to_string()),
                        is_owner: Some(true),
                        ..VerifiedIdentity::default()
                    })
                } else {
                    Err(AppError::Unauthorized("Rejected by custom verifier".to_string()))
                }
            })
        }

        fn verifier_name(&self) -> &'static str {
            "custom-test"
        }
    }

    let db = Db::open(":memory:").unwrap();
    let state = build_app_state_with_verifier(
        db,
        base_config(),
        reqwest::Client::new(),
        Some(Arc::new(CustomHeaderVerifier)),
    );
    let app = build_router(state);

    let (status, me) = send_json(&app, Method::GET, "/api/me", Some("custom.jwt.ok"), None).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(me["id"], "custom-sub-1");
    assert_eq!(me["display_name"], "Custom Verifier User");
    assert_eq!(me["role"], "owner");
    assert_eq!(me["is_owner"], true);

    let (status, _) = send_json(&app, Method::GET, "/api/me", Some("custom.jwt.bad"), None).await;
    assert_eq!(status, StatusCode::UNAUTHORIZED);
}

async fn log_day_prayers(
    app: &axum::Router,
    token: &str,
    date: &str,
    overrides: &[(&str, &str)],
) -> Vec<(String, Value)> {
    let (status, sched) = send_json(
        app,
        Method::GET,
        &format!("/api/me/schedule?date={date}"),
        Some(token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    let prayers = sched["prayers"].as_array().unwrap();
    let mut results = Vec::new();
    for p in prayers {
        let name = p["prayer"].as_str().unwrap();
        let override_mode = overrides
            .iter()
            .find(|(k, _)| *k == name)
            .map(|(_, mode)| *mode);
        if override_mode == Some("skip") {
            continue;
        }
        let prayed_at = match override_mode {
            Some("late_same_day") => {
                let end = DateTime::parse_from_rfc3339(p["window_end"].as_str().unwrap())
                    .unwrap()
                    .with_timezone(&Utc);
                (end + Duration::minutes(10)).to_rfc3339()
            }
            Some(explicit_iso) => explicit_iso.to_string(),
            None => p["window_start"].as_str().unwrap().to_string(),
        };
        let (st, resp) = send_json(
            app,
            Method::POST,
            "/api/me/logs",
            Some(token),
            Some(json!({
                "prayer_date": date,
                "prayer": name,
                "prayed_at": prayed_at
            })),
        )
        .await;
        assert_eq!(st, StatusCode::OK, "failed logging {name} on {date}: {resp}");
        results.push((name.to_string(), resp));
    }
    results
}

#[tokio::test]
async fn streak_api_is_group_agnostic_and_bonus_is_idempotent() {
    let app = test_app();

    let (status, auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "Zaid", "email": "zaid@example.com" })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    let token = auth["token"].as_str().unwrap().to_string();

    // Unconfigured location -> /api/me/streak returns location_configured = false, streak = null
    let (status, unconf_streak) =
        send_json(&app, Method::GET, "/api/me/streak", Some(&token), None).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(unconf_streak["location_configured"], false);
    assert!(unconf_streak["streak"].is_null());

    // Configure Amman location
    let (status, _) = send_json(
        &app,
        Method::PATCH,
        "/api/me/location",
        Some(&token),
        Some(json!({
            "latitude": 31.9500,
            "longitude": 35.9450,
            "timezone": "Asia/Amman",
            "calculation_method": "jordan_awqaf",
            "madhab": "shafi"
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);

    // Personal endpoints must NEVER expose multiplier or bonus fields
    let (status, my_streak) =
        send_json(&app, Method::GET, "/api/me/streak", Some(&token), None).await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(my_streak["location_configured"], true);
    let streak_obj = &my_streak["streak"];
    assert_eq!(streak_obj["week_days"].as_array().unwrap().len(), 7);
    assert_eq!(streak_obj["week_days"][0]["weekday"], "sun");
    assert_eq!(streak_obj["week_days"][6]["weekday"], "sat");
    assert!(streak_obj.get("weekly_multiplier").is_none());
    assert!(streak_obj.get("weekly_multiplier_pct").is_none());
    assert!(streak_obj.get("day_completion_bonus").is_none());
    assert!(streak_obj.get("default_day_completion_bonus").is_none());

    // Create group with default scoring (Fajr 150, others 100, day_completion_bonus 50, start 150%, step 10%)
    let (status, group) = send_json(
        &app,
        Method::POST,
        "/api/groups",
        Some(&token),
        Some(json!({ "name": "Streak Family", "timezone": "Asia/Amman" })),
    )
    .await;
    assert_eq!(status, StatusCode::CREATED);
    let group_id = group["id"].as_str().unwrap().to_string();
    assert_eq!(group["scoring_config"]["day_completion_bonus"], 50);
    assert_eq!(group["scoring_config"]["streak_multiplier_start_pct"], 150);
    assert_eq!(group["scoring_config"]["streak_multiplier_step_pct"], 10);

    // Complete all 5 prayers on Sunday 2025-11-02 (Day 1 -> 1.0x multiplier)
    let logs = log_day_prayers(&app, &token, "2025-11-02", &[]).await;
    assert_eq!(logs[3].1["day_completed"], false);
    assert_eq!(logs[3].1["day_just_completed"], false);
    assert_eq!(logs[4].1["day_completed"], true);
    assert_eq!(logs[4].1["day_just_completed"], true);
    assert_eq!(logs[4].1["day_preserved"], false);
    assert!(logs[4].1.get("points").is_none());
    assert!(logs[4].1.get("group_id").is_none());
    assert!(logs[4].1["streak"].get("weekly_multiplier").is_none());

    // Schedule for 2025-11-02 reports day_completed = true
    let (status, sched) = send_json(
        &app,
        Method::GET,
        "/api/me/schedule?date=2025-11-02",
        Some(&token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(sched["day_completed"], true);
    assert_eq!(sched["day_preserved"], false);
    assert!(sched["streak"].get("weekly_multiplier").is_none());

    // Leaderboard for 2025-11: 150 + 4*100 = 550 prayer pts + 50 day bonus = 600
    let (status, lb) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}/leaderboard?month=2025-11"),
        Some(&token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    let entry = &lb["entries"][0];
    assert_eq!(entry["total_points"], 600);
    assert_eq!(entry["completed_days_count"], 1);
    assert_eq!(entry["day_completion_bonus_points"], 50);

    // Delete Isha -> bonus revoked cleanly
    let isha_id = logs[4].1["id"].as_str().unwrap();
    let (status, del_resp) = send_json(
        &app,
        Method::DELETE,
        &format!("/api/me/logs/{isha_id}"),
        Some(&token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(del_resp["ok"], true);
    assert_eq!(del_resp["day_completed"], false);
    assert_eq!(del_resp["day_preserved"], false);

    let (_, lb_after_del) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}/leaderboard?month=2025-11"),
        Some(&token),
        None,
    )
    .await;
    assert_eq!(lb_after_del["entries"][0]["total_points"], 450);
    assert_eq!(lb_after_del["entries"][0]["completed_days_count"], 0);
    assert_eq!(lb_after_del["entries"][0]["day_completion_bonus_points"], 0);

    // Re-log Isha -> bonus awarded ONCE (idempotent, never doubled)
    let isha_start = logs[4].1["window_start"].as_str().unwrap();
    let (status, relog) = send_json(
        &app,
        Method::POST,
        "/api/me/logs",
        Some(&token),
        Some(json!({
            "prayer_date": "2025-11-02",
            "prayer": "isha",
            "prayed_at": isha_start
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(relog["day_completed"], true);
    assert_eq!(relog["day_just_completed"], true);

    let (_, lb_relogged) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}/leaderboard?month=2025-11"),
        Some(&token),
        None,
    )
    .await;
    assert_eq!(lb_relogged["entries"][0]["total_points"], 600);
    assert_eq!(lb_relogged["entries"][0]["completed_days_count"], 1);
    assert_eq!(lb_relogged["entries"][0]["day_completion_bonus_points"], 50);
}

#[tokio::test]
async fn weekly_multiplier_preserved_day_and_two_consecutive_preserved_break_end_to_end() {
    use chrono::TimeZone;
    use salawat_backend::routes::leaderboard::compute_leaderboard_at;

    let (state, app) = test_app_with_config(base_config());

    let (_, auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "Layla", "email": "layla@example.com" })),
    )
    .await;
    let token = auth["token"].as_str().unwrap().to_string();
    let user_id = auth["user"]["id"].as_str().unwrap().to_string();

    send_json(
        &app,
        Method::PATCH,
        "/api/me/location",
        Some(&token),
        Some(json!({
            "latitude": 31.9500,
            "longitude": 35.9450,
            "timezone": "Asia/Amman",
            "calculation_method": "jordan_awqaf",
            "madhab": "shafi"
        })),
    )
    .await;

    let (_, group) = send_json(
        &app,
        Method::POST,
        "/api/groups",
        Some(&token),
        Some(json!({ "name": "Curve Group", "timezone": "Asia/Amman" })),
    )
    .await;
    let group_id = group["id"].as_str().unwrap().to_string();

    // Sun 2025-11-02: Completed -> 1.0x -> 550 + 50 = 600
    log_day_prayers(&app, &token, "2025-11-02", &[]).await;

    // Mon 2025-11-03: Completed -> week_prior=1 -> 1.5x -> (225 + 4*150) + 50 = 875
    log_day_prayers(&app, &token, "2025-11-03", &[]).await;

    // Tue 2025-11-04: Preserved (Dhuhr late same-day) -> week_prior=2 -> 1.6x on 4 on-time prayers, NO bonus
    // Fajr 150*1.6=240, Dhuhr late=0, Asr/Maghrib/Isha 3*100*1.6=480 -> 720 pts
    let tue_logs = log_day_prayers(&app, &token, "2025-11-04", &[("dhuhr", "late_same_day")]).await;
    assert_eq!(tue_logs[4].1["day_completed"], false);
    assert_eq!(tue_logs[4].1["day_preserved"], true);
    assert_eq!(tue_logs[4].1["day_just_preserved"], true);

    // Wed 2025-11-05: Completed -> Tue Preserved held week_prior at 2 -> stays 1.6x!
    // (240 + 4*160) + 50 = 930 pts
    log_day_prayers(&app, &token, "2025-11-05", &[]).await;

    // Thu 2025-11-06: 1st Preserved (Dhuhr late same-day) -> week_prior=3 -> 1.7x on 4 on-time prayers, NO bonus
    // Fajr 150*1.7=255, Asr/Maghrib/Isha 3*100*1.7=510 -> 765 pts
    let thu_logs = log_day_prayers(&app, &token, "2025-11-06", &[("dhuhr", "late_same_day")]).await;
    assert_eq!(thu_logs[4].1["day_preserved"], true);
    assert_eq!(thu_logs[4].1["day_just_preserved"], true);

    // Fri 2025-11-07: 2nd consecutive late day (Dhuhr late same-day) -> CANNOT hold!
    // Effective day_preserved MUST be false! On-time prayers on Fri still get week_prior(Fri)=3 (1.7x): 765 pts
    let fri_logs = log_day_prayers(&app, &token, "2025-11-07", &[("dhuhr", "late_same_day")]).await;
    assert_eq!(fri_logs[4].1["day_completed"], false);
    assert_eq!(fri_logs[4].1["day_preserved"], false);
    assert_eq!(fri_logs[4].1["day_just_preserved"], false);

    // Live check on Fri evening BEFORE Fri Isha ends: streak quietly held at 3 (Sun+Mon+Wed), 1.7x!
    let fri_evening = Utc.with_ymd_and_hms(2025, 11, 7, 19, 0, 0).unwrap();
    let lb_fri = compute_leaderboard_at(&state, &user_id, &group_id, Some("2025-11"), fri_evening)
        .unwrap();
    assert_eq!(lb_fri.entries[0].active_streak, 3);
    assert_eq!(lb_fri.entries[0].weekly_multiplier_pct, 170);

    // Live check on Sat morning AFTER Fri Isha ends (before Sat logs): 2 consecutive P broke streak to 0 and 1.0x!
    let sat_morning = Utc.with_ymd_and_hms(2025, 11, 8, 6, 0, 0).unwrap();
    let lb_sat_before =
        compute_leaderboard_at(&state, &user_id, &group_id, Some("2025-11"), sat_morning).unwrap();
    assert_eq!(lb_sat_before.entries[0].active_streak, 0);
    assert_eq!(lb_sat_before.entries[0].weekly_multiplier_pct, 100);
    assert_eq!(lb_sat_before.entries[0].weekly_multiplier, 1.0);

    // Sat 2025-11-08: Completed -> streak broke on Fri so week_prior(Sat)=0 -> 1.0x! 550 + 50 = 600 pts
    log_day_prayers(&app, &token, "2025-11-08", &[]).await;

    let lb_final = compute_leaderboard_at(
        &state,
        &user_id,
        &group_id,
        Some("2025-11"),
        Utc.with_ymd_and_hms(2025, 11, 8, 20, 0, 0).unwrap(),
    )
    .unwrap();
    let e = &lb_final.entries[0];
    // Total = 600 (Sun) + 875 (Mon) + 720 (Tue) + 930 (Wed) + 765 (Thu) + 765 (Fri) + 600 (Sat) = 5255
    assert_eq!(e.completed_days_count, 4); // Sun, Mon, Wed, Sat (NOT Tue, Thu, Fri!)
    assert_eq!(e.day_completion_bonus_points, 200);
    assert_eq!(e.total_points, 5255);
    assert_eq!(
        e.per_prayer_points.values().sum::<i64>() + e.day_completion_bonus_points,
        e.total_points
    );
    assert_eq!(e.active_streak, 1); // Only Sat after Fri break
    assert_eq!(e.weekly_multiplier_pct, 100);
}

#[tokio::test]
async fn later_day_qada_does_not_restore_streak_but_same_day_honor_system_does() {
    use chrono::TimeZone;
    use salawat_backend::routes::leaderboard::compute_leaderboard_at;

    let (state, app) = test_app_with_config(base_config());

    let (_, auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "Omar", "email": "omar@example.com" })),
    )
    .await;
    let token = auth["token"].as_str().unwrap().to_string();
    let user_id = auth["user"]["id"].as_str().unwrap().to_string();

    send_json(
        &app,
        Method::PATCH,
        "/api/me/location",
        Some(&token),
        Some(json!({
            "latitude": 31.9500,
            "longitude": 35.9450,
            "timezone": "Asia/Amman",
            "calculation_method": "jordan_awqaf",
            "madhab": "shafi"
        })),
    )
    .await;

    let (_, group) = send_json(
        &app,
        Method::POST,
        "/api/groups",
        Some(&token),
        Some(json!({ "name": "Honor Group", "timezone": "Asia/Amman" })),
    )
    .await;
    let group_id = group["id"].as_str().unwrap().to_string();

    // Sun & Mon completed; Tue skips Maghrib; Wed completed
    log_day_prayers(&app, &token, "2025-11-02", &[]).await;
    log_day_prayers(&app, &token, "2025-11-03", &[]).await;
    log_day_prayers(&app, &token, "2025-11-04", &[("maghrib", "skip")]).await;
    log_day_prayers(&app, &token, "2025-11-05", &[]).await;

    let thu_morning = Utc.with_ymd_and_hms(2025, 11, 6, 8, 0, 0).unwrap();
    let lb1 = compute_leaderboard_at(&state, &user_id, &group_id, Some("2025-11"), thu_morning)
        .unwrap();
    assert_eq!(lb1.entries[0].active_streak, 1); // Only Wed

    // 1. Log Tue Maghrib as made up on a LATER day (Wed 12:00 UTC) -> does NOT restore streak!
    let (st, qada_resp) = send_json(
        &app,
        Method::POST,
        "/api/me/logs",
        Some(&token),
        Some(json!({
            "prayer_date": "2025-11-04",
            "prayer": "maghrib",
            "prayed_at": "2025-11-05T12:00:00Z"
        })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(qada_resp["is_late"], true);
    assert_eq!(qada_resp["day_completed"], false);
    assert_eq!(qada_resp["day_preserved"], false);

    let lb2 = compute_leaderboard_at(&state, &user_id, &group_id, Some("2025-11"), thu_morning)
        .unwrap();
    assert_eq!(lb2.entries[0].active_streak, 1); // Still broken across Tue!

    // 2. Honor-system edit: user actually prayed Tue Maghrib late ON Tue (same day, before Wed Fajr)
    let maghrib_end = DateTime::parse_from_rfc3339(qada_resp["window_end"].as_str().unwrap())
        .unwrap()
        .with_timezone(&Utc);
    let (st, same_day_late) = send_json(
        &app,
        Method::POST,
        "/api/me/logs",
        Some(&token),
        Some(json!({
            "prayer_date": "2025-11-04",
            "prayer": "maghrib",
            "prayed_at": (maghrib_end + Duration::minutes(15)).to_rfc3339()
        })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(same_day_late["is_late"], true);
    assert_eq!(same_day_late["day_preserved"], true);
    assert_eq!(same_day_late["day_just_preserved"], true);

    let lb3 = compute_leaderboard_at(&state, &user_id, &group_id, Some("2025-11"), thu_morning)
        .unwrap();
    assert_eq!(lb3.entries[0].active_streak, 3); // Sun + Mon + Wed restored across preserved Tue!

    // 3. Honor-system edit: prayed on time on Tue -> streak becomes 4!
    let maghrib_start = qada_resp["window_start"].as_str().unwrap();
    let (st, on_time) = send_json(
        &app,
        Method::POST,
        "/api/me/logs",
        Some(&token),
        Some(json!({
            "prayer_date": "2025-11-04",
            "prayer": "maghrib",
            "prayed_at": maghrib_start
        })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(on_time["is_late"], false);
    assert_eq!(on_time["day_completed"], true);
    assert_eq!(on_time["day_preserved"], false);

    let lb4 = compute_leaderboard_at(&state, &user_id, &group_id, Some("2025-11"), thu_morning)
        .unwrap();
    assert_eq!(lb4.entries[0].active_streak, 4);
}

#[tokio::test]
async fn group_scoring_streak_config_validation_legacy_json_and_backfill_migration() {
    use salawat_backend::models::GroupScoringConfig;

    // 1. Legacy scoring_config_json (without the 3 streak fields) deserializes with defaults
    let legacy_json = json!({
        "fajr": { "max_points": 150, "min_points": 30, "grace_minutes": 15, "curve": { "type": "linear" } },
        "dhuhr": { "max_points": 100, "min_points": 20, "grace_minutes": 15, "curve": { "type": "linear" } },
        "asr": { "max_points": 100, "min_points": 20, "grace_minutes": 15, "curve": { "type": "linear" } },
        "maghrib": { "max_points": 100, "min_points": 20, "grace_minutes": 15, "curve": { "type": "linear" } },
        "isha": { "max_points": 100, "min_points": 20, "grace_minutes": 15, "curve": { "type": "linear" } },
        "late_points": 0
    });
    let parsed: GroupScoringConfig = serde_json::from_value(legacy_json).unwrap();
    assert_eq!(parsed.day_completion_bonus, 50);
    assert_eq!(parsed.streak_multiplier_start_pct, 150);
    assert_eq!(parsed.streak_multiplier_step_pct, 10);
    assert!(parsed.validate().is_ok());

    // 2. PATCH /api/groups/{id}/scoring validates bounds and applies custom streak config
    let app = test_app();
    let (_, auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "Admin", "email": "admin-streak@example.com" })),
    )
    .await;
    let token = auth["token"].as_str().unwrap().to_string();

    let (_, group) = send_json(
        &app,
        Method::POST,
        "/api/groups",
        Some(&token),
        Some(json!({ "name": "Custom Scoring", "timezone": "UTC" })),
    )
    .await;
    let group_id = group["id"].as_str().unwrap().to_string();

    let mut bad_cfg = group["scoring_config"].clone();
    bad_cfg["streak_multiplier_start_pct"] = json!(90);
    let (st, _) = send_json(
        &app,
        Method::PATCH,
        &format!("/api/groups/{group_id}/scoring"),
        Some(&token),
        Some(bad_cfg),
    )
    .await;
    assert_eq!(st, StatusCode::BAD_REQUEST);

    let mut bad_step = group["scoring_config"].clone();
    bad_step["streak_multiplier_step_pct"] = json!(501);
    let (st, _) = send_json(
        &app,
        Method::PATCH,
        &format!("/api/groups/{group_id}/scoring"),
        Some(&token),
        Some(bad_step),
    )
    .await;
    assert_eq!(st, StatusCode::BAD_REQUEST);

    let mut good_cfg = group["scoring_config"].clone();
    good_cfg["day_completion_bonus"] = json!(100);
    good_cfg["streak_multiplier_start_pct"] = json!(125);
    good_cfg["streak_multiplier_step_pct"] = json!(25);
    let (st, updated) = send_json(
        &app,
        Method::PATCH,
        &format!("/api/groups/{group_id}/scoring"),
        Some(&token),
        Some(good_cfg),
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(updated["scoring_config"]["day_completion_bonus"], 100);
    assert_eq!(updated["scoring_config"]["streak_multiplier_start_pct"], 125);
    assert_eq!(updated["scoring_config"]["streak_multiplier_step_pct"], 25);

    // 3. Backfill migration test on a real temporary SQLite DB with pre-existing prayer_logs
    let db_path = std::env::temp_dir().join(format!("salawat_backfill_{}.db", Uuid::new_v4()));
    let db_path_str = db_path.to_str().unwrap().to_string();
    {
        let conn = Connection::open(&db_path_str).unwrap();
        conn.execute_batch(
            "
            CREATE TABLE users (
                id TEXT PRIMARY KEY,
                google_sub TEXT UNIQUE NOT NULL,
                email TEXT,
                display_name TEXT NOT NULL,
                avatar_url TEXT,
                latitude REAL,
                longitude REAL,
                timezone TEXT,
                calculation_method TEXT,
                madhab TEXT,
                created_at TEXT NOT NULL
            );
            CREATE TABLE prayer_logs (
                id TEXT PRIMARY KEY,
                user_id TEXT NOT NULL,
                prayer_date TEXT NOT NULL,
                prayer TEXT NOT NULL,
                prayed_at TEXT NOT NULL,
                logged_at TEXT NOT NULL,
                window_start TEXT NOT NULL,
                window_end TEXT NOT NULL,
                is_late INTEGER NOT NULL DEFAULT 0,
                UNIQUE (user_id, prayer_date, prayer)
            );
            INSERT INTO users (id, google_sub, display_name, latitude, longitude, timezone, calculation_method, madhab, created_at)
            VALUES ('u1', 'sub1', 'Backfill User', 31.95, 35.945, 'Asia/Amman', 'jordan_awqaf', 'shafi', '2025-01-01T00:00:00Z');
            -- 2025-11-02: 5/5 on time -> Completed
            INSERT INTO prayer_logs VALUES ('c1','u1','2025-11-02','fajr','2025-11-02T03:00:00Z','2025-11-02T03:00:00Z','2025-11-02T02:50:00Z','2025-11-02T04:00:00Z',0);
            INSERT INTO prayer_logs VALUES ('c2','u1','2025-11-02','dhuhr','2025-11-02T10:00:00Z','2025-11-02T10:00:00Z','2025-11-02T09:30:00Z','2025-11-02T12:00:00Z',0);
            INSERT INTO prayer_logs VALUES ('c3','u1','2025-11-02','asr','2025-11-02T12:30:00Z','2025-11-02T12:30:00Z','2025-11-02T12:00:00Z','2025-11-02T14:30:00Z',0);
            INSERT INTO prayer_logs VALUES ('c4','u1','2025-11-02','maghrib','2025-11-02T14:40:00Z','2025-11-02T14:40:00Z','2025-11-02T14:30:00Z','2025-11-02T16:00:00Z',0);
            INSERT INTO prayer_logs VALUES ('c5','u1','2025-11-02','isha','2025-11-02T17:00:00Z','2025-11-02T17:00:00Z','2025-11-02T16:00:00Z','2025-11-03T02:51:00Z',0);
            -- 2025-11-03: Dhuhr late same-day (before 2025-11-04T02:52:00Z) -> Preserved
            INSERT INTO prayer_logs VALUES ('p1','u1','2025-11-03','fajr','2025-11-03T03:00:00Z','2025-11-03T03:00:00Z','2025-11-03T02:51:00Z','2025-11-03T04:00:00Z',0);
            INSERT INTO prayer_logs VALUES ('p2','u1','2025-11-03','dhuhr','2025-11-03T13:00:00Z','2025-11-03T13:00:00Z','2025-11-03T09:30:00Z','2025-11-03T12:00:00Z',1);
            INSERT INTO prayer_logs VALUES ('p3','u1','2025-11-03','asr','2025-11-03T12:30:00Z','2025-11-03T12:30:00Z','2025-11-03T12:00:00Z','2025-11-03T14:30:00Z',0);
            INSERT INTO prayer_logs VALUES ('p4','u1','2025-11-03','maghrib','2025-11-03T14:40:00Z','2025-11-03T14:40:00Z','2025-11-03T14:30:00Z','2025-11-03T16:00:00Z',0);
            INSERT INTO prayer_logs VALUES ('p5','u1','2025-11-03','isha','2025-11-03T17:00:00Z','2025-11-03T17:00:00Z','2025-11-03T16:00:00Z','2025-11-04T02:52:00Z',0);
            -- 2025-11-04: Dhuhr made up on later day (2025-11-05T10:00:00Z >= isha_end) -> Incomplete (same_day_count = 4)
            INSERT INTO prayer_logs VALUES ('q1','u1','2025-11-04','fajr','2025-11-04T03:00:00Z','2025-11-04T03:00:00Z','2025-11-04T02:52:00Z','2025-11-04T04:00:00Z',0);
            INSERT INTO prayer_logs VALUES ('q2','u1','2025-11-04','dhuhr','2025-11-05T10:00:00Z','2025-11-05T10:00:00Z','2025-11-04T09:30:00Z','2025-11-04T12:00:00Z',1);
            INSERT INTO prayer_logs VALUES ('q3','u1','2025-11-04','asr','2025-11-04T12:30:00Z','2025-11-04T12:30:00Z','2025-11-04T12:00:00Z','2025-11-04T14:30:00Z',0);
            INSERT INTO prayer_logs VALUES ('q4','u1','2025-11-04','maghrib','2025-11-04T14:40:00Z','2025-11-04T14:40:00Z','2025-11-04T14:30:00Z','2025-11-04T16:00:00Z',0);
            INSERT INTO prayer_logs VALUES ('q5','u1','2025-11-04','isha','2025-11-04T17:00:00Z','2025-11-04T17:00:00Z','2025-11-04T16:00:00Z','2025-11-05T02:53:00Z',0);
            ",
        )
        .unwrap();
    }

    let db = Db::open(&db_path_str).unwrap();
    db.with_conn(|conn| {
        let row_c: (i64, i64, i64, i64) = conn.query_row(
            "SELECT same_day_count, isha_logged, is_completed, is_preserved FROM user_prayer_days WHERE user_id = 'u1' AND prayer_date = '2025-11-02'",
            [],
            |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?)),
        )?;
        assert_eq!(row_c, (5, 1, 1, 0));

        let row_p: (i64, i64, i64, i64) = conn.query_row(
            "SELECT same_day_count, isha_logged, is_completed, is_preserved FROM user_prayer_days WHERE user_id = 'u1' AND prayer_date = '2025-11-03'",
            [],
            |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?)),
        )?;
        assert_eq!(row_p, (5, 1, 0, 1));

        let row_q: (i64, i64, i64, i64) = conn.query_row(
            "SELECT same_day_count, isha_logged, is_completed, is_preserved FROM user_prayer_days WHERE user_id = 'u1' AND prayer_date = '2025-11-04'",
            [],
            |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?)),
        )?;
        assert_eq!(row_q, (4, 1, 0, 0));
        Ok(())
    })
    .unwrap();

    drop(db);
    let _ = std::fs::remove_file(&db_path);
    let _ = std::fs::remove_file(format!("{db_path_str}-wal"));
    let _ = std::fs::remove_file(format!("{db_path_str}-shm"));
}

#[tokio::test]
async fn multi_timezone_leaderboard_and_cross_month_week_multiplier() {
    use chrono::TimeZone;
    use salawat_backend::routes::leaderboard::compute_leaderboard_at;

    let (state, app) = test_app_with_config(base_config());

    let (_, amman_auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "AmmanUser", "email": "amman-tz@example.com" })),
    )
    .await;
    let amman_token = amman_auth["token"].as_str().unwrap().to_string();
    let amman_uid = amman_auth["user"]["id"].as_str().unwrap().to_string();

    let (_, ny_auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "NyUser", "email": "ny-tz@example.com" })),
    )
    .await;
    let ny_token = ny_auth["token"].as_str().unwrap().to_string();
    let ny_uid = ny_auth["user"]["id"].as_str().unwrap().to_string();

    send_json(
        &app,
        Method::PATCH,
        "/api/me/location",
        Some(&amman_token),
        Some(json!({
            "latitude": 31.9500,
            "longitude": 35.9450,
            "timezone": "Asia/Amman",
            "calculation_method": "jordan_awqaf",
            "madhab": "shafi"
        })),
    )
    .await;
    send_json(
        &app,
        Method::PATCH,
        "/api/me/location",
        Some(&ny_token),
        Some(json!({
            "latitude": 40.7128,
            "longitude": -74.0059,
            "timezone": "America/New_York",
            "calculation_method": "north_america",
            "madhab": "shafi"
        })),
    )
    .await;

    let (_, group) = send_json(
        &app,
        Method::POST,
        "/api/groups",
        Some(&amman_token),
        Some(json!({ "name": "Global Siblings", "timezone": "Asia/Amman" })),
    )
    .await;
    let group_id = group["id"].as_str().unwrap().to_string();
    let (_, invite) = send_json(
        &app,
        Method::POST,
        &format!("/api/groups/{group_id}/invites"),
        Some(&amman_token),
        Some(json!({})),
    )
    .await;
    let code = invite["code"].as_str().unwrap();
    send_json(
        &app,
        Method::POST,
        &format!("/api/invites/{code}/join"),
        Some(&ny_token),
        None,
    )
    .await;

    // Both complete Sunday 2025-11-30 (last day of November!).
    // Neither logs Monday 2025-12-01 yet.
    log_day_prayers(&app, &amman_token, "2025-11-30", &[]).await;
    log_day_prayers(&app, &ny_token, "2025-11-30", &[]).await;

    // At 2025-12-02 04:00 UTC:
    // - Amman (UTC+3): 07:00 AM Tue Dec 2 -> Mon Dec 1 is CLOSED (missed!) -> streak = 0, mult = 1.0x
    // - New York (UTC-5): 11:00 PM Mon Dec 1 -> Mon Dec 1 is STILL OPEN -> streak = 1, mult = 1.5x!
    let split_instant = Utc.with_ymd_and_hms(2025, 12, 2, 4, 0, 0).unwrap();
    let lb_split =
        compute_leaderboard_at(&state, &amman_uid, &group_id, Some("2025-11"), split_instant)
            .unwrap();
    let amman_e = lb_split
        .entries
        .iter()
        .find(|e| e.user_id == amman_uid)
        .unwrap();
    let ny_e = lb_split
        .entries
        .iter()
        .find(|e| e.user_id == ny_uid)
        .unwrap();
    assert_eq!(amman_e.active_streak, 0);
    assert_eq!(amman_e.weekly_multiplier_pct, 100);
    assert_eq!(ny_e.active_streak, 1);
    assert_eq!(ny_e.weekly_multiplier_pct, 150);

    // Cross-month lookback: NY user completes Mon 2025-12-01 (in December!).
    // Because Sun 2025-11-30 was completed in November, Mon Dec 1 earns 1.5x (825 + 50 = 875) in 2025-12,
    // while Sun Nov 30's +50 bonus stays strictly in 2025-11!
    log_day_prayers(&app, &ny_token, "2025-12-01", &[]).await;
    let lb_dec = compute_leaderboard_at(
        &state,
        &amman_uid,
        &group_id,
        Some("2025-12"),
        Utc.with_ymd_and_hms(2025, 12, 10, 12, 0, 0).unwrap(),
    )
    .unwrap();
    let ny_dec = lb_dec
        .entries
        .iter()
        .find(|e| e.user_id == ny_uid)
        .unwrap();
    assert_eq!(ny_dec.completed_days_count, 1);
    assert_eq!(ny_dec.day_completion_bonus_points, 50);
    assert_eq!(ny_dec.total_points, 875);
}

fn assert_no_forbidden_keys(val: &Value, forbidden: &[&str]) {
    match val {
        Value::Object(map) => {
            for (k, v) in map {
                assert!(
                    !forbidden.contains(&k.as_str()),
                    "forbidden private key '{k}' leaked in JSON response: {val}"
                );
                assert_no_forbidden_keys(v, forbidden);
            }
        }
        Value::Array(arr) => {
            for elem in arr {
                assert_no_forbidden_keys(elem, forbidden);
            }
        }
        _ => {}
    }
}

#[tokio::test]
async fn leaderboard_logs_auth_validation_filters_pagination_privacy_and_reconciliation() {
    let (state, app) = test_app_with_config(base_config());

    // Verify new covering index exists on fresh DB
    let has_index: bool = state
        .db
        .with_conn(|conn| {
            let count: i64 = conn.query_row(
                "SELECT COUNT(*) FROM sqlite_master
                 WHERE type = 'index' AND name = 'idx_prayer_logs_user_logged_at'",
                [],
                |r| r.get(0),
            )?;
            Ok(count == 1)
        })
        .unwrap();
    assert!(has_index, "idx_prayer_logs_user_logged_at must exist");

    // 1. Create admin (Warsaw), member (Amman), and outsider (not in group)
    let (_, admin_auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "Tariq", "email": "tariq-secret@example.com" })),
    )
    .await;
    let admin_token = admin_auth["token"].as_str().unwrap().to_string();
    let admin_uid = admin_auth["user"]["id"].as_str().unwrap().to_string();

    let (_, member_auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "Nadia", "email": "nadia-secret@example.com" })),
    )
    .await;
    let member_token = member_auth["token"].as_str().unwrap().to_string();
    let member_uid = member_auth["user"]["id"].as_str().unwrap().to_string();

    let (_, outsider_auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "Outsider", "email": "outsider@example.com" })),
    )
    .await;
    let outsider_token = outsider_auth["token"].as_str().unwrap().to_string();

    // Set avatars & multi-timezone personal locations
    let avatar_url = "https://api.dicebear.com/9.x/avataaars/png?seed=Tariq";
    let (st, _) = send_json(
        &app,
        Method::PATCH,
        "/api/me",
        Some(&admin_token),
        Some(json!({ "avatar_url": avatar_url })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    let (st, _) = send_json(
        &app,
        Method::PATCH,
        "/api/me/location",
        Some(&admin_token),
        Some(json!({
            "latitude": 52.2297,
            "longitude": 21.0122,
            "timezone": "Europe/Warsaw",
            "calculation_method": "muslim_world_league",
            "madhab": "shafi"
        })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    let (st, _) = send_json(
        &app,
        Method::PATCH,
        "/api/me/location",
        Some(&member_token),
        Some(json!({
            "latitude": 31.9500,
            "longitude": 35.9450,
            "timezone": "Asia/Amman",
            "calculation_method": "jordan_awqaf",
            "madhab": "shafi"
        })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    // Create group anchored to Asia/Amman, with late_points = 10 to test non-multiplied late scoring too
    let (st, group) = send_json(
        &app,
        Method::POST,
        "/api/groups",
        Some(&admin_token),
        Some(json!({ "name": "Reconcile Family", "timezone": "Asia/Amman" })),
    )
    .await;
    assert_eq!(st, StatusCode::CREATED);
    let group_id = group["id"].as_str().unwrap().to_string();

    let mut cfg = group["scoring_config"].clone();
    cfg["late_points"] = json!(10);
    let (st, _) = send_json(
        &app,
        Method::PATCH,
        &format!("/api/groups/{group_id}/scoring"),
        Some(&admin_token),
        Some(cfg),
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    let (_, invite) = send_json(
        &app,
        Method::POST,
        &format!("/api/groups/{group_id}/invites"),
        Some(&admin_token),
        Some(json!({})),
    )
    .await;
    let code = invite["code"].as_str().unwrap();
    let (st, _) = send_json(
        &app,
        Method::POST,
        &format!("/api/invites/{code}/join"),
        Some(&member_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    // 2. Auth & access checks: 401 unauth, 404 missing group, 403 non-member
    let (st, _) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}/leaderboard/logs"),
        None,
        None,
    )
    .await;
    assert_eq!(st, StatusCode::UNAUTHORIZED);

    let (st, _) = send_json(
        &app,
        Method::GET,
        "/api/groups/does-not-exist/leaderboard/logs",
        Some(&admin_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::NOT_FOUND);

    let (st, _) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}/leaderboard/logs"),
        Some(&outsider_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::FORBIDDEN);

    // 3. Query parameter validation checks (all must return 400)
    for bad_qs in [
        "month=not-a-month",
        "date=2025-12-1",
        "date=invalid",
        "prayer=witr",
        "status=missed",
        "sort=points",
        "limit=0",
        "limit=201",
        "limit=-5",
        "limit=abc",
        "cursor=%%%invalid%%%",
    ] {
        let (st, _) = send_json(
            &app,
            Method::GET,
            &format!("/api/groups/{group_id}/leaderboard/logs?{bad_qs}"),
            Some(&admin_token),
            None,
        )
        .await;
        assert_eq!(st, StatusCode::BAD_REQUEST, "expected 400 for ?{bad_qs}");
    }

    // 4. Populate rich logs across cross-month boundary & all 3 timing statuses!
    // Tariq (Warsaw):
    // - Sun 2025-11-30 (prev month!): Completed -> gives week_prior=1 (150%) on Mon 2025-12-01!
    log_day_prayers(&app, &admin_token, "2025-11-30", &[]).await;
    // - Mon 2025-12-01: Completed (5/5 on time, 150% mult + 50 day bonus)
    let tariq_mon = log_day_prayers(&app, &admin_token, "2025-12-01", &[]).await;
    // - Tue 2025-12-02: Preserved (Dhuhr late same-day -> week_prior=2 -> 160% on on-time, 100% on late, NO bonus)
    let tariq_tue =
        log_day_prayers(&app, &admin_token, "2025-12-02", &[("dhuhr", "late_same_day")]).await;
    // - Wed 2025-12-03: 2nd consecutive late day (Dhuhr late same-day -> day_is_preserved MUST be false!)
    let tariq_wed =
        log_day_prayers(&app, &admin_token, "2025-12-03", &[("dhuhr", "late_same_day")]).await;

    // Nadia (Amman):
    // - Tue 2025-12-02:
    //   * Fajr: on-time after grace (25m after start) -> in_grace_period = false
    //   * Dhuhr: late same-day (+10m after window_end) -> timing_status = "late"
    //   * Asr: made up on later day (2025-12-03T12:00:00Z >= isha_window_end) -> timing_status = "later_day"
    //   * Maghrib: skipped
    //   * Isha: late (+12m after isha window_end) -> ALWAYS timing_status = "later_day"!
    let (st, nadia_sched) = send_json(
        &app,
        Method::GET,
        "/api/me/schedule?date=2025-12-02",
        Some(&member_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    let nadia_prayers = nadia_sched["prayers"].as_array().unwrap();
    let n_fajr_start =
        DateTime::parse_from_rfc3339(nadia_prayers[0]["window_start"].as_str().unwrap())
            .unwrap()
            .with_timezone(&Utc);
    let n_dhuhr_end =
        DateTime::parse_from_rfc3339(nadia_prayers[1]["window_end"].as_str().unwrap())
            .unwrap()
            .with_timezone(&Utc);
    let n_isha_end =
        DateTime::parse_from_rfc3339(nadia_prayers[4]["window_end"].as_str().unwrap())
            .unwrap()
            .with_timezone(&Utc);

    let nadia_fajr_prayed = n_fajr_start + Duration::minutes(25);
    let nadia_dhuhr_prayed = n_dhuhr_end + Duration::minutes(10);
    let nadia_asr_prayed = DateTime::parse_from_rfc3339("2025-12-03T12:00:00Z")
        .unwrap()
        .with_timezone(&Utc);
    let nadia_isha_prayed = n_isha_end + Duration::minutes(12);

    let mut nadia_ids = Vec::new();
    for (prayer, prayed_dt) in [
        ("fajr", nadia_fajr_prayed),
        ("dhuhr", nadia_dhuhr_prayed),
        ("asr", nadia_asr_prayed),
        ("isha", nadia_isha_prayed),
    ] {
        let (st, resp) = send_json(
            &app,
            Method::POST,
            "/api/me/logs",
            Some(&member_token),
            Some(json!({
                "prayer_date": "2025-12-02",
                "prayer": prayer,
                "prayed_at": prayed_dt.to_rfc3339()
            })),
        )
        .await;
        assert_eq!(st, StatusCode::OK, "failed logging nadia {prayer}: {resp}");
        nadia_ids.push((prayer.to_string(), resp["id"].as_str().unwrap().to_string()));
    }

    // Set deterministic logged_at values on selected rows to test:
    // - Backdate threshold (0m, 4m59s -> false; 5m00s, 38m15s -> true; clock skew -2m -> 0, false)
    // - Identical logged_at tie-breaking by id DESC
    let t_mon_fajr_id = tariq_mon[0].1["id"].as_str().unwrap().to_string();
    let t_mon_dhuhr_id = tariq_mon[1].1["id"].as_str().unwrap().to_string();
    let t_mon_asr_id = tariq_mon[2].1["id"].as_str().unwrap().to_string();
    let t_mon_maghrib_id = tariq_mon[3].1["id"].as_str().unwrap().to_string();
    let t_mon_isha_id = tariq_mon[4].1["id"].as_str().unwrap().to_string();
    let t_mon_fajr_prayed =
        DateTime::parse_from_rfc3339(tariq_mon[0].1["prayed_at"].as_str().unwrap())
            .unwrap()
            .with_timezone(&Utc);
    let t_mon_dhuhr_prayed =
        DateTime::parse_from_rfc3339(tariq_mon[1].1["prayed_at"].as_str().unwrap())
            .unwrap()
            .with_timezone(&Utc);
    let t_mon_asr_prayed =
        DateTime::parse_from_rfc3339(tariq_mon[2].1["prayed_at"].as_str().unwrap())
            .unwrap()
            .with_timezone(&Utc);
    let t_mon_maghrib_prayed =
        DateTime::parse_from_rfc3339(tariq_mon[3].1["prayed_at"].as_str().unwrap())
            .unwrap()
            .with_timezone(&Utc);
    let t_mon_isha_prayed =
        DateTime::parse_from_rfc3339(tariq_mon[4].1["prayed_at"].as_str().unwrap())
            .unwrap()
            .with_timezone(&Utc);

    // Also tie two logs on the exact same logged_at timestamp to verify deterministic id DESC tie-break!
    let tied_logged_at = "2025-12-10T10:00:00Z";
    let t_tue_fajr_id = tariq_tue[0].1["id"].as_str().unwrap().to_string();
    let t_wed_fajr_id = tariq_wed[0].1["id"].as_str().unwrap().to_string();

    state
        .db
        .with_conn(|conn| {
            // 0m delay -> not backdated
            conn.execute(
                "UPDATE prayer_logs SET logged_at = ?1 WHERE id = ?2",
                rusqlite::params![t_mon_fajr_prayed.to_rfc3339(), t_mon_fajr_id],
            )?;
            // 4m59s delay -> 4 min, NOT backdated
            conn.execute(
                "UPDATE prayer_logs SET logged_at = ?1 WHERE id = ?2",
                rusqlite::params![
                    (t_mon_dhuhr_prayed + Duration::seconds(299)).to_rfc3339(),
                    t_mon_dhuhr_id
                ],
            )?;
            // 5m00s delay -> 5 min, backdated!
            conn.execute(
                "UPDATE prayer_logs SET logged_at = ?1 WHERE id = ?2",
                rusqlite::params![
                    (t_mon_asr_prayed + Duration::seconds(300)).to_rfc3339(),
                    t_mon_asr_id
                ],
            )?;
            // 38m15s delay -> 38 min, backdated!
            conn.execute(
                "UPDATE prayer_logs SET logged_at = ?1 WHERE id = ?2",
                rusqlite::params![
                    (t_mon_maghrib_prayed + Duration::seconds(38 * 60 + 15)).to_rfc3339(),
                    t_mon_maghrib_id
                ],
            )?;
            // Negative clock skew (-2m) -> clamped to 0, NOT backdated
            conn.execute(
                "UPDATE prayer_logs SET logged_at = ?1 WHERE id = ?2",
                rusqlite::params![
                    (t_mon_isha_prayed - Duration::minutes(2)).to_rfc3339(),
                    t_mon_isha_id
                ],
            )?;
            // Tie two logs on exact same logged_at
            conn.execute(
                "UPDATE prayer_logs SET logged_at = ?1 WHERE id = ?2",
                rusqlite::params![tied_logged_at, t_tue_fajr_id],
            )?;
            conn.execute(
                "UPDATE prayer_logs SET logged_at = ?1 WHERE id = ?2",
                rusqlite::params![tied_logged_at, t_wed_fajr_id],
            )?;
            Ok(())
        })
        .unwrap();

    // 5. Fetch unfiltered logs as admin AND as regular member -> MUST be identical!
    let (st_a, admin_logs) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}/leaderboard/logs?month=2025-12&limit=200"),
        Some(&admin_token),
        None,
    )
    .await;
    assert_eq!(st_a, StatusCode::OK);
    let (st_m, member_logs) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}/leaderboard/logs?month=2025-12&limit=200"),
        Some(&member_token),
        None,
    )
    .await;
    assert_eq!(st_m, StatusCode::OK);
    assert_eq!(admin_logs, member_logs);

    // Top-level contract fields
    assert_eq!(admin_logs["group_id"], group_id);
    assert_eq!(admin_logs["month"], "2025-12");
    assert_eq!(admin_logs["timezone"], "Asia/Amman");
    assert_eq!(admin_logs["sort"], "recent");
    assert_eq!(admin_logs["has_more"], false);
    assert!(admin_logs["next_cursor"].is_null());

    // Privacy check: NEVER leak private fields or emails anywhere in the JSON!
    assert_no_forbidden_keys(
        &admin_logs,
        &[
            "email",
            "latitude",
            "longitude",
            "calculation_method",
            "madhab",
            "auth_user_id",
            "google_sub",
        ],
    );
    let serialized = admin_logs.to_string();
    assert!(!serialized.contains("tariq-secret@example.com"));
    assert!(!serialized.contains("nadia-secret@example.com"));

    // Total logs in 2025-12: Tariq 15 (Mon+Tue+Wed) + Nadia 4 (Tue) = 19 (Sun Nov 30 excluded!)
    let all_recent_items = admin_logs["items"].as_array().unwrap();
    assert_eq!(all_recent_items.len(), 19);
    assert_eq!(admin_logs["summary"]["total_logs"], 19);
    // On time: Tariq 5 (Mon) + 4 (Tue) + 4 (Wed) + Nadia 1 (Fajr) = 14
    // Late (same-day): Tariq 1 (Tue Dhuhr) + 1 (Wed Dhuhr) + Nadia 1 (Tue Dhuhr) = 3
    // Later day: Nadia 1 (Tue Asr qada) + 1 (Tue Isha late) = 2
    assert_eq!(admin_logs["summary"]["on_time_count"], 14);
    assert_eq!(admin_logs["summary"]["late_count"], 3);
    assert_eq!(admin_logs["summary"]["later_day_count"], 2);
    // Only Tariq Mon 2025-12-01 is Completed -> 1 completed day * 50 = 50 bonus
    assert_eq!(admin_logs["summary"]["completed_days_count"], 1);
    assert_eq!(admin_logs["summary"]["day_completion_bonus_points"], 50);

    // Check individual item semantics (backdating, avatar, role, member_timezone, day_*, grace, late)
    let find_item = |id: &str| -> &Value {
        all_recent_items
            .iter()
            .find(|i| i["id"].as_str() == Some(id))
            .expect("item not found")
    };

    let mon_fajr = find_item(&t_mon_fajr_id);
    assert_eq!(mon_fajr["display_name"], "Tariq");
    assert_eq!(mon_fajr["avatar_url"], avatar_url);
    assert_eq!(mon_fajr["role"], "admin");
    assert_eq!(mon_fajr["member_timezone"], "Europe/Warsaw");
    assert_eq!(mon_fajr["timing_status"], "on_time");
    assert_eq!(mon_fajr["is_late"], false);
    assert_eq!(mon_fajr["in_grace_period"], true);
    assert_eq!(mon_fajr["elapsed_minutes"], 0);
    assert!(mon_fajr["minutes_late"].is_null());
    assert_eq!(mon_fajr["logged_delay_minutes"], 0);
    assert_eq!(mon_fajr["is_backdated"], false);
    // Cross-month week-1 multiplier from Sun Nov 30 -> 150%! 150 * 1.5 = 225
    assert_eq!(mon_fajr["base_points"], 150);
    assert_eq!(mon_fajr["multiplier_pct"], 150);
    assert_eq!(mon_fajr["points"], 225);
    assert_eq!(mon_fajr["day_logged_count"], 5);
    assert_eq!(mon_fajr["day_on_time_count"], 5);
    assert_eq!(mon_fajr["day_is_completed"], true);
    assert_eq!(mon_fajr["day_is_preserved"], false);
    assert_eq!(mon_fajr["day_completion_bonus"], 50);

    // Backdating boundary assertions
    let mon_dhuhr = find_item(&t_mon_dhuhr_id);
    assert_eq!(mon_dhuhr["logged_delay_minutes"], 4);
    assert_eq!(mon_dhuhr["is_backdated"], false);

    let mon_asr = find_item(&t_mon_asr_id);
    assert_eq!(mon_asr["logged_delay_minutes"], 5);
    assert_eq!(mon_asr["is_backdated"], true);

    let mon_maghrib = find_item(&t_mon_maghrib_id);
    assert_eq!(mon_maghrib["logged_delay_minutes"], 38);
    assert_eq!(mon_maghrib["is_backdated"], true);

    let mon_isha = find_item(&t_mon_isha_id);
    assert_eq!(mon_isha["logged_delay_minutes"], 0);
    assert_eq!(mon_isha["is_backdated"], false);

    // Tariq Tue (preserved) vs Wed (2nd consecutive late -> NOT preserved!)
    let tue_fajr = find_item(&t_tue_fajr_id);
    assert_eq!(tue_fajr["multiplier_pct"], 160);
    assert_eq!(tue_fajr["base_points"], 150);
    assert_eq!(tue_fajr["points"], 240);
    assert_eq!(tue_fajr["day_is_completed"], false);
    assert_eq!(tue_fajr["day_is_preserved"], true);
    assert_eq!(tue_fajr["day_completion_bonus"], 0);

    let tue_dhuhr = find_item(tariq_tue[1].1["id"].as_str().unwrap());
    assert_eq!(tue_dhuhr["timing_status"], "late");
    assert_eq!(tue_dhuhr["is_late"], true);
    assert_eq!(tue_dhuhr["in_grace_period"], false);
    assert_eq!(tue_dhuhr["minutes_late"], 10);
    assert_eq!(tue_dhuhr["base_points"], 10);
    assert_eq!(tue_dhuhr["multiplier_pct"], 100);
    assert_eq!(tue_dhuhr["points"], 10);

    let wed_fajr = find_item(&t_wed_fajr_id);
    assert_eq!(wed_fajr["day_is_completed"], false);
    assert_eq!(wed_fajr["day_is_preserved"], false);

    // Nadia (Amman) 3-tier statuses + member_timezone + partial day stats + post-grace
    let nadia_fajr = find_item(&nadia_ids[0].1);
    assert_eq!(nadia_fajr["role"], "member");
    assert_eq!(nadia_fajr["member_timezone"], "Asia/Amman");
    assert_eq!(nadia_fajr["timing_status"], "on_time");
    assert_eq!(nadia_fajr["elapsed_minutes"], 25);
    assert_eq!(nadia_fajr["in_grace_period"], false);
    assert_eq!(nadia_fajr["day_logged_count"], 4);
    assert_eq!(nadia_fajr["day_on_time_count"], 1);
    assert_eq!(nadia_fajr["day_is_completed"], false);
    assert_eq!(nadia_fajr["day_is_preserved"], false);

    let nadia_dhuhr = find_item(&nadia_ids[1].1);
    assert_eq!(nadia_dhuhr["timing_status"], "late");
    assert_eq!(nadia_dhuhr["minutes_late"], 10);

    let nadia_asr = find_item(&nadia_ids[2].1);
    assert_eq!(nadia_asr["timing_status"], "later_day");
    assert_eq!(nadia_asr["is_late"], true);
    assert!(nadia_asr["minutes_late"].as_i64().unwrap() > 60);

    let nadia_isha = find_item(&nadia_ids[3].1);
    assert_eq!(nadia_isha["timing_status"], "later_day");
    assert_eq!(nadia_isha["is_late"], true);
    assert_eq!(nadia_isha["minutes_late"], 12);

    // Verify tied logged_at order is id DESC
    let tied_positions: Vec<&str> = all_recent_items
        .iter()
        .filter(|i| i["logged_at"].as_str() == Some(tied_logged_at))
        .map(|i| i["id"].as_str().unwrap())
        .collect();
    assert_eq!(tied_positions.len(), 2);
    assert!(tied_positions[0] > tied_positions[1]);

    // 6. Verify sort=prayer_time ordering (prayer_date DESC, prayed_at DESC, id DESC)
    let (st, pt_logs) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}/leaderboard/logs?month=2025-12&sort=prayer_time&limit=200"),
        Some(&admin_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(pt_logs["sort"], "prayer_time");
    let all_pt_items = pt_logs["items"].as_array().unwrap();
    assert_eq!(all_pt_items.len(), 19);
    for w in all_pt_items.windows(2) {
        let a_date = w[0]["prayer_date"].as_str().unwrap();
        let b_date = w[1]["prayer_date"].as_str().unwrap();
        let a_prayed = DateTime::parse_from_rfc3339(w[0]["prayed_at"].as_str().unwrap())
            .unwrap()
            .with_timezone(&Utc);
        let b_prayed = DateTime::parse_from_rfc3339(w[1]["prayed_at"].as_str().unwrap())
            .unwrap()
            .with_timezone(&Utc);
        let a_id = w[0]["id"].as_str().unwrap();
        let b_id = w[1]["id"].as_str().unwrap();
        assert!(
            (a_date, a_prayed, a_id) > (b_date, b_prayed, b_id),
            "prayer_time sort violated between {a_id} and {b_id}"
        );
    }

    // 7. Keyset pagination without skips/duplicates for BOTH sort modes + stable summary + mismatch 400
    for (sort_mode, expected_items, expected_summary) in [
        ("recent", all_recent_items, &admin_logs["summary"]),
        ("prayer_time", all_pt_items, &pt_logs["summary"]),
    ] {
        let mut cursor: Option<String> = None;
        let mut collected_ids: Vec<String> = Vec::new();
        let mut first_cursor: Option<String> = None;
        loop {
            let mut uri = format!(
                "/api/groups/{group_id}/leaderboard/logs?month=2025-12&sort={sort_mode}&limit=4"
            );
            if let Some(ref c) = cursor {
                uri.push_str(&format!("&cursor={c}"));
            }
            let (st, page) = send_json(&app, Method::GET, &uri, Some(&admin_token), None).await;
            assert_eq!(st, StatusCode::OK);
            // Summary MUST remain identical on every page (full filtered set before cursor)
            assert_eq!(&page["summary"], expected_summary);

            let items = page["items"].as_array().unwrap();
            assert!(!items.is_empty() && items.len() <= 4);
            for item in items {
                collected_ids.push(item["id"].as_str().unwrap().to_string());
            }

            if page["has_more"].as_bool().unwrap() {
                let next_c = page["next_cursor"].as_str().unwrap().to_string();
                if first_cursor.is_none() {
                    first_cursor = Some(next_c.clone());
                }
                cursor = Some(next_c);
            } else {
                assert!(page["next_cursor"].is_null());
                break;
            }
        }

        let expected_ids: Vec<String> = expected_items
            .iter()
            .map(|i| i["id"].as_str().unwrap().to_string())
            .collect();
        assert_eq!(
            collected_ids, expected_ids,
            "keyset pagination mismatch for sort={sort_mode}"
        );

        // Passing cursor from this sort mode into the opposite sort mode MUST return 400!
        let opposite = if sort_mode == "recent" {
            "prayer_time"
        } else {
            "recent"
        };
        let (st, _) = send_json(
            &app,
            Method::GET,
            &format!(
                "/api/groups/{group_id}/leaderboard/logs?month=2025-12&sort={opposite}&cursor={}",
                first_cursor.unwrap()
            ),
            Some(&admin_token),
            None,
        )
        .await;
        assert_eq!(st, StatusCode::BAD_REQUEST);
    }

    // 8. Filters: user_id, prayer, status (all 3 tiers), date (in-month and out-of-month), non-member user_id
    let (st, only_late) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}/leaderboard/logs?month=2025-12&status=late"),
        Some(&admin_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(only_late["summary"]["total_logs"], 3);
    assert_eq!(only_late["summary"]["late_count"], 3);
    assert_eq!(only_late["summary"]["on_time_count"], 0);
    assert_eq!(only_late["summary"]["later_day_count"], 0);
    assert_eq!(only_late["summary"]["completed_days_count"], 0);
    assert_eq!(only_late["summary"]["day_completion_bonus_points"], 0);

    let (st, only_later_day) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}/leaderboard/logs?month=2025-12&status=later_day"),
        Some(&admin_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(only_later_day["summary"]["total_logs"], 2);
    assert_eq!(only_later_day["summary"]["later_day_count"], 2);
    for item in only_later_day["items"].as_array().unwrap() {
        assert_eq!(item["timing_status"], "later_day");
        assert_eq!(item["user_id"], member_uid);
    }

    let (st, only_fajr) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}/leaderboard/logs?month=2025-12&prayer=fajr"),
        Some(&admin_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    // 3 Tariq Fajrs (Mon/Tue/Wed) + 1 Nadia Fajr (Tue) = 4
    assert_eq!(only_fajr["summary"]["total_logs"], 4);
    assert_eq!(only_fajr["summary"]["completed_days_count"], 1);
    assert_eq!(only_fajr["summary"]["day_completion_bonus_points"], 50);
    for item in only_fajr["items"].as_array().unwrap() {
        assert_eq!(item["prayer"], "fajr");
    }

    let (st, only_date) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}/leaderboard/logs?month=2025-12&date=2025-12-01"),
        Some(&admin_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(only_date["summary"]["total_logs"], 5);
    assert_eq!(only_date["summary"]["completed_days_count"], 1);
    assert_eq!(only_date["summary"]["day_completion_bonus_points"], 50);

    // Date outside month -> empty 200 OK
    let (st, out_of_month) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}/leaderboard/logs?month=2025-12&date=2025-11-30"),
        Some(&admin_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(out_of_month["items"].as_array().unwrap().len(), 0);
    assert_eq!(out_of_month["summary"]["total_logs"], 0);
    assert_eq!(out_of_month["has_more"], false);
    assert!(out_of_month["next_cursor"].is_null());

    // Non-member user_id -> empty 200 OK
    let (st, unknown_user) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}/leaderboard/logs?month=2025-12&user_id=nonexistent-user"),
        Some(&admin_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(unknown_user["items"].as_array().unwrap().len(), 0);
    assert_eq!(unknown_user["summary"]["total_logs"], 0);

    // 9. EXACT reconciliation against GET /api/groups/{group_id}/leaderboard?month=2025-12!
    let (st, lb) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}/leaderboard?month=2025-12"),
        Some(&admin_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    let lb_entries = lb["entries"].as_array().unwrap();
    assert_eq!(lb_entries.len(), 2);

    for entry in lb_entries {
        let uid = entry["user_id"].as_str().unwrap();
        let (st, u_logs) = send_json(
            &app,
            Method::GET,
            &format!("/api/groups/{group_id}/leaderboard/logs?month=2025-12&user_id={uid}&limit=200"),
            Some(&admin_token),
            None,
        )
        .await;
        assert_eq!(st, StatusCode::OK);

        let items = u_logs["items"].as_array().unwrap();
        let summary = &u_logs["summary"];

        assert_eq!(summary["total_logs"], entry["prayers_logged"]);
        assert_eq!(summary["on_time_count"], entry["on_time_count"]);
        assert_eq!(
            summary["late_count"].as_i64().unwrap() + summary["later_day_count"].as_i64().unwrap(),
            entry["late_count"].as_i64().unwrap()
        );
        assert_eq!(summary["completed_days_count"], entry["completed_days_count"]);
        assert_eq!(
            summary["day_completion_bonus_points"],
            entry["day_completion_bonus_points"]
        );

        let sum_item_pts: i64 = items.iter().map(|i| i["points"].as_i64().unwrap()).sum();
        assert_eq!(sum_item_pts, summary["total_prayer_points"].as_i64().unwrap());
        assert_eq!(
            sum_item_pts + summary["day_completion_bonus_points"].as_i64().unwrap(),
            entry["total_points"].as_i64().unwrap()
        );

        for prayer in ["fajr", "dhuhr", "asr", "maghrib", "isha"] {
            let per_prayer_sum: i64 = items
                .iter()
                .filter(|i| i["prayer"].as_str() == Some(prayer))
                .map(|i| i["points"].as_i64().unwrap())
                .sum();
            assert_eq!(
                per_prayer_sum,
                entry["per_prayer_points"][prayer].as_i64().unwrap(),
                "per_prayer_points mismatch for user={uid} prayer={prayer}"
            );
        }
    }

    // 10. Live-logging cursor stability: fetch page 1 of sort=recent, insert a brand new log
    //     (newer logged_at), fetch page 2 using page 1's cursor -> NO duplicate items from page 1!
    let (st, p1) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}/leaderboard/logs?month=2025-12&sort=recent&limit=3"),
        Some(&admin_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    let p1_ids: Vec<String> = p1["items"]
        .as_array()
        .unwrap()
        .iter()
        .map(|i| i["id"].as_str().unwrap().to_string())
        .collect();
    let p1_cursor = p1["next_cursor"].as_str().unwrap().to_string();

    // Insert a brand new log (Nadia logs 2025-12-05 Fajr with current Utc::now() logged_at!)
    let (st, dec5_sched) = send_json(
        &app,
        Method::GET,
        "/api/me/schedule?date=2025-12-05",
        Some(&member_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    let dec5_fajr_start = dec5_sched["prayers"][0]["window_start"].as_str().unwrap();
    let (st, new_log) = send_json(
        &app,
        Method::POST,
        "/api/me/logs",
        Some(&member_token),
        Some(json!({
            "prayer_date": "2025-12-05",
            "prayer": "fajr",
            "prayed_at": dec5_fajr_start
        })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    let new_log_id = new_log["id"].as_str().unwrap().to_string();

    let (st, p2) = send_json(
        &app,
        Method::GET,
        &format!(
            "/api/groups/{group_id}/leaderboard/logs?month=2025-12&sort=recent&limit=3&cursor={p1_cursor}"
        ),
        Some(&admin_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    let p2_ids: Vec<String> = p2["items"]
        .as_array()
        .unwrap()
        .iter()
        .map(|i| i["id"].as_str().unwrap().to_string())
        .collect();
    for id in &p2_ids {
        assert!(!p1_ids.contains(id), "page 2 duplicated item {id} from page 1");
        assert_ne!(id, &new_log_id, "newer inserted log should not appear after older cursor");
    }

    // 11. Kicking a member immediately removes their logs from BOTH /leaderboard and /leaderboard/logs
    let (st, _) = send_json(
        &app,
        Method::DELETE,
        &format!("/api/groups/{group_id}/members/{member_uid}"),
        Some(&admin_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    let (st, after_kick) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}/leaderboard/logs?month=2025-12&limit=200"),
        Some(&admin_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(after_kick["summary"]["total_logs"], 15);
    for item in after_kick["items"].as_array().unwrap() {
        assert_eq!(item["user_id"], admin_uid);
    }
}

#[tokio::test]
async fn leaderboard_today_matrix_parity_timezones_unconfigured_months_privacy_and_zero_winner() {
    use chrono::TimeZone;
    use salawat_backend::models::PrayerTimingStatus;
    use salawat_backend::routes::leaderboard::{
        compute_leaderboard_at, compute_leaderboard_logs_at, LeaderboardLogsQuery,
    };

    let (state, app) = test_app_with_config(base_config());

    // 1. Create 3 users:
    //    - Amman admin (Asia/Amman, UTC+3)
    //    - New York member (America/New_York, UTC-5)
    //    - Unconfigured member (no personal location set)
    let (_, amman_auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "Zeyad", "email": "zeyad-private@example.com" })),
    )
    .await;
    let amman_token = amman_auth["token"].as_str().unwrap().to_string();
    let amman_uid = amman_auth["user"]["id"].as_str().unwrap().to_string();

    let (_, ny_auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "Layla", "email": "layla-private@example.com" })),
    )
    .await;
    let ny_token = ny_auth["token"].as_str().unwrap().to_string();
    let ny_uid = ny_auth["user"]["id"].as_str().unwrap().to_string();

    let (_, uncfg_auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "Kareem", "email": "kareem-private@example.com" })),
    )
    .await;
    let uncfg_token = uncfg_auth["token"].as_str().unwrap().to_string();
    let uncfg_uid = uncfg_auth["user"]["id"].as_str().unwrap().to_string();

    // Configure avatars & personal locations for Amman and New York only (Kareem stays unconfigured)
    let zeyad_avatar = "https://api.dicebear.com/9.x/avataaars/png?seed=Zeyad";
    let (st, _) = send_json(
        &app,
        Method::PATCH,
        "/api/me",
        Some(&amman_token),
        Some(json!({ "avatar_url": zeyad_avatar })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    let (st, _) = send_json(
        &app,
        Method::PATCH,
        "/api/me/location",
        Some(&amman_token),
        Some(json!({
            "latitude": 31.9500,
            "longitude": 35.9450,
            "timezone": "Asia/Amman",
            "calculation_method": "jordan_awqaf",
            "madhab": "shafi"
        })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    let (st, _) = send_json(
        &app,
        Method::PATCH,
        "/api/me/location",
        Some(&ny_token),
        Some(json!({
            "latitude": 40.7128,
            "longitude": -74.0060,
            "timezone": "America/New_York",
            "calculation_method": "north_america",
            "madhab": "shafi"
        })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    // Create group anchored to Asia/Amman with late_points = 10
    let (st, group) = send_json(
        &app,
        Method::POST,
        "/api/groups",
        Some(&amman_token),
        Some(json!({ "name": "Matrix Family", "timezone": "Asia/Amman" })),
    )
    .await;
    assert_eq!(st, StatusCode::CREATED);
    let group_id = group["id"].as_str().unwrap().to_string();

    let mut scoring = group["scoring_config"].clone();
    scoring["late_points"] = json!(10);
    let (st, _) = send_json(
        &app,
        Method::PATCH,
        &format!("/api/groups/{group_id}/scoring"),
        Some(&amman_token),
        Some(scoring),
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    let (_, invite) = send_json(
        &app,
        Method::POST,
        &format!("/api/groups/{group_id}/invites"),
        Some(&amman_token),
        Some(json!({})),
    )
    .await;
    let code = invite["code"].as_str().unwrap();
    for tok in [&ny_token, &uncfg_token] {
        let (st, _) = send_json(
            &app,
            Method::POST,
            &format!("/api/invites/{code}/join"),
            Some(tok),
            None,
        )
        .await;
        assert_eq!(st, StatusCode::OK);
    }

    // 2. Zero-points check: when all members have 0 points, winner_user_id MUST be None
    //    even while today_prayer_date is populated for configured members in the active month!
    let zero_now = Utc.with_ymd_and_hms(2025, 12, 10, 12, 0, 0).unwrap();
    let lb_zero =
        compute_leaderboard_at(&state, &amman_uid, &group_id, Some("2025-12"), zero_now).unwrap();
    assert_eq!(lb_zero.entries.len(), 3);
    assert_eq!(lb_zero.entries[0].rank, 1);
    assert_eq!(lb_zero.entries[0].total_points, 0);
    assert!(
        lb_zero.winner_user_id.is_none(),
        "winner_user_id must be None when all members have 0 points"
    );
    let uncfg_zero = lb_zero
        .entries
        .iter()
        .find(|e| e.user_id == uncfg_uid)
        .unwrap();
    assert_eq!(uncfg_zero.member_timezone, None);
    assert_eq!(uncfg_zero.today_prayer_date, None);
    assert!(uncfg_zero.today_prayers.is_empty());

    // 3. Log rich multi-day, multi-timezone, non-canonical-order prayers!
    // - Both Zeyad (Amman) & Layla (NY) complete Sun 2025-11-30 (gives week_prior = 1 -> 150% on Mon Dec 1!)
    log_day_prayers(&app, &amman_token, "2025-11-30", &[]).await;
    log_day_prayers(&app, &ny_token, "2025-11-30", &[]).await;

    // - Zeyad (Amman) completes Mon 2025-12-01 (all 5 on-time -> Completed, week_prior = 2 -> 160% on Tue Dec 2!)
    //   Log in REVERSE order (Isha -> Fajr) to verify today_prayers canonical Fajr..Isha sorting!
    let (st, zeyad_dec1_sched) = send_json(
        &app,
        Method::GET,
        "/api/me/schedule?date=2025-12-01",
        Some(&amman_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    let z_dec1_prayers = zeyad_dec1_sched["prayers"].as_array().unwrap();
    let mut z_dec1_log_ids = Vec::new();
    for idx in (0..5).rev() {
        let p_name = z_dec1_prayers[idx]["prayer"].as_str().unwrap();
        let w_start = z_dec1_prayers[idx]["window_start"].as_str().unwrap();
        let (st, resp) = send_json(
            &app,
            Method::POST,
            "/api/me/logs",
            Some(&amman_token),
            Some(json!({
                "prayer_date": "2025-12-01",
                "prayer": p_name,
                "prayed_at": w_start
            })),
        )
        .await;
        assert_eq!(st, StatusCode::OK);
        z_dec1_log_ids.push((p_name.to_string(), resp["id"].as_str().unwrap().to_string()));
    }

    // - Zeyad (Amman) logs Tue 2025-12-02 with mixed 3-tier timing statuses & backdating,
    //   logged out of order (Isha, Dhuhr, Asr, Fajr — Maghrib skipped):
    //   * Fajr: on-time after grace (+25m) -> on_time, in_grace_period = false, 160% mult
    //   * Dhuhr: late same-day (+12m after window_end) -> timing_status = late, 100% mult
    //   * Asr: made up on later day (2025-12-03T12:00:00Z >= isha_end) -> timing_status = later_day
    //   * Isha: late (+8m after isha window_end) -> timing_status = later_day
    let (st, zeyad_dec2_sched) = send_json(
        &app,
        Method::GET,
        "/api/me/schedule?date=2025-12-02",
        Some(&amman_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    let z_dec2_prayers = zeyad_dec2_sched["prayers"].as_array().unwrap();
    let z2_fajr_start =
        DateTime::parse_from_rfc3339(z_dec2_prayers[0]["window_start"].as_str().unwrap())
            .unwrap()
            .with_timezone(&Utc);
    let z2_dhuhr_end =
        DateTime::parse_from_rfc3339(z_dec2_prayers[1]["window_end"].as_str().unwrap())
            .unwrap()
            .with_timezone(&Utc);
    let z2_isha_end =
        DateTime::parse_from_rfc3339(z_dec2_prayers[4]["window_end"].as_str().unwrap())
            .unwrap()
            .with_timezone(&Utc);

    let z2_fajr_prayed = z2_fajr_start + Duration::minutes(25);
    let z2_dhuhr_prayed = z2_dhuhr_end + Duration::minutes(12);
    let z2_asr_prayed = DateTime::parse_from_rfc3339("2025-12-03T12:00:00Z")
        .unwrap()
        .with_timezone(&Utc);
    let z2_isha_prayed = z2_isha_end + Duration::minutes(8);

    let mut z2_ids: std::collections::HashMap<String, String> = std::collections::HashMap::new();
    for (prayer, dt) in [
        ("isha", z2_isha_prayed),
        ("dhuhr", z2_dhuhr_prayed),
        ("asr", z2_asr_prayed),
        ("fajr", z2_fajr_prayed),
    ] {
        let (st, resp) = send_json(
            &app,
            Method::POST,
            "/api/me/logs",
            Some(&amman_token),
            Some(json!({
                "prayer_date": "2025-12-02",
                "prayer": prayer,
                "prayed_at": dt.to_rfc3339()
            })),
        )
        .await;
        assert_eq!(st, StatusCode::OK);
        z2_ids.insert(prayer.to_string(), resp["id"].as_str().unwrap().to_string());
    }

    // Set deterministic logged_at to verify is_backdated & logged_delay_minutes parity
    state
        .db
        .with_conn(|conn| {
            conn.execute(
                "UPDATE prayer_logs SET logged_at = ?1 WHERE id = ?2",
                rusqlite::params![
                    (z2_fajr_prayed + Duration::minutes(11)).to_rfc3339(),
                    z2_ids["fajr"]
                ],
            )?;
            conn.execute(
                "UPDATE prayer_logs SET logged_at = ?1 WHERE id = ?2",
                rusqlite::params![
                    (z2_dhuhr_prayed + Duration::minutes(2)).to_rfc3339(),
                    z2_ids["dhuhr"]
                ],
            )?;
            Ok(())
        })
        .unwrap();

    // - Layla (New York) logs Mon 2025-12-01 with Dhuhr late same-day -> Preserved day!
    log_day_prayers(&app, &ny_token, "2025-12-01", &[("dhuhr", "late_same_day")]).await;

    // 4. Multi-timezone MONTH-BOUNDARY split at 2025-12-01 04:00 UTC:
    //    - Amman (UTC+3): 07:00 AM Mon Dec 1 (past Fajr!) -> active_prayer_date = 2025-12-01
    //    - New York (UTC-5): 11:00 PM Sun Nov 30 (still Nov 30 Isha!) -> active_prayer_date = 2025-11-30
    let boundary_now = Utc.with_ymd_and_hms(2025, 12, 1, 4, 0, 0).unwrap();

    // 4a. Query month=2025-12 at boundary_now:
    //     Amman has today_prayer_date = Some("2025-12-01") with 5 sorted prayers;
    //     NY hasn't rolled into Dec yet -> today_prayer_date = None, today_prayers = [];
    //     Unconfigured member -> member_timezone = None, today_prayer_date = None, today_prayers = [].
    let lb_boundary_dec =
        compute_leaderboard_at(&state, &amman_uid, &group_id, Some("2025-12"), boundary_now)
            .unwrap();
    assert!(!lb_boundary_dec.is_month_complete);
    assert_eq!(lb_boundary_dec.winner_user_id.as_deref(), Some(amman_uid.as_str()));

    let amman_bdec = lb_boundary_dec
        .entries
        .iter()
        .find(|e| e.user_id == amman_uid)
        .unwrap();
    let ny_bdec = lb_boundary_dec
        .entries
        .iter()
        .find(|e| e.user_id == ny_uid)
        .unwrap();
    let uncfg_bdec = lb_boundary_dec
        .entries
        .iter()
        .find(|e| e.user_id == uncfg_uid)
        .unwrap();

    assert_eq!(amman_bdec.member_timezone.as_deref(), Some("Asia/Amman"));
    assert_eq!(amman_bdec.today_prayer_date.as_deref(), Some("2025-12-01"));
    assert_eq!(amman_bdec.today_prayers.len(), 5);
    assert_eq!(
        amman_bdec
            .today_prayers
            .iter()
            .map(|p| p.prayer)
            .collect::<Vec<_>>(),
        vec![
            PrayerName::Fajr,
            PrayerName::Dhuhr,
            PrayerName::Asr,
            PrayerName::Maghrib,
            PrayerName::Isha,
        ]
    );
    assert!(amman_bdec.today_prayers.iter().all(|p| {
        p.day_is_completed
            && !p.day_is_preserved
            && p.day_logged_count == 5
            && p.day_on_time_count == 5
            && p.day_completion_bonus == 50
            && p.multiplier_pct == 150
            && p.avatar_url.as_deref() == Some(zeyad_avatar)
            && p.role == "admin"
    }));

    assert_eq!(ny_bdec.member_timezone.as_deref(), Some("America/New_York"));
    assert_eq!(ny_bdec.today_prayer_date, None);
    assert!(ny_bdec.today_prayers.is_empty());

    assert_eq!(uncfg_bdec.member_timezone, None);
    assert_eq!(uncfg_bdec.today_prayer_date, None);
    assert!(uncfg_bdec.today_prayers.is_empty());

    // 4b. Query month=2025-11 at boundary_now:
    //     Amman already rolled into 2025-12-01 -> today_prayer_date = None, today_prayers = []
    //     (while per_prayer_points still reflects Amman's Nov 30 logs!);
    //     NY is STILL on 2025-11-30 -> today_prayer_date = Some("2025-11-30") with 5 sorted prayers!
    let lb_boundary_nov =
        compute_leaderboard_at(&state, &amman_uid, &group_id, Some("2025-11"), boundary_now)
            .unwrap();
    assert!(lb_boundary_nov.is_month_complete);
    let amman_bnov = lb_boundary_nov
        .entries
        .iter()
        .find(|e| e.user_id == amman_uid)
        .unwrap();
    let ny_bnov = lb_boundary_nov
        .entries
        .iter()
        .find(|e| e.user_id == ny_uid)
        .unwrap();

    assert_eq!(amman_bnov.member_timezone.as_deref(), Some("Asia/Amman"));
    assert_eq!(amman_bnov.today_prayer_date, None);
    assert!(amman_bnov.today_prayers.is_empty());
    assert_eq!(amman_bnov.per_prayer_points.get("fajr"), Some(&150));
    assert_eq!(amman_bnov.per_prayer_points.get("dhuhr"), Some(&100));

    assert_eq!(ny_bnov.member_timezone.as_deref(), Some("America/New_York"));
    assert_eq!(ny_bnov.today_prayer_date.as_deref(), Some("2025-11-30"));
    assert_eq!(ny_bnov.today_prayers.len(), 5);
    assert_eq!(
        ny_bnov
            .today_prayers
            .iter()
            .map(|p| p.prayer)
            .collect::<Vec<_>>(),
        PrayerName::ALL.to_vec()
    );

    // 5. Same active month, DIFFERENT active dates across timezones + BYTE-FOR-BYTE PARITY
    //    against compute_leaderboard_logs_at!
    //    At 2025-12-02 04:00 UTC:
    //    - Amman (UTC+3): 07:00 AM Tue Dec 2 -> today_prayer_date = "2025-12-02" (4 prayers: Fajr, Dhuhr, Asr, Isha)
    //    - New York (UTC-5): 11:00 PM Mon Dec 1 -> today_prayer_date = "2025-12-01" (5 prayers, preserved day!)
    let dec2_split_now = Utc.with_ymd_and_hms(2025, 12, 2, 4, 0, 0).unwrap();
    let lb_dec2_split =
        compute_leaderboard_at(&state, &amman_uid, &group_id, Some("2025-12"), dec2_split_now)
            .unwrap();

    let amman_dec2 = lb_dec2_split
        .entries
        .iter()
        .find(|e| e.user_id == amman_uid)
        .unwrap();
    let ny_dec2 = lb_dec2_split
        .entries
        .iter()
        .find(|e| e.user_id == ny_uid)
        .unwrap();
    let uncfg_dec2 = lb_dec2_split
        .entries
        .iter()
        .find(|e| e.user_id == uncfg_uid)
        .unwrap();

    assert_eq!(amman_dec2.today_prayer_date.as_deref(), Some("2025-12-02"));
    assert_eq!(
        amman_dec2
            .today_prayers
            .iter()
            .map(|p| p.prayer)
            .collect::<Vec<_>>(),
        vec![
            PrayerName::Fajr,
            PrayerName::Dhuhr,
            PrayerName::Asr,
            PrayerName::Isha
        ]
    );
    assert_eq!(amman_dec2.today_prayers[0].timing_status, PrayerTimingStatus::OnTime);
    assert!(!amman_dec2.today_prayers[0].in_grace_period);
    assert_eq!(amman_dec2.today_prayers[0].elapsed_minutes, 25);
    assert!(amman_dec2.today_prayers[0].is_backdated);
    assert_eq!(amman_dec2.today_prayers[0].logged_delay_minutes, 11);
    assert_eq!(amman_dec2.today_prayers[0].multiplier_pct, 160);
    assert_eq!(amman_dec2.today_prayers[1].timing_status, PrayerTimingStatus::Late);
    assert_eq!(amman_dec2.today_prayers[1].minutes_late, Some(12));
    assert!(!amman_dec2.today_prayers[1].is_backdated);
    assert_eq!(amman_dec2.today_prayers[1].multiplier_pct, 100);
    assert_eq!(amman_dec2.today_prayers[1].points, 10);
    assert_eq!(amman_dec2.today_prayers[2].timing_status, PrayerTimingStatus::LaterDay);
    assert_eq!(amman_dec2.today_prayers[3].timing_status, PrayerTimingStatus::LaterDay);
    assert_eq!(amman_dec2.today_prayers[3].minutes_late, Some(8));

    assert_eq!(ny_dec2.today_prayer_date.as_deref(), Some("2025-12-01"));
    assert_eq!(ny_dec2.today_prayers.len(), 5);
    assert!(ny_dec2.today_prayers.iter().all(|p| p.day_is_preserved && !p.day_is_completed));
    assert_eq!(ny_dec2.today_prayers[1].timing_status, PrayerTimingStatus::Late);

    assert_eq!(uncfg_dec2.member_timezone, None);
    assert_eq!(uncfg_dec2.today_prayer_date, None);
    assert!(uncfg_dec2.today_prayers.is_empty());

    // Exact field-for-field & serialized-JSON parity vs compute_leaderboard_logs_at for EVERY member!
    for entry in &lb_dec2_split.entries {
        if let Some(ref today_date) = entry.today_prayer_date {
            let logs_resp = compute_leaderboard_logs_at(
                &state,
                &amman_uid,
                &group_id,
                &LeaderboardLogsQuery {
                    month: Some("2025-12".to_string()),
                    date: Some(today_date.clone()),
                    user_id: Some(entry.user_id.clone()),
                    limit: Some("50".to_string()),
                    ..Default::default()
                },
                dec2_split_now,
            )
            .unwrap();
            let mut expected_items = logs_resp.items;
            expected_items.sort_by_key(|item| item.prayer);
            assert_eq!(
                entry.today_prayers, expected_items,
                "today_prayers diverged from /leaderboard/logs for user {}",
                entry.user_id
            );
            assert_eq!(
                serde_json::to_value(&entry.today_prayers).unwrap(),
                serde_json::to_value(&expected_items).unwrap(),
                "serialized JSON parity mismatch for user {}",
                entry.user_id
            );
        } else {
            assert!(entry.today_prayers.is_empty());
        }
    }

    // 6. Past completed month & future month BOTH return today_prayer_date: null, today_prayers: [],
    //    while preserving per_prayer_points on past completed month!
    let lb_past =
        compute_leaderboard_at(&state, &amman_uid, &group_id, Some("2025-11"), zero_now).unwrap();
    assert!(lb_past.is_month_complete);
    for entry in &lb_past.entries {
        assert_eq!(entry.today_prayer_date, None);
        assert!(entry.today_prayers.is_empty());
    }
    let amman_past = lb_past.entries.iter().find(|e| e.user_id == amman_uid).unwrap();
    assert_eq!(amman_past.member_timezone.as_deref(), Some("Asia/Amman"));
    assert_eq!(amman_past.per_prayer_points.get("fajr"), Some(&150));
    assert_eq!(amman_past.per_prayer_points.get("isha"), Some(&100));
    assert_eq!(amman_past.total_points, 600);

    let lb_future =
        compute_leaderboard_at(&state, &amman_uid, &group_id, Some("2026-01"), zero_now).unwrap();
    assert!(!lb_future.is_month_complete);
    assert!(lb_future.winner_user_id.is_none());
    for entry in &lb_future.entries {
        assert_eq!(entry.today_prayer_date, None);
        assert!(entry.today_prayers.is_empty());
        assert_eq!(entry.total_points, 0);
        for prayer in ["fajr", "dhuhr", "asr", "maghrib", "isha"] {
            assert_eq!(entry.per_prayer_points.get(prayer), Some(&0));
        }
    }

    // 7. End-to-end HTTP check on the member's live active prayer day (GET /leaderboard vs GET /leaderboard/logs)
    //    + recursive privacy audit! Using streak.active_prayer_date guarantees Fajr has already started
    //    even if tests run during pre-Fajr hours (00:00–05:15 local).
    let (st, streak_resp) = send_json(
        &app,
        Method::GET,
        "/api/me/streak",
        Some(&amman_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    let live_date = streak_resp["streak"]["active_prayer_date"]
        .as_str()
        .unwrap()
        .to_string();
    let live_month = live_date[..7].to_string();
    let (st, live_sched) = send_json(
        &app,
        Method::GET,
        &format!("/api/me/schedule?date={live_date}"),
        Some(&amman_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    let live_fajr_start = live_sched["prayers"][0]["window_start"].as_str().unwrap();
    let (st, _) = send_json(
        &app,
        Method::POST,
        "/api/me/logs",
        Some(&amman_token),
        Some(json!({
            "prayer_date": live_date,
            "prayer": "fajr",
            "prayed_at": live_fajr_start
        })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    let (st, http_lb) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}/leaderboard?month={live_month}"),
        Some(&ny_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    // Recursive privacy audit on BOTH deterministic & HTTP leaderboard JSON responses
    let forbidden_keys = [
        "email",
        "latitude",
        "longitude",
        "calculation_method",
        "madhab",
        "auth_user_id",
        "google_sub",
    ];
    let det_json = serde_json::to_value(&lb_dec2_split).unwrap();
    for payload in [&det_json, &http_lb] {
        assert_no_forbidden_keys(payload, &forbidden_keys);
        let raw = payload.to_string();
        assert!(!raw.contains("zeyad-private@example.com"));
        assert!(!raw.contains("layla-private@example.com"));
        assert!(!raw.contains("kareem-private@example.com"));
    }

    // Verify HTTP response matches GET /leaderboard/logs byte-for-byte for Zeyad's live prayer!
    let http_entries = http_lb["entries"].as_array().unwrap();
    let http_amman = http_entries
        .iter()
        .find(|e| e["user_id"].as_str() == Some(amman_uid.as_str()))
        .unwrap();
    let http_uncfg = http_entries
        .iter()
        .find(|e| e["user_id"].as_str() == Some(uncfg_uid.as_str()))
        .unwrap();
    assert_eq!(http_amman["member_timezone"], "Asia/Amman");
    assert_eq!(http_amman["today_prayer_date"], live_date);
    assert_eq!(http_amman["today_prayers"].as_array().unwrap().len(), 1);
    assert!(http_uncfg["member_timezone"].is_null());
    assert!(http_uncfg["today_prayer_date"].is_null());
    assert_eq!(http_uncfg["today_prayers"], json!([]));

    let (st, http_logs) = send_json(
        &app,
        Method::GET,
        &format!(
            "/api/groups/{group_id}/leaderboard/logs?month={live_month}&date={live_date}&user_id={amman_uid}"
        ),
        Some(&ny_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(http_amman["today_prayers"], http_logs["items"]);
}

#[test]
fn db_migration_spectator_role_widens_check_constraint_defaults_invites_and_is_idempotent() {
    struct TempFileGuard(PathBuf);
    impl Drop for TempFileGuard {
        fn drop(&mut self) {
            let _ = std::fs::remove_file(&self.0);
            let _ = std::fs::remove_file(format!("{}-wal", self.0.display()));
            let _ = std::fs::remove_file(format!("{}-shm", self.0.display()));
        }
    }

    let db_file = TempFileGuard(
        std::env::temp_dir().join(format!("salawat-migrate-spectator-{}.db", Uuid::new_v4())),
    );
    let db_path = db_file.0.to_string_lossy().to_string();

    // 1. Create a pre-spectator SQLite DB with old CHECK(role IN ('admin', 'member'))
    //    and group_invites lacking the `role` column.
    {
        let conn = Connection::open(&db_path).unwrap();
        let scoring_json =
            serde_json::to_string(&salawat_backend::models::GroupScoringConfig::default()).unwrap();
        conn.execute_batch(
            "
            PRAGMA foreign_keys = ON;
            CREATE TABLE users (
                id TEXT PRIMARY KEY,
                auth_user_id TEXT,
                google_sub TEXT UNIQUE NOT NULL,
                email TEXT,
                display_name TEXT NOT NULL,
                avatar_url TEXT,
                reminder_enabled INTEGER NOT NULL DEFAULT 0,
                reminder_minutes_before_end INTEGER NOT NULL DEFAULT 15,
                latitude REAL,
                longitude REAL,
                timezone TEXT,
                calculation_method TEXT,
                madhab TEXT,
                created_at TEXT NOT NULL
            );
            CREATE TABLE sessions (
                token TEXT PRIMARY KEY,
                user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                created_at TEXT NOT NULL,
                expires_at TEXT NOT NULL
            );
            CREATE TABLE groups (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                created_by TEXT NOT NULL REFERENCES users(id),
                latitude REAL NOT NULL,
                longitude REAL NOT NULL,
                timezone TEXT NOT NULL,
                calculation_method TEXT NOT NULL,
                madhab TEXT NOT NULL,
                scoring_config_json TEXT NOT NULL,
                created_at TEXT NOT NULL
            );
            CREATE TABLE group_members (
                group_id TEXT NOT NULL REFERENCES groups(id) ON DELETE CASCADE,
                user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                role TEXT NOT NULL CHECK(role IN ('admin', 'member')),
                joined_at TEXT NOT NULL,
                latitude REAL,
                longitude REAL,
                timezone TEXT,
                calculation_method TEXT,
                madhab TEXT,
                PRIMARY KEY (group_id, user_id)
            );
            CREATE TABLE group_invites (
                code TEXT PRIMARY KEY,
                group_id TEXT NOT NULL REFERENCES groups(id) ON DELETE CASCADE,
                created_by TEXT NOT NULL REFERENCES users(id),
                expires_at TEXT,
                max_uses INTEGER,
                uses INTEGER NOT NULL DEFAULT 0,
                revoked INTEGER NOT NULL DEFAULT 0,
                created_at TEXT NOT NULL
            );
            CREATE TABLE app_meta (
                key TEXT PRIMARY KEY,
                value TEXT NOT NULL
            );
            ",
        )
        .unwrap();

        conn.execute(
            "INSERT INTO users (id, google_sub, email, display_name, created_at) VALUES
             ('u_admin', 'dev:admin', 'admin@example.com', 'Admin', '2026-01-01T00:00:00Z'),
             ('u_member', 'dev:member', 'member@example.com', 'Member', '2026-01-01T00:00:00Z'),
             ('u_parent', 'dev:parent', 'parent@example.com', 'Parent', '2026-01-01T00:00:00Z')",
            [],
        )
        .unwrap();

        conn.execute(
            "INSERT INTO groups (id, name, created_by, latitude, longitude, timezone, calculation_method, madhab, scoring_config_json, created_at)
             VALUES ('g1', 'Legacy Family', 'u_admin', 31.95, 35.945, 'Asia/Amman', 'jordan_awqaf', 'shafi', ?1, '2026-01-01T00:00:00Z')",
            rusqlite::params![scoring_json],
        )
        .unwrap();

        conn.execute(
            "INSERT INTO group_members (group_id, user_id, role, joined_at, latitude, longitude, timezone, calculation_method, madhab) VALUES
             ('g1', 'u_admin', 'admin', '2026-01-01T00:00:00Z', 31.95, 35.945, 'Asia/Amman', 'jordan_awqaf', 'shafi'),
             ('g1', 'u_member', 'member', '2026-01-02T00:00:00Z', NULL, NULL, NULL, NULL, NULL)",
            [],
        )
        .unwrap();

        conn.execute(
            "INSERT INTO group_invites (code, group_id, created_by, expires_at, max_uses, uses, revoked, created_at)
             VALUES ('LEGACY1234', 'g1', 'u_admin', NULL, NULL, 1, 0, '2026-01-01T00:00:00Z')",
            [],
        )
        .unwrap();

        // Confirm pre-migration DB rejects 'spectator'
        assert!(conn
            .execute(
                "INSERT INTO group_members (group_id, user_id, role, joined_at)
                 VALUES ('g1', 'u_parent', 'spectator', '2026-01-03T00:00:00Z')",
                [],
            )
            .is_err());
    }

    // 2. Open with Db::open -> runs spectator migration cleanly
    let db = Db::open(&db_path).unwrap();
    db.with_conn(|conn| {
        // Existing rows preserved intact (including legacy columns)
        let admin_row: (String, Option<String>) = conn.query_row(
            "SELECT role, timezone FROM group_members WHERE group_id = 'g1' AND user_id = 'u_admin'",
            [],
            |r| Ok((r.get(0)?, r.get(1)?)),
        )?;
        assert_eq!(admin_row.0, "admin");
        assert_eq!(admin_row.1.as_deref(), Some("Asia/Amman"));

        let member_role: String = conn.query_row(
            "SELECT role FROM group_members WHERE group_id = 'g1' AND user_id = 'u_member'",
            [],
            |r| r.get(0),
        )?;
        assert_eq!(member_role, "member");

        // Legacy invite defaults to 'member'
        let invite_role: String = conn.query_row(
            "SELECT role FROM group_invites WHERE code = 'LEGACY1234'",
            [],
            |r| r.get(0),
        )?;
        assert_eq!(invite_role, "member");

        // Spectator role is now allowed in group_members, invalid roles still rejected
        conn.execute(
            "INSERT INTO group_members (group_id, user_id, role, joined_at)
             VALUES ('g1', 'u_parent', 'spectator', '2026-01-03T00:00:00Z')",
            [],
        )?;
        assert!(conn
            .execute(
                "INSERT INTO group_members (group_id, user_id, role, joined_at)
                 VALUES ('g1', 'u_parent', 'owner', '2026-01-04T00:00:00Z')",
                [],
            )
            .is_err());

        // Spectator invite is allowed in group_invites, 'admin' invite rejected by CHECK
        conn.execute(
            "INSERT INTO group_invites (code, group_id, created_by, role, created_at)
             VALUES ('SPEC123456', 'g1', 'u_admin', 'spectator', '2026-01-03T00:00:00Z')",
            [],
        )?;
        assert!(conn
            .execute(
                "INSERT INTO group_invites (code, group_id, created_by, role, created_at)
                 VALUES ('BAD1234567', 'g1', 'u_admin', 'admin', '2026-01-03T00:00:00Z')",
                [],
            )
            .is_err());

        // app_meta flag persisted
        let meta: String = conn.query_row(
            "SELECT value FROM app_meta WHERE key = 'migration_group_members_spectator_v1'",
            [],
            |r| r.get(0),
        )?;
        assert_eq!(meta, "1");
        Ok(())
    })
    .unwrap();
    drop(db);

    // 3. Re-opening is 100% idempotent and preserves all rows including spectator
    let db2 = Db::open(&db_path).unwrap();
    db2.with_conn(|conn| {
        let count: i64 = conn.query_row(
            "SELECT COUNT(*) FROM group_members WHERE group_id = 'g1'",
            [],
            |r| r.get(0),
        )?;
        assert_eq!(count, 3);
        let spec_role: String = conn.query_row(
            "SELECT role FROM group_members WHERE group_id = 'g1' AND user_id = 'u_parent'",
            [],
            |r| r.get(0),
        )?;
        assert_eq!(spec_role, "spectator");
        Ok(())
    })
    .unwrap();
}

#[tokio::test]
async fn spectator_invites_preview_landing_join_counts_permissions_and_email_masking() {
    let mut cfg = base_config();
    cfg.public_base_url = "https://api.salawat.test".to_string();
    cfg.pwa_base_url = Some("https://app.salawat.test".to_string());
    let (_, app) = test_app_with_config(cfg);

    let (_, admin_auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "Ahmad", "email": "ahmad@example.com" })),
    )
    .await;
    let admin_token = admin_auth["token"].as_str().unwrap().to_string();

    let (_, member_auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "Bilal", "email": "bilal@example.com" })),
    )
    .await;
    let member_token = member_auth["token"].as_str().unwrap().to_string();
    let member_id = member_auth["user"]["id"].as_str().unwrap().to_string();

    let (_, mom_auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "Mom", "email": "mom@example.com" })),
    )
    .await;
    let mom_token = mom_auth["token"].as_str().unwrap().to_string();
    let mom_id = mom_auth["user"]["id"].as_str().unwrap().to_string();

    let (_, dad_auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "Dad", "email": "dad@example.com" })),
    )
    .await;
    let dad_token = dad_auth["token"].as_str().unwrap().to_string();

    // Admin creates group
    let (st, group) = send_json(
        &app,
        Method::POST,
        "/api/groups",
        Some(&admin_token),
        Some(json!({ "name": "Family Salawat", "timezone": "Asia/Amman" })),
    )
    .await;
    assert_eq!(st, StatusCode::CREATED);
    let group_id = group["id"].as_str().unwrap().to_string();

    // Default invite has role "member"
    let (st, member_invite) = send_json(
        &app,
        Method::POST,
        &format!("/api/groups/{group_id}/invites"),
        Some(&admin_token),
        Some(json!({ "max_uses": 2 })),
    )
    .await;
    assert_eq!(st, StatusCode::CREATED);
    assert_eq!(member_invite["role"], "member");
    let member_code = member_invite["code"].as_str().unwrap().to_string();

    let (st, member_preview) = send_json(
        &app,
        Method::GET,
        &format!("/api/invites/{member_code}"),
        None,
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(member_preview["role"], "member");
    assert_eq!(member_preview["valid"], true);

    // Bilal joins as member (uses -> 1/2)
    let (st, _) = send_json(
        &app,
        Method::POST,
        &format!("/api/invites/{member_code}/join"),
        Some(&member_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    // Invalid invite roles rejected with 400
    for bad_role in ["admin", "owner", ""] {
        let (st, _) = send_json(
            &app,
            Method::POST,
            &format!("/api/groups/{group_id}/invites"),
            Some(&admin_token),
            Some(json!({ "role": bad_role })),
        )
        .await;
        assert_eq!(
            st,
            StatusCode::BAD_REQUEST,
            "expected 400 for invite role '{bad_role}'"
        );
    }

    // Admin creates spectator invite (max_uses = 2)
    let (st, spec_invite) = send_json(
        &app,
        Method::POST,
        &format!("/api/groups/{group_id}/invites"),
        Some(&admin_token),
        Some(json!({ "role": "spectator", "max_uses": 2 })),
    )
    .await;
    assert_eq!(st, StatusCode::CREATED);
    assert_eq!(spec_invite["role"], "spectator");
    let spec_code = spec_invite["code"].as_str().unwrap().to_string();

    // Preview returns spectator role
    let (st, spec_preview) = send_json(
        &app,
        Method::GET,
        &format!("/api/invites/{spec_code}"),
        None,
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(spec_preview["role"], "spectator");
    assert_eq!(spec_preview["valid"], true);

    // Landing page HTML tailored for spectator
    let (st, _, html_bytes) =
        send_request(&app, Method::GET, &format!("/join/{spec_code}"), &[], None).await;
    assert_eq!(st, StatusCode::OK);
    let html = String::from_utf8_lossy(&html_bytes);
    assert!(html.contains("Watch Family Salawat as a Spectator"));
    assert!(html.contains("Spectator Mode"));

    // Mom joins as spectator (uses -> 1/2)
    let (st, mom_group) = send_json(
        &app,
        Method::POST,
        &format!("/api/invites/{spec_code}/join"),
        Some(&mom_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(mom_group["my_role"], "spectator");

    // Verify ordering: admin -> member -> spectator
    let members = mom_group["members"].as_array().unwrap();
    assert_eq!(members.len(), 3);
    assert_eq!(members[0]["role"], "admin");
    assert_eq!(members[1]["role"], "member");
    assert_eq!(members[2]["role"], "spectator");
    assert_eq!(members[2]["user_id"], mom_id);

    // Email masking for spectator caller: sees own email, other members masked to null
    assert!(members[0]["email"].is_null());
    assert!(members[1]["email"].is_null());
    assert_eq!(members[2]["email"], "mom@example.com");

    // Admin & member still see all emails normally
    for tok in [&admin_token, &member_token] {
        let (st, detail) = send_json(
            &app,
            Method::GET,
            &format!("/api/groups/{group_id}"),
            Some(tok),
            None,
        )
        .await;
        assert_eq!(st, StatusCode::OK);
        let ms = detail["members"].as_array().unwrap();
        assert_eq!(ms[0]["email"], "ahmad@example.com");
        assert_eq!(ms[1]["email"], "bilal@example.com");
        assert_eq!(ms[2]["email"], "mom@example.com");
    }

    // Group list counts: member_count excludes spectators, spectator_count tracks spectators
    for (tok, expected_role) in [
        (&admin_token, "admin"),
        (&member_token, "member"),
        (&mom_token, "spectator"),
    ] {
        let (st, list) = send_json(&app, Method::GET, "/api/groups", Some(tok), None).await;
        assert_eq!(st, StatusCode::OK);
        let arr = list.as_array().unwrap();
        assert_eq!(arr.len(), 1);
        assert_eq!(arr[0]["role"], expected_role);
        assert_eq!(arr[0]["member_count"], 2);
        assert_eq!(arr[0]["spectator_count"], 1);
    }

    // Spectator permission boundaries: 403 on all admin/mutating actions, 200 on read views
    let (st, _) = send_json(
        &app,
        Method::PATCH,
        &format!("/api/groups/{group_id}"),
        Some(&mom_token),
        Some(json!({ "name": "Hacked" })),
    )
    .await;
    assert_eq!(st, StatusCode::FORBIDDEN);

    let (st, _) = send_json(
        &app,
        Method::PATCH,
        &format!("/api/groups/{group_id}/scoring"),
        Some(&mom_token),
        Some(group["scoring_config"].clone()),
    )
    .await;
    assert_eq!(st, StatusCode::FORBIDDEN);

    let (st, _) = send_json(
        &app,
        Method::POST,
        &format!("/api/groups/{group_id}/invites"),
        Some(&mom_token),
        Some(json!({})),
    )
    .await;
    assert_eq!(st, StatusCode::FORBIDDEN);

    let (st, _) = send_json(
        &app,
        Method::DELETE,
        &format!("/api/groups/{group_id}/members/{member_id}"),
        Some(&mom_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::FORBIDDEN);

    let (st, _) = send_json(
        &app,
        Method::PATCH,
        &format!("/api/groups/{group_id}/members/{member_id}/role"),
        Some(&mom_token),
        Some(json!({ "role": "spectator" })),
    )
    .await;
    assert_eq!(st, StatusCode::FORBIDDEN);

    let (st, _) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}/leaderboard"),
        Some(&mom_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    let (st, _) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}/leaderboard/logs"),
        Some(&mom_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    // Existing admin, member, and spectator opening spectator invite:
    // - Admin & member NOT demoted, uses NOT consumed
    // - Spectator unchanged, uses NOT consumed
    let (st, admin_rejoin) = send_json(
        &app,
        Method::POST,
        &format!("/api/invites/{spec_code}/join"),
        Some(&admin_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(admin_rejoin["my_role"], "admin");

    let (st, member_rejoin) = send_json(
        &app,
        Method::POST,
        &format!("/api/invites/{spec_code}/join"),
        Some(&member_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(member_rejoin["my_role"], "member");

    let (st, mom_rejoin) = send_json(
        &app,
        Method::POST,
        &format!("/api/invites/{spec_code}/join"),
        Some(&mom_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(mom_rejoin["my_role"], "spectator");

    // Dad can still join because uses is still 1/2 -> now hits 2/2
    let (st, dad_group) = send_json(
        &app,
        Method::POST,
        &format!("/api/invites/{spec_code}/join"),
        Some(&dad_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(dad_group["my_role"], "spectator");

    // Spectator invite now maxed -> preview reports max_uses and landing returns 410 Gone
    let (st, maxed_preview) = send_json(
        &app,
        Method::GET,
        &format!("/api/invites/{spec_code}"),
        None,
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(maxed_preview["valid"], false);
    assert_eq!(maxed_preview["reason"], "max_uses");

    let (st, _, gone_bytes) =
        send_request(&app, Method::GET, &format!("/join/{spec_code}"), &[], None).await;
    assert_eq!(st, StatusCode::GONE);
    assert!(String::from_utf8_lossy(&gone_bytes).contains("Spectator Invite to Family Salawat"));

    // Existing spectator (Mom) opens valid member invite (uses 1/2) -> upgrades to 'member' and consumes use 2/2
    let (st, upgraded) = send_json(
        &app,
        Method::POST,
        &format!("/api/invites/{member_code}/join"),
        Some(&mom_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(upgraded["my_role"], "member");

    let (st, list_after) = send_json(&app, Method::GET, "/api/groups", Some(&admin_token), None).await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(list_after[0]["member_count"], 3);
    assert_eq!(list_after[0]["spectator_count"], 1);

    // Dad (spectator) tries to use now-exhausted member invite -> 409 Conflict
    let (st, _) = send_json(
        &app,
        Method::POST,
        &format!("/api/invites/{member_code}/join"),
        Some(&dad_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::CONFLICT);
}

#[tokio::test]
async fn spectator_excluded_from_leaderboard_winner_logs_and_reminders() {
    use chrono::TimeZone;

    let (state, app) = test_app_with_config(base_config());

    let (_, admin_auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "Zeyad", "email": "zeyad@example.com" })),
    )
    .await;
    let admin_token = admin_auth["token"].as_str().unwrap().to_string();
    let admin_id = admin_auth["user"]["id"].as_str().unwrap().to_string();

    let (_, member_auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "Omar", "email": "omar@example.com" })),
    )
    .await;
    let member_token = member_auth["token"].as_str().unwrap().to_string();

    let (_, pure_spec_auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "Mom Pure", "email": "mom-pure@example.com" })),
    )
    .await;
    let pure_spec_token = pure_spec_auth["token"].as_str().unwrap().to_string();
    let pure_spec_id = pure_spec_auth["user"]["id"].as_str().unwrap().to_string();

    let (_, active_spec_auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "Dad Solo", "email": "dad-solo@example.com" })),
    )
    .await;
    let active_spec_token = active_spec_auth["token"].as_str().unwrap().to_string();
    let active_spec_id = active_spec_auth["user"]["id"].as_str().unwrap().to_string();

    // Configure Amman location for Admin, Member, and Active Spectator (Pure Spectator stays unconfigured)
    for tok in [&admin_token, &member_token, &active_spec_token] {
        let (st, _) = send_json(
            &app,
            Method::PATCH,
            "/api/me/location",
            Some(tok),
            Some(json!({
                "latitude": 31.9500,
                "longitude": 35.9450,
                "timezone": "Asia/Amman",
                "calculation_method": "jordan_awqaf",
                "madhab": "shafi"
            })),
        )
        .await;
        assert_eq!(st, StatusCode::OK);
    }

    let (st, group) = send_json(
        &app,
        Method::POST,
        "/api/groups",
        Some(&admin_token),
        Some(json!({ "name": "Kids Circle", "timezone": "Asia/Amman" })),
    )
    .await;
    assert_eq!(st, StatusCode::CREATED);
    let group_id = group["id"].as_str().unwrap().to_string();

    let (_, mem_inv) = send_json(
        &app,
        Method::POST,
        &format!("/api/groups/{group_id}/invites"),
        Some(&admin_token),
        Some(json!({ "role": "member" })),
    )
    .await;
    let (st, _) = send_json(
        &app,
        Method::POST,
        &format!("/api/invites/{}/join", mem_inv["code"].as_str().unwrap()),
        Some(&member_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    let (_, spec_inv) = send_json(
        &app,
        Method::POST,
        &format!("/api/groups/{group_id}/invites"),
        Some(&admin_token),
        Some(json!({ "role": "spectator" })),
    )
    .await;
    let spec_code = spec_inv["code"].as_str().unwrap();
    for tok in [&pure_spec_token, &active_spec_token] {
        let (st, _) = send_json(
            &app,
            Method::POST,
            &format!("/api/invites/{spec_code}/join"),
            Some(tok),
            None,
        )
        .await;
        assert_eq!(st, StatusCode::OK);
    }

    // Active Spectator logs all 5 personal prayers on 2026-11-20 while participants have 0 logs
    log_day_prayers(&app, &active_spec_token, "2026-11-20", &[]).await;

    // Leaderboard MUST exclude both spectators, and winner_user_id MUST be null
    let (st, lb_zero) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}/leaderboard?month=2026-11"),
        Some(&pure_spec_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    let entries = lb_zero["entries"].as_array().unwrap();
    assert_eq!(entries.len(), 2);
    assert!(entries
        .iter()
        .all(|e| e["user_id"] != pure_spec_id && e["user_id"] != active_spec_id));
    assert!(lb_zero["winner_user_id"].is_null());

    // Logs MUST also be empty despite Active Spectator having 5 personal logs
    let (st, logs_zero) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}/leaderboard/logs?month=2026-11"),
        Some(&pure_spec_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(logs_zero["summary"]["total_logs"], 0);
    assert_eq!(logs_zero["items"].as_array().unwrap().len(), 0);

    // Filtering explicitly by ?user_id=<active_spectator_id> returns empty cleanly
    let (st, spec_filtered) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}/leaderboard/logs?month=2026-11&user_id={active_spec_id}"),
        Some(&admin_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(spec_filtered["summary"]["total_logs"], 0);
    assert_eq!(spec_filtered["items"].as_array().unwrap().len(), 0);

    // Admin logs Fajr -> Admin becomes winner, spectators still excluded from standings & logs
    let (_, sched) = send_json(
        &app,
        Method::GET,
        "/api/me/schedule?date=2026-11-20",
        Some(&admin_token),
        None,
    )
    .await;
    let fajr_start = sched["prayers"][0]["window_start"].as_str().unwrap();
    let (st, _) = send_json(
        &app,
        Method::POST,
        "/api/me/logs",
        Some(&admin_token),
        Some(json!({ "prayer_date": "2026-11-20", "prayer": "fajr", "prayed_at": fajr_start })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    let (st, lb_after) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}/leaderboard?month=2026-11"),
        Some(&active_spec_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(lb_after["entries"].as_array().unwrap().len(), 2);
    assert_eq!(lb_after["winner_user_id"], admin_id);

    let (st, logs_after) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}/leaderboard/logs?month=2026-11"),
        Some(&pure_spec_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(logs_after["summary"]["total_logs"], 1);
    assert_eq!(logs_after["items"][0]["user_id"], admin_id);

    // Pure spectator without location never receives prayer reminders even if enabled + subscribed
    state
        .db
        .with_conn(|conn| {
            conn.execute(
                "UPDATE users SET reminder_enabled = 1 WHERE id = ?1",
                rusqlite::params![pure_spec_id],
            )?;
            conn.execute(
                "INSERT INTO push_subscriptions (id, user_id, endpoint, p256dh, auth, created_at, updated_at)
                 VALUES ('ps-pure-spec', ?1, 'https://web.push.apple.com/Qpure', 'p256dh', 'auth', '2026-11-01T00:00:00Z', '2026-11-01T00:00:00Z')",
                rusqlite::params![pure_spec_id],
            )?;
            Ok(())
        })
        .unwrap();

    let check_time = Utc.with_ymd_and_hms(2026, 11, 20, 12, 0, 0).unwrap();
    let due = state
        .db
        .with_conn(|conn| collect_due_reminders(conn, check_time))
        .unwrap();
    assert!(
        !due.iter().any(|r| r.user_id == pure_spec_id),
        "pure spectator without location must never receive prayer reminders"
    );
}

#[tokio::test]
async fn spectator_leave_admin_succession_kick_and_role_switching() {
    let (state, app) = test_app_with_config(base_config());

    let mut tokens = Vec::new();
    let mut ids = Vec::new();
    for (name, email) in [
        ("Admin1", "admin1@example.com"),
        ("SpecEarly", "specearly@example.com"),
        ("MemberLater", "memberlater@example.com"),
        ("Spec2", "spec2@example.com"),
        ("Outsider", "outsider@example.com"),
    ] {
        let (st, auth) = send_json(
            &app,
            Method::POST,
            "/api/auth/dev",
            None,
            Some(json!({ "display_name": name, "email": email })),
        )
        .await;
        assert_eq!(st, StatusCode::OK);
        tokens.push(auth["token"].as_str().unwrap().to_string());
        ids.push(auth["user"]["id"].as_str().unwrap().to_string());
    }
    let (admin1_tok, spec_early_tok, member_later_tok, spec2_tok, outsider_tok) =
        (&tokens[0], &tokens[1], &tokens[2], &tokens[3], &tokens[4]);
    let (admin1_id, spec_early_id, member_later_id, _spec2_id, outsider_id) =
        (&ids[0], &ids[1], &ids[2], &ids[3], &ids[4]);

    // 1. Admin succession skips earlier-joined spectator for later-joined member
    let (st, g1) = send_json(
        &app,
        Method::POST,
        "/api/groups",
        Some(admin1_tok),
        Some(json!({ "name": "Succession Family", "timezone": "Asia/Amman" })),
    )
    .await;
    assert_eq!(st, StatusCode::CREATED);
    let g1_id = g1["id"].as_str().unwrap().to_string();

    let (_, spec_inv) = send_json(
        &app,
        Method::POST,
        &format!("/api/groups/{g1_id}/invites"),
        Some(admin1_tok),
        Some(json!({ "role": "spectator" })),
    )
    .await;
    let (_, mem_inv) = send_json(
        &app,
        Method::POST,
        &format!("/api/groups/{g1_id}/invites"),
        Some(admin1_tok),
        Some(json!({ "role": "member" })),
    )
    .await;

    // SpecEarly joins BEFORE MemberLater (force strictly earlier joined_at deterministically)
    let (st, _) = send_json(
        &app,
        Method::POST,
        &format!("/api/invites/{}/join", spec_inv["code"].as_str().unwrap()),
        Some(spec_early_tok),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = send_json(
        &app,
        Method::POST,
        &format!("/api/invites/{}/join", mem_inv["code"].as_str().unwrap()),
        Some(member_later_tok),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    state
        .db
        .with_conn(|conn| {
            conn.execute(
                "UPDATE group_members SET joined_at = '2026-01-01T00:00:01Z' WHERE group_id = ?1 AND user_id = ?2",
                rusqlite::params![g1_id, spec_early_id],
            )?;
            conn.execute(
                "UPDATE group_members SET joined_at = '2026-01-05T00:00:01Z' WHERE group_id = ?1 AND user_id = ?2",
                rusqlite::params![g1_id, member_later_id],
            )?;
            Ok(())
        })
        .unwrap();

    // Admin1 leaves -> MemberLater MUST be promoted to admin (NOT SpecEarly!)
    let (st, leave1) = send_json(
        &app,
        Method::POST,
        &format!("/api/groups/{g1_id}/leave"),
        Some(admin1_tok),
        Some(json!({})),
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(leave1["group_deleted"], false);
    assert_eq!(leave1["new_admin_user_id"], member_later_id.as_str());

    let (st, g1_check) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{g1_id}"),
        Some(spec_early_tok),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(g1_check["my_role"], "spectator");

    // 2. Spectator leaving preserves group
    let (st, _) = send_json(
        &app,
        Method::POST,
        &format!("/api/invites/{}/join", spec_inv["code"].as_str().unwrap()),
        Some(spec2_tok),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    let (st, spec2_leave) = send_json(
        &app,
        Method::POST,
        &format!("/api/groups/{g1_id}/leave"),
        Some(spec2_tok),
        Some(json!({})),
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(spec2_leave["ok"], true);
    assert_eq!(spec2_leave["group_deleted"], false);
    assert!(spec2_leave["new_admin_user_id"].is_null());

    let (st, _) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{g1_id}"),
        Some(spec2_tok),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::FORBIDDEN);

    // 3. New admin (MemberLater) kicks SpecEarly -> SpecEarly loses access immediately
    let (st, after_kick) = send_json(
        &app,
        Method::DELETE,
        &format!("/api/groups/{g1_id}/members/{spec_early_id}"),
        Some(member_later_tok),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(after_kick["members"].as_array().unwrap().len(), 1);

    for path in [
        format!("/api/groups/{g1_id}"),
        format!("/api/groups/{g1_id}/leaderboard"),
        format!("/api/groups/{g1_id}/leaderboard/logs"),
    ] {
        let (st, _) = send_json(&app, Method::GET, &path, Some(spec_early_tok), None).await;
        assert_eq!(st, StatusCode::FORBIDDEN);
    }

    // 4. Sole competing admin leaving while ONLY spectators remain deletes the group
    let (st, _) = send_json(
        &app,
        Method::POST,
        &format!("/api/invites/{}/join", spec_inv["code"].as_str().unwrap()),
        Some(spec_early_tok),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = send_json(
        &app,
        Method::POST,
        &format!("/api/invites/{}/join", spec_inv["code"].as_str().unwrap()),
        Some(spec2_tok),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    let (st, sole_admin_leave) = send_json(
        &app,
        Method::POST,
        &format!("/api/groups/{g1_id}/leave"),
        Some(member_later_tok),
        Some(json!({})),
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(sole_admin_leave["ok"], true);
    assert_eq!(sole_admin_leave["group_deleted"], true);
    assert!(sole_admin_leave["new_admin_user_id"].is_null());

    // Cascaded deletion: group returns 404 for both former admin and former spectators
    for tok in [member_later_tok, spec_early_tok, spec2_tok] {
        let (st, _) = send_json(
            &app,
            Method::GET,
            &format!("/api/groups/{g1_id}"),
            Some(tok),
            None,
        )
        .await;
        assert_eq!(st, StatusCode::NOT_FOUND);
    }

    // 5. PATCH /api/groups/{group_id}/members/{user_id}/role permissions, sole-admin 409, & log preservation
    let (st, _) = send_json(
        &app,
        Method::PATCH,
        "/api/me/location",
        Some(member_later_tok),
        Some(json!({
            "latitude": 31.9500,
            "longitude": 35.9450,
            "timezone": "Asia/Amman",
            "calculation_method": "jordan_awqaf",
            "madhab": "shafi"
        })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    let (_, m_sched) = send_json(
        &app,
        Method::GET,
        "/api/me/schedule?date=2026-11-21",
        Some(member_later_tok),
        None,
    )
    .await;
    let m_fajr_start = m_sched["prayers"][0]["window_start"].as_str().unwrap();
    let (st, _) = send_json(
        &app,
        Method::POST,
        "/api/me/logs",
        Some(member_later_tok),
        Some(json!({ "prayer_date": "2026-11-21", "prayer": "fajr", "prayed_at": m_fajr_start })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    let (st, g2) = send_json(
        &app,
        Method::POST,
        "/api/groups",
        Some(admin1_tok),
        Some(json!({ "name": "Role Switch Family", "timezone": "Asia/Amman" })),
    )
    .await;
    assert_eq!(st, StatusCode::CREATED);
    let g2_id = g2["id"].as_str().unwrap().to_string();

    let (_, g2_mem_inv) = send_json(
        &app,
        Method::POST,
        &format!("/api/groups/{g2_id}/invites"),
        Some(admin1_tok),
        Some(json!({ "role": "member" })),
    )
    .await;
    let (_, g2_spec_inv) = send_json(
        &app,
        Method::POST,
        &format!("/api/groups/{g2_id}/invites"),
        Some(admin1_tok),
        Some(json!({ "role": "spectator" })),
    )
    .await;

    let (st, _) = send_json(
        &app,
        Method::POST,
        &format!("/api/invites/{}/join", g2_mem_inv["code"].as_str().unwrap()),
        Some(member_later_tok),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    let (st, _) = send_json(
        &app,
        Method::POST,
        &format!("/api/invites/{}/join", g2_spec_inv["code"].as_str().unwrap()),
        Some(spec_early_tok),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    // Invalid roles -> 400
    for bad in ["admin", "superadmin", ""] {
        let (st, _) = send_json(
            &app,
            Method::PATCH,
            &format!("/api/groups/{g2_id}/members/{member_later_id}/role"),
            Some(admin1_tok),
            Some(json!({ "role": bad })),
        )
        .await;
        assert_eq!(st, StatusCode::BAD_REQUEST);
    }

    // Outsider -> 403
    let (st, _) = send_json(
        &app,
        Method::PATCH,
        &format!("/api/groups/{g2_id}/members/{member_later_id}/role"),
        Some(outsider_tok),
        Some(json!({ "role": "spectator" })),
    )
    .await;
    assert_eq!(st, StatusCode::FORBIDDEN);

    // Regular member cannot change another user's role -> 403
    let (st, _) = send_json(
        &app,
        Method::PATCH,
        &format!("/api/groups/{g2_id}/members/{spec_early_id}/role"),
        Some(member_later_tok),
        Some(json!({ "role": "member" })),
    )
    .await;
    assert_eq!(st, StatusCode::FORBIDDEN);

    // Admin targeting non-existent member -> 404
    let (st, _) = send_json(
        &app,
        Method::PATCH,
        &format!("/api/groups/{g2_id}/members/{outsider_id}/role"),
        Some(admin1_tok),
        Some(json!({ "role": "spectator" })),
    )
    .await;
    assert_eq!(st, StatusCode::NOT_FOUND);

    // Sole admin cannot self-demote to spectator or member -> 409 Conflict
    for role in ["spectator", "member"] {
        let (st, _) = send_json(
            &app,
            Method::PATCH,
            &format!("/api/groups/{g2_id}/members/{admin1_id}/role"),
            Some(admin1_tok),
            Some(json!({ "role": role })),
        )
        .await;
        assert_eq!(st, StatusCode::CONFLICT);
    }

    // Admin switches MemberLater -> spectator: removed from leaderboard, personal logs preserved!
    let (st, switched_to_spec) = send_json(
        &app,
        Method::PATCH,
        &format!("/api/groups/{g2_id}/members/{member_later_id}/role"),
        Some(admin1_tok),
        Some(json!({ "role": "spectator" })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    let m_entry = switched_to_spec["members"]
        .as_array()
        .unwrap()
        .iter()
        .find(|m| m["user_id"] == member_later_id.as_str())
        .unwrap();
    assert_eq!(m_entry["role"], "spectator");

    let (st, lb_hidden) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{g2_id}/leaderboard?month=2026-11"),
        Some(admin1_tok),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(lb_hidden["entries"].as_array().unwrap().len(), 1);
    assert_eq!(lb_hidden["entries"][0]["user_id"], admin1_id.as_str());

    // Personal prayer_logs and user_prayer_days are preserved
    let (st, my_logs) = send_json(
        &app,
        Method::GET,
        "/api/me/logs?month=2026-11",
        Some(member_later_tok),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(my_logs.as_array().unwrap().len(), 1);
    let upd_count: i64 = state
        .db
        .with_conn(|conn| {
            Ok(conn.query_row(
                "SELECT COUNT(*) FROM user_prayer_days WHERE user_id = ?1 AND prayer_date = '2026-11-21'",
                rusqlite::params![member_later_id],
                |r| r.get(0),
            )?)
        })
        .unwrap();
    assert_eq!(upd_count, 1);

    // MemberLater self-switches spectator -> member: immediately reappears on leaderboard with score!
    let (st, self_back) = send_json(
        &app,
        Method::PATCH,
        &format!("/api/groups/{g2_id}/members/{member_later_id}/role"),
        Some(member_later_tok),
        Some(json!({ "role": "member" })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(self_back["my_role"], "member");

    let (st, lb_restored) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{g2_id}/leaderboard?month=2026-11"),
        Some(member_later_tok),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(lb_restored["entries"].as_array().unwrap().len(), 2);
    assert_eq!(lb_restored["entries"][0]["user_id"], member_later_id.as_str());
    assert_eq!(lb_restored["entries"][0]["total_points"], 150);

    // Multi-admin check: add a second admin -> cannot demote other admin (403), CAN self-demote to spectator (200)
    state
        .db
        .with_conn(|conn| {
            conn.execute(
                "UPDATE group_members SET role = 'admin' WHERE group_id = ?1 AND user_id = ?2",
                rusqlite::params![g2_id, member_later_id],
            )?;
            Ok(())
        })
        .unwrap();

    let (st, _) = send_json(
        &app,
        Method::PATCH,
        &format!("/api/groups/{g2_id}/members/{member_later_id}/role"),
        Some(admin1_tok),
        Some(json!({ "role": "spectator" })),
    )
    .await;
    assert_eq!(st, StatusCode::FORBIDDEN);

    let (st, admin1_stepped_down) = send_json(
        &app,
        Method::PATCH,
        &format!("/api/groups/{g2_id}/members/{admin1_id}/role"),
        Some(admin1_tok),
        Some(json!({ "role": "spectator" })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(admin1_stepped_down["my_role"], "spectator");
}

#[tokio::test]
async fn leaderboard_today_prayer_slots_states_boundaries_timezones_unconfigured_and_privacy() {
    use chrono::TimeZone;
    use salawat_backend::routes::leaderboard::{
        compute_leaderboard_at, compute_leaderboard_logs_at, LeaderboardLogsQuery,
    };

    let (state, app) = test_app_with_config(base_config());

    let (_, amman_auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "Zeyad", "email": "zeyad-slots@example.com" })),
    )
    .await;
    let amman_token = amman_auth["token"].as_str().unwrap().to_string();
    let amman_uid = amman_auth["user"]["id"].as_str().unwrap().to_string();

    let (_, ny_auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "Layla", "email": "layla-slots@example.com" })),
    )
    .await;
    let ny_token = ny_auth["token"].as_str().unwrap().to_string();
    let ny_uid = ny_auth["user"]["id"].as_str().unwrap().to_string();

    let (_, uncfg_auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "Kareem", "email": "kareem-slots@example.com" })),
    )
    .await;
    let uncfg_token = uncfg_auth["token"].as_str().unwrap().to_string();
    let uncfg_uid = uncfg_auth["user"]["id"].as_str().unwrap().to_string();

    let (st, _) = send_json(
        &app,
        Method::PATCH,
        "/api/me/location",
        Some(&amman_token),
        Some(json!({
            "latitude": 31.9500,
            "longitude": 35.9450,
            "timezone": "Asia/Amman",
            "calculation_method": "jordan_awqaf",
            "madhab": "shafi"
        })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    let (st, _) = send_json(
        &app,
        Method::PATCH,
        "/api/me/location",
        Some(&ny_token),
        Some(json!({
            "latitude": 40.7128,
            "longitude": -74.0060,
            "timezone": "America/New_York",
            "calculation_method": "north_america",
            "madhab": "shafi"
        })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    let (st, group) = send_json(
        &app,
        Method::POST,
        "/api/groups",
        Some(&amman_token),
        Some(json!({ "name": "Slots Family", "timezone": "Asia/Amman" })),
    )
    .await;
    assert_eq!(st, StatusCode::CREATED);
    let group_id = group["id"].as_str().unwrap().to_string();

    let (_, inv) = send_json(
        &app,
        Method::POST,
        &format!("/api/groups/{group_id}/invites"),
        Some(&amman_token),
        Some(json!({})),
    )
    .await;
    let code = inv["code"].as_str().unwrap();
    for tok in [&ny_token, &uncfg_token] {
        let (st, _) = send_json(
            &app,
            Method::POST,
            &format!("/api/invites/{code}/join"),
            Some(tok),
            None,
        )
        .await;
        assert_eq!(st, StatusCode::OK);
    }

    // Load Amman's 2025-12-02 windows
    let (st, amman_sched) = send_json(
        &app,
        Method::GET,
        "/api/me/schedule?date=2025-12-02",
        Some(&amman_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    let prayers = amman_sched["prayers"].as_array().unwrap();
    let parse_ts = |idx: usize, field: &str| {
        DateTime::parse_from_rfc3339(prayers[idx][field].as_str().unwrap())
            .unwrap()
            .with_timezone(&Utc)
    };
    let fajr_start = parse_ts(0, "window_start");
    let fajr_end = parse_ts(0, "window_end");
    let dhuhr_end = parse_ts(1, "window_end");
    let asr_start = parse_ts(2, "window_start");
    let asr_end = parse_ts(2, "window_end");
    let maghrib_end = parse_ts(3, "window_end");
    let isha_end = parse_ts(4, "window_end");

    // 1. Exact boundary check (now == dhuhr_end == asr_start, no logs yet):
    //    Fajr -> missed, Dhuhr -> missed, Asr -> open, Maghrib -> upcoming, Isha -> upcoming
    assert_eq!(dhuhr_end, asr_start);
    let lb_boundary =
        compute_leaderboard_at(&state, &amman_uid, &group_id, Some("2025-12"), asr_start).unwrap();
    let amman_b = lb_boundary
        .entries
        .iter()
        .find(|e| e.user_id == amman_uid)
        .unwrap();
    let slots_b = amman_b.today_prayer_slots.as_ref().unwrap();
    assert_eq!(slots_b.len(), 5);
    assert_eq!(
        slots_b
            .iter()
            .map(|s| (s.prayer.as_str(), s.state.as_str()))
            .collect::<Vec<_>>(),
        vec![
            ("fajr", "missed"),
            ("dhuhr", "missed"),
            ("asr", "open"),
            ("maghrib", "upcoming"),
            ("isha", "upcoming"),
        ]
    );
    assert_eq!(slots_b[0].window_end.as_deref(), Some(fajr_end.to_rfc3339().as_str()));
    assert_eq!(slots_b[1].window_end.as_deref(), Some(dhuhr_end.to_rfc3339().as_str()));
    assert_eq!(slots_b[2].window_end.as_deref(), Some(asr_end.to_rfc3339().as_str()));
    assert_eq!(slots_b[3].window_end.as_deref(), Some(maghrib_end.to_rfc3339().as_str()));
    assert_eq!(slots_b[4].window_end.as_deref(), Some(isha_end.to_rfc3339().as_str()));

    // Unconfigured member has today_prayer_slots == None (omitted from JSON)
    let uncfg_b = lb_boundary
        .entries
        .iter()
        .find(|e| e.user_id == uncfg_uid)
        .unwrap();
    assert!(uncfg_b.today_prayer_slots.is_none());
    let uncfg_json = serde_json::to_value(uncfg_b).unwrap();
    assert!(uncfg_json.get("today_prayer_slots").is_none());

    // 2. Log mixed states on 2025-12-02 for Amman:
    //    - Fajr: on-time
    //    - Dhuhr: late same-day (+10m after dhuhr_end, before isha_end)
    //    - Asr: NOT logged (will be "open" during Asr window!)
    //    - Maghrib: NOT logged (will be "upcoming" during Asr window!)
    //    - Isha: logged later-day (+10m after isha_end -> timing_status = later_day)
    for (prayer, dt) in [
        ("fajr", fajr_start + Duration::minutes(5)),
        ("dhuhr", dhuhr_end + Duration::minutes(10)),
        ("isha", isha_end + Duration::minutes(10)),
    ] {
        let (st, _) = send_json(
            &app,
            Method::POST,
            "/api/me/logs",
            Some(&amman_token),
            Some(json!({
                "prayer_date": "2025-12-02",
                "prayer": prayer,
                "prayed_at": dt.to_rfc3339()
            })),
        )
        .await;
        assert_eq!(st, StatusCode::OK);
    }

    let during_asr = asr_start + Duration::minutes(15);
    let lb_mixed =
        compute_leaderboard_at(&state, &amman_uid, &group_id, Some("2025-12"), during_asr).unwrap();
    let amman_m = lb_mixed
        .entries
        .iter()
        .find(|e| e.user_id == amman_uid)
        .unwrap();
    let slots_m = amman_m.today_prayer_slots.as_ref().unwrap();
    assert_eq!(
        slots_m
            .iter()
            .map(|s| (s.prayer.as_str(), s.state.as_str()))
            .collect::<Vec<_>>(),
        vec![
            ("fajr", "on_time"),
            ("dhuhr", "late"),
            ("asr", "open"),
            ("maghrib", "upcoming"),
            ("isha", "later_day"),
        ]
    );

    // Ensure today_prayers still matches /leaderboard/logs byte-for-byte
    let logs_resp = compute_leaderboard_logs_at(
        &state,
        &amman_uid,
        &group_id,
        &LeaderboardLogsQuery {
            month: Some("2025-12".to_string()),
            date: Some("2025-12-02".to_string()),
            user_id: Some(amman_uid.clone()),
            ..Default::default()
        },
        during_asr,
    )
    .unwrap();
    let mut expected_items = logs_resp.items;
    expected_items.sort_by_key(|i| i.prayer);
    assert_eq!(amman_m.today_prayers, expected_items);

    // 3. Past month & month-boundary split -> today_prayer_slots is None (omitted)
    let lb_past =
        compute_leaderboard_at(&state, &amman_uid, &group_id, Some("2025-11"), during_asr).unwrap();
    for e in &lb_past.entries {
        assert!(e.today_prayer_slots.is_none());
        assert!(serde_json::to_value(e).unwrap().get("today_prayer_slots").is_none());
    }

    // At 2025-12-01 04:00 UTC: Amman is on 2025-12-01 (slots Some), NY is still on 2025-11-30 (slots None for Dec)
    let split_now = Utc.with_ymd_and_hms(2025, 12, 1, 4, 0, 0).unwrap();
    let lb_split =
        compute_leaderboard_at(&state, &amman_uid, &group_id, Some("2025-12"), split_now).unwrap();
    let amman_sp = lb_split.entries.iter().find(|e| e.user_id == amman_uid).unwrap();
    let ny_sp = lb_split.entries.iter().find(|e| e.user_id == ny_uid).unwrap();
    assert!(amman_sp.today_prayer_slots.is_some());
    assert!(ny_sp.today_prayer_slots.is_none());

    // 4. Privacy audit on deterministic & HTTP leaderboard payloads with today_prayer_slots
    let (st, http_lb) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}/leaderboard"),
        Some(&ny_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    let forbidden = [
        "email",
        "latitude",
        "longitude",
        "calculation_method",
        "madhab",
        "auth_user_id",
        "google_sub",
    ];
    let det_val = serde_json::to_value(&lb_mixed).unwrap();
    for payload in [&det_val, &http_lb] {
        assert_no_forbidden_keys(payload, &forbidden);
        let raw = payload.to_string();
        assert!(!raw.contains("zeyad-slots@example.com"));
        assert!(!raw.contains("layla-slots@example.com"));
        assert!(!raw.contains("kareem-slots@example.com"));
    }
}

#[tokio::test]
async fn leaderboard_historical_day_and_month_snapshots_streaks_slots_and_validation() {
    use chrono::TimeZone;
    use chrono_tz::Asia;
    use salawat_backend::models::StreakStatus;
    use salawat_backend::routes::leaderboard::{
        compute_leaderboard_for_query_at, compute_leaderboard_logs_at, LeaderboardLogsQuery,
        LeaderboardQuery,
    };

    let (state, app) = test_app_with_config(base_config());

    // 1. Create 3 competing members (Amman, New York, unconfigured), 1 spectator, and 1 outsider
    let create_user = |name: &'static str, email: &'static str| {
        let app = app.clone();
        async move {
            let (st, auth) = send_json(
                &app,
                Method::POST,
                "/api/auth/dev",
                None,
                Some(json!({ "display_name": name, "email": email })),
            )
            .await;
            assert_eq!(st, StatusCode::OK);
            (
                auth["token"].as_str().unwrap().to_string(),
                auth["user"]["id"].as_str().unwrap().to_string(),
            )
        }
    };

    let (amman_token, amman_uid) = create_user("Zeyad", "zeyad-hist@example.com").await;
    let (ny_token, ny_uid) = create_user("Layla", "layla-hist@example.com").await;
    let (uncfg_token, uncfg_uid) = create_user("Kareem", "kareem-hist@example.com").await;
    let (spec_token, spec_uid) = create_user("Mom", "mom-hist@example.com").await;
    let (outsider_token, _) = create_user("Outsider", "outsider-hist@example.com").await;

    let (st, _) = send_json(
        &app,
        Method::PATCH,
        "/api/me/location",
        Some(&amman_token),
        Some(json!({
            "latitude": 31.9500,
            "longitude": 35.9450,
            "timezone": "Asia/Amman",
            "calculation_method": "jordan_awqaf",
            "madhab": "shafi"
        })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    let (st, _) = send_json(
        &app,
        Method::PATCH,
        "/api/me/location",
        Some(&ny_token),
        Some(json!({
            "latitude": 40.7128,
            "longitude": -74.0060,
            "timezone": "America/New_York",
            "calculation_method": "north_america",
            "madhab": "shafi"
        })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    let (st, group) = send_json(
        &app,
        Method::POST,
        "/api/groups",
        Some(&amman_token),
        Some(json!({ "name": "History Family", "timezone": "Asia/Amman" })),
    )
    .await;
    assert_eq!(st, StatusCode::CREATED);
    let group_id = group["id"].as_str().unwrap().to_string();

    let (_, member_inv) = send_json(
        &app,
        Method::POST,
        &format!("/api/groups/{group_id}/invites"),
        Some(&amman_token),
        Some(json!({})),
    )
    .await;
    let member_code = member_inv["code"].as_str().unwrap();
    for tok in [&ny_token, &uncfg_token] {
        let (st, _) = send_json(
            &app,
            Method::POST,
            &format!("/api/invites/{member_code}/join"),
            Some(tok),
            None,
        )
        .await;
        assert_eq!(st, StatusCode::OK);
    }

    let (_, spec_inv) = send_json(
        &app,
        Method::POST,
        &format!("/api/groups/{group_id}/invites"),
        Some(&amman_token),
        Some(json!({ "role": "spectator" })),
    )
    .await;
    let spec_code = spec_inv["code"].as_str().unwrap();
    let (st, _) = send_json(
        &app,
        Method::POST,
        &format!("/api/invites/{spec_code}/join"),
        Some(&spec_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    // 2. Seed past month (2025-11) with a lead reversal between Nov 29 and Nov 30:
    //    - Sat 2025-11-29: Zeyad completes 5/5 on-time (600 pts);
    //                      Layla logs Fajr on-time (150), Dhuhr late same-day (0), skips Asr/Maghrib/Isha (150 pts)
    //    - Sun 2025-11-30: Zeyad logs 0 prayers; Layla completes 5/5 on-time (600 pts -> 750 cumulative!)
    log_day_prayers(&app, &amman_token, "2025-11-29", &[]).await;
    log_day_prayers(
        &app,
        &ny_token,
        "2025-11-29",
        &[
            ("dhuhr", "late_same_day"),
            ("asr", "skip"),
            ("maghrib", "skip"),
            ("isha", "skip"),
        ],
    )
    .await;
    log_day_prayers(&app, &ny_token, "2025-11-30", &[]).await;

    // 3. Seed current month (2025-12, viewed at now = 2025-12-10 12:00 UTC -> group_today = 2025-12-10):
    //    - Sun 2025-12-07: Zeyad 5/5 on-time (600 pts, streak=1, 1.0x); Layla 5/5 on-time (600 pts)
    //    - Mon 2025-12-08: Zeyad 5/5 on-time (825 + 50 = 875 pts, cum=1475, streak=2, 1.5x);
    //                      Layla 5/5 on-time (875 pts, cum=1475, streak=2, 1.5x)
    //    - Tue 2025-12-09: Zeyad logs Fajr on-time (150*1.6 = 240), Dhuhr late same-day (0),
    //                      Asr later-day (0), skips Maghrib & Isha -> breaks Zeyad's streak! (cum=1715)
    //                      Layla logs Fajr..Maghrib on-time (no Isha yet so we can test western-tz open Isha!)
    //    - Wed 2025-12-10: Zeyad logs Fajr on-time (150 at 1.0x since Tue broke streak -> cum=1865)
    log_day_prayers(&app, &amman_token, "2025-12-07", &[]).await;
    log_day_prayers(&app, &amman_token, "2025-12-08", &[]).await;
    log_day_prayers(
        &app,
        &amman_token,
        "2025-12-09",
        &[
            ("dhuhr", "late_same_day"),
            ("asr", "2025-12-10T10:00:00Z"),
            ("maghrib", "skip"),
            ("isha", "skip"),
        ],
    )
    .await;
    log_day_prayers(
        &app,
        &amman_token,
        "2025-12-10",
        &[
            ("dhuhr", "skip"),
            ("asr", "skip"),
            ("maghrib", "skip"),
            ("isha", "skip"),
        ],
    )
    .await;

    log_day_prayers(&app, &ny_token, "2025-12-07", &[]).await;
    log_day_prayers(&app, &ny_token, "2025-12-08", &[]).await;
    log_day_prayers(&app, &ny_token, "2025-12-09", &[("isha", "skip")]).await;

    let dec10_midday = Utc.with_ymd_and_hms(2025, 12, 10, 12, 0, 0).unwrap();

    // 4a. Default request (no date, no month) -> Live Today (2025-12-10)
    let lb_default = compute_leaderboard_for_query_at(
        &state,
        &amman_uid,
        &group_id,
        &LeaderboardQuery::default(),
        dec10_midday,
    )
    .unwrap();
    assert_eq!(lb_default.month, "2025-12");
    assert_eq!(lb_default.as_of_date, "2025-12-10");
    assert!(!lb_default.is_month_complete);
    assert!(!lb_default.is_historical_snapshot);
    assert_eq!(lb_default.entries.len(), 3); // Spectator excluded
    assert!(lb_default.entries.iter().all(|e| e.user_id != spec_uid));
    let amman_live = lb_default.entries.iter().find(|e| e.user_id == amman_uid).unwrap();
    assert_eq!(amman_live.total_points, 1865); // 600 + 875 + 240 + 150
    assert_eq!(amman_live.active_streak, 0); // Broken on Dec 9!
    assert_eq!(amman_live.streak_status, StreakStatus::Inactive);
    assert_eq!(amman_live.weekly_multiplier_pct, 100);

    // 4b. ?date=2025-12-08 (earlier day in current month):
    //     Must return cumulative points through Dec 8 ONLY (no Dec 9/10 leakage),
    //     is_historical_snapshot = true, historical streak = 2 (Active, 150%), and 5 daily slots!
    let lb_dec8 = compute_leaderboard_for_query_at(
        &state,
        &amman_uid,
        &group_id,
        &LeaderboardQuery {
            month: None,
            date: Some("2025-12-08".to_string()),
        },
        dec10_midday,
    )
    .unwrap();
    assert_eq!(lb_dec8.month, "2025-12");
    assert_eq!(lb_dec8.as_of_date, "2025-12-08");
    assert!(!lb_dec8.is_month_complete);
    assert!(lb_dec8.is_historical_snapshot);
    let amman_dec8 = lb_dec8.entries.iter().find(|e| e.user_id == amman_uid).unwrap();
    assert_eq!(amman_dec8.total_points, 1475); // 600 (Dec 7) + 875 (Dec 8) — NO Dec 9 or Dec 10!
    assert_eq!(amman_dec8.prayers_logged, 10);
    assert_eq!(amman_dec8.completed_days_count, 2);
    assert_eq!(amman_dec8.day_completion_bonus_points, 100);
    assert_eq!(amman_dec8.active_streak, 2);
    assert_eq!(amman_dec8.streak_status, StreakStatus::Active);
    assert_eq!(amman_dec8.weekly_multiplier_pct, 150);
    assert_eq!(amman_dec8.today_prayer_date.as_deref(), Some("2025-12-08"));
    assert_eq!(amman_dec8.today_prayers.len(), 5);
    let amman_dec8_slots = amman_dec8.today_prayer_slots.as_ref().unwrap();
    assert_eq!(amman_dec8_slots.len(), 5);
    assert!(amman_dec8_slots.iter().all(|s| s.state == "on_time"));

    // Unconfigured member still has None slots/date on historical snapshot
    let uncfg_dec8 = lb_dec8.entries.iter().find(|e| e.user_id == uncfg_uid).unwrap();
    assert_eq!(uncfg_dec8.today_prayer_date, None);
    assert!(uncfg_dec8.today_prayers.is_empty());
    assert!(uncfg_dec8.today_prayer_slots.is_none());

    // 4c. ?date=2025-12-09 (incomplete day with mixed OnTime / Late / LaterDay / Missed):
    //     Verifies incomplete user_prayer_days fetch + byte-for-byte parity with /leaderboard/logs!
    let lb_dec9 = compute_leaderboard_for_query_at(
        &state,
        &amman_uid,
        &group_id,
        &LeaderboardQuery {
            month: Some("2025-12".to_string()),
            date: Some("2025-12-09".to_string()),
        },
        dec10_midday,
    )
    .unwrap();
    assert_eq!(lb_dec9.as_of_date, "2025-12-09");
    assert!(lb_dec9.is_historical_snapshot);
    assert!(!lb_dec9.is_month_complete);
    let amman_dec9 = lb_dec9.entries.iter().find(|e| e.user_id == amman_uid).unwrap();
    assert_eq!(amman_dec9.total_points, 1715); // 1475 + 240 (NO Dec 10 Fajr!)
    assert_eq!(amman_dec9.completed_days_count, 2);
    assert_eq!(amman_dec9.active_streak, 0);
    assert_eq!(amman_dec9.streak_status, StreakStatus::Inactive);
    assert_eq!(amman_dec9.weekly_multiplier_pct, 100);
    assert_eq!(amman_dec9.today_prayer_date.as_deref(), Some("2025-12-09"));
    assert_eq!(amman_dec9.today_prayers.len(), 3);
    assert_eq!(
        amman_dec9
            .today_prayer_slots
            .as_ref()
            .unwrap()
            .iter()
            .map(|s| (s.prayer.as_str(), s.state.as_str()))
            .collect::<Vec<_>>(),
        vec![
            ("fajr", "on_time"),
            ("dhuhr", "late"),
            ("asr", "later_day"),
            ("maghrib", "missed"),
            ("isha", "missed"),
        ]
    );
    let logs_dec9 = compute_leaderboard_logs_at(
        &state,
        &amman_uid,
        &group_id,
        &LeaderboardLogsQuery {
            month: Some("2025-12".to_string()),
            date: Some("2025-12-09".to_string()),
            user_id: Some(amman_uid.clone()),
            ..Default::default()
        },
        dec10_midday,
    )
    .unwrap();
    let mut expected_dec9 = logs_dec9.items;
    expected_dec9.sort_by_key(|i| i.prayer);
    assert_eq!(amman_dec9.today_prayers, expected_dec9);

    // 4d. Western timezone still open on yesterday (`2025-12-09` viewed at `2025-12-10 04:00 UTC`):
    //     Amman is 07:00 Dec 10 (Dec 9 closed -> Missed, streak 0),
    //     NY is 23:00 Dec 9 (Dec 9 Isha STILL OPEN -> "open", streak still held at 2 / 160%!).
    let dec10_early = Utc.with_ymd_and_hms(2025, 12, 10, 4, 0, 0).unwrap();
    let lb_dec9_tz = compute_leaderboard_for_query_at(
        &state,
        &amman_uid,
        &group_id,
        &LeaderboardQuery {
            month: None,
            date: Some("2025-12-09".to_string()),
        },
        dec10_early,
    )
    .unwrap();
    assert!(lb_dec9_tz.is_historical_snapshot);
    let ny_dec9_open = lb_dec9_tz.entries.iter().find(|e| e.user_id == ny_uid).unwrap();
    assert_eq!(ny_dec9_open.active_streak, 2);
    assert_eq!(ny_dec9_open.streak_status, StreakStatus::Active);
    assert_eq!(ny_dec9_open.weekly_multiplier_pct, 160);
    assert_eq!(
        ny_dec9_open
            .today_prayer_slots
            .as_ref()
            .unwrap()
            .iter()
            .map(|s| (s.prayer.as_str(), s.state.as_str()))
            .collect::<Vec<_>>(),
        vec![
            ("fajr", "on_time"),
            ("dhuhr", "on_time"),
            ("asr", "on_time"),
            ("maghrib", "on_time"),
            ("isha", "open"),
        ]
    );

    // 5a. ?date=2025-11-29 (second-to-last day of past month):
    //     is_month_complete = false, is_historical_snapshot = true, Zeyad leads 600 vs 150 + daily slots!
    let lb_nov29 = compute_leaderboard_for_query_at(
        &state,
        &spec_uid, // Spectator can also inspect historical snapshots!
        &group_id,
        &LeaderboardQuery {
            month: None,
            date: Some("2025-11-29".to_string()),
        },
        dec10_midday,
    )
    .unwrap();
    assert_eq!(lb_nov29.month, "2025-11");
    assert_eq!(lb_nov29.as_of_date, "2025-11-29");
    assert!(!lb_nov29.is_month_complete);
    assert!(lb_nov29.is_historical_snapshot);
    assert_eq!(lb_nov29.winner_user_id.as_deref(), Some(amman_uid.as_str()));
    assert_eq!(lb_nov29.entries[0].user_id, amman_uid);
    assert_eq!(lb_nov29.entries[0].total_points, 600);
    assert_eq!(lb_nov29.entries[0].active_streak, 1);
    assert_eq!(lb_nov29.entries[0].today_prayer_date.as_deref(), Some("2025-11-29"));
    assert!(lb_nov29.entries[0].today_prayer_slots.is_some());
    assert_eq!(lb_nov29.entries[1].user_id, ny_uid);
    assert_eq!(lb_nov29.entries[1].total_points, 150);
    assert_eq!(lb_nov29.entries[1].active_streak, 0);
    assert_eq!(
        lb_nov29.entries[1]
            .today_prayer_slots
            .as_ref()
            .unwrap()
            .iter()
            .map(|s| (s.prayer.as_str(), s.state.as_str()))
            .collect::<Vec<_>>(),
        vec![
            ("fajr", "on_time"),
            ("dhuhr", "late"),
            ("asr", "missed"),
            ("maghrib", "missed"),
            ("isha", "missed"),
        ]
    );

    // 5b. ?date=2025-11-30 (last day of completed past month):
    //     is_month_complete = true, is_historical_snapshot = false, Layla overtakes 750 vs 600, slots = None!
    let lb_nov30 = compute_leaderboard_for_query_at(
        &state,
        &amman_uid,
        &group_id,
        &LeaderboardQuery {
            month: None,
            date: Some("2025-11-30".to_string()),
        },
        dec10_midday,
    )
    .unwrap();
    assert_eq!(lb_nov30.month, "2025-11");
    assert_eq!(lb_nov30.as_of_date, "2025-11-30");
    assert!(lb_nov30.is_month_complete);
    assert!(!lb_nov30.is_historical_snapshot);
    assert_eq!(lb_nov30.winner_user_id.as_deref(), Some(ny_uid.as_str()));
    assert_eq!(lb_nov30.entries[0].user_id, ny_uid);
    assert_eq!(lb_nov30.entries[0].total_points, 750);
    assert_eq!(lb_nov30.entries[1].user_id, amman_uid);
    assert_eq!(lb_nov30.entries[1].total_points, 600);
    for e in &lb_nov30.entries {
        assert!(e.today_prayer_slots.is_none());
    }

    // 5c. Backwards compatibility: ?month=2025-11 (without date) matches ?date=2025-11-30 identically
    let lb_nov_month = compute_leaderboard_for_query_at(
        &state,
        &amman_uid,
        &group_id,
        &LeaderboardQuery {
            month: Some("2025-11".to_string()),
            date: None,
        },
        dec10_midday,
    )
    .unwrap();
    assert_eq!(lb_nov_month.month, "2025-11");
    assert_eq!(lb_nov_month.as_of_date, "2025-11-30");
    assert!(lb_nov_month.is_month_complete);
    assert!(!lb_nov_month.is_historical_snapshot);
    assert_eq!(lb_nov_month.winner_user_id, lb_nov30.winner_user_id);
    assert_eq!(lb_nov_month.entries[0].total_points, 750);
    assert_eq!(lb_nov_month.entries[1].total_points, 600);

    // 6. End-to-end HTTP checks (default, past snapshot, finalized past month, future 400, mismatch 400, auth 403, privacy)
    let group_today = Utc::now().with_timezone(&Asia::Amman).date_naive();
    let group_today_str = group_today.format("%Y-%m-%d").to_string();
    let tomorrow_str = (group_today + Duration::days(1))
        .format("%Y-%m-%d")
        .to_string();

    let (st, http_default) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}/leaderboard"),
        Some(&amman_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(http_default["as_of_date"], group_today_str);
    assert_eq!(http_default["is_historical_snapshot"], false);
    assert_eq!(http_default["is_month_complete"], false);

    // Future date -> 400 Bad Request
    let (st, err_future) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}/leaderboard?date={tomorrow_str}"),
        Some(&amman_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::BAD_REQUEST);
    assert!(
        err_future["error"]
            .as_str()
            .unwrap_or("")
            .contains("future"),
        "expected future-date error message, got {err_future}"
    );

    // Invalid date format -> 400 Bad Request
    for bad_date in ["2025-2-5", "not-a-date", "2025-02-29"] {
        let (st, _) = send_json(
            &app,
            Method::GET,
            &format!("/api/groups/{group_id}/leaderboard?date={bad_date}"),
            Some(&amman_token),
            None,
        )
        .await;
        assert_eq!(st, StatusCode::BAD_REQUEST, "expected 400 for date={bad_date}");
    }

    // Mismatched month & date -> 400 Bad Request
    let (st, err_mismatch) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}/leaderboard?month=2025-11&date=2025-12-01"),
        Some(&amman_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::BAD_REQUEST);
    assert!(
        err_mismatch["error"]
            .as_str()
            .unwrap_or("")
            .contains("requested month"),
        "expected mismatch error message, got {err_mismatch}"
    );

    // Outsider gets 403 Forbidden even when passing a future date (auth checked before date validation)
    let (st, _) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}/leaderboard?date={tomorrow_str}"),
        Some(&outsider_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::FORBIDDEN);

    // Historical past-month snapshot over HTTP + privacy audit
    let (st, http_nov29) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}/leaderboard?date=2025-11-29"),
        Some(&spec_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(http_nov29["month"], "2025-11");
    assert_eq!(http_nov29["as_of_date"], "2025-11-29");
    assert_eq!(http_nov29["is_historical_snapshot"], true);
    assert_eq!(http_nov29["is_month_complete"], false);
    assert_eq!(http_nov29["entries"][0]["total_points"], 600);
    assert_eq!(http_nov29["entries"][1]["total_points"], 150);

    let (st, http_nov30) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}/leaderboard?date=2025-11-30"),
        Some(&amman_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(http_nov30["as_of_date"], "2025-11-30");
    assert_eq!(http_nov30["is_historical_snapshot"], false);
    assert_eq!(http_nov30["is_month_complete"], true);
    assert_eq!(http_nov30["entries"][0]["total_points"], 750);

    let (st, http_nov_legacy) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}/leaderboard?month=2025-11"),
        Some(&amman_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(http_nov_legacy["as_of_date"], "2025-11-30");
    assert_eq!(http_nov_legacy["is_historical_snapshot"], false);
    assert_eq!(http_nov_legacy["is_month_complete"], true);
    assert_eq!(http_nov_legacy["entries"][0]["total_points"], 750);

    let forbidden = [
        "email",
        "latitude",
        "longitude",
        "calculation_method",
        "madhab",
        "auth_user_id",
        "google_sub",
    ];
    for payload in [&http_nov29, &http_nov30] {
        assert_no_forbidden_keys(payload, &forbidden);
        let raw = payload.to_string();
        assert!(!raw.contains("zeyad-hist@example.com"));
        assert!(!raw.contains("layla-hist@example.com"));
        assert!(!raw.contains("kareem-hist@example.com"));
        assert!(!raw.contains("mom-hist@example.com"));
    }
}

#[tokio::test]
async fn spectator_prayer_alerts_crud_combining_upcoming_check_and_role_cleanup() {
    let (state, app) = test_app_with_config(base_config());

    // Create 3 participants (Ahmad, Omar, Zaid) and 1 spectator (Parent)
    let (_, ahmad_auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "Ahmad", "email": "ahmad-spec@example.com" })),
    )
    .await;
    let ahmad_token = ahmad_auth["token"].as_str().unwrap().to_string();
    let ahmad_id = ahmad_auth["user"]["id"].as_str().unwrap().to_string();

    let (_, omar_auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "Omar", "email": "omar-spec@example.com" })),
    )
    .await;
    let omar_token = omar_auth["token"].as_str().unwrap().to_string();
    let omar_id = omar_auth["user"]["id"].as_str().unwrap().to_string();

    let (_, zaid_auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "Zaid", "email": "zaid-spec@example.com" })),
    )
    .await;
    let zaid_token = zaid_auth["token"].as_str().unwrap().to_string();
    let zaid_id = zaid_auth["user"]["id"].as_str().unwrap().to_string();

    let (_, parent_auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "Parent", "email": "parent-spec@example.com" })),
    )
    .await;
    let parent_token = parent_auth["token"].as_str().unwrap().to_string();
    let parent_id = parent_auth["user"]["id"].as_str().unwrap().to_string();

    // Configure identical Amman prayer locations for all 3 children (parent stays unconfigured)
    for tok in [&ahmad_token, &omar_token, &zaid_token] {
        let (st, _) = send_json(
            &app,
            Method::PATCH,
            "/api/me/location",
            Some(tok),
            Some(json!({
                "latitude": 31.95,
                "longitude": 35.945,
                "timezone": "Asia/Amman",
                "calculation_method": "jordan_awqaf",
                "madhab": "shafi"
            })),
        )
        .await;
        assert_eq!(st, StatusCode::OK);
    }

    // Ahmad creates Family group
    let (st, grp) = send_json(
        &app,
        Method::POST,
        "/api/groups",
        Some(&ahmad_token),
        Some(json!({ "name": "Family", "timezone": "Asia/Amman" })),
    )
    .await;
    assert_eq!(st, StatusCode::CREATED);
    let group_id = grp["id"].as_str().unwrap().to_string();

    // Invite Omar & Zaid as members, Parent as spectator
    let (st, mem_inv) = send_json(
        &app,
        Method::POST,
        &format!("/api/groups/{group_id}/invites"),
        Some(&ahmad_token),
        Some(json!({ "role": "member" })),
    )
    .await;
    assert_eq!(st, StatusCode::CREATED);
    let mem_code = mem_inv["code"].as_str().unwrap().to_string();

    for tok in [&omar_token, &zaid_token] {
        let (st, _) = send_json(
            &app,
            Method::POST,
            &format!("/api/invites/{mem_code}/join"),
            Some(tok),
            Some(json!({})),
        )
        .await;
        assert_eq!(st, StatusCode::OK);
    }

    let (st, spec_inv) = send_json(
        &app,
        Method::POST,
        &format!("/api/groups/{group_id}/invites"),
        Some(&ahmad_token),
        Some(json!({ "role": "spectator" })),
    )
    .await;
    assert_eq!(st, StatusCode::CREATED);
    let spec_code = spec_inv["code"].as_str().unwrap().to_string();

    let (st, _) = send_json(
        &app,
        Method::POST,
        &format!("/api/invites/{spec_code}/join"),
        Some(&parent_token),
        Some(json!({})),
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    // Non-spectator (Ahmad) sees empty spectated groups and gets 403 on PATCH
    let (st, ahmad_alerts) = send_json(
        &app,
        Method::GET,
        "/api/me/spectator-alerts",
        Some(&ahmad_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(ahmad_alerts["groups"].as_array().unwrap().len(), 0);

    let (st, _) = send_json(
        &app,
        Method::PATCH,
        &format!("/api/me/spectator-alerts/groups/{group_id}"),
        Some(&ahmad_token),
        Some(json!({ "enabled": true })),
    )
    .await;
    assert_eq!(st, StatusCode::FORBIDDEN);

    // Parent sees Family group with default enabled=false, 15m, all 3 children watched
    let (st, initial) = send_json(
        &app,
        Method::GET,
        "/api/me/spectator-alerts",
        Some(&parent_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(initial["groups"].as_array().unwrap().len(), 1);
    assert_eq!(initial["groups"][0]["enabled"], false);
    assert_eq!(initial["groups"][0]["minutes_before_end"], 15);
    assert_eq!(
        initial["groups"][0]["participants"].as_array().unwrap().len(),
        3
    );
    assert!(initial["groups"][0]["participants"]
        .as_array()
        .unwrap()
        .iter()
        .all(|p| p["watched"] == true && p["location_configured"] == true));

    // Subscribing push with enable_personal_reminders=false MUST NOT enable personal reminders
    let valid_p256dh =
        "BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4";
    let valid_auth = "BTBZMqHH6r4Tts7J_aSIgg";
    let (st, _) = send_json(
        &app,
        Method::POST,
        "/api/me/push-subscriptions",
        Some(&parent_token),
        Some(json!({
            "endpoint": "https://web.push.apple.com/QparentSpec",
            "keys": { "p256dh": valid_p256dh, "auth": valid_auth },
            "enable_personal_reminders": false
        })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    let (st, parent_personal_rem) = send_json(
        &app,
        Method::GET,
        "/api/me/reminders",
        Some(&parent_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(parent_personal_rem["enabled"], false);

    // Validation rejects out-of-range minutes_before_end
    for bad in [0, 121] {
        let (st, _) = send_json(
            &app,
            Method::PATCH,
            &format!("/api/me/spectator-alerts/groups/{group_id}"),
            Some(&parent_token),
            Some(json!({ "minutes_before_end": bad })),
        )
        .await;
        assert_eq!(st, StatusCode::BAD_REQUEST);
    }

    // Enable spectator alerts (20m lead) and mute Zaid
    let (st, updated) = send_json(
        &app,
        Method::PATCH,
        &format!("/api/me/spectator-alerts/groups/{group_id}"),
        Some(&parent_token),
        Some(json!({
            "enabled": true,
            "minutes_before_end": 20,
            "muted_participant_ids": [zaid_id]
        })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(updated["enabled"], true);
    assert_eq!(updated["minutes_before_end"], 20);
    let watched_names: Vec<&str> = updated["participants"]
        .as_array()
        .unwrap()
        .iter()
        .filter(|p| p["watched"] == true)
        .map(|p| p["display_name"].as_str().unwrap())
        .collect();
    assert_eq!(watched_names, vec!["Ahmad", "Omar"]);

    // GET /api/me/spectator-alerts/upcoming combines Ahmad & Omar (excludes muted Zaid)
    let (st, upcoming) = send_json(
        &app,
        Method::GET,
        "/api/me/spectator-alerts/upcoming?days=3",
        Some(&parent_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    let alerts_arr = upcoming["alerts"].as_array().unwrap();
    assert!(!alerts_arr.is_empty());
    let first = &alerts_arr[0];
    assert_eq!(first["group_id"], group_id);
    assert_eq!(first["minutes_before_end"], 20);
    let first_names: Vec<&str> = first["participants"]
        .as_array()
        .unwrap()
        .iter()
        .map(|p| p["display_name"].as_str().unwrap())
        .collect();
    assert_eq!(first_names, vec!["Ahmad", "Omar"]);

    // Scheduler collects combined alert for that exact window
    let first_end = DateTime::parse_from_rfc3339(first["window_end"].as_str().unwrap())
        .unwrap()
        .with_timezone(&Utc);
    let first_date = first["prayer_date"].as_str().unwrap().to_string();
    let first_prayer = first["prayer"].as_str().unwrap().to_string();
    let due = state
        .db
        .with_conn(|conn| collect_due_spectator_alerts(conn, first_end - Duration::minutes(15)))
        .unwrap();
    assert_eq!(due.len(), 1);
    assert_eq!(due[0].prayer_date, first_date);
    assert_eq!(due[0].prayer.as_str(), first_prayer);
    let push_payload = build_spectator_alert_payload(&due[0]);
    assert_eq!(push_payload.kind.as_deref(), Some("spectator_alert"));
    assert!(push_payload
        .title
        .starts_with("Ahmad & Omar haven't prayed "));
    assert_eq!(
        push_payload.url,
        format!("/?tab=leaderboard&group={group_id}")
    );

    // Live /check endpoint returns Ahmad & Omar (ignoring muted Zaid even if requested)
    let past_date = "2025-12-18";
    let (st, ahmad_past_sched) = send_json(
        &app,
        Method::GET,
        &format!("/api/me/schedule?date={past_date}"),
        Some(&ahmad_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    let past_asr_start = DateTime::parse_from_rfc3339(
        ahmad_past_sched["prayers"][2]["window_start"]
            .as_str()
            .unwrap(),
    )
    .unwrap()
    .with_timezone(&Utc);

    let (st, check1) = send_json(
        &app,
        Method::GET,
        &format!(
            "/api/me/spectator-alerts/check?group_id={group_id}&date={past_date}&prayer=asr&participant_ids={ahmad_id},{omar_id},{zaid_id}"
        ),
        Some(&parent_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(check1["active"], true);
    let check1_names: Vec<&str> = check1["unlogged_participants"]
        .as_array()
        .unwrap()
        .iter()
        .map(|p| p["display_name"].as_str().unwrap())
        .collect();
    assert_eq!(check1_names, vec!["Ahmad", "Omar"]);

    // Ahmad logs that prayer -> /check immediately shrinks to only Omar
    let (st, _) = send_json(
        &app,
        Method::POST,
        "/api/me/logs",
        Some(&ahmad_token),
        Some(json!({
            "prayer_date": past_date,
            "prayer": "asr",
            "prayed_at": (past_asr_start + Duration::minutes(5)).to_rfc3339()
        })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    let (st, check2) = send_json(
        &app,
        Method::GET,
        &format!(
            "/api/me/spectator-alerts/check?group_id={group_id}&date={past_date}&prayer=asr&participant_ids={ahmad_id},{omar_id}"
        ),
        Some(&parent_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(check2["active"], true);
    let check2_names: Vec<&str> = check2["unlogged_participants"]
        .as_array()
        .unwrap()
        .iter()
        .map(|p| p["display_name"].as_str().unwrap())
        .collect();
    assert_eq!(check2_names, vec!["Omar"]);

    // Role change: Ahmad promotes Parent from spectator to member -> cleans up spectator alert config
    let (st, _) = send_json(
        &app,
        Method::PATCH,
        &format!("/api/groups/{group_id}/members/{parent_id}/role"),
        Some(&ahmad_token),
        Some(json!({ "role": "member" })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    let (st, after_role_change) = send_json(
        &app,
        Method::GET,
        "/api/me/spectator-alerts",
        Some(&parent_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(after_role_change["groups"].as_array().unwrap().len(), 0);

    let (st, check_after_role) = send_json(
        &app,
        Method::GET,
        &format!(
            "/api/me/spectator-alerts/check?group_id={group_id}&date={past_date}&prayer=asr&participant_ids={omar_id}"
        ),
        Some(&parent_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(check_after_role["active"], false);
    assert!(check_after_role["unlogged_participants"]
        .as_array()
        .unwrap()
        .is_empty());
}

#[tokio::test]
async fn isha_bedtime_personal_and_spectator_settings_validation_and_upcoming_flow() {
    let (_state, app) = test_app_with_config(base_config());

    // 1. Personal reminder defaults include isha_bedtime_enabled=true and isha_bedtime="22:00"
    let (st, ahmad_auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "Ahmad", "email": "ahmad-bed@example.com" })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    let ahmad_token = ahmad_auth["token"].as_str().unwrap().to_string();

    let (st, parent_auth) = send_json(
        &app,
        Method::POST,
        "/api/auth/dev",
        None,
        Some(json!({ "display_name": "Parent", "email": "parent-bed@example.com" })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    let parent_token = parent_auth["token"].as_str().unwrap().to_string();

    let (st, defaults) = send_json(
        &app,
        Method::GET,
        "/api/me/reminders",
        Some(&ahmad_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(defaults["enabled"], false);
    assert_eq!(defaults["minutes_before_end"], 15);
    assert_eq!(defaults["isha_bedtime_enabled"], true);
    assert_eq!(defaults["isha_bedtime"], "22:00");

    // 2. Reject invalid isha_bedtime values with 400 BAD_REQUEST
    for bad in ["", "24:00", "23:60", "9:30", "22:5", "22:00:00", "not-a-time"] {
        let (st, _) = send_json(
            &app,
            Method::PATCH,
            "/api/me/reminders",
            Some(&ahmad_token),
            Some(json!({ "isha_bedtime": bad })),
        )
        .await;
        assert_eq!(st, StatusCode::BAD_REQUEST, "expected 400 for {bad:?}");
    }

    // 3. Update personal isha_bedtime -> persists while keeping isha_bedtime_enabled=true
    let (st, updated) = send_json(
        &app,
        Method::PATCH,
        "/api/me/reminders",
        Some(&ahmad_token),
        Some(json!({ "isha_bedtime": "23:15" })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(updated["isha_bedtime_enabled"], true);
    assert_eq!(updated["isha_bedtime"], "23:15");

    // 4. Toggle personal isha_bedtime_enabled off -> preserves configured time "23:15"
    let (st, toggled_off) = send_json(
        &app,
        Method::PATCH,
        "/api/me/reminders",
        Some(&ahmad_token),
        Some(json!({ "isha_bedtime_enabled": false })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(toggled_off["isha_bedtime_enabled"], false);
    assert_eq!(toggled_off["isha_bedtime"], "23:15");

    let (st, fetched) = send_json(
        &app,
        Method::GET,
        "/api/me/reminders",
        Some(&ahmad_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(fetched["isha_bedtime_enabled"], false);
    assert_eq!(fetched["isha_bedtime"], "23:15");

    // 5. Re-enable with post-midnight bedtime "00:30"
    let (st, post_midnight) = send_json(
        &app,
        Method::PATCH,
        "/api/me/reminders",
        Some(&ahmad_token),
        Some(json!({ "isha_bedtime_enabled": true, "isha_bedtime": "00:30" })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(post_midnight["isha_bedtime_enabled"], true);
    assert_eq!(post_midnight["isha_bedtime"], "00:30");

    // 6. Set up group + spectator to verify spectator Isha bedtime settings and /upcoming
    let (st, _) = send_json(
        &app,
        Method::PATCH,
        "/api/me/location",
        Some(&ahmad_token),
        Some(json!({
            "latitude": 31.95,
            "longitude": 35.945,
            "timezone": "Asia/Amman",
            "calculation_method": "jordan_awqaf",
            "madhab": "shafi"
        })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    let (st, grp) = send_json(
        &app,
        Method::POST,
        "/api/groups",
        Some(&ahmad_token),
        Some(json!({ "name": "Household", "timezone": "Asia/Amman" })),
    )
    .await;
    assert_eq!(st, StatusCode::CREATED);
    let group_id = grp["id"].as_str().unwrap().to_string();

    let (st, spec_inv) = send_json(
        &app,
        Method::POST,
        &format!("/api/groups/{group_id}/invites"),
        Some(&ahmad_token),
        Some(json!({ "role": "spectator" })),
    )
    .await;
    assert_eq!(st, StatusCode::CREATED);
    let spec_code = spec_inv["code"].as_str().unwrap().to_string();

    let (st, _) = send_json(
        &app,
        Method::POST,
        &format!("/api/invites/{spec_code}/join"),
        Some(&parent_token),
        Some(json!({})),
    )
    .await;
    assert_eq!(st, StatusCode::OK);

    // Default spectator group settings include isha_bedtime_enabled=true and isha_bedtime="22:00"
    let (st, spec_initial) = send_json(
        &app,
        Method::GET,
        "/api/me/spectator-alerts",
        Some(&parent_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(spec_initial["groups"][0]["isha_bedtime_enabled"], true);
    assert_eq!(spec_initial["groups"][0]["isha_bedtime"], "22:00");

    // Reject invalid spectator isha_bedtime with 400 BAD_REQUEST
    for bad in ["", "24:00", "22:60", "8:00", "2200"] {
        let (st, _) = send_json(
            &app,
            Method::PATCH,
            &format!("/api/me/spectator-alerts/groups/{group_id}"),
            Some(&parent_token),
            Some(json!({ "isha_bedtime": bad })),
        )
        .await;
        assert_eq!(st, StatusCode::BAD_REQUEST, "expected 400 for {bad:?}");
    }

    // Enable spectator group alerts with custom bedtime "21:30"
    let (st, spec_updated) = send_json(
        &app,
        Method::PATCH,
        &format!("/api/me/spectator-alerts/groups/{group_id}"),
        Some(&parent_token),
        Some(json!({
            "enabled": true,
            "minutes_before_end": 20,
            "isha_bedtime": "21:30"
        })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(spec_updated["enabled"], true);
    assert_eq!(spec_updated["minutes_before_end"], 20);
    assert_eq!(spec_updated["isha_bedtime_enabled"], true);
    assert_eq!(spec_updated["isha_bedtime"], "21:30");

    // GET /api/me/spectator-alerts/upcoming exposes isha_bedtime_enabled & isha_bedtime
    let (st, upcoming) = send_json(
        &app,
        Method::GET,
        "/api/me/spectator-alerts/upcoming?days=3",
        Some(&parent_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    let alerts_arr = upcoming["alerts"].as_array().unwrap();
    assert!(!alerts_arr.is_empty());
    assert!(alerts_arr.iter().all(|a| {
        a["isha_bedtime_enabled"] == true && a["isha_bedtime"] == "21:30"
    }));

    // Toggle spectator isha_bedtime_enabled off -> preserves "21:30" in both GET & /upcoming
    let (st, spec_off) = send_json(
        &app,
        Method::PATCH,
        &format!("/api/me/spectator-alerts/groups/{group_id}"),
        Some(&parent_token),
        Some(json!({ "isha_bedtime_enabled": false })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(spec_off["isha_bedtime_enabled"], false);
    assert_eq!(spec_off["isha_bedtime"], "21:30");

    let (st, upcoming_off) = send_json(
        &app,
        Method::GET,
        "/api/me/spectator-alerts/upcoming?days=3",
        Some(&parent_token),
        None,
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    let alerts_off = upcoming_off["alerts"].as_array().unwrap();
    assert!(!alerts_off.is_empty());
    assert!(alerts_off.iter().all(|a| {
        a["isha_bedtime_enabled"] == false && a["isha_bedtime"] == "21:30"
    }));
}

#[test]
fn db_migration_adds_isha_bedtime_columns_idempotently() {
    struct TempFileGuard(PathBuf);
    impl Drop for TempFileGuard {
        fn drop(&mut self) {
            let _ = std::fs::remove_file(&self.0);
            let _ = std::fs::remove_file(format!("{}-wal", self.0.display()));
            let _ = std::fs::remove_file(format!("{}-shm", self.0.display()));
        }
    }

    let db_file = TempFileGuard(
        std::env::temp_dir().join(format!("salawat-migrate-bedtime-{}.db", Uuid::new_v4())),
    );
    let db_path = db_file.0.to_string_lossy().to_string();

    {
        let conn = Connection::open(&db_path).unwrap();
        let scoring_json =
            serde_json::to_string(&salawat_backend::models::GroupScoringConfig::default()).unwrap();
        conn.execute_batch(
            "
            PRAGMA foreign_keys = ON;
            CREATE TABLE users (
                id TEXT PRIMARY KEY,
                auth_user_id TEXT,
                google_sub TEXT UNIQUE NOT NULL,
                email TEXT,
                display_name TEXT NOT NULL,
                avatar_url TEXT,
                reminder_enabled INTEGER NOT NULL DEFAULT 0,
                reminder_minutes_before_end INTEGER NOT NULL DEFAULT 15,
                latitude REAL,
                longitude REAL,
                timezone TEXT,
                calculation_method TEXT,
                madhab TEXT,
                created_at TEXT NOT NULL
            );
            CREATE TABLE groups (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                created_by TEXT NOT NULL REFERENCES users(id),
                latitude REAL NOT NULL,
                longitude REAL NOT NULL,
                timezone TEXT NOT NULL,
                calculation_method TEXT NOT NULL,
                madhab TEXT NOT NULL,
                scoring_config_json TEXT NOT NULL,
                created_at TEXT NOT NULL
            );
            CREATE TABLE group_members (
                group_id TEXT NOT NULL REFERENCES groups(id) ON DELETE CASCADE,
                user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                role TEXT NOT NULL CHECK(role IN ('admin', 'member', 'spectator')),
                joined_at TEXT NOT NULL,
                latitude REAL,
                longitude REAL,
                timezone TEXT,
                calculation_method TEXT,
                madhab TEXT,
                PRIMARY KEY (group_id, user_id)
            );
            CREATE TABLE spectator_alert_settings (
                user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                group_id TEXT NOT NULL REFERENCES groups(id) ON DELETE CASCADE,
                enabled INTEGER NOT NULL DEFAULT 0,
                minutes_before_end INTEGER NOT NULL DEFAULT 15,
                updated_at TEXT NOT NULL,
                PRIMARY KEY (user_id, group_id)
            );
            ",
        )
        .unwrap();
        conn.execute(
            "INSERT INTO users (id, google_sub, email, display_name, created_at)
             VALUES ('u1', 'dev:u1', 'u1@example.com', 'LegacyUser', '2026-01-01T00:00:00Z')",
            [],
        )
        .unwrap();
        conn.execute(
            "INSERT INTO groups (id, name, created_by, latitude, longitude, timezone, calculation_method, madhab, scoring_config_json, created_at)
             VALUES ('g1', 'LegacyGroup', 'u1', 31.95, 35.945, 'Asia/Amman', 'jordan_awqaf', 'shafi', ?1, '2026-01-01T00:00:00Z')",
            rusqlite::params![scoring_json],
        )
        .unwrap();
        conn.execute(
            "INSERT INTO spectator_alert_settings (user_id, group_id, enabled, minutes_before_end, updated_at)
             VALUES ('u1', 'g1', 1, 20, '2026-01-01T00:00:00Z')",
            [],
        )
        .unwrap();
    }

    // Open twice to confirm idempotency
    let db1 = Db::open(&db_path).expect("first migration should succeed");
    drop(db1);
    let db2 = Db::open(&db_path).expect("second migration should be idempotent");

    db2.with_conn(|conn| {
        let (u_enabled, u_bedtime): (i64, String) = conn.query_row(
            "SELECT isha_bedtime_enabled, isha_bedtime FROM users WHERE id = 'u1'",
            [],
            |r| Ok((r.get(0)?, r.get(1)?)),
        )?;
        assert_eq!(u_enabled, 1);
        assert_eq!(u_bedtime, "22:00");

        let (s_enabled, s_bedtime): (i64, String) = conn.query_row(
            "SELECT isha_bedtime_enabled, isha_bedtime FROM spectator_alert_settings WHERE user_id = 'u1' AND group_id = 'g1'",
            [],
            |r| Ok((r.get(0)?, r.get(1)?)),
        )?;
        assert_eq!(s_enabled, 1);
        assert_eq!(s_bedtime, "22:00");
        Ok(())
    })
    .unwrap();
}
