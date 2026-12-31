use std::collections::{BTreeMap, HashMap, HashSet};

use axum::{
    extract::{Path, Query, State},
    Json,
};
use chrono::{DateTime, Duration, NaiveDate, Utc};
use rusqlite::{Connection, OptionalExtension};
use serde::Deserialize;
use uuid::Uuid;

use crate::auth::AuthUser;
use crate::error::AppError;
use crate::models::{
    CalculationMethodDto, GroupRole, MadhabDto, PrayerName, ReminderSettingsDto,
    SpectatorAlertCheckResponse, SpectatorAlertGroupDto, SpectatorAlertParticipantDto,
    SpectatorAlertSettingsResponse, SpectatorAlertTargetDto, TestReminderResponse,
    UpcomingSpectatorAlertWindowDto, UpcomingSpectatorAlertsResponse, DEFAULT_ISHA_BEDTIME,
    DEFAULT_ISHA_BEDTIME_ENABLED, DEFAULT_REMINDER_MINUTES, MAX_REMINDER_MINUTES,
    MIN_REMINDER_MINUTES,
};
use crate::prayer_times::compute_day_windows;
use crate::reminders::{
    format_hhmm, load_user_push_subscriptions, load_user_reminder_settings,
    normalize_isha_bedtime, parse_hhmm, MIN_REMAINING_SECS_TO_NOTIFY,
};
use crate::routes::groups::{require_member_role, url_encode};
use crate::routes::AppState;
use crate::web_push::{
    send_web_push, validate_and_extract_origin, validate_subscription_keys,
    PushNotificationPayload, PushSendResult,
};

#[derive(Deserialize)]
pub struct UpdateReminderSettingsRequest {
    pub enabled: Option<bool>,
    pub minutes_before_end: Option<u32>,
    pub isha_bedtime_enabled: Option<bool>,
    pub isha_bedtime: Option<String>,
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
    pub enable_personal_reminders: Option<bool>,
}

#[derive(Deserialize)]
pub struct DeletePushSubscriptionRequest {
    pub endpoint: String,
}

#[derive(Deserialize, Default)]
pub struct TestReminderRequest {
    pub endpoint: Option<String>,
}

#[derive(Deserialize)]
pub struct UpdateSpectatorGroupAlertRequest {
    pub enabled: Option<bool>,
    pub minutes_before_end: Option<u32>,
    pub isha_bedtime_enabled: Option<bool>,
    pub isha_bedtime: Option<String>,
    pub muted_participant_ids: Option<Vec<String>>,
}

#[derive(Deserialize, Default)]
pub struct TestSpectatorAlertRequest {
    pub group_id: Option<String>,
    pub endpoint: Option<String>,
}

#[derive(Deserialize, Default)]
pub struct UpcomingSpectatorAlertsQuery {
    pub days: Option<u32>,
}

#[derive(Deserialize)]
pub struct CheckSpectatorAlertQuery {
    pub group_id: String,
    pub date: String,
    pub prayer: String,
    pub participant_ids: Option<String>,
}

