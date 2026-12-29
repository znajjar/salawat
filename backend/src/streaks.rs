use std::collections::HashMap;

use chrono::{DateTime, Datelike, Duration, NaiveDate, Utc, Weekday};
use rusqlite::{Connection, OptionalExtension};

use crate::error::AppError;
use crate::models::{
    PrayerName, StreakStatus, StreakWeekDayDto, UserLocationDto, UserStreakSummaryDto,
    WeekDayStatus,
};
use crate::prayer_times::{compute_day_windows, ComputedPrayerWindow};

pub const AT_RISK_WINDOW_MINUTES: u32 = 60;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum RawDayOutcome {
    Completed,
    Preserved,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct PrayerDayRecord {
    pub prayer_date: NaiveDate,
    pub logged_count: u8,
    pub on_time_count: u8,
    pub late_count: u8,
    pub same_day_count: u8,
    pub isha_logged: bool,
    pub is_completed: bool,
    pub is_preserved: bool,
    pub isha_window_end: String,
}

impl PrayerDayRecord {
    pub fn raw_outcome(&self) -> Option<RawDayOutcome> {
        if self.is_completed {
            Some(RawDayOutcome::Completed)
        } else if self.is_preserved {
            Some(RawDayOutcome::Preserved)
        } else {
            None
        }
    }
}

#[derive(Debug, Clone)]
pub struct ActivePrayerDay {
    pub prayer_date: NaiveDate,
    pub isha_start: DateTime<Utc>,
    pub isha_end: DateTime<Utc>,
    pub windows: Vec<ComputedPrayerWindow>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct EvaluatedStreak {
    pub active_streak: i64,
    pub prev_streak: i64,
    pub streak_status: StreakStatus,
    pub streak_at_risk: bool,
    pub active_prayer_date: NaiveDate,
    pub active_day_completed: bool,
    pub active_day_preserved: bool,
    pub active_day_isha_logged: bool,
    pub active_day_isha_start: DateTime<Utc>,
    pub active_day_isha_end: DateTime<Utc>,
    pub active_day_status: WeekDayStatus,
    pub week_prior_count: u8,
    pub week_streak_days: u8,
}

/// Returns true iff a prayer log on `prayer_date` counts as done within that prayer day:
/// - On-time (`!is_late`, including Isha logged at exact `isha_window_end`): always `true`.
/// - Late (`is_late`): `true` iff `prayed_at < isha_window_end` (strictly before next day's Fajr).
///   Note: since Isha's `window_end == isha_window_end`, late Isha always has
///   `prayed_at > isha_window_end` and returns `false` (done on a later day).
pub fn is_same_prayer_day_log(
    is_late: bool,
    prayed_at: DateTime<Utc>,
    isha_window_end: DateTime<Utc>,
) -> bool {
    !is_late || prayed_at < isha_window_end
}

pub fn week_start(date: NaiveDate) -> NaiveDate {
    date - Duration::days(i64::from(date.weekday().num_days_from_sunday()))
}

pub fn week_end(date: NaiveDate) -> NaiveDate {
    week_start(date) + Duration::days(6)
}

pub fn weekday_key(weekday: Weekday) -> &'static str {
    match weekday {
        Weekday::Sun => "sun",
        Weekday::Mon => "mon",
        Weekday::Tue => "tue",
        Weekday::Wed => "wed",
        Weekday::Thu => "thu",
        Weekday::Fri => "fri",
        Weekday::Sat => "sat",
    }
}

/// Computes the weekly multiplier percentage (100 = 1.00x) from `week_prior`:
/// - `week_prior == 0`: 100 (1.00x)
/// - `week_prior >= 1`: `start_pct + step_pct * (week_prior - 1)`
///   With defaults (`150`, `10`): Sun 100 -> Mon 150 -> Tue 160 -> Wed 170 -> Thu 180 -> Fri 190 -> Sat 200.
pub fn weekly_multiplier_pct(week_prior: u8, start_pct: u32, step_pct: u32) -> u32 {
    if week_prior == 0 {
        100
    } else {
        start_pct.saturating_add(step_pct.saturating_mul(u32::from(week_prior - 1)))
    }
}

/// Applies an integer percentage multiplier with half-up rounding (`100` = `1.00x`).
pub fn apply_multiplier(base_points: i32, mult_pct: u32) -> i64 {
    let base = i64::from(base_points.max(0));
    let pct = i64::from(mult_pct);
    (base.saturating_mul(pct).saturating_add(50)) / 100
}

pub fn multiplier_pct_to_f64(mult_pct: u32) -> f64 {
    f64::from(mult_pct) / 100.0
}

/// Resolves the unique prayer day `D` such that `fajr(D) <= now < isha_end(D)` (`isha_end(D) == fajr(D + 1)`).
pub fn resolve_active_prayer_day(
    loc: &UserLocationDto,
    now: DateTime<Utc>,
) -> Result<ActivePrayerDay, AppError> {
    let tz: chrono_tz::Tz = loc
        .timezone
        .parse()
        .map_err(|_| AppError::Internal("Stored timezone is invalid".to_string()))?;
    let local_date = now.with_timezone(&tz).date_naive();

    let build = |d: NaiveDate| -> Result<ActivePrayerDay, AppError> {
        let windows = compute_day_windows(
            loc.latitude,
            loc.longitude,
            tz,
            loc.calculation_method,
            loc.madhab,
            d,
        )?;
        let isha = windows
            .iter()
            .find(|w| w.prayer == PrayerName::Isha)
            .ok_or_else(|| AppError::Internal("Isha prayer window missing".to_string()))?;
        Ok(ActivePrayerDay {
            prayer_date: d,
            isha_start: isha.window_start,
            isha_end: isha.window_end,
            windows,
        })
    };

    let contains = |day: &ActivePrayerDay| -> bool {
        let fajr_start = day
            .windows
            .first()
            .map(|w| w.window_start)
            .unwrap_or(day.isha_start);
        now >= fajr_start && now < day.isha_end
    };

    let today_day = build(local_date)?;
    if contains(&today_day) {
        return Ok(today_day);
    }

    let today_fajr = today_day
        .windows
        .first()
        .map(|w| w.window_start)
        .unwrap_or(today_day.isha_start);

    if now < today_fajr {
        let mut fallback = None;
        for delta in 1..=2 {
            if let Some(candidate_date) = local_date.checked_sub_days(chrono::Days::new(delta)) {
                let candidate = build(candidate_date)?;
                if contains(&candidate) {
                    return Ok(candidate);
                }
                if delta == 1 {
                    fallback = Some(candidate);
                }
            }
        }
        if let Some(prev) = fallback {
            return Ok(prev);
        }
    } else {
        for delta in 1..=2 {
            if let Some(candidate_date) = local_date.checked_add_days(chrono::Days::new(delta)) {
                let candidate = build(candidate_date)?;
                if contains(&candidate) {
                    return Ok(candidate);
                }
            }
        }
    }

    Ok(today_day)
}

/// Backward walk from `end_date` computing the continuous streak count:
/// - `Completed` -> `+1`, reset consecutive preserved counter.
/// - `Preserved` -> `+0`, increment consecutive preserved counter; 2nd consecutive `Preserved` breaks the streak!
/// - `None` (incomplete/missed) -> break.
pub fn streak_ending_at(
    end_date: NaiveDate,
    outcomes: &HashMap<NaiveDate, RawDayOutcome>,
) -> i64 {
    let mut count = 0i64;
    let mut consecutive_preserved = 0u32;
    let mut cursor = end_date;

    loop {
        match outcomes.get(&cursor) {
            Some(RawDayOutcome::Completed) => {
                count += 1;
                consecutive_preserved = 0;
            }
            Some(RawDayOutcome::Preserved) => {
                consecutive_preserved += 1;
                if consecutive_preserved >= 2 {
                    break;
                }
            }
            None => break,
        }

        match cursor.pred_opt() {
            Some(prev) => cursor = prev,
            None => break,
        }
    }

    count
}

/// Backward walk strictly before `date` clamped to `[week_start(date), date)` counting
/// `Completed` increment days in the trailing non-broken chain of `date`'s Sun–Sat week.
/// `Preserved` passes through (`+0`), and 2 consecutive `Preserved` days break the chain.
pub fn week_prior(date: NaiveDate, outcomes: &HashMap<NaiveDate, RawDayOutcome>) -> u8 {
    let ws = week_start(date);
    let mut completed_in_run = 0u8;
    let mut consecutive_preserved = 0u32;
    let mut cursor = match date.pred_opt() {
        Some(prev) => prev,
        None => return 0,
    };

    while cursor >= ws {
        match outcomes.get(&cursor) {
            Some(RawDayOutcome::Completed) => {
                completed_in_run = completed_in_run.saturating_add(1);
                consecutive_preserved = 0;
            }
            Some(RawDayOutcome::Preserved) => {
                consecutive_preserved += 1;
                if consecutive_preserved >= 2 {
                    break;
                }
            }
            None => break,
        }

        match cursor.pred_opt() {
            Some(prev) => cursor = prev,
            None => break,
        }
    }

    completed_in_run
}

/// Returns true iff `date` is effectively preserved (raw `Preserved` and NOT preceded
/// by another raw `Preserved` day on `date - 1`).
pub fn is_effectively_preserved(
    date: NaiveDate,
    outcomes: &HashMap<NaiveDate, RawDayOutcome>,
) -> bool {
    if outcomes.get(&date) != Some(&RawDayOutcome::Preserved) {
        return false;
    }
    let prev_was_preserved = date
        .pred_opt()
        .and_then(|p| outcomes.get(&p))
        == Some(&RawDayOutcome::Preserved);
    !prev_was_preserved
}

/// Evaluates the live streak state on `active_day` at instant `now`.
pub fn evaluate_live_streak(
    active_day: &ActivePrayerDay,
    outcomes: &HashMap<NaiveDate, RawDayOutcome>,
    active_day_record: Option<&PrayerDayRecord>,
    now: DateTime<Utc>,
) -> EvaluatedStreak {
    let d = active_day.prayer_date;
    let prev_date = d.pred_opt();
    let prev_streak = prev_date
        .map(|p| streak_ending_at(p, outcomes))
        .unwrap_or(0);
    let prev_day_was_preserved = prev_date
        .and_then(|p| outcomes.get(&p))
        == Some(&RawDayOutcome::Preserved);
    let wk_prior = week_prior(d, outcomes);

    let (same_day_count, late_count, isha_logged, raw_completed, raw_preserved) =
        match active_day_record {
            Some(rec) => (
                rec.same_day_count,
                rec.late_count,
                rec.isha_logged,
                rec.is_completed,
                rec.is_preserved,
            ),
            None => (0, 0, false, false, false),
        };

    let eff_preserved = raw_preserved && !prev_day_was_preserved;
    let isha_at_risk_start = (active_day.isha_end
        - Duration::minutes(i64::from(AT_RISK_WINDOW_MINUTES)))
    .max(active_day.isha_start);
    let in_isha_ending_window = now >= isha_at_risk_start && now < active_day.isha_end;
    let doomed_second_consecutive_late = prev_day_was_preserved && late_count > 0;

    if raw_completed {
        EvaluatedStreak {
            active_streak: prev_streak + 1,
            prev_streak,
            streak_status: StreakStatus::Active,
            streak_at_risk: false,
            active_prayer_date: d,
            active_day_completed: true,
            active_day_preserved: false,
            active_day_isha_logged: isha_logged,
            active_day_isha_start: active_day.isha_start,
            active_day_isha_end: active_day.isha_end,
            active_day_status: WeekDayStatus::Completed,
            week_prior_count: wk_prior,
            week_streak_days: wk_prior.saturating_add(1),
        }
    } else if eff_preserved {
        EvaluatedStreak {
            active_streak: prev_streak,
            prev_streak,
            streak_status: if prev_streak > 0 {
                StreakStatus::Active
            } else {
                StreakStatus::Inactive
            },
            streak_at_risk: false,
            active_prayer_date: d,
            active_day_completed: false,
            active_day_preserved: true,
            active_day_isha_logged: isha_logged,
            active_day_isha_start: active_day.isha_start,
            active_day_isha_end: active_day.isha_end,
            active_day_status: WeekDayStatus::Preserved,
            week_prior_count: wk_prior,
            week_streak_days: wk_prior,
        }
    } else if prev_streak > 0
        && same_day_count < 5
        && in_isha_ending_window
        && !doomed_second_consecutive_late
    {
        EvaluatedStreak {
            active_streak: prev_streak,
            prev_streak,
            streak_status: StreakStatus::AtRisk,
            streak_at_risk: true,
            active_prayer_date: d,
            active_day_completed: false,
            active_day_preserved: false,
            active_day_isha_logged: isha_logged,
            active_day_isha_start: active_day.isha_start,
            active_day_isha_end: active_day.isha_end,
            active_day_status: WeekDayStatus::AtRisk,
            week_prior_count: wk_prior,
            week_streak_days: wk_prior,
        }
    } else {
        EvaluatedStreak {
            active_streak: prev_streak,
            prev_streak,
            streak_status: if prev_streak > 0 {
                StreakStatus::Active
            } else {
                StreakStatus::Inactive
            },
            streak_at_risk: false,
            active_prayer_date: d,
            active_day_completed: false,
            active_day_preserved: false,
            active_day_isha_logged: isha_logged,
            active_day_isha_start: active_day.isha_start,
            active_day_isha_end: active_day.isha_end,
            active_day_status: WeekDayStatus::InProgress,
            week_prior_count: wk_prior,
            week_streak_days: wk_prior,
        }
    }
}

/// Evaluates a member's streak snapshot as of `day.prayer_date` at instant `now`.
///
/// - When `now < day.isha_end` (the prayer day is still open in the member's timezone),
///   delegates to `evaluate_live_streak` so in-progress and at-risk states match live mode.
/// - Once `day.isha_end` has elapsed (`now >= day.isha_end`), returns the finalized end-of-day
///   streak strictly through `day.prayer_date` (never looking at outcomes after `day.prayer_date`).
pub fn evaluate_streak_as_of(
    day: &ActivePrayerDay,
    outcomes: &HashMap<NaiveDate, RawDayOutcome>,
    day_record: Option<&PrayerDayRecord>,
    now: DateTime<Utc>,
) -> (i64, StreakStatus, u8) {
    if now < day.isha_end {
        let eval = evaluate_live_streak(day, outcomes, day_record, now);
        return (eval.active_streak, eval.streak_status, eval.week_prior_count);
    }

    let d = day.prayer_date;
    let active_streak = streak_ending_at(d, outcomes);
    let streak_status = if active_streak > 0 {
        StreakStatus::Active
    } else {
        StreakStatus::Inactive
    };
    let wk_prior = week_prior(d, outcomes);
    (active_streak, streak_status, wk_prior)
}

pub fn build_user_streak_summary(
    active_day: &ActivePrayerDay,
    outcomes: &HashMap<NaiveDate, RawDayOutcome>,
    day_records: &HashMap<NaiveDate, PrayerDayRecord>,
    user_created_local_date: Option<NaiveDate>,
    now: DateTime<Utc>,
) -> UserStreakSummaryDto {
    let d = active_day.prayer_date;
    let eval = evaluate_live_streak(active_day, outcomes, day_records.get(&d), now);

    let ws = week_start(d);
    let we = week_end(d);

    let mut week_days = Vec::with_capacity(7);
    for offset in 0..7 {
        let day_date = ws + Duration::days(offset);
        let rec = day_records.get(&day_date);
        let logged_count = rec.map(|r| r.logged_count).unwrap_or(0);
        let on_time_count = rec.map(|r| r.on_time_count).unwrap_or(0);
        let late_count = rec.map(|r| r.late_count).unwrap_or(0);
        let same_day_count = rec.map(|r| r.same_day_count).unwrap_or(0);
        let isha_logged = rec.map(|r| r.isha_logged).unwrap_or(false);

        let status = if day_date == d {
            eval.active_day_status
        } else if day_date > d {
            WeekDayStatus::Upcoming
        } else if outcomes.get(&day_date) == Some(&RawDayOutcome::Completed) {
            WeekDayStatus::Completed
        } else if is_effectively_preserved(day_date, outcomes) {
            WeekDayStatus::Preserved
        } else if user_created_local_date
            .map(|created| day_date < created)
            .unwrap_or(false)
            && logged_count == 0
        {
            WeekDayStatus::BeforeSignup
        } else {
            WeekDayStatus::Missed
        };

        week_days.push(StreakWeekDayDto {
            date: day_date.format("%Y-%m-%d").to_string(),
            weekday: weekday_key(day_date.weekday()).to_string(),
            status,
            logged_count,
            on_time_count,
            late_count,
            same_day_count,
            isha_logged,
            is_active_prayer_day: day_date == d,
        });
    }

    let week_completed_days = week_days
        .iter()
        .filter(|w| w.status == WeekDayStatus::Completed)
        .count() as u8;
    let week_preserved_days = week_days
        .iter()
        .filter(|w| w.status == WeekDayStatus::Preserved)
        .count() as u8;

    UserStreakSummaryDto {
        active_streak: eval.active_streak,
        streak_status: eval.streak_status,
        streak_at_risk: eval.streak_at_risk,
        active_prayer_date: d.format("%Y-%m-%d").to_string(),
        active_day_completed: eval.active_day_completed,
        active_day_preserved: eval.active_day_preserved,
        active_day_isha_logged: eval.active_day_isha_logged,
        active_day_isha_start: eval.active_day_isha_start.to_rfc3339(),
        active_day_isha_end: eval.active_day_isha_end.to_rfc3339(),
        at_risk_window_minutes: AT_RISK_WINDOW_MINUTES,
        week_start: ws.format("%Y-%m-%d").to_string(),
        week_end: we.format("%Y-%m-%d").to_string(),
        week_completed_days,
        week_preserved_days,
        week_streak_days: eval.week_streak_days,
        week_days,
    }
}

/// Recomputes and upserts (or deletes if empty) the `user_prayer_days` projection row
/// for `(user_id, prayer_date)` from `prayer_logs` inside the caller's transaction.
pub fn recompute_user_prayer_day(
    conn: &Connection,
    user_id: &str,
    prayer_date: NaiveDate,
    isha_window_end: DateTime<Utc>,
    now: DateTime<Utc>,
) -> Result<Option<PrayerDayRecord>, AppError> {
    let date_str = prayer_date.format("%Y-%m-%d").to_string();

    let logs: Vec<(String, String, i64)> = {
        let mut stmt = conn.prepare(
            "SELECT prayer, prayed_at, is_late
             FROM prayer_logs
             WHERE user_id = ?1 AND prayer_date = ?2",
        )?;
        let rows = stmt.query_map(rusqlite::params![user_id, date_str], |row| {
            Ok((
                row.get::<_, String>(0)?,
                row.get::<_, String>(1)?,
                row.get::<_, i64>(2)?,
            ))
        })?;
        rows.collect::<Result<Vec<_>, _>>()?
    };

    if logs.is_empty() {
        conn.execute(
            "DELETE FROM user_prayer_days WHERE user_id = ?1 AND prayer_date = ?2",
            rusqlite::params![user_id, date_str],
        )?;
        return Ok(None);
    }

    let mut logged_count: u8 = 0;
    let mut on_time_count: u8 = 0;
    let mut late_count: u8 = 0;
    let mut same_day_count: u8 = 0;
    let mut isha_logged = false;

    for (prayer_str, prayed_at_str, is_late_int) in logs {
        logged_count = logged_count.saturating_add(1);
        let is_late = is_late_int != 0;
        if is_late {
            late_count = late_count.saturating_add(1);
        } else {
            on_time_count = on_time_count.saturating_add(1);
        }
        if PrayerName::parse(&prayer_str) == Some(PrayerName::Isha) {
            isha_logged = true;
        }
        if let Ok(prayed_at) =
            DateTime::parse_from_rfc3339(&prayed_at_str).map(|dt| dt.with_timezone(&Utc))
        {
            if is_same_prayer_day_log(is_late, prayed_at, isha_window_end) {
                same_day_count = same_day_count.saturating_add(1);
            }
        }
    }

    let is_completed = logged_count == 5 && late_count == 0;
    let is_preserved = same_day_count == 5 && late_count > 0;

    let existing_completed_at: Option<String> = conn
        .query_row(
            "SELECT completed_at FROM user_prayer_days WHERE user_id = ?1 AND prayer_date = ?2",
            rusqlite::params![user_id, date_str],
            |row| row.get(0),
        )
        .optional()?
        .flatten();

    let now_str = now.to_rfc3339();
    let completed_at = if is_completed {
        existing_completed_at.or_else(|| Some(now_str.clone()))
    } else {
        None
    };
    let isha_window_end_str = isha_window_end.to_rfc3339();

    conn.execute(
        "INSERT INTO user_prayer_days (
            user_id, prayer_date, logged_count, on_time_count, late_count,
            same_day_count, isha_logged, is_completed, is_preserved,
            completed_at, isha_window_end, updated_at
         ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12)
         ON CONFLICT(user_id, prayer_date) DO UPDATE SET
            logged_count = excluded.logged_count,
            on_time_count = excluded.on_time_count,
            late_count = excluded.late_count,
            same_day_count = excluded.same_day_count,
            isha_logged = excluded.isha_logged,
            is_completed = excluded.is_completed,
            is_preserved = excluded.is_preserved,
            completed_at = excluded.completed_at,
            isha_window_end = excluded.isha_window_end,
            updated_at = excluded.updated_at",
        rusqlite::params![
            user_id,
            date_str,
            i64::from(logged_count),
            i64::from(on_time_count),
            i64::from(late_count),
            i64::from(same_day_count),
            if isha_logged { 1i64 } else { 0i64 },
            if is_completed { 1i64 } else { 0i64 },
            if is_preserved { 1i64 } else { 0i64 },
            completed_at,
            isha_window_end_str,
            now_str,
        ],
    )?;

    Ok(Some(PrayerDayRecord {
        prayer_date,
        logged_count,
        on_time_count,
        late_count,
        same_day_count,
        isha_logged,
        is_completed,
        is_preserved,
        isha_window_end: isha_window_end_str,
    }))
}

