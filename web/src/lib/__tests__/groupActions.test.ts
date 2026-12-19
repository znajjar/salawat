import { describe, expect, it } from 'vitest';
import {
  buildLeaveConfirmationCopy,
  canKickMember,
  getNextAdminCandidate,
} from '../groupActions';
import type { GroupDetailDto, GroupMemberDto } from '../../types/api';

function makeMember(overrides: Partial<GroupMemberDto> & { user_id: string; display_name: string }): GroupMemberDto {
  return {
    email: null,
    avatar_url: null,
    role: 'member',
    joined_at: '2026-12-01T10:00:00Z',
    timezone: 'Asia/Amman',
    has_custom_location: false,
    ...overrides,
  };
}

function makeGroup(myRole: 'admin' | 'member', members: GroupMemberDto[]): GroupDetailDto {
  const rule = { max_points: 100, min_points: 20, grace_minutes: 15, curve: { type: 'linear' as const } };
  return {
    id: 'group-1',
    name: 'Amman Family',
    latitude: 31.95,
    longitude: 35.945,
    timezone: 'Asia/Amman',
    calculation_method: 'jordan_awqaf',
    madhab: 'shafi',
    scoring_config: { fajr: rule, dhuhr: rule, asr: rule, maghrib: rule, isha: rule, late_points: 0 },
    my_role: myRole,
    my_location: {
      uses_group_default: true,
      latitude: 31.95,
      longitude: 35.945,
      timezone: 'Asia/Amman',
      calculation_method: 'jordan_awqaf',
      madhab: 'shafi',
    },
    members,
  };
}

describe('groupActions', () => {
  const admin = makeMember({ user_id: 'u1', display_name: 'Omar', role: 'admin', joined_at: '2026-12-01T08:00:00Z' });
  const earlyMember = makeMember({ user_id: 'u2', display_name: 'Zaid', role: 'member', joined_at: '2026-12-02T09:00:00Z' });
  const lateMember = makeMember({ user_id: 'u3', display_name: 'Layla', role: 'member', joined_at: '2026-12-03T09:00:00Z' });

  it('allows only admins to kick non-admin other members', () => {
    const adminView = makeGroup('admin', [admin, earlyMember, lateMember]);
    expect(canKickMember(adminView, 'u1', admin)).toBe(false);
    expect(canKickMember(adminView, 'u1', earlyMember)).toBe(true);
    expect(canKickMember(adminView, 'u1', lateMember)).toBe(true);

    const memberView = makeGroup('member', [admin, earlyMember, lateMember]);
    expect(canKickMember(memberView, 'u2', admin)).toBe(false);
    expect(canKickMember(memberView, 'u2', lateMember)).toBe(false);
  });

  it('selects earliest-joined remaining member for admin handoff', () => {
    const group = makeGroup('admin', [admin, lateMember, earlyMember]);
    expect(getNextAdminCandidate(group, 'u1')?.user_id).toBe('u2');

    const copy = buildLeaveConfirmationCopy(group, 'u1');
    expect(copy.willDeleteGroup).toBe(false);
    expect(copy.nextAdminName).toBe('Zaid');
    expect(copy.body).toContain('transfer admin privileges to Zaid');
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
});
