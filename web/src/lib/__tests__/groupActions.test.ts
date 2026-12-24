import { describe, expect, it } from 'vitest';
import {
  buildLeaveConfirmationCopy,
  canChangeMemberRole,
  canKickMember,
  getNextAdminCandidate,
  resolveNextActiveGroupId,
} from '../groupActions';
import type { GroupDetailDto, GroupMemberDto, MemberRole } from '../../types/api';

function makeMember(
  overrides: Partial<GroupMemberDto> & { user_id: string; display_name: string }
): GroupMemberDto {
  return {
    email: null,
    avatar_url: null,
    role: 'member',
    joined_at: '2026-12-01T10:00:00Z',
    timezone: 'Asia/Amman',
    ...overrides,
  };
}

function makeGroup(myRole: MemberRole, members: GroupMemberDto[]): GroupDetailDto {
  const rule = {
    max_points: 100,
    min_points: 20,
    grace_minutes: 15,
    curve: { type: 'linear' as const },
  };
  return {
    id: 'group-1',
    name: 'Amman Family',
    timezone: 'Asia/Amman',
    scoring_config: {
      fajr: rule,
      dhuhr: rule,
      asr: rule,
      maghrib: rule,
      isha: rule,
      late_points: 0,
      day_completion_bonus: 50,
      streak_multiplier_start_pct: 150,
      streak_multiplier_step_pct: 10,
    },
    my_role: myRole,
    members,
  };
}

describe('groupActions', () => {
  const admin = makeMember({
    user_id: 'u1',
    display_name: 'Omar',
    role: 'admin',
    joined_at: '2026-12-01T08:00:00Z',
  });
  const earlyMember = makeMember({
    user_id: 'u2',
    display_name: 'Zaid',
    role: 'member',
    joined_at: '2026-12-02T09:00:00Z',
  });
  const lateMember = makeMember({
    user_id: 'u3',
    display_name: 'Layla',
    role: 'member',
    joined_at: '2026-12-03T09:00:00Z',
  });
  const earlySpectator = makeMember({
    user_id: 'u4',
    display_name: 'Baba',
    role: 'spectator',
    joined_at: '2026-12-01T08:30:00Z',
    timezone: null,
  });
  const secondSpectator = makeMember({
    user_id: 'u5',
    display_name: 'Mama',
    role: 'spectator',
    joined_at: '2026-12-01T08:35:00Z',
    timezone: null,
  });

  it('allows only admins to kick non-admin other members including spectators', () => {
    const adminView = makeGroup('admin', [admin, earlyMember, lateMember, earlySpectator]);
    expect(canKickMember(adminView, 'u1', admin)).toBe(false);
    expect(canKickMember(adminView, 'u1', earlyMember)).toBe(true);
    expect(canKickMember(adminView, 'u1', lateMember)).toBe(true);
    expect(canKickMember(adminView, 'u1', earlySpectator)).toBe(true);

    const memberView = makeGroup('member', [admin, earlyMember, lateMember, earlySpectator]);
    expect(canKickMember(memberView, 'u2', admin)).toBe(false);
    expect(canKickMember(memberView, 'u2', lateMember)).toBe(false);
    expect(canKickMember(memberView, 'u2', earlySpectator)).toBe(false);

    const spectatorView = makeGroup('spectator', [admin, earlyMember, earlySpectator]);
    expect(canKickMember(spectatorView, 'u4', earlyMember)).toBe(false);
  });

  it('allows only admins to toggle roles of non-admin other members', () => {
    expect(canChangeMemberRole('admin', earlyMember, 'u1')).toBe(true);
    expect(canChangeMemberRole('admin', earlySpectator, 'u1')).toBe(true);
    expect(canChangeMemberRole('admin', admin, 'u1')).toBe(false);
    expect(canChangeMemberRole('member', earlySpectator, 'u2')).toBe(false);
    expect(canChangeMemberRole('spectator', earlyMember, 'u4')).toBe(false);
  });

  it('selects earliest-joined competing member for admin handoff and skips spectators', () => {
    const group = makeGroup('admin', [admin, earlySpectator, lateMember, earlyMember]);
    expect(getNextAdminCandidate(group, 'u1')?.user_id).toBe('u2');

    const copy = buildLeaveConfirmationCopy(group, 'u1');
    expect(copy.willDeleteGroup).toBe(false);
    expect(copy.nextAdminName).toBe('Zaid');
    expect(copy.body).toContain('transfer admin privileges to Zaid');
  });

  it('never promotes a spectator and warns sole competing admin that leaving deletes the group', () => {
    const adminAndSpectators = makeGroup('admin', [admin, earlySpectator, secondSpectator]);
    expect(getNextAdminCandidate(adminAndSpectators, 'u1')).toBeNull();

    const copy = buildLeaveConfirmationCopy(adminAndSpectators, 'u1');
    expect(copy.willDeleteGroup).toBe(true);
    expect(copy.nextAdminName).toBeNull();
    expect(copy.confirmLabel).toBe('Leave & Delete');
    expect(copy.body).toContain('permanently delete');
    expect(copy.body).toContain('2 spectators');
  });

  it('builds calm spectator leave confirmation copy without leaderboard language', () => {
    const spectatorView = makeGroup('spectator', [admin, earlyMember, earlySpectator]);
    const copy = buildLeaveConfirmationCopy(spectatorView, 'u4');
    expect(copy.willDeleteGroup).toBe(false);
    expect(copy.nextAdminName).toBeNull();
    expect(copy.title).toContain('Stop watching');
    expect(copy.body).not.toContain('leaderboard');
    expect(copy.confirmLabel).toBe('Leave Group');
  });

  it('warns sole member that leaving deletes the group', () => {
    const soloGroup = makeGroup('admin', [admin]);
    const copy = buildLeaveConfirmationCopy(soloGroup, 'u1');
    expect(copy.willDeleteGroup).toBe(true);
    expect(copy.confirmLabel).toBe('Leave & Delete');
    expect(copy.body).toContain('permanently delete');
  });

  it('builds regular member leave confirmation copy', () => {
    const memberView = makeGroup('member', [admin, earlyMember]);
    const copy = buildLeaveConfirmationCopy(memberView, 'u2');
    expect(copy.willDeleteGroup).toBe(false);
    expect(copy.nextAdminName).toBeNull();
    expect(copy.confirmLabel).toBe('Leave Group');
  });

  it('resolves next active group cleanly across 0, 1, and multiple groups', () => {
    const g1 = { id: 'g1' };
    const g2 = { id: 'g2' };
    const g3 = { id: 'g3' };

    expect(resolveNextActiveGroupId([], 'g1')).toBeNull();
    expect(resolveNextActiveGroupId([g1, g2], 'g2')).toBe('g2');
    expect(resolveNextActiveGroupId([g1, g2], 'missing')).toBe('g1');
    expect(resolveNextActiveGroupId([g1, g2, g3], 'g2', 'g2')).toBe('g1');
    expect(resolveNextActiveGroupId([g1], 'g1', 'g1')).toBeNull();
  });
});
