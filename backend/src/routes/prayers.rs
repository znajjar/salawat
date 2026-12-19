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
    CalculationMethodDto, DailyScheduleResponse, GroupScoringConfig, MadhabDto, PrayerLogDto,
    PrayerName, PrayerWindowDto, UpcomingScheduleResponse,
};
use crate::prayer_times::compute_day_windows;
use crate::routes::groups::require_member_role;
use crate::routes::AppState;
use crate::scoring::calculate_points;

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

struct MemberCalcRow {
    latitude: f64,
    longitude: f64,
    timezone: chrono_tz::Tz,
    method: CalculationMethodDto,
    madhab: MadhabDto,
    scoring: GroupScoringConfig,
}

fn load_member_calc(
    conn: &rusqlite::Connection,
    group_id: &str,
    user_id: &str,
) -> Result<MemberCalcRow, AppError> {
    let (lat, lon, tz_str, method_str, madhab_str, scoring_json): (
        f64,
        f64,
        String,
        String,
        String,
        String,
    ) = conn.query_row(
        "SELECT COALESCE(gm.latitude, g.latitude),
                COALESCE(gm.longitude, g.longitude),
                COALESCE(gm.timezone, g.timezone),
                COALESCE(gm.calculation_method, g.calculation_method),
                COALESCE(gm.madhab, g.madhab),
                g.scoring_config_json
         FROM group_members gm
         JOIN groups g ON g.id = gm.group_id
         WHERE gm.group_id = ?1 AND gm.user_id = ?2",
        rusqlite::params![group_id, user_id],
        |row| {
            Ok((
                row.get(0)?,
                row.get(1)?,
                row.get(2)?,
                row.get(3)?,
                row.get(4)?,
                row.get(5)?,
            ))
        },
    )?;

    let timezone: chrono_tz::Tz = tz_str
        .parse()
        .map_err(|_| AppError::Internal("Stored timezone is invalid".to_string()))?;
    let method = CalculationMethodDto::parse(&method_str)
        .unwrap_or(CalculationMethodDto::MuslimWorldLeague);
    let madhab = MadhabDto::parse(&madhab_str).unwrap_or(MadhabDto::Shafi);
    let scoring: GroupScoringConfig = serde_json::from_str(&scoring_json)?;

    Ok(MemberCalcRow {
        latitude: lat,
        longitude: lon,
        timezone,
        method,
        madhab,
        scoring,
    })
}

fn parse_prayer_log_row(row: &rusqlite::Row<'_>) -> rusqlite::Result<PrayerLogDto> {
    let prayer_str: String = row.get(4)?;
    let prayer = PrayerName::parse(&prayer_str).unwrap_or(PrayerName::Fajr);
    let is_late_int: i64 = row.get(10)?;
    Ok(PrayerLogDto {
        id: row.get(0)?,
        group_id: row.get(1)?,
        user_id: row.get(2)?,
        prayer_date: row.get(3)?,
        prayer,
        prayed_at: row.get(5)?,
        logged_at: row.get(6)?,
        window_start: row.get(7)?,
        window_end: row.get(8)?,
        points: row.get(9)?,
        is_late: is_late_int != 0,
    })
}

pub async fn get_schedule(
    State(state): State<AppState>,
    auth: AuthUser,
    Path(group_id): Path<String>,
    Query(query): Query<ScheduleQuery>,
) -> Result<Json<DailyScheduleResponse>, AppError> {
    let (member_calc, date, existing_logs) = state.db.with_conn(|conn| {
        require_member_role(conn, &group_id, &auth.user.id)?;
        let calc = load_member_calc(conn, &group_id, &auth.user.id)?;

        let date = match query.date.as_deref() {
            Some(s) => NaiveDate::parse_from_str(s.trim(), "%Y-%m-%d")
                .map_err(|_| AppError::BadRequest("Invalid date format, expected YYYY-MM-DD".to_string()))?,
            None => Utc::now().with_timezone(&calc.timezone).date_naive(),
        };

        let date_str = date.format("%Y-%m-%d").to_string();
        let mut stmt = conn.prepare(
            "SELECT id, group_id, user_id, prayer_date, prayer, prayed_at, logged_at, window_start, window_end, points, is_late
             FROM prayer_logs
             WHERE group_id = ?1 AND user_id = ?2 AND prayer_date = ?3",
        )?;
        let rows = stmt.query_map(rusqlite::params![group_id, auth.user.id, date_str], parse_prayer_log_row)?;
        let mut map = HashMap::new();
        for r in rows {
            let log = r?;
            map.insert(log.prayer, log);
        }
        Ok((calc, date, map))
    })?;

    let windows = compute_day_windows(
        member_calc.latitude,
        member_calc.longitude,
        member_calc.timezone,
        member_calc.method,
        member_calc.madhab,
        date,
    )?;

    let prayers = windows
        .into_iter()
        .map(|w| {
            let rule = member_calc.scoring.rule_for(w.prayer).clone();
            let log = existing_logs.get(&w.prayer).cloned();
            PrayerWindowDto {
                prayer: w.prayer,
                window_start: w.window_start.to_rfc3339(),
                window_end: w.window_end.to_rfc3339(),
                rule,
                log,
            }
        })
        .collect();

    Ok(Json(DailyScheduleResponse {
        group_id,
        date: date.format("%Y-%m-%d").to_string(),
        timezone: member_calc.timezone.name().to_string(),
        late_points: member_calc.scoring.late_points,
        prayers,
    }))
}

