import type { GroupDetailDto, GroupMemberDto, GroupSummaryDto } from '../types/api';
import { canChangeMemberRole } from './spectatorMode';

export { canChangeMemberRole };

export interface LeaveConfirmationCopy {
  title: string;
  body: string;
  confirmLabel: string;
  willDeleteGroup: boolean;
  nextAdminName: string | null;
}

/**
 * Returns true if the current user is allowed to kick `member` from `group`.
 */
export function canKickMember(
  group: GroupDetailDto,
  currentUserId: string | null | undefined,
  member: GroupMemberDto
): boolean {
  if (group.my_role !== 'admin') return false;
  if (!currentUserId || member.user_id === currentUserId) return false;
  return member.role !== 'admin';
}

/**
 * Mirrors backend admin handoff order (`AND role = 'member' ORDER BY joined_at ASC, user_id ASC LIMIT 1`):
 * if the leaving user is the sole remaining admin and other competing members exist, returns
 * the competing member who will automatically become the new admin. Spectators are NEVER promoted.
 */
export function getNextAdminCandidate(
  group: GroupDetailDto,
  currentUserId: string | null | undefined
): GroupMemberDto | null {
  if (group.my_role !== 'admin' || !currentUserId) return null;

  const remainingCompeting = group.members.filter(
    (m) => m.user_id !== currentUserId && m.role !== 'spectator'
  );
  if (remainingCompeting.length === 0) return null;
  if (remainingCompeting.some((m) => m.role === 'admin')) return null;

  const sorted = [...remainingCompeting].sort((a, b) => {
    const joinedCmp = a.joined_at.localeCompare(b.joined_at);
    if (joinedCmp !== 0) return joinedCmp;
    return a.user_id.localeCompare(b.user_id);
  });
  return sorted[0] ?? null;
}

export function buildLeaveConfirmationCopy(
  group: GroupDetailDto,
  currentUserId: string | null | undefined
): LeaveConfirmationCopy {
  if (group.my_role === 'spectator') {
    return {
      title: `Stop watching "${group.name}"?`,
      body: `You will stop viewing "${group.name}" and its prayer progress. You'll need a new invite link to watch again.`,
      confirmLabel: 'Leave Group',
      willDeleteGroup: false,
      nextAdminName: null,
    };
  }

  const remainingOthers = group.members.filter((m) => m.user_id !== currentUserId);
  const remainingCompeting = remainingOthers.filter((m) => m.role !== 'spectator');
  const remainingSpectators = remainingOthers.filter((m) => m.role === 'spectator');

  if (remainingCompeting.length === 0) {
    const spectatorSuffix =
      remainingSpectators.length > 0
        ? ` and remove ${remainingSpectators.length} ${remainingSpectators.length === 1 ? 'spectator' : 'spectators'}`
        : '';
    return {
      title: `Leave and delete "${group.name}"?`,
      body:
        remainingSpectators.length > 0
          ? `You are the only competing member in "${group.name}". Leaving will permanently delete this group, its history${spectatorSuffix}.`
          : `You are the only member in "${group.name}". Leaving will permanently delete this group and its history.`,
      confirmLabel: 'Leave & Delete',
      willDeleteGroup: true,
      nextAdminName: null,
    };
  }

  const nextAdmin = getNextAdminCandidate(group, currentUserId);
  if (nextAdmin) {
    return {
      title: `Leave "${group.name}"?`,
      body: `You are the group admin. Leaving will transfer admin privileges to ${nextAdmin.display_name} and remove you from the leaderboard.`,
      confirmLabel: 'Leave Group',
      willDeleteGroup: false,
      nextAdminName: nextAdmin.display_name,
    };
  }

  return {
    title: `Leave "${group.name}"?`,
    body: `You will be removed from "${group.name}" and its leaderboard. You'll need a new invite link to rejoin.`,
    confirmLabel: 'Leave Group',
    willDeleteGroup: false,
    nextAdminName: null,
  };
}

/**
 * Picks the next active group ID from the user's groups list, preferring
 * `preferredGroupId` when still present and not excluded, otherwise the first
 * remaining group, or null when the user has 0 remaining groups.
 */
export function resolveNextActiveGroupId(
  groups: readonly Pick<GroupSummaryDto, 'id'>[],
  preferredGroupId?: string | null,
  excludedGroupId?: string | null
): string | null {
  const eligible = excludedGroupId ? groups.filter((g) => g.id !== excludedGroupId) : groups;
  if (eligible.length === 0) return null;
  if (preferredGroupId && eligible.some((g) => g.id === preferredGroupId)) {
    return preferredGroupId;
  }
  return eligible[0]?.id ?? null;
}
