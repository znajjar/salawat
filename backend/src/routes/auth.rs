use axum::{
    extract::{Path, Query, State},
    http::{
        header::{self, HeaderName, HeaderValue},
        HeaderMap, StatusCode,
    },
    Json,
};
use chrono::Utc;
use rusqlite::OptionalExtension;
use serde::{Deserialize, Serialize};
use uuid::Uuid;

use crate::auth::{create_session, user_location_from_columns, verify_google_id_token, AuthUser};
use crate::error::AppError;
use crate::models::{AuthResponse, PublicConfigDto, UserDto};
use crate::routes::AppState;
use crate::state::{HandoffPollOutcome, HANDOFF_TTL_SECS};

#[derive(Serialize)]
pub struct HealthResponse {
    pub status: &'static str,
}

pub async fn health() -> Json<HealthResponse> {
    Json(HealthResponse { status: "ok" })
}

pub type PublicConfigResponse = PublicConfigDto;

pub async fn public_config(State(state): State<AppState>) -> Json<PublicConfigDto> {
    Json(
        state
            .config
            .to_public_config(Some(state.vapid_keys.public_key_b64.clone())),
    )
}

#[derive(Deserialize)]
pub struct GoogleAuthRequest {
    pub id_token: String,
}

async fn authenticate_google_id_token(
    state: &AppState,
    raw_id_token: &str,
) -> Result<AuthResponse, AppError> {
    let trimmed = raw_id_token.trim();
    if trimmed.is_empty() {
        return Err(AppError::BadRequest("id_token is required".to_string()));
    }

    let claims = verify_google_id_token(state, trimmed).await?;
    let fallback_name = claims
        .email
        .as_deref()
        .and_then(|e| e.split('@').next())
        .unwrap_or("Salawat User");
    let display_name = claims
        .name
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .unwrap_or(fallback_name)
        .to_string();

    let user = upsert_user(
        state,
        &claims.sub,
        claims.email,
        display_name,
        claims.picture,
        true,
    )?;

    let token = create_session(&state.db, &user.id)?;
    Ok(AuthResponse { token, user })
}

pub async fn google_login(
    State(state): State<AppState>,
    Json(body): Json<GoogleAuthRequest>,
) -> Result<Json<AuthResponse>, AppError> {
    let auth = authenticate_google_id_token(&state, &body.id_token).await?;
    Ok(Json(auth))
}

#[derive(Serialize)]
pub struct CreateHandoffResponse {
    pub handoff_id: String,
    pub poll_secret: String,
    pub expires_in_seconds: u64,
}

pub async fn create_auth_handoff(
    State(state): State<AppState>,
) -> Result<(StatusCode, [(HeaderName, HeaderValue); 1], Json<CreateHandoffResponse>), AppError> {
    let (handoff_id, poll_secret) = state.create_handoff()?;
    Ok((
        StatusCode::CREATED,
        [(header::CACHE_CONTROL, HeaderValue::from_static("no-store"))],
        Json(CreateHandoffResponse {
            handoff_id,
            poll_secret,
            expires_in_seconds: HANDOFF_TTL_SECS,
        }),
    ))
}

#[derive(Serialize)]
pub struct CompleteHandoffResponse {
    pub ok: bool,
    pub user: UserDto,
}

pub async fn complete_auth_handoff(
    State(state): State<AppState>,
    Path(handoff_id): Path<String>,
    Json(body): Json<GoogleAuthRequest>,
) -> Result<Json<CompleteHandoffResponse>, AppError> {
    let handoff_id = handoff_id.trim();
    state.ensure_handoff_pending(handoff_id)?;

    let auth = authenticate_google_id_token(&state, &body.id_token).await?;

    if let Err(err) = state.complete_handoff(handoff_id, auth.clone()) {
        let _ = state.db.with_conn(|conn| {
            conn.execute(
                "DELETE FROM sessions WHERE token = ?1",
                rusqlite::params![auth.token],
            )?;
            Ok(())
        });
        return Err(err);
    }

    Ok(Json(CompleteHandoffResponse {
        ok: true,
        user: auth.user,
    }))
}

#[derive(Serialize)]
#[serde(tag = "status", rename_all = "snake_case")]
pub enum PollHandoffResponse {
    Pending,
    Completed { token: String, user: UserDto },
}

