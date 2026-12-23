use std::collections::HashMap;

use axum::{
    extract::{Path, Query, State},
    Json,
};
use chrono::{DateTime, Datelike, Duration, NaiveDate, Utc};
use rusqlite::OptionalExtension;
use serde::Deserialize;
use uuid::Uuid;

use crate::auth::AuthUser;
use crate::error::AppError;
use crate::models::{
    DailyScheduleResponse, DeleteLogResponse, PrayerLogDto, PrayerLogMutationResponse, PrayerName,
    PrayerWindowDto, UpcomingScheduleResponse, UserLocationDto, UserLocationResponse,
    UserStreakResponse,
};
use crate::prayer_times::compute_day_windows;
use crate::routes::AppState;
use crate::streaks::{
    load_day_effective_flags, load_user_streak_summary, recompute_user_prayer_day,
};

#[derive(Deserialize)]
pub struct ScheduleQuery {
    pub date: Option<String>,
}

#[derive(Deserialize)]
pub struct UpcomingScheduleQuery {
    pub days: Option<u32>,
}

#[derive(Deserialize)]
pub struct LogsQuery {
    pub month: Option<String>,
}

#[derive(Deserialize)]
pub struct CreateLogRequest {
    pub prayer_date: String,
    pub prayer: PrayerName,
    pub prayed_at: Option<String>,
}

fn validate_location(lat: f64, lon: f64, timezone: &str) -> Result<chrono_tz::Tz, AppError> {
    if !lat.is_finite() || !(-90.0..=90.0).contains(&lat) {
        return Err(AppError::BadRequest(
            "latitude must be between -90 and 90".to_string(),
        ));
    }
    if !lon.is_finite() || !(-180.0..=180.0).contains(&lon) {
        return Err(AppError::BadRequest(
            "longitude must be between -180 and 180".to_string(),
        ));
    }
    timezone
        .trim()
        .parse::<chrono_tz::Tz>()
        .map_err(|_| AppError::BadRequest(format!("Invalid IANA timezone: {timezone}")))
}

fn parse_prayer_log_row(row: &rusqlite::Row<'_>) -> rusqlite::Result<PrayerLogDto> {
    let prayer_str: String = row.get(3)?;
    let prayer = PrayerName::parse(&prayer_str).unwrap_or(PrayerName::Fajr);
    let is_late_int: i64 = row.get(8)?;
    Ok(PrayerLogDto {
        id: row.get(0)?,
        user_id: row.get(1)?,
        prayer_date: row.get(2)?,
        prayer,
        prayed_at: row.get(4)?,
        logged_at: row.get(5)?,
        window_start: row.get(6)?,
        window_end: row.get(7)?,
        is_late: is_late_int != 0,
    })
}

pub async fn get_my_location(auth: AuthUser) -> Json<UserLocationResponse> {
    Json(UserLocationResponse {
        configured: auth.user.location.is_some(),
        location: auth.user.location,
    })
}

pub async fn update_my_location(
    State(state): State<AppState>,
    auth: AuthUser,
    Json(body): Json<UserLocationDto>,
) -> Result<Json<UserLocationResponse>, AppError> {
    let tz = validate_location(body.latitude, body.longitude, &body.timezone)?;
    let normalized = UserLocationDto {
        latitude: body.latitude,
        longitude: body.longitude,
        timezone: tz.name().to_string(),
        calculation_method: body.calculation_method,
        madhab: body.madhab,
    };

    state.db.with_conn(|conn| {
        conn.execute(
            "UPDATE users
             SET latitude = ?1, longitude = ?2, timezone = ?3, calculation_method = ?4, madhab = ?5
             WHERE id = ?6",
            rusqlite::params![
                normalized.latitude,
                normalized.longitude,
                normalized.timezone,
                normalized.calculation_method.as_str(),
                normalized.madhab.as_str(),
                auth.user.id
            ],
        )?;
        Ok(())
    })?;

    Ok(Json(UserLocationResponse {
        configured: true,
        location: Some(normalized),
    }))
}

