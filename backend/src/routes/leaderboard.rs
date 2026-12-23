use std::collections::{BTreeMap, HashMap};

use axum::{
    extract::{Path, Query, State},
    Json,
};
use chrono::{DateTime, Duration, NaiveDate, Utc};
use serde::Deserialize;

use crate::auth::{user_location_from_columns, AuthUser};
use crate::error::AppError;
use crate::models::{
    GroupScoringConfig, LeaderboardEntryDto, LeaderboardResponse, PrayerName, StreakStatus,
    UserLocationDto,
};
use crate::routes::groups::require_member_role;
use crate::routes::prayers::parse_month_bounds;
use crate::routes::AppState;
use crate::scoring::calculate_points;
use crate::streaks::{
    apply_multiplier, evaluate_live_streak, multiplier_pct_to_f64, resolve_active_prayer_day,
    week_prior, weekly_multiplier_pct, PrayerDayRecord, RawDayOutcome,
};

#[derive(Deserialize)]
pub struct LeaderboardQuery {
    pub month: Option<String>,
}

struct LoadedMember {
    user_id: String,
    display_name: String,
    avatar_url: Option<String>,
    role: String,
    location: Option<UserLocationDto>,
}

struct LoadedLog {
    user_id: String,
    prayer_date: String,
    prayer: String,
    prayed_at: String,
    window_start: String,
    window_end: String,
}

struct LoadedLeaderboardData {
    tz: chrono_tz::Tz,
    scoring: GroupScoringConfig,
    month_start: NaiveDate,
    month_end: NaiveDate,
    month_label: String,
    members: Vec<LoadedMember>,
    logs: Vec<LoadedLog>,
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
}

pub async fn get_leaderboard(
    State(state): State<AppState>,
    auth: AuthUser,
    Path(group_id): Path<String>,
    Query(query): Query<LeaderboardQuery>,
) -> Result<Json<LeaderboardResponse>, AppError> {
    let response = compute_leaderboard_at(
        &state,
        &auth.user.id,
        &group_id,
        query.month.as_deref(),
        Utc::now(),
    )?;
    Ok(Json(response))
}

