import { describe, expect, it } from 'vitest';
import {
  buildFallbackSpectatorAlertGroup,
  canChangeMemberRole,
  coerceTabForRole,
  formatMemberRoleLabel,
  getNextToggleRole,
  getRoleBadgeClass,
  isCompetingRole,
  isPureSpectatorUser,
  isSpectatorRole,
  partitionGroupMembers,
  resolveSpectatorAlertGroupForActiveGroup,
  resolveViewerTimezone,
  resolveVisibleNavTabs,
} from '../spectatorMode';
import type {
  GroupDetailDto,
  GroupMemberDto,
  SpectatorAlertGroupDto,
  UserLocationDto,
} from '../../types/api';

const SAMPLE_LOCATION: UserLocationDto = {
  latitude: 31.9539,
  longitude: 35.9106,
  timezone: 'Asia/Amman',
  calculation_method: 'jordan_awqaf',
  madhab: 'shafi',
};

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

describe('spectatorMode policy & helpers', () => {
  it('identifies spectator vs competing roles accurately', () => {
    expect(isSpectatorRole('spectator')).toBe(true);
    expect(isSpectatorRole('member')).toBe(false);
    expect(isSpectatorRole('admin')).toBe(false);
    expect(isSpectatorRole(null)).toBe(false);
    expect(isSpectatorRole(undefined)).toBe(false);

    expect(isCompetingRole('admin')).toBe(true);
    expect(isCompetingRole('member')).toBe(true);
    expect(isCompetingRole('spectator')).toBe(false);
    expect(isCompetingRole(null)).toBe(false);
  });

  it('detects pure spectators vs solo, mixed-role, configured-location, and opted-in users', () => {
    const noLocUser = { location: null };
    const configuredUser = { location: SAMPLE_LOCATION };

    // 0 groups stays in full mode for solo prayer tracking
    expect(isPureSpectatorUser([], noLocUser, false)).toBe(false);

    // 1 or more spectator-only groups without location or opt-in -> pure spectator
    expect(isPureSpectatorUser([{ role: 'spectator' }], noLocUser, false)).toBe(true);
    expect(
      isPureSpectatorUser([{ role: 'spectator' }, { role: 'spectator' }], noLocUser, false)
    ).toBe(true);

    // Mixed-role (participates in one group, spectates another) -> full mode
    expect(
      isPureSpectatorUser([{ role: 'member' }, { role: 'spectator' }], noLocUser, false)
    ).toBe(false);
    expect(
      isPureSpectatorUser([{ role: 'admin' }, { role: 'spectator' }], noLocUser, false)
    ).toBe(false);

    // User already configured personal prayer location -> full mode
    expect(isPureSpectatorUser([{ role: 'spectator' }], configuredUser, false)).toBe(false);

    // User explicitly opted into personal prayer tracking -> full mode
    expect(isPureSpectatorUser([{ role: 'spectator' }], noLocUser, true)).toBe(false);
  });

  it('resolves visible nav tabs and coerces today -> leaderboard for pure spectators', () => {
    expect(resolveVisibleNavTabs(true)).toEqual(['leaderboard', 'settings']);
    expect(resolveVisibleNavTabs(false)).toEqual(['today', 'leaderboard', 'settings']);

    expect(coerceTabForRole('today', true)).toBe('leaderboard');
    expect(coerceTabForRole('leaderboard', true)).toBe('leaderboard');
    expect(coerceTabForRole('settings', true)).toBe('settings');

    expect(coerceTabForRole('today', false)).toBe('today');
    expect(coerceTabForRole('leaderboard', false)).toBe('leaderboard');
    expect(coerceTabForRole('settings', false)).toBe('settings');
  });

  it('enforces admin-only role changes on non-admin other members', () => {
    const admin = makeMember({ user_id: 'u1', display_name: 'Omar', role: 'admin' });
    const otherAdmin = makeMember({ user_id: 'u2', display_name: 'Nadia', role: 'admin' });
    const member = makeMember({ user_id: 'u3', display_name: 'Zaid', role: 'member' });
    const spectator = makeMember({ user_id: 'u4', display_name: 'Baba', role: 'spectator' });

    expect(canChangeMemberRole('admin', member, 'u1')).toBe(true);
    expect(canChangeMemberRole('admin', spectator, 'u1')).toBe(true);
    expect(canChangeMemberRole('admin', admin, 'u1')).toBe(false);
    expect(canChangeMemberRole('admin', otherAdmin, 'u1')).toBe(false);
    expect(canChangeMemberRole('admin', member, null)).toBe(false);

    expect(canChangeMemberRole('member', spectator, 'u3')).toBe(false);
    expect(canChangeMemberRole('spectator', member, 'u4')).toBe(false);
    expect(canChangeMemberRole(null, member, 'u1')).toBe(false);

    expect(getNextToggleRole('member')).toBe('spectator');
    expect(getNextToggleRole('spectator')).toBe('member');
    expect(getNextToggleRole('admin')).toBeNull();
  });

  it('partitions members cleanly into competing participants and spectators', () => {
    const members = [
      makeMember({ user_id: 'u1', display_name: 'Omar', role: 'admin' }),
      makeMember({ user_id: 'u2', display_name: 'Mama', role: 'spectator' }),
      makeMember({ user_id: 'u3', display_name: 'Zaid', role: 'member' }),
      makeMember({ user_id: 'u4', display_name: 'Baba', role: 'spectator' }),
    ];

    const { competing, spectators } = partitionGroupMembers(members);
    expect(competing.map((m) => m.user_id)).toEqual(['u1', 'u3']);
    expect(spectators.map((m) => m.user_id)).toEqual(['u2', 'u4']);
  });

  it('formats role labels and badge classes consistently', () => {
    expect(formatMemberRoleLabel('admin')).toBe('Admin');
    expect(formatMemberRoleLabel('admin', { detailedAdmin: true })).toBe('Admin (Competing)');
    expect(formatMemberRoleLabel('member')).toBe('Member');
    expect(formatMemberRoleLabel('spectator')).toBe('Spectator');

    expect(getRoleBadgeClass('admin')).toBe('badge-primary');
    expect(getRoleBadgeClass('member')).toBe('badge-secondary');
    expect(getRoleBadgeClass('spectator')).toBe('badge-spectator');
  });

  it('prefers device timezone for spectators without a personal location', () => {
    expect(resolveViewerTimezone('Asia/Amman', null, 'Europe/London', 'America/New_York')).toBe(
      'Asia/Amman'
    );
    expect(resolveViewerTimezone(null, null, 'Europe/London', 'Asia/Amman')).toBe('Europe/London');
    expect(resolveViewerTimezone(null, null, 'Invalid/Zone', 'Asia/Amman')).toBe('Asia/Amman');
    expect(resolveViewerTimezone(null, null, null, null)).toBe('UTC');
  });

  it('synthesizes a safe fallback SpectatorAlertGroupDto for active spectated groups', () => {
    const group: Pick<GroupDetailDto, 'id' | 'name' | 'timezone' | 'members'> = {
      id: 'grp-family',
      name: 'Family',
      timezone: 'Asia/Amman',
      members: [
        makeMember({
          user_id: 'u1',
          display_name: 'Omar',
          role: 'admin',
          timezone: 'Asia/Amman',
          avatar_url: 'https://example.com/omar.png',
        }),
        makeMember({
          user_id: 'u2',
          display_name: 'Mama',
          role: 'spectator',
          timezone: null,
        }),
        makeMember({
          user_id: 'u3',
          display_name: 'Zaid',
          role: 'member',
          timezone: null,
        }),
        makeMember({
          user_id: 'u4',
          display_name: 'Nadia',
          role: 'member',
          timezone: '   ',
        }),
      ],
    };

    const fallback = buildFallbackSpectatorAlertGroup(group);
    expect(fallback).toEqual({
      group_id: 'grp-family',
      group_name: 'Family',
      group_timezone: 'Asia/Amman',
      enabled: false,
      minutes_before_end: 15,
      isha_bedtime_enabled: true,
      isha_bedtime: '22:00',
      participants: [
        {
          user_id: 'u1',
          display_name: 'Omar',
          avatar_url: 'https://example.com/omar.png',
          timezone: 'Asia/Amman',
          location_configured: true,
          watched: true,
        },
        {
          user_id: 'u3',
          display_name: 'Zaid',
          avatar_url: null,
          timezone: null,
          location_configured: false,
          watched: true,
        },
        {
          user_id: 'u4',
          display_name: 'Nadia',
          avatar_url: null,
          timezone: null,
          location_configured: false,
          watched: true,
        },
      ],
    });

    // Group with only spectators -> empty participants list
    const emptyFallback = buildFallbackSpectatorAlertGroup({
      id: 'grp-empty',
      name: 'Empty',
      timezone: 'UTC',
      members: [makeMember({ user_id: 'u2', display_name: 'Mama', role: 'spectator' })],
    });
    expect(emptyFallback.participants).toEqual([]);
  });

  it('resolves spectator alert config only for spectators and falls back when server list is cold', () => {
    const serverConfig: SpectatorAlertGroupDto = {
      group_id: 'grp-family',
      group_name: 'Family',
      group_timezone: 'Asia/Amman',
      enabled: true,
      minutes_before_end: 30,
      isha_bedtime_enabled: false,
      isha_bedtime: '23:00',
      participants: [
        {
          user_id: 'u1',
          display_name: 'Omar',
          avatar_url: null,
          timezone: 'Asia/Amman',
          location_configured: true,
          watched: false,
        },
      ],
    };

    const baseGroup = {
      id: 'grp-family',
      name: 'Family',
      timezone: 'Asia/Amman',
      members: [makeMember({ user_id: 'u1', display_name: 'Omar', role: 'admin' })],
    };

    // Null/undefined group -> null
    expect(resolveSpectatorAlertGroupForActiveGroup(null, [serverConfig])).toBeNull();
    expect(resolveSpectatorAlertGroupForActiveGroup(undefined, [serverConfig])).toBeNull();

    // Non-spectator roles -> NEVER receive spectator alerts even if server list has an entry
    expect(
      resolveSpectatorAlertGroupForActiveGroup({ ...baseGroup, my_role: 'admin' }, [serverConfig])
    ).toBeNull();
    expect(
      resolveSpectatorAlertGroupForActiveGroup({ ...baseGroup, my_role: 'member' }, [serverConfig])
    ).toBeNull();

    // Spectator with server config present -> uses exact server config
    expect(
      resolveSpectatorAlertGroupForActiveGroup({ ...baseGroup, my_role: 'spectator' }, [
        serverConfig,
      ])
    ).toBe(serverConfig);

    // Spectator on cold load (missing from server list) -> synthesizes safe default
    const coldFallback = resolveSpectatorAlertGroupForActiveGroup(
      { ...baseGroup, my_role: 'spectator' },
      []
    );
    expect(coldFallback).toEqual({
      group_id: 'grp-family',
      group_name: 'Family',
      group_timezone: 'Asia/Amman',
      enabled: false,
      minutes_before_end: 15,
      isha_bedtime_enabled: true,
      isha_bedtime: '22:00',
      participants: [
        {
          user_id: 'u1',
          display_name: 'Omar',
          avatar_url: null,
          timezone: 'Asia/Amman',
          location_configured: true,
          watched: true,
        },
      ],
    });
  });
});
