export type PrayerName = 'fajr' | 'dhuhr' | 'asr' | 'maghrib' | 'isha';

export const PRAYER_NAMES: readonly PrayerName[] = [
  'fajr',
  'dhuhr',
  'asr',
  'maghrib',
  'isha',
] as const;

export const PRAYER_LABELS: Record<PrayerName, string> = {
  fajr: 'Fajr',
  dhuhr: 'Dhuhr',
  asr: 'Asr',
  maghrib: 'Maghrib',
  isha: 'Isha',
};

export type CalculationMethod =
  | 'jordan_awqaf'
  | 'muslim_world_league'
  | 'umm_al_qura'
  | 'north_america'
  | 'egyptian'
  | 'karachi'
  | 'dubai'
  | 'moonsighting_committee'
  | 'kuwait'
  | 'qatar'
  | 'singapore'
  | 'tehran'
  | 'turkey';

export type Madhab = 'shafi' | 'hanafi';

export type MemberRole = 'admin' | 'member' | 'spectator';

export type AssignableGroupRole = 'member' | 'spectator';

export type ThemeMode = 'system' | 'light' | 'dark';

export type TimeFormatMode = 'system' | '12h' | '24h';

export type ResolvedTimeFormat = '12h' | '24h';

export interface ScoreStep {
  within_minutes: number;
  points: number;
}

export type DecayCurve =
  | { type: 'linear' }
  | { type: 'flat' }
  | { type: 'power'; exponent: number }
  | { type: 'stepped'; steps: ScoreStep[] };

export interface PrayerScoringRule {
  max_points: number;
  min_points: number;
  grace_minutes: number;
  curve: DecayCurve;
}

export interface GroupScoringConfig {
  fajr: PrayerScoringRule;
  dhuhr: PrayerScoringRule;
  asr: PrayerScoringRule;
  maghrib: PrayerScoringRule;
  isha: PrayerScoringRule;
  late_points: number;
  day_completion_bonus: number;
  streak_multiplier_start_pct: number;
  streak_multiplier_step_pct: number;
}

export type AuthMode = 'builtin' | 'oidc';
export type AuthRequestFormat = 'form' | 'json';

export interface AuthClientsConfig {
  web: string | null;
  android: string | null;
}

export interface AuthEndpointsConfig {
  authorize_url: string | null;
  token_url: string | null;
  refresh_url: string | null;
  logout_url: string | null;
  handoff_url: string | null;
  session_check_url: string | null;
  session_token_url: string | null;
  native_google_url: string | null;
  native_login_url: string | null;
  native_register_url: string | null;
  account_url: string | null;
}

export interface AuthProtocolConfig {
  token_request_format: AuthRequestFormat;
  refresh_request_format: AuthRequestFormat;
}

export interface AuthFeaturesConfig {
  pkce_web: boolean;
  pkce_android: boolean;
  pwa_handoff: boolean;
  cookie_sso: boolean;
  native_google: boolean;
  native_password: boolean;
  native_register: boolean;
  builtin_google: boolean;
  dev_auth: boolean;
}

export interface AuthPublicConfig {
  mode: AuthMode;
  provider_name: string;
  issuer: string | null;
  scopes: string;
  google_client_id: string | null;
  clients: AuthClientsConfig;
  endpoints: AuthEndpointsConfig;
  protocol: AuthProtocolConfig;
  features: AuthFeaturesConfig;
}

export interface PublicConfigResponse {
  google_auth_enabled: boolean;
  dev_auth_enabled: boolean;
  public_base_url: string;
  google_client_id: string | null;
  vapid_public_key?: string | null;
  auth_base_url?: string | null;
  auth_client_id?: string | null;
  auth?: AuthPublicConfig;
}

export type PublicConfig = PublicConfigResponse;

export interface ReminderSettingsDto {
  enabled: boolean;
  minutes_before_end: number;
  isha_bedtime_enabled: boolean;
  isha_bedtime: string;
}

export interface UpdateReminderSettingsRequest {
  enabled?: boolean;
  minutes_before_end?: number;
  isha_bedtime_enabled?: boolean;
  isha_bedtime?: string;
}

export interface PushSubscriptionPayload {
  endpoint: string;
  keys: {
    p256dh: string;
    auth: string;
  };
  user_agent?: string;
  enable_personal_reminders?: boolean;
}

export interface TestReminderResponse {
  sent: number;
  failed: number;
  removed: number;
}

export interface SpectatorAlertParticipantDto {
  user_id: string;
  display_name: string;
  avatar_url: string | null;
  timezone: string | null;
  location_configured: boolean;
  watched: boolean;
}

