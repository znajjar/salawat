use std::collections::{BTreeMap, HashMap, HashSet};

use axum::{
    extract::{Path, Query, State},
    Json,
};
use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use base64::Engine as _;
use chrono::{DateTime, Datelike, Duration, NaiveDate, SecondsFormat, Utc};
use serde::{Deserialize, Serialize};

use crate::auth::{user_location_from_columns, AuthUser};
use crate::error::AppError;
use crate::models::{
    DecayCurve, GroupPrayerLogItemDto, GroupPrayerLogsResponse, GroupPrayerLogsSort,
    GroupPrayerLogsSummaryDto, GroupScoringConfig, LeaderboardEntryDto, LeaderboardResponse,
    PrayerName, PrayerTimingStatus, StreakStatus, TodayPrayerSlotDto, UserLocationDto,
};
use crate::prayer_times::{compute_day_windows, ComputedPrayerWindow};
use crate::routes::groups::require_member_role;
use crate::routes::prayers::parse_month_bounds;
use crate::routes::AppState;
use crate::scoring::calculate_points;
use crate::streaks::{
    apply_multiplier, evaluate_live_streak, evaluate_streak_as_of, is_effectively_preserved,
    is_same_prayer_day_log, multiplier_pct_to_f64, resolve_active_prayer_day, week_prior,
    week_start, weekly_multiplier_pct, ActivePrayerDay, PrayerDayRecord, RawDayOutcome,
};

const DEFAULT_LOGS_LIMIT: usize = 50;
const MAX_LOGS_LIMIT: usize = 200;
const BACKDATED_THRESHOLD_MINUTES: i64 = 5;

#[derive(Debug, Default, Deserialize)]
pub struct LeaderboardQuery {
    pub month: Option<String>,
    pub date: Option<String>,
}

#[derive(Debug, Default, Deserialize)]
pub struct LeaderboardLogsQuery {
    pub month: Option<String>,
    pub date: Option<String>,
    pub user_id: Option<String>,
    pub prayer: Option<String>,
    pub status: Option<String>,
    pub sort: Option<String>,
    pub limit: Option<String>,
    pub cursor: Option<String>,
}

struct LoadedMember {
    user_id: String,
    display_name: String,
    avatar_url: Option<String>,
    role: String,
    timezone: Option<String>,
    location: Option<UserLocationDto>,
}

struct LoadedLogMember {
    display_name: String,
    avatar_url: Option<String>,
    role: String,
    timezone: Option<String>,
}

struct LoadedDetailedLog {
    id: String,
    user_id: String,
    prayer_date: String,
    prayer: String,
    prayed_at: String,
    logged_at: String,
    window_start: String,
    window_end: String,
}

