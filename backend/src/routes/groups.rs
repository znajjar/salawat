use axum::{
    extract::{Path, State},
    http::StatusCode,
    Json,
};
use chrono::{Duration, Utc};
use rand::Rng;
use rusqlite::{Connection, OptionalExtension};
use serde::Deserialize;
use uuid::Uuid;

use crate::auth::AuthUser;
use crate::error::AppError;
use crate::models::{
    CalculationMethodDto, GroupDetailDto, GroupScoringConfig, GroupSummaryDto, InviteDto,
    InvitePreviewDto, LeaveGroupResponse, MadhabDto, MemberDto, MemberLocationDto,
};
use crate::routes::AppState;

const INVITE_ALPHABET: &[u8] = b"ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

#[derive(Deserialize)]
pub struct CreateGroupRequest {
    pub name: String,
    pub latitude: f64,
    pub longitude: f64,
    pub timezone: String,
    pub calculation_method: CalculationMethodDto,
    pub madhab: MadhabDto,
    pub scoring_config: Option<GroupScoringConfig>,
}

#[derive(Deserialize)]
pub struct UpdateGroupRequest {
    pub name: Option<String>,
    pub latitude: Option<f64>,
    pub longitude: Option<f64>,
    pub timezone: Option<String>,
    pub calculation_method: Option<CalculationMethodDto>,
    pub madhab: Option<MadhabDto>,
}

#[derive(Deserialize)]
pub struct UpdateMyLocationRequest {
    pub latitude: f64,
    pub longitude: f64,
    pub timezone: String,
    pub calculation_method: CalculationMethodDto,
    pub madhab: MadhabDto,
}

