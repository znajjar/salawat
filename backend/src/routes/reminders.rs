use axum::{extract::State, Json};
use chrono::Utc;
use serde::Deserialize;
use uuid::Uuid;

use crate::auth::AuthUser;
use crate::error::AppError;
use crate::models::{
    ReminderSettingsDto, TestReminderResponse, MAX_REMINDER_MINUTES, MIN_REMINDER_MINUTES,
};
use crate::reminders::{load_user_push_subscriptions, load_user_reminder_settings};
use crate::routes::AppState;
use crate::web_push::{
    send_web_push, validate_and_extract_origin, validate_subscription_keys,
    PushNotificationPayload, PushSendResult,
};

#[derive(Deserialize)]
pub struct UpdateReminderSettingsRequest {
    pub enabled: Option<bool>,
    pub minutes_before_end: Option<u32>,
}

#[derive(Deserialize)]
pub struct PushSubscriptionKeysDto {
    pub p256dh: String,
    pub auth: String,
}

#[derive(Deserialize)]
pub struct UpsertPushSubscriptionRequest {
    pub endpoint: String,
    pub keys: PushSubscriptionKeysDto,
    pub user_agent: Option<String>,
}

#[derive(Deserialize)]
pub struct DeletePushSubscriptionRequest {
    pub endpoint: String,
}

#[derive(Deserialize, Default)]
pub struct TestReminderRequest {
    pub endpoint: Option<String>,
}

pub async fn get_reminder_settings(
    State(state): State<AppState>,
    auth: AuthUser,
) -> Result<Json<ReminderSettingsDto>, AppError> {
    let (enabled, minutes_before_end) = state
        .db
        .with_conn(|conn| load_user_reminder_settings(conn, &auth.user.id))?;
    Ok(Json(ReminderSettingsDto {
        enabled,
        minutes_before_end,
    }))
}

pub async fn update_reminder_settings(
    State(state): State<AppState>,
    auth: AuthUser,
    Json(body): Json<UpdateReminderSettingsRequest>,
) -> Result<Json<ReminderSettingsDto>, AppError> {
    if let Some(mins) = body.minutes_before_end {
        if !(MIN_REMINDER_MINUTES..=MAX_REMINDER_MINUTES).contains(&mins) {
            return Err(AppError::BadRequest(format!(
                "minutes_before_end must be between {MIN_REMINDER_MINUTES} and {MAX_REMINDER_MINUTES}"
            )));
        }
    }

    let updated = state.db.with_conn(|conn| {
        let (curr_enabled, curr_mins) = load_user_reminder_settings(conn, &auth.user.id)?;
        let next_enabled = body.enabled.unwrap_or(curr_enabled);
        let next_mins = body.minutes_before_end.unwrap_or(curr_mins);
        let enabled_int: i64 = if next_enabled { 1 } else { 0 };

        conn.execute(
            "UPDATE users
             SET reminder_enabled = ?1, reminder_minutes_before_end = ?2
             WHERE id = ?3",
            rusqlite::params![enabled_int, i64::from(next_mins), auth.user.id],
        )?;

        Ok(ReminderSettingsDto {
            enabled: next_enabled,
            minutes_before_end: next_mins,
        })
    })?;

    Ok(Json(updated))
}

pub async fn upsert_push_subscription(
    State(state): State<AppState>,
    auth: AuthUser,
    Json(body): Json<UpsertPushSubscriptionRequest>,
) -> Result<Json<serde_json::Value>, AppError> {
    let endpoint = body.endpoint.trim().to_string();
    validate_and_extract_origin(&endpoint)?;
    validate_subscription_keys(&body.keys.p256dh, &body.keys.auth)?;

    let p256dh = body.keys.p256dh.trim().to_string();
    let auth_key = body.keys.auth.trim().to_string();
    let user_agent = body
        .user_agent
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(|s| s.chars().take(512).collect::<String>());
    let now = Utc::now().to_rfc3339();
    let id = Uuid::new_v4().to_string();

    state.db.with_conn(|conn| {
        conn.execute(
            "INSERT INTO push_subscriptions (id, user_id, endpoint, p256dh, auth, user_agent, created_at, updated_at)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?7)
             ON CONFLICT(endpoint) DO UPDATE SET
                user_id = excluded.user_id,
                p256dh = excluded.p256dh,
                auth = excluded.auth,
                user_agent = excluded.user_agent,
                updated_at = excluded.updated_at",
            rusqlite::params![id, auth.user.id, endpoint, p256dh, auth_key, user_agent, now],
        )?;
        // Subscribing a browser implies enabling reminders for the user.
        conn.execute(
            "UPDATE users SET reminder_enabled = 1 WHERE id = ?1",
            rusqlite::params![auth.user.id],
        )?;
        Ok(())
    })?;

    Ok(Json(serde_json::json!({ "ok": true })))
}

