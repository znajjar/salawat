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

export type MemberRole = 'admin' | 'member';

export type ThemeMode = 'system' | 'light' | 'dark';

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
}

export interface PublicConfigResponse {
  google_auth_enabled: boolean;
  dev_auth_enabled: boolean;
  public_base_url: string;
  google_client_id: string | null;
  vapid_public_key?: string | null;
}

export interface ReminderSettingsDto {
  enabled: boolean;
  minutes_before_end: number;
}

export interface UpdateReminderSettingsRequest {
  enabled?: boolean;
  minutes_before_end?: number;
}

export interface PushSubscriptionPayload {
  endpoint: string;
  keys: {
    p256dh: string;
    auth: string;
  };
  user_agent?: string;
}

export interface TestReminderResponse {
  sent: number;
  failed: number;
  removed: number;
}

export interface InvitePreviewResponse {
  code: string;
  group_name: string;
  valid: boolean;
  reason: 'revoked' | 'expired' | 'max_uses' | string | null;
}

export interface UserDto {
  id: string;
  email: string | null;
  display_name: string;
  avatar_url: string | null;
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
  timezone: string;
  calculation_method: CalculationMethod;
  madhab: Madhab;
}

export interface EffectiveLocationDto {
  uses_group_default: boolean;
  latitude: number;
  longitude: number;
  timezone: string;
  calculation_method: CalculationMethod;
  madhab: Madhab;
}

export interface GroupMemberDto {
  user_id: string;
  display_name: string;
  email: string | null;
  avatar_url: string | null;
  role: MemberRole;
  joined_at: string;
  timezone: string;
  has_custom_location: boolean;
}

export interface GroupDetailDto {
  id: string;
  name: string;
  latitude: number;
  longitude: number;
  timezone: string;
  calculation_method: CalculationMethod;
  madhab: Madhab;
  scoring_config: GroupScoringConfig;
  my_role: MemberRole;
  my_location: EffectiveLocationDto;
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
}

export interface PrayerLogDto {
  id: string;
  group_id: string;
  user_id: string;
  prayer_date: string;
  prayer: PrayerName;
  prayed_at: string;
  logged_at: string;
  window_start: string;
  window_end: string;
  points: number;
  is_late: boolean;
}

export interface PrayerScheduleItemDto {
  prayer: PrayerName;
  window_start: string;
  window_end: string;
  rule: PrayerScoringRule;
  log: PrayerLogDto | null;
}

export interface DailyScheduleResponse {
  group_id: string;
  date: string;
  timezone: string;
  late_points: number;
  prayers: PrayerScheduleItemDto[];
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
}

export interface LeaderboardResponse {
  group_id: string;
  month: string;
  timezone: string;
  is_month_complete: boolean;
  winner_user_id: string | null;
  entries: LeaderboardEntryDto[];
}

export interface CreateGroupRequest {
  name: string;
  latitude: number;
  longitude: number;
  timezone: string;
  calculation_method: CalculationMethod;
  madhab: Madhab;
  scoring_config?: GroupScoringConfig;
}

export interface UpdateGroupRequest {
  name?: string;
  latitude?: number;
  longitude?: number;
  timezone?: string;
  calculation_method?: CalculationMethod;
  madhab?: Madhab;
}

export interface UpdateMyLocationRequest {
  latitude: number;
  longitude: number;
  timezone: string;
  calculation_method: CalculationMethod;
  madhab: Madhab;
}

export interface LogPrayerRequest {
  prayer_date: string;
  prayer: PrayerName;
  prayed_at?: string | null;
}

export interface CreateInviteRequest {
  expires_in_hours?: number;
  max_uses?: number | null;
}

export interface UpdateMeRequest {
  display_name?: string;
  avatar_url?: string;
}