struct LoadedLeaderboardData {
    tz: chrono_tz::Tz,
    scoring: GroupScoringConfig,
    month_start: NaiveDate,
    month_end: NaiveDate,
    month_label: String,
    as_of_date: NaiveDate,
    is_month_complete: bool,
    is_historical_snapshot: bool,
    members: Vec<LoadedMember>,
    logs: Vec<LoadedDetailedLog>,
    day_records_by_user: HashMap<String, HashMap<NaiveDate, PrayerDayRecord>>,
    outcomes_by_user: HashMap<String, HashMap<NaiveDate, RawDayOutcome>>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
struct ResolvedLeaderboardWindow {
    month_start: NaiveDate,
    month_end: NaiveDate,
    month_label: String,
    as_of_date: NaiveDate,
    is_month_complete: bool,
    is_historical_snapshot: bool,
}

struct LoadedLeaderboardLogsData {
    tz: chrono_tz::Tz,
    scoring: GroupScoringConfig,
    month_end: NaiveDate,
    month_label: String,
    members_by_id: HashMap<String, LoadedLogMember>,
    logs: Vec<LoadedDetailedLog>,
    day_records_by_user: HashMap<String, HashMap<NaiveDate, PrayerDayRecord>>,
    outcomes_by_user: HashMap<String, HashMap<NaiveDate, RawDayOutcome>>,
}

struct MemberAccum {
    user_id: String,
    display_name: String,
    avatar_url: Option<String>,
    role: String,
    total_points: i64,
    prayers_logged: i64,
    on_time_count: i64,
    late_count: i64,
    per_prayer_points: BTreeMap<String, i64>,
    active_streak: i64,
    streak_status: StreakStatus,
    weekly_multiplier: f64,
    weekly_multiplier_pct: u32,
    completed_days_count: i64,
    day_completion_bonus_points: i64,
    member_timezone: Option<String>,
    today_prayer_date_naive: Option<NaiveDate>,
    today_isha_end: Option<DateTime<Utc>>,
    today_windows: Option<Vec<ComputedPrayerWindow>>,
    today_prayers: Vec<GroupPrayerLogItemDto>,
}

struct PrayerLogItemContext<'a> {
    display_name: &'a str,
    avatar_url: Option<&'a str>,
    role: &'a str,
    member_timezone: Option<&'a str>,
    prayer: PrayerName,
    prayer_date: NaiveDate,
    prayed_at: DateTime<Utc>,
    logged_at: DateTime<Utc>,
    scored: ScoredPrayerLog,
    day_record: Option<&'a PrayerDayRecord>,
    fallback_isha_end: Option<DateTime<Utc>>,
    user_outcomes: &'a HashMap<NaiveDate, RawDayOutcome>,
    day_completion_bonus_rule: i32,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
struct ScoredPrayerLog {
    is_late: bool,
    elapsed_minutes: i64,
    in_grace_period: bool,
    minutes_late: Option<i64>,
    base_points: i64,
    multiplier_pct: u32,
    points: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(tag = "s", rename_all = "snake_case", deny_unknown_fields)]
enum LogsCursorPayload {
    Recent { t: String, i: String },
    PrayerTime { d: String, t: String, i: String },
}

#[derive(Debug, Clone, PartialEq, Eq)]
enum DecodedLogsCursor {
    Recent {
        logged_at: DateTime<Utc>,
        id: String,
    },
    PrayerTime {
        prayer_date: NaiveDate,
        prayed_at: DateTime<Utc>,
        id: String,
    },
}

struct ParsedLogsQuery {
    date: Option<NaiveDate>,
    user_id: Option<String>,
    prayer: Option<PrayerName>,
    status: Option<PrayerTimingStatus>,
    sort: GroupPrayerLogsSort,
    limit: usize,
    cursor: Option<DecodedLogsCursor>,
}

struct SortableLogItem {
    prayer_date_naive: NaiveDate,
    prayed_at_dt: DateTime<Utc>,
    logged_at_dt: DateTime<Utc>,
    dto: GroupPrayerLogItemDto,
}

/// Shared per-log scoring helper used by BOTH `GET /api/groups/{group_id}/leaderboard`
/// and `GET /api/groups/{group_id}/leaderboard/logs` so per-prayer points, multipliers,
/// and grace-period rules are 100% identical across Standings and Log views.
fn score_prayer_log(
    scoring: &GroupScoringConfig,
    prayer: PrayerName,
    prayer_date: NaiveDate,
    prayed_at: DateTime<Utc>,
    window_start: DateTime<Utc>,
    window_end: DateTime<Utc>,
    user_outcomes: &HashMap<NaiveDate, RawDayOutcome>,
) -> Result<ScoredPrayerLog, String> {
    if window_end <= window_start {
        return Err("Invalid prayer window".to_string());
    }

    let clamped_prayed_at = prayed_at.max(window_start);
    let rule = scoring.rule_for(prayer);
    let outcome = calculate_points(
        rule,
        scoring.late_points,
        window_start,
        window_end,
        clamped_prayed_at,
    )?;

    let elapsed_secs = (clamped_prayed_at - window_start).num_seconds().max(0);
    let elapsed_minutes = elapsed_secs / 60;
    let window_secs = (window_end - window_start).num_seconds();
    let grace_secs = i64::from(rule.grace_minutes) * 60;

    // Matches scoring.rs L49 exactly for Linear/Power curves; false for Late, Flat, or Stepped.
    let in_grace_period = if outcome.is_late {
        false
    } else {
        match rule.curve {
            DecayCurve::Linear | DecayCurve::Power { .. } => {
                elapsed_secs <= grace_secs || grace_secs >= window_secs
            }
            DecayCurve::Flat | DecayCurve::Stepped { .. } => false,
        }
    };

    let minutes_late = if outcome.is_late {
        let diff = prayed_at - window_end;
        let secs = diff.num_seconds().max(0);
        let extra_sec = if diff.subsec_nanos() > 0 { 1 } else { 0 };
        Some(((secs + extra_sec + 59) / 60).max(1))
    } else {
        None
    };

    let base_points = i64::from(outcome.points);
    let (multiplier_pct, points) = if outcome.is_late {
        (100, base_points)
    } else {
        let wk_prior = week_prior(prayer_date, user_outcomes);
        let mult_pct = weekly_multiplier_pct(
            wk_prior,
            scoring.streak_multiplier_start_pct,
            scoring.streak_multiplier_step_pct,
        );
        (mult_pct, apply_multiplier(outcome.points, mult_pct))
    };

    Ok(ScoredPrayerLog {
        is_late: outcome.is_late,
        elapsed_minutes,
        in_grace_period,
        minutes_late,
        base_points,
        multiplier_pct,
        points,
    })
}

/// Shared `GroupPrayerLogItemDto` builder used by BOTH `compute_leaderboard_at`
/// (for each member's `today_prayers`) and `compute_leaderboard_logs_at` so
/// 3-tier `timing_status`, backdating flags, points, and `day_*` progress fields
/// match byte-for-byte across Standings and Group Prayer Log views.
fn build_group_prayer_log_item(
    log: LoadedDetailedLog,
    ctx: PrayerLogItemContext<'_>,
) -> GroupPrayerLogItemDto {
    let timing_status = if !ctx.scored.is_late {
        PrayerTimingStatus::OnTime
    } else if ctx.prayer == PrayerName::Isha {
        PrayerTimingStatus::LaterDay
    } else {
        let isha_window_end = ctx
            .day_record
            .and_then(|r| DateTime::parse_from_rfc3339(&r.isha_window_end).ok())
            .map(|dt| dt.with_timezone(&Utc))
            .or(ctx.fallback_isha_end);
        match isha_window_end {
            Some(isha_end) => {
                if is_same_prayer_day_log(true, ctx.prayed_at, isha_end) {
                    PrayerTimingStatus::Late
                } else {
                    PrayerTimingStatus::LaterDay
                }
            }
            None => PrayerTimingStatus::Late,
        }
    };

    let logged_delay_minutes = (ctx.logged_at - ctx.prayed_at).num_seconds().max(0) / 60;
    let is_backdated = logged_delay_minutes >= BACKDATED_THRESHOLD_MINUTES;

    let (day_logged_count, day_on_time_count, day_is_completed) = match ctx.day_record {
        Some(rec) => (rec.logged_count, rec.on_time_count, rec.is_completed),
        None => (0, 0, false),
    };
    let day_is_preserved = is_effectively_preserved(ctx.prayer_date, ctx.user_outcomes);
    let day_completion_bonus = if day_is_completed {
        i64::from(ctx.day_completion_bonus_rule)
    } else {
        0
    };

    GroupPrayerLogItemDto {
        id: log.id,
        user_id: log.user_id,
        display_name: ctx.display_name.to_string(),
        avatar_url: ctx.avatar_url.map(str::to_string),
        role: ctx.role.to_string(),
        member_timezone: ctx.member_timezone.map(str::to_string),
        prayer_date: log.prayer_date,
        prayer: ctx.prayer,
        prayed_at: log.prayed_at,
        logged_at: log.logged_at,
        window_start: log.window_start,
        window_end: log.window_end,
        is_late: ctx.scored.is_late,
        timing_status,
        elapsed_minutes: ctx.scored.elapsed_minutes,
        in_grace_period: ctx.scored.in_grace_period,
        minutes_late: ctx.scored.minutes_late,
        logged_delay_minutes,
        is_backdated,
        base_points: ctx.scored.base_points,
        multiplier_pct: ctx.scored.multiplier_pct,
        points: ctx.scored.points,
        day_logged_count,
        day_on_time_count,
        day_is_completed,
        day_is_preserved,
        day_completion_bonus,
    }
}

#[allow(clippy::type_complexity)]
fn collect_prayer_day_maps<I>(
    rows: I,
) -> Result<
    (
        HashMap<String, HashMap<NaiveDate, PrayerDayRecord>>,
        HashMap<String, HashMap<NaiveDate, RawDayOutcome>>,
    ),
    AppError,
>
where
    I: Iterator<
        Item = rusqlite::Result<(
            String,
            String,
            i64,
            i64,
            i64,
            i64,
            i64,
            i64,
            i64,
            String,
        )>,
    >,
{
    let mut day_records_by_user: HashMap<String, HashMap<NaiveDate, PrayerDayRecord>> =
        HashMap::new();
    let mut outcomes_by_user: HashMap<String, HashMap<NaiveDate, RawDayOutcome>> = HashMap::new();

    for row in rows {
        let (
            user_id,
            date_str,
            logged_count,
            on_time_count,
            late_count,
            same_day_count,
            isha_logged,
            is_completed,
            is_preserved,
            isha_window_end,
        ) = row?;
        let Ok(d) = NaiveDate::parse_from_str(&date_str, "%Y-%m-%d") else {
            continue;
        };
        let rec = PrayerDayRecord {
            prayer_date: d,
            logged_count: logged_count.clamp(0, 5) as u8,
            on_time_count: on_time_count.clamp(0, 5) as u8,
            late_count: late_count.clamp(0, 5) as u8,
            same_day_count: same_day_count.clamp(0, 5) as u8,
            isha_logged: isha_logged != 0,
            is_completed: is_completed != 0,
            is_preserved: is_preserved != 0,
            isha_window_end,
        };
        if let Some(outcome) = rec.raw_outcome() {
            outcomes_by_user
                .entry(user_id.clone())
                .or_default()
                .insert(d, outcome);
        }
        day_records_by_user
            .entry(user_id)
            .or_default()
            .insert(d, rec);
    }

    Ok((day_records_by_user, outcomes_by_user))
}

fn parse_strict_iso_date(raw: &str, err_msg: &str) -> Result<NaiveDate, AppError> {
    let parsed = NaiveDate::parse_from_str(raw, "%Y-%m-%d")
        .map_err(|_| AppError::BadRequest(err_msg.to_string()))?;
    if parsed.format("%Y-%m-%d").to_string() != raw {
        return Err(AppError::BadRequest(err_msg.to_string()));
    }
    Ok(parsed)
}

fn month_bounds_for_date(date: NaiveDate) -> Result<(NaiveDate, NaiveDate), AppError> {
    let month_start = NaiveDate::from_ymd_opt(date.year(), date.month(), 1)
        .ok_or_else(|| AppError::Internal("Failed to resolve month start".to_string()))?;
    let (next_year, next_month) = if month_start.month() == 12 {
        (month_start.year() + 1, 1)
    } else {
        (month_start.year(), month_start.month() + 1)
    };
    let month_end = NaiveDate::from_ymd_opt(next_year, next_month, 1)
        .ok_or_else(|| AppError::Internal("Failed to compute next month".to_string()))?;
    Ok((month_start, month_end))
}

fn resolve_leaderboard_window(
    query: &LeaderboardQuery,
    tz: chrono_tz::Tz,
    now: DateTime<Utc>,
) -> Result<ResolvedLeaderboardWindow, AppError> {
    let group_today = now.with_timezone(&tz).date_naive();
    let raw_date = query
        .date
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty());
    let raw_month = query
        .month
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty());

    let (month_start, month_end, month_label, as_of_date) = if let Some(date_str) = raw_date {
        let requested_date =
            parse_strict_iso_date(date_str, "Invalid date format, expected YYYY-MM-DD")?;
        if requested_date > group_today {
            return Err(AppError::BadRequest(
                "Cannot view leaderboard for future dates".to_string(),
            ));
        }
        let (ms, me) = month_bounds_for_date(requested_date)?;
        let label = ms.format("%Y-%m").to_string();
        if let Some(month_str) = raw_month {
            let (parsed_ms, _) = parse_month_bounds(Some(month_str), tz)?;
            if parsed_ms != ms || month_str != label {
                return Err(AppError::BadRequest(
                    "date must fall within the requested month".to_string(),
                ));
            }
        }
        (ms, me, label, requested_date)
    } else if let Some(month_str) = raw_month {
        let (ms, me) = parse_month_bounds(Some(month_str), tz)?;
        let label = ms.format("%Y-%m").to_string();
        let last_day_of_month = me - Duration::days(1);
        // Preserves backwards compatibility for legacy `month`-only future-month queries
        // (returning empty 200 rather than 400); `?date=<future>` is always strictly rejected.
        let as_of = if me <= group_today {
            last_day_of_month
        } else {
            group_today.min(last_day_of_month)
        };
        (ms, me, label, as_of)
    } else {
        let (ms, me) = month_bounds_for_date(group_today)?;
        let label = ms.format("%Y-%m").to_string();
        (ms, me, label, group_today)
    };

    let last_day_of_month = month_end - Duration::days(1);
    let is_month_complete = (month_end <= group_today) && (as_of_date == last_day_of_month);
    let is_historical_snapshot = (as_of_date < group_today) && !is_month_complete;

    Ok(ResolvedLeaderboardWindow {
        month_start,
        month_end,
        month_label,
        as_of_date,
        is_month_complete,
        is_historical_snapshot,
    })
}

fn encode_logs_cursor(sort: GroupPrayerLogsSort, item: &SortableLogItem) -> String {
    let payload = match sort {
        GroupPrayerLogsSort::Recent => LogsCursorPayload::Recent {
            t: item.logged_at_dt.to_rfc3339_opts(SecondsFormat::AutoSi, true),
            i: item.dto.id.clone(),
        },
        GroupPrayerLogsSort::PrayerTime => LogsCursorPayload::PrayerTime {
            d: item.dto.prayer_date.clone(),
            t: item.prayed_at_dt.to_rfc3339_opts(SecondsFormat::AutoSi, true),
            i: item.dto.id.clone(),
        },
    };
    let json = serde_json::to_vec(&payload).expect("cursor payload serialization is infallible");
    URL_SAFE_NO_PAD.encode(json)
}