pub async fn get_schedule(
    State(state): State<AppState>,
    auth: AuthUser,
    Query(query): Query<ScheduleQuery>,
) -> Result<Json<DailyScheduleResponse>, AppError> {
    let Some(loc) = auth.user.location else {
        let date = match query.date.as_deref() {
            Some(s) => NaiveDate::parse_from_str(s.trim(), "%Y-%m-%d").map_err(|_| {
                AppError::BadRequest("Invalid date format, expected YYYY-MM-DD".to_string())
            })?,
            None => Utc::now().date_naive(),
        };
        return Ok(Json(DailyScheduleResponse {
            location_configured: false,
            date: date.format("%Y-%m-%d").to_string(),
            timezone: None,
            location: None,
            prayers: Vec::new(),
            day_completed: false,
            day_preserved: false,
            streak: None,
        }));
    };

    let tz: chrono_tz::Tz = loc
        .timezone
        .parse()
        .map_err(|_| AppError::Internal("Stored timezone is invalid".to_string()))?;

    let now = Utc::now();
    let date = match query.date.as_deref() {
        Some(s) => NaiveDate::parse_from_str(s.trim(), "%Y-%m-%d").map_err(|_| {
            AppError::BadRequest("Invalid date format, expected YYYY-MM-DD".to_string())
        })?,
        None => now.with_timezone(&tz).date_naive(),
    };

    let date_str = date.format("%Y-%m-%d").to_string();
    let (existing_logs, day_completed, day_preserved, streak) = state.db.with_conn(|conn| {
        let mut stmt = conn.prepare(
            "SELECT id, user_id, prayer_date, prayer, prayed_at, logged_at, window_start, window_end, is_late
             FROM prayer_logs
             WHERE user_id = ?1 AND prayer_date = ?2",
        )?;
        let rows = stmt.query_map(rusqlite::params![auth.user.id, date_str], parse_prayer_log_row)?;
        let mut map = HashMap::new();
        for r in rows {
            let log = r?;
            map.insert(log.prayer, log);
        }
        let (completed, preserved) = load_day_effective_flags(conn, &auth.user.id, date)?;
        let streak = load_user_streak_summary(conn, &auth.user.id, &loc, now)?;
        Ok((map, completed, preserved, streak))
    })?;

    let windows = compute_day_windows(
        loc.latitude,
        loc.longitude,
        tz,
        loc.calculation_method,
        loc.madhab,
        date,
    )?;

    let prayers = windows
        .into_iter()
        .map(|w| PrayerWindowDto {
            prayer: w.prayer,
            window_start: w.window_start.to_rfc3339(),
            window_end: w.window_end.to_rfc3339(),
            log: existing_logs.get(&w.prayer).cloned(),
        })
        .collect();

    Ok(Json(DailyScheduleResponse {
        location_configured: true,
        date: date_str,
        timezone: Some(tz.name().to_string()),
        location: Some(loc),
        prayers,
        day_completed,
        day_preserved,
        streak: Some(streak),
    }))
}

pub async fn get_streak(
    State(state): State<AppState>,
    auth: AuthUser,
) -> Result<Json<UserStreakResponse>, AppError> {
    let Some(loc) = auth.user.location else {
        return Ok(Json(UserStreakResponse {
            location_configured: false,
            streak: None,
        }));
    };

    let now = Utc::now();
    let streak = state
        .db
        .with_conn(|conn| load_user_streak_summary(conn, &auth.user.id, &loc, now))?;

    Ok(Json(UserStreakResponse {
        location_configured: true,
        streak: Some(streak),
    }))
}

