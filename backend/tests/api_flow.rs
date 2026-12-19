use axum::body::Body;
use axum::http::{Method, Request, StatusCode};
use http_body_util::BodyExt;
use serde_json::{json, Value};
use tower::ServiceExt;

use salawat_backend::build_app_state;
use salawat_backend::config::Config;
use salawat_backend::db::Db;
use salawat_backend::routes::build_router;

fn test_app() -> axum::Router {
    let db = Db::open(":memory:").expect("open in-memory db");
    let config = Config {
        host: "127.0.0.1".to_string(),
        port: 0,
        db_path: ":memory:".to_string(),
        public_base_url: "http://localhost:8080".to_string(),
        google_client_id: None,
        allow_dev_auth: true,
    };
    build_router(build_app_state(db, config))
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
            "latitude": 31.9539,
            "longitude": 35.9106,
            "timezone": "Asia/Amman",
            "calculation_method": "muslim_world_league",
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
