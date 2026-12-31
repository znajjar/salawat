use std::collections::HashMap;
use std::path::Path;
use std::sync::{Arc, Mutex};

use chrono::{DateTime, NaiveDate, Utc};
use rusqlite::{Connection, OptionalExtension};

use crate::auth::user_location_from_columns;
use crate::error::AppError;
use crate::models::{PrayerName, UserLocationDto};
use crate::prayer_times::compute_day_windows;
use crate::streaks::is_same_prayer_day_log;

const META_MIGRATION_USER_LOCATION_V1: &str = "migration_user_location_v1";
const META_MIGRATION_USER_PRAYER_DAYS_V1: &str = "migration_user_prayer_days_v1";
const META_MIGRATION_GROUP_MEMBERS_SPECTATOR_V1: &str = "migration_group_members_spectator_v1";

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
                    isha_bedtime_enabled INTEGER NOT NULL DEFAULT 1,
                    isha_bedtime TEXT NOT NULL DEFAULT '22:00',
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
                    role TEXT NOT NULL CHECK(role IN ('admin', 'member', 'spectator')),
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
                    role TEXT NOT NULL DEFAULT 'member' CHECK(role IN ('member', 'spectator')),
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

                CREATE TABLE IF NOT EXISTS spectator_alert_settings (
                    user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                    group_id TEXT NOT NULL REFERENCES groups(id) ON DELETE CASCADE,
                    enabled INTEGER NOT NULL DEFAULT 0,
                    minutes_before_end INTEGER NOT NULL DEFAULT 15,
                    isha_bedtime_enabled INTEGER NOT NULL DEFAULT 1,
                    isha_bedtime TEXT NOT NULL DEFAULT '22:00',
                    updated_at TEXT NOT NULL,
                    PRIMARY KEY (user_id, group_id)
                );

                CREATE INDEX IF NOT EXISTS idx_spectator_alert_settings_enabled
                    ON spectator_alert_settings (enabled, group_id);

                CREATE TABLE IF NOT EXISTS spectator_alert_muted_participants (
                    spectator_user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                    group_id TEXT NOT NULL REFERENCES groups(id) ON DELETE CASCADE,
                    participant_user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                    created_at TEXT NOT NULL,
                    PRIMARY KEY (spectator_user_id, group_id, participant_user_id)
                );

                CREATE TABLE IF NOT EXISTS sent_spectator_reminders (
                    spectator_user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                    group_id TEXT NOT NULL REFERENCES groups(id) ON DELETE CASCADE,
                    participant_user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                    prayer_date TEXT NOT NULL,
                    prayer TEXT NOT NULL CHECK(prayer IN ('fajr', 'dhuhr', 'asr', 'maghrib', 'isha')),
                    sent_at TEXT NOT NULL,
                    PRIMARY KEY (spectator_user_id, group_id, participant_user_id, prayer_date, prayer)
                );

                CREATE INDEX IF NOT EXISTS idx_sent_spectator_reminders_sent_at
                    ON sent_spectator_reminders (sent_at);

                CREATE TABLE IF NOT EXISTS user_prayer_days (
                    user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                    prayer_date TEXT NOT NULL,
                    logged_count INTEGER NOT NULL,
                    on_time_count INTEGER NOT NULL,
                    late_count INTEGER NOT NULL,
                    same_day_count INTEGER NOT NULL,
                    isha_logged INTEGER NOT NULL,
                    is_completed INTEGER NOT NULL,
                    is_preserved INTEGER NOT NULL,
                    completed_at TEXT,
                    isha_window_end TEXT NOT NULL,
                    updated_at TEXT NOT NULL,
                    PRIMARY KEY (user_id, prayer_date)
                );

                CREATE INDEX IF NOT EXISTS idx_user_prayer_days_user_sameday_date
                    ON user_prayer_days (user_id, same_day_count, prayer_date DESC);
                CREATE INDEX IF NOT EXISTS idx_user_prayer_days_user_date
                    ON user_prayer_days (user_id, prayer_date DESC);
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
            Self::ensure_column(
                conn,
                "users",
                "isha_bedtime_enabled",
                "INTEGER NOT NULL DEFAULT 1",
            )?;
            Self::ensure_column(
                conn,
                "users",
                "isha_bedtime",
                "TEXT NOT NULL DEFAULT '22:00'",
            )?;
            Self::ensure_column(
                conn,
                "spectator_alert_settings",
                "isha_bedtime_enabled",
                "INTEGER NOT NULL DEFAULT 1",
            )?;
            Self::ensure_column(
                conn,
                "spectator_alert_settings",
                "isha_bedtime",
                "TEXT NOT NULL DEFAULT '22:00'",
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

            // Ensure per-user prayer_logs indexes exist on both fresh and migrated databases.
            conn.execute_batch(
                "CREATE INDEX IF NOT EXISTS idx_prayer_logs_user_date
                     ON prayer_logs (user_id, prayer_date);
                 CREATE INDEX IF NOT EXISTS idx_prayer_logs_user_logged_at
                     ON prayer_logs (user_id, logged_at DESC, id DESC);",
            )?;

            // Rebuild legacy group-scoped sent_reminders into per-user sent_reminders (idempotent).
            Self::migrate_sent_reminders_v2(conn)?;

            // One-time backfill of user_prayer_days from existing prayer_logs (idempotent).
            Self::migrate_user_prayer_days_v1(conn)?;

            // Backwards-compatible migration for spectator role in group_invites and group_members.
            Self::ensure_column(
                conn,
                "group_invites",
                "role",
                "TEXT NOT NULL DEFAULT 'member' CHECK(role IN ('member', 'spectator'))",
            )?;
            Self::migrate_group_members_spectator_v1(conn)?;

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

    fn migrate_user_prayer_days_v1(conn: &Connection) -> Result<(), AppError> {
        let already_done: Option<String> = conn
            .query_row(
                "SELECT value FROM app_meta WHERE key = ?1",
                rusqlite::params![META_MIGRATION_USER_PRAYER_DAYS_V1],
                |row| row.get(0),
            )
            .optional()?;
        if already_done.as_deref() == Some("1") {
            return Ok(());
        }

        let tx = conn.unchecked_transaction()?;

        let user_locations: HashMap<String, UserLocationDto> = {
            let mut stmt = tx.prepare(
                "SELECT id, latitude, longitude, timezone, calculation_method, madhab FROM users",
            )?;
            let rows = stmt.query_map([], |row| {
                Ok((
                    row.get::<_, String>(0)?,
                    row.get::<_, Option<f64>>(1)?,
                    row.get::<_, Option<f64>>(2)?,
                    row.get::<_, Option<String>>(3)?,
                    row.get::<_, Option<String>>(4)?,
                    row.get::<_, Option<String>>(5)?,
                ))
            })?;
            let mut map = HashMap::new();
            for row in rows {
                let (uid, lat, lon, tz, method, madhab) = row?;
                if let Some(loc) = user_location_from_columns(lat, lon, tz, method, madhab) {
                    map.insert(uid, loc);
                }
            }
            map
        };

        struct BackfillLogRow {
            prayer: String,
            prayed_at: String,
            logged_at: String,
            window_end: String,
            is_late: bool,
        }

        let mut grouped: HashMap<(String, String), Vec<BackfillLogRow>> = HashMap::new();
        {
            let mut stmt = tx.prepare(
                "SELECT user_id, prayer_date, prayer, prayed_at, logged_at, window_end, is_late
                 FROM prayer_logs",
            )?;
            let rows = stmt.query_map([], |row| {
                Ok((
                    row.get::<_, String>(0)?,
                    row.get::<_, String>(1)?,
                    BackfillLogRow {
                        prayer: row.get(2)?,
                        prayed_at: row.get(3)?,
                        logged_at: row.get(4)?,
                        window_end: row.get(5)?,
                        is_late: row.get::<_, i64>(6)? != 0,
                    },
                ))
            })?;
            for row in rows {
                let (uid, date_str, item) = row?;
                grouped.entry((uid, date_str)).or_default().push(item);
            }
        }

        let now_str = Utc::now().to_rfc3339();
        for ((user_id, date_str), logs) in grouped {
            let Ok(date) = NaiveDate::parse_from_str(&date_str, "%Y-%m-%d") else {
                continue;
            };

            let isha_window_end: DateTime<Utc> = logs
                .iter()
                .find(|l| PrayerName::parse(&l.prayer) == Some(PrayerName::Isha))
                .and_then(|l| DateTime::parse_from_rfc3339(&l.window_end).ok())
                .map(|dt| dt.with_timezone(&Utc))
                .or_else(|| {
                    let loc = user_locations.get(&user_id)?;
                    let tz: chrono_tz::Tz = loc.timezone.parse().ok()?;
                    let windows = compute_day_windows(
                        loc.latitude,
                        loc.longitude,
                        tz,
                        loc.calculation_method,
                        loc.madhab,
                        date,
                    )
                    .ok()?;
                    windows
                        .into_iter()
                        .find(|w| w.prayer == PrayerName::Isha)
                        .map(|w| w.window_end)
                })
                .unwrap_or_else(|| {
                    let next_day = date.succ_opt().unwrap_or(date);
                    next_day
                        .and_hms_opt(6, 0, 0)
                        .expect("valid fallback time")
                        .and_utc()
                });

            let mut logged_count: u8 = 0;
            let mut on_time_count: u8 = 0;
            let mut late_count: u8 = 0;
            let mut same_day_count: u8 = 0;
            let mut isha_logged = false;
            let mut max_logged_at: Option<DateTime<Utc>> = None;

            for log in logs {
                logged_count = logged_count.saturating_add(1);
                if log.is_late {
                    late_count = late_count.saturating_add(1);
                } else {
                    on_time_count = on_time_count.saturating_add(1);
                }
                if PrayerName::parse(&log.prayer) == Some(PrayerName::Isha) {
                    isha_logged = true;
                }
                if let Ok(prayed_at) =
                    DateTime::parse_from_rfc3339(&log.prayed_at).map(|dt| dt.with_timezone(&Utc))
                {
                    if is_same_prayer_day_log(log.is_late, prayed_at, isha_window_end) {
                        same_day_count = same_day_count.saturating_add(1);
                    }
                }
                if let Ok(logged_dt) =
                    DateTime::parse_from_rfc3339(&log.logged_at).map(|dt| dt.with_timezone(&Utc))
                {
                    max_logged_at = Some(match max_logged_at {
                        Some(cur) => cur.max(logged_dt),
                        None => logged_dt,
                    });
                }
            }

            let is_completed = logged_count == 5 && late_count == 0;
            let is_preserved = same_day_count == 5 && late_count > 0;
            let completed_at = if is_completed {
                Some(
                    max_logged_at
                        .map(|dt| dt.to_rfc3339())
                        .unwrap_or_else(|| now_str.clone()),
                )
            } else {
                None
            };

            tx.execute(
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
                    isha_window_end.to_rfc3339(),
                    now_str,
                ],
            )?;
        }

        tx.execute(
            "INSERT INTO app_meta (key, value) VALUES (?1, '1')
             ON CONFLICT(key) DO UPDATE SET value = '1'",
            rusqlite::params![META_MIGRATION_USER_PRAYER_DAYS_V1],
        )?;
        tx.commit()?;
        Ok(())
    }

    fn migrate_group_members_spectator_v1(conn: &Connection) -> Result<(), AppError> {
        let already_done: Option<String> = conn
            .query_row(
                "SELECT value FROM app_meta WHERE key = ?1",
                rusqlite::params![META_MIGRATION_GROUP_MEMBERS_SPECTATOR_V1],
                |row| row.get(0),
            )
            .optional()?;
        let table_sql: Option<String> = conn
            .query_row(
                "SELECT sql FROM sqlite_master WHERE type = 'table' AND name = 'group_members'",
                [],
                |row| row.get(0),
            )
            .optional()?;

        let has_spectator_check = table_sql
            .as_deref()
            .is_some_and(|sql| sql.contains("'spectator'"));

        if has_spectator_check {
            if already_done.as_deref() != Some("1") {
                conn.execute(
                    "INSERT INTO app_meta (key, value) VALUES (?1, '1')
                     ON CONFLICT(key) DO UPDATE SET value = '1'",
                    rusqlite::params![META_MIGRATION_GROUP_MEMBERS_SPECTATOR_V1],
                )?;
            }
            return Ok(());
        }

        let tx = conn.unchecked_transaction()?;
        tx.execute_batch(
            "
            DROP TABLE IF EXISTS group_members_v2;

            CREATE TABLE group_members_v2 (
                group_id TEXT NOT NULL REFERENCES groups(id) ON DELETE CASCADE,
                user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                role TEXT NOT NULL CHECK(role IN ('admin', 'member', 'spectator')),
                joined_at TEXT NOT NULL,
                latitude REAL,
                longitude REAL,
                timezone TEXT,
                calculation_method TEXT,
                madhab TEXT,
                PRIMARY KEY (group_id, user_id)
            );

            INSERT INTO group_members_v2 (
                group_id, user_id, role, joined_at, latitude, longitude, timezone, calculation_method, madhab
            )
            SELECT group_id, user_id, role, joined_at, latitude, longitude, timezone, calculation_method, madhab
            FROM group_members;

            DROP TABLE group_members;
            ALTER TABLE group_members_v2 RENAME TO group_members;
            ",
        )?;
        tx.execute(
            "INSERT INTO app_meta (key, value) VALUES (?1, '1')
             ON CONFLICT(key) DO UPDATE SET value = '1'",
            rusqlite::params![META_MIGRATION_GROUP_MEMBERS_SPECTATOR_V1],
        )?;
        tx.commit()?;
        Ok(())
    }
}
