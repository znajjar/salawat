use std::path::Path;
use std::sync::{Arc, Mutex};

use rusqlite::{Connection, OptionalExtension};

use crate::error::AppError;

const META_MIGRATION_USER_LOCATION_V1: &str = "migration_user_location_v1";

#[derive(Clone)]
pub struct Db(Arc<Mutex<Connection>>);

impl Db {
    pub fn open(path: &str) -> Result<Self, AppError> {
        if path != ":memory:" {
            if let Some(parent) = Path::new(path).parent() {
                if !parent.as_os_str().is_empty() {
                    std::fs::create_dir_all(parent).map_err(|e| {
                        AppError::Internal(format!("Failed to create DB directory: {e}"))
                    })?;
                }
            }
        }

        let conn = if path == ":memory:" {
            Connection::open_in_memory()?
        } else {
            Connection::open(path)?
        };

        conn.execute_batch(
            "
            PRAGMA journal_mode = WAL;
            PRAGMA foreign_keys = ON;
            PRAGMA busy_timeout = 5000;
            ",
        )?;

        let db = Self(Arc::new(Mutex::new(conn)));
        db.migrate()?;
        Ok(db)
    }

    pub fn with_conn<T>(&self, f: impl FnOnce(&Connection) -> Result<T, AppError>) -> Result<T, AppError> {
        let guard = self
            .0
            .lock()
            .map_err(|_| AppError::Internal("Database lock poisoned".to_string()))?;
        f(&guard)
    }

    fn migrate(&self) -> Result<(), AppError> {
        self.with_conn(|conn| {
            conn.execute_batch(
                "
                CREATE TABLE IF NOT EXISTS users (
                    id TEXT PRIMARY KEY,
                    auth_user_id TEXT,
                    google_sub TEXT UNIQUE NOT NULL,
                    email TEXT,
                    display_name TEXT NOT NULL,
                    avatar_url TEXT,
                    reminder_enabled INTEGER NOT NULL DEFAULT 0,
                    reminder_minutes_before_end INTEGER NOT NULL DEFAULT 15,
                    latitude REAL,
                    longitude REAL,
                    timezone TEXT,
                    calculation_method TEXT,
                    madhab TEXT,
                    created_at TEXT NOT NULL
                );

                CREATE TABLE IF NOT EXISTS sessions (
                    token TEXT PRIMARY KEY,
                    user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                    created_at TEXT NOT NULL,
                    expires_at TEXT NOT NULL
                );

                CREATE TABLE IF NOT EXISTS groups (
                    id TEXT PRIMARY KEY,
                    name TEXT NOT NULL,
                    created_by TEXT NOT NULL REFERENCES users(id),
                    latitude REAL NOT NULL,
                    longitude REAL NOT NULL,
                    timezone TEXT NOT NULL,
                    calculation_method TEXT NOT NULL,
                    madhab TEXT NOT NULL,
                    scoring_config_json TEXT NOT NULL,
                    created_at TEXT NOT NULL
                );

                CREATE TABLE IF NOT EXISTS group_members (
                    group_id TEXT NOT NULL REFERENCES groups(id) ON DELETE CASCADE,
                    user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                    role TEXT NOT NULL CHECK(role IN ('admin', 'member')),
                    joined_at TEXT NOT NULL,
                    latitude REAL,
                    longitude REAL,
                    timezone TEXT,
                    calculation_method TEXT,
                    madhab TEXT,
                    PRIMARY KEY (group_id, user_id)
                );

                CREATE TABLE IF NOT EXISTS group_invites (
                    code TEXT PRIMARY KEY,
                    group_id TEXT NOT NULL REFERENCES groups(id) ON DELETE CASCADE,
                    created_by TEXT NOT NULL REFERENCES users(id),
                    expires_at TEXT,
                    max_uses INTEGER,
                    uses INTEGER NOT NULL DEFAULT 0,
                    revoked INTEGER NOT NULL DEFAULT 0,
                    created_at TEXT NOT NULL
                );

                CREATE TABLE IF NOT EXISTS prayer_logs (
                    id TEXT PRIMARY KEY,
                    user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                    prayer_date TEXT NOT NULL,
                    prayer TEXT NOT NULL CHECK(prayer IN ('fajr', 'dhuhr', 'asr', 'maghrib', 'isha')),
                    prayed_at TEXT NOT NULL,
                    logged_at TEXT NOT NULL,
                    window_start TEXT NOT NULL,
                    window_end TEXT NOT NULL,
                    is_late INTEGER NOT NULL DEFAULT 0,
                    UNIQUE (user_id, prayer_date, prayer)
                );

                CREATE INDEX IF NOT EXISTS idx_sessions_user
                    ON sessions (user_id);

                CREATE TABLE IF NOT EXISTS app_meta (
                    key TEXT PRIMARY KEY,
                    value TEXT NOT NULL
                );

                CREATE TABLE IF NOT EXISTS push_subscriptions (
                    id TEXT PRIMARY KEY,
                    user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                    endpoint TEXT UNIQUE NOT NULL,
                    p256dh TEXT NOT NULL,
                    auth TEXT NOT NULL,
                    user_agent TEXT,
                    created_at TEXT NOT NULL,
                    updated_at TEXT NOT NULL
                );

                CREATE INDEX IF NOT EXISTS idx_push_subscriptions_user
                    ON push_subscriptions (user_id);

                CREATE TABLE IF NOT EXISTS sent_reminders (
                    user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                    prayer_date TEXT NOT NULL,
                    prayer TEXT NOT NULL CHECK(prayer IN ('fajr', 'dhuhr', 'asr', 'maghrib', 'isha')),
                    sent_at TEXT NOT NULL,
                    PRIMARY KEY (user_id, prayer_date, prayer)
                );
                ",
            )?;

            // Backwards-compatible migration for existing databases created before per-member locations.
            Self::ensure_column(conn, "group_members", "latitude", "REAL")?;
            Self::ensure_column(conn, "group_members", "longitude", "REAL")?;
            Self::ensure_column(conn, "group_members", "timezone", "TEXT")?;
            Self::ensure_column(conn, "group_members", "calculation_method", "TEXT")?;
            Self::ensure_column(conn, "group_members", "madhab", "TEXT")?;

            // Backwards-compatible migration for reminder settings on existing databases.
            Self::ensure_column(conn, "users", "reminder_enabled", "INTEGER NOT NULL DEFAULT 0")?;
            Self::ensure_column(
                conn,
                "users",
                "reminder_minutes_before_end",
                "INTEGER NOT NULL DEFAULT 15",
            )?;

            // Backwards-compatible migration for external auth subject linking.
            Self::ensure_column(conn, "users", "auth_user_id", "TEXT")?;

            conn.execute_batch(
                "
                CREATE UNIQUE INDEX IF NOT EXISTS idx_users_auth_user_id
                    ON users (auth_user_id) WHERE auth_user_id IS NOT NULL;
                CREATE INDEX IF NOT EXISTS idx_users_email_lower
                    ON users (lower(email)) WHERE email IS NOT NULL;
                ",
            )?;

            // Backwards-compatible migration for per-user prayer locations on existing databases.
            Self::ensure_column(conn, "users", "latitude", "REAL")?;
            Self::ensure_column(conn, "users", "longitude", "REAL")?;
            Self::ensure_column(conn, "users", "timezone", "TEXT")?;
            Self::ensure_column(conn, "users", "calculation_method", "TEXT")?;
            Self::ensure_column(conn, "users", "madhab", "TEXT")?;

            // One-time backfill of users' personal prayer locations from legacy group_members / groups.
            Self::migrate_user_locations_v1(conn)?;

            // Rebuild legacy group-scoped prayer_logs into per-user prayer_logs (idempotent).
            Self::migrate_prayer_logs_v2(conn)?;

            // Ensure per-user prayer_logs index exists on both fresh and migrated databases.
            conn.execute(
                "CREATE INDEX IF NOT EXISTS idx_prayer_logs_user_date
                 ON prayer_logs (user_id, prayer_date)",
                [],
            )?;

            // Rebuild legacy group-scoped sent_reminders into per-user sent_reminders (idempotent).
            Self::migrate_sent_reminders_v2(conn)?;

            Ok(())
        })
    }

