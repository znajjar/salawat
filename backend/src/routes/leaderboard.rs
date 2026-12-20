use std::collections::{BTreeMap, HashMap};

use axum::{
    extract::{Path, Query, State},
    Json,
};
use chrono::{DateTime, Utc};
use serde::Deserialize;

use crate::auth::AuthUser;
use crate::error::AppError;
use crate::models::{GroupScoringConfig, LeaderboardEntryDto, LeaderboardResponse, PrayerName};
use crate::routes::groups::require_member_role;
use crate::routes::prayers::parse_month_bounds;
use crate::routes::AppState;
use crate::scoring::calculate_points;

#[derive(Deserialize)]
pub struct LeaderboardQuery {
    pub month: Option<String>,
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
}

pub async fn get_leaderboard(
    State(state): State<AppState>,
    auth: AuthUser,
    Path(group_id): Path<String>,
    Query(query): Query<LeaderboardQuery>,
) -> Result<Json<LeaderboardResponse>, AppError> {
    let response = state.db.with_conn(|conn| {
        require_member_role(conn, &group_id, &auth.user.id)?;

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
        let start_str = month_start.format("%Y-%m-%d").to_string();
        let end_str = month_end.format("%Y-%m-%d").to_string();
        let month_label = month_start.format("%Y-%m").to_string();

        // Include ALL group members (admin + regular members) so admin competes equally.
        let mut member_stmt = conn.prepare(
            "SELECT u.id, u.display_name, u.avatar_url, gm.role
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
            ))
        })?;

        let mut map: HashMap<String, MemberAccum> = HashMap::new();
        for row in member_rows {
            let (user_id, display_name, avatar_url, role) = row?;
            let mut per_prayer_points = BTreeMap::new();
            for p in PrayerName::ALL {
                per_prayer_points.insert(p.as_str().to_string(), 0);
            }
            map.insert(
                user_id.clone(),
                MemberAccum {
                    user_id,
                    display_name,
                    avatar_url,
                    role,
                    total_points: 0,
                    prayers_logged: 0,
                    on_time_count: 0,
                    late_count: 0,
                    per_prayer_points,
                },
            );
        }

        // Dynamically score all personal prayer logs for group members in [month_start, month_end)
        // using this group's scoring_config_json.
        let mut logs_stmt = conn.prepare(
            "SELECT pl.user_id, pl.prayer, pl.prayed_at, pl.window_start, pl.window_end
             FROM group_members gm
             JOIN prayer_logs pl ON pl.user_id = gm.user_id
             WHERE gm.group_id = ?1 AND pl.prayer_date >= ?2 AND pl.prayer_date < ?3",
        )?;
        let log_rows = logs_stmt.query_map(
            rusqlite::params![group_id, start_str, end_str],
            |row| {
                Ok((
                    row.get::<_, String>(0)?,
                    row.get::<_, String>(1)?,
                    row.get::<_, String>(2)?,
                    row.get::<_, String>(3)?,
                    row.get::<_, String>(4)?,
                ))
            },
        )?;

        for row in log_rows {
            let (user_id, prayer_str, prayed_at_str, window_start_str, window_end_str) = row?;
            let Some(entry) = map.get_mut(&user_id) else {
                continue;
            };
            let Some(prayer) = PrayerName::parse(&prayer_str) else {
                tracing::warn!(user_id = %user_id, prayer = %prayer_str, "Skipping log with unknown prayer name");
                continue;
            };
            let (Ok(prayed_at), Ok(window_start), Ok(window_end)) = (
                DateTime::parse_from_rfc3339(&prayed_at_str).map(|dt| dt.with_timezone(&Utc)),
                DateTime::parse_from_rfc3339(&window_start_str).map(|dt| dt.with_timezone(&Utc)),
                DateTime::parse_from_rfc3339(&window_end_str).map(|dt| dt.with_timezone(&Utc)),
            ) else {
                tracing::warn!(user_id = %user_id, prayer = %prayer_str, "Skipping log with unparseable timestamps");
                continue;
            };
            if window_end <= window_start {
                tracing::warn!(user_id = %user_id, prayer = %prayer_str, "Skipping log with invalid window bounds");
                continue;
            }

            let clamped_prayed_at = prayed_at.max(window_start);
            let rule = scoring.rule_for(prayer);
            let outcome = match calculate_points(
                rule,
                scoring.late_points,
                window_start,
                window_end,
                clamped_prayed_at,
            ) {
                Ok(o) => o,
                Err(err) => {
                    tracing::warn!(user_id = %user_id, prayer = %prayer_str, error = %err, "Skipping unscorable prayer log");
                    continue;
                }
            };

            let pts = i64::from(outcome.points);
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
                .then_with(|| a.display_name.to_lowercase().cmp(&b.display_name.to_lowercase()))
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
            })
            .collect();

        let local_today = Utc::now().with_timezone(&tz).date_naive();
        let is_month_complete = local_today >= month_end;
        let winner_user_id = if entries.first().map(|e| e.total_points > 0).unwrap_or(false) {
            entries.first().map(|e| e.user_id.clone())
        } else {
            None
        };

        Ok(LeaderboardResponse {
            group_id,
            month: month_label,
            timezone: tz.name().to_string(),
            is_month_complete,
            winner_user_id,
            entries,
        })
    })?;

    Ok(Json(response))
}