/// Returns effective `(day_completed, day_preserved)` for `(user_id, date)`, respecting
/// the rule that a second consecutive preserved day cannot hold the streak.
pub fn load_day_effective_flags(
    conn: &Connection,
    user_id: &str,
    date: NaiveDate,
) -> Result<(bool, bool), AppError> {
    let date_str = date.format("%Y-%m-%d").to_string();
    let curr: Option<(i64, i64)> = conn
        .query_row(
            "SELECT is_completed, is_preserved
             FROM user_prayer_days
             WHERE user_id = ?1 AND prayer_date = ?2",
            rusqlite::params![user_id, date_str],
            |row| Ok((row.get(0)?, row.get(1)?)),
        )
        .optional()?;

    let (raw_completed, raw_preserved) = curr
        .map(|(c, p)| (c != 0, p != 0))
        .unwrap_or((false, false));

    if !raw_preserved {
        return Ok((raw_completed, false));
    }

    let prev_preserved = match date.pred_opt() {
        Some(prev) => {
            let prev_str = prev.format("%Y-%m-%d").to_string();
            conn.query_row(
                "SELECT is_preserved FROM user_prayer_days WHERE user_id = ?1 AND prayer_date = ?2",
                rusqlite::params![user_id, prev_str],
                |row| row.get::<_, i64>(0),
            )
            .optional()?
            .map(|p| p != 0)
            .unwrap_or(false)
        }
        None => false,
    };

    Ok((raw_completed, raw_preserved && !prev_preserved))
}