pub async fn poll_auth_handoff(
    State(state): State<AppState>,
    Path(handoff_id): Path<String>,
    headers: HeaderMap,
) -> Result<(StatusCode, [(HeaderName, HeaderValue); 1], Json<PollHandoffResponse>), AppError> {
    let provided_secret = headers
        .get("x-handoff-secret")
        .and_then(|v| v.to_str().ok())
        .map(str::trim)
        .filter(|s| !s.is_empty());

    let no_store = [(header::CACHE_CONTROL, HeaderValue::from_static("no-store"))];

    match state.poll_handoff(handoff_id.trim(), provided_secret)? {
        HandoffPollOutcome::Pending => Ok((
            StatusCode::ACCEPTED,
            no_store,
            Json(PollHandoffResponse::Pending),
        )),
        HandoffPollOutcome::Completed(auth) => Ok((
            StatusCode::OK,
            no_store,
            Json(PollHandoffResponse::Completed {
                token: auth.token,
                user: auth.user,
            }),
        )),
    }
}

#[derive(Deserialize)]
pub struct DevAuthRequest {
    pub display_name: String,
    pub email: Option<String>,
}

pub async fn dev_login(
    State(state): State<AppState>,
    Json(body): Json<DevAuthRequest>,
) -> Result<Json<AuthResponse>, AppError> {
    if !state.config.allow_dev_auth {
        return Err(AppError::Forbidden(
            "Dev authentication is disabled on this server".to_string(),
        ));
    }

    let display_name = body.display_name.trim().to_string();
    if display_name.is_empty() {
        return Err(AppError::BadRequest(
            "display_name cannot be empty".to_string(),
        ));
    }

    let clean_email = body
        .email
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(|s| s.to_ascii_lowercase());

    let sub_key = clean_email
        .clone()
        .unwrap_or_else(|| display_name.to_ascii_lowercase());
    let dev_sub = format!("dev:{sub_key}");

    let user = upsert_user(&state, &dev_sub, clean_email, display_name, None, false)?;
    let token = create_session(&state.db, &user.id)?;
    Ok(Json(AuthResponse { token, user }))
}

fn upsert_user(
    state: &AppState,
    google_sub: &str,
    email: Option<String>,
    display_name: String,
    avatar_url: Option<String>,
    preserve_existing_name: bool,
) -> Result<UserDto, AppError> {
    let now = Utc::now().to_rfc3339();
    state.db.with_conn(|conn| {
        let existing: Option<(
            String,
            Option<String>,
            String,
            Option<String>,
            Option<f64>,
            Option<f64>,
            Option<String>,
            Option<String>,
            Option<String>,
        )> = conn
            .query_row(
                "SELECT id, email, display_name, avatar_url,
                        latitude, longitude, timezone, calculation_method, madhab
                 FROM users WHERE google_sub = ?1",
                rusqlite::params![google_sub],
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
                        row.get(8)?,
                    ))
                },
            )
            .optional()?;

        if let Some((
            id,
            existing_email,
            existing_name,
            existing_avatar,
            lat,
            lon,
            tz,
            method,
            madhab,
        )) = existing
        {
            let next_email = email.or(existing_email);
            let next_name = if preserve_existing_name && !existing_name.trim().is_empty() {
                existing_name
            } else {
                display_name
            };
            let next_avatar = existing_avatar.or(avatar_url);
            let location = user_location_from_columns(lat, lon, tz, method, madhab);
            conn.execute(
                "UPDATE users SET email = ?1, display_name = ?2, avatar_url = ?3 WHERE id = ?4",
                rusqlite::params![next_email, next_name, next_avatar, id],
            )?;
            Ok(UserDto {
                id,
                email: next_email,
                display_name: next_name,
                avatar_url: next_avatar,
                location,
                role: None,
                is_owner: None,
            })
        } else {
            let id = Uuid::new_v4().to_string();
            conn.execute(
                "INSERT INTO users (id, google_sub, email, display_name, avatar_url, created_at)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6)",
                rusqlite::params![id, google_sub, email, display_name, avatar_url, now],
            )?;
            Ok(UserDto {
                id,
                email,
                display_name,
                avatar_url,
                location: None,
                role: None,
                is_owner: None,
            })
        }
    })
}

pub async fn me(auth: AuthUser) -> Json<UserDto> {
    Json(auth.user)
}

