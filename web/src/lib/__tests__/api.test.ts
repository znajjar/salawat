import { afterEach, describe, expect, it, vi } from 'vitest';
import { ApiClient, ApiError } from '../api';

function createStrictWebIdlFetch(
  handler: (input: RequestInfo | URL, init?: RequestInit) => Promise<Response>
): typeof fetch {
  return function strictFetch(
    this: unknown,
    input: RequestInfo | URL,
    init?: RequestInit
  ): Promise<Response> {
    if (this !== undefined && this !== globalThis) {
      throw new TypeError("Failed to execute 'fetch' on 'Window': Illegal invocation");
    }
    return handler(input, init);
  } as typeof fetch;
}

describe('ApiClient transport & response validation', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('rejects 200 OK HTML SPA fallback responses with ApiError instead of returning {}', async () => {
    const htmlFallback = '<!doctype html><html><body><div id="root"></div></body></html>';

    // With explicit text/html Content-Type
    const htmlFetch = vi.fn(
      async () =>
        new Response(htmlFallback, {
          status: 200,
          headers: { 'Content-Type': 'text/html; charset=utf-8' },
        })
    );
    const apiHtml = new ApiClient({
      baseUrl: '',
      getToken: () => null,
      fetchImpl: htmlFetch as typeof fetch,
    });

    await expect(apiHtml.getConfig()).rejects.toSatisfy((err: unknown) => {
      expect(err).toBeInstanceOf(ApiError);
      expect((err as ApiError).status).toBe(200);
      expect((err as ApiError).message).toMatch(/HTML|non-JSON/i);
      return true;
    });

    // Without text/html header (malformed non-JSON body on 200 OK)
    const malformedFetch = vi.fn(
      async () =>
        new Response(htmlFallback, {
          status: 200,
          headers: { 'Content-Type': 'text/plain' },
        })
    );
    const apiMalformed = new ApiClient({
      baseUrl: '',
      getToken: () => null,
      fetchImpl: malformedFetch as typeof fetch,
    });

    await expect(apiMalformed.getConfig()).rejects.toSatisfy((err: unknown) => {
      expect(err).toBeInstanceOf(ApiError);
      expect((err as ApiError).status).toBe(200);
      expect((err as ApiError).message).toMatch(/non-JSON/i);
      return true;
    });
  });

  it('rejects 200 OK HTML SPA fallback even after a 401 token refresh retry', async () => {
    let calls = 0;
    const fetchMock = vi.fn(async () => {
      calls += 1;
      if (calls === 1) {
        return new Response(JSON.stringify({ error: 'expired' }), {
          status: 401,
          headers: { 'Content-Type': 'application/json' },
        });
      }
      return new Response('<!doctype html><html>SPA fallback</html>', {
        status: 200,
        headers: { 'Content-Type': 'text/html' },
      });
    });

    const onUnauthorized = vi.fn();
    const api = new ApiClient({
      baseUrl: 'https://api.example.com',
      getToken: () => 'old-token',
      refreshToken: async () => 'new-token',
      onUnauthorized,
      fetchImpl: fetchMock as typeof fetch,
    });

    await expect(api.getMe()).rejects.toSatisfy((err: unknown) => {
      expect(err).toBeInstanceOf(ApiError);
      expect((err as ApiError).status).toBe(200);
      return true;
    });
    expect(onUnauthorized).not.toHaveBeenCalled();
  });

  it('still allows 204 No Content and genuinely empty 200 OK responses', async () => {
    const fetch204 = vi.fn(async () => new Response(null, { status: 204 }));
    const api204 = new ApiClient({
      baseUrl: 'https://api.example.com',
      getToken: () => 'tok',
      fetchImpl: fetch204 as typeof fetch,
    });
    expect(await api204.deleteLog('log-1')).toEqual({});

    const fetchEmpty200 = vi.fn(async () => new Response('', { status: 200 }));
    const apiEmpty200 = new ApiClient({
      baseUrl: 'https://api.example.com',
      getToken: () => 'tok',
      fetchImpl: fetchEmpty200 as typeof fetch,
    });
    expect(await apiEmpty200.deleteLog('log-2')).toEqual({});
  });

  it('invokes fetch without WebIDL Illegal invocation for both global default and injected fetchImpl', async () => {
    const strictGlobal = createStrictWebIdlFetch(async () =>
      new Response(JSON.stringify({ status: 'ok' }), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      })
    );
    vi.stubGlobal('fetch', strictGlobal);

    const apiGlobal = new ApiClient({
      baseUrl: 'https://api.example.com',
      getToken: () => null,
    });
    expect(await apiGlobal.getHealth()).toEqual({ status: 'ok' });

    const strictInjected = createStrictWebIdlFetch(async () =>
      new Response(JSON.stringify({ status: 'ok' }), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      })
    );
    const apiInjected = new ApiClient({
      baseUrl: 'https://api.example.com',
      getToken: () => null,
      fetchImpl: strictInjected,
    });
    expect(await apiInjected.getHealth()).toEqual({ status: 'ok' });
  });

  it('calls GET /api/me/streak with auth header and parses streak summary payload', async () => {
    const seen: Array<{ url: string; method?: string; auth?: string | null }> = [];
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const headers = new Headers(init?.headers);
      seen.push({
        url: String(input),
        method: init?.method,
        auth: headers.get('Authorization'),
      });
      return new Response(
        JSON.stringify({
          location_configured: true,
          streak: {
            active_streak: 10,
            streak_status: 'active',
            streak_at_risk: false,
            active_prayer_date: '2026-12-22',
            active_day_completed: false,
            active_day_preserved: false,
            active_day_isha_logged: false,
            active_day_isha_start: '2026-12-22T15:30:00Z',
            active_day_isha_end: '2026-12-23T02:30:00Z',
            at_risk_window_minutes: 60,
            week_start: '2026-12-20',
            week_end: '2026-12-26',
            week_completed_days: 2,
            week_preserved_days: 0,
            week_streak_days: 2,
            week_days: [],
          },
        }),
        {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        }
      );
    });

    const api = new ApiClient({
      baseUrl: 'https://api.example.com',
      getToken: () => 'secret-tok',
      fetchImpl: fetchMock as typeof fetch,
    });

    const res = await api.getMyStreak();
    expect(seen).toEqual([
      {
        url: 'https://api.example.com/api/me/streak',
        method: 'GET',
        auth: 'Bearer secret-tok',
      },
    ]);
    expect(res.location_configured).toBe(true);
    expect(res.streak?.active_streak).toBe(10);
    expect(res.streak?.week_completed_days).toBe(2);
  });

  it('calls GET /api/groups/{group_id}/leaderboard/logs with filters and parses response', async () => {
    const seenUrls: string[] = [];
    const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
      seenUrls.push(String(input));
      return new Response(
        JSON.stringify({
          group_id: 'grp-1',
          month: '2026-12',
          timezone: 'Asia/Amman',
          is_month_complete: false,
          sort: 'recent',
          summary: {
            total_logs: 1,
            on_time_count: 1,
            late_count: 0,
            later_day_count: 0,
            total_prayer_points: 240,
            completed_days_count: 0,
            day_completion_bonus_points: 0,
          },
          items: [
            {
              id: 'log-1',
              user_id: 'u-tariq',
              display_name: 'Tariq',
              avatar_url: null,
              role: 'member',
              member_timezone: 'Europe/Warsaw',
              prayer_date: '2026-12-23',
              prayer: 'fajr',
              prayed_at: '2026-12-23T04:38:00Z',
              logged_at: '2026-12-23T05:16:00Z',
              window_start: '2026-12-23T04:30:00Z',
              window_end: '2026-12-23T06:42:00Z',
              is_late: false,
              timing_status: 'on_time',
              elapsed_minutes: 8,
              in_grace_period: true,
              minutes_late: null,
              logged_delay_minutes: 38,
              is_backdated: true,
              base_points: 150,
              multiplier_pct: 160,
              points: 240,
              day_logged_count: 4,
              day_on_time_count: 4,
              day_is_completed: false,
              day_is_preserved: false,
              day_completion_bonus: 0,
            },
          ],
          next_cursor: 'cur-2',
          has_more: true,
        }),
        {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        }
      );
    });

    const api = new ApiClient({
      baseUrl: 'https://api.example.com',
      getToken: () => 'tok-123',
      fetchImpl: fetchMock as typeof fetch,
    });

    const res = await api.getGroupLeaderboardLogs('grp-1', {
      month: '2026-12',
      user_id: 'u-tariq',
      prayer: 'fajr',
      status: 'on_time',
      sort: 'recent',
      limit: 50,
      cursor: 'cur-1',
    });

    expect(seenUrls).toEqual([
      'https://api.example.com/api/groups/grp-1/leaderboard/logs?month=2026-12&user_id=u-tariq&prayer=fajr&status=on_time&sort=recent&limit=50&cursor=cur-1',
    ]);
    expect(res.summary.total_prayer_points).toBe(240);
    expect(res.items[0].timing_status).toBe('on_time');
    expect(res.items[0].is_backdated).toBe(true);
    expect(res.has_more).toBe(true);
    expect(res.next_cursor).toBe('cur-2');
  });

  it('sends role on createInvite, previews spectator invites, and updates member roles via PATCH', async () => {
    const calls: Array<{ url: string; method?: string; auth?: string | null; body?: string | null }> = [];
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const headers = new Headers(init?.headers);
      const url = String(input);
      calls.push({
        url,
        method: init?.method,
        auth: headers.get('Authorization'),
        body: typeof init?.body === 'string' ? init.body : null,
      });

      if (url.endsWith('/invites')) {
        return new Response(
          JSON.stringify({
            code: 'SPEC1234',
            web_link: 'https://salawat.example.com/join/SPEC1234',
            app_link: 'salawat://join?code=SPEC1234',
            expires_at: null,
            max_uses: null,
            role: 'spectator',
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        );
      }

      if (url.endsWith('/invites/SPEC1234')) {
        return new Response(
          JSON.stringify({
            code: 'SPEC1234',
            group_name: 'Family',
            valid: true,
            reason: null,
            role: 'spectator',
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        );
      }

      return new Response(
        JSON.stringify({
          id: 'grp-1',
          name: 'Family',
          timezone: 'Asia/Amman',
          scoring_config: {},
          my_role: 'admin',
          members: [
            {
              user_id: 'u-baba',
              display_name: 'Baba',
              email: null,
              avatar_url: null,
              role: 'spectator',
              joined_at: '2026-12-01T10:00:00Z',
              timezone: null,
            },
          ],
        }),
        { status: 200, headers: { 'Content-Type': 'application/json' } }
      );
    });

    const api = new ApiClient({
      baseUrl: 'https://api.example.com',
      getToken: () => 'tok-admin',
      fetchImpl: fetchMock as typeof fetch,
    });

    const invite = await api.createInvite('grp-1', { role: 'spectator' });
    expect(invite.role).toBe('spectator');

    const preview = await api.previewInvite('SPEC1234');
    expect(preview.role).toBe('spectator');

    const updated = await api.updateMemberRole('grp-1', 'u/baba', 'spectator');
    expect(updated.members[0].role).toBe('spectator');

    expect(calls).toEqual([
      {
        url: 'https://api.example.com/api/groups/grp-1/invites',
        method: 'POST',
        auth: 'Bearer tok-admin',
        body: JSON.stringify({ role: 'spectator' }),
      },
      {
        url: 'https://api.example.com/api/invites/SPEC1234',
        method: 'GET',
        auth: null,
        body: null,
      },
      {
        url: 'https://api.example.com/api/groups/grp-1/members/u%2Fbaba/role',
        method: 'PATCH',
        auth: 'Bearer tok-admin',
        body: JSON.stringify({ role: 'spectator' }),
      },
    ]);
  });

  it('supports date and legacy month queries on getLeaderboard and parses historical snapshot fields', async () => {
    const seenUrls: string[] = [];
    const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
      seenUrls.push(String(input));
      return new Response(
        JSON.stringify({
          group_id: 'grp-1',
          month: '2026-12',
          timezone: 'Asia/Amman',
          as_of_date: '2026-12-24',
          is_historical_snapshot: true,
          is_month_complete: false,
          winner_user_id: 'u1',
          entries: [],
        }),
        { status: 200, headers: { 'Content-Type': 'application/json' } }
      );
    });

    const api = new ApiClient({
      baseUrl: 'https://api.example.com',
      getToken: () => 'tok-lb',
      fetchImpl: fetchMock as typeof fetch,
    });

    const snapshot = await api.getLeaderboard('grp-1', { date: '2026-12-24' });
    await api.getLeaderboard('grp-1', { month: '2026-11' });
    await api.getLeaderboard('grp-1', '2026-10');
    await api.getLeaderboard('grp-1');

    expect(seenUrls).toEqual([
      'https://api.example.com/api/groups/grp-1/leaderboard?date=2026-12-24',
      'https://api.example.com/api/groups/grp-1/leaderboard?month=2026-11',
      'https://api.example.com/api/groups/grp-1/leaderboard?month=2026-10',
      'https://api.example.com/api/groups/grp-1/leaderboard',
    ]);
    expect(snapshot.as_of_date).toBe('2026-12-24');
    expect(snapshot.is_historical_snapshot).toBe(true);
  });

  it('parses and sends Isha bedtime fields on reminder and spectator alert endpoints with defensive defaults', async () => {
    const calls: Array<{ url: string; method?: string; body?: string | null }> = [];
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      calls.push({
        url,
        method: init?.method,
        body: typeof init?.body === 'string' ? init.body : null,
      });

      if (url.endsWith('/api/me/reminders') && init?.method === 'GET') {
        // Legacy payload missing bedtime fields -> must default to true / "22:00"
        return new Response(JSON.stringify({ enabled: true, minutes_before_end: 15 }), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        });
      }

      if (url.endsWith('/api/me/reminders') && init?.method === 'PATCH') {
        return new Response(
          JSON.stringify({
            enabled: true,
            minutes_before_end: 15,
            isha_bedtime_enabled: false,
            isha_bedtime: '23:15',
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        );
      }

      if (url.endsWith('/api/me/spectator-alerts') && init?.method === 'GET') {
        return new Response(
          JSON.stringify({
            groups: [
              {
                group_id: 'grp-1',
                group_name: 'Family',
                group_timezone: 'Asia/Amman',
                enabled: true,
                minutes_before_end: 20,
                participants: [],
              },
            ],
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        );
      }

      return new Response(
        JSON.stringify({
          group_id: 'grp-1',
          group_name: 'Family',
          group_timezone: 'Asia/Amman',
          enabled: true,
          minutes_before_end: 20,
          isha_bedtime_enabled: true,
          isha_bedtime: '21:30',
          participants: [],
        }),
        { status: 200, headers: { 'Content-Type': 'application/json' } }
      );
    });

    const api = new ApiClient({
      baseUrl: 'https://api.example.com',
      getToken: () => 'tok-rem',
      fetchImpl: fetchMock as typeof fetch,
    });

    const legacyReminder = await api.getReminderSettings();
    expect(legacyReminder).toEqual({
      enabled: true,
      minutes_before_end: 15,
      isha_bedtime_enabled: true,
      isha_bedtime: '22:00',
    });

    const patchedReminder = await api.updateReminderSettings({
      isha_bedtime_enabled: false,
      isha_bedtime: '23:15',
    });
    expect(patchedReminder.isha_bedtime_enabled).toBe(false);
    expect(patchedReminder.isha_bedtime).toBe('23:15');

    const legacySpectator = await api.getSpectatorAlertSettings();
    expect(legacySpectator.groups[0].isha_bedtime_enabled).toBe(true);
    expect(legacySpectator.groups[0].isha_bedtime).toBe('22:00');

    const patchedGroup = await api.updateSpectatorGroupAlert('grp-1', {
      isha_bedtime_enabled: true,
      isha_bedtime: '21:30',
    });
    expect(patchedGroup.isha_bedtime_enabled).toBe(true);
    expect(patchedGroup.isha_bedtime).toBe('21:30');

    expect(calls[1].body).toBe(
      JSON.stringify({ isha_bedtime_enabled: false, isha_bedtime: '23:15' })
    );
    expect(calls[3].body).toBe(
      JSON.stringify({ isha_bedtime_enabled: true, isha_bedtime: '21:30' })
    );
  });
});