pub async fn delete_push_subscription(
    State(state): State<AppState>,
    auth: AuthUser,
    Json(body): Json<DeletePushSubscriptionRequest>,
) -> Result<Json<serde_json::Value>, AppError> {
    let endpoint = body.endpoint.trim().to_string();
    if endpoint.is_empty() {
        return Err(AppError::BadRequest("endpoint is required".to_string()));
    }

    let remaining: i64 = state.db.with_conn(|conn| {
        conn.execute(
            "DELETE FROM push_subscriptions WHERE user_id = ?1 AND endpoint = ?2",
            rusqlite::params![auth.user.id, endpoint],
        )?;
        let count: i64 = conn.query_row(
            "SELECT COUNT(*) FROM push_subscriptions WHERE user_id = ?1",
            rusqlite::params![auth.user.id],
            |row| row.get(0),
        )?;
        Ok(count)
    })?;

    Ok(Json(serde_json::json!({
        "ok": true,
        "remaining_subscriptions": remaining
    })))
}

pub async fn send_test_reminder(
    State(state): State<AppState>,
    auth: AuthUser,
    body: Option<Json<TestReminderRequest>>,
) -> Result<Json<TestReminderResponse>, AppError> {
    let target_endpoint = body
        .and_then(|Json(req)| req.endpoint)
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty());

    let (minutes_before_end, subs) = state.db.with_conn(|conn| {
        let (_, mins) = load_user_reminder_settings(conn, &auth.user.id)?;
        let mut all_subs = load_user_push_subscriptions(conn, &auth.user.id)?;
        if let Some(ref ep) = target_endpoint {
            all_subs.retain(|s| s.endpoint == *ep);
        }
        Ok((mins, all_subs))
    })?;

    if subs.is_empty() {
        return Err(AppError::BadRequest(
            "No active push subscription found for this device. Enable prayer reminders first."
                .to_string(),
        ));
    }

    let payload = PushNotificationPayload {
        title: "Salawat Reminders Active".to_string(),
        body: format!(
            "You'll be reminded {minutes_before_end} min before each unlogged prayer ends."
        ),
        tag: "salawat-test-reminder".to_string(),
        url: "/?tab=settings".to_string(),
        group_id: None,
        prayer: None,
        prayer_date: None,
        window_end: None,
    };

    let mut sent = 0usize;
    let mut failed = 0usize;
    let mut gone_ids = Vec::new();

    for sub in &subs {
        match send_web_push(&state.http_client, &state.vapid_keys, sub, &payload, 300).await {
            PushSendResult::Delivered => sent += 1,
            PushSendResult::Gone => gone_ids.push(sub.id.clone()),
            PushSendResult::Failed(err) => {
                failed += 1;
                tracing::warn!(user_id = %auth.user.id, error = %err, "Test push failed");
            }
        }
    }

    let removed = gone_ids.len();
    if !gone_ids.is_empty() {
        let _ = state.db.with_conn(|conn| {
            for id in &gone_ids {
                conn.execute(
                    "DELETE FROM push_subscriptions WHERE id = ?1",
                    rusqlite::params![id],
                )?;
            }
            Ok(())
        });
    }

    Ok(Json(TestReminderResponse {
        sent,
        failed,
        removed,
    }))
}
