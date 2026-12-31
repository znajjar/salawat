use std::collections::BTreeMap;

use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum PrayerName {
    Fajr,
    Dhuhr,
    Asr,
    Maghrib,
    Isha,
}

impl PrayerName {
    pub const ALL: [PrayerName; 5] = [
        PrayerName::Fajr,
        PrayerName::Dhuhr,
        PrayerName::Asr,
        PrayerName::Maghrib,
        PrayerName::Isha,
    ];

    pub fn as_str(&self) -> &'static str {
        match self {
            PrayerName::Fajr => "fajr",
            PrayerName::Dhuhr => "dhuhr",
            PrayerName::Asr => "asr",
            PrayerName::Maghrib => "maghrib",
            PrayerName::Isha => "isha",
        }
    }

    pub fn parse(s: &str) -> Option<Self> {
        match s.trim().to_ascii_lowercase().as_str() {
            "fajr" => Some(PrayerName::Fajr),
            "dhuhr" => Some(PrayerName::Dhuhr),
            "asr" => Some(PrayerName::Asr),
            "maghrib" => Some(PrayerName::Maghrib),
            "isha" => Some(PrayerName::Isha),
            _ => None,
        }
    }

    pub fn label(&self) -> &'static str {
        match self {
            PrayerName::Fajr => "Fajr",
            PrayerName::Dhuhr => "Dhuhr",
            PrayerName::Asr => "Asr",
            PrayerName::Maghrib => "Maghrib",
            PrayerName::Isha => "Isha",
        }
    }
}

pub const DEFAULT_REMINDER_MINUTES: u32 = 15;
pub const MIN_REMINDER_MINUTES: u32 = 1;
pub const MAX_REMINDER_MINUTES: u32 = 120;
pub const DEFAULT_ISHA_BEDTIME: &str = "22:00";
pub const DEFAULT_ISHA_BEDTIME_ENABLED: bool = true;

fn default_isha_bedtime_enabled() -> bool {
    DEFAULT_ISHA_BEDTIME_ENABLED
}

