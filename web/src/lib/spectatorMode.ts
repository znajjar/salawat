import type {
  AssignableGroupRole,
  GroupDetailDto,
  GroupMemberDto,
  GroupSummaryDto,
  MemberRole,
  SpectatorAlertGroupDto,
  UserDto,
} from '../types/api';
import { resolveValidTimezone } from './prayerLogFormat';
import {
  DEFAULT_ISHA_BEDTIME,
  DEFAULT_ISHA_BEDTIME_ENABLED,
  DEFAULT_REMINDER_MINUTES,
} from './reminders';

export type MainTab = 'today' | 'leaderboard' | 'settings';

export function isSpectatorRole(role: MemberRole | string | null | undefined): boolean {
  return role === 'spectator';
}

export function isCompetingRole(role: MemberRole | string | null | undefined): boolean {
  return role === 'admin' || role === 'member';
}

/**
 * Pure spectator policy:
 * - True when the user belongs to at least one group, EVERY group has role `'spectator'`,
 *   they have NOT configured a personal prayer location, and they have NOT opted into
 *   personal prayer tracking on this device.
 * - Users with 0 groups remain in full mode so solo prayer tracking keeps working.
 * - Mixed-role users (participating in >=1 group while spectating another) remain in full mode.
 */
export function isPureSpectatorUser(
  groups: readonly Pick<GroupSummaryDto, 'role'>[],
  user: Pick<UserDto, 'location'> | null | undefined,
  hasOptedIntoTracking = false
): boolean {
  if (hasOptedIntoTracking) return false;
  if (user?.location) return false;
  if (groups.length === 0) return false;
  return groups.every((group) => group.role === 'spectator');
}

export function resolveVisibleNavTabs(isPureSpectator: boolean): readonly MainTab[] {
  return isPureSpectator
    ? (['leaderboard', 'settings'] as const)
    : (['today', 'leaderboard', 'settings'] as const);
}

export function coerceTabForRole(tab: MainTab, isPureSpectator: boolean): MainTab {
  if (isPureSpectator && tab === 'today') {
    return 'leaderboard';
  }
  return tab;
}

/**
 * Returns true if a group member with `myRole` is allowed to toggle `targetMember`
 * between `'member'` and `'spectator'`.
 * Admins can switch any non-admin other member between competing participant and spectator.
 */
export function canChangeMemberRole(
  myRole: MemberRole | null | undefined,
  targetMember: Pick<GroupMemberDto, 'user_id' | 'role'>,
  myUserId: string | null | undefined
): boolean {
  if (myRole !== 'admin') return false;
  if (!myUserId || targetMember.user_id === myUserId) return false;
  return targetMember.role === 'member' || targetMember.role === 'spectator';
}

export function getNextToggleRole(role: MemberRole): AssignableGroupRole | null {
  if (role === 'member') return 'spectator';
  if (role === 'spectator') return 'member';
  return null;
}

export function partitionGroupMembers<T extends Pick<GroupMemberDto, 'role'>>(
  members: readonly T[]
): { competing: T[]; spectators: T[] } {
  const competing: T[] = [];
  const spectators: T[] = [];
  for (const member of members) {
    if (member.role === 'spectator') {
      spectators.push(member);
    } else {
      competing.push(member);
    }
  }
  return { competing, spectators };
}

export function formatMemberRoleLabel(
  role: MemberRole,
  options?: { detailedAdmin?: boolean }
): string {
  switch (role) {
    case 'admin':
      return options?.detailedAdmin ? 'Admin (Competing)' : 'Admin';
    case 'spectator':
      return 'Spectator';
    case 'member':
    default:
      return 'Member';
  }
}

export function getRoleBadgeClass(role: MemberRole): string {
  switch (role) {
    case 'admin':
      return 'badge-primary';
    case 'spectator':
      return 'badge-spectator';
    case 'member':
    default:
      return 'badge-secondary';
  }
}

/**
 * Resolves the viewer's preferred local timezone for rendering timestamps and remote-timezone chips.
 * Prefers the user's configured prayer location timezone when set; otherwise falls back to the
 * viewer's device timezone first (so parents without a prayer location see times in their own
 * local clock), then the group's timezone, then UTC.
 */
export function resolveViewerTimezone(
  myLocationTimezone: string | null | undefined,
  userLocationTimezone: string | null | undefined,
  deviceTimezone: string | null | undefined,
  groupTimezone: string | null | undefined
): string {
  return resolveValidTimezone(
    myLocationTimezone,
    userLocationTimezone,
    deviceTimezone,
    groupTimezone
  );
}

/**
 * Synthesizes a safe default SpectatorAlertGroupDto from an active group when
 * server spectator-alert settings have not yet loaded or don't include this group yet.
 */
export function buildFallbackSpectatorAlertGroup(
  group: Pick<GroupDetailDto, 'id' | 'name' | 'timezone' | 'members'>
): SpectatorAlertGroupDto {
  const { competing } = partitionGroupMembers(group.members);
  return {
    group_id: group.id,
    group_name: group.name,
    group_timezone: group.timezone,
    enabled: false,
    minutes_before_end: DEFAULT_REMINDER_MINUTES,
    isha_bedtime_enabled: DEFAULT_ISHA_BEDTIME_ENABLED,
    isha_bedtime: DEFAULT_ISHA_BEDTIME,
    participants: competing.map((member) => {
      const tz = member.timezone?.trim() || null;
      return {
        user_id: member.user_id,
        display_name: member.display_name,
        avatar_url: member.avatar_url,
        timezone: tz,
        location_configured: Boolean(tz),
        watched: true,
      };
    }),
  };
}

/**
 * Resolves the active group's SpectatorAlertGroupDto for a spectator, returning null
 * for admins and competing members and synthesizing safe defaults when the server
 * list hasn't loaded this group yet.
 */
export function resolveSpectatorAlertGroupForActiveGroup(
  group:
    | Pick<GroupDetailDto, 'id' | 'name' | 'timezone' | 'my_role' | 'members'>
    | null
    | undefined,
  spectatorAlertGroups: readonly SpectatorAlertGroupDto[]
): SpectatorAlertGroupDto | null {
  if (!group || !isSpectatorRole(group.my_role)) {
    return null;
  }
  return (
    spectatorAlertGroups.find((item) => item.group_id === group.id) ??
    buildFallbackSpectatorAlertGroup(group)
  );
}
