use std::path::PathBuf;

use axum::body::Body;
use axum::http::{HeaderMap, Method, Request, StatusCode};
use http_body_util::BodyExt;
use serde_json::{json, Value};
use tower::ServiceExt;
use uuid::Uuid;

use salawat_backend::build_app_state;
use salawat_backend::config::Config;
use salawat_backend::db::Db;
use salawat_backend::models::{AuthResponse, UserDto};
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

    // 2. Admin creates a group (and is automatically a competing member)
    let (status, group) = send_json(
        &app,
        Method::POST,
        "/api/groups",
        Some(&admin_token),
        Some(json!({
            "name": "Family Salawat",
            "latitude": 21.4225,
            "longitude": 39.8262,
            "timezone": "Asia/Riyadh",
            "calculation_method": "umm_al_qura",
            "madhab": "shafi"
        })),
    )
    .await;
    assert_eq!(status, StatusCode::CREATED);
    let group_id = group["id"].as_str().unwrap().to_string();
    assert_eq!(group["my_role"], "admin");

    // 3. Admin configures Fajr scoring to 200 max / 50 min / 10m grace / flat or linear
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

    // 4. Admin creates an invite link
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

    // 5. Sibling cannot update scoring, then joins via invite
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

    // 6. Fetch schedule for a past date so both can log earlier manual times
    let date = "2026-11-20";
    let (status, schedule) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}/schedule?date={date}"),
        Some(&admin_token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    let fajr = &schedule["prayers"][0];
    let fajr_start = fajr["window_start"].as_str().unwrap();
    let fajr_end = fajr["window_end"].as_str().unwrap();

    // Admin logs at exact Fajr start -> full 200 pts
    let (status, admin_log) = send_json(
        &app,
        Method::POST,
        &format!("/api/groups/{group_id}/logs"),
        Some(&admin_token),
        Some(json!({
            "prayer_date": date,
            "prayer": "fajr",
            "prayed_at": fajr_start
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(admin_log["points"], 200);

    // Sibling logs at Fajr window end -> 50 pts
    let (status, sib_log) = send_json(
        &app,
        Method::POST,
        &format!("/api/groups/{group_id}/logs"),
        Some(&sib_token),
        Some(json!({
            "prayer_date": date,
            "prayer": "fajr",
            "prayed_at": fajr_end
        })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(sib_log["points"], 50);

    // 7. Leaderboard includes admin (#1 with 200) and sibling (#2 with 50)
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

    // Group defaults to Amman for the family
    let (status, group) = send_json(
        &app,
        Method::POST,
        "/api/groups",
        Some(&admin_token),
        Some(json!({
            "name": "Family",
            "latitude": 31.9500,
            "longitude": 35.9450,
            "timezone": "Asia/Amman",
            "calculation_method": "jordan_awqaf",
            "madhab": "shafi"
        })),
    )
    .await;
    assert_eq!(status, StatusCode::CREATED);
    let group_id = group["id"].as_str().unwrap().to_string();
    assert_eq!(group["my_location"]["uses_group_default"], true);
    assert_eq!(group["my_location"]["timezone"], "Asia/Amman");

    let (_, invite) = send_json(
        &app,
        Method::POST,
        &format!("/api/groups/{group_id}/invites"),
        Some(&admin_token),
        Some(json!({})),
    )
    .await;
    let code = invite["code"].as_str().unwrap().to_string();
    let (status, _) = send_json(
        &app,
        Method::POST,
        &format!("/api/invites/{code}/join"),
        Some(&sib_token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);

    // Zeyad sets personal location to Warsaw while Omar keeps the Amman group default
    let (status, updated) = send_json(
        &app,
        Method::PATCH,
        &format!("/api/groups/{group_id}/my-location"),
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
    assert_eq!(updated["my_location"]["uses_group_default"], false);
    assert_eq!(updated["my_location"]["timezone"], "Europe/Warsaw");

    let date = "2025-12-18";
    let (status, warsaw_sched) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}/schedule?date={date}"),
        Some(&admin_token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(warsaw_sched["timezone"], "Europe/Warsaw");

    let (status, amman_sched) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}/schedule?date={date}"),
        Some(&sib_token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(amman_sched["timezone"], "Asia/Amman");

    let warsaw_fajr_start = warsaw_sched["prayers"][0]["window_start"].as_str().unwrap();
    let amman_fajr_start = amman_sched["prayers"][0]["window_start"].as_str().unwrap();
    assert_ne!(warsaw_fajr_start, amman_fajr_start);

    // Both pray at their own local Fajr start and both earn full 150 points
    let (status, w_log) = send_json(
        &app,
        Method::POST,
        &format!("/api/groups/{group_id}/logs"),
        Some(&admin_token),
        Some(json!({ "prayer_date": date, "prayer": "fajr", "prayed_at": warsaw_fajr_start })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(w_log["points"], 150);

    let (status, a_log) = send_json(
        &app,
        Method::POST,
        &format!("/api/groups/{group_id}/logs"),
        Some(&sib_token),
        Some(json!({ "prayer_date": date, "prayer": "fajr", "prayed_at": amman_fajr_start })),
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(a_log["points"], 150);

    // Resetting my-location restores group default (Amman)
    let (status, reset_group) = send_json(
        &app,
        Method::DELETE,
        &format!("/api/groups/{group_id}/my-location"),
        Some(&admin_token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(reset_group["my_location"]["uses_group_default"], true);
    assert_eq!(reset_group["my_location"]["timezone"], "Asia/Amman");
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
            "latitude": 21.4225,
            "longitude": 39.8262,
            "timezone": "Asia/Riyadh",
            "calculation_method": "umm_al_qura",
            "madhab": "shafi"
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
            "latitude": 31.9500,
            "longitude": 35.9450,
            "timezone": "Asia/Amman",
            "calculation_method": "jordan_awqaf",
            "madhab": "shafi"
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
            "latitude": 31.9500,
            "longitude": 35.9450,
            "timezone": "Asia/Amman",
            "calculation_method": "jordan_awqaf",
            "madhab": "shafi"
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
            "latitude": 31.9500,
            "longitude": 35.9450,
            "timezone": "Asia/Amman",
            "calculation_method": "jordan_awqaf",
            "madhab": "shafi"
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

    // 6. Upcoming multi-day schedule returns yesterday + requested days
    let (status, group) = send_json(
        &app,
        Method::POST,
        "/api/groups",
        Some(&token),
        Some(json!({
            "name": "Amman Siblings",
            "latitude": 31.9500,
            "longitude": 35.9450,
            "timezone": "Asia/Amman",
            "calculation_method": "jordan_awqaf",
            "madhab": "shafi"
        })),
    )
    .await;
    assert_eq!(status, StatusCode::CREATED);
    let group_id = group["id"].as_str().unwrap().to_string();

    let (status, upcoming) = send_json(
        &app,
        Method::GET,
        &format!("/api/groups/{group_id}/schedule/upcoming?days=3"),
        Some(&token),
        None,
    )
    .await;
    assert_eq!(status, StatusCode::OK);
    assert_eq!(upcoming["group_id"], group_id);
    assert_eq!(upcoming["group_name"], "Amman Siblings");
    assert_eq!(upcoming["timezone"], "Asia/Amman");
    let days = upcoming["days"].as_array().unwrap();
    // Yesterday + 3 days = 4 daily schedules
    assert_eq!(days.len(), 4);
    for day in days {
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
            "latitude": 31.9500,
            "longitude": 35.9450,
            "timezone": "Asia/Amman",
            "calculation_method": "jordan_awqaf",
            "madhab": "shafi"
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