/// Returns schedules starting from yesterday (so post-midnight Isha is covered)
/// through `today + (days - 1)` in the participant's effective timezone, used by
/// native clients (Android) to schedule offline multi-day prayer reminders.
pub async fn get_upcoming_schedule(
    State(state): State<AppState>,
    auth: AuthUser,
    Path(group_id): Path<String>,
    Query(query): Query<UpcomingScheduleQuery>,
) -> Result<Json<UpcomingScheduleResponse>, AppError> {
    let forward_days = query.days.unwrap_or(7).clamp(1, 14) as i64;

    let (group_name, member_calc, start_date, end_date_exclusive, logs_by_date) =
        state.db.with_conn(|conn| {
            require_member_role(conn, &group_id, &auth.user.id)?;
            let calc = load_member_calc(conn, &group_id, &auth.user.id)?;
            let group_name: String = conn.query_row(
                "SELECT name FROM groups WHERE id = ?1",
                rusqlite::params![group_id],
                |row| row.get(0),
            )?;

            let today = Utc::now().with_timezone(&calc.timezone).date_naive();
            let start_date = today.pred_opt().unwrap_or(today);
            let end_date_exclusive = today + Duration::days(forward_days);

            let start_str = start_date.format("%Y-%m-%d").to_string();
            let end_str = end_date_exclusive.format("%Y-%m-%d").to_string();

            let mut stmt = conn.prepare(
                "SELECT id, group_id, user_id, prayer_date, prayer, prayed_at, logged_at, window_start, window_end, points, is_late
                 FROM prayer_logs
                 WHERE group_id = ?1 AND user_id = ?2 AND prayer_date >= ?3 AND prayer_date < ?4",
            )?;
            let rows = stmt.query_map(
                rusqlite::params![group_id, auth.user.id, start_str, end_str],
                parse_prayer_log_row,
            )?;

            let mut map: HashMap<(String, PrayerName), PrayerLogDto> = HashMap::new();
            for r in rows {
                let log = r?;
                map.insert((log.prayer_date.clone(), log.prayer), log);
            }

            Ok((group_name, calc, start_date, end_date_exclusive, map))
        })?;

    let mut days = Vec::new();
    let mut current = start_date;
    while current < end_date_exclusive {
        let windows = compute_day_windows(
            member_calc.latitude,
            member_calc.longitude,
            member_calc.timezone,
            member_calc.method,
            member_calc.madhab,
            current,
        )?;
        let date_str = current.format("%Y-%m-%d").to_string();
        let prayers = windows
            .into_iter()
            .map(|w| {
                let rule = member_calc.scoring.rule_for(w.prayer).clone();
                let log = logs_by_date.get(&(date_str.clone(), w.prayer)).cloned();
                PrayerWindowDto {
                    prayer: w.prayer,
                    window_start: w.window_start.to_rfc3339(),
                    window_end: w.window_end.to_rfc3339(),
                    rule,
                    log,
                }
            })
            .collect();

        days.push(DailyScheduleResponse {
            group_id: group_id.clone(),
            date: date_str,
            timezone: member_calc.timezone.name().to_string(),
            late_points: member_calc.scoring.late_points,
            prayers,
        });

        match current.succ_opt() {
            Some(next) => current = next,
            None => break,
        }
    }

    Ok(Json(UpcomingScheduleResponse {
        group_id,
        group_name,
        timezone: member_calc.timezone.name().to_string(),
        days,
    }))
}

