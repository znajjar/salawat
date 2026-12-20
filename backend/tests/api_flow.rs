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