fn decode_logs_cursor(
    raw: &str,
    expected_sort: GroupPrayerLogsSort,
) -> Result<DecodedLogsCursor, AppError> {
    let bytes = URL_SAFE_NO_PAD
        .decode(raw)
        .map_err(|_| AppError::BadRequest("Invalid cursor".to_string()))?;
    let payload: LogsCursorPayload = serde_json::from_slice(&bytes)
        .map_err(|_| AppError::BadRequest("Invalid cursor".to_string()))?;

    match (expected_sort, payload) {
        (GroupPrayerLogsSort::Recent, LogsCursorPayload::Recent { t, i }) => {
            if i.is_empty() {
                return Err(AppError::BadRequest("Invalid cursor".to_string()));
            }
            let logged_at = DateTime::parse_from_rfc3339(&t)
                .map_err(|_| AppError::BadRequest("Invalid cursor".to_string()))?
                .with_timezone(&Utc);
            Ok(DecodedLogsCursor::Recent { logged_at, id: i })
        }
        (GroupPrayerLogsSort::PrayerTime, LogsCursorPayload::PrayerTime { d, t, i }) => {
            if i.is_empty() {
                return Err(AppError::BadRequest("Invalid cursor".to_string()));
            }
            let prayer_date = parse_strict_iso_date(&d, "Invalid cursor")?;
            let prayed_at = DateTime::parse_from_rfc3339(&t)
                .map_err(|_| AppError::BadRequest("Invalid cursor".to_string()))?
                .with_timezone(&Utc);
            Ok(DecodedLogsCursor::PrayerTime {
                prayer_date,
                prayed_at,
                id: i,
            })
        }
        _ => Err(AppError::BadRequest(
            "Cursor does not match requested sort order".to_string(),
        )),
    }
}

fn parse_logs_query(query: &LeaderboardLogsQuery) -> Result<ParsedLogsQuery, AppError> {
    let date = match query
        .date
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
    {
        Some(raw) => Some(parse_strict_iso_date(
            raw,
            "Invalid date format, expected YYYY-MM-DD",
        )?),
        None => None,
    };

    let user_id = query
        .user_id
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string);

    let prayer = match query
        .prayer
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
    {
        Some(raw) => Some(PrayerName::parse(raw).ok_or_else(|| {
            AppError::BadRequest(
                "Invalid prayer filter, expected one of: fajr, dhuhr, asr, maghrib, isha"
                    .to_string(),
            )
        })?),
        None => None,
    };

    let status = match query
        .status
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
    {
        Some(raw) => Some(PrayerTimingStatus::parse(raw).ok_or_else(|| {
            AppError::BadRequest(
                "Invalid status filter, expected one of: on_time, late, later_day".to_string(),
            )
        })?),
        None => None,
    };

    let sort = match query
        .sort
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
    {
        Some(raw) => GroupPrayerLogsSort::parse(raw).ok_or_else(|| {
            AppError::BadRequest(
                "Invalid sort parameter, expected 'recent' or 'prayer_time'".to_string(),
            )
        })?,
        None => GroupPrayerLogsSort::Recent,
    };

    let limit = match query
        .limit
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
    {
        Some(raw) => {
            let parsed = raw.parse::<usize>().map_err(|_| {
                AppError::BadRequest(format!(
                    "Invalid limit, expected an integer between 1 and {MAX_LOGS_LIMIT}"
                ))
            })?;
            if !(1..=MAX_LOGS_LIMIT).contains(&parsed) {
                return Err(AppError::BadRequest(format!(
                    "limit must be between 1 and {MAX_LOGS_LIMIT}"
                )));
            }
            parsed
        }
        None => DEFAULT_LOGS_LIMIT,
    };

    let cursor = match query
        .cursor
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
    {
        Some(raw) => Some(decode_logs_cursor(raw, sort)?),
        None => None,
    };

    Ok(ParsedLogsQuery {
        date,
        user_id,
        prayer,
        status,
        sort,
        limit,
        cursor,
    })
}

pub async fn get_leaderboard(
    State(state): State<AppState>,
    auth: AuthUser,
    Path(group_id): Path<String>,
    Query(query): Query<LeaderboardQuery>,
) -> Result<Json<LeaderboardResponse>, AppError> {
    let response = compute_leaderboard_for_query_at(
        &state,
        &auth.user.id,
        &group_id,
        &query,
        Utc::now(),
    )?;
    Ok(Json(response))
}

pub async fn get_leaderboard_logs(
    State(state): State<AppState>,
    auth: AuthUser,
    Path(group_id): Path<String>,
    Query(query): Query<LeaderboardLogsQuery>,
) -> Result<Json<GroupPrayerLogsResponse>, AppError> {
    let response = compute_leaderboard_logs_at(
        &state,
        &auth.user.id,
        &group_id,
        &query,
        Utc::now(),
    )?;
    Ok(Json(response))
}

/// Backwards-compatible wrapper for callers querying by optional `month` at a deterministic `now`.
pub fn compute_leaderboard_at(
    state: &AppState,
    requester_user_id: &str,
    group_id: &str,
    month: Option<&str>,
    now: DateTime<Utc>,
) -> Result<LeaderboardResponse, AppError> {
    compute_leaderboard_for_query_at(
        state,
        requester_user_id,
        group_id,
        &LeaderboardQuery {
            month: month.map(str::to_string),
            date: None,
        },
        now,
    )
}