export interface SpectatorAlertGroupDto {
  group_id: string;
  group_name: string;
  group_timezone: string;
  enabled: boolean;
  minutes_before_end: number;
  isha_bedtime_enabled: boolean;
  isha_bedtime: string;
  participants: SpectatorAlertParticipantDto[];
}

export interface SpectatorAlertSettingsResponse {
  groups: SpectatorAlertGroupDto[];
}

export interface UpdateSpectatorGroupAlertRequest {
  enabled?: boolean;
  minutes_before_end?: number;
  muted_participant_ids?: string[];
  isha_bedtime_enabled?: boolean;
  isha_bedtime?: string;
}

export interface InvitePreviewResponse {
  code: string;
  group_name: string;
  valid: boolean;
  reason: 'revoked' | 'expired' | 'max_uses' | string | null;
  role?: AssignableGroupRole;
}

export interface UserLocationDto {
  latitude: number;
  longitude: number;
  timezone: string;
  calculation_method: CalculationMethod;
  madhab: Madhab;
}

export interface UserLocationResponse {
  configured: boolean;
  location: UserLocationDto | null;
}

export interface UserDto {
  id: string;
  email: string | null;
  display_name: string;
  avatar_url: string | null;
  location: UserLocationDto | null;
  role?: string | null;
  is_owner?: boolean;
}

export interface AuthResponse {
  token: string;
  user: UserDto;
}

export interface HandoffInitResponse {
  handoff_id: string;
  poll_secret: string;
  expires_in_seconds: number;
}

export interface HandoffCompleteResponse {
  ok: boolean;
  user: UserDto;
}

export type HandoffPollResponse =
  | { status: 'pending' }
  | { status: 'completed'; token: string; user: UserDto };

export interface GroupSummaryDto {
  id: string;
  name: string;
  role: MemberRole;
  member_count: number;
  spectator_count?: number;
  timezone: string;
}

export interface GroupMemberDto {
  user_id: string;
  display_name: string;
  email: string | null;
  avatar_url: string | null;
  role: MemberRole;
  joined_at: string;
  timezone: string | null;
}

export interface GroupDetailDto {
  id: string;
  name: string;
  timezone: string;
  scoring_config: GroupScoringConfig;
  my_role: MemberRole;
  members: GroupMemberDto[];
}

export interface LeaveGroupResponse {
  ok: boolean;
  group_deleted: boolean;
  new_admin_user_id: string | null;
}

export interface InviteDto {
  code: string;
  web_link: string;
  app_link: string;
  expires_at: string | null;
  max_uses: number | null;
  role?: AssignableGroupRole;
}

export interface PrayerLogDto {
  id: string;
  user_id: string;
  prayer_date: string;
  prayer: PrayerName;
  prayed_at: string;
  logged_at: string;
  window_start: string;
  window_end: string;
  is_late: boolean;
}

export type WeekDayStatus =
  | 'completed'
  | 'preserved'
  | 'in_progress'
  | 'at_risk'
  | 'missed'
  | 'upcoming'
  | 'before_signup';

export type StreakStatus = 'active' | 'at_risk' | 'inactive';

export interface StreakWeekDayDto {
  date: string;
  weekday: string;
  status: WeekDayStatus;
  logged_count: number;
  on_time_count: number;
  late_count: number;
  same_day_count: number;
  isha_logged: boolean;
  is_active_prayer_day: boolean;
}

export interface UserStreakSummaryDto {
  active_streak: number;
  streak_status: StreakStatus;
  streak_at_risk: boolean;
  active_prayer_date: string;
  active_day_completed: boolean;
  active_day_preserved: boolean;
  active_day_isha_logged: boolean;
  active_day_isha_start: string;
  active_day_isha_end: string;
  at_risk_window_minutes: number;
  week_start: string;
  week_end: string;
  week_completed_days: number;
  week_preserved_days: number;
  week_streak_days: number;
  week_days: StreakWeekDayDto[];
}

export interface UserStreakResponse {
  location_configured: boolean;
  streak: UserStreakSummaryDto | null;
}

export interface PrayerLogMutationResponse extends PrayerLogDto {
  day_completed?: boolean;
  day_preserved?: boolean;
  day_just_completed?: boolean;
  day_just_preserved?: boolean;
  streak?: UserStreakSummaryDto | null;
}

export interface DeletePrayerLogResponse {
  ok?: boolean;
  day_completed?: boolean;
  day_preserved?: boolean;
  streak?: UserStreakSummaryDto | null;
}

