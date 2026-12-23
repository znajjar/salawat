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
});
