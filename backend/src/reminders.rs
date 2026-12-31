use std::collections::{BTreeMap, HashMap};
use std::time::Duration as StdDuration;

use chrono::{DateTime, Duration, NaiveDate, Utc};
use rusqlite::{Connection, OptionalExtension};

use crate::error::AppError;
use crate::models::{
    CalculationMethodDto, MadhabDto, PrayerName, DEFAULT_REMINDER_MINUTES, MAX_REMINDER_MINUTES,
    MIN_REMINDER_MINUTES,
};
use crate::prayer_times::{compute_day_windows, ComputedPrayerWindow};
use crate::state::AppState;
use crate::web_push::{
    send_web_push, PushNotificationPayload, PushSendResult, PushSubscriptionRecord,
};

const SCHEDULER_INTERVAL_SECS: u64 = 30;
pub const MIN_REMAINING_SECS_TO_NOTIFY: i64 = 10;

#[derive(Debug, Clone)]
pub struct DueReminder {
    pub user_id: String,
    pub prayer_date: String,
    pub prayer: PrayerName,
    pub window_end: DateTime<Utc>,
    pub timezone: chrono_tz::Tz,
    pub remaining_minutes: u32,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct DueSpectatorParticipant {
    pub user_id: String,
    pub display_name: String,
}

#[derive(Debug, Clone)]
pub struct DueSpectatorAlert {
    pub spectator_user_id: String,
    pub group_id: String,
    pub group_name: String,
    pub prayer_date: String,
    pub prayer: PrayerName,
    pub window_start: DateTime<Utc>,
    pub window_end: DateTime<Utc>,
    pub timezone: chrono_tz::Tz,
    pub remaining_minutes: u32,
    pub participants: Vec<DueSpectatorParticipant>,
}

/// Evaluates whether a reminder notification should fire at `now` for a prayer window.
///
/// Trigger time is `max(window_start, window_end - minutes_before_end)` so a reminder never
/// fires before the prayer window actually begins. Returns `Some(remaining_minutes)` when
/// `now` is at or past the trigger time and strictly before the window closes (with a small
/// 10-second guard so we do not send a notification right as the window expires).
pub fn evaluate_reminder_trigger(
    window_start: DateTime<Utc>,
    window_end: DateTime<Utc>,
    minutes_before_end: u32,
    now: DateTime<Utc>,
) -> Option<u32> {
    if window_end <= window_start {
        return None;
    }
    let clamped_mins = minutes_before_end.clamp(MIN_REMINDER_MINUTES, MAX_REMINDER_MINUTES);
    let raw_trigger = window_end - Duration::minutes(i64::from(clamped_mins));
    let trigger_at = raw_trigger.max(window_start);

    let remaining_secs = (window_end - now).num_seconds();
    if now < trigger_at || remaining_secs < MIN_REMAINING_SECS_TO_NOTIFY {
        return None;
    }

    let remaining_mins = ((remaining_secs + 59) / 60).max(1) as u32;
    Some(remaining_mins)
}

pub fn build_reminder_payload(reminder: &DueReminder) -> PushNotificationPayload {
    let prayer_label = reminder.prayer.label();
    let title = format!("{prayer_label} ends in {} min", reminder.remaining_minutes);

    let end_local_hm = reminder
        .window_end
        .with_timezone(&reminder.timezone)
        .format("%H:%M");
    let body = format!(
        "{prayer_label} window ends at {end_local_hm}. Pray and log it before time runs out."
    );
    let tag = format!(
        "salawat-reminder-{}-{}",
        reminder.prayer_date,
        reminder.prayer.as_str()
    );
    let url = "/?tab=today".to_string();

    PushNotificationPayload {
        title,
        body,
        tag,
        url,
        kind: None,
        prayer: Some(reminder.prayer),
        prayer_date: Some(reminder.prayer_date.clone()),
        window_end: Some(reminder.window_end.to_rfc3339()),
        timezone: Some(reminder.timezone.name().to_string()),
        group_id: None,
        group_name: None,
        participants: None,
        remaining_minutes: None,
    }
}

pub fn format_spectator_participant_names(names: &[String]) -> String {
    match names.len() {
        0 => "A participant".to_string(),
        1 => names[0].clone(),
        2 => format!("{} & {}", names[0], names[1]),
        n => {
            let others = n - 2;
            let suffix = if others == 1 { "other" } else { "others" };
            format!("{}, {} & {} {}", names[0], names[1], others, suffix)
        }
    }
}

pub fn format_spectator_alert_title(names: &[String], prayer: PrayerName) -> String {
    let verb = if names.len() <= 1 { "hasn't" } else { "haven't" };
    format!(
        "{} {verb} prayed {}",
        format_spectator_participant_names(names),
        prayer.label()
    )
}

pub fn build_spectator_alert_payload(alert: &DueSpectatorAlert) -> PushNotificationPayload {
    let names: Vec<String> = alert
        .participants
        .iter()
        .map(|p| p.display_name.clone())
        .collect();
    let title = format_spectator_alert_title(&names, alert.prayer);
    let end_local_hm = alert
        .window_end
        .with_timezone(&alert.timezone)
        .format("%H:%M");
    let body = format!(
        "{} · {} ends in {} min (at {}).",
        alert.group_name,
        alert.prayer.label(),
        alert.remaining_minutes,
        end_local_hm
    );
    let end_bucket = alert.window_end.timestamp().div_euclid(60);
    let tag = format!(
        "salawat-spectator-{}-{}-{}-{}",
        alert.group_id,
        alert.prayer_date,
        alert.prayer.as_str(),
        end_bucket
    );
    let url = format!(
        "/?tab=leaderboard&group={}",
        crate::routes::groups::url_encode(&alert.group_id)
    );

    PushNotificationPayload {
        title,
        body,
        tag,
        url,
        kind: Some("spectator_alert".to_string()),
        prayer: Some(alert.prayer),
        prayer_date: Some(alert.prayer_date.clone()),
        window_end: Some(alert.window_end.to_rfc3339()),
        timezone: Some(alert.timezone.name().to_string()),
        group_id: Some(alert.group_id.clone()),
        group_name: Some(alert.group_name.clone()),
        participants: Some(names),
        remaining_minutes: Some(alert.remaining_minutes),
    }
}

struct CandidateUser {
    user_id: String,
    minutes_before_end: u32,
    latitude: f64,
    longitude: f64,
    timezone: String,
    method: Option<String>,
    madhab: Option<String>,
}

/// Scans all users with reminders enabled, a configured personal prayer location,
/// and at least one active Web Push subscription, returning unlogged, unsent
/// prayer reminders whose lead-time window is currently due. Works with 0+ groups.
pub fn collect_due_reminders(
    conn: &Connection,
    now: DateTime<Utc>,
) -> Result<Vec<DueReminder>, AppError> {
    let mut stmt = conn.prepare(
        "SELECT u.id,
                u.reminder_minutes_before_end,
                u.latitude,
                u.longitude,
                u.timezone,
                u.calculation_method,
                u.madhab
         FROM users u
         WHERE u.reminder_enabled != 0
           AND u.latitude IS NOT NULL
           AND u.longitude IS NOT NULL
           AND u.timezone IS NOT NULL
           AND EXISTS (SELECT 1 FROM push_subscriptions ps WHERE ps.user_id = u.id)",
    )?;

    let candidates: Vec<CandidateUser> = stmt
        .query_map([], |row| {
            let raw_mins: i64 = row.get(1)?;
            let clamped = raw_mins.clamp(
                i64::from(MIN_REMINDER_MINUTES),
                i64::from(MAX_REMINDER_MINUTES),
            ) as u32;
            Ok(CandidateUser {
                user_id: row.get(0)?,
                minutes_before_end: clamped,
                latitude: row.get(2)?,
                longitude: row.get(3)?,
                timezone: row.get(4)?,
                method: row.get(5)?,
                madhab: row.get(6)?,
            })
        })?
        .collect::<Result<Vec<_>, _>>()?;

    let mut due = Vec::new();

    for c in candidates {
        let Ok(tz) = c.timezone.parse::<chrono_tz::Tz>() else {
            continue;
        };
        let method = c
            .method
            .as_deref()
            .and_then(CalculationMethodDto::parse)
            .unwrap_or(CalculationMethodDto::MuslimWorldLeague);
        let madhab = c
            .madhab
            .as_deref()
            .and_then(MadhabDto::parse)
            .unwrap_or(MadhabDto::Shafi);

        let local_today = now.with_timezone(&tz).date_naive();
        // Check both yesterday and today so post-midnight Isha (which ends at next day's Fajr)
        // is reliably evaluated on the correct prayer_date.
        let dates_to_check = [local_today.pred_opt(), Some(local_today)];

        for date in dates_to_check.into_iter().flatten() {
            let Ok(windows) =
                compute_day_windows(c.latitude, c.longitude, tz, method, madhab, date)
            else {
                continue;
            };
            let date_str = date.format("%Y-%m-%d").to_string();

            for w in windows {
                let Some(remaining_minutes) = evaluate_reminder_trigger(
                    w.window_start,
                    w.window_end,
                    c.minutes_before_end,
                    now,
                ) else {
                    continue;
                };

                let already_logged: Option<String> = conn
                    .query_row(
                        "SELECT id FROM prayer_logs
                         WHERE user_id = ?1 AND prayer_date = ?2 AND prayer = ?3",
                        rusqlite::params![c.user_id, date_str, w.prayer.as_str()],
                        |row| row.get(0),
                    )
                    .optional()?;
                if already_logged.is_some() {
                    continue;
                }

                let already_sent: Option<String> = conn
                    .query_row(
                        "SELECT sent_at FROM sent_reminders
                         WHERE user_id = ?1 AND prayer_date = ?2 AND prayer = ?3",
                        rusqlite::params![c.user_id, date_str, w.prayer.as_str()],
                        |row| row.get(0),
                    )
                    .optional()?;
                if already_sent.is_some() {
                    continue;
                }

                due.push(DueReminder {
                    user_id: c.user_id.clone(),
                    prayer_date: date_str.clone(),
                    prayer: w.prayer,
                    window_end: w.window_end,
                    timezone: tz,
                    remaining_minutes,
                });
            }
        }
    }

    Ok(due)
}

struct SpectatorAlertCandidateRow {
    spectator_user_id: String,
    group_id: String,
    group_name: String,
    minutes_before_end: u32,
    participant_user_id: String,
    participant_display_name: String,
    latitude: f64,
    longitude: f64,
    timezone: String,
    method: Option<String>,
    madhab: Option<String>,
}

/// Scans all spectators with per-group alerts enabled and at least one Web Push subscription,
/// returning due unlogged participant alerts combined by `(spectator, group, date, prayer, window_end_minute)`.
pub fn collect_due_spectator_alerts(
    conn: &Connection,
    now: DateTime<Utc>,
) -> Result<Vec<DueSpectatorAlert>, AppError> {
    let mut stmt = conn.prepare(
        "SELECT sas.user_id,
                sas.group_id,
                g.name,
                sas.minutes_before_end,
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
         WHERE sas.enabled != 0
           AND pu.latitude IS NOT NULL
           AND pu.longitude IS NOT NULL
           AND pu.timezone IS NOT NULL
           AND EXISTS (SELECT 1 FROM push_subscriptions ps WHERE ps.user_id = sas.user_id)
           AND NOT EXISTS (
               SELECT 1 FROM spectator_alert_muted_participants mp
               WHERE mp.spectator_user_id = sas.user_id
                 AND mp.group_id = sas.group_id
                 AND mp.participant_user_id = pm.user_id
           )
         ORDER BY sas.user_id ASC, sas.group_id ASC, LOWER(pu.display_name) ASC, pu.id ASC",
    )?;

    let candidates: Vec<SpectatorAlertCandidateRow> = stmt
        .query_map([], |row| {
            let raw_mins: i64 = row.get(3)?;
            let clamped = raw_mins.clamp(
                i64::from(MIN_REMINDER_MINUTES),
                i64::from(MAX_REMINDER_MINUTES),
            ) as u32;
            Ok(SpectatorAlertCandidateRow {
                spectator_user_id: row.get(0)?,
                group_id: row.get(1)?,
                group_name: row.get(2)?,
                minutes_before_end: clamped,
                participant_user_id: row.get(4)?,
                participant_display_name: row.get(5)?,
                latitude: row.get(6)?,
                longitude: row.get(7)?,
                timezone: row.get(8)?,
                method: row.get(9)?,
                madhab: row.get(10)?,
            })
        })?
        .collect::<Result<Vec<_>, _>>()?;

    let mut windows_cache: HashMap<(String, NaiveDate), Vec<ComputedPrayerWindow>> = HashMap::new();
    let mut grouped: BTreeMap<(String, String, String, PrayerName, i64), DueSpectatorAlert> =
        BTreeMap::new();

    for c in candidates {
        let Ok(tz) = c.timezone.parse::<chrono_tz::Tz>() else {
            continue;
        };
        let method = c
            .method
            .as_deref()
            .and_then(CalculationMethodDto::parse)
            .unwrap_or(CalculationMethodDto::MuslimWorldLeague);
        let madhab = c
            .madhab
            .as_deref()
            .and_then(MadhabDto::parse)
            .unwrap_or(MadhabDto::Shafi);

        let local_today = now.with_timezone(&tz).date_naive();
        let dates_to_check = [local_today.pred_opt(), Some(local_today)];

        for date in dates_to_check.into_iter().flatten() {
            let cache_key = (c.participant_user_id.clone(), date);
            if !windows_cache.contains_key(&cache_key) {
                match compute_day_windows(c.latitude, c.longitude, tz, method, madhab, date) {
                    Ok(computed) => {
                        windows_cache.insert(cache_key.clone(), computed);
                    }
                    Err(_) => continue,
                }
            }
            let Some(windows) = windows_cache.get(&cache_key) else {
                continue;
            };
            let date_str = date.format("%Y-%m-%d").to_string();

            for w in windows {
                let Some(remaining_minutes) = evaluate_reminder_trigger(
                    w.window_start,
                    w.window_end,
                    c.minutes_before_end,
                    now,
                ) else {
                    continue;
                };

                let already_logged: Option<String> = conn
                    .query_row(
                        "SELECT id FROM prayer_logs
                         WHERE user_id = ?1 AND prayer_date = ?2 AND prayer = ?3",
                        rusqlite::params![c.participant_user_id, date_str, w.prayer.as_str()],
                        |row| row.get(0),
                    )
                    .optional()?;
                if already_logged.is_some() {
                    continue;
                }

                let already_sent: Option<String> = conn
                    .query_row(
                        "SELECT sent_at FROM sent_spectator_reminders
                         WHERE spectator_user_id = ?1
                           AND group_id = ?2
                           AND participant_user_id = ?3
                           AND prayer_date = ?4
                           AND prayer = ?5",
                        rusqlite::params![
                            c.spectator_user_id,
                            c.group_id,
                            c.participant_user_id,
                            date_str,
                            w.prayer.as_str()
                        ],
                        |row| row.get(0),
                    )
                    .optional()?;
                if already_sent.is_some() {
                    continue;
                }

                let end_bucket = w.window_end.timestamp().div_euclid(60);
                let bucket_key = (
                    c.spectator_user_id.clone(),
                    c.group_id.clone(),
                    date_str.clone(),
                    w.prayer,
                    end_bucket,
                );
                let entry = grouped.entry(bucket_key).or_insert_with(|| DueSpectatorAlert {
                    spectator_user_id: c.spectator_user_id.clone(),
                    group_id: c.group_id.clone(),
                    group_name: c.group_name.clone(),
                    prayer_date: date_str.clone(),
                    prayer: w.prayer,
                    window_start: w.window_start,
                    window_end: w.window_end,
                    timezone: tz,
                    remaining_minutes,
                    participants: Vec::new(),
                });
                if w.window_start < entry.window_start {
                    entry.window_start = w.window_start;
                }
                if w.window_end < entry.window_end {
                    entry.window_end = w.window_end;
                }
                if remaining_minutes < entry.remaining_minutes {
                    entry.remaining_minutes = remaining_minutes;
                }
                if !entry
                    .participants
                    .iter()
                    .any(|p| p.user_id == c.participant_user_id)
                {
                    entry.participants.push(DueSpectatorParticipant {
                        user_id: c.participant_user_id.clone(),
                        display_name: c.participant_display_name.clone(),
                    });
                }
            }
        }
    }

    let mut alerts: Vec<DueSpectatorAlert> = grouped.into_values().collect();
    for alert in &mut alerts {
        alert.participants.sort_by(|a, b| {
            a.display_name
                .to_ascii_lowercase()
                .cmp(&b.display_name.to_ascii_lowercase())
                .then_with(|| a.user_id.cmp(&b.user_id))
        });
    }
    Ok(alerts)
}

pub fn load_user_push_subscriptions(
    conn: &Connection,
    user_id: &str,
) -> Result<Vec<PushSubscriptionRecord>, AppError> {
    let mut stmt = conn.prepare(
        "SELECT id, user_id, endpoint, p256dh, auth
         FROM push_subscriptions
         WHERE user_id = ?1",
    )?;
    let rows = stmt.query_map(rusqlite::params![user_id], |row| {
        Ok(PushSubscriptionRecord {
            id: row.get(0)?,
            user_id: row.get(1)?,
            endpoint: row.get(2)?,
            p256dh: row.get(3)?,
            auth: row.get(4)?,
        })
    })?;

    let mut subs = Vec::new();
    for r in rows {
        subs.push(r?);
    }
    Ok(subs)
}

/// Runs one scheduler tick: finds due personal reminders and spectator alerts,
/// claims them in `sent_reminders` / `sent_spectator_reminders`,
/// dispatches encrypted Web Push notifications, cleans up 404/410 subscriptions,
/// and prunes old sent records.
pub async fn run_reminder_tick(state: &AppState, now: DateTime<Utc>) -> Result<usize, AppError> {
    let (due_reminders, due_spectator_alerts, subs_by_user) = state.db.with_conn(|conn| {
        let due = collect_due_reminders(conn, now)?;
        let spectator_due = collect_due_spectator_alerts(conn, now)?;
        let mut subs_map: HashMap<String, Vec<PushSubscriptionRecord>> = HashMap::new();
        for item in &due {
            if !subs_map.contains_key(&item.user_id) {
                let subs = load_user_push_subscriptions(conn, &item.user_id)?;
                subs_map.insert(item.user_id.clone(), subs);
            }
        }
        for alert in &spectator_due {
            if !subs_map.contains_key(&alert.spectator_user_id) {
                let subs = load_user_push_subscriptions(conn, &alert.spectator_user_id)?;
                subs_map.insert(alert.spectator_user_id.clone(), subs);
            }
        }
        Ok((due, spectator_due, subs_map))
    })?;

    let mut delivered_reminders = 0usize;
    let now_rfc3339 = now.to_rfc3339();

    for reminder in due_reminders {
        let Some(subs) = subs_by_user.get(&reminder.user_id) else {
            continue;
        };
        if subs.is_empty() {
            continue;
        }

        // Claim row before sending to guarantee at-most-once delivery even across concurrent ticks.
        let claimed = state.db.with_conn(|conn| {
            let changed = conn.execute(
                "INSERT OR IGNORE INTO sent_reminders (user_id, prayer_date, prayer, sent_at)
                 VALUES (?1, ?2, ?3, ?4)",
                rusqlite::params![
                    reminder.user_id,
                    reminder.prayer_date,
                    reminder.prayer.as_str(),
                    now_rfc3339
                ],
            )?;
            Ok(changed > 0)
        })?;
        if !claimed {
            continue;
        }

        let payload = build_reminder_payload(&reminder);
        let ttl_seconds = (reminder.window_end - now)
            .num_seconds()
            .clamp(60, 3600) as u32;

        let mut sent_any = false;
        let mut failed_any = false;
        let mut gone_ids = Vec::new();

        for sub in subs {
            match send_web_push(&state.http_client, &state.vapid_keys, sub, &payload, ttl_seconds)
                .await
            {
                PushSendResult::Delivered => {
                    sent_any = true;
                }
                PushSendResult::Gone => {
                    gone_ids.push(sub.id.clone());
                }
                PushSendResult::Failed(err) => {
                    failed_any = true;
                    tracing::warn!(
                        user_id = %reminder.user_id,
                        prayer = %reminder.prayer.as_str(),
                        error = %err,
                        "Failed to deliver prayer reminder push"
                    );
                }
            }
        }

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

        if sent_any {
            delivered_reminders += 1;
        } else if failed_any {
            // Release claim so a transient network error can retry on the next tick.
            let _ = state.db.with_conn(|conn| {
                conn.execute(
                    "DELETE FROM sent_reminders
                     WHERE user_id = ?1 AND prayer_date = ?2 AND prayer = ?3",
                    rusqlite::params![
                        reminder.user_id,
                        reminder.prayer_date,
                        reminder.prayer.as_str()
                    ],
                )?;
                Ok(())
            });
        }
    }

    for mut alert in due_spectator_alerts {
        let Some(subs) = subs_by_user.get(&alert.spectator_user_id) else {
            continue;
        };
        if subs.is_empty() {
            continue;
        }

        // Claim each participant row before sending to guarantee at-most-once delivery.
        let claimed_participants: Vec<DueSpectatorParticipant> = state.db.with_conn(|conn| {
            let mut claimed = Vec::new();
            for p in &alert.participants {
                let changed = conn.execute(
                    "INSERT OR IGNORE INTO sent_spectator_reminders (
                        spectator_user_id, group_id, participant_user_id, prayer_date, prayer, sent_at
                     ) VALUES (?1, ?2, ?3, ?4, ?5, ?6)",
                    rusqlite::params![
                        alert.spectator_user_id,
                        alert.group_id,
                        p.user_id,
                        alert.prayer_date,
                        alert.prayer.as_str(),
                        now_rfc3339
                    ],
                )?;
                if changed > 0 {
                    claimed.push(p.clone());
                }
            }
            Ok(claimed)
        })?;
        if claimed_participants.is_empty() {
            continue;
        }
        alert.participants = claimed_participants;

        let payload = build_spectator_alert_payload(&alert);
        let ttl_seconds = (alert.window_end - now)
            .num_seconds()
            .clamp(60, 3600) as u32;

        let mut sent_any = false;
        let mut failed_any = false;
        let mut gone_ids = Vec::new();

        for sub in subs {
            match send_web_push(&state.http_client, &state.vapid_keys, sub, &payload, ttl_seconds)
                .await
            {
                PushSendResult::Delivered => {
                    sent_any = true;
                }
                PushSendResult::Gone => {
                    gone_ids.push(sub.id.clone());
                }
                PushSendResult::Failed(err) => {
                    failed_any = true;
                    tracing::warn!(
                        spectator_user_id = %alert.spectator_user_id,
                        group_id = %alert.group_id,
                        prayer = %alert.prayer.as_str(),
                        error = %err,
                        "Failed to deliver spectator prayer alert push"
                    );
                }
            }
        }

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

        if sent_any {
            delivered_reminders += 1;
        } else if failed_any {
            // Release claims so a transient network error can retry on the next tick.
            let _ = state.db.with_conn(|conn| {
                for p in &alert.participants {
                    conn.execute(
                        "DELETE FROM sent_spectator_reminders
                         WHERE spectator_user_id = ?1
                           AND group_id = ?2
                           AND participant_user_id = ?3
                           AND prayer_date = ?4
                           AND prayer = ?5",
                        rusqlite::params![
                            alert.spectator_user_id,
                            alert.group_id,
                            p.user_id,
                            alert.prayer_date,
                            alert.prayer.as_str()
                        ],
                    )?;
                }
                Ok(())
            });
        }
    }