    fn has_column(conn: &Connection, table: &str, column: &str) -> Result<bool, AppError> {
        let mut stmt = conn.prepare(&format!("PRAGMA table_info({table})"))?;
        let rows = stmt.query_map([], |row| row.get::<_, String>(1))?;
        for r in rows {
            if r? == column {
                return Ok(true);
            }
        }
        Ok(false)
    }

    fn ensure_column(
        conn: &Connection,
        table: &str,
        column: &str,
        col_type: &str,
    ) -> Result<(), AppError> {
        if !Self::has_column(conn, table, column)? {
            conn.execute(
                &format!("ALTER TABLE {table} ADD COLUMN {column} {col_type}"),
                [],
            )?;
        }
        Ok(())
    }

    fn migrate_user_locations_v1(conn: &Connection) -> Result<(), AppError> {
        let already_done: Option<String> = conn
            .query_row(
                "SELECT value FROM app_meta WHERE key = ?1",
                rusqlite::params![META_MIGRATION_USER_LOCATION_V1],
                |row| row.get(0),
            )
            .optional()?;
        if already_done.as_deref() == Some("1") {
            return Ok(());
        }

        let tx = conn.unchecked_transaction()?;

        let user_ids: Vec<String> = {
            let mut stmt = tx.prepare("SELECT id FROM users WHERE latitude IS NULL")?;
            let rows = stmt.query_map([], |row| row.get::<_, String>(0))?;
            rows.collect::<Result<Vec<_>, _>>()?
        };

        for user_id in user_ids {
            // Priority 1: most recently joined membership with a custom location override.
            let custom: Option<(f64, f64, String, String, String)> = tx
                .query_row(
                    "SELECT gm.latitude,
                            gm.longitude,
                            gm.timezone,
                            COALESCE(gm.calculation_method, g.calculation_method),
                            COALESCE(gm.madhab, g.madhab)
                     FROM group_members gm
                     JOIN groups g ON g.id = gm.group_id
                     WHERE gm.user_id = ?1
                       AND gm.latitude IS NOT NULL
                       AND gm.longitude IS NOT NULL
                       AND gm.timezone IS NOT NULL
                     ORDER BY gm.joined_at DESC, gm.group_id ASC
                     LIMIT 1",
                    rusqlite::params![user_id],
                    |row| {
                        Ok((
                            row.get(0)?,
                            row.get(1)?,
                            row.get(2)?,
                            row.get(3)?,
                            row.get(4)?,
                        ))
                    },
                )
                .optional()?;

            // Priority 2: most recently joined group's default location.
            let resolved = match custom {
                Some(loc) => Some(loc),
                None => tx
                    .query_row(
                        "SELECT g.latitude, g.longitude, g.timezone, g.calculation_method, g.madhab
                         FROM group_members gm
                         JOIN groups g ON g.id = gm.group_id
                         WHERE gm.user_id = ?1
                         ORDER BY gm.joined_at DESC, gm.group_id ASC
                         LIMIT 1",
                        rusqlite::params![user_id],
                        |row| {
                            Ok((
                                row.get(0)?,
                                row.get(1)?,
                                row.get(2)?,
                                row.get(3)?,
                                row.get(4)?,
                            ))
                        },
                    )
                    .optional()?,
            };

            if let Some((lat, lon, tz, method, madhab)) = resolved {
                tx.execute(
                    "UPDATE users
                     SET latitude = ?1, longitude = ?2, timezone = ?3, calculation_method = ?4, madhab = ?5
                     WHERE id = ?6",
                    rusqlite::params![lat, lon, tz, method, madhab, user_id],
                )?;
            }
        }

        tx.execute(
            "INSERT INTO app_meta (key, value) VALUES (?1, '1')
             ON CONFLICT(key) DO UPDATE SET value = '1'",
            rusqlite::params![META_MIGRATION_USER_LOCATION_V1],
        )?;
        tx.commit()?;
        Ok(())
    }

