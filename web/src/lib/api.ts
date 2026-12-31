import { AuthRefreshError } from './auth/types';
import { DEFAULT_ISHA_BEDTIME_ENABLED, normalizeBedtimeHHMM } from './reminders';
import type {
  AssignableGroupRole,
  AuthResponse,
  CreateGroupRequest,
  CreateInviteRequest,
  DailyScheduleResponse,
  DeletePrayerLogResponse,
  GroupDetailDto,
  GroupPrayerLogsQuery,
  GroupPrayerLogsResponse,
  GroupScoringConfig,
  GroupSummaryDto,
  HandoffCompleteResponse,
  HandoffInitResponse,
  HandoffPollResponse,
  InviteDto,
  InvitePreviewResponse,
  LeaderboardQuery,
  LeaderboardResponse,
  LeaveGroupResponse,
  LogPrayerRequest,
  PrayerLogDto,
  PrayerLogMutationResponse,
  PublicConfigResponse,
  PushSubscriptionPayload,
  ReminderSettingsDto,
  SpectatorAlertGroupDto,
  SpectatorAlertSettingsResponse,
  TestReminderResponse,
  UpcomingScheduleResponse,
  UpdateGroupRequest,
  UpdateMeRequest,
  UpdateMemberRoleRequest,
  UpdateMyLocationRequest,
  UpdateReminderSettingsRequest,
  UpdateSpectatorGroupAlertRequest,
  UserDto,
  UserLocationResponse,
  UserStreakResponse,
} from '../types/api';

function normalizeReminderSettingsDto(
  raw: Partial<ReminderSettingsDto> & Pick<ReminderSettingsDto, 'enabled' | 'minutes_before_end'>
): ReminderSettingsDto {
  return {
    ...raw,
    isha_bedtime_enabled:
      typeof raw.isha_bedtime_enabled === 'boolean'
        ? raw.isha_bedtime_enabled
        : DEFAULT_ISHA_BEDTIME_ENABLED,
    isha_bedtime: normalizeBedtimeHHMM(raw.isha_bedtime),
  };
}

function normalizeSpectatorAlertGroupDto(
  raw: Partial<SpectatorAlertGroupDto> &
    Pick<
      SpectatorAlertGroupDto,
      'group_id' | 'group_name' | 'group_timezone' | 'enabled' | 'minutes_before_end' | 'participants'
    >
): SpectatorAlertGroupDto {
  return {
    ...raw,
    isha_bedtime_enabled:
      typeof raw.isha_bedtime_enabled === 'boolean'
        ? raw.isha_bedtime_enabled
        : DEFAULT_ISHA_BEDTIME_ENABLED,
    isha_bedtime: normalizeBedtimeHHMM(raw.isha_bedtime),
  };
}

export class ApiError extends Error {
  readonly status: number;
  readonly isNetworkError: boolean;

  constructor(status: number, message: string, isNetworkError = false) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
    this.isNetworkError = isNetworkError;
  }
}

export interface ApiClientOptions {
  baseUrl?: string;
  getToken: () => string | null | Promise<string | null>;
  refreshToken?: (failedToken: string | null) => Promise<string | null>;
  onUnauthorized?: () => void;
  fetchImpl?: typeof fetch;
}

export class ApiClient {
  private readonly baseUrl: string;
  private readonly getToken: () => string | null | Promise<string | null>;
  private readonly refreshToken?: (failedToken: string | null) => Promise<string | null>;
  private readonly onUnauthorized?: () => void;
  private readonly fetchFn: typeof fetch;

  constructor(options: ApiClientOptions) {
    this.baseUrl = (options.baseUrl ?? '').replace(/\/+$/, '');
    this.getToken = options.getToken;
    this.refreshToken = options.refreshToken;
    this.onUnauthorized = options.onUnauthorized;
    const customFetch = options.fetchImpl;
    this.fetchFn = (input, init) =>
      customFetch && customFetch !== globalThis.fetch
        ? customFetch(input, init)
        : globalThis.fetch(input, init);
  }

  // --- Public endpoints ---

  getHealth(): Promise<{ status: string }> {
    return this.request('GET', '/api/health', { auth: false });
  }

  getConfig(): Promise<PublicConfigResponse> {
    return this.request('GET', '/api/config', { auth: false });
  }

  authGoogle(idToken: string): Promise<AuthResponse> {
    return this.request('POST', '/api/auth/google', {
      auth: false,
      body: { id_token: idToken },
    });
  }

  authDev(displayName: string, email?: string | null): Promise<AuthResponse> {
    const payload: { display_name: string; email?: string } = {
      display_name: displayName.trim(),
    };
    if (email && email.trim()) {
      payload.email = email.trim();
    }
    return this.request('POST', '/api/auth/dev', {
      auth: false,
      body: payload,
    });
  }