pub async fn get_reminder_settings(
    State(state): State<AppState>,
    auth: AuthUser,
) -> Result<Json<ReminderSettingsDto>, AppError> {
    let settings = state
        .db
        .with_conn(|conn| load_user_reminder_settings(conn, &auth.user.id))?;
    Ok(Json(settings))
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
    let validated_bedtime = match body.isha_bedtime.as_deref() {
        Some(raw) => {
            let (h, m) = parse_hhmm(raw).ok_or_else(|| {
                AppError::BadRequest(
                    "isha_bedtime must be in HH:MM 24-hour format (00:00 to 23:59)".to_string(),
                )
            })?;
            Some(format_hhmm(h, m))
        }
        None => None,
    };

    let updated = state.db.with_conn(|conn| {
        let curr = load_user_reminder_settings(conn, &auth.user.id)?;
        let next_enabled = body.enabled.unwrap_or(curr.enabled);
        let next_mins = body.minutes_before_end.unwrap_or(curr.minutes_before_end);
        let next_bedtime_enabled = body
            .isha_bedtime_enabled
            .unwrap_or(curr.isha_bedtime_enabled);
        let next_bedtime = validated_bedtime.unwrap_or(curr.isha_bedtime);
        let enabled_int: i64 = if next_enabled { 1 } else { 0 };
        let bedtime_enabled_int: i64 = if next_bedtime_enabled { 1 } else { 0 };

        conn.execute(
            "UPDATE users
             SET reminder_enabled = ?1,
                 reminder_minutes_before_end = ?2,
                 isha_bedtime_enabled = ?3,
                 isha_bedtime = ?4
             WHERE id = ?5",
            rusqlite::params![
                enabled_int,
                i64::from(next_mins),
                bedtime_enabled_int,
                next_bedtime,
                auth.user.id
            ],
        )?;

        Ok(ReminderSettingsDto {
            enabled: next_enabled,
            minutes_before_end: next_mins,
            isha_bedtime_enabled: next_bedtime_enabled,
            isha_bedtime: next_bedtime,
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
        // Subscribing a browser implies enabling personal reminders unless explicitly opted out
        // (e.g. when a spectator enables participant alerts without personal reminders).
        if body.enable_personal_reminders.unwrap_or(true) {
            conn.execute(
                "UPDATE users SET reminder_enabled = 1 WHERE id = ?1",
                rusqlite::params![auth.user.id],
            )?;
        }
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
        let settings = load_user_reminder_settings(conn, &auth.user.id)?;
        let mut all_subs = load_user_push_subscriptions(conn, &auth.user.id)?;
        if let Some(ref ep) = target_endpoint {
            all_subs.retain(|s| s.endpoint == *ep);
        }
        Ok((settings.minutes_before_end, all_subs))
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
        kind: None,
        prayer: None,
        prayer_date: None,
        window_end: None,
        timezone: None,
        group_id: None,
        group_name: None,
        participants: None,
        remaining_minutes: None,
        isha_bedtime: None,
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

fn load_spectator_alert_group(
    conn: &Connection,
    user_id: &str,
    group_id: &str,
) -> Result<SpectatorAlertGroupDto, AppError> {
    let role = require_member_role(conn, group_id, user_id)?;
    if role != GroupRole::Spectator.as_str() {
        return Err(AppError::Forbidden(
            "Only group spectators can configure participant prayer alerts".to_string(),
        ));
    }

    let (group_name, group_timezone): (String, String) = conn.query_row(
        "SELECT name, timezone FROM groups WHERE id = ?1",
        rusqlite::params![group_id],
        |row| Ok((row.get(0)?, row.get(1)?)),
    )?;

    let setting_row: Option<(i64, i64, i64, String)> = conn
        .query_row(
            "SELECT enabled, minutes_before_end, isha_bedtime_enabled, isha_bedtime
             FROM spectator_alert_settings
             WHERE user_id = ?1 AND group_id = ?2",
            rusqlite::params![user_id, group_id],
            |row| Ok((row.get(0)?, row.get(1)?, row.get(2)?, row.get(3)?)),
        )
        .optional()?;
    let (enabled_int, raw_mins, bedtime_enabled_int, raw_bedtime) = setting_row.unwrap_or((
        0,
        i64::from(DEFAULT_REMINDER_MINUTES),
        if DEFAULT_ISHA_BEDTIME_ENABLED { 1 } else { 0 },
        DEFAULT_ISHA_BEDTIME.to_string(),
    ));
    let minutes_before_end = raw_mins.clamp(
        i64::from(MIN_REMINDER_MINUTES),
        i64::from(MAX_REMINDER_MINUTES),
    ) as u32;
    let isha_bedtime_enabled = bedtime_enabled_int != 0;
    let isha_bedtime = normalize_isha_bedtime(&raw_bedtime);

    let muted_ids: HashSet<String> = {
        let mut stmt = conn.prepare(
            "SELECT participant_user_id
             FROM spectator_alert_muted_participants
             WHERE spectator_user_id = ?1 AND group_id = ?2",
        )?;
        let rows = stmt.query_map(rusqlite::params![user_id, group_id], |row| {
            row.get::<_, String>(0)
        })?;
        rows.collect::<Result<HashSet<_>, _>>()?
    };

    let participants: Vec<SpectatorAlertParticipantDto> = {
        let mut stmt = conn.prepare(
            "SELECT u.id, u.display_name, u.avatar_url, u.timezone, u.latitude, u.longitude
             FROM group_members gm
             JOIN users u ON u.id = gm.user_id
             WHERE gm.group_id = ?1 AND gm.role IN ('admin', 'member')
             ORDER BY LOWER(u.display_name) ASC, u.id ASC",
        )?;
        let rows = stmt.query_map(rusqlite::params![group_id], |row| {
            let pid: String = row.get(0)?;
            let timezone: Option<String> = row.get(3)?;
            let lat: Option<f64> = row.get(4)?;
            let lon: Option<f64> = row.get(5)?;
            let location_configured = lat.is_some() && lon.is_some() && timezone.is_some();
            Ok(SpectatorAlertParticipantDto {
                watched: !muted_ids.contains(&pid),
                user_id: pid,
                display_name: row.get(1)?,
                avatar_url: row.get(2)?,
                timezone,
                location_configured,
            })
        })?;
        rows.collect::<Result<Vec<_>, _>>()?
    };

    Ok(SpectatorAlertGroupDto {
        group_id: group_id.to_string(),
        group_name,
        group_timezone,
        enabled: enabled_int != 0,
        minutes_before_end,
        isha_bedtime_enabled,
        isha_bedtime,
        participants,
    })
}

fn load_all_spectator_alert_groups(
    conn: &Connection,
    user_id: &str,
) -> Result<Vec<SpectatorAlertGroupDto>, AppError> {
    let group_ids: Vec<String> = {
        let mut stmt = conn.prepare(
            "SELECT gm.group_id
             FROM group_members gm
             JOIN groups g ON g.id = gm.group_id
             WHERE gm.user_id = ?1 AND gm.role = 'spectator'
             ORDER BY g.created_at DESC, g.id ASC",
        )?;
        let rows = stmt.query_map(rusqlite::params![user_id], |row| row.get::<_, String>(0))?;
        rows.collect::<Result<Vec<_>, _>>()?
    };

    let mut groups = Vec::with_capacity(group_ids.len());
    for gid in group_ids {
        groups.push(load_spectator_alert_group(conn, user_id, &gid)?);
    }
    Ok(groups)
}

pub async fn get_spectator_alert_settings(
    State(state): State<AppState>,
    auth: AuthUser,
) -> Result<Json<SpectatorAlertSettingsResponse>, AppError> {
    let groups = state
        .db
        .with_conn(|conn| load_all_spectator_alert_groups(conn, &auth.user.id))?;
    Ok(Json(SpectatorAlertSettingsResponse { groups }))
}

pub async fn update_spectator_group_alert(
    State(state): State<AppState>,
    auth: AuthUser,
    Path(group_id): Path<String>,
    Json(body): Json<UpdateSpectatorGroupAlertRequest>,
) -> Result<Json<SpectatorAlertGroupDto>, AppError> {
    if let Some(mins) = body.minutes_before_end {
        if !(MIN_REMINDER_MINUTES..=MAX_REMINDER_MINUTES).contains(&mins) {
            return Err(AppError::BadRequest(format!(
                "minutes_before_end must be between {MIN_REMINDER_MINUTES} and {MAX_REMINDER_MINUTES}"
            )));
        }
    }
    let validated_bedtime = match body.isha_bedtime.as_deref() {
        Some(raw) => {
            let (h, m) = parse_hhmm(raw).ok_or_else(|| {
                AppError::BadRequest(
                    "isha_bedtime must be in HH:MM 24-hour format (00:00 to 23:59)".to_string(),
                )
            })?;
            Some(format_hhmm(h, m))
        }
        None => None,
    };

    let now = Utc::now().to_rfc3339();
    let updated = state.db.with_conn(|conn| {
        let tx = conn.unchecked_transaction()?;
        let role = require_member_role(&tx, &group_id, &auth.user.id)?;
        if role != GroupRole::Spectator.as_str() {
            return Err(AppError::Forbidden(
                "Only group spectators can configure participant prayer alerts".to_string(),
            ));
        }

        let current: Option<(i64, i64, i64, String)> = tx
            .query_row(
                "SELECT enabled, minutes_before_end, isha_bedtime_enabled, isha_bedtime
                 FROM spectator_alert_settings
                 WHERE user_id = ?1 AND group_id = ?2",
                rusqlite::params![auth.user.id, group_id],
                |row| Ok((row.get(0)?, row.get(1)?, row.get(2)?, row.get(3)?)),
            )
            .optional()?;
        let (curr_enabled_int, curr_raw_mins, curr_bedtime_enabled_int, curr_raw_bedtime) =
            current.unwrap_or((
                0,
                i64::from(DEFAULT_REMINDER_MINUTES),
                if DEFAULT_ISHA_BEDTIME_ENABLED { 1 } else { 0 },
                DEFAULT_ISHA_BEDTIME.to_string(),
            ));
        let curr_mins = curr_raw_mins.clamp(
            i64::from(MIN_REMINDER_MINUTES),
            i64::from(MAX_REMINDER_MINUTES),
        ) as u32;
        let curr_bedtime = normalize_isha_bedtime(&curr_raw_bedtime);

        let next_enabled = body.enabled.unwrap_or(curr_enabled_int != 0);
        let next_mins = body.minutes_before_end.unwrap_or(curr_mins);
        let next_bedtime_enabled = body
            .isha_bedtime_enabled
            .unwrap_or(curr_bedtime_enabled_int != 0);
        let next_bedtime = validated_bedtime.unwrap_or(curr_bedtime);
        let enabled_int: i64 = if next_enabled { 1 } else { 0 };
        let bedtime_enabled_int: i64 = if next_bedtime_enabled { 1 } else { 0 };

        tx.execute(
            "INSERT INTO spectator_alert_settings (
                user_id, group_id, enabled, minutes_before_end, isha_bedtime_enabled, isha_bedtime, updated_at
             )
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)
             ON CONFLICT(user_id, group_id) DO UPDATE SET
                enabled = excluded.enabled,
                minutes_before_end = excluded.minutes_before_end,
                isha_bedtime_enabled = excluded.isha_bedtime_enabled,
                isha_bedtime = excluded.isha_bedtime,
                updated_at = excluded.updated_at",
            rusqlite::params![
                auth.user.id,
                group_id,
                enabled_int,
                i64::from(next_mins),
                bedtime_enabled_int,
                next_bedtime,
                now
            ],
        )?;

        if let Some(raw_muted_ids) = body.muted_participant_ids {
            let valid_participants: HashSet<String> = {
                let mut stmt = tx.prepare(
                    "SELECT user_id FROM group_members
                     WHERE group_id = ?1 AND role IN ('admin', 'member')",
                )?;
                let rows = stmt.query_map(rusqlite::params![group_id], |row| {
                    row.get::<_, String>(0)
                })?;
                rows.collect::<Result<HashSet<_>, _>>()?
            };

            tx.execute(
                "DELETE FROM spectator_alert_muted_participants
                 WHERE spectator_user_id = ?1 AND group_id = ?2",
                rusqlite::params![auth.user.id, group_id],
            )?;

            let mut seen = HashSet::new();
            for raw_id in raw_muted_ids {
                let pid = raw_id.trim();
                if pid.is_empty() || !valid_participants.contains(pid) || !seen.insert(pid.to_string()) {
                    continue;
                }
                tx.execute(
                    "INSERT OR IGNORE INTO spectator_alert_muted_participants (
                        spectator_user_id, group_id, participant_user_id, created_at
                     ) VALUES (?1, ?2, ?3, ?4)",
                    rusqlite::params![auth.user.id, group_id, pid, now],
                )?;
            }
        }

        let dto = load_spectator_alert_group(&tx, &auth.user.id, &group_id)?;
        tx.commit()?;
        Ok(dto)
    })?;

    Ok(Json(updated))
}

pub async fn send_test_spectator_alert(
    State(state): State<AppState>,
    auth: AuthUser,
    body: Option<Json<TestSpectatorAlertRequest>>,
) -> Result<Json<TestReminderResponse>, AppError> {
    let req = body.map(|Json(r)| r).unwrap_or_default();
    let target_group_id = req
        .group_id
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(ToString::to_string);
    let target_endpoint = req
        .endpoint
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(ToString::to_string);

    let (group, subs) = state.db.with_conn(|conn| {
        let selected_group = match target_group_id {
            Some(ref gid) => load_spectator_alert_group(conn, &auth.user.id, gid)?,
            None => {
                let all_groups = load_all_spectator_alert_groups(conn, &auth.user.id)?;
                if all_groups.is_empty() {
                    return Err(AppError::Forbidden(
                        "You are not a spectator in any group".to_string(),
                    ));
                }
                all_groups
                    .iter()
                    .find(|g| g.enabled)
                    .cloned()
                    .unwrap_or_else(|| all_groups[0].clone())
            }
        };

        let mut all_subs = load_user_push_subscriptions(conn, &auth.user.id)?;
        if let Some(ref ep) = target_endpoint {
            all_subs.retain(|s| s.endpoint == *ep);
        }
        Ok((selected_group, all_subs))
    })?;

    if subs.is_empty() {
        return Err(AppError::BadRequest(
            "No active push subscription found for this device. Enable participant prayer alerts first."
                .to_string(),
        ));
    }

    let payload = PushNotificationPayload {
        title: "Participant Prayer Alerts Active".to_string(),
        body: format!(
            "{} · You'll be alerted {} min before unlogged prayers end.",
            group.group_name, group.minutes_before_end
        ),
        tag: format!("salawat-spectator-test-{}", group.group_id),
        url: format!("/?tab=leaderboard&group={}", url_encode(&group.group_id)),
        kind: Some("spectator_alert".to_string()),
        prayer: None,
        prayer_date: None,
        window_end: None,
        timezone: None,
        group_id: Some(group.group_id.clone()),
        group_name: Some(group.group_name.clone()),
        participants: None,
        remaining_minutes: Some(group.minutes_before_end),
        isha_bedtime: None,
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
                tracing::warn!(
                    user_id = %auth.user.id,
                    group_id = %group.group_id,
                    error = %err,
                    "Test spectator alert push failed"
                );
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

struct UpcomingMemberRow {
    group_id: String,
    group_name: String,
    minutes_before_end: u32,
    isha_bedtime_enabled: bool,
    isha_bedtime: String,
    participant_user_id: String,
    display_name: String,
    latitude: f64,
    longitude: f64,
    timezone: String,
    method: Option<String>,
    madhab: Option<String>,
}

struct UpcomingBucket {
    group_id: String,
    group_name: String,
    prayer_date: String,
    prayer: PrayerName,
    window_start: DateTime<Utc>,
    window_end: DateTime<Utc>,
    minutes_before_end: u32,
    isha_bedtime_enabled: bool,
    isha_bedtime: String,
    timezone: String,
    participants: Vec<SpectatorAlertTargetDto>,
}

pub async fn get_upcoming_spectator_alerts(
    State(state): State<AppState>,
    auth: AuthUser,
    Query(query): Query<UpcomingSpectatorAlertsQuery>,
) -> Result<Json<UpcomingSpectatorAlertsResponse>, AppError> {
    let forward_days = query.days.unwrap_or(7).clamp(1, 14) as i64;
    let now = Utc::now();
    let min_end = now + Duration::seconds(MIN_REMAINING_SECS_TO_NOTIFY);

    let alerts = state.db.with_conn(|conn| {
        let rows: Vec<UpcomingMemberRow> = {
            let mut stmt = conn.prepare(
                "SELECT sas.group_id,
                        g.name,
                        sas.minutes_before_end,
                        sas.isha_bedtime_enabled,
                        sas.isha_bedtime,
                        pm.user_id,
                        pu.display_name,
                        pu.latitude,
                        pu.longitude,
                        pu.timezone,
                        pu.calculation_method,
                        pu.madhab
                 FROM spectator_alert_settings sas
                 JOIN group_members sm
                   ON sm.group_id = sas.group_id
                  AND sm.user_id = sas.user_id
                  AND sm.role = 'spectator'
                 JOIN groups g
                   ON g.id = sas.group_id
                 JOIN group_members pm
                   ON pm.group_id = sas.group_id
                  AND pm.role IN ('admin', 'member')
                 JOIN users pu
                   ON pu.id = pm.user_id
                 WHERE sas.user_id = ?1
                   AND sas.enabled != 0
                   AND pu.latitude IS NOT NULL
                   AND pu.longitude IS NOT NULL
                   AND pu.timezone IS NOT NULL
                   AND NOT EXISTS (
                       SELECT 1 FROM spectator_alert_muted_participants mp
                       WHERE mp.spectator_user_id = sas.user_id
                         AND mp.group_id = sas.group_id
                         AND mp.participant_user_id = pm.user_id
                   )
                 ORDER BY sas.group_id ASC, LOWER(pu.display_name) ASC, pu.id ASC",
            )?;
            let mapped = stmt.query_map(rusqlite::params![auth.user.id], |row| {
                let raw_mins: i64 = row.get(2)?;
                let clamped = raw_mins.clamp(
                    i64::from(MIN_REMINDER_MINUTES),
                    i64::from(MAX_REMINDER_MINUTES),
                ) as u32;
                let bedtime_enabled_int: i64 = row.get(3)?;
                let raw_bedtime: String = row.get(4)?;
                Ok(UpcomingMemberRow {
                    group_id: row.get(0)?,
                    group_name: row.get(1)?,
                    minutes_before_end: clamped,
                    isha_bedtime_enabled: bedtime_enabled_int != 0,
                    isha_bedtime: normalize_isha_bedtime(&raw_bedtime),
                    participant_user_id: row.get(5)?,
                    display_name: row.get(6)?,
                    latitude: row.get(7)?,
                    longitude: row.get(8)?,
                    timezone: row.get(9)?,
                    method: row.get(10)?,
                    madhab: row.get(11)?,
                })
            })?;
            mapped.collect::<Result<Vec<_>, _>>()?
        };

        let mut logged_cache: HashMap<String, HashSet<(String, PrayerName)>> = HashMap::new();
        let mut buckets: BTreeMap<(String, String, PrayerName, i64), UpcomingBucket> =
            BTreeMap::new();

        for item in rows {
            let Ok(tz) = item.timezone.parse::<chrono_tz::Tz>() else {
                continue;
            };
            let method = item
                .method
                .as_deref()
                .and_then(CalculationMethodDto::parse)
                .unwrap_or(CalculationMethodDto::MuslimWorldLeague);
            let madhab = item
                .madhab
                .as_deref()
                .and_then(MadhabDto::parse)
                .unwrap_or(MadhabDto::Shafi);

            let today = now.with_timezone(&tz).date_naive();
            let start_date = today.pred_opt().unwrap_or(today);
            let end_date_exclusive = today + Duration::days(forward_days);
            let start_str = start_date.format("%Y-%m-%d").to_string();
            let end_str = end_date_exclusive.format("%Y-%m-%d").to_string();

            if !logged_cache.contains_key(&item.participant_user_id) {
                let mut stmt = conn.prepare(
                    "SELECT prayer_date, prayer
                     FROM prayer_logs
                     WHERE user_id = ?1 AND prayer_date >= ?2 AND prayer_date < ?3",
                )?;
                let logged_rows = stmt.query_map(
                    rusqlite::params![item.participant_user_id, start_str, end_str],
                    |row| Ok((row.get::<_, String>(0)?, row.get::<_, String>(1)?)),
                )?;
                let mut set = HashSet::new();
                for lr in logged_rows {
                    let (d, p_str) = lr?;
                    if let Some(p) = PrayerName::parse(&p_str) {
                        set.insert((d, p));
                    }
                }
                logged_cache.insert(item.participant_user_id.clone(), set);
            }
            let logged_set = logged_cache
                .get(&item.participant_user_id)
                .expect("populated above");

            let mut cursor = start_date;
            while cursor < end_date_exclusive {
                if let Ok(windows) =
                    compute_day_windows(item.latitude, item.longitude, tz, method, madhab, cursor)
                {
                    let date_str = cursor.format("%Y-%m-%d").to_string();
                    for w in windows {
                        if w.window_end <= min_end {
                            continue;
                        }
                        if logged_set.contains(&(date_str.clone(), w.prayer)) {
                            continue;
                        }
                        let end_bucket = w.window_end.timestamp().div_euclid(60);
                        let key = (item.group_id.clone(), date_str.clone(), w.prayer, end_bucket);
                        let entry = buckets.entry(key).or_insert_with(|| UpcomingBucket {
                            group_id: item.group_id.clone(),
                            group_name: item.group_name.clone(),
                            prayer_date: date_str.clone(),
                            prayer: w.prayer,
                            window_start: w.window_start,
                            window_end: w.window_end,
                            minutes_before_end: item.minutes_before_end,
                            isha_bedtime_enabled: item.isha_bedtime_enabled,
                            isha_bedtime: item.isha_bedtime.clone(),
                            timezone: tz.name().to_string(),
                            participants: Vec::new(),
                        });
                        if w.window_start < entry.window_start {
                            entry.window_start = w.window_start;
                        }
                        if w.window_end < entry.window_end {
                            entry.window_end = w.window_end;
                        }
                        if !entry
                            .participants
                            .iter()
                            .any(|p| p.user_id == item.participant_user_id)
                        {
                            entry.participants.push(SpectatorAlertTargetDto {
                                user_id: item.participant_user_id.clone(),
                                display_name: item.display_name.clone(),
                            });
                        }
                    }
                }
                cursor = match cursor.succ_opt() {
                    Some(next) => next,
                    None => break,
                };
            }
        }

        let mut list: Vec<UpcomingBucket> = buckets.into_values().collect();
        for bucket in &mut list {
            bucket.participants.sort_by(|a, b| {
                a.display_name
                    .to_ascii_lowercase()
                    .cmp(&b.display_name.to_ascii_lowercase())
                    .then_with(|| a.user_id.cmp(&b.user_id))
            });
        }
        list.sort_by(|a, b| {
            a.window_end
                .cmp(&b.window_end)
                .then_with(|| a.group_name.cmp(&b.group_name))
                .then_with(|| a.prayer.cmp(&b.prayer))
        });

        Ok(list
            .into_iter()
            .map(|b| UpcomingSpectatorAlertWindowDto {
                group_id: b.group_id,
                group_name: b.group_name,
                prayer_date: b.prayer_date,
                prayer: b.prayer,
                window_start: b.window_start.to_rfc3339(),
                window_end: b.window_end.to_rfc3339(),
                minutes_before_end: b.minutes_before_end,
                isha_bedtime_enabled: b.isha_bedtime_enabled,
                isha_bedtime: b.isha_bedtime,
                timezone: b.timezone,
                participants: b.participants,
            })
            .collect::<Vec<_>>())
    })?;

    Ok(Json(UpcomingSpectatorAlertsResponse { alerts }))
}

pub async fn check_spectator_alert(
    State(state): State<AppState>,
    auth: AuthUser,
    Query(query): Query<CheckSpectatorAlertQuery>,
) -> Result<Json<SpectatorAlertCheckResponse>, AppError> {
    let group_id = query.group_id.trim().to_string();
    if group_id.is_empty() {
        return Err(AppError::BadRequest("group_id is required".to_string()));
    }
    let date = NaiveDate::parse_from_str(query.date.trim(), "%Y-%m-%d").map_err(|_| {
        AppError::BadRequest("Invalid date format, expected YYYY-MM-DD".to_string())
    })?;
    let date_str = date.format("%Y-%m-%d").to_string();
    let prayer = PrayerName::parse(&query.prayer)
        .ok_or_else(|| AppError::BadRequest(format!("Invalid prayer: {}", query.prayer)))?;

    let requested_ids: HashSet<String> = query
        .participant_ids
        .as_deref()
        .unwrap_or("")
        .split(',')
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(ToString::to_string)
        .collect();

    let result = state.db.with_conn(|conn| {
        let active_group_name: Option<String> = conn
            .query_row(
                "SELECT g.name
                 FROM spectator_alert_settings sas
                 JOIN group_members sm
                   ON sm.group_id = sas.group_id
                  AND sm.user_id = sas.user_id
                  AND sm.role = 'spectator'
                 JOIN groups g
                   ON g.id = sas.group_id
                 WHERE sas.user_id = ?1
                   AND sas.group_id = ?2
                   AND sas.enabled != 0",
                rusqlite::params![auth.user.id, group_id],
                |row| row.get(0),
            )
            .optional()?;

        let Some(group_name) = active_group_name else {
            return Ok(SpectatorAlertCheckResponse {
                active: false,
                group_name: None,
                unlogged_participants: Vec::new(),
            });
        };

        if requested_ids.is_empty() {
            return Ok(SpectatorAlertCheckResponse {
                active: true,
                group_name: Some(group_name),
                unlogged_participants: Vec::new(),
            });
        }

        let mut stmt = conn.prepare(
            "SELECT pm.user_id, pu.display_name
             FROM group_members pm
             JOIN users pu ON pu.id = pm.user_id
             WHERE pm.group_id = ?1
               AND pm.role IN ('admin', 'member')
               AND NOT EXISTS (
                   SELECT 1 FROM spectator_alert_muted_participants mp
                   WHERE mp.spectator_user_id = ?2
                     AND mp.group_id = ?1
                     AND mp.participant_user_id = pm.user_id
               )
               AND NOT EXISTS (
                   SELECT 1 FROM prayer_logs pl
                   WHERE pl.user_id = pm.user_id
                     AND pl.prayer_date = ?3
                     AND pl.prayer = ?4
               )
             ORDER BY LOWER(pu.display_name) ASC, pu.id ASC",
        )?;

        let rows = stmt.query_map(
            rusqlite::params![group_id, auth.user.id, date_str, prayer.as_str()],
            |row| {
                Ok(SpectatorAlertTargetDto {
                    user_id: row.get(0)?,
                    display_name: row.get(1)?,
                })
            },
        )?;

        let mut unlogged = Vec::new();
        for row in rows {
            let target = row?;
            if requested_ids.contains(&target.user_id) {
                unlogged.push(target);
            }
        }

        Ok(SpectatorAlertCheckResponse {
            active: true,
            group_name: Some(group_name),
            unlogged_participants: unlogged,
        })
    })?;

    Ok(Json(result))
}