    fn migrate_prayer_logs_v2(conn: &Connection) -> Result<(), AppError> {
        if !Self::has_column(conn, "prayer_logs", "group_id")? {
            return Ok(());
        }

        let tx = conn.unchecked_transaction()?;
        tx.execute_batch(
            "
            DROP TABLE IF EXISTS prayer_logs_v2;

            CREATE TABLE prayer_logs_v2 (
                id TEXT PRIMARY KEY,
                user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                prayer_date TEXT NOT NULL,
                prayer TEXT NOT NULL CHECK(prayer IN ('fajr', 'dhuhr', 'asr', 'maghrib', 'isha')),
                prayed_at TEXT NOT NULL,
                logged_at TEXT NOT NULL,
                window_start TEXT NOT NULL,
                window_end TEXT NOT NULL,
                is_late INTEGER NOT NULL DEFAULT 0,
                UNIQUE (user_id, prayer_date, prayer)
            );

            INSERT INTO prayer_logs_v2 (
                id, user_id, prayer_date, prayer, prayed_at, logged_at, window_start, window_end, is_late
            )
            SELECT id, user_id, prayer_date, prayer, prayed_at, logged_at, window_start, window_end, is_late
            FROM (
                SELECT id, user_id, prayer_date, prayer, prayed_at, logged_at, window_start, window_end, is_late,
                       ROW_NUMBER() OVER (
                           PARTITION BY user_id, prayer_date, prayer
                           ORDER BY is_late ASC, prayed_at ASC, logged_at DESC, id ASC
                       ) AS rn
                FROM prayer_logs
            )
            WHERE rn = 1;

            DROP TABLE prayer_logs;
            ALTER TABLE prayer_logs_v2 RENAME TO prayer_logs;
            ",
        )?;
        tx.commit()?;
        Ok(())
    }

    fn migrate_sent_reminders_v2(conn: &Connection) -> Result<(), AppError> {
        if !Self::has_column(conn, "sent_reminders", "group_id")? {
            return Ok(());
        }

        let tx = conn.unchecked_transaction()?;
        tx.execute_batch(
            "
            DROP TABLE IF EXISTS sent_reminders_v2;

            CREATE TABLE sent_reminders_v2 (
                user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                prayer_date TEXT NOT NULL,
                prayer TEXT NOT NULL CHECK(prayer IN ('fajr', 'dhuhr', 'asr', 'maghrib', 'isha')),
                sent_at TEXT NOT NULL,
                PRIMARY KEY (user_id, prayer_date, prayer)
            );

            INSERT INTO sent_reminders_v2 (user_id, prayer_date, prayer, sent_at)
            SELECT user_id, prayer_date, prayer, MAX(sent_at)
            FROM sent_reminders
            GROUP BY user_id, prayer_date, prayer;

            DROP TABLE sent_reminders;
            ALTER TABLE sent_reminders_v2 RENAME TO sent_reminders;
            ",
        )?;
        tx.commit()?;
        Ok(())
    }
}