/// Returns schedules starting from yesterday (so post-midnight Isha is covered)
/// through `today + (days - 1)` in the user's personal timezone, used by
/// native clients (Android) to schedule offline multi-day prayer reminders.
pub async fn get_upcoming_schedule(
    State(state): State<AppState>,
    auth: AuthUser,
    Query(query): Query<UpcomingScheduleQuery>,
) -> Result<Json<UpcomingScheduleResponse>, AppError> {
    let forward_days = query.days.unwrap_or(7).clamp(1, 14) as i64;

    let Some(loc) = auth.user.location else {
        return Ok(Json(UpcomingScheduleResponse {
            location_configured: false,
            timezone: None,
            days: Vec::new(),
        }));
    };

    let tz: chrono_tz::Tz = loc
        .timezone
        .parse()
        .map_err(|_| AppError::Internal("Stored timezone is invalid".to_string()))?;

    let today = Utc::now().with_timezone(&tz).date_naive();
    let start_date = today.pred_opt().unwrap_or(today);
    let end_date_exclusive = today + Duration::days(forward_days);
    let start_str = start_date.format("%Y-%m-%d").to_string();
    let end_str = end_date_exclusive.format("%Y-%m-%d").to_string();

    let prev_before_start_str = start_date
        .pred_opt()
        .unwrap_or(start_date)
        .format("%Y-%m-%d")
        .to_string();

    let (logs_by_date, day_flags) = state.db.with_conn(|conn| {
        let mut stmt = conn.prepare(
            "SELECT id, user_id, prayer_date, prayer, prayed_at, logged_at, window_start, window_end, is_late
             FROM prayer_logs
             WHERE user_id = ?1 AND prayer_date >= ?2 AND prayer_date < ?3",
        )?;
        let rows = stmt.query_map(
            rusqlite::params![auth.user.id, start_str, end_str],
            parse_prayer_log_row,
        )?;
        let mut map: HashMap<(String, PrayerName), PrayerLogDto> = HashMap::new();
        for r in rows {
            let log = r?;
            map.insert((log.prayer_date.clone(), log.prayer), log);
        }

        let mut day_stmt = conn.prepare(
            "SELECT prayer_date, is_completed, is_preserved
             FROM user_prayer_days
             WHERE user_id = ?1 AND prayer_date >= ?2 AND prayer_date < ?3",
        )?;
        let day_rows = day_stmt.query_map(
            rusqlite::params![auth.user.id, prev_before_start_str, end_str],
            |row| {
                Ok((
                    row.get::<_, String>(0)?,
                    row.get::<_, i64>(1)? != 0,
                    row.get::<_, i64>(2)? != 0,
                ))
            },
        )?;
        let mut flags: HashMap<NaiveDate, (bool, bool)> = HashMap::new();
        for dr in day_rows {
            let (d_str, completed, preserved) = dr?;
            if let Ok(d) = NaiveDate::parse_from_str(&d_str, "%Y-%m-%d") {
                flags.insert(d, (completed, preserved));
            }
        }
        Ok((map, flags))
    })?;

    let mut days = Vec::new();
    let mut current = start_date;
    while current < end_date_exclusive {
        let windows = compute_day_windows(
            loc.latitude,
            loc.longitude,
            tz,
            loc.calculation_method,
            loc.madhab,
            current,
        )?;
        let date_str = current.format("%Y-%m-%d").to_string();
        let prayers = windows
            .into_iter()
            .map(|w| PrayerWindowDto {
                prayer: w.prayer,
                window_start: w.window_start.to_rfc3339(),
                window_end: w.window_end.to_rfc3339(),
                log: logs_by_date.get(&(date_str.clone(), w.prayer)).cloned(),
            })
            .collect();

        let (raw_completed, raw_preserved) = day_flags.get(&current).copied().unwrap_or((false, false));
        let prev_preserved = current
            .pred_opt()
            .and_then(|p| day_flags.get(&p))
            .map(|&(_, p)| p)
            .unwrap_or(false);

        days.push(DailyScheduleResponse {
            location_configured: true,
            date: date_str,
            timezone: Some(tz.name().to_string()),
            location: Some(loc.clone()),
            prayers,
            day_completed: raw_completed,
            day_preserved: raw_preserved && !prev_preserved,
            streak: None,
        });

        match current.succ_opt() {
            Some(next) => current = next,
            None => break,
        }
    }

    Ok(Json(UpcomingScheduleResponse {
        location_configured: true,
        timezone: Some(tz.name().to_string()),
        days,
    }))
}