  // --- iOS/iPadOS Standalone PWA OAuth Handoff ---

  createAuthHandoff(): Promise<HandoffInitResponse> {
    return this.request('POST', '/api/auth/handoff', {
      auth: false,
      body: {},
    });
  }

  completeAuthHandoff(handoffId: string, idToken: string): Promise<HandoffCompleteResponse> {
    return this.request('POST', `/api/auth/handoff/${encodeURIComponent(handoffId)}/complete`, {
      auth: false,
      body: { id_token: idToken },
    });
  }

  pollAuthHandoff(handoffId: string, pollSecret: string): Promise<HandoffPollResponse> {
    return this.request('GET', `/api/auth/handoff/${encodeURIComponent(handoffId)}`, {
      auth: false,
      headers: {
        'X-Handoff-Secret': pollSecret,
      },
    });
  }

  previewInvite(code: string): Promise<InvitePreviewResponse> {
    return this.request('GET', `/api/invites/${encodeURIComponent(code.trim())}`, {
      auth: false,
    });
  }

  // --- Authenticated per-user endpoints ---

  async logout(allSessions = false): Promise<void> {
    try {
      const q = allSessions ? '?all_sessions=true' : '';
      await this.request('POST', `/api/auth/logout${q}`, {
        auth: true,
        body: {},
        skipAuthRefresh: true,
      });
    } catch {
      // Best-effort server logout
    }
  }

  getMe(): Promise<UserDto> {
    return this.request('GET', '/api/me', { auth: true });
  }

  updateMe(payload: UpdateMeRequest): Promise<UserDto> {
    return this.request('PATCH', '/api/me', { auth: true, body: payload });
  }

  getMyLocation(): Promise<UserLocationResponse> {
    return this.request('GET', '/api/me/location', { auth: true });
  }

  updateMyLocation(payload: UpdateMyLocationRequest): Promise<UserLocationResponse> {
    return this.request('PATCH', '/api/me/location', {
      auth: true,
      body: payload,
    });
  }

  getSchedule(date?: string): Promise<DailyScheduleResponse> {
    const q = date ? `?date=${encodeURIComponent(date)}` : '';
    return this.request('GET', `/api/me/schedule${q}`, { auth: true });
  }

  getMyStreak(): Promise<UserStreakResponse> {
    return this.request('GET', '/api/me/streak', { auth: true });
  }

  getUpcomingSchedule(days = 7): Promise<UpcomingScheduleResponse> {
    return this.request('GET', `/api/me/schedule/upcoming?days=${encodeURIComponent(String(days))}`, {
      auth: true,
    });
  }

  getLogs(month?: string): Promise<PrayerLogDto[]> {
    const q = month ? `?month=${encodeURIComponent(month)}` : '';
    return this.request('GET', `/api/me/logs${q}`, { auth: true });
  }

  logPrayer(payload: LogPrayerRequest): Promise<PrayerLogMutationResponse> {
    return this.request('POST', '/api/me/logs', {
      auth: true,
      body: payload,
    });
  }

  deleteLog(logId: string): Promise<DeletePrayerLogResponse> {
    return this.request('DELETE', `/api/me/logs/${encodeURIComponent(logId)}`, {
      auth: true,
    });
  }

  getReminderSettings(): Promise<ReminderSettingsDto> {
    return this.request<ReminderSettingsDto>('GET', '/api/me/reminders', { auth: true }).then(
      normalizeReminderSettingsDto
    );
  }

  updateReminderSettings(payload: UpdateReminderSettingsRequest): Promise<ReminderSettingsDto> {
    return this.request<ReminderSettingsDto>('PATCH', '/api/me/reminders', {
      auth: true,
      body: payload,
    }).then(normalizeReminderSettingsDto);
  }

  upsertPushSubscription(payload: PushSubscriptionPayload): Promise<{ ok: boolean }> {
    return this.request('POST', '/api/me/push-subscriptions', { auth: true, body: payload });
  }

  deletePushSubscription(
    endpoint: string
  ): Promise<{ ok: boolean; remaining_subscriptions: number }> {
    return this.request('DELETE', '/api/me/push-subscriptions', {
      auth: true,
      body: { endpoint },
    });
  }

  sendTestReminder(endpoint?: string | null): Promise<TestReminderResponse> {
    return this.request('POST', '/api/me/reminders/test', {
      auth: true,
      body: endpoint ? { endpoint } : {},
    });
  }

  getSpectatorAlertSettings(): Promise<SpectatorAlertSettingsResponse> {
    return this.request<SpectatorAlertSettingsResponse>('GET', '/api/me/spectator-alerts', {
      auth: true,
    }).then((res) => ({
      ...res,
      groups: Array.isArray(res.groups) ? res.groups.map(normalizeSpectatorAlertGroupDto) : [],
    }));
  }