pub async fn upsert_log(
    State(state): State<AppState>,
    auth: AuthUser,
    Path(group_id): Path<String>,
    Json(body): Json<CreateLogRequest>,
) -> Result<Json<PrayerLogDto>, AppError> {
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

    let member_calc = state.db.with_conn(|conn| {
        require_member_role(conn, &group_id, &auth.user.id)?;
        load_member_calc(conn, &group_id, &auth.user.id)
    })?;

    let windows = compute_day_windows(
        member_calc.latitude,
        member_calc.longitude,
        member_calc.timezone,
        member_calc.method,
        member_calc.madhab,
        date,
    )?;

    let window = windows
        .into_iter()
        .find(|w| w.prayer == body.prayer)
        .ok_or_else(|| AppError::Internal("Prayer window missing".to_string()))?;

    let rule = member_calc.scoring.rule_for(body.prayer);
    let outcome = calculate_points(
        rule,
        member_calc.scoring.late_points,
        window.window_start,
        window.window_end,
        prayed_at,
    )
    .map_err(AppError::BadRequest)?;

    let date_str = date.format("%Y-%m-%d").to_string();
    let prayed_at_str = prayed_at.to_rfc3339();
    let logged_at_str = now.to_rfc3339();
    let window_start_str = window.window_start.to_rfc3339();
    let window_end_str = window.window_end.to_rfc3339();
    let is_late_int: i64 = if outcome.is_late { 1 } else { 0 };

    let dto = state.db.with_conn(|conn| {
        let existing_id: Option<String> = conn
            .query_row(
                "SELECT id FROM prayer_logs WHERE group_id = ?1 AND user_id = ?2 AND prayer_date = ?3 AND prayer = ?4",
                rusqlite::params![group_id, auth.user.id, date_str, body.prayer.as_str()],
                |row| row.get(0),
            )
            .optional()?;

        let id = existing_id.unwrap_or_else(|| Uuid::new_v4().to_string());
        conn.execute(
            "INSERT INTO prayer_logs (id, group_id, user_id, prayer_date, prayer, prayed_at, logged_at, window_start, window_end, points, is_late)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11)
             ON CONFLICT(group_id, user_id, prayer_date, prayer) DO UPDATE SET
                prayed_at = excluded.prayed_at,
                logged_at = excluded.logged_at,
                window_start = excluded.window_start,
                window_end = excluded.window_end,
                points = excluded.points,
                is_late = excluded.is_late",
            rusqlite::params![
                id,
                group_id,
                auth.user.id,
                date_str,
                body.prayer.as_str(),
                prayed_at_str,
                logged_at_str,
                window_start_str,
                window_end_str,
                outcome.points,
                is_late_int
            ],
        )?;

        Ok(PrayerLogDto {
            id,
            group_id,
            user_id: auth.user.id,
            prayer_date: date_str,
            prayer: body.prayer,
            prayed_at: prayed_at_str,
            logged_at: logged_at_str,
            window_start: window_start_str,
            window_end: window_end_str,
            points: outcome.points,
            is_late: outcome.is_late,
        })
    })?;

    Ok(Json(dto))
}

pub async fn delete_log(
    State(state): State<AppState>,
    auth: AuthUser,
    Path((group_id, log_id)): Path<(String, String)>,
) -> Result<Json<serde_json::Value>, AppError> {
    state.db.with_conn(|conn| {
        require_member_role(conn, &group_id, &auth.user.id)?;
        let affected = conn.execute(
            "DELETE FROM prayer_logs WHERE id = ?1 AND group_id = ?2 AND user_id = ?3",
            rusqlite::params![log_id, group_id, auth.user.id],
        )?;
        if affected == 0 {
            return Err(AppError::NotFound("Prayer log not found".to_string()));
        }
        Ok(())
    })?;
    Ok(Json(serde_json::json!({ "ok": true })))
}

pub async fn list_logs(
    State(state): State<AppState>,
    auth: AuthUser,
    Path(group_id): Path<String>,
    Query(query): Query<LogsQuery>,
) -> Result<Json<Vec<PrayerLogDto>>, AppError> {
    let logs = state.db.with_conn(|conn| {
        require_member_role(conn, &group_id, &auth.user.id)?;
        let calc = load_member_calc(conn, &group_id, &auth.user.id)?;
        let (month_start, month_end) = parse_month_bounds(query.month.as_deref(), calc.timezone)?;

        let mut stmt = conn.prepare(
            "SELECT id, group_id, user_id, prayer_date, prayer, prayed_at, logged_at, window_start, window_end, points, is_late
             FROM prayer_logs
             WHERE group_id = ?1 AND user_id = ?2 AND prayer_date >= ?3 AND prayer_date < ?4
             ORDER BY prayer_date DESC, window_start ASC",
        )?;
        let rows = stmt.query_map(
            rusqlite::params![
                group_id,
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