/// Loads all required SQLite rows under a single short DB lock, then releases the mutex
/// before computing astronomical prayer windows, streaks, multipliers, and monthly scores.
pub fn compute_leaderboard_at(
    state: &AppState,
    requester_user_id: &str,
    group_id: &str,
    month: Option<&str>,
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

        let (month_start, month_end) = parse_month_bounds(month, tz)?;
        let start_str = month_start.format("%Y-%m-%d").to_string();
        let end_str = month_end.format("%Y-%m-%d").to_string();
        let month_label = month_start.format("%Y-%m").to_string();

        // Include ALL group members (admin + regular members) along with personal locations.
        let mut member_stmt = conn.prepare(
            "SELECT u.id, u.display_name, u.avatar_url, gm.role,
                    u.latitude, u.longitude, u.timezone, u.calculation_method, u.madhab
             FROM group_members gm
             JOIN users u ON u.id = gm.user_id
             WHERE gm.group_id = ?1",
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
            let location = user_location_from_columns(lat, lon, u_tz, method, madhab);
            members.push(LoadedMember {
                user_id,
                display_name,
                avatar_url,
                role,
                location,
            });
        }

        // Load monthly prayer logs (including pl.prayer_date for per-day weekly multiplier lookup).
        let mut logs_stmt = conn.prepare(
            "SELECT pl.user_id, pl.prayer_date, pl.prayer, pl.prayed_at, pl.window_start, pl.window_end
             FROM group_members gm
             JOIN prayer_logs pl ON pl.user_id = gm.user_id
             WHERE gm.group_id = ?1 AND pl.prayer_date >= ?2 AND pl.prayer_date < ?3",
        )?;
        let log_rows = logs_stmt.query_map(
            rusqlite::params![group_id, start_str, end_str],
            |row| {
                Ok(LoadedLog {
                    user_id: row.get(0)?,
                    prayer_date: row.get(1)?,
                    prayer: row.get(2)?,
                    prayed_at: row.get(3)?,
                    window_start: row.get(4)?,
                    window_end: row.get(5)?,
                })
            },
        )?;
        let mut logs = Vec::new();
        for row in log_rows {
            logs.push(row?);
        }

        // Single batch fetch of user_prayer_days covering unlimited Completed+Preserved chains
        // AND live active_prayer_date state across all timezones (even for historical ?month= queries).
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
               AND (upd.same_day_count = 5 OR upd.prayer_date >= ?2)
             ORDER BY upd.user_id, upd.prayer_date DESC",
        )?;
        let day_rows = days_stmt.query_map(rusqlite::params![group_id, live_cutoff_str], |row| {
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
        })?;

        let mut day_records_by_user: HashMap<String, HashMap<NaiveDate, PrayerDayRecord>> =
            HashMap::new();
        let mut outcomes_by_user: HashMap<String, HashMap<NaiveDate, RawDayOutcome>> =
            HashMap::new();

        for row in day_rows {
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

        Ok(LoadedLeaderboardData {
            tz,
            scoring,
            month_start,
            month_end,
            month_label,
            members,
            logs,
            day_records_by_user,
            outcomes_by_user,
        })
    })?;

    // Compute streaks, multipliers, prayer scores, and day bonuses outside the SQLite lock.
    let empty_outcomes: HashMap<NaiveDate, RawDayOutcome> = HashMap::new();
    let empty_records: HashMap<NaiveDate, PrayerDayRecord> = HashMap::new();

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

        // Full-day completion bonus ONLY on Completed (5/5 on-time) days in [month_start, month_end).
        let completed_days_count = outcomes
            .iter()
            .filter(|(&date, &outcome)| {
                outcome == RawDayOutcome::Completed
                    && date >= loaded.month_start
                    && date < loaded.month_end
            })
            .count() as i64;
        let day_completion_bonus_points =
            completed_days_count * i64::from(loaded.scoring.day_completion_bonus);

        // Live active total streak & weekly multiplier evaluated in member's own timezone/location.
        let (active_streak, streak_status, weekly_multiplier_pct_val) = match &member.location {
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
                    (eval.active_streak, eval.streak_status, live_mult_pct)
                }
                Err(err) => {
                    tracing::warn!(
                        user_id = %member.user_id,
                        ?err,
                        "Failed to resolve active prayer day for leaderboard member"
                    );
                    (0, StreakStatus::Inactive, 100)
                }
            },
            None => (0, StreakStatus::Inactive, 100),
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
            },
        );
    }

    // Score each monthly prayer log using that prayer_date's weekly multiplier.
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
        if window_end <= window_start {
            tracing::warn!(user_id = %log.user_id, prayer = %log.prayer, "Skipping log with invalid window bounds");
            continue;
        }

        let clamped_prayed_at = prayed_at.max(window_start);
        let rule = loaded.scoring.rule_for(prayer);
        let outcome = match calculate_points(
            rule,
            loaded.scoring.late_points,
            window_start,
            window_end,
            clamped_prayed_at,
        ) {
            Ok(o) => o,
            Err(err) => {
                tracing::warn!(user_id = %log.user_id, prayer = %log.prayer, error = %err, "Skipping unscorable prayer log");
                continue;
            }
        };

        let pts = if outcome.is_late {
            i64::from(outcome.points)
        } else {
            let outcomes = loaded
                .outcomes_by_user
                .get(&log.user_id)
                .unwrap_or(&empty_outcomes);
            let wk_prior = week_prior(prayer_date, outcomes);
            let mult_pct = weekly_multiplier_pct(
                wk_prior,
                loaded.scoring.streak_multiplier_start_pct,
                loaded.scoring.streak_multiplier_step_pct,
            );
            apply_multiplier(outcome.points, mult_pct)
        };

        entry.total_points += pts;
        entry.prayers_logged += 1;
        if outcome.is_late {
            entry.late_count += 1;
        } else {
            entry.on_time_count += 1;
        }
        if let Some(slot) = entry.per_prayer_points.get_mut(prayer.as_str()) {
            *slot += pts;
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
        .map(|(idx, m)| LeaderboardEntryDto {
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
        })
        .collect();

    let local_today = now.with_timezone(&loaded.tz).date_naive();
    let is_month_complete = local_today >= loaded.month_end;
    let winner_user_id = if entries.first().map(|e| e.total_points > 0).unwrap_or(false) {
        entries.first().map(|e| e.user_id.clone())
    } else {
        None
    };

    Ok(LeaderboardResponse {
        group_id: group_id.to_string(),
        month: loaded.month_label,
        timezone: loaded.tz.name().to_string(),
        is_month_complete,
        winner_user_id,
        entries,
    })
}