fn default_isha_bedtime() -> String {
    DEFAULT_ISHA_BEDTIME.to_string()
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum CalculationMethodDto {
    JordanAwqaf,
    MuslimWorldLeague,
    NorthAmerica,
    UmmAlQura,
    Egyptian,
    Karachi,
    Dubai,
    MoonsightingCommittee,
    Kuwait,
    Qatar,
    Singapore,
    Tehran,
    Turkey,
}

impl CalculationMethodDto {
    pub fn as_str(&self) -> &'static str {
        match self {
            Self::JordanAwqaf => "jordan_awqaf",
            Self::MuslimWorldLeague => "muslim_world_league",
            Self::NorthAmerica => "north_america",
            Self::UmmAlQura => "umm_al_qura",
            Self::Egyptian => "egyptian",
            Self::Karachi => "karachi",
            Self::Dubai => "dubai",
            Self::MoonsightingCommittee => "moonsighting_committee",
            Self::Kuwait => "kuwait",
            Self::Qatar => "qatar",
            Self::Singapore => "singapore",
            Self::Tehran => "tehran",
            Self::Turkey => "turkey",
        }
    }

    pub fn parse(s: &str) -> Option<Self> {
        match s.trim().to_ascii_lowercase().as_str() {
            "jordan_awqaf" => Some(Self::JordanAwqaf),
            "muslim_world_league" => Some(Self::MuslimWorldLeague),
            "north_america" => Some(Self::NorthAmerica),
            "umm_al_qura" => Some(Self::UmmAlQura),
            "egyptian" => Some(Self::Egyptian),
            "karachi" => Some(Self::Karachi),
            "dubai" => Some(Self::Dubai),
            "moonsighting_committee" => Some(Self::MoonsightingCommittee),
            "kuwait" => Some(Self::Kuwait),
            "qatar" => Some(Self::Qatar),
            "singapore" => Some(Self::Singapore),
            "tehran" => Some(Self::Tehran),
            "turkey" => Some(Self::Turkey),
            _ => None,
        }
    }

    pub fn to_salah_method(self) -> Option<salah::Method> {
        match self {
            Self::JordanAwqaf => None,
            Self::MuslimWorldLeague => Some(salah::Method::MuslimWorldLeague),
            Self::NorthAmerica => Some(salah::Method::NorthAmerica),
            Self::UmmAlQura => Some(salah::Method::UmmAlQura),
            Self::Egyptian => Some(salah::Method::Egyptian),
            Self::Karachi => Some(salah::Method::Karachi),
            Self::Dubai => Some(salah::Method::Dubai),
            Self::MoonsightingCommittee => Some(salah::Method::MoonsightingCommittee),
            Self::Kuwait => Some(salah::Method::Kuwait),
            Self::Qatar => Some(salah::Method::Qatar),
            Self::Singapore => Some(salah::Method::Singapore),
            Self::Tehran => Some(salah::Method::Tehran),
            Self::Turkey => Some(salah::Method::Turkey),
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum MadhabDto {
    Shafi,
    Hanafi,
}

impl MadhabDto {
    pub fn as_str(&self) -> &'static str {
        match self {
            Self::Shafi => "shafi",
            Self::Hanafi => "hanafi",
        }
    }

    pub fn parse(s: &str) -> Option<Self> {
        match s.trim().to_ascii_lowercase().as_str() {
            "shafi" => Some(Self::Shafi),
            "hanafi" => Some(Self::Hanafi),
            _ => None,
        }
    }

    pub fn to_salah_madhab(self) -> salah::Madhab {
        match self {
            Self::Shafi => salah::Madhab::Shafi,
            Self::Hanafi => salah::Madhab::Hanafi,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct ScoreStep {
    pub within_minutes: u32,
    pub points: i32,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(tag = "type", rename_all = "snake_case")]
pub enum DecayCurve {
    Linear,
    Power { exponent: f64 },
    Stepped { steps: Vec<ScoreStep> },
    Flat,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct PrayerScoringRule {
    pub max_points: i32,
    pub min_points: i32,
    pub grace_minutes: u32,
    pub curve: DecayCurve,
}

pub const DEFAULT_DAY_COMPLETION_BONUS: i32 = 50;
pub const MAX_DAY_COMPLETION_BONUS: i32 = 100_000;
pub const DEFAULT_STREAK_MULTIPLIER_START_PCT: u32 = 150;
pub const MIN_STREAK_MULTIPLIER_START_PCT: u32 = 100;
pub const MAX_STREAK_MULTIPLIER_START_PCT: u32 = 1000;
pub const DEFAULT_STREAK_MULTIPLIER_STEP_PCT: u32 = 10;
pub const MAX_STREAK_MULTIPLIER_STEP_PCT: u32 = 500;

fn default_day_completion_bonus() -> i32 {
    DEFAULT_DAY_COMPLETION_BONUS
}

fn default_streak_multiplier_start_pct() -> u32 {
    DEFAULT_STREAK_MULTIPLIER_START_PCT
}

fn default_streak_multiplier_step_pct() -> u32 {
    DEFAULT_STREAK_MULTIPLIER_STEP_PCT
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct GroupScoringConfig {
    pub fajr: PrayerScoringRule,
    pub dhuhr: PrayerScoringRule,
    pub asr: PrayerScoringRule,
    pub maghrib: PrayerScoringRule,
    pub isha: PrayerScoringRule,
    pub late_points: i32,
    #[serde(default = "default_day_completion_bonus")]
    pub day_completion_bonus: i32,
    #[serde(default = "default_streak_multiplier_start_pct")]
    pub streak_multiplier_start_pct: u32,
    #[serde(default = "default_streak_multiplier_step_pct")]
    pub streak_multiplier_step_pct: u32,
}

impl Default for GroupScoringConfig {
    fn default() -> Self {
        let standard = PrayerScoringRule {
            max_points: 100,
            min_points: 20,
            grace_minutes: 15,
            curve: DecayCurve::Linear,
        };
        Self {
            fajr: PrayerScoringRule {
                max_points: 150,
                min_points: 30,
                grace_minutes: 15,
                curve: DecayCurve::Linear,
            },
            dhuhr: standard.clone(),
            asr: standard.clone(),
            maghrib: standard.clone(),
            isha: standard,
            late_points: 0,
            day_completion_bonus: DEFAULT_DAY_COMPLETION_BONUS,
            streak_multiplier_start_pct: DEFAULT_STREAK_MULTIPLIER_START_PCT,
            streak_multiplier_step_pct: DEFAULT_STREAK_MULTIPLIER_STEP_PCT,
        }
    }
}

impl GroupScoringConfig {
    pub fn rule_for(&self, prayer: PrayerName) -> &PrayerScoringRule {
        match prayer {
            PrayerName::Fajr => &self.fajr,
            PrayerName::Dhuhr => &self.dhuhr,
            PrayerName::Asr => &self.asr,
            PrayerName::Maghrib => &self.maghrib,
            PrayerName::Isha => &self.isha,
        }
    }

    pub fn validate(&self) -> Result<(), String> {
        if self.late_points < 0 {
            return Err("late_points must be >= 0".to_string());
        }
        if !(0..=MAX_DAY_COMPLETION_BONUS).contains(&self.day_completion_bonus) {
            return Err(format!(
                "day_completion_bonus must be between 0 and {MAX_DAY_COMPLETION_BONUS}"
            ));
        }
        if !(MIN_STREAK_MULTIPLIER_START_PCT..=MAX_STREAK_MULTIPLIER_START_PCT)
            .contains(&self.streak_multiplier_start_pct)
        {
            return Err(format!(
                "streak_multiplier_start_pct must be between {MIN_STREAK_MULTIPLIER_START_PCT} and {MAX_STREAK_MULTIPLIER_START_PCT}"
            ));
        }
        if self.streak_multiplier_step_pct > MAX_STREAK_MULTIPLIER_STEP_PCT {
            return Err(format!(
                "streak_multiplier_step_pct must be <= {MAX_STREAK_MULTIPLIER_STEP_PCT}"
            ));
        }
        for prayer in PrayerName::ALL {
            let rule = self.rule_for(prayer);
            let name = prayer.as_str();
            if rule.min_points < 0 {
                return Err(format!("{name}: min_points must be >= 0"));
            }
            if rule.max_points < rule.min_points {
                return Err(format!("{name}: max_points must be >= min_points"));
            }
            match &rule.curve {
                DecayCurve::Linear | DecayCurve::Flat => {}
                DecayCurve::Power { exponent } => {
                    if !exponent.is_finite() || *exponent <= 0.0 || *exponent > 20.0 {
                        return Err(format!(
                            "{name}: power exponent must be > 0 and <= 20"
                        ));
                    }
                }
                DecayCurve::Stepped { steps } => {
                    if steps.is_empty() {
                        return Err(format!("{name}: stepped curve requires at least 1 step"));
                    }
                    for step in steps {
                        if step.points < 0 {
                            return Err(format!("{name}: step points must be >= 0"));
                        }
                    }
                }
            }
        }
        Ok(())
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct UserLocationDto {
    pub latitude: f64,
    pub longitude: f64,
    pub timezone: String,
    pub calculation_method: CalculationMethodDto,
    pub madhab: MadhabDto,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct UserLocationResponse {
    pub configured: bool,
    pub location: Option<UserLocationDto>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct UserDto {
    pub id: String,
    pub email: Option<String>,
    pub display_name: String,
    pub avatar_url: Option<String>,
    pub location: Option<UserLocationDto>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub role: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub is_owner: Option<bool>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct PublicAuthClientsDto {
    pub web: Option<String>,
    pub android: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct PublicAuthEndpointsDto {
    pub authorize_url: Option<String>,
    pub token_url: Option<String>,
    pub refresh_url: Option<String>,
    pub logout_url: Option<String>,
    pub handoff_url: Option<String>,
    pub session_check_url: Option<String>,
    pub session_token_url: Option<String>,
    pub native_google_url: Option<String>,
    pub native_login_url: Option<String>,
    pub native_register_url: Option<String>,
    pub account_url: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct PublicAuthProtocolDto {
    pub token_request_format: String,
    pub refresh_request_format: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct PublicAuthFeaturesDto {
    pub pkce_web: bool,
    pub pkce_android: bool,
    pub pwa_handoff: bool,
    pub cookie_sso: bool,
    pub native_google: bool,
    pub native_password: bool,
    pub native_register: bool,
    pub builtin_google: bool,
    pub dev_auth: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct PublicAuthConfigDto {
    pub mode: String,
    pub provider_name: String,
    pub issuer: Option<String>,
    pub scopes: String,
    pub google_client_id: Option<String>,
    pub clients: PublicAuthClientsDto,
    pub endpoints: PublicAuthEndpointsDto,
    pub protocol: PublicAuthProtocolDto,
    pub features: PublicAuthFeaturesDto,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct PublicConfigDto {
    pub google_auth_enabled: bool,
    pub google_client_id: Option<String>,
    pub dev_auth_enabled: bool,
    pub public_base_url: String,
    pub vapid_public_key: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub auth_base_url: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub auth_client_id: Option<String>,
    pub auth: PublicAuthConfigDto,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AuthResponse {
    pub token: String,
    pub user: UserDto,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum GroupRole {
    Admin,
    Member,
    Spectator,
}

impl GroupRole {
    pub fn as_str(&self) -> &'static str {
        match self {
            Self::Admin => "admin",
            Self::Member => "member",
            Self::Spectator => "spectator",
        }
    }

    pub fn parse(s: &str) -> Option<Self> {
        match s.trim().to_ascii_lowercase().as_str() {
            "admin" => Some(Self::Admin),
            "member" => Some(Self::Member),
            "spectator" => Some(Self::Spectator),
            _ => None,
        }
    }

    pub fn is_participant(&self) -> bool {
        matches!(self, Self::Admin | Self::Member)
    }

    pub fn is_admin(&self) -> bool {
        matches!(self, Self::Admin)
    }

    pub fn is_spectator(&self) -> bool {
        matches!(self, Self::Spectator)
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct GroupSummaryDto {
    pub id: String,
    pub name: String,
    pub role: String,
    pub member_count: i64,
    #[serde(default)]
    pub spectator_count: i64,
    pub timezone: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct MemberDto {
    pub user_id: String,
    pub display_name: String,
    pub email: Option<String>,
    pub avatar_url: Option<String>,
    pub role: String,
    pub joined_at: String,
    pub timezone: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct GroupDetailDto {
    pub id: String,
    pub name: String,
    pub timezone: String,
    pub scoring_config: GroupScoringConfig,
    pub my_role: String,
    pub members: Vec<MemberDto>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct LeaveGroupResponse {
    pub ok: bool,
    pub group_deleted: bool,
    pub new_admin_user_id: Option<String>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct CreateInviteRequest {
    pub expires_in_hours: Option<i64>,
    pub max_uses: Option<i64>,
    #[serde(default)]
    pub role: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct UpdateMemberRoleRequest {
    pub role: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct InviteDto {
    pub code: String,
    pub role: String,
    pub web_link: String,
    pub app_link: String,
    pub expires_at: Option<String>,
    pub max_uses: Option<i64>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct InvitePreviewDto {
    pub code: String,
    pub group_name: String,
    pub role: String,
    pub valid: bool,
    pub reason: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PrayerLogDto {
    pub id: String,
    pub user_id: String,
    pub prayer_date: String,
    pub prayer: PrayerName,
    pub prayed_at: String,
    pub logged_at: String,
    pub window_start: String,
    pub window_end: String,
    pub is_late: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PrayerWindowDto {
    pub prayer: PrayerName,
    pub window_start: String,
    pub window_end: String,
    pub log: Option<PrayerLogDto>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum WeekDayStatus {
    Completed,
    Preserved,
    InProgress,
    AtRisk,
    Missed,
    Upcoming,
    BeforeSignup,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum StreakStatus {
    Active,
    AtRisk,
    Inactive,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct StreakWeekDayDto {
    pub date: String,
    pub weekday: String,
    pub status: WeekDayStatus,
    pub logged_count: u8,
    pub on_time_count: u8,
    pub late_count: u8,
    pub same_day_count: u8,
    pub isha_logged: bool,
    pub is_active_prayer_day: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct UserStreakSummaryDto {
    pub active_streak: i64,
    pub streak_status: StreakStatus,
    pub streak_at_risk: bool,
    pub active_prayer_date: String,
    pub active_day_completed: bool,
    pub active_day_preserved: bool,
    pub active_day_isha_logged: bool,
    pub active_day_isha_start: String,
    pub active_day_isha_end: String,
    pub at_risk_window_minutes: u32,
    pub week_start: String,
    pub week_end: String,
    pub week_completed_days: u8,
    pub week_preserved_days: u8,
    pub week_streak_days: u8,
    pub week_days: Vec<StreakWeekDayDto>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct UserStreakResponse {
    pub location_configured: bool,
    pub streak: Option<UserStreakSummaryDto>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PrayerLogMutationResponse {
    #[serde(flatten)]
    pub log: PrayerLogDto,
    pub day_completed: bool,
    pub day_preserved: bool,
    pub day_just_completed: bool,
    pub day_just_preserved: bool,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub streak: Option<UserStreakSummaryDto>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct DeleteLogResponse {
    pub ok: bool,
    pub day_completed: bool,
    pub day_preserved: bool,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub streak: Option<UserStreakSummaryDto>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct DailyScheduleResponse {
    pub location_configured: bool,
    pub date: String,
    pub timezone: Option<String>,
    pub location: Option<UserLocationDto>,
    pub prayers: Vec<PrayerWindowDto>,
    #[serde(default)]
    pub day_completed: bool,
    #[serde(default)]
    pub day_preserved: bool,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub streak: Option<UserStreakSummaryDto>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct UpcomingScheduleResponse {
    pub location_configured: bool,
    pub timezone: Option<String>,
    pub days: Vec<DailyScheduleResponse>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct ReminderSettingsDto {
    pub enabled: bool,
    pub minutes_before_end: u32,
    #[serde(default = "default_isha_bedtime_enabled")]
    pub isha_bedtime_enabled: bool,
    #[serde(default = "default_isha_bedtime")]
    pub isha_bedtime: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct TestReminderResponse {
    pub sent: usize,
    pub failed: usize,
    pub removed: usize,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct SpectatorAlertParticipantDto {
    pub user_id: String,
    pub display_name: String,
    pub avatar_url: Option<String>,
    pub timezone: Option<String>,
    pub location_configured: bool,
    pub watched: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct SpectatorAlertGroupDto {
    pub group_id: String,
    pub group_name: String,
    pub group_timezone: String,
    pub enabled: bool,
    pub minutes_before_end: u32,
    #[serde(default = "default_isha_bedtime_enabled")]
    pub isha_bedtime_enabled: bool,
    #[serde(default = "default_isha_bedtime")]
    pub isha_bedtime: String,
    pub participants: Vec<SpectatorAlertParticipantDto>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct SpectatorAlertSettingsResponse {
    pub groups: Vec<SpectatorAlertGroupDto>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct SpectatorAlertTargetDto {
    pub user_id: String,
    pub display_name: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct UpcomingSpectatorAlertWindowDto {
    pub group_id: String,
    pub group_name: String,
    pub prayer_date: String,
    pub prayer: PrayerName,
    pub window_start: String,
    pub window_end: String,
    pub minutes_before_end: u32,
    #[serde(default = "default_isha_bedtime_enabled")]
    pub isha_bedtime_enabled: bool,
    #[serde(default = "default_isha_bedtime")]
    pub isha_bedtime: String,
    pub timezone: String,
    pub participants: Vec<SpectatorAlertTargetDto>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct UpcomingSpectatorAlertsResponse {
    pub alerts: Vec<UpcomingSpectatorAlertWindowDto>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct SpectatorAlertCheckResponse {
    pub active: bool,
    pub group_name: Option<String>,
    pub unlogged_participants: Vec<SpectatorAlertTargetDto>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct TodayPrayerSlotDto {
    pub prayer: String,
    pub state: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub window_end: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct LeaderboardEntryDto {
    pub rank: usize,
    pub user_id: String,
    pub display_name: String,
    pub avatar_url: Option<String>,
    pub role: String,
    pub total_points: i64,
    pub prayers_logged: i64,
    pub on_time_count: i64,
    pub late_count: i64,
    pub per_prayer_points: BTreeMap<String, i64>,
    pub active_streak: i64,
    pub streak_status: StreakStatus,
    pub weekly_multiplier: f64,
    pub weekly_multiplier_pct: u32,
    pub completed_days_count: i64,
    pub day_completion_bonus_points: i64,
    pub member_timezone: Option<String>,
    pub today_prayer_date: Option<String>,
    #[serde(default)]
    pub today_prayers: Vec<GroupPrayerLogItemDto>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub today_prayer_slots: Option<Vec<TodayPrayerSlotDto>>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct LeaderboardResponse {
    pub group_id: String,
    pub month: String,
    pub timezone: String,
    pub as_of_date: String,
    pub is_month_complete: bool,
    pub is_historical_snapshot: bool,
    pub winner_user_id: Option<String>,
    pub entries: Vec<LeaderboardEntryDto>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum PrayerTimingStatus {
    OnTime,
    Late,
    LaterDay,
}

impl PrayerTimingStatus {
    pub fn as_str(&self) -> &'static str {
        match self {
            Self::OnTime => "on_time",
            Self::Late => "late",
            Self::LaterDay => "later_day",
        }
    }

    pub fn parse(s: &str) -> Option<Self> {
        match s.trim().to_ascii_lowercase().as_str() {
            "on_time" => Some(Self::OnTime),
            "late" => Some(Self::Late),
            "later_day" => Some(Self::LaterDay),
            _ => None,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum GroupPrayerLogsSort {
    Recent,
    PrayerTime,
}

impl GroupPrayerLogsSort {
    pub fn as_str(&self) -> &'static str {
        match self {
            Self::Recent => "recent",
            Self::PrayerTime => "prayer_time",
        }
    }

    pub fn parse(s: &str) -> Option<Self> {
        match s.trim().to_ascii_lowercase().as_str() {
            "recent" => Some(Self::Recent),
            "prayer_time" => Some(Self::PrayerTime),
            _ => None,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct GroupPrayerLogsSummaryDto {
    pub total_logs: i64,
    pub on_time_count: i64,
    pub late_count: i64,
    pub later_day_count: i64,
    pub total_prayer_points: i64,
    pub completed_days_count: i64,
    pub day_completion_bonus_points: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct GroupPrayerLogItemDto {
    pub id: String,
    pub user_id: String,
    pub display_name: String,
    pub avatar_url: Option<String>,
    pub role: String,
    pub member_timezone: Option<String>,
    pub prayer_date: String,
    pub prayer: PrayerName,
    pub prayed_at: String,
    pub logged_at: String,
    pub window_start: String,
    pub window_end: String,
    pub is_late: bool,
    pub timing_status: PrayerTimingStatus,
    pub elapsed_minutes: i64,
    pub in_grace_period: bool,
    pub minutes_late: Option<i64>,
    pub logged_delay_minutes: i64,
    pub is_backdated: bool,
    pub base_points: i64,
    pub multiplier_pct: u32,
    pub points: i64,
    pub day_logged_count: u8,
    pub day_on_time_count: u8,
    pub day_is_completed: bool,
    pub day_is_preserved: bool,
    pub day_completion_bonus: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct GroupPrayerLogsResponse {
    pub group_id: String,
    pub month: String,
    pub timezone: String,
    pub is_month_complete: bool,
    pub sort: GroupPrayerLogsSort,
    pub summary: GroupPrayerLogsSummaryDto,
    pub items: Vec<GroupPrayerLogItemDto>,
    pub next_cursor: Option<String>,
    pub has_more: bool,
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn group_role_parse_as_str_and_predicates() {
        assert_eq!(GroupRole::parse("admin"), Some(GroupRole::Admin));
        assert_eq!(GroupRole::parse("  MEMBER "), Some(GroupRole::Member));
        assert_eq!(GroupRole::parse("Spectator"), Some(GroupRole::Spectator));
        assert_eq!(GroupRole::parse("owner"), None);
        assert_eq!(GroupRole::parse(""), None);

        assert_eq!(GroupRole::Admin.as_str(), "admin");
        assert_eq!(GroupRole::Member.as_str(), "member");
        assert_eq!(GroupRole::Spectator.as_str(), "spectator");

        assert!(GroupRole::Admin.is_admin());
        assert!(GroupRole::Admin.is_participant());
        assert!(!GroupRole::Admin.is_spectator());

        assert!(!GroupRole::Member.is_admin());
        assert!(GroupRole::Member.is_participant());
        assert!(!GroupRole::Member.is_spectator());

        assert!(!GroupRole::Spectator.is_admin());
        assert!(!GroupRole::Spectator.is_participant());
        assert!(GroupRole::Spectator.is_spectator());
    }
}