/// Loads all required SQLite rows under a single short DB lock, then releases the mutex
/// before computing astronomical prayer windows, streaks, multipliers, and monthly/snapshot scores.
pub fn compute_leaderboard_for_query_at(
    state: &AppState,
    requester_user_id: &str,
    group_id: &str,
    query: &LeaderboardQuery,
    now: DateTime<Utc>,
) -> Result<LeaderboardResponse, AppError> {
    let loaded = state.db.with_conn(|conn| {
        require_member_role(conn, group_id, requester_user_id)?;

        let (tz_str, scoring_json): (String, String) = conn.query_row(
            "SELECT timezone, scoring_config_json FROM groups WHERE id = ?1",
            rusqlite::params![group_id],
            |row| Ok((row.get(0)?, row.get(1)?)),
        )?;
        let tz: chrono_tz::Tz = tz_str
            .parse()
            .map_err(|_| AppError::Internal("Invalid stored timezone".to_string()))?;
        let scoring: GroupScoringConfig = serde_json::from_str(&scoring_json)?;

        let window = resolve_leaderboard_window(query, tz, now)?;
        let start_str = window.month_start.format("%Y-%m-%d").to_string();
        let logs_end = if window.is_historical_snapshot {
            window.as_of_date.succ_opt().unwrap_or(window.month_end)
        } else {
            window.month_end
        };
        let end_str = logs_end.format("%Y-%m-%d").to_string();
        let as_of_str = window.as_of_date.format("%Y-%m-%d").to_string();

        // Include competing group participants (admin + regular members; exclude spectators).
        let mut member_stmt = conn.prepare(
            "SELECT u.id, u.display_name, u.avatar_url, gm.role,
                    u.latitude, u.longitude, u.timezone, u.calculation_method, u.madhab
             FROM group_members gm
             JOIN users u ON u.id = gm.user_id
             WHERE gm.group_id = ?1 AND gm.role IN ('admin', 'member')",
        )?;
        let member_rows = member_stmt.query_map(rusqlite::params![group_id], |row| {
            Ok((
                row.get::<_, String>(0)?,
                row.get::<_, String>(1)?,
                row.get::<_, Option<String>>(2)?,
                row.get::<_, String>(3)?,
                row.get::<_, Option<f64>>(4)?,
                row.get::<_, Option<f64>>(5)?,
                row.get::<_, Option<String>>(6)?,
                row.get::<_, Option<String>>(7)?,
                row.get::<_, Option<String>>(8)?,
            ))
        })?;

        let mut members = Vec::new();
        for row in member_rows {
            let (user_id, display_name, avatar_url, role, lat, lon, u_tz, method, madhab) = row?;
            let location = user_location_from_columns(lat, lon, u_tz.clone(), method, madhab);
            members.push(LoadedMember {
                user_id,
                display_name,
                avatar_url,
                role,
                timezone: u_tz,
                location,
            });
        }

        // Load monthly (or month-to-date through as_of_date for historical snapshots) prayer logs.
        let mut logs_stmt = conn.prepare(
            "SELECT pl.id, pl.user_id, pl.prayer_date, pl.prayer,
                    pl.prayed_at, pl.logged_at, pl.window_start, pl.window_end
             FROM group_members gm
             JOIN prayer_logs pl ON pl.user_id = gm.user_id
             WHERE gm.group_id = ?1
               AND gm.role IN ('admin', 'member')
               AND pl.prayer_date >= ?2 AND pl.prayer_date < ?3",
        )?;
        let log_rows = logs_stmt.query_map(
            rusqlite::params![group_id, start_str, end_str],
            |row| {
                Ok(LoadedDetailedLog {
                    id: row.get(0)?,
                    user_id: row.get(1)?,
                    prayer_date: row.get(2)?,
                    prayer: row.get(3)?,
                    prayed_at: row.get(4)?,
                    logged_at: row.get(5)?,
                    window_start: row.get(6)?,
                    window_end: row.get(7)?,
                })
            },
        )?;
        let mut logs = Vec::new();
        for row in log_rows {
            logs.push(row?);
        }

        // Single batch fetch of user_prayer_days covering unlimited Completed+Preserved chains,
        // live active_prayer_date state across all timezones, AND the requested historical `as_of_date`
        // (even when `as_of_date` is an incomplete day in the past, so `today_prayers` matches
        // `/leaderboard/logs` byte-for-byte).
        let live_cutoff_str = (now.date_naive() - Duration::days(2))
            .format("%Y-%m-%d")
            .to_string();
        let mut days_stmt = conn.prepare(
            "SELECT upd.user_id, upd.prayer_date, upd.logged_count, upd.on_time_count,
                    upd.late_count, upd.same_day_count, upd.isha_logged,
                    upd.is_completed, upd.is_preserved, upd.isha_window_end
             FROM group_members gm
             JOIN user_prayer_days upd ON upd.user_id = gm.user_id
             WHERE gm.group_id = ?1
               AND gm.role IN ('admin', 'member')
               AND (upd.same_day_count = 5 OR upd.prayer_date >= ?2 OR upd.prayer_date = ?3)
             ORDER BY upd.user_id, upd.prayer_date DESC",
        )?;
        let day_rows = days_stmt.query_map(
            rusqlite::params![group_id, live_cutoff_str, as_of_str],
            |row| {
                Ok((
                    row.get::<_, String>(0)?,
                    row.get::<_, String>(1)?,
                    row.get::<_, i64>(2)?,
                    row.get::<_, i64>(3)?,
                    row.get::<_, i64>(4)?,
                    row.get::<_, i64>(5)?,
                    row.get::<_, i64>(6)?,
                    row.get::<_, i64>(7)?,
                    row.get::<_, i64>(8)?,
                    row.get::<_, String>(9)?,
                ))
            },
        )?;
        let (day_records_by_user, outcomes_by_user) = collect_prayer_day_maps(day_rows)?;

        Ok(LoadedLeaderboardData {
            tz,
            scoring,
            month_start: window.month_start,
            month_end: window.month_end,
            month_label: window.month_label,
            as_of_date: window.as_of_date,
            is_month_complete: window.is_month_complete,
            is_historical_snapshot: window.is_historical_snapshot,
            members,
            logs,
            day_records_by_user,
            outcomes_by_user,
        })
    })?;

    // Compute streaks, multipliers, prayer scores, and day bonuses outside the SQLite lock.
    let empty_outcomes: HashMap<NaiveDate, RawDayOutcome> = HashMap::new();
    let empty_records: HashMap<NaiveDate, PrayerDayRecord> = HashMap::new();
    let completed_days_end = if loaded.is_historical_snapshot {
        loaded.as_of_date.succ_opt().unwrap_or(loaded.month_end)
    } else {
        loaded.month_end
    };

    let mut map: HashMap<String, MemberAccum> = HashMap::with_capacity(loaded.members.len());
    for member in loaded.members {
        let mut per_prayer_points = BTreeMap::new();
        for p in PrayerName::ALL {
            per_prayer_points.insert(p.as_str().to_string(), 0);
        }

        let outcomes = loaded
            .outcomes_by_user
            .get(&member.user_id)
            .unwrap_or(&empty_outcomes);
        let records = loaded
            .day_records_by_user
            .get(&member.user_id)
            .unwrap_or(&empty_records);

        // Full-day completion bonus ONLY on Completed (5/5 on-time) days in
        // [month_start, as_of_date] for historical snapshots or [month_start, month_end) otherwise.
        let completed_days_count = outcomes
            .iter()
            .filter(|(&date, &outcome)| {
                outcome == RawDayOutcome::Completed
                    && date >= loaded.month_start
                    && date < completed_days_end
            })
            .count() as i64;
        let day_completion_bonus_points =
            completed_days_count * i64::from(loaded.scoring.day_completion_bonus);

        // Evaluate streak, weekly multiplier, and daily 5-prayer strip state in each member's timezone.
        let (
            active_streak,
            streak_status,
            weekly_multiplier_pct_val,
            today_prayer_date_naive,
            today_isha_end,
            today_windows,
        ) = if loaded.is_historical_snapshot {
            match &member.location {
                Some(loc) => match loc.timezone.parse::<chrono_tz::Tz>() {
                    Ok(member_tz) => match compute_day_windows(
                        loc.latitude,
                        loc.longitude,
                        member_tz,
                        loc.calculation_method,
                        loc.madhab,
                        loaded.as_of_date,
                    ) {
                        Ok(windows) => {
                            if let Some(isha_win) =
                                windows.iter().find(|w| w.prayer == PrayerName::Isha)
                            {
                                let fajr_start = windows
                                    .first()
                                    .map(|w| w.window_start)
                                    .unwrap_or(isha_win.window_start);
                                let isha_start = isha_win.window_start;
                                let isha_end = isha_win.window_end;

                                let (hist_streak, hist_status, wk_prior) = if now < fajr_start {
                                    // Only possible across >12h timezone spans where member's live
                                    // prayer day hasn't reached `as_of_date` yet.
                                    match resolve_active_prayer_day(loc, now) {
                                        Ok(live_day) => {
                                            let eval = evaluate_live_streak(
                                                &live_day,
                                                outcomes,
                                                records.get(&live_day.prayer_date),
                                                now,
                                            );
                                            (
                                                eval.active_streak,
                                                eval.streak_status,
                                                eval.week_prior_count,
                                            )
                                        }
                                        Err(_) => (0, StreakStatus::Inactive, 0),
                                    }
                                } else {
                                    let snapshot_day = ActivePrayerDay {
                                        prayer_date: loaded.as_of_date,
                                        isha_start,
                                        isha_end,
                                        windows: Vec::new(),
                                    };
                                    evaluate_streak_as_of(
                                        &snapshot_day,
                                        outcomes,
                                        records.get(&loaded.as_of_date),
                                        now,
                                    )
                                };

                                let hist_mult_pct = if hist_streak == 0 {
                                    100
                                } else {
                                    weekly_multiplier_pct(
                                        wk_prior,
                                        loaded.scoring.streak_multiplier_start_pct,
                                        loaded.scoring.streak_multiplier_step_pct,
                                    )
                                };

                                (
                                    hist_streak,
                                    hist_status,
                                    hist_mult_pct,
                                    Some(loaded.as_of_date),
                                    Some(isha_end),
                                    Some(windows),
                                )
                            } else {
                                tracing::warn!(
                                    user_id = %member.user_id,
                                    "Isha prayer window missing for historical snapshot"
                                );
                                (0, StreakStatus::Inactive, 100, None, None, None)
                            }
                        }
                        Err(err) => {
                            tracing::warn!(
                                user_id = %member.user_id,
                                ?err,
                                "Failed to compute historical prayer windows for leaderboard member"
                            );
                            (0, StreakStatus::Inactive, 100, None, None, None)
                        }
                    },
                    Err(_) => {
                        tracing::warn!(
                            user_id = %member.user_id,
                            timezone = %loc.timezone,
                            "Invalid stored member timezone during historical snapshot"
                        );
                        (0, StreakStatus::Inactive, 100, None, None, None)
                    }
                },
                None => (0, StreakStatus::Inactive, 100, None, None, None),
            }
        } else {
            match &member.location {
                Some(loc) => match resolve_active_prayer_day(loc, now) {
                    Ok(active_day) => {
                        let eval = evaluate_live_streak(
                            &active_day,
                            outcomes,
                            records.get(&active_day.prayer_date),
                            now,
                        );
                        let live_mult_pct = if eval.active_streak == 0 {
                            100
                        } else {
                            weekly_multiplier_pct(
                                eval.week_prior_count,
                                loaded.scoring.streak_multiplier_start_pct,
                                loaded.scoring.streak_multiplier_step_pct,
                            )
                        };
                        let (today_date, today_isha, today_wins) =
                            if active_day.prayer_date >= loaded.month_start
                                && active_day.prayer_date < loaded.month_end
                            {
                                (
                                    Some(active_day.prayer_date),
                                    Some(active_day.isha_end),
                                    if loaded.is_month_complete {
                                        None
                                    } else {
                                        Some(active_day.windows)
                                    },
                                )
                            } else {
                                (None, None, None)
                            };
                        (
                            eval.active_streak,
                            eval.streak_status,
                            live_mult_pct,
                            today_date,
                            today_isha,
                            today_wins,
                        )
                    }
                    Err(err) => {
                        tracing::warn!(
                            user_id = %member.user_id,
                            ?err,
                            "Failed to resolve active prayer day for leaderboard member"
                        );
                        (0, StreakStatus::Inactive, 100, None, None, None)
                    }
                },
                None => (0, StreakStatus::Inactive, 100, None, None, None),
            }
        };

        map.insert(
            member.user_id.clone(),
            MemberAccum {
                user_id: member.user_id,
                display_name: member.display_name,
                avatar_url: member.avatar_url,
                role: member.role,
                total_points: day_completion_bonus_points,
                prayers_logged: 0,
                on_time_count: 0,
                late_count: 0,
                per_prayer_points,
                active_streak,
                streak_status,
                weekly_multiplier: multiplier_pct_to_f64(weekly_multiplier_pct_val),
                weekly_multiplier_pct: weekly_multiplier_pct_val,
                completed_days_count,
                day_completion_bonus_points,
                member_timezone: member.timezone,
                today_prayer_date_naive,
                today_isha_end,
                today_windows,
                today_prayers: Vec::new(),
            },
        );
    }

    // Score each monthly prayer log using the shared per-log scoring helper.
    for log in loaded.logs {
        let Some(entry) = map.get_mut(&log.user_id) else {
            continue;
        };
        let Some(prayer) = PrayerName::parse(&log.prayer) else {
            tracing::warn!(user_id = %log.user_id, prayer = %log.prayer, "Skipping log with unknown prayer name");
            continue;
        };
        let Ok(prayer_date) = NaiveDate::parse_from_str(&log.prayer_date, "%Y-%m-%d") else {
            tracing::warn!(user_id = %log.user_id, prayer_date = %log.prayer_date, "Skipping log with unparseable prayer_date");
            continue;
        };
        let (Ok(prayed_at), Ok(window_start), Ok(window_end)) = (
            DateTime::parse_from_rfc3339(&log.prayed_at).map(|dt| dt.with_timezone(&Utc)),
            DateTime::parse_from_rfc3339(&log.window_start).map(|dt| dt.with_timezone(&Utc)),
            DateTime::parse_from_rfc3339(&log.window_end).map(|dt| dt.with_timezone(&Utc)),
        ) else {
            tracing::warn!(user_id = %log.user_id, prayer = %log.prayer, "Skipping log with unparseable timestamps");
            continue;
        };

        let outcomes = loaded
            .outcomes_by_user
            .get(&log.user_id)
            .unwrap_or(&empty_outcomes);
        let scored = match score_prayer_log(
            &loaded.scoring,
            prayer,
            prayer_date,
            prayed_at,
            window_start,
            window_end,
            outcomes,
        ) {
            Ok(s) => s,
            Err(err) => {
                tracing::warn!(user_id = %log.user_id, prayer = %log.prayer, error = %err, "Skipping unscorable prayer log");
                continue;
            }
        };

        entry.total_points += scored.points;
        entry.prayers_logged += 1;
        if scored.is_late {
            entry.late_count += 1;
        } else {
            entry.on_time_count += 1;
        }
        if let Some(slot) = entry.per_prayer_points.get_mut(prayer.as_str()) {
            *slot += scored.points;
        }

        if entry.today_prayer_date_naive == Some(prayer_date) {
            match DateTime::parse_from_rfc3339(&log.logged_at).map(|dt| dt.with_timezone(&Utc)) {
                Ok(logged_at) => {
                    let user_records = loaded
                        .day_records_by_user
                        .get(&log.user_id)
                        .unwrap_or(&empty_records);
                    let day_record = user_records.get(&prayer_date);
                    let item = build_group_prayer_log_item(
                        log,
                        PrayerLogItemContext {
                            display_name: &entry.display_name,
                            avatar_url: entry.avatar_url.as_deref(),
                            role: &entry.role,
                            member_timezone: entry.member_timezone.as_deref(),
                            prayer,
                            prayer_date,
                            prayed_at,
                            logged_at,
                            scored,
                            day_record,
                            fallback_isha_end: entry.today_isha_end,
                            user_outcomes: outcomes,
                            day_completion_bonus_rule: loaded.scoring.day_completion_bonus,
                        },
                    );
                    entry.today_prayers.push(item);
                }
                Err(_) => {
                    tracing::warn!(
                        user_id = %log.user_id,
                        prayer = %log.prayer,
                        "Skipping today_prayers item with unparseable logged_at"
                    );
                }
            }
        }
    }

    let mut sorted: Vec<MemberAccum> = map.into_values().collect();
    sorted.sort_by(|a, b| {
        b.total_points
            .cmp(&a.total_points)
            .then_with(|| b.on_time_count.cmp(&a.on_time_count))
            .then_with(|| b.active_streak.cmp(&a.active_streak))
            .then_with(|| {
                a.display_name
                    .to_lowercase()
                    .cmp(&b.display_name.to_lowercase())
            })
    });

    let entries: Vec<LeaderboardEntryDto> = sorted
        .into_iter()
        .enumerate()
        .map(|(idx, mut m)| {
            m.today_prayers.sort_by_key(|item| item.prayer);
            let today_prayer_slots = m.today_windows.map(|windows| {
                let logged_by_prayer: HashMap<PrayerName, PrayerTimingStatus> = m
                    .today_prayers
                    .iter()
                    .map(|item| (item.prayer, item.timing_status))
                    .collect();
                windows
                    .into_iter()
                    .map(|w| {
                        let state = match logged_by_prayer.get(&w.prayer) {
                            Some(timing_status) => timing_status.as_str(),
                            None if now < w.window_start => "upcoming",
                            None if now < w.window_end => "open",
                            None => "missed",
                        };
                        TodayPrayerSlotDto {
                            prayer: w.prayer.as_str().to_string(),
                            state: state.to_string(),
                            window_end: Some(w.window_end.to_rfc3339()),
                        }
                    })
                    .collect()
            });
            LeaderboardEntryDto {
                rank: idx + 1,
                user_id: m.user_id,
                display_name: m.display_name,
                avatar_url: m.avatar_url,
                role: m.role,
                total_points: m.total_points,
                prayers_logged: m.prayers_logged,
                on_time_count: m.on_time_count,
                late_count: m.late_count,
                per_prayer_points: m.per_prayer_points,
                active_streak: m.active_streak,
                streak_status: m.streak_status,
                weekly_multiplier: m.weekly_multiplier,
                weekly_multiplier_pct: m.weekly_multiplier_pct,
                completed_days_count: m.completed_days_count,
                day_completion_bonus_points: m.day_completion_bonus_points,
                member_timezone: m.member_timezone,
                today_prayer_date: m
                    .today_prayer_date_naive
                    .map(|d| d.format("%Y-%m-%d").to_string()),
                today_prayers: m.today_prayers,
                today_prayer_slots,
            }
        })
        .collect();

    let winner_user_id = if entries.first().map(|e| e.total_points > 0).unwrap_or(false) {
        entries.first().map(|e| e.user_id.clone())
    } else {
        None
    };

    Ok(LeaderboardResponse {
        group_id: group_id.to_string(),
        month: loaded.month_label,
        timezone: loaded.tz.name().to_string(),
        as_of_date: loaded.as_of_date.format("%Y-%m-%d").to_string(),
        is_month_complete: loaded.is_month_complete,
        is_historical_snapshot: loaded.is_historical_snapshot,
        winner_user_id,
        entries,
    })
}