    // Periodically keep sent reminder tables compact (retain last 7 days).
    let cutoff = (now - Duration::days(7)).to_rfc3339();
    let _ = state.db.with_conn(|conn| {
        conn.execute(
            "DELETE FROM sent_reminders WHERE sent_at < ?1",
            rusqlite::params![cutoff],
        )?;
        conn.execute(
            "DELETE FROM sent_spectator_reminders WHERE sent_at < ?1",
            rusqlite::params![cutoff],
        )?;
        Ok(())
    });

    Ok(delivered_reminders)
}

pub fn spawn_reminder_scheduler(state: AppState) -> tokio::task::JoinHandle<()> {
    tokio::spawn(async move {
        let mut ticker = tokio::time::interval(StdDuration::from_secs(SCHEDULER_INTERVAL_SECS));
        ticker.set_missed_tick_behavior(tokio::time::MissedTickBehavior::Skip);
        loop {
            ticker.tick().await;
            if let Err(err) = run_reminder_tick(&state, Utc::now()).await {
                tracing::error!(?err, "Prayer reminder scheduler tick failed");
            }
        }
    })
}

pub fn load_user_reminder_settings(
    conn: &Connection,
    user_id: &str,
) -> Result<(bool, u32), AppError> {
    let row: Option<(i64, i64)> = conn
        .query_row(
            "SELECT reminder_enabled, reminder_minutes_before_end FROM users WHERE id = ?1",
            rusqlite::params![user_id],
            |r| Ok((r.get(0)?, r.get(1)?)),
        )
        .optional()?;
    let (enabled_int, mins) = row.unwrap_or((0, i64::from(DEFAULT_REMINDER_MINUTES)));
    let clamped = mins.clamp(
        i64::from(MIN_REMINDER_MINUTES),
        i64::from(MAX_REMINDER_MINUTES),
    ) as u32;
    Ok((enabled_int != 0, clamped))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::db::Db;
    use chrono::TimeZone;

    #[test]
    fn evaluate_trigger_respects_lead_time_bounds_and_window_start() {
        let start = Utc.with_ymd_and_hms(2026, 12, 19, 12, 0, 0).unwrap();
        let end = Utc.with_ymd_and_hms(2026, 12, 19, 13, 0, 0).unwrap();

        // 16 min before end with 15 min lead -> not yet due
        let before = Utc.with_ymd_and_hms(2026, 12, 19, 12, 44, 0).unwrap();
        assert_eq!(evaluate_reminder_trigger(start, end, 15, before), None);

        // Exactly 15 min before end -> due with 15 min remaining
        let exact = Utc.with_ymd_and_hms(2026, 12, 19, 12, 45, 0).unwrap();
        assert_eq!(evaluate_reminder_trigger(start, end, 15, exact), Some(15));

        // 25 seconds after trigger -> still rounds cleanly to 15 min remaining
        let shortly_after = Utc.with_ymd_and_hms(2026, 12, 19, 12, 45, 25).unwrap();
        assert_eq!(
            evaluate_reminder_trigger(start, end, 15, shortly_after),
            Some(15)
        );

        // 5 min before end -> due with 5 min remaining
        let late = Utc.with_ymd_and_hms(2026, 12, 19, 12, 55, 0).unwrap();
        assert_eq!(evaluate_reminder_trigger(start, end, 15, late), Some(5));

        // 5 seconds before end -> skipped (too close to expiry)
        let almost_over = Utc.with_ymd_and_hms(2026, 12, 19, 12, 59, 55).unwrap();
        assert_eq!(evaluate_reminder_trigger(start, end, 15, almost_over), None);

        // After end -> None
        let after = Utc.with_ymd_and_hms(2026, 12, 19, 13, 1, 0).unwrap();
        assert_eq!(evaluate_reminder_trigger(start, end, 15, after), None);

        // Lead time longer than 60-minute window (120m): must NOT fire before window_start
        let before_start = Utc.with_ymd_and_hms(2026, 12, 19, 11, 30, 0).unwrap();
        assert_eq!(
            evaluate_reminder_trigger(start, end, 120, before_start),
            None
        );
        assert_eq!(
            evaluate_reminder_trigger(start, end, 120, start),
            Some(60)
        );
    }

    #[test]
    fn collect_due_reminders_works_for_zero_group_user_and_skips_unconfigured_location() {
        let db = Db::open(":memory:").unwrap();
        let tz: chrono_tz::Tz = "Asia/Amman".parse().unwrap();

        let date = chrono::NaiveDate::from_ymd_opt(2026, 12, 19).unwrap();
        let windows = compute_day_windows(
            31.95,
            35.945,
            tz,
            CalculationMethodDto::JordanAwqaf,
            MadhabDto::Shafi,
            date,
        )
        .unwrap();
        let asr = &windows[2];
        let isha = &windows[4];

        db.with_conn(|conn| {
            // Solo user with 0 groups and a configured personal location
            conn.execute(
                "INSERT INTO users (id, google_sub, email, display_name, reminder_enabled, reminder_minutes_before_end, latitude, longitude, timezone, calculation_method, madhab, created_at)
                 VALUES ('u1', 'dev:u1', 'u1@example.com', 'Ahmad', 1, 20, 31.95, 35.945, 'Asia/Amman', 'jordan_awqaf', 'shafi', '2026-12-01T00:00:00Z')",
                [],
            )?;
            // Second user with reminders enabled + subscription, but NO location configured -> skipped
            conn.execute(
                "INSERT INTO users (id, google_sub, email, display_name, reminder_enabled, reminder_minutes_before_end, created_at)
                 VALUES ('u2', 'dev:u2', 'u2@example.com', 'Unconfigured', 1, 20, '2026-12-01T00:00:00Z')",
                [],
            )?;
            conn.execute(
                "INSERT INTO push_subscriptions (id, user_id, endpoint, p256dh, auth, created_at, updated_at)
                 VALUES ('ps1', 'u1', 'https://web.push.apple.com/Qtest', 'p256dh', 'auth', '2026-12-01T00:00:00Z', '2026-12-01T00:00:00Z')",
                [],
            )?;
            conn.execute(
                "INSERT INTO push_subscriptions (id, user_id, endpoint, p256dh, auth, created_at, updated_at)
                 VALUES ('ps2', 'u2', 'https://web.push.apple.com/Qtest2', 'p256dh', 'auth', '2026-12-01T00:00:00Z', '2026-12-01T00:00:00Z')",
                [],
            )?;
            Ok(())
        })
        .unwrap();

        // 1. 20 minutes before Asr ends -> due for Asr (even with 0 groups)!
        let asr_trigger = asr.window_end - Duration::minutes(20);
        let due = db
            .with_conn(|conn| collect_due_reminders(conn, asr_trigger))
            .unwrap();
        assert_eq!(due.len(), 1);
        assert_eq!(due[0].user_id, "u1");
        assert_eq!(due[0].prayer, PrayerName::Asr);
        assert_eq!(due[0].prayer_date, "2026-12-19");
        assert_eq!(due[0].remaining_minutes, 20);

        let payload = build_reminder_payload(&due[0]);
        assert_eq!(payload.title, "Asr ends in 20 min");
        assert_eq!(payload.tag, "salawat-reminder-2026-12-19-asr");
        assert_eq!(payload.url, "/?tab=today");
        assert_eq!(payload.timezone.as_deref(), Some("Asia/Amman"));

        // 2. Once logged, Asr reminder must NOT be collected!
        db.with_conn(|conn| {
            conn.execute(
                "INSERT INTO prayer_logs (id, user_id, prayer_date, prayer, prayed_at, logged_at, window_start, window_end, is_late)
                 VALUES ('l1', 'u1', '2026-12-19', 'asr', ?1, ?1, ?2, ?3, 0)",
                rusqlite::params![
                    asr.window_start.to_rfc3339(),
                    asr.window_start.to_rfc3339(),
                    asr.window_end.to_rfc3339()
                ],
            )?;
            Ok(())
        })
        .unwrap();
        let after_log = db
            .with_conn(|conn| collect_due_reminders(conn, asr_trigger))
            .unwrap();
        assert!(after_log.is_empty());

        // 3. Post-midnight Isha (2026-12-19's Isha ends on 2026-12-20 at Fajr):
        // At 15 minutes before Isha ends, local date is already 2026-12-20, yet
        // collect_due_reminders must find 2026-12-19's unlogged Isha!
        let isha_trigger = isha.window_end - Duration::minutes(15);
        assert_eq!(
            isha_trigger.with_timezone(&tz).date_naive(),
            chrono::NaiveDate::from_ymd_opt(2026, 12, 20).unwrap()
        );
        let due_isha = db
            .with_conn(|conn| collect_due_reminders(conn, isha_trigger))
            .unwrap();
        assert_eq!(due_isha.len(), 1);
        assert_eq!(due_isha[0].prayer, PrayerName::Isha);
        assert_eq!(due_isha[0].prayer_date, "2026-12-19");
        assert_eq!(due_isha[0].remaining_minutes, 15);

        // 4. Once marked sent in sent_reminders, must not duplicate!
        db.with_conn(|conn| {
            conn.execute(
                "INSERT INTO sent_reminders (user_id, prayer_date, prayer, sent_at)
                 VALUES ('u1', '2026-12-19', 'isha', ?1)",
                rusqlite::params![isha_trigger.to_rfc3339()],
            )?;
            Ok(())
        })
        .unwrap();
        let due_after_sent = db
            .with_conn(|conn| collect_due_reminders(conn, isha_trigger))
            .unwrap();
        assert!(due_after_sent.is_empty());
    }

    #[test]
    fn format_spectator_alert_title_handles_singular_pair_and_many() {
        assert_eq!(
            format_spectator_alert_title(&["Ahmad".to_string()], PrayerName::Asr),
            "Ahmad hasn't prayed Asr"
        );
        assert_eq!(
            format_spectator_alert_title(
                &["Ahmad".to_string(), "Omar".to_string()],
                PrayerName::Asr
            ),
            "Ahmad & Omar haven't prayed Asr"
        );
        assert_eq!(
            format_spectator_alert_title(
                &["Ahmad".to_string(), "Omar".to_string(), "Zaid".to_string()],
                PrayerName::Fajr
            ),
            "Ahmad, Omar & 1 other haven't prayed Fajr"
        );
        assert_eq!(
            format_spectator_alert_title(
                &[
                    "Ahmad".to_string(),
                    "Omar".to_string(),
                    "Zaid".to_string(),
                    "Bilal".to_string(),
                ],
                PrayerName::Isha
            ),
            "Ahmad, Omar & 2 others haven't prayed Isha"
        );
    }

    #[test]
    fn collect_due_spectator_alerts_combines_same_window_respects_mute_logs_and_post_midnight_isha() {
        let db = Db::open(":memory:").unwrap();
        let tz: chrono_tz::Tz = "Asia/Amman".parse().unwrap();
        let date = chrono::NaiveDate::from_ymd_opt(2026, 12, 19).unwrap();
        let windows = compute_day_windows(
            31.95,
            35.945,
            tz,
            CalculationMethodDto::JordanAwqaf,
            MadhabDto::Shafi,
            date,
        )
        .unwrap();
        let asr = &windows[2];
        let isha = &windows[4];

        db.with_conn(|conn| {
            // Parent spectator (no personal prayer location configured!)
            conn.execute(
                "INSERT INTO users (id, google_sub, email, display_name, reminder_enabled, reminder_minutes_before_end, created_at)
                 VALUES ('parent', 'dev:parent', 'parent@example.com', 'Parent', 0, 15, '2026-12-01T00:00:00Z')",
                [],
            )?;
            // Three children in the same Amman household
            for (id, name) in [("c1", "Ahmad"), ("c2", "Omar"), ("c3", "Zaid")] {
                conn.execute(
                    "INSERT INTO users (id, google_sub, email, display_name, reminder_enabled, reminder_minutes_before_end, latitude, longitude, timezone, calculation_method, madhab, created_at)
                     VALUES (?1, ?2, ?3, ?4, 0, 15, 31.95, 35.945, 'Asia/Amman', 'jordan_awqaf', 'shafi', '2026-12-01T00:00:00Z')",
                    rusqlite::params![id, format!("dev:{id}"), format!("{id}@example.com"), name],
                )?;
            }
            conn.execute(
                "INSERT INTO groups (id, name, created_by, latitude, longitude, timezone, calculation_method, madhab, scoring_config_json, created_at)
                 VALUES ('g1', 'Family', 'c1', 0.0, 0.0, 'Asia/Amman', 'jordan_awqaf', 'shafi', '{}', '2026-12-01T00:00:00Z')",
                [],
            )?;
            conn.execute(
                "INSERT INTO group_members (group_id, user_id, role, joined_at) VALUES ('g1', 'c1', 'admin', '2026-12-01T00:00:00Z')",
                [],
            )?;
            conn.execute(
                "INSERT INTO group_members (group_id, user_id, role, joined_at) VALUES ('g1', 'c2', 'member', '2026-12-01T00:00:00Z')",
                [],
            )?;
            conn.execute(
                "INSERT INTO group_members (group_id, user_id, role, joined_at) VALUES ('g1', 'c3', 'member', '2026-12-01T00:00:00Z')",
                [],
            )?;
            conn.execute(
                "INSERT INTO group_members (group_id, user_id, role, joined_at) VALUES ('g1', 'parent', 'spectator', '2026-12-01T00:00:00Z')",
                [],
            )?;
            conn.execute(
                "INSERT INTO push_subscriptions (id, user_id, endpoint, p256dh, auth, created_at, updated_at)
                 VALUES ('ps_parent', 'parent', 'https://web.push.apple.com/Qparent', 'p256dh', 'auth', '2026-12-01T00:00:00Z', '2026-12-01T00:00:00Z')",
                [],
            )?;
            conn.execute(
                "INSERT INTO spectator_alert_settings (user_id, group_id, enabled, minutes_before_end, updated_at)
                 VALUES ('parent', 'g1', 1, 20, '2026-12-01T00:00:00Z')",
                [],
            )?;
            // Mute Zaid (c3)
            conn.execute(
                "INSERT INTO spectator_alert_muted_participants (spectator_user_id, group_id, participant_user_id, created_at)
                 VALUES ('parent', 'g1', 'c3', '2026-12-01T00:00:00Z')",
                [],
            )?;
            Ok(())
        })
        .unwrap();

        // 1. 20 min before Asr ends -> Ahmad & Omar combined into ONE alert, Zaid muted!
        let asr_trigger = asr.window_end - Duration::minutes(20);
        let due = db
            .with_conn(|conn| collect_due_spectator_alerts(conn, asr_trigger))
            .unwrap();
        assert_eq!(due.len(), 1);
        assert_eq!(due[0].spectator_user_id, "parent");
        assert_eq!(due[0].group_id, "g1");
        assert_eq!(due[0].prayer, PrayerName::Asr);
        assert_eq!(due[0].participants.len(), 2);
        assert_eq!(due[0].participants[0].display_name, "Ahmad");
        assert_eq!(due[0].participants[1].display_name, "Omar");

        let payload = build_spectator_alert_payload(&due[0]);
        assert_eq!(payload.kind.as_deref(), Some("spectator_alert"));
        assert_eq!(payload.title, "Ahmad & Omar haven't prayed Asr");
        assert!(payload.body.starts_with("Family · Asr ends in 20 min"));
        assert_eq!(payload.url, "/?tab=leaderboard&group=g1");
        assert_eq!(payload.group_id.as_deref(), Some("g1"));

        // 2. Ahmad logs Asr -> only Omar remains in the alert
        db.with_conn(|conn| {
            conn.execute(
                "INSERT INTO prayer_logs (id, user_id, prayer_date, prayer, prayed_at, logged_at, window_start, window_end, is_late)
                 VALUES ('l1', 'c1', '2026-12-19', 'asr', ?1, ?1, ?2, ?3, 0)",
                rusqlite::params![
                    asr.window_start.to_rfc3339(),
                    asr.window_start.to_rfc3339(),
                    asr.window_end.to_rfc3339()
                ],
            )?;
            Ok(())
        })
        .unwrap();
        let after_one_logged = db
            .with_conn(|conn| collect_due_spectator_alerts(conn, asr_trigger))
            .unwrap();
        assert_eq!(after_one_logged.len(), 1);
        assert_eq!(after_one_logged[0].participants.len(), 1);
        assert_eq!(after_one_logged[0].participants[0].display_name, "Omar");
        assert_eq!(
            build_spectator_alert_payload(&after_one_logged[0]).title,
            "Omar hasn't prayed Asr"
        );

        // 3. Post-midnight Isha (2026-12-19's Isha ends on 2026-12-20 at Fajr)
        let isha_trigger = isha.window_end - Duration::minutes(15);
        let due_isha = db
            .with_conn(|conn| collect_due_spectator_alerts(conn, isha_trigger))
            .unwrap();
        assert_eq!(due_isha.len(), 1);
        assert_eq!(due_isha[0].prayer, PrayerName::Isha);
        assert_eq!(due_isha[0].prayer_date, "2026-12-19");
        assert_eq!(due_isha[0].participants.len(), 2);

        // 4. Once sent for Ahmad & Omar, must not duplicate
        db.with_conn(|conn| {
            for pid in ["c1", "c2"] {
                conn.execute(
                    "INSERT INTO sent_spectator_reminders (spectator_user_id, group_id, participant_user_id, prayer_date, prayer, sent_at)
                     VALUES ('parent', 'g1', ?1, '2026-12-19', 'isha', ?2)",
                    rusqlite::params![pid, isha_trigger.to_rfc3339()],
                )?;
            }
            Ok(())
        })
        .unwrap();
        let due_isha_after_sent = db
            .with_conn(|conn| collect_due_spectator_alerts(conn, isha_trigger))
            .unwrap();
        assert!(due_isha_after_sent.is_empty());
    }
}