#[derive(Deserialize)]
pub struct UpdateMeRequest {
    pub display_name: Option<String>,
    pub avatar_url: Option<String>,
}

fn validate_avatar_url(raw: &str) -> Result<Option<String>, AppError> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return Ok(None);
    }
    if trimmed.len() > 2048 {
        return Err(AppError::BadRequest(
            "avatar_url must be at most 2048 characters".to_string(),
        ));
    }
    if trimmed.chars().any(|c| c.is_whitespace() || c.is_control()) {
        return Err(AppError::BadRequest(
            "avatar_url cannot contain whitespace or control characters".to_string(),
        ));
    }
    let lower = trimmed.to_ascii_lowercase();
    if !lower.starts_with("https://") && !lower.starts_with("http://") {
        return Err(AppError::BadRequest(
            "avatar_url must start with https:// or http://".to_string(),
        ));
    }
    Ok(Some(trimmed.to_string()))
}

pub async fn update_me(
    State(state): State<AppState>,
    auth: AuthUser,
    Json(body): Json<UpdateMeRequest>,
) -> Result<Json<UserDto>, AppError> {
    let next_display_name = match body.display_name {
        Some(raw) => {
            let trimmed = raw.trim().to_string();
            if trimmed.is_empty() {
                return Err(AppError::BadRequest(
                    "display_name cannot be empty".to_string(),
                ));
            }
            trimmed
        }
        None => auth.user.display_name.clone(),
    };

    let next_avatar_url = match body.avatar_url {
        Some(raw) => validate_avatar_url(&raw)?,
        None => auth.user.avatar_url.clone(),
    };

    state.db.with_conn(|conn| {
        conn.execute(
            "UPDATE users SET display_name = ?1, avatar_url = ?2 WHERE id = ?3",
            rusqlite::params![next_display_name, next_avatar_url, auth.user.id],
        )?;
        Ok(())
    })?;

    let mut updated = auth.user;
    updated.display_name = next_display_name;
    updated.avatar_url = next_avatar_url;
    Ok(Json(updated))
}

#[derive(Deserialize)]
pub struct LogoutQuery {
    pub all_sessions: Option<bool>,
}

pub async fn logout(
    State(state): State<AppState>,
    auth: AuthUser,
    Query(query): Query<LogoutQuery>,
) -> Result<Json<serde_json::Value>, AppError> {
    state.db.with_conn(|conn| {
        if query.all_sessions.unwrap_or(false) {
            conn.execute(
                "DELETE FROM sessions WHERE user_id = ?1",
                rusqlite::params![auth.user.id],
            )?;
        } else {
            conn.execute(
                "DELETE FROM sessions WHERE token = ?1",
                rusqlite::params![auth.token],
            )?;
        }
        Ok(())
    })?;
    Ok(Json(serde_json::json!({ "ok": true })))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::build_app_state;
    use crate::config::{AuthConfig, Config};
    use crate::db::Db;

    fn sample_state() -> AppState {
        let db = Db::open(":memory:").unwrap();
        let config = Config {
            host: "127.0.0.1".to_string(),
            port: 0,
            db_path: ":memory:".to_string(),
            public_base_url: "http://localhost:8080".to_string(),
            pwa_base_url: None,
            google_client_id: None,
            allow_dev_auth: true,
            static_dir: None,
            vapid_public_key: None,
            vapid_private_key: None,
            vapid_subject: None,
            auth: AuthConfig::default(),
        };
        build_app_state(db, config)
    }

    #[test]
    fn legacy_google_upsert_preserves_existing_display_name_and_avatar() {
        let state = sample_state();
        let first = upsert_user(
            &state,
            "google-sub-preserve",
            Some("amira@example.com".to_string()),
            "Amira Custom".to_string(),
            Some("https://api.dicebear.com/9.x/adventurer/png?seed=Amira".to_string()),
            true,
        )
        .unwrap();

        let second = upsert_user(
            &state,
            "google-sub-preserve",
            Some("amira@example.com".to_string()),
            "Google Profile Name".to_string(),
            Some("https://lh3.googleusercontent.com/other".to_string()),
            true,
        )
        .unwrap();

        assert_eq!(second.id, first.id);
        assert_eq!(second.display_name, "Amira Custom");
        assert_eq!(
            second.avatar_url.as_deref(),
            Some("https://api.dicebear.com/9.x/adventurer/png?seed=Amira")
        );
    }
}