/// Loads all needed projection rows for `user_id` and builds the personal `UserStreakSummaryDto`.
pub fn load_user_streak_summary(
    conn: &Connection,
    user_id: &str,
    loc: &UserLocationDto,
    now: DateTime<Utc>,
) -> Result<UserStreakSummaryDto, AppError> {
    let active_day = resolve_active_prayer_day(loc, now)?;
    let tz: chrono_tz::Tz = loc
        .timezone
        .parse()
        .map_err(|_| AppError::Internal("Stored timezone is invalid".to_string()))?;

    let created_at_str: Option<String> = conn
        .query_row(
            "SELECT created_at FROM users WHERE id = ?1",
            rusqlite::params![user_id],
            |row| row.get(0),
        )
        .optional()?;
    let user_created_local_date = created_at_str
        .as_deref()
        .and_then(|s| DateTime::parse_from_rfc3339(s).ok())
        .map(|dt| dt.with_timezone(&tz).date_naive());

    let ws = week_start(active_day.prayer_date);
    let we = week_end(active_day.prayer_date);
    let ws_str = ws.format("%Y-%m-%d").to_string();
    let we_str = we.format("%Y-%m-%d").to_string();

    let mut stmt = conn.prepare(
        "SELECT prayer_date, logged_count, on_time_count, late_count,
                same_day_count, isha_logged, is_completed, is_preserved, isha_window_end
         FROM user_prayer_days
         WHERE user_id = ?1
           AND (same_day_count = 5 OR (prayer_date >= ?2 AND prayer_date <= ?3))",
    )?;
    let rows = stmt.query_map(rusqlite::params![user_id, ws_str, we_str], |row| {
        Ok((
            row.get::<_, String>(0)?,
            row.get::<_, i64>(1)?,
            row.get::<_, i64>(2)?,
            row.get::<_, i64>(3)?,
            row.get::<_, i64>(4)?,
            row.get::<_, i64>(5)?,
            row.get::<_, i64>(6)?,
            row.get::<_, i64>(7)?,
            row.get::<_, String>(8)?,
        ))
    })?;

    let mut outcomes = HashMap::new();
    let mut day_records = HashMap::new();
    for r in rows {
        let (
            date_str,
            logged_count,
            on_time_count,
            late_count,
            same_day_count,
            isha_logged,
            is_completed,
            is_preserved,
            isha_window_end,
        ) = r?;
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
            outcomes.insert(d, outcome);
        }
        day_records.insert(d, rec);
    }

    Ok(build_user_streak_summary(
        &active_day,
        &outcomes,
        &day_records,
        user_created_local_date,
        now,
    ))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::models::{CalculationMethodDto, MadhabDto};
    use chrono::TimeZone;

    fn d(y: i32, m: u32, day: u32) -> NaiveDate {
        NaiveDate::from_ymd_opt(y, m, day).unwrap()
    }

    fn amman_loc() -> UserLocationDto {
        UserLocationDto {
            latitude: 31.9500,
            longitude: 35.9450,
            timezone: "Asia/Amman".to_string(),
            calculation_method: CalculationMethodDto::JordanAwqaf,
            madhab: MadhabDto::Shafi,
        }
    }

    fn record(
        date: NaiveDate,
        logged: u8,
        on_time: u8,
        late: u8,
        same_day: u8,
        isha_logged: bool,
    ) -> PrayerDayRecord {
        PrayerDayRecord {
            prayer_date: date,
            logged_count: logged,
            on_time_count: on_time,
            late_count: late,
            same_day_count: same_day,
            isha_logged,
            is_completed: logged == 5 && late == 0,
            is_preserved: same_day == 5 && late > 0,
            isha_window_end: "2026-12-24T02:12:00Z".to_string(),
        }
    }

    #[test]
    fn same_day_log_predicate_handles_exact_boundaries() {
        let isha_end = Utc.with_ymd_and_hms(2026, 12, 24, 2, 12, 0).unwrap();
        // On-time prayer (including Isha at exact isha_end) -> same day
        assert!(is_same_prayer_day_log(false, isha_end, isha_end));
        assert!(is_same_prayer_day_log(
            false,
            isha_end - Duration::hours(12),
            isha_end
        ));
        // Late Fajr/Dhuhr/Asr/Maghrib strictly before next Fajr -> same day
        assert!(is_same_prayer_day_log(
            true,
            isha_end - Duration::seconds(1),
            isha_end
        ));
        // Late prayer at exact next Fajr or after -> later day (qada)
        assert!(!is_same_prayer_day_log(true, isha_end, isha_end));
        assert!(!is_same_prayer_day_log(
            true,
            isha_end + Duration::seconds(1),
            isha_end
        ));
    }

    #[test]
    fn weekly_multiplier_curve_matches_v3_defaults() {
        // Sun 1.0x -> Mon 1.5x -> Tue 1.6x -> Wed 1.7x -> Thu 1.8x -> Fri 1.9x -> Sat 2.0x
        let expected = [100, 150, 160, 170, 180, 190, 200];
        for (wk_prior, exp) in expected.iter().enumerate() {
            assert_eq!(weekly_multiplier_pct(wk_prior as u8, 150, 10), *exp);
        }
        assert_eq!(apply_multiplier(150, 170), 255);
        assert_eq!(apply_multiplier(100, 150), 150);
        // Half-up rounding: 33 * 150 = 4950 -> 49.5 -> 50
        assert_eq!(apply_multiplier(33, 150), 50);
    }

    #[test]
    fn backward_walk_handles_preserved_and_two_consecutive_preserved_breaks() {
        // 2026-12-20 is Sunday
        let sun = d(2026, 12, 20);
        let mon = d(2026, 12, 21);
        let tue = d(2026, 12, 22);
        let wed = d(2026, 12, 23);
        let thu = d(2026, 12, 24);
        let fri = d(2026, 12, 25);

        // 1. C, P, C -> unbroken (+2)
        let mut map = HashMap::from([
            (sun, RawDayOutcome::Completed),
            (mon, RawDayOutcome::Preserved),
            (tue, RawDayOutcome::Completed),
        ]);
        assert_eq!(streak_ending_at(tue, &map), 2);
        assert_eq!(week_prior(wed, &map), 2); // 1.6x
        assert_eq!(week_prior(tue, &map), 1); // Mon preserved held Sun's 1.5x!

        // 2. C, P, P, C -> 2nd P breaks -> only final C (1)
        map.clear();
        map.insert(sun, RawDayOutcome::Completed);
        map.insert(mon, RawDayOutcome::Preserved);
        map.insert(tue, RawDayOutcome::Preserved);
        map.insert(wed, RawDayOutcome::Completed);
        assert_eq!(streak_ending_at(wed, &map), 1);
        assert_eq!(week_prior(thu, &map), 1);
        assert_eq!(streak_ending_at(tue, &map), 0); // ending at 2nd P -> 0!
        assert_eq!(week_prior(wed, &map), 0); // 1.0x!
        assert!(is_effectively_preserved(mon, &map));
        assert!(!is_effectively_preserved(tue, &map));

        // 3. C, P, P, P, C -> 3 consecutive P -> only final C (1)
        map.clear();
        map.insert(sun, RawDayOutcome::Completed);
        map.insert(mon, RawDayOutcome::Preserved);
        map.insert(tue, RawDayOutcome::Preserved);
        map.insert(wed, RawDayOutcome::Preserved);
        map.insert(thu, RawDayOutcome::Completed);
        assert_eq!(streak_ending_at(thu, &map), 1);
        assert_eq!(streak_ending_at(wed, &map), 0);
        assert!(!is_effectively_preserved(tue, &map));
        assert!(!is_effectively_preserved(wed, &map));

        // 4. Alternating C, P, C, P, C -> unbroken (+3)
        map.clear();
        map.insert(sun, RawDayOutcome::Completed);
        map.insert(mon, RawDayOutcome::Preserved);
        map.insert(tue, RawDayOutcome::Completed);
        map.insert(wed, RawDayOutcome::Preserved);
        map.insert(thu, RawDayOutcome::Completed);
        assert_eq!(streak_ending_at(thu, &map), 3);
        assert_eq!(week_prior(fri, &map), 3);
        assert!(is_effectively_preserved(mon, &map));
        assert!(is_effectively_preserved(wed, &map));
    }

    #[test]
    fn cross_week_consecutive_preserved_breaks_streak_and_resets_multiplier() {
        let fri = d(2026, 12, 18);
        let sat = d(2026, 12, 19);
        let sun = d(2026, 12, 20);
        let mon = d(2026, 12, 21);

        // Fri=C, Sat=P, Sun=P -> breaks cross-week!
        let map = HashMap::from([
            (fri, RawDayOutcome::Completed),
            (sat, RawDayOutcome::Preserved),
            (sun, RawDayOutcome::Preserved),
        ]);
        assert_eq!(streak_ending_at(sat, &map), 1);
        assert_eq!(streak_ending_at(sun, &map), 0);
        assert_eq!(week_prior(mon, &map), 0);
        assert!(!is_effectively_preserved(sun, &map));

        // Fri=C, Sat=P, Sun=C -> unbroken cross-week!
        let map2 = HashMap::from([
            (fri, RawDayOutcome::Completed),
            (sat, RawDayOutcome::Preserved),
            (sun, RawDayOutcome::Completed),
        ]);
        assert_eq!(streak_ending_at(sun, &map2), 2);
        assert_eq!(week_prior(mon, &map2), 1); // 1.5x

        // 10-day streak ending Sat, Sun=P -> streak held at 10, Mon week_prior=0 (1.0x)
        let mut map3 = HashMap::new();
        for i in 0..10 {
            map3.insert(sat - Duration::days(i), RawDayOutcome::Completed);
        }
        map3.insert(sun, RawDayOutcome::Preserved);
        assert_eq!(streak_ending_at(sun, &map3), 10);
        assert_eq!(week_prior(mon, &map3), 0);
        assert!(is_effectively_preserved(sun, &map3));
    }

    #[test]
    fn post_midnight_isha_and_sunday_fajr_week_rollover() {
        let loc = amman_loc();
        let tz: chrono_tz::Tz = "Asia/Amman".parse().unwrap();
        let sat = d(2026, 12, 19);
        let sun = d(2026, 12, 20);

        let sat_windows = compute_day_windows(
            loc.latitude,
            loc.longitude,
            tz,
            loc.calculation_method,
            loc.madhab,
            sat,
        )
        .unwrap();
        let sat_isha_end = sat_windows[4].window_end; // Sunday Fajr!

        // 30 minutes before Sunday Fajr (local time is Sunday early AM, still Saturday's Isha!)
        let before_sun_fajr = sat_isha_end - Duration::minutes(30);
        assert_eq!(before_sun_fajr.with_timezone(&tz).date_naive(), sun);
        let active_before = resolve_active_prayer_day(&loc, before_sun_fajr).unwrap();
        assert_eq!(active_before.prayer_date, sat);
        assert_eq!(active_before.isha_end, sat_isha_end);
        assert_eq!(week_start(active_before.prayer_date), d(2026, 12, 13));

        // Exact instant of Sunday Fajr -> flips to Sunday and fresh Sun-Sat week!
        let active_at_fajr = resolve_active_prayer_day(&loc, sat_isha_end).unwrap();
        assert_eq!(active_at_fajr.prayer_date, sun);
        assert_eq!(week_start(active_at_fajr.prayer_date), sun);
    }

    #[test]
    fn live_evaluation_at_risk_suppression_and_second_consecutive_preserved() {
        let loc = amman_loc();
        let tz: chrono_tz::Tz = "Asia/Amman".parse().unwrap();
        let sun = d(2026, 12, 20);
        let mon = d(2026, 12, 21);
        let tue = d(2026, 12, 22);
        let wed = d(2026, 12, 23);

        let wed_windows = compute_day_windows(
            loc.latitude,
            loc.longitude,
            tz,
            loc.calculation_method,
            loc.madhab,
            wed,
        )
        .unwrap();
        let active_wed = ActivePrayerDay {
            prayer_date: wed,
            isha_start: wed_windows[4].window_start,
            isha_end: wed_windows[4].window_end,
            windows: wed_windows,
        };

        // Scenario A: Sun=C, Mon=C, Tue=C; Wed has 4/5 (Fajr-Maghrib logged, Isha unlogged), 42m before Fajr -> AtRisk!
        let outcomes_ccc = HashMap::from([
            (sun, RawDayOutcome::Completed),
            (mon, RawDayOutcome::Completed),
            (tue, RawDayOutcome::Completed),
        ]);
        let wed_rec_4 = record(wed, 4, 4, 0, 4, false);
        let now_42m_left = active_wed.isha_end - Duration::minutes(42);
        let eval_risk = evaluate_live_streak(&active_wed, &outcomes_ccc, Some(&wed_rec_4), now_42m_left);
        assert_eq!(eval_risk.active_streak, 3);
        assert_eq!(eval_risk.streak_status, StreakStatus::AtRisk);
        assert!(eval_risk.streak_at_risk);
        assert_eq!(eval_risk.active_day_status, WeekDayStatus::AtRisk);

        // Even if Isha IS logged while Asr is still unlogged (same_day_count == 4 < 5), still AtRisk in final 60m!
        let wed_rec_isha_logged_asr_missing = record(wed, 4, 4, 0, 4, true);
        let eval_risk_missing_asr = evaluate_live_streak(
            &active_wed,
            &outcomes_ccc,
            Some(&wed_rec_isha_logged_asr_missing),
            now_42m_left,
        );
        assert_eq!(eval_risk_missing_asr.active_streak, 3);
        assert!(eval_risk_missing_asr.streak_at_risk);
        assert_eq!(eval_risk_missing_asr.active_day_status, WeekDayStatus::AtRisk);

        // Outside final 60m (90m before Fajr) -> InProgress / Active, NOT AtRisk
        let now_90m_left = active_wed.isha_end - Duration::minutes(90);
        let eval_early = evaluate_live_streak(&active_wed, &outcomes_ccc, Some(&wed_rec_4), now_90m_left);
        assert_eq!(eval_early.streak_status, StreakStatus::Active);
        assert!(!eval_early.streak_at_risk);
        assert_eq!(eval_early.active_day_status, WeekDayStatus::InProgress);

        // Scenario B: Sun=C, Mon=C, Tue=P (yesterday was Preserved!); Wed has 1 late prayer + 3 on-time (same_day=4)
        // in final 60m -> doomed 2nd consecutive late day -> suppress AtRisk!
        let outcomes_ccp = HashMap::from([
            (sun, RawDayOutcome::Completed),
            (mon, RawDayOutcome::Completed),
            (tue, RawDayOutcome::Preserved),
        ]);
        let wed_rec_doomed = record(wed, 4, 3, 1, 4, false);
        let eval_suppressed = evaluate_live_streak(
            &active_wed,
            &outcomes_ccp,
            Some(&wed_rec_doomed),
            now_42m_left,
        );
        assert_eq!(eval_suppressed.active_streak, 2); // quietly held until Isha ends
        assert_eq!(eval_suppressed.streak_status, StreakStatus::Active);
        assert!(!eval_suppressed.streak_at_risk);
        assert_eq!(eval_suppressed.active_day_status, WeekDayStatus::InProgress);

        // And once 5th prayer is logged on Wed (making raw is_preserved=true, 2nd consecutive P):
        // Do NOT mark active_day_preserved=true; stay quietly InProgress until isha_end rollover!
        let wed_rec_2nd_p = record(wed, 5, 4, 1, 5, true);
        let eval_2nd_p = evaluate_live_streak(
            &active_wed,
            &outcomes_ccp,
            Some(&wed_rec_2nd_p),
            now_42m_left,
        );
        assert_eq!(eval_2nd_p.active_streak, 2);
        assert!(!eval_2nd_p.active_day_preserved);
        assert_eq!(eval_2nd_p.active_day_status, WeekDayStatus::InProgress);
        assert!(!eval_2nd_p.streak_at_risk);

        // Once isha_end passes -> Thu becomes active day -> streak breaks to 0 and Wed shows Missed!
        let mut outcomes_with_wed = outcomes_ccp.clone();
        outcomes_with_wed.insert(wed, RawDayOutcome::Preserved);
        let thu = d(2026, 12, 24);
        let thu_windows = compute_day_windows(
            loc.latitude,
            loc.longitude,
            tz,
            loc.calculation_method,
            loc.madhab,
            thu,
        )
        .unwrap();
        let active_thu = ActivePrayerDay {
            prayer_date: thu,
            isha_start: thu_windows[4].window_start,
            isha_end: thu_windows[4].window_end,
            windows: thu_windows,
        };
        let mut records_with_wed = HashMap::new();
        records_with_wed.insert(wed, wed_rec_2nd_p);
        let summary_thu = build_user_streak_summary(
            &active_thu,
            &outcomes_with_wed,
            &records_with_wed,
            Some(sun),
            active_thu.windows[0].window_start + Duration::minutes(10),
        );
        assert_eq!(summary_thu.active_streak, 0);
        assert_eq!(summary_thu.streak_status, StreakStatus::Inactive);
        assert_eq!(summary_thu.week_days[2].status, WeekDayStatus::Preserved); // Tue
        assert_eq!(summary_thu.week_days[3].status, WeekDayStatus::Missed); // Wed (2nd consecutive P!)
        assert_eq!(summary_thu.week_preserved_days, 1);
    }

    #[test]
    fn evaluate_streak_as_of_handles_closed_historical_days_and_open_western_days() {
        let loc = amman_loc();
        let tz: chrono_tz::Tz = loc.timezone.parse().unwrap();
        let sun = d(2026, 12, 20);
        let mon = d(2026, 12, 21);
        let tue = d(2026, 12, 22);
        let wed = d(2026, 12, 23);
        let thu = d(2026, 12, 24);
        let fri = d(2026, 12, 25);

        let build_day = |date: NaiveDate| {
            let windows = compute_day_windows(
                loc.latitude,
                loc.longitude,
                tz,
                loc.calculation_method,
                loc.madhab,
                date,
            )
            .unwrap();
            ActivePrayerDay {
                prayer_date: date,
                isha_start: windows[4].window_start,
                isha_end: windows[4].window_end,
                windows,
            }
        };

        // Outcomes: Sun C, Mon C, Tue P, Wed C, Thu missed (None), Fri C
        let outcomes = HashMap::from([
            (sun, RawDayOutcome::Completed),
            (mon, RawDayOutcome::Completed),
            (tue, RawDayOutcome::Preserved),
            (wed, RawDayOutcome::Completed),
            (fri, RawDayOutcome::Completed),
        ]);
        let far_future_now = Utc.with_ymd_and_hms(2026, 12, 29, 12, 0, 0).unwrap();

        // Wed Dec 23 (closed): streak = 3 (Sun+Mon+Wed across Tue P), week_prior = 2, ignores Thu miss & Fri!
        assert_eq!(
            evaluate_streak_as_of(&build_day(wed), &outcomes, None, far_future_now),
            (3, StreakStatus::Active, 2)
        );
        // Tue Dec 22 (closed Preserved): holds streak = 2, week_prior = 2
        assert_eq!(
            evaluate_streak_as_of(&build_day(tue), &outcomes, None, far_future_now),
            (2, StreakStatus::Active, 2)
        );
        // Thu Dec 24 (closed Missed): streak = 0, Inactive (ignores Fri C!)
        assert_eq!(
            evaluate_streak_as_of(&build_day(thu), &outcomes, None, far_future_now),
            (0, StreakStatus::Inactive, 3)
        );
        // Fri Dec 25 (closed Completed after Thu miss): streak = 1, Active, week_prior = 0
        assert_eq!(
            evaluate_streak_as_of(&build_day(fri), &outcomes, None, far_future_now),
            (1, StreakStatus::Active, 0)
        );

        // 2nd consecutive Preserved breaks streak once closed
        let mut outcomes_2p = outcomes.clone();
        outcomes_2p.insert(wed, RawDayOutcome::Preserved);
        assert_eq!(
            evaluate_streak_as_of(&build_day(wed), &outcomes_2p, None, far_future_now),
            (0, StreakStatus::Inactive, 2)
        );

        // When `now < day.isha_end` (still open in western tz), delegates to live streak (AtRisk!)
        let thu_day = build_day(thu);
        let at_risk_now = thu_day.isha_end - Duration::minutes(30);
        let thu_partial = record(thu, 3, 3, 0, 3, false);
        assert_eq!(
            evaluate_streak_as_of(&thu_day, &outcomes, Some(&thu_partial), at_risk_now),
            (3, StreakStatus::AtRisk, 3)
        );
    }
}