#[derive(Deserialize)]
pub struct CreateInviteRequest {
    pub expires_in_hours: Option<i64>,
    pub max_uses: Option<i64>,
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

pub fn require_member_role(
    conn: &Connection,
    group_id: &str,
    user_id: &str,
) -> Result<String, AppError> {
    let exists: Option<String> = conn
        .query_row(
            "SELECT id FROM groups WHERE id = ?1",
            rusqlite::params![group_id],
            |row| row.get(0),
        )
        .optional()?;
    if exists.is_none() {
        return Err(AppError::NotFound("Group not found".to_string()));
    }

    conn.query_row(
        "SELECT role FROM group_members WHERE group_id = ?1 AND user_id = ?2",
        rusqlite::params![group_id, user_id],
        |row| row.get(0),
    )
    .optional()?
    .ok_or_else(|| AppError::Forbidden("You are not a member of this group".to_string()))
}

pub fn require_admin_role(
    conn: &Connection,
    group_id: &str,
    user_id: &str,
) -> Result<(), AppError> {
    let role = require_member_role(conn, group_id, user_id)?;
    if role != "admin" {
        return Err(AppError::Forbidden(
            "Only group admins can perform this action".to_string(),
        ));
    }
    Ok(())
}

pub fn load_group_detail(
    conn: &Connection,
    group_id: &str,
    user_id: &str,
) -> Result<GroupDetailDto, AppError> {
    let my_role = require_member_role(conn, group_id, user_id)?;

    let (id, name, latitude, longitude, timezone, method_str, madhab_str, scoring_json): (
        String,
        String,
        f64,
        f64,
        String,
        String,
        String,
        String,
    ) = conn.query_row(
        "SELECT id, name, latitude, longitude, timezone, calculation_method, madhab, scoring_config_json
         FROM groups WHERE id = ?1",
        rusqlite::params![group_id],
        |row| {
            Ok((
                row.get(0)?,
                row.get(1)?,
                row.get(2)?,
                row.get(3)?,
                row.get(4)?,
                row.get(5)?,
                row.get(6)?,
                row.get(7)?,
            ))
        },
    )?;

    let calculation_method = CalculationMethodDto::parse(&method_str)
        .ok_or_else(|| AppError::Internal("Stored calculation_method invalid".to_string()))?;
    let madhab = MadhabDto::parse(&madhab_str)
        .ok_or_else(|| AppError::Internal("Stored madhab invalid".to_string()))?;
    let scoring_config: GroupScoringConfig = serde_json::from_str(&scoring_json)?;

    let mut stmt = conn.prepare(
        "SELECT u.id, u.display_name, u.email, u.avatar_url, gm.role, gm.joined_at,
                gm.latitude, gm.longitude, gm.timezone, gm.calculation_method, gm.madhab
         FROM group_members gm
         JOIN users u ON u.id = gm.user_id
         WHERE gm.group_id = ?1
         ORDER BY CASE gm.role WHEN 'admin' THEN 0 ELSE 1 END, gm.joined_at ASC",
    )?;
    let member_rows = stmt.query_map(rusqlite::params![group_id], |row| {
        Ok((
            row.get::<_, String>(0)?,
            row.get::<_, String>(1)?,
            row.get::<_, Option<String>>(2)?,
            row.get::<_, Option<String>>(3)?,
            row.get::<_, String>(4)?,
            row.get::<_, String>(5)?,
            row.get::<_, Option<f64>>(6)?,
            row.get::<_, Option<f64>>(7)?,
            row.get::<_, Option<String>>(8)?,
            row.get::<_, Option<String>>(9)?,
            row.get::<_, Option<String>>(10)?,
        ))
    })?;

    let mut members = Vec::new();
    let mut my_location = MemberLocationDto {
        uses_group_default: true,
        latitude,
        longitude,
        timezone: timezone.clone(),
        calculation_method,
        madhab,
    };

    for m in member_rows {
        let (
            m_user_id,
            display_name,
            email,
            avatar_url,
            role,
            joined_at,
            m_lat,
            m_lon,
            m_tz,
            m_method,
            m_madhab,
        ) = m?;
        let has_custom = m_lat.is_some()
            || m_lon.is_some()
            || m_tz.is_some()
            || m_method.is_some()
            || m_madhab.is_some();
        let effective_tz = m_tz.clone().unwrap_or_else(|| timezone.clone());

        if m_user_id == user_id {
            let eff_method = m_method
                .as_deref()
                .and_then(CalculationMethodDto::parse)
                .unwrap_or(calculation_method);
            let eff_madhab = m_madhab
                .as_deref()
                .and_then(MadhabDto::parse)
                .unwrap_or(madhab);
            my_location = MemberLocationDto {
                uses_group_default: !has_custom,
                latitude: m_lat.unwrap_or(latitude),
                longitude: m_lon.unwrap_or(longitude),
                timezone: effective_tz.clone(),
                calculation_method: eff_method,
                madhab: eff_madhab,
            };
        }

        members.push(MemberDto {
            user_id: m_user_id,
            display_name,
            email,
            avatar_url,
            role,
            joined_at,
            timezone: effective_tz,
            has_custom_location: has_custom,
        });
    }

    Ok(GroupDetailDto {
        id,
        name,
        latitude,
        longitude,
        timezone,
        calculation_method,
        madhab,
        scoring_config,
        my_role,
        my_location,
        members,
    })
}

pub async fn create_group(
    State(state): State<AppState>,
    auth: AuthUser,
    Json(body): Json<CreateGroupRequest>,
) -> Result<(StatusCode, Json<GroupDetailDto>), AppError> {
    let name = body.name.trim().to_string();
    if name.is_empty() {
        return Err(AppError::BadRequest("Group name cannot be empty".to_string()));
    }
    let tz = validate_location(body.latitude, body.longitude, &body.timezone)?;

    let scoring_config = body.scoring_config.unwrap_or_default();
    scoring_config
        .validate()
        .map_err(AppError::BadRequest)?;
    let scoring_json = serde_json::to_string(&scoring_config)?;

    let group_id = Uuid::new_v4().to_string();
    let now = Utc::now().to_rfc3339();

    let detail = state.db.with_conn(|conn| {
        conn.execute(
            "INSERT INTO groups (id, name, created_by, latitude, longitude, timezone, calculation_method, madhab, scoring_config_json, created_at)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10)",
            rusqlite::params![
                group_id,
                name,
                auth.user.id,
                body.latitude,
                body.longitude,
                tz.name(),
                body.calculation_method.as_str(),
                body.madhab.as_str(),
                scoring_json,
                now
            ],
        )?;

        // Creator is added as admin and competes like every other member.
        conn.execute(
            "INSERT INTO group_members (group_id, user_id, role, joined_at) VALUES (?1, ?2, 'admin', ?3)",
            rusqlite::params![group_id, auth.user.id, now],
        )?;

        load_group_detail(conn, &group_id, &auth.user.id)
    })?;

    Ok((StatusCode::CREATED, Json(detail)))
}

pub async fn list_groups(
    State(state): State<AppState>,
    auth: AuthUser,
) -> Result<Json<Vec<GroupSummaryDto>>, AppError> {
    let groups = state.db.with_conn(|conn| {
        let mut stmt = conn.prepare(
            "SELECT g.id, g.name, gm.role,
                    (SELECT COUNT(*) FROM group_members gm2 WHERE gm2.group_id = g.id) AS member_count,
                    COALESCE(gm.timezone, g.timezone),
                    COALESCE(gm.calculation_method, g.calculation_method),
                    COALESCE(gm.madhab, g.madhab)
             FROM group_members gm
             JOIN groups g ON g.id = gm.group_id
             WHERE gm.user_id = ?1
             ORDER BY g.created_at DESC",
        )?;

        let rows = stmt.query_map(rusqlite::params![auth.user.id], |row| {
            let method_str: String = row.get(5)?;
            let madhab_str: String = row.get(6)?;
            Ok((
                row.get::<_, String>(0)?,
                row.get::<_, String>(1)?,
                row.get::<_, String>(2)?,
                row.get::<_, i64>(3)?,
                row.get::<_, String>(4)?,
                method_str,
                madhab_str,
            ))
        })?;

        let mut list = Vec::new();
        for row in rows {
            let (id, name, role, member_count, timezone, method_str, madhab_str) = row?;
            let calculation_method = CalculationMethodDto::parse(&method_str)
                .unwrap_or(CalculationMethodDto::MuslimWorldLeague);
            let madhab = MadhabDto::parse(&madhab_str).unwrap_or(MadhabDto::Shafi);
            list.push(GroupSummaryDto {
                id,
                name,
                role,
                member_count,
                timezone,
                calculation_method,
                madhab,
            });
        }
        Ok(list)
    })?;

    Ok(Json(groups))
}

pub async fn get_group(
    State(state): State<AppState>,
    auth: AuthUser,
    Path(group_id): Path<String>,
) -> Result<Json<GroupDetailDto>, AppError> {
    let detail = state
        .db
        .with_conn(|conn| load_group_detail(conn, &group_id, &auth.user.id))?;
    Ok(Json(detail))
}

pub async fn update_group(
    State(state): State<AppState>,
    auth: AuthUser,
    Path(group_id): Path<String>,
    Json(body): Json<UpdateGroupRequest>,
) -> Result<Json<GroupDetailDto>, AppError> {
    let detail = state.db.with_conn(|conn| {
        require_admin_role(conn, &group_id, &auth.user.id)?;

        let (mut name, mut lat, mut lon, mut tz_str, mut method_str, mut madhab_str): (
            String,
            f64,
            f64,
            String,
            String,
            String,
        ) = conn.query_row(
            "SELECT name, latitude, longitude, timezone, calculation_method, madhab FROM groups WHERE id = ?1",
            rusqlite::params![group_id],
            |row| Ok((row.get(0)?, row.get(1)?, row.get(2)?, row.get(3)?, row.get(4)?, row.get(5)?)),
        )?;

        if let Some(new_name) = body.name {
            let trimmed = new_name.trim().to_string();
            if trimmed.is_empty() {
                return Err(AppError::BadRequest("Group name cannot be empty".to_string()));
            }
            name = trimmed;
        }
        if let Some(new_lat) = body.latitude {
            lat = new_lat;
        }
        if let Some(new_lon) = body.longitude {
            lon = new_lon;
        }
        if let Some(new_tz) = body.timezone {
            tz_str = new_tz;
        }
        let tz = validate_location(lat, lon, &tz_str)?;
        if let Some(new_method) = body.calculation_method {
            method_str = new_method.as_str().to_string();
        }
        if let Some(new_madhab) = body.madhab {
            madhab_str = new_madhab.as_str().to_string();
        }

        conn.execute(
            "UPDATE groups SET name = ?1, latitude = ?2, longitude = ?3, timezone = ?4, calculation_method = ?5, madhab = ?6
             WHERE id = ?7",
            rusqlite::params![name, lat, lon, tz.name(), method_str, madhab_str, group_id],
        )?;

        load_group_detail(conn, &group_id, &auth.user.id)
    })?;

    Ok(Json(detail))
}

pub async fn update_my_location(
    State(state): State<AppState>,
    auth: AuthUser,
    Path(group_id): Path<String>,
    Json(body): Json<UpdateMyLocationRequest>,
) -> Result<Json<GroupDetailDto>, AppError> {
    let tz = validate_location(body.latitude, body.longitude, &body.timezone)?;

    let detail = state.db.with_conn(|conn| {
        require_member_role(conn, &group_id, &auth.user.id)?;
        conn.execute(
            "UPDATE group_members
             SET latitude = ?1, longitude = ?2, timezone = ?3, calculation_method = ?4, madhab = ?5
             WHERE group_id = ?6 AND user_id = ?7",
            rusqlite::params![
                body.latitude,
                body.longitude,
                tz.name(),
                body.calculation_method.as_str(),
                body.madhab.as_str(),
                group_id,
                auth.user.id
            ],
        )?;
        load_group_detail(conn, &group_id, &auth.user.id)
    })?;

    Ok(Json(detail))
}

pub async fn reset_my_location(
    State(state): State<AppState>,
    auth: AuthUser,
    Path(group_id): Path<String>,
) -> Result<Json<GroupDetailDto>, AppError> {
    let detail = state.db.with_conn(|conn| {
        require_member_role(conn, &group_id, &auth.user.id)?;
        conn.execute(
            "UPDATE group_members
             SET latitude = NULL, longitude = NULL, timezone = NULL, calculation_method = NULL, madhab = NULL
             WHERE group_id = ?1 AND user_id = ?2",
            rusqlite::params![group_id, auth.user.id],
        )?;
        load_group_detail(conn, &group_id, &auth.user.id)
    })?;

    Ok(Json(detail))
}

pub async fn update_scoring(
    State(state): State<AppState>,
    auth: AuthUser,
    Path(group_id): Path<String>,
    Json(config): Json<GroupScoringConfig>,
) -> Result<Json<GroupDetailDto>, AppError> {
    config.validate().map_err(AppError::BadRequest)?;
    let scoring_json = serde_json::to_string(&config)?;

    let detail = state.db.with_conn(|conn| {
        require_admin_role(conn, &group_id, &auth.user.id)?;
        conn.execute(
            "UPDATE groups SET scoring_config_json = ?1 WHERE id = ?2",
            rusqlite::params![scoring_json, group_id],
        )?;
        load_group_detail(conn, &group_id, &auth.user.id)
    })?;

    Ok(Json(detail))
}

fn generate_invite_code() -> String {
    let mut rng = rand::thread_rng();
    (0..10)
        .map(|_| {
            let idx = rng.gen_range(0..INVITE_ALPHABET.len());
            INVITE_ALPHABET[idx] as char
        })
        .collect()
}

pub async fn create_invite(
    State(state): State<AppState>,
    auth: AuthUser,
    Path(group_id): Path<String>,
    body: Option<Json<CreateInviteRequest>>,
) -> Result<(StatusCode, Json<InviteDto>), AppError> {
    let body = body.map(|Json(b)| b).unwrap_or(CreateInviteRequest {
        expires_in_hours: Some(168),
        max_uses: None,
    });

    if let Some(hours) = body.expires_in_hours {
        if hours <= 0 {
            return Err(AppError::BadRequest(
                "expires_in_hours must be positive".to_string(),
            ));
        }
    }
    if let Some(max) = body.max_uses {
        if max <= 0 {
            return Err(AppError::BadRequest("max_uses must be positive".to_string()));
        }
    }

    let now = Utc::now();
    let expires_at = body
        .expires_in_hours
        .or(Some(168))
        .map(|h| (now + Duration::hours(h)).to_rfc3339());
    let code = generate_invite_code();

    state.db.with_conn(|conn| {
        require_admin_role(conn, &group_id, &auth.user.id)?;
        conn.execute(
            "INSERT INTO group_invites (code, group_id, created_by, expires_at, max_uses, uses, revoked, created_at)
             VALUES (?1, ?2, ?3, ?4, ?5, 0, 0, ?6)",
            rusqlite::params![
                code,
                group_id,
                auth.user.id,
                expires_at,
                body.max_uses,
                now.to_rfc3339()
            ],
        )?;
        Ok(())
    })?;

    let invite_base = state.config.effective_pwa_base_url();
    let encoded_server = url_encode(invite_base);
    let web_link = format!("{invite_base}/join/{code}");
    let app_link = format!("salawat://join?code={code}&server={encoded_server}");

    Ok((
        StatusCode::CREATED,
        Json(InviteDto {
            code,
            web_link,
            app_link,
            expires_at,
            max_uses: body.max_uses,
        }),
    ))
}

pub async fn preview_invite(
    State(state): State<AppState>,
    Path(code): Path<String>,
) -> Result<Json<InvitePreviewDto>, AppError> {
    let normalized = code.trim().to_ascii_uppercase();
    if normalized.is_empty() {
        return Err(AppError::NotFound("Invite not found".to_string()));
    }

    let now = Utc::now();
    let preview = state.db.with_conn(|conn| {
        let row: Option<(String, String, Option<String>, Option<i64>, i64, i64)> = conn
            .query_row(
                "SELECT gi.code, g.name, gi.expires_at, gi.max_uses, gi.uses, gi.revoked
                 FROM group_invites gi
                 JOIN groups g ON g.id = gi.group_id
                 WHERE UPPER(gi.code) = ?1",
                rusqlite::params![normalized],
                |r| {
                    Ok((
                        r.get(0)?,
                        r.get(1)?,
                        r.get(2)?,
                        r.get(3)?,
                        r.get(4)?,
                        r.get(5)?,
                    ))
                },
            )
            .optional()?;

        let (stored_code, group_name, expires_at, max_uses, uses, revoked) =
            row.ok_or_else(|| AppError::NotFound("Invite not found".to_string()))?;

        let expired = expires_at
            .as_deref()
            .and_then(|s| chrono::DateTime::parse_from_rfc3339(s).ok())
            .map(|dt| dt.with_timezone(&Utc) < now)
            .unwrap_or(false);
        let maxed = max_uses.map(|m| uses >= m).unwrap_or(false);

        let reason = if revoked != 0 {
            Some("revoked".to_string())
        } else if expired {
            Some("expired".to_string())
        } else if maxed {
            Some("max_uses".to_string())
        } else {
            None
        };

        Ok(InvitePreviewDto {
            code: stored_code,
            group_name,
            valid: reason.is_none(),
            reason,
        })
    })?;

    Ok(Json(preview))
}

pub async fn join_invite(
    State(state): State<AppState>,
    auth: AuthUser,
    Path(code): Path<String>,
) -> Result<Json<GroupDetailDto>, AppError> {
    let normalized = code.trim().to_ascii_uppercase();
    if normalized.is_empty() {
        return Err(AppError::BadRequest("Invite code is required".to_string()));
    }

    let now = Utc::now();

    let detail = state.db.with_conn(|conn| {
        let invite: Option<(String, Option<String>, Option<i64>, i64, i64)> = conn
            .query_row(
                "SELECT group_id, expires_at, max_uses, uses, revoked
                 FROM group_invites WHERE UPPER(code) = ?1",
                rusqlite::params![normalized],
                |row| Ok((row.get(0)?, row.get(1)?, row.get(2)?, row.get(3)?, row.get(4)?)),
            )
            .optional()?;

        let (group_id, expires_at, max_uses, uses, revoked) =
            invite.ok_or_else(|| AppError::NotFound("Invite link not found".to_string()))?;

        if revoked != 0 {
            return Err(AppError::BadRequest("Invite link has been revoked".to_string()));
        }

        if let Some(exp_str) = expires_at {
            if let Ok(exp_dt) = chrono::DateTime::parse_from_rfc3339(&exp_str) {
                if exp_dt.with_timezone(&Utc) < now {
                    return Err(AppError::BadRequest("Invite link has expired".to_string()));
                }
            }
        }

        let already_member: Option<String> = conn
            .query_row(
                "SELECT role FROM group_members WHERE group_id = ?1 AND user_id = ?2",
                rusqlite::params![group_id, auth.user.id],
                |row| row.get(0),
            )
            .optional()?;

        if already_member.is_none() {
            if let Some(max) = max_uses {
                if uses >= max {
                    return Err(AppError::Conflict(
                        "Invite link has reached its maximum uses".to_string(),
                    ));
                }
            }

            conn.execute(
                "INSERT INTO group_members (group_id, user_id, role, joined_at) VALUES (?1, ?2, 'member', ?3)",
                rusqlite::params![group_id, auth.user.id, now.to_rfc3339()],
            )?;
            conn.execute(
                "UPDATE group_invites SET uses = uses + 1 WHERE UPPER(code) = ?1",
                rusqlite::params![normalized],
            )?;
        }

        load_group_detail(conn, &group_id, &auth.user.id)
    })?;

    Ok(Json(detail))
}

pub async fn leave_group(
    State(state): State<AppState>,
    auth: AuthUser,
    Path(group_id): Path<String>,
) -> Result<Json<LeaveGroupResponse>, AppError> {
    let response = state.db.with_conn(|conn| {
        let tx = conn.unchecked_transaction()?;
        let my_role = require_member_role(&tx, &group_id, &auth.user.id)?;

        tx.execute(
            "DELETE FROM group_members WHERE group_id = ?1 AND user_id = ?2",
            rusqlite::params![group_id, auth.user.id],
        )?;
        tx.execute(
            "DELETE FROM sent_reminders WHERE group_id = ?1 AND user_id = ?2",
            rusqlite::params![group_id, auth.user.id],
        )?;

        let remaining_count: i64 = tx.query_row(
            "SELECT COUNT(*) FROM group_members WHERE group_id = ?1",
            rusqlite::params![group_id],
            |row| row.get(0),
        )?;

        if remaining_count == 0 {
            tx.execute(
                "DELETE FROM groups WHERE id = ?1",
                rusqlite::params![group_id],
            )?;
            tx.commit()?;
            return Ok(LeaveGroupResponse {
                ok: true,
                group_deleted: true,
                new_admin_user_id: None,
            });
        }

        let mut new_admin_user_id: Option<String> = None;
        if my_role == "admin" {
            let remaining_admins: i64 = tx.query_row(
                "SELECT COUNT(*) FROM group_members WHERE group_id = ?1 AND role = 'admin'",
                rusqlite::params![group_id],
                |row| row.get(0),
            )?;
            if remaining_admins == 0 {
                let next_admin: Option<String> = tx
                    .query_row(
                        "SELECT user_id FROM group_members
                         WHERE group_id = ?1
                         ORDER BY joined_at ASC, user_id ASC
                         LIMIT 1",
                        rusqlite::params![group_id],
                        |row| row.get(0),
                    )
                    .optional()?;
                if let Some(next_id) = next_admin {
                    tx.execute(
                        "UPDATE group_members SET role = 'admin' WHERE group_id = ?1 AND user_id = ?2",
                        rusqlite::params![group_id, next_id],
                    )?;
                    new_admin_user_id = Some(next_id);
                }
            }
        }

        tx.commit()?;
        Ok(LeaveGroupResponse {
            ok: true,
            group_deleted: false,
            new_admin_user_id,
        })
    })?;

    Ok(Json(response))
}

pub async fn kick_member(
    State(state): State<AppState>,
    auth: AuthUser,
    Path((group_id, target_user_id)): Path<(String, String)>,
) -> Result<Json<GroupDetailDto>, AppError> {
    let target_id = target_user_id.trim().to_string();
    if target_id.is_empty() {
        return Err(AppError::BadRequest("Member user_id is required".to_string()));
    }

    let detail = state.db.with_conn(|conn| {
        let tx = conn.unchecked_transaction()?;
        require_admin_role(&tx, &group_id, &auth.user.id)?;

        if target_id == auth.user.id {
            return Err(AppError::BadRequest(
                "You cannot kick yourself; leave the group instead".to_string(),
            ));
        }

        let target_role: Option<String> = tx
            .query_row(
                "SELECT role FROM group_members WHERE group_id = ?1 AND user_id = ?2",
                rusqlite::params![group_id, target_id],
                |row| row.get(0),
            )
            .optional()?;

        let role = target_role
            .ok_or_else(|| AppError::NotFound("Member not found in this group".to_string()))?;

        if role == "admin" {
            return Err(AppError::Forbidden(
                "Cannot kick another group admin".to_string(),
            ));
        }

        tx.execute(
            "DELETE FROM group_members WHERE group_id = ?1 AND user_id = ?2",
            rusqlite::params![group_id, target_id],
        )?;
        tx.execute(
            "DELETE FROM sent_reminders WHERE group_id = ?1 AND user_id = ?2",
            rusqlite::params![group_id, target_id],
        )?;

        let detail = load_group_detail(&tx, &group_id, &auth.user.id)?;
        tx.commit()?;
        Ok(detail)
    })?;

    Ok(Json(detail))
}

pub fn url_encode(input: &str) -> String {
    let mut out = String::with_capacity(input.len());
    for b in input.bytes() {
        match b {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'_' | b'.' | b'~' => {
                out.push(b as char);
            }
            _ => out.push_str(&format!("%{b:02X}")),
        }
    }
    out
}
