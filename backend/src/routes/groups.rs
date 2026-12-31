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
    CalculationMethodDto, GroupDetailDto, GroupRole, GroupScoringConfig, GroupSummaryDto,
    InviteDto, InvitePreviewDto, LeaveGroupResponse, MadhabDto, MemberDto,
};
pub use crate::models::{CreateInviteRequest, UpdateMemberRoleRequest};
use crate::routes::AppState;

const INVITE_ALPHABET: &[u8] = b"ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

#[derive(Deserialize)]
pub struct CreateGroupRequest {
    pub name: String,
    pub timezone: Option<String>,
    pub scoring_config: Option<GroupScoringConfig>,
}

#[derive(Deserialize)]
pub struct UpdateGroupRequest {
    pub name: Option<String>,
    pub timezone: Option<String>,
}

fn validate_timezone(timezone: &str) -> Result<chrono_tz::Tz, AppError> {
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

fn clear_spectator_config_for_user(
    conn: &Connection,
    group_id: &str,
    user_id: &str,
) -> Result<(), AppError> {
    conn.execute(
        "DELETE FROM spectator_alert_settings WHERE group_id = ?1 AND user_id = ?2",
        rusqlite::params![group_id, user_id],
    )?;
    conn.execute(
        "DELETE FROM spectator_alert_muted_participants
         WHERE group_id = ?1 AND spectator_user_id = ?2",
        rusqlite::params![group_id, user_id],
    )?;
    Ok(())
}

fn clear_muted_entries_for_participant(
    conn: &Connection,
    group_id: &str,
    participant_user_id: &str,
) -> Result<(), AppError> {
    conn.execute(
        "DELETE FROM spectator_alert_muted_participants
         WHERE group_id = ?1 AND participant_user_id = ?2",
        rusqlite::params![group_id, participant_user_id],
    )?;
    Ok(())
}

pub fn load_group_detail(
    conn: &Connection,
    group_id: &str,
    user_id: &str,
) -> Result<GroupDetailDto, AppError> {
    let my_role = require_member_role(conn, group_id, user_id)?;

    let (id, name, timezone, scoring_json): (String, String, String, String) = conn.query_row(
        "SELECT id, name, timezone, scoring_config_json
         FROM groups WHERE id = ?1",
        rusqlite::params![group_id],
        |row| Ok((row.get(0)?, row.get(1)?, row.get(2)?, row.get(3)?)),
    )?;

    let scoring_config: GroupScoringConfig = serde_json::from_str(&scoring_json)?;

    let mut stmt = conn.prepare(
        "SELECT u.id, u.display_name, u.email, u.avatar_url, gm.role, gm.joined_at, u.timezone
         FROM group_members gm
         JOIN users u ON u.id = gm.user_id
         WHERE gm.group_id = ?1
         ORDER BY CASE gm.role WHEN 'admin' THEN 0 WHEN 'member' THEN 1 ELSE 2 END, gm.joined_at ASC",
    )?;
    let is_spectator_caller = my_role == GroupRole::Spectator.as_str();
    let member_rows = stmt.query_map(rusqlite::params![group_id], |row| {
        let member_user_id: String = row.get(0)?;
        let raw_email: Option<String> = row.get(2)?;
        let email = if is_spectator_caller && member_user_id != user_id {
            None
        } else {
            raw_email
        };
        Ok(MemberDto {
            user_id: member_user_id,
            display_name: row.get(1)?,
            email,
            avatar_url: row.get(3)?,
            role: row.get(4)?,
            joined_at: row.get(5)?,
            timezone: row.get(6)?,
        })
    })?;

    let mut members = Vec::new();
    for m in member_rows {
        members.push(m?);
    }

    Ok(GroupDetailDto {
        id,
        name,
        timezone,
        scoring_config,
        my_role,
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

    let tz = match body.timezone.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
        Some(raw) => validate_timezone(raw)?,
        None => match auth.user.location.as_ref() {
            Some(loc) => validate_timezone(&loc.timezone).unwrap_or(chrono_tz::Tz::UTC),
            None => chrono_tz::Tz::UTC,
        },
    };

    let scoring_config = body.scoring_config.unwrap_or_default();
    scoring_config
        .validate()
        .map_err(AppError::BadRequest)?;
    let scoring_json = serde_json::to_string(&scoring_config)?;

    let group_id = Uuid::new_v4().to_string();
    let now = Utc::now().to_rfc3339();

    let detail = state.db.with_conn(|conn| {
        // Legacy latitude/longitude/calculation_method/madhab columns are kept populated
        // with safe defaults for SQLite schema compatibility; prayer locations are per-user.
        conn.execute(
            "INSERT INTO groups (id, name, created_by, latitude, longitude, timezone, calculation_method, madhab, scoring_config_json, created_at)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10)",
            rusqlite::params![
                group_id,
                name,
                auth.user.id,
                0.0f64,
                0.0f64,
                tz.name(),
                CalculationMethodDto::MuslimWorldLeague.as_str(),
                MadhabDto::Shafi.as_str(),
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
                    (SELECT COUNT(*) FROM group_members gm2
                     WHERE gm2.group_id = g.id AND gm2.role IN ('admin', 'member')) AS member_count,
                    (SELECT COUNT(*) FROM group_members gm3
                     WHERE gm3.group_id = g.id AND gm3.role = 'spectator') AS spectator_count,
                    g.timezone
             FROM group_members gm
             JOIN groups g ON g.id = gm.group_id
             WHERE gm.user_id = ?1
             ORDER BY g.created_at DESC",
        )?;

        let rows = stmt.query_map(rusqlite::params![auth.user.id], |row| {
            Ok(GroupSummaryDto {
                id: row.get(0)?,
                name: row.get(1)?,
                role: row.get(2)?,
                member_count: row.get(3)?,
                spectator_count: row.get(4)?,
                timezone: row.get(5)?,
            })
        })?;

        let mut list = Vec::new();
        for row in rows {
            list.push(row?);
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

        let (mut name, mut tz_str): (String, String) = conn.query_row(
            "SELECT name, timezone FROM groups WHERE id = ?1",
            rusqlite::params![group_id],
            |row| Ok((row.get(0)?, row.get(1)?)),
        )?;

        if let Some(new_name) = body.name {
            let trimmed = new_name.trim().to_string();
            if trimmed.is_empty() {
                return Err(AppError::BadRequest("Group name cannot be empty".to_string()));
            }
            name = trimmed;
        }
        if let Some(new_tz) = body.timezone {
            tz_str = new_tz;
        }
        let tz = validate_timezone(&tz_str)?;

        conn.execute(
            "UPDATE groups SET name = ?1, timezone = ?2 WHERE id = ?3",
            rusqlite::params![name, tz.name(), group_id],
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
        role: None,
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

    let invite_role = match body.role.as_deref() {
        None => GroupRole::Member,
        Some(raw) => match GroupRole::parse(raw) {
            Some(GroupRole::Member) => GroupRole::Member,
            Some(GroupRole::Spectator) => GroupRole::Spectator,
            Some(GroupRole::Admin) | None => {
                return Err(AppError::BadRequest(
                    "Invite role must be 'member' or 'spectator'".to_string(),
                ));
            }
        },
    };
    let invite_role_str = invite_role.as_str().to_string();

    let now = Utc::now();
    let expires_at = body
        .expires_in_hours
        .or(Some(168))
        .map(|h| (now + Duration::hours(h)).to_rfc3339());
    let code = generate_invite_code();

    state.db.with_conn(|conn| {
        require_admin_role(conn, &group_id, &auth.user.id)?;
        conn.execute(
            "INSERT INTO group_invites (code, group_id, created_by, role, expires_at, max_uses, uses, revoked, created_at)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, 0, 0, ?7)",
            rusqlite::params![
                code,
                group_id,
                auth.user.id,
                invite_role_str,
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
            role: invite_role_str,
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
        let row: Option<(String, String, String, Option<String>, Option<i64>, i64, i64)> = conn
            .query_row(
                "SELECT gi.code, g.name, gi.role, gi.expires_at, gi.max_uses, gi.uses, gi.revoked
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
                        r.get(6)?,
                    ))
                },
            )
            .optional()?;

        let (stored_code, group_name, invite_role, expires_at, max_uses, uses, revoked) =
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
            role: invite_role,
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
        let tx = conn.unchecked_transaction()?;
        let invite: Option<(String, String, Option<String>, Option<i64>, i64, i64)> = tx
            .query_row(
                "SELECT group_id, role, expires_at, max_uses, uses, revoked
                 FROM group_invites WHERE UPPER(code) = ?1",
                rusqlite::params![normalized],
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
            )
            .optional()?;

        let (group_id, raw_invite_role, expires_at, max_uses, uses, revoked) =
            invite.ok_or_else(|| AppError::NotFound("Invite link not found".to_string()))?;

        let invite_role = match GroupRole::parse(&raw_invite_role) {
            Some(GroupRole::Spectator) => GroupRole::Spectator,
            _ => GroupRole::Member,
        };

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

        let already_member: Option<String> = tx
            .query_row(
                "SELECT role FROM group_members WHERE group_id = ?1 AND user_id = ?2",
                rusqlite::params![group_id, auth.user.id],
                |row| row.get(0),
            )
            .optional()?;

        match (already_member.as_deref(), invite_role) {
            (None, target_role) => {
                if let Some(max) = max_uses {
                    if uses >= max {
                        return Err(AppError::Conflict(
                            "Invite link has reached its maximum uses".to_string(),
                        ));
                    }
                }

                tx.execute(
                    "INSERT INTO group_members (group_id, user_id, role, joined_at) VALUES (?1, ?2, ?3, ?4)",
                    rusqlite::params![group_id, auth.user.id, target_role.as_str(), now.to_rfc3339()],
                )?;
                tx.execute(
                    "UPDATE group_invites SET uses = uses + 1 WHERE UPPER(code) = ?1",
                    rusqlite::params![normalized],
                )?;
            }
            (Some("spectator"), GroupRole::Member) => {
                if let Some(max) = max_uses {
                    if uses >= max {
                        return Err(AppError::Conflict(
                            "Invite link has reached its maximum uses".to_string(),
                        ));
                    }
                }

                tx.execute(
                    "UPDATE group_members SET role = 'member' WHERE group_id = ?1 AND user_id = ?2",
                    rusqlite::params![group_id, auth.user.id],
                )?;
                clear_spectator_config_for_user(&tx, &group_id, &auth.user.id)?;
                tx.execute(
                    "UPDATE group_invites SET uses = uses + 1 WHERE UPPER(code) = ?1",
                    rusqlite::params![normalized],
                )?;
            }
            // Existing admin/member opening any invite (including spectator) or existing spectator
            // opening a spectator invite: preserve existing role without consuming a use.
            (Some(_), _) => {}
        }

        let detail = load_group_detail(&tx, &group_id, &auth.user.id)?;
        tx.commit()?;
        Ok(detail)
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
        clear_spectator_config_for_user(&tx, &group_id, &auth.user.id)?;
        clear_muted_entries_for_participant(&tx, &group_id, &auth.user.id)?;

        if my_role == GroupRole::Spectator.as_str() {
            tx.commit()?;
            return Ok(LeaveGroupResponse {
                ok: true,
                group_deleted: false,
                new_admin_user_id: None,
            });
        }

        let remaining_participants: i64 = tx.query_row(
            "SELECT COUNT(*) FROM group_members
             WHERE group_id = ?1 AND role IN ('admin', 'member')",
            rusqlite::params![group_id],
            |row| row.get(0),
        )?;

        if remaining_participants == 0 {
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
        if my_role == GroupRole::Admin.as_str() {
            let remaining_admins: i64 = tx.query_row(
                "SELECT COUNT(*) FROM group_members WHERE group_id = ?1 AND role = 'admin'",
                rusqlite::params![group_id],
                |row| row.get(0),
            )?;
            if remaining_admins == 0 {
                let next_admin: Option<String> = tx
                    .query_row(
                        "SELECT user_id FROM group_members
                         WHERE group_id = ?1 AND role = 'member'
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

pub async fn update_member_role(
    State(state): State<AppState>,
    auth: AuthUser,
    Path((group_id, target_user_id)): Path<(String, String)>,
    Json(body): Json<UpdateMemberRoleRequest>,
) -> Result<Json<GroupDetailDto>, AppError> {
    let target_id = target_user_id.trim().to_string();
    if target_id.is_empty() {
        return Err(AppError::BadRequest("Member user_id is required".to_string()));
    }

    let next_role = match GroupRole::parse(&body.role) {
        Some(GroupRole::Member) => GroupRole::Member,
        Some(GroupRole::Spectator) => GroupRole::Spectator,
        Some(GroupRole::Admin) | None => {
            return Err(AppError::BadRequest(
                "Role must be 'member' or 'spectator'".to_string(),
            ));
        }
    };

    let detail = state.db.with_conn(|conn| {
        let tx = conn.unchecked_transaction()?;
        let caller_role = require_member_role(&tx, &group_id, &auth.user.id)?;

        if target_id != auth.user.id {
            if caller_role != GroupRole::Admin.as_str() {
                return Err(AppError::Forbidden(
                    "Only group admins can change another member's role".to_string(),
                ));
            }

            let target_role: Option<String> = tx
                .query_row(
                    "SELECT role FROM group_members WHERE group_id = ?1 AND user_id = ?2",
                    rusqlite::params![group_id, target_id],
                    |row| row.get(0),
                )
                .optional()?;

            let existing_role = target_role
                .ok_or_else(|| AppError::NotFound("Member not found in this group".to_string()))?;

            if existing_role == GroupRole::Admin.as_str() {
                return Err(AppError::Forbidden(
                    "Cannot change the role of another group admin".to_string(),
                ));
            }
        } else if caller_role == GroupRole::Admin.as_str() {
            let other_admins: i64 = tx.query_row(
                "SELECT COUNT(*) FROM group_members
                 WHERE group_id = ?1 AND role = 'admin' AND user_id != ?2",
                rusqlite::params![group_id, auth.user.id],
                |row| row.get(0),
            )?;
            if other_admins == 0 {
                return Err(AppError::Conflict(
                    "Cannot change role as the sole group admin; another admin must exist first"
                        .to_string(),
                ));
            }
        }

        tx.execute(
            "UPDATE group_members SET role = ?1 WHERE group_id = ?2 AND user_id = ?3",
            rusqlite::params![next_role.as_str(), group_id, target_id],
        )?;
        if next_role == GroupRole::Spectator {
            clear_muted_entries_for_participant(&tx, &group_id, &target_id)?;
        } else {
            clear_spectator_config_for_user(&tx, &group_id, &target_id)?;
        }

        let detail = load_group_detail(&tx, &group_id, &auth.user.id)?;
        tx.commit()?;
        Ok(detail)
    })?;

    Ok(Json(detail))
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
        clear_spectator_config_for_user(&tx, &group_id, &target_id)?;
        clear_muted_entries_for_participant(&tx, &group_id, &target_id)?;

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
