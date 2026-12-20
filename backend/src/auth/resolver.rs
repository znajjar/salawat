use chrono::Utc;
use rusqlite::{Connection, ErrorCode, OptionalExtension};
use uuid::Uuid;

use crate::auth::{user_location_from_columns, VerifiedIdentity};
use crate::db::Db;
use crate::error::AppError;
use crate::models::UserDto;

struct UserRow {
    id: String,
    google_sub: String,
    auth_user_id: Option<String>,
    email: Option<String>,
    display_name: String,
    avatar_url: Option<String>,
    latitude: Option<f64>,
    longitude: Option<f64>,
    timezone: Option<String>,
    calculation_method: Option<String>,
    madhab: Option<String>,
}

impl UserRow {
    fn from_row(row: &rusqlite::Row<'_>) -> rusqlite::Result<Self> {
        Ok(Self {
            id: row.get(0)?,
            google_sub: row.get(1)?,
            auth_user_id: row.get(2)?,
            email: row.get(3)?,
            display_name: row.get(4)?,
            avatar_url: row.get(5)?,
            latitude: row.get(6)?,
            longitude: row.get(7)?,
            timezone: row.get(8)?,
            calculation_method: row.get(9)?,
            madhab: row.get(10)?,
        })
    }

    fn into_dto(self, email_override: Option<String>, identity: &VerifiedIdentity) -> UserDto {
        let location = user_location_from_columns(
            self.latitude,
            self.longitude,
            self.timezone,
            self.calculation_method,
            self.madhab,
        );
        UserDto {
            id: self.id,
            email: email_override.or(self.email),
            display_name: self.display_name,
            avatar_url: self.avatar_url,
            location,
            role: identity.role.clone(),
            is_owner: identity.is_owner,
        }
    }
}

fn trim_non_empty(opt: Option<&str>) -> Option<String> {
    opt.map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string)
}

fn find_by_auth_user_id(conn: &Connection, subject: &str) -> rusqlite::Result<Option<UserRow>> {
    conn.query_row(
        "SELECT id, google_sub, auth_user_id, email, display_name, avatar_url,
                latitude, longitude, timezone, calculation_method, madhab
         FROM users
         WHERE auth_user_id = ?1",
        rusqlite::params![subject],
        UserRow::from_row,
    )
    .optional()
}

fn is_constraint_violation(err: &rusqlite::Error) -> bool {
    matches!(
        err,
        rusqlite::Error::SqliteFailure(sqlite_err, _)
            if sqlite_err.code == ErrorCode::ConstraintViolation
    )
}

/// Resolve an externally authenticated [`VerifiedIdentity`] into a local `users` row
/// using the 4-step zero-data-loss auto-linking strategy inside a single DB lock.
///
/// Steps:
/// 1. Match `users.auth_user_id = identity.subject` (backfill email if NULL, optional `auth:*` google_sub backfill).
/// 2. Match `users.google_sub = identity.google_sub` (`409 Conflict` if linked to a different `auth_user_id`).
/// 3. If `identity.email_verified`, match `lower(email) = lower(?) AND auth_user_id IS NULL` (preferring non-`dev:` rows).
/// 4. Insert a brand-new user (`id = subject` with UUIDv4 collision fallback, `google_sub = google_sub.unwrap_or("auth:<subject>")`).
///
/// Existing users' `display_name` and `avatar_url` are NEVER overwritten.
pub fn resolve_external_user(db: &Db, identity: &VerifiedIdentity) -> Result<UserDto, AppError> {
    let subject = identity.subject.trim();
    if subject.is_empty() {
        return Err(AppError::Unauthorized(
            "External identity missing subject".to_string(),
        ));
    }

    let email = trim_non_empty(identity.email.as_deref());
    let google_sub = trim_non_empty(identity.google_sub.as_deref());
    let display_name_claim = trim_non_empty(identity.display_name.as_deref());
    let avatar_url_claim = trim_non_empty(identity.avatar_url.as_deref());

    db.with_conn(|conn| {
        match resolve_in_conn(
            conn,
            identity,
            subject,
            email.as_deref(),
            google_sub.as_deref(),
            display_name_claim.as_deref(),
            avatar_url_claim.as_deref(),
        ) {
            Ok(dto) => Ok(dto),
            Err(ResolveError::App(err)) => Err(err),
            Err(ResolveError::Sqlite(err)) if is_constraint_violation(&err) => {
                // Retry Step 1 in case another process/connection concurrently linked or inserted this subject.
                if let Some(existing) = find_by_auth_user_id(conn, subject)? {
                    Ok(existing.into_dto(None, identity))
                } else {
                    Err(AppError::from(err))
                }
            }
            Err(ResolveError::Sqlite(err)) => Err(AppError::from(err)),
        }
    })
}