  updateSpectatorGroupAlert(
    groupId: string,
    payload: UpdateSpectatorGroupAlertRequest
  ): Promise<SpectatorAlertGroupDto> {
    return this.request<SpectatorAlertGroupDto>(
      'PATCH',
      `/api/me/spectator-alerts/groups/${encodeURIComponent(groupId)}`,
      { auth: true, body: payload }
    ).then(normalizeSpectatorAlertGroupDto);
  }

  sendTestSpectatorAlert(params?: {
    groupId?: string | null;
    endpoint?: string | null;
  }): Promise<TestReminderResponse> {
    const body: { group_id?: string; endpoint?: string } = {};
    if (params?.groupId) body.group_id = params.groupId;
    if (params?.endpoint) body.endpoint = params.endpoint;
    return this.request('POST', '/api/me/spectator-alerts/test', {
      auth: true,
      body,
    });
  }

  // --- Authenticated group & leaderboard endpoints ---

  listGroups(): Promise<GroupSummaryDto[]> {
    return this.request('GET', '/api/groups', { auth: true });
  }

  createGroup(payload: CreateGroupRequest): Promise<GroupDetailDto> {
    return this.request('POST', '/api/groups', { auth: true, body: payload });
  }

  getGroup(groupId: string): Promise<GroupDetailDto> {
    return this.request('GET', `/api/groups/${encodeURIComponent(groupId)}`, { auth: true });
  }

  updateGroup(groupId: string, payload: UpdateGroupRequest): Promise<GroupDetailDto> {
    return this.request('PATCH', `/api/groups/${encodeURIComponent(groupId)}`, {
      auth: true,
      body: payload,
    });
  }

  leaveGroup(groupId: string): Promise<LeaveGroupResponse> {
    return this.request('POST', `/api/groups/${encodeURIComponent(groupId)}/leave`, {
      auth: true,
      body: {},
    });
  }

  kickMember(groupId: string, userId: string): Promise<GroupDetailDto> {
    return this.request(
      'DELETE',
      `/api/groups/${encodeURIComponent(groupId)}/members/${encodeURIComponent(userId)}`,
      { auth: true }
    );
  }

  updateMemberRole(
    groupId: string,
    userId: string,
    role: AssignableGroupRole
  ): Promise<GroupDetailDto> {
    const payload: UpdateMemberRoleRequest = { role };
    return this.request(
      'PATCH',
      `/api/groups/${encodeURIComponent(groupId)}/members/${encodeURIComponent(userId)}/role`,
      { auth: true, body: payload }
    );
  }

  updateScoring(groupId: string, config: GroupScoringConfig): Promise<GroupDetailDto> {
    return this.request('PATCH', `/api/groups/${encodeURIComponent(groupId)}/scoring`, {
      auth: true,
      body: config,
    });
  }

  createInvite(groupId: string, payload: CreateInviteRequest = {}): Promise<InviteDto> {
    return this.request('POST', `/api/groups/${encodeURIComponent(groupId)}/invites`, {
      auth: true,
      body: payload,
    });
  }

  joinInvite(code: string): Promise<GroupDetailDto> {
    return this.request('POST', `/api/invites/${encodeURIComponent(code.trim())}/join`, {
      auth: true,
      body: {},
    });
  }

  getLeaderboard(
    groupId: string,
    params?: string | LeaderboardQuery
  ): Promise<LeaderboardResponse> {
    const search = new URLSearchParams();
    if (typeof params === 'string') {
      if (params) search.set('month', params);
    } else if (params) {
      if (params.date) {
        search.set('date', params.date);
      } else if (params.month) {
        search.set('month', params.month);
      }
    }
    const qs = search.toString();
    const q = qs ? `?${qs}` : '';
    return this.request('GET', `/api/groups/${encodeURIComponent(groupId)}/leaderboard${q}`, {
      auth: true,
    });
  }

  getGroupLeaderboardLogs(
    groupId: string,
    params: GroupPrayerLogsQuery = {}
  ): Promise<GroupPrayerLogsResponse> {
    const search = new URLSearchParams();
    if (params.month) search.set('month', params.month);
    if (params.date) search.set('date', params.date);
    if (params.user_id) search.set('user_id', params.user_id);
    if (params.prayer) search.set('prayer', params.prayer);
    if (params.status) search.set('status', params.status);
    if (params.sort) search.set('sort', params.sort);
    if (params.limit !== undefined) search.set('limit', String(params.limit));
    if (params.cursor) search.set('cursor', params.cursor);
    const qs = search.toString();
    const suffix = qs ? `?${qs}` : '';
    return this.request(
      'GET',
      `/api/groups/${encodeURIComponent(groupId)}/leaderboard/logs${suffix}`,
      { auth: true }
    );
  }