pub async fn upsert_log(
    State(state): State<AppState>,
    auth: AuthUser,
    Json(body): Json<CreateLogRequest>,
) -> Result<Json<PrayerLogMutationResponse>, AppError> {
    let loc = auth.user.location.ok_or_else(|| {
        AppError::BadRequest(
            "Please configure your prayer location before logging prayers".to_string(),
        )
    })?;

    let date = NaiveDate::parse_from_str(body.prayer_date.trim(), "%Y-%m-%d")
        .map_err(|_| AppError::BadRequest("Invalid prayer_date, expected YYYY-MM-DD".to_string()))?;

    let now = Utc::now();
    let prayed_at: DateTime<Utc> = match body.prayed_at.as_deref() {
        Some(s) if !s.trim().is_empty() => DateTime::parse_from_rfc3339(s.trim())
            .map_err(|_| AppError::BadRequest("Invalid prayed_at RFC3339 timestamp".to_string()))?
            .with_timezone(&Utc),
        _ => now,
    };

    if prayed_at > now + Duration::minutes(5) {
        return Err(AppError::BadRequest(
            "prayed_at cannot be in the future".to_string(),
        ));
    }

    let tz: chrono_tz::Tz = loc
        .timezone
        .parse()
        .map_err(|_| AppError::Internal("Stored timezone is invalid".to_string()))?;

    let windows = compute_day_windows(
        loc.latitude,
        loc.longitude,
        tz,
        loc.calculation_method,
        loc.madhab,
        date,
    )?;

    let isha_window_end = windows
        .iter()
        .find(|w| w.prayer == PrayerName::Isha)
        .map(|w| w.window_end)
        .ok_or_else(|| AppError::Internal("Isha prayer window missing".to_string()))?;

    let window = windows
        .into_iter()
        .find(|w| w.prayer == body.prayer)
        .ok_or_else(|| AppError::Internal("Prayer window missing".to_string()))?;

    if prayed_at < window.window_start {
        return Err(AppError::BadRequest(
            "Prayer cannot be logged before its start time".to_string(),
        ));
    }
    if window.window_end <= window.window_start {
        return Err(AppError::Internal("Invalid prayer window".to_string()));
    }

    let is_late = prayed_at > window.window_end;
    let date_str = date.format("%Y-%m-%d").to_string();
    let prayed_at_str = prayed_at.to_rfc3339();
    let logged_at_str = now.to_rfc3339();
    let window_start_str = window.window_start.to_rfc3339();
    let window_end_str = window.window_end.to_rfc3339();
    let is_late_int: i64 = if is_late { 1 } else { 0 };

    let response = state.db.with_conn(|conn| {
        let tx = conn.unchecked_transaction()?;

        let (was_completed, was_preserved) = load_day_effective_flags(&tx, &auth.user.id, date)?;

        let existing_id: Option<String> = tx
            .query_row(
                "SELECT id FROM prayer_logs WHERE user_id = ?1 AND prayer_date = ?2 AND prayer = ?3",
                rusqlite::params![auth.user.id, date_str, body.prayer.as_str()],
                |row| row.get(0),
            )
            .optional()?;

        let id = existing_id.unwrap_or_else(|| Uuid::new_v4().to_string());
        tx.execute(
            "INSERT INTO prayer_logs (id, user_id, prayer_date, prayer, prayed_at, logged_at, window_start, window_end, is_late)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9)
             ON CONFLICT(user_id, prayer_date, prayer) DO UPDATE SET
                prayed_at = excluded.prayed_at,
                logged_at = excluded.logged_at,
                window_start = excluded.window_start,
                window_end = excluded.window_end,
                is_late = excluded.is_late",
            rusqlite::params![
                id,
                auth.user.id,
                date_str,
                body.prayer.as_str(),
                prayed_at_str,
                logged_at_str,
                window_start_str,
                window_end_str,
                is_late_int
            ],
        )?;

        recompute_user_prayer_day(&tx, &auth.user.id, date, isha_window_end, now)?;
        let (day_completed, day_preserved) = load_day_effective_flags(&tx, &auth.user.id, date)?;
        tx.commit()?;

        let streak = load_user_streak_summary(conn, &auth.user.id, &loc, now)?;

        Ok(PrayerLogMutationResponse {
            log: PrayerLogDto {
                id,
                user_id: auth.user.id,
                prayer_date: date_str,
                prayer: body.prayer,
                prayed_at: prayed_at_str,
                logged_at: logged_at_str,
                window_start: window_start_str,
                window_end: window_end_str,
                is_late,
            },
            day_completed,
            day_preserved,
            day_just_completed: !was_completed && day_completed,
            day_just_preserved: !was_preserved && day_preserved,
            streak: Some(streak),
        })
    })?;

    Ok(Json(response))
}