enum ResolveError {
    App(AppError),
    Sqlite(rusqlite::Error),
}

impl From<rusqlite::Error> for ResolveError {
    fn from(value: rusqlite::Error) -> Self {
        Self::Sqlite(value)
    }
}

fn resolve_in_conn(
    conn: &Connection,
    identity: &VerifiedIdentity,
    subject: &str,
    email: Option<&str>,
    google_sub: Option<&str>,
    display_name_claim: Option<&str>,
    avatar_url_claim: Option<&str>,
) -> Result<UserDto, ResolveError> {
    // Step 1: Match by auth_user_id = subject
    if let Some(existing) = find_by_auth_user_id(conn, subject)? {
        let mut next_email = existing.email.clone();
        if next_email.is_none() {
            if let Some(em) = email {
                conn.execute(
                    "UPDATE users SET email = ?1 WHERE id = ?2 AND email IS NULL",
                    rusqlite::params![em, existing.id],
                )?;
                next_email = Some(em.to_string());
            }
        }

        // Optional backfill: replace synthetic `auth:*` google_sub if claim google_sub is unused.
        if existing.google_sub.starts_with("auth:") {
            if let Some(gsub) = google_sub {
                let in_use: Option<String> = conn
                    .query_row(
                        "SELECT id FROM users WHERE google_sub = ?1",
                        rusqlite::params![gsub],
                        |row| row.get(0),
                    )
                    .optional()?;
                if in_use.is_none() {
                    conn.execute(
                        "UPDATE users SET google_sub = ?1 WHERE id = ?2",
                        rusqlite::params![gsub, existing.id],
                    )?;
                }
            }
        }

        return Ok(existing.into_dto(next_email, identity));
    }

    // Step 2: Match by google_sub (auto-link existing Google account; 409 if linked to another subject)
    if let Some(gsub) = google_sub {
        let existing_google: Option<UserRow> = conn
            .query_row(
                "SELECT id, google_sub, auth_user_id, email, display_name, avatar_url,
                        latitude, longitude, timezone, calculation_method, madhab
                 FROM users
                 WHERE google_sub = ?1",
                rusqlite::params![gsub],
                UserRow::from_row,
            )
            .optional()?;

        if let Some(existing) = existing_google {
            if let Some(linked_subject) = existing.auth_user_id.as_deref() {
                if linked_subject != subject {
                    return Err(ResolveError::App(AppError::Conflict(
                        "This Google account is already linked to a different external identity"
                            .to_string(),
                    )));
                }
            }

            conn.execute(
                "UPDATE users
                 SET auth_user_id = ?1,
                     email = COALESCE(email, ?2)
                 WHERE id = ?3 AND auth_user_id IS NULL",
                rusqlite::params![subject, email, existing.id],
            )?;
            let next_email = existing
                .email
                .clone()
                .or_else(|| email.map(str::to_string));
            return Ok(existing.into_dto(next_email, identity));
        }
    }

    // Step 3: Verified email auto-link (prefers non-`dev:` rows, oldest first)
    if identity.email_verified {
        if let Some(em) = email {
            let existing_by_email: Option<UserRow> = conn
                .query_row(
                    "SELECT id, google_sub, auth_user_id, email, display_name, avatar_url,
                            latitude, longitude, timezone, calculation_method, madhab
                     FROM users
                     WHERE lower(email) = lower(?1) AND auth_user_id IS NULL
                     ORDER BY CASE WHEN google_sub LIKE 'dev:%' THEN 1 ELSE 0 END, created_at ASC
                     LIMIT 1",
                    rusqlite::params![em],
                    UserRow::from_row,
                )
                .optional()?;

            if let Some(existing) = existing_by_email {
                conn.execute(
                    "UPDATE users
                     SET auth_user_id = ?1
                     WHERE id = ?2 AND auth_user_id IS NULL",
                    rusqlite::params![subject, existing.id],
                )?;
                return Ok(existing.into_dto(None, identity));
            }
        }
    }

    // Step 4: New user insert (populate display_name and avatar_url ONLY here)
    let id_taken: Option<String> = conn
        .query_row(
            "SELECT id FROM users WHERE id = ?1",
            rusqlite::params![subject],
            |row| row.get(0),
        )
        .optional()?;
    let user_id = if id_taken.is_none() {
        subject.to_string()
    } else {
        Uuid::new_v4().to_string()
    };

    let new_google_sub = google_sub
        .map(str::to_string)
        .unwrap_or_else(|| format!("auth:{subject}"));

    let fallback_name = email
        .and_then(|e| e.split('@').next())
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .unwrap_or("Salawat User");
    let display_name = display_name_claim.unwrap_or(fallback_name).to_string();
    let avatar_url = avatar_url_claim.map(str::to_string);
    let email_owned = email.map(str::to_string);
    let now = Utc::now().to_rfc3339();

    conn.execute(
        "INSERT INTO users (id, auth_user_id, google_sub, email, display_name, avatar_url, created_at)
         VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)",
        rusqlite::params![
            user_id,
            subject,
            new_google_sub,
            email_owned,
            display_name,
            avatar_url,
            now
        ],
    )?;

    Ok(UserDto {
        id: user_id,
        email: email_owned,
        display_name,
        avatar_url,
        location: None,
        role: identity.role.clone(),
        is_owner: identity.is_owner,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn step2_google_sub_links_existing_user_and_rejects_conflict() {
        let db = Db::open(":memory:").unwrap();
        db.with_conn(|conn| {
            conn.execute(
                "INSERT INTO users (id, google_sub, email, display_name, avatar_url, created_at)
                 VALUES ('legacy-u1', 'gsub-100', NULL, 'Custom Ali', 'https://dicebear.example/ali.png', '2026-01-01T00:00:00Z')",
                [],
            )?;
            Ok(())
        })
        .unwrap();

        let id1 = VerifiedIdentity {
            subject: "ext-sub-1".to_string(),
            email: Some("ali@example.com".to_string()),
            email_verified: true,
            display_name: Some("Provider Ali".to_string()),
            avatar_url: Some("https://idp.example.com/ali.png".to_string()),
            google_sub: Some("gsub-100".to_string()),
            github_id: None,
            role: Some("member".to_string()),
            is_owner: Some(false),
        };

        let resolved = resolve_external_user(&db, &id1).unwrap();
        assert_eq!(resolved.id, "legacy-u1");
        assert_eq!(resolved.email.as_deref(), Some("ali@example.com"));
        assert_eq!(resolved.display_name, "Custom Ali");
        assert_eq!(
            resolved.avatar_url.as_deref(),
            Some("https://dicebear.example/ali.png")
        );
        assert_eq!(resolved.role.as_deref(), Some("member"));
        assert_eq!(resolved.is_owner, Some(false));

        // Different external subject with same google_sub -> 409 Conflict
        let id2 = VerifiedIdentity {
            subject: "ext-sub-2".to_string(),
            google_sub: Some("gsub-100".to_string()),
            ..VerifiedIdentity::default()
        };
        let err = resolve_external_user(&db, &id2).unwrap_err();
        assert!(matches!(err, AppError::Conflict(_)));
    }

    #[test]
    fn step3_verified_email_prefers_non_dev_row_and_skips_unverified() {
        let db = Db::open(":memory:").unwrap();
        db.with_conn(|conn| {
            // Older dev row
            conn.execute(
                "INSERT INTO users (id, google_sub, email, display_name, avatar_url, created_at)
                 VALUES ('dev-row', 'dev:sara@example.com', 'sara@example.com', 'Dev Sara', NULL, '2025-01-01T00:00:00Z')",
                [],
            )?;
            // Newer real Google row with mixed-case email
            conn.execute(
                "INSERT INTO users (id, google_sub, email, display_name, avatar_url, created_at)
                 VALUES ('real-row', 'google-sara', 'Sara@Example.COM', 'Real Sara', 'https://dicebear.example/sara.png', '2026-01-01T00:00:00Z')",
                [],
            )?;
            Ok(())
        })
        .unwrap();

        // Unverified email must NOT link either row
        let unverified = VerifiedIdentity {
            subject: "ext-unverified".to_string(),
            email: Some("sara@example.com".to_string()),
            email_verified: false,
            display_name: Some("Unverified User".to_string()),
            ..VerifiedIdentity::default()
        };
        let created = resolve_external_user(&db, &unverified).unwrap();
        assert_eq!(created.id, "ext-unverified");
        assert_eq!(created.display_name, "Unverified User");

        // Verified email links to 'real-row' (NOT 'dev-row') and preserves display_name/avatar_url
        let verified = VerifiedIdentity {
            subject: "ext-verified-sara".to_string(),
            email: Some("sara@example.com".to_string()),
            email_verified: true,
            display_name: Some("External Sara".to_string()),
            avatar_url: Some("https://idp.example.com/sara.png".to_string()),
            ..VerifiedIdentity::default()
        };
        let linked = resolve_external_user(&db, &verified).unwrap();
        assert_eq!(linked.id, "real-row");
        assert_eq!(linked.display_name, "Real Sara");
        assert_eq!(
            linked.avatar_url.as_deref(),
            Some("https://dicebear.example/sara.png")
        );
    }

    #[test]
    fn step4_new_user_uses_auth_sub_and_handles_id_collision_and_step1_backfill() {
        let db = Db::open(":memory:").unwrap();
        // Occupy id = 'colliding-sub' with an unrelated user
        db.with_conn(|conn| {
            conn.execute(
                "INSERT INTO users (id, google_sub, email, display_name, created_at)
                 VALUES ('colliding-sub', 'google-other', 'other@example.com', 'Other', '2026-01-01T00:00:00Z')",
                [],
            )?;
            Ok(())
        })
        .unwrap();

        let id = VerifiedIdentity {
            subject: "colliding-sub".to_string(),
            email: None,
            email_verified: false,
            display_name: Some("Fresh User".to_string()),
            avatar_url: Some("https://idp.example.com/fresh.png".to_string()),
            ..VerifiedIdentity::default()
        };

        let created = resolve_external_user(&db, &id).unwrap();
        assert_ne!(created.id, "colliding-sub");
        assert_eq!(created.display_name, "Fresh User");
        assert_eq!(
            created.avatar_url.as_deref(),
            Some("https://idp.example.com/fresh.png")
        );

        let stored_gsub: String = db
            .with_conn(|conn| {
                Ok(conn.query_row(
                    "SELECT google_sub FROM users WHERE id = ?1",
                    rusqlite::params![created.id],
                    |r| r.get(0),
                )?)
            })
            .unwrap();
        assert_eq!(stored_gsub, "auth:colliding-sub");

        // Subsequent Step 1 call backfills NULL email and synthetic auth:* google_sub
        let followup = VerifiedIdentity {
            subject: "colliding-sub".to_string(),
            email: Some("fresh@example.com".to_string()),
            email_verified: true,
            display_name: Some("Changed Upstream Name".to_string()),
            avatar_url: Some("https://idp.example.com/changed.png".to_string()),
            google_sub: Some("google-newly-linked".to_string()),
            ..VerifiedIdentity::default()
        };
        let after = resolve_external_user(&db, &followup).unwrap();
        assert_eq!(after.id, created.id);
        assert_eq!(after.email.as_deref(), Some("fresh@example.com"));
        // Display name & avatar preserved
        assert_eq!(after.display_name, "Fresh User");
        assert_eq!(
            after.avatar_url.as_deref(),
            Some("https://idp.example.com/fresh.png")
        );

        let updated_gsub: String = db
            .with_conn(|conn| {
                Ok(conn.query_row(
                    "SELECT google_sub FROM users WHERE id = ?1",
                    rusqlite::params![created.id],
                    |r| r.get(0),
                )?)
            })
            .unwrap();
        assert_eq!(updated_gsub, "google-newly-linked");
    }
}