/// Loads group prayer logs and `user_prayer_days` under a single short DB lock, then
/// computes per-log scoring, 3-tier timing status, full-filtered summary, sorting,
/// and keyset pagination outside the SQLite mutex.
pub fn compute_leaderboard_logs_at(
    state: &AppState,
    requester_user_id: &str,
    group_id: &str,
    query: &LeaderboardLogsQuery,
    now: DateTime<Utc>,
) -> Result<GroupPrayerLogsResponse, AppError> {
    // Parse query parameters before acquiring the DB mutex; unwrap after verifying membership
    // so unauthorized callers always receive 403/404 first.
    let parsed_result = parse_logs_query(query);

    let (parsed, loaded) = state.db.with_conn(|conn| {
        require_member_role(conn, group_id, requester_user_id)?;
        let parsed = parsed_result?;

        let (tz_str, scoring_json): (String, String) = conn.query_row(
            "SELECT timezone, scoring_config_json FROM groups WHERE id = ?1",
            rusqlite::params![group_id],
            |row| Ok((row.get(0)?, row.get(1)?)),
        )?;
        let tz: chrono_tz::Tz = tz_str
            .parse()
            .map_err(|_| AppError::Internal("Invalid stored timezone".to_string()))?;
        let scoring: GroupScoringConfig = serde_json::from_str(&scoring_json)?;

        let (month_start, month_end) = parse_month_bounds(query.month.as_deref(), tz)?;
        let month_label = month_start.format("%Y-%m").to_string();

        // If an explicit `date` falls outside `[month_start, month_end)`, return empty cleanly.
        if parsed
            .date
            .is_some_and(|d| d < month_start || d >= month_end)
        {
            return Ok((
                parsed,
                LoadedLeaderboardLogsData {
                    tz,
                    scoring,
                    month_end,
                    month_label,
                    members_by_id: HashMap::new(),
                    logs: Vec::new(),
                    day_records_by_user: HashMap::new(),
                    outcomes_by_user: HashMap::new(),
                },
            ));
        }

        // Load only non-private competing member fields (never email/lat/lon/method/madhab/auth IDs; exclude spectators).
        let mut member_stmt = conn.prepare(
            "SELECT u.id, u.display_name, u.avatar_url, gm.role, u.timezone
             FROM group_members gm
             JOIN users u ON u.id = gm.user_id
             WHERE gm.group_id = ?1 AND gm.role IN ('admin', 'member')",
        )?;
        let member_rows = member_stmt.query_map(rusqlite::params![group_id], |row| {
            Ok((
                row.get::<_, String>(0)?,
                LoadedLogMember {
                    display_name: row.get(1)?,
                    avatar_url: row.get(2)?,
                    role: row.get(3)?,
                    timezone: row.get(4)?,
                },
            ))
        })?;
        let mut members_by_id = HashMap::new();
        for row in member_rows {
            let (uid, member) = row?;
            members_by_id.insert(uid, member);
        }

        // If filtering to a non-member user_id, return empty cleanly.
        if let Some(ref uid) = parsed.user_id {
            if !members_by_id.contains_key(uid) {
                return Ok((
                    parsed,
                    LoadedLeaderboardLogsData {
                        tz,
                        scoring,
                        month_end,
                        month_label,
                        members_by_id,
                        logs: Vec::new(),
                        day_records_by_user: HashMap::new(),
                        outcomes_by_user: HashMap::new(),
                    },
                ));
            }
        }

        let (logs_start, logs_end) = match parsed.date {
            Some(d) => (d, d.succ_opt().unwrap_or(month_end)),
            None => (month_start, month_end),
        };
        let logs_start_str = logs_start.format("%Y-%m-%d").to_string();
        let logs_end_str = logs_end.format("%Y-%m-%d").to_string();
        let prayer_filter_str = parsed.prayer.map(|p| p.as_str().to_string());

        let mut logs_stmt = conn.prepare(
            "SELECT pl.id, pl.user_id, pl.prayer_date, pl.prayer,
                    pl.prayed_at, pl.logged_at, pl.window_start, pl.window_end
             FROM group_members gm
             JOIN prayer_logs pl ON pl.user_id = gm.user_id
             WHERE gm.group_id = ?1
               AND gm.role IN ('admin', 'member')
               AND pl.prayer_date >= ?2
               AND pl.prayer_date < ?3
               AND (?4 IS NULL OR gm.user_id = ?4)
               AND (?5 IS NULL OR pl.prayer = ?5)",
        )?;
        let log_rows = logs_stmt.query_map(
            rusqlite::params![
                group_id,
                logs_start_str,
                logs_end_str,
                parsed.user_id,
                prayer_filter_str,
            ],
            |row| {
                Ok(LoadedDetailedLog {
                    id: row.get(0)?,
                    user_id: row.get(1)?,
                    prayer_date: row.get(2)?,
                    prayer: row.get(3)?,
                    prayed_at: row.get(4)?,
                    logged_at: row.get(5)?,
                    window_start: row.get(6)?,
                    window_end: row.get(7)?,
                })
            },
        )?;
        let mut logs = Vec::new();
        for row in log_rows {
            logs.push(row?);
        }

        // Load user_prayer_days from min(week_start(month_start), month_start - 1) through month_end
        // so week-1 weekly multipliers AND effective day_is_preserved on the 1st of the month
        // match Standings / streak evaluation identically, while also providing day_* stats and
        // isha_window_end for incomplete days inside the month.
        let days_start =
            week_start(month_start).min(month_start.pred_opt().unwrap_or(month_start));
        let days_start_str = days_start.format("%Y-%m-%d").to_string();
        let month_end_str = month_end.format("%Y-%m-%d").to_string();

        let mut days_stmt = conn.prepare(
            "SELECT upd.user_id, upd.prayer_date, upd.logged_count, upd.on_time_count,
                    upd.late_count, upd.same_day_count, upd.isha_logged,
                    upd.is_completed, upd.is_preserved, upd.isha_window_end
             FROM group_members gm
             JOIN user_prayer_days upd ON upd.user_id = gm.user_id
             WHERE gm.group_id = ?1
               AND gm.role IN ('admin', 'member')
               AND upd.prayer_date >= ?2
               AND upd.prayer_date < ?3
               AND (?4 IS NULL OR gm.user_id = ?4)",
        )?;
        let day_rows = days_stmt.query_map(
            rusqlite::params![group_id, days_start_str, month_end_str, parsed.user_id],
            |row| {
                Ok((
                    row.get::<_, String>(0)?,
                    row.get::<_, String>(1)?,
                    row.get::<_, i64>(2)?,
                    row.get::<_, i64>(3)?,
                    row.get::<_, i64>(4)?,
                    row.get::<_, i64>(5)?,
                    row.get::<_, i64>(6)?,
                    row.get::<_, i64>(7)?,
                    row.get::<_, i64>(8)?,
                    row.get::<_, String>(9)?,
                ))
            },
        )?;
        let (day_records_by_user, outcomes_by_user) = collect_prayer_day_maps(day_rows)?;

        Ok((
            parsed,
            LoadedLeaderboardLogsData {
                tz,
                scoring,
                month_end,
                month_label,
                members_by_id,
                logs,
                day_records_by_user,
                outcomes_by_user,
            },
        ))
    })?;

    // Compute scoring, timing_status, filtering, summary, sorting, and cursor pagination outside the DB lock.
    let empty_outcomes: HashMap<NaiveDate, RawDayOutcome> = HashMap::new();
    let empty_records: HashMap<NaiveDate, PrayerDayRecord> = HashMap::new();

    let mut matching: Vec<SortableLogItem> = Vec::with_capacity(loaded.logs.len());

    for log in loaded.logs {
        let Some(member) = loaded.members_by_id.get(&log.user_id) else {
            continue;
        };
        let Some(prayer) = PrayerName::parse(&log.prayer) else {
            tracing::warn!(user_id = %log.user_id, prayer = %log.prayer, "Skipping log with unknown prayer name");
            continue;
        };
        let Ok(prayer_date) = NaiveDate::parse_from_str(&log.prayer_date, "%Y-%m-%d") else {
            tracing::warn!(user_id = %log.user_id, prayer_date = %log.prayer_date, "Skipping log with unparseable prayer_date");
            continue;
        };
        let (Ok(prayed_at), Ok(logged_at), Ok(window_start), Ok(window_end)) = (
            DateTime::parse_from_rfc3339(&log.prayed_at).map(|dt| dt.with_timezone(&Utc)),
            DateTime::parse_from_rfc3339(&log.logged_at).map(|dt| dt.with_timezone(&Utc)),
            DateTime::parse_from_rfc3339(&log.window_start).map(|dt| dt.with_timezone(&Utc)),
            DateTime::parse_from_rfc3339(&log.window_end).map(|dt| dt.with_timezone(&Utc)),
        ) else {
            tracing::warn!(user_id = %log.user_id, prayer = %log.prayer, "Skipping log with unparseable timestamps");
            continue;
        };

        let user_outcomes = loaded
            .outcomes_by_user
            .get(&log.user_id)
            .unwrap_or(&empty_outcomes);
        let user_records = loaded
            .day_records_by_user
            .get(&log.user_id)
            .unwrap_or(&empty_records);
        let day_record = user_records.get(&prayer_date);

        let scored = match score_prayer_log(
            &loaded.scoring,
            prayer,
            prayer_date,
            prayed_at,
            window_start,
            window_end,
            user_outcomes,
        ) {
            Ok(s) => s,
            Err(err) => {
                tracing::warn!(user_id = %log.user_id, prayer = %log.prayer, error = %err, "Skipping unscorable prayer log");
                continue;
            }
        };

        let dto = build_group_prayer_log_item(
            log,
            PrayerLogItemContext {
                display_name: &member.display_name,
                avatar_url: member.avatar_url.as_deref(),
                role: &member.role,
                member_timezone: member.timezone.as_deref(),
                prayer,
                prayer_date,
                prayed_at,
                logged_at,
                scored,
                day_record,
                fallback_isha_end: None,
                user_outcomes,
                day_completion_bonus_rule: loaded.scoring.day_completion_bonus,
            },
        );

        if let Some(required_status) = parsed.status {
            if dto.timing_status != required_status {
                continue;
            }
        }

        matching.push(SortableLogItem {
            prayer_date_naive: prayer_date,
            prayed_at_dt: prayed_at,
            logged_at_dt: logged_at,
            dto,
        });
    }

    // Compute summary over the FULL filtered result set BEFORE cursor pagination.
    let mut on_time_count = 0i64;
    let mut late_count = 0i64;
    let mut later_day_count = 0i64;
    let mut total_prayer_points = 0i64;
    let mut completed_days: HashSet<(String, NaiveDate)> = HashSet::new();

    for item in &matching {
        match item.dto.timing_status {
            PrayerTimingStatus::OnTime => on_time_count += 1,
            PrayerTimingStatus::Late => late_count += 1,
            PrayerTimingStatus::LaterDay => later_day_count += 1,
        }
        total_prayer_points += item.dto.points;
        if item.dto.day_is_completed {
            completed_days.insert((item.dto.user_id.clone(), item.prayer_date_naive));
        }
    }

    let completed_days_count = completed_days.len() as i64;
    let day_completion_bonus_points =
        completed_days_count * i64::from(loaded.scoring.day_completion_bonus);
    let summary = GroupPrayerLogsSummaryDto {
        total_logs: matching.len() as i64,
        on_time_count,
        late_count,
        later_day_count,
        total_prayer_points,
        completed_days_count,
        day_completion_bonus_points,
    };

    // Deterministic total ordering for keyset pagination.
    match parsed.sort {
        GroupPrayerLogsSort::Recent => {
            matching.sort_by(|a, b| {
                b.logged_at_dt
                    .cmp(&a.logged_at_dt)
                    .then_with(|| b.dto.id.cmp(&a.dto.id))
            });
        }
        GroupPrayerLogsSort::PrayerTime => {
            matching.sort_by(|a, b| {
                b.prayer_date_naive
                    .cmp(&a.prayer_date_naive)
                    .then_with(|| b.prayed_at_dt.cmp(&a.prayed_at_dt))
                    .then_with(|| b.dto.id.cmp(&a.dto.id))
            });
        }
    }

    let mut after_cursor = matching.into_iter().filter(|item| match &parsed.cursor {
        None => true,
        Some(DecodedLogsCursor::Recent { logged_at, id }) => {
            (&item.logged_at_dt, item.dto.id.as_str()) < (logged_at, id.as_str())
        }
        Some(DecodedLogsCursor::PrayerTime {
            prayer_date,
            prayed_at,
            id,
        }) => {
            (&item.prayer_date_naive, &item.prayed_at_dt, item.dto.id.as_str())
                < (prayer_date, prayed_at, id.as_str())
        }
    });

    let page: Vec<SortableLogItem> = after_cursor.by_ref().take(parsed.limit).collect();
    let has_more = after_cursor.next().is_some();
    let next_cursor = if has_more {
        page.last().map(|last| encode_logs_cursor(parsed.sort, last))
    } else {
        None
    };
    let items: Vec<GroupPrayerLogItemDto> = page.into_iter().map(|i| i.dto).collect();

    let local_today = now.with_timezone(&loaded.tz).date_naive();
    let is_month_complete = local_today >= loaded.month_end;

    Ok(GroupPrayerLogsResponse {
        group_id: group_id.to_string(),
        month: loaded.month_label,
        timezone: loaded.tz.name().to_string(),
        is_month_complete,
        sort: parsed.sort,
        summary,
        items,
        next_cursor,
        has_more,
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::models::{PrayerScoringRule, ScoreStep};
    use chrono::TimeZone;

    fn sample_sortable(id: &str, prayer_date: &str, prayed_at: &str, logged_at: &str) -> SortableLogItem {
        let prayer_date_naive = NaiveDate::parse_from_str(prayer_date, "%Y-%m-%d").unwrap();
        let prayed_at_dt = DateTime::parse_from_rfc3339(prayed_at).unwrap().with_timezone(&Utc);
        let logged_at_dt = DateTime::parse_from_rfc3339(logged_at).unwrap().with_timezone(&Utc);
        SortableLogItem {
            prayer_date_naive,
            prayed_at_dt,
            logged_at_dt,
            dto: GroupPrayerLogItemDto {
                id: id.to_string(),
                user_id: "u1".to_string(),
                display_name: "Test".to_string(),
                avatar_url: None,
                role: "member".to_string(),
                member_timezone: Some("UTC".to_string()),
                prayer_date: prayer_date.to_string(),
                prayer: PrayerName::Fajr,
                prayed_at: prayed_at.to_string(),
                logged_at: logged_at.to_string(),
                window_start: prayed_at.to_string(),
                window_end: prayed_at.to_string(),
                is_late: false,
                timing_status: PrayerTimingStatus::OnTime,
                elapsed_minutes: 0,
                in_grace_period: true,
                minutes_late: None,
                logged_delay_minutes: 0,
                is_backdated: false,
                base_points: 150,
                multiplier_pct: 100,
                points: 150,
                day_logged_count: 1,
                day_on_time_count: 1,
                day_is_completed: false,
                day_is_preserved: false,
                day_completion_bonus: 0,
            },
        }
    }

    #[test]
    fn cursor_roundtrip_and_sort_mismatch_rejection() {
        let item = sample_sortable(
            "log-abc",
            "2026-12-23",
            "2026-12-23T04:38:00.123456Z",
            "2026-12-23T05:16:00.654321Z",
        );

        let recent_tok = encode_logs_cursor(GroupPrayerLogsSort::Recent, &item);
        let decoded_recent = decode_logs_cursor(&recent_tok, GroupPrayerLogsSort::Recent).unwrap();
        assert_eq!(
            decoded_recent,
            DecodedLogsCursor::Recent {
                logged_at: item.logged_at_dt,
                id: "log-abc".to_string(),
            }
        );
        assert!(decode_logs_cursor(&recent_tok, GroupPrayerLogsSort::PrayerTime).is_err());

        let pt_tok = encode_logs_cursor(GroupPrayerLogsSort::PrayerTime, &item);
        let decoded_pt = decode_logs_cursor(&pt_tok, GroupPrayerLogsSort::PrayerTime).unwrap();
        assert_eq!(
            decoded_pt,
            DecodedLogsCursor::PrayerTime {
                prayer_date: item.prayer_date_naive,
                prayed_at: item.prayed_at_dt,
                id: "log-abc".to_string(),
            }
        );
        assert!(decode_logs_cursor(&pt_tok, GroupPrayerLogsSort::Recent).is_err());

        assert!(decode_logs_cursor("not-valid-base64!!!", GroupPrayerLogsSort::Recent).is_err());
        assert!(decode_logs_cursor(&URL_SAFE_NO_PAD.encode(b"{}"), GroupPrayerLogsSort::Recent).is_err());
    }

    #[test]
    fn score_prayer_log_grace_period_and_minutes_late_boundaries() {
        let mut scoring = GroupScoringConfig::default();
        scoring.late_points = 10;
        let start = Utc.with_ymd_and_hms(2026, 12, 23, 4, 30, 0).unwrap();
        let end = start + Duration::minutes(90);
        let date = NaiveDate::from_ymd_opt(2026, 12, 23).unwrap();
        let empty = HashMap::new();

        // Exactly at 15m00s grace boundary (Linear) -> in_grace_period = true
        let at_grace = score_prayer_log(
            &scoring,
            PrayerName::Fajr,
            date,
            start + Duration::minutes(15),
            start,
            end,
            &empty,
        )
        .unwrap();
        assert!(at_grace.in_grace_period);
        assert_eq!(at_grace.elapsed_minutes, 15);
        assert_eq!(at_grace.base_points, 150);
        assert_eq!(at_grace.minutes_late, None);

        // 15m01s -> elapsed_minutes is still 15 (floor), but elapsed_secs (901) > grace_secs (900)
        // so in_grace_period MUST be false (matching scoring.rs L49 in seconds!).
        let just_past_grace = score_prayer_log(
            &scoring,
            PrayerName::Fajr,
            date,
            start + Duration::seconds(15 * 60 + 1),
            start,
            end,
            &empty,
        )
        .unwrap();
        assert!(!just_past_grace.in_grace_period);
        assert_eq!(just_past_grace.elapsed_minutes, 15);

        // 1 second late -> minutes_late = Some(1), multiplier_pct = 100 even with week_prior > 0
        let mut outcomes = HashMap::new();
        outcomes.insert(
            NaiveDate::from_ymd_opt(2026, 12, 20).unwrap(),
            RawDayOutcome::Completed,
        );
        outcomes.insert(
            NaiveDate::from_ymd_opt(2026, 12, 21).unwrap(),
            RawDayOutcome::Completed,
        );
        outcomes.insert(
            NaiveDate::from_ymd_opt(2026, 12, 22).unwrap(),
            RawDayOutcome::Completed,
        );
        let late_1s = score_prayer_log(
            &scoring,
            PrayerName::Fajr,
            date,
            end + Duration::seconds(1),
            start,
            end,
            &outcomes,
        )
        .unwrap();
        assert!(late_1s.is_late);
        assert!(!late_1s.in_grace_period);
        assert_eq!(late_1s.minutes_late, Some(1));
        assert_eq!(late_1s.multiplier_pct, 100);
        assert_eq!(late_1s.base_points, 10);
        assert_eq!(late_1s.points, 10);

        // 61 seconds late -> ceil(61/60) = 2 minutes late
        let late_61s = score_prayer_log(
            &scoring,
            PrayerName::Fajr,
            date,
            end + Duration::seconds(61),
            start,
            end,
            &outcomes,
        )
        .unwrap();
        assert_eq!(late_61s.minutes_late, Some(2));

        // Flat and Stepped curves -> in_grace_period is always false
        scoring.dhuhr = PrayerScoringRule {
            max_points: 100,
            min_points: 20,
            grace_minutes: 15,
            curve: DecayCurve::Flat,
        };
        scoring.asr = PrayerScoringRule {
            max_points: 100,
            min_points: 20,
            grace_minutes: 15,
            curve: DecayCurve::Stepped {
                steps: vec![ScoreStep {
                    within_minutes: 30,
                    points: 100,
                }],
            },
        };
        let flat = score_prayer_log(&scoring, PrayerName::Dhuhr, date, start, start, end, &empty)
            .unwrap();
        assert!(!flat.in_grace_period);
        let stepped =
            score_prayer_log(&scoring, PrayerName::Asr, date, start, start, end, &empty).unwrap();
        assert!(!stepped.in_grace_period);
    }

    #[test]
    fn build_group_prayer_log_item_uses_fallback_isha_end_when_day_record_missing() {
        let mut scoring = GroupScoringConfig::default();
        scoring.late_points = 10;
        let date = NaiveDate::from_ymd_opt(2026, 12, 23).unwrap();
        let dhuhr_start = Utc.with_ymd_and_hms(2026, 12, 23, 9, 30, 0).unwrap();
        let dhuhr_end = Utc.with_ymd_and_hms(2026, 12, 23, 12, 30, 0).unwrap();
        let isha_end = Utc.with_ymd_and_hms(2026, 12, 24, 2, 15, 0).unwrap();
        let empty = HashMap::new();

        // Late Dhuhr prayed before fallback isha_end -> Late (same day)
        let same_day_prayed = dhuhr_end + Duration::minutes(20);
        let same_day_logged = same_day_prayed + Duration::minutes(6);
        let scored_same = score_prayer_log(
            &scoring,
            PrayerName::Dhuhr,
            date,
            same_day_prayed,
            dhuhr_start,
            dhuhr_end,
            &empty,
        )
        .unwrap();
        let dto_same = build_group_prayer_log_item(
            LoadedDetailedLog {
                id: "log-same".to_string(),
                user_id: "u1".to_string(),
                prayer_date: "2026-12-23".to_string(),
                prayer: "dhuhr".to_string(),
                prayed_at: same_day_prayed.to_rfc3339(),
                logged_at: same_day_logged.to_rfc3339(),
                window_start: dhuhr_start.to_rfc3339(),
                window_end: dhuhr_end.to_rfc3339(),
            },
            PrayerLogItemContext {
                display_name: "Test",
                avatar_url: None,
                role: "member",
                member_timezone: Some("Asia/Amman"),
                prayer: PrayerName::Dhuhr,
                prayer_date: date,
                prayed_at: same_day_prayed,
                logged_at: same_day_logged,
                scored: scored_same,
                day_record: None,
                fallback_isha_end: Some(isha_end),
                user_outcomes: &empty,
                day_completion_bonus_rule: scoring.day_completion_bonus,
            },
        );
        assert_eq!(dto_same.timing_status, PrayerTimingStatus::Late);
        assert!(dto_same.is_late);
        assert!(dto_same.is_backdated);
        assert_eq!(dto_same.logged_delay_minutes, 6);
        assert_eq!(dto_same.minutes_late, Some(20));

        // Late Dhuhr prayed at/after fallback isha_end -> LaterDay
        let next_day_prayed = isha_end + Duration::minutes(5);
        let scored_later = score_prayer_log(
            &scoring,
            PrayerName::Dhuhr,
            date,
            next_day_prayed,
            dhuhr_start,
            dhuhr_end,
            &empty,
        )
        .unwrap();
        let dto_later = build_group_prayer_log_item(
            LoadedDetailedLog {
                id: "log-later".to_string(),
                user_id: "u1".to_string(),
                prayer_date: "2026-12-23".to_string(),
                prayer: "dhuhr".to_string(),
                prayed_at: next_day_prayed.to_rfc3339(),
                logged_at: next_day_prayed.to_rfc3339(),
                window_start: dhuhr_start.to_rfc3339(),
                window_end: dhuhr_end.to_rfc3339(),
            },
            PrayerLogItemContext {
                display_name: "Test",
                avatar_url: None,
                role: "member",
                member_timezone: Some("Asia/Amman"),
                prayer: PrayerName::Dhuhr,
                prayer_date: date,
                prayed_at: next_day_prayed,
                logged_at: next_day_prayed,
                scored: scored_later,
                day_record: None,
                fallback_isha_end: Some(isha_end),
                user_outcomes: &empty,
                day_completion_bonus_rule: scoring.day_completion_bonus,
            },
        );
        assert_eq!(dto_later.timing_status, PrayerTimingStatus::LaterDay);
        assert!(!dto_later.is_backdated);
    }

    #[test]
    fn resolve_leaderboard_window_partitions_all_three_states_and_rejects_invalid_queries() {
        let tz: chrono_tz::Tz = "Asia/Amman".parse().unwrap();
        // 2026-12-29 10:00 UTC == 2026-12-29 13:00 Asia/Amman -> group_today = 2026-12-29
        let now = Utc.with_ymd_and_hms(2026, 12, 29, 10, 0, 0).unwrap();
        let d = |y, m, day| NaiveDate::from_ymd_opt(y, m, day).unwrap();

        // 1. Default (neither date nor month) -> live Today
        let w_default = resolve_leaderboard_window(&LeaderboardQuery::default(), tz, now).unwrap();
        assert_eq!(w_default.month_label, "2026-12");
        assert_eq!(w_default.as_of_date, d(2026, 12, 29));
        assert!(!w_default.is_month_complete);
        assert!(!w_default.is_historical_snapshot);

        // 2. Explicit today via date -> live Today
        let w_today = resolve_leaderboard_window(
            &LeaderboardQuery {
                month: None,
                date: Some("2026-12-29".to_string()),
            },
            tz,
            now,
        )
        .unwrap();
        assert_eq!(w_today, w_default);

        // 3. Past day in current month -> historical snapshot
        let w_dec24 = resolve_leaderboard_window(
            &LeaderboardQuery {
                month: Some("2026-12".to_string()),
                date: Some("2026-12-24".to_string()),
            },
            tz,
            now,
        )
        .unwrap();
        assert_eq!(w_dec24.month_label, "2026-12");
        assert_eq!(w_dec24.as_of_date, d(2026, 12, 24));
        assert!(!w_dec24.is_month_complete);
        assert!(w_dec24.is_historical_snapshot);

        // 4. Last day of completed past month -> finalized month (NOT historical snapshot)
        let w_nov30 = resolve_leaderboard_window(
            &LeaderboardQuery {
                month: None,
                date: Some("2026-11-30".to_string()),
            },
            tz,
            now,
        )
        .unwrap();
        assert_eq!(w_nov30.month_label, "2026-11");
        assert_eq!(w_nov30.as_of_date, d(2026, 11, 30));
        assert!(w_nov30.is_month_complete);
        assert!(!w_nov30.is_historical_snapshot);

        // 5. ?month=2026-11 produces the exact same window as ?date=2026-11-30
        let w_nov_month = resolve_leaderboard_window(
            &LeaderboardQuery {
                month: Some("2026-11".to_string()),
                date: None,
            },
            tz,
            now,
        )
        .unwrap();
        assert_eq!(w_nov_month, w_nov30);

        // 6. Earlier day in past month (Nov 29) -> historical snapshot (NOT finalized!)
        let w_nov29 = resolve_leaderboard_window(
            &LeaderboardQuery {
                month: None,
                date: Some("2026-11-29".to_string()),
            },
            tz,
            now,
        )
        .unwrap();
        assert_eq!(w_nov29.month_label, "2026-11");
        assert_eq!(w_nov29.as_of_date, d(2026, 11, 29));
        assert!(!w_nov29.is_month_complete);
        assert!(w_nov29.is_historical_snapshot);

        // 7. Leap year Feb 29 (finalized) vs Feb 28 (snapshot)
        let w_leap29 = resolve_leaderboard_window(
            &LeaderboardQuery {
                month: None,
                date: Some("2024-02-29".to_string()),
            },
            tz,
            now,
        )
        .unwrap();
        assert!(w_leap29.is_month_complete);
        assert!(!w_leap29.is_historical_snapshot);

        let w_leap28 = resolve_leaderboard_window(
            &LeaderboardQuery {
                month: None,
                date: Some("2024-02-28".to_string()),
            },
            tz,
            now,
        )
        .unwrap();
        assert!(!w_leap28.is_month_complete);
        assert!(w_leap28.is_historical_snapshot);

        // 8. Rejections: future date, bad format, mismatched month+date
        let err_future = resolve_leaderboard_window(
            &LeaderboardQuery {
                month: None,
                date: Some("2026-12-30".to_string()),
            },
            tz,
            now,
        )
        .unwrap_err();
        assert!(matches!(err_future, AppError::BadRequest(msg) if msg.contains("future")));

        let err_bad_fmt = resolve_leaderboard_window(
            &LeaderboardQuery {
                month: None,
                date: Some("2026-2-5".to_string()),
            },
            tz,
            now,
        )
        .unwrap_err();
        assert!(matches!(err_bad_fmt, AppError::BadRequest(msg) if msg.contains("YYYY-MM-DD")));

        let err_mismatch = resolve_leaderboard_window(
            &LeaderboardQuery {
                month: Some("2026-11".to_string()),
                date: Some("2026-12-01".to_string()),
            },
            tz,
            now,
        )
        .unwrap_err();
        assert!(matches!(err_mismatch, AppError::BadRequest(msg) if msg.contains("requested month")));
    }
}
