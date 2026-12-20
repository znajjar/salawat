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
use salawat_backend::reminders::collect_due_reminders;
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