export interface PrayerWindowDto {
  prayer: PrayerName;
  window_start: string;
  window_end: string;
  log: PrayerLogDto | null;
}

export type PrayerScheduleItemDto = PrayerWindowDto;

export interface DailyScheduleResponse {
  location_configured: boolean;
  date: string;
  timezone: string | null;
  location: UserLocationDto | null;
  prayers: PrayerWindowDto[];
  day_completed?: boolean;
  day_preserved?: boolean;
  streak?: UserStreakSummaryDto | null;
}

export interface UpcomingScheduleResponse {
  location_configured: boolean;
  timezone: string | null;
  days: DailyScheduleResponse[];
}

export type TodayPrayerSlotState =
  | 'upcoming'
  | 'open'
  | 'missed'
  | 'on_time'
  | 'late'
  | 'later_day';

export interface TodayPrayerSlotDto {
  prayer: PrayerName;
  state: TodayPrayerSlotState;
  window_end?: string | null;
}

export interface LeaderboardEntryDto {
  rank: number;
  user_id: string;
  display_name: string;
  avatar_url: string | null;
  role: MemberRole;
  total_points: number;
  prayers_logged: number;
  on_time_count: number;
  late_count: number;
  per_prayer_points: Record<PrayerName, number>;
  active_streak?: number;
  streak_status?: StreakStatus;
  weekly_multiplier?: number;
  weekly_multiplier_pct?: number;
  completed_days_count?: number;
  day_completion_bonus_points?: number;
  member_timezone?: string | null;
  today_prayer_date?: string | null;
  today_prayers?: GroupPrayerLogItem[];
  today_prayer_slots?: TodayPrayerSlotDto[];
}

export interface LeaderboardQuery {
  month?: string;
  date?: string;
}

export interface LeaderboardResponse {
  group_id: string;
  month: string;
  timezone: string;
  as_of_date?: string;
  is_historical_snapshot?: boolean;
  is_month_complete: boolean;
  winner_user_id: string | null;
  entries: LeaderboardEntryDto[];
}

export type LeaderboardResponseDto = LeaderboardResponse;

export type PrayerLogTimingStatus = 'on_time' | 'late' | 'later_day';

export type GroupPrayerLogsSort = 'recent' | 'prayer_time';

export interface GroupPrayerLogsQuery {
  month?: string;
  date?: string;
  user_id?: string;
  prayer?: PrayerName;
  status?: PrayerLogTimingStatus;
  sort?: GroupPrayerLogsSort;
  limit?: number;
  cursor?: string;
}

export interface GroupPrayerLogsSummary {
  total_logs: number;
  on_time_count: number;
  late_count: number;
  later_day_count: number;
  total_prayer_points: number;
  completed_days_count: number;
  day_completion_bonus_points: number;
}

export interface GroupPrayerLogItem {
  id: string;
  user_id: string;
  display_name: string;
  avatar_url: string | null;
  role: MemberRole;
  member_timezone: string | null;
  prayer_date: string;
  prayer: PrayerName;
  prayed_at: string;
  logged_at: string;
  window_start: string;
  window_end: string;
  is_late: boolean;
  timing_status: PrayerLogTimingStatus;
  elapsed_minutes: number;
  in_grace_period: boolean;
  minutes_late: number | null;
  logged_delay_minutes: number;
  is_backdated: boolean;
  base_points: number;
  multiplier_pct: number;
  points: number;
  day_logged_count: number;
  day_on_time_count: number;
  day_is_completed: boolean;
  day_is_preserved: boolean;
  day_completion_bonus: number;
}

export interface GroupPrayerLogsResponse {
  group_id: string;
  month: string;
  timezone: string;
  is_month_complete: boolean;
  sort: GroupPrayerLogsSort;
  summary: GroupPrayerLogsSummary;
  items: GroupPrayerLogItem[];
  next_cursor: string | null;
  has_more: boolean;
}

export interface CreateGroupRequest {
  name: string;
  timezone?: string;
  scoring_config?: GroupScoringConfig;
}

export interface UpdateGroupRequest {
  name?: string;
  timezone?: string;
}

export type UpdateMyLocationRequest = UserLocationDto;

export interface LogPrayerRequest {
  prayer_date: string;
  prayer: PrayerName;
  prayed_at?: string | null;
}

export interface CreateInviteRequest {
  expires_in_hours?: number;
  max_uses?: number | null;
  role?: AssignableGroupRole;
}

export interface UpdateMemberRoleRequest {
  role: AssignableGroupRole;
}

export interface UpdateMeRequest {
  display_name?: string;
  avatar_url?: string;
}