  // --- Transport ---

  private async request<T>(
    method: 'GET' | 'POST' | 'PATCH' | 'DELETE',
    path: string,
    opts: {
      auth: boolean;
      body?: unknown;
      headers?: Record<string, string>;
      skipAuthRefresh?: boolean;
    }
  ): Promise<T> {
    const baseHeaders: Record<string, string> = {
      Accept: 'application/json',
      ...opts.headers,
    };

    let serializedBody: string | undefined;
    if (opts.body !== undefined) {
      baseHeaders['Content-Type'] = 'application/json';
      serializedBody = JSON.stringify(opts.body);
    }

    let usedToken: string | null = null;
    if (opts.auth) {
      try {
        usedToken = await this.getToken();
      } catch (err) {
        if (err instanceof AuthRefreshError) {
          if (err.isTerminal && !opts.skipAuthRefresh) {
            this.onUnauthorized?.();
            throw new ApiError(401, err.message);
          }
          throw new ApiError(err.status, err.message, err.status === 0);
        }
        throw err;
      }
    }

    const executeFetch = async (token: string | null): Promise<Response> => {
      const headers: Record<string, string> = { ...baseHeaders };
      if (opts.auth && token) {
        headers.Authorization = `Bearer ${token}`;
      }
      try {
        return await this.fetchFn(`${this.baseUrl}${path}`, {
          method,
          headers,
          body: serializedBody,
        });
      } catch {
        throw new ApiError(0, 'Network unavailable. Check your connection and try again.', true);
      }
    };

    interface ParsedResponse {
      ok: boolean;
      status: number;
      contentType: string;
      parsedJson: unknown;
      jsonParseFailed: boolean;
      rawText: string;
    }

    const parseResponse = async (resp: Response): Promise<ParsedResponse> => {
      const contentType = (resp.headers.get('content-type') ?? '').toLowerCase();
      const rawText = await resp.text();
      let parsedJson: unknown = null;
      let jsonParseFailed = false;
      if (rawText.trim().length > 0) {
        try {
          parsedJson = JSON.parse(rawText);
        } catch {
          parsedJson = null;
          jsonParseFailed = true;
        }
      }
      return {
        ok: resp.ok,
        status: resp.status,
        contentType,
        parsedJson,
        jsonParseFailed,
        rawText,
      };
    };

    const unwrapOkResult = (res: ParsedResponse): T => {
      if (res.status === 204) {
        return {} as T;
      }
      if (res.contentType.includes('text/html')) {
        throw new ApiError(
          res.status,
          'Server returned an unexpected HTML response instead of JSON.'
        );
      }
      if (res.rawText.trim().length === 0) {
        return {} as T;
      }
      if (res.jsonParseFailed) {
        throw new ApiError(
          res.status,
          'Server returned an unexpected non-JSON response.'
        );
      }
      return res.parsedJson as T;
    };

    const toApiError = (status: number, parsedJson: unknown, rawText: string): ApiError => {
      const jsonErr =
        parsedJson &&
        typeof parsedJson === 'object' &&
        'error' in parsedJson &&
        typeof (parsedJson as { error: unknown }).error === 'string'
          ? (parsedJson as { error: string }).error
          : null;
      const plainTextErr =
        !jsonErr && rawText.trim().length > 0 && rawText.trim().length < 240
          ? rawText.trim()
          : null;
      return new ApiError(status, jsonErr || plainTextErr || `Server error (${status})`);
    };

    let result = await parseResponse(await executeFetch(usedToken));

    if (!result.ok && result.status === 401 && opts.auth && !opts.skipAuthRefresh) {
      if (this.refreshToken) {
        let nextToken: string | null = null;
        try {
          nextToken = await this.refreshToken(usedToken);
        } catch (err) {
          if (err instanceof AuthRefreshError) {
            if (err.isTerminal) {
              this.onUnauthorized?.();
              throw new ApiError(401, err.message);
            }
            // Transient offline / 5xx outage during refresh: never wipe session
            throw new ApiError(err.status, err.message, err.status === 0);
          }
          throw new ApiError(
            0,
            err instanceof Error ? err.message : 'Unable to refresh your session.',
            true
          );
        }

        if (nextToken) {
          result = await parseResponse(await executeFetch(nextToken));
          if (result.ok) {
            return unwrapOkResult(result);
          }
          if (result.status === 401) {
            this.onUnauthorized?.();
          }
          throw toApiError(result.status, result.parsedJson, result.rawText);
        }
      }

      this.onUnauthorized?.();
      throw toApiError(result.status, result.parsedJson, result.rawText);
    }

    if (!result.ok) {
      throw toApiError(result.status, result.parsedJson, result.rawText);
    }

    return unwrapOkResult(result);
  }
}