pub async fn delete_log(
    State(state): State<AppState>,
    auth: AuthUser,
    Path(log_id): Path<String>,
) -> Result<Json<DeleteLogResponse>, AppError> {
    let now = Utc::now();
    let loc = auth.user.location;

    let response = state.db.with_conn(|conn| {
        let tx = conn.unchecked_transaction()?;

        let existing: Option<(String, String, String)> = tx
            .query_row(
                "SELECT prayer_date, prayer, window_end
                 FROM prayer_logs
                 WHERE id = ?1 AND user_id = ?2",
                rusqlite::params![log_id, auth.user.id],
                |row| Ok((row.get(0)?, row.get(1)?, row.get(2)?)),
            )
            .optional()?;

        let (prayer_date_str, prayer_str, log_window_end_str) =
            existing.ok_or_else(|| AppError::NotFound("Prayer log not found".to_string()))?;

        let parsed_date = NaiveDate::parse_from_str(&prayer_date_str, "%Y-%m-%d")
            .map_err(|_| AppError::Internal("Stored prayer_date is invalid".to_string()))?;

        let stored_isha_end: Option<String> = tx
            .query_row(
                "SELECT isha_window_end
                 FROM user_prayer_days
                 WHERE user_id = ?1 AND prayer_date = ?2",
                rusqlite::params![auth.user.id, prayer_date_str],
                |row| row.get(0),
            )
            .optional()?;

        let isha_window_end = stored_isha_end
            .as_deref()
            .and_then(|s| DateTime::parse_from_rfc3339(s).ok())
            .map(|dt| dt.with_timezone(&Utc))
            .or_else(|| {
                let l = loc.as_ref()?;
                let tz: chrono_tz::Tz = l.timezone.parse().ok()?;
                let windows = compute_day_windows(
                    l.latitude,
                    l.longitude,
                    tz,
                    l.calculation_method,
                    l.madhab,
                    parsed_date,
                )
                .ok()?;
                windows
                    .into_iter()
                    .find(|w| w.prayer == PrayerName::Isha)
                    .map(|w| w.window_end)
            })
            .or_else(|| {
                if PrayerName::parse(&prayer_str) == Some(PrayerName::Isha) {
                    DateTime::parse_from_rfc3339(&log_window_end_str)
                        .ok()
                        .map(|dt| dt.with_timezone(&Utc))
                } else {
                    None
                }
            })
            .unwrap_or_else(|| {
                let next_day = parsed_date.succ_opt().unwrap_or(parsed_date);
                next_day
                    .and_hms_opt(6, 0, 0)
                    .expect("valid fallback time")
                    .and_utc()
            });

        tx.execute(
            "DELETE FROM prayer_logs WHERE id = ?1 AND user_id = ?2",
            rusqlite::params![log_id, auth.user.id],
        )?;

        recompute_user_prayer_day(&tx, &auth.user.id, parsed_date, isha_window_end, now)?;
        let (day_completed, day_preserved) =
            load_day_effective_flags(&tx, &auth.user.id, parsed_date)?;
        tx.commit()?;

        let streak = match loc.as_ref() {
            Some(l) => Some(load_user_streak_summary(conn, &auth.user.id, l, now)?),
            None => None,
        };

        Ok(DeleteLogResponse {
            ok: true,
            day_completed,
            day_preserved,
            streak,
        })
    })?;

    Ok(Json(response))
}

pub async fn list_logs(
    State(state): State<AppState>,
    auth: AuthUser,
    Query(query): Query<LogsQuery>,
) -> Result<Json<Vec<PrayerLogDto>>, AppError> {
    let tz = auth
        .user
        .location
        .as_ref()
        .and_then(|loc| loc.timezone.parse::<chrono_tz::Tz>().ok())
        .unwrap_or(chrono_tz::Tz::UTC);
    let (month_start, month_end) = parse_month_bounds(query.month.as_deref(), tz)?;

    let logs = state.db.with_conn(|conn| {
        let mut stmt = conn.prepare(
            "SELECT id, user_id, prayer_date, prayer, prayed_at, logged_at, window_start, window_end, is_late
             FROM prayer_logs
             WHERE user_id = ?1 AND prayer_date >= ?2 AND prayer_date < ?3
             ORDER BY prayer_date DESC, window_start ASC",
        )?;
        let rows = stmt.query_map(
            rusqlite::params![
                auth.user.id,
                month_start.format("%Y-%m-%d").to_string(),
                month_end.format("%Y-%m-%d").to_string()
            ],
            parse_prayer_log_row,
        )?;
        let mut out = Vec::new();
        for r in rows {
            out.push(r?);
        }
        Ok(out)
    })?;
    Ok(Json(logs))
}

pub fn parse_month_bounds(
    month: Option<&str>,
    tz: chrono_tz::Tz,
) -> Result<(NaiveDate, NaiveDate), AppError> {
    let start = match month {
        Some(s) if !s.trim().is_empty() => {
            let trimmed = s.trim();
            NaiveDate::parse_from_str(&format!("{trimmed}-01"), "%Y-%m-%d")
                .map_err(|_| AppError::BadRequest("Invalid month format, expected YYYY-MM".to_string()))?
        }
        _ => {
            let today = Utc::now().with_timezone(&tz).date_naive();
            NaiveDate::from_ymd_opt(today.year(), today.month(), 1)
                .ok_or_else(|| AppError::Internal("Failed to resolve current month".to_string()))?
        }
    };

    let (next_year, next_month) = if start.month() == 12 {
        (start.year() + 1, 1)
    } else {
        (start.year(), start.month() + 1)
    };
    let end = NaiveDate::from_ymd_opt(next_year, next_month, 1)
        .ok_or_else(|| AppError::Internal("Failed to compute next month".to_string()))?;
    Ok((start, end))
}
