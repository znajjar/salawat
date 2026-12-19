import type {
  AuthResponse,
  CreateGroupRequest,
  CreateInviteRequest,
  DailyScheduleResponse,
  GroupDetailDto,
  GroupScoringConfig,
  GroupSummaryDto,
  HandoffCompleteResponse,
  HandoffInitResponse,
  HandoffPollResponse,
  InviteDto,
  InvitePreviewResponse,
  LeaderboardResponse,
  LeaveGroupResponse,
  LogPrayerRequest,
  PrayerLogDto,
  PublicConfigResponse,
  PushSubscriptionPayload,
  ReminderSettingsDto,
  TestReminderResponse,
  UpdateGroupRequest,
  UpdateMeRequest,
  UpdateMyLocationRequest,
  UpdateReminderSettingsRequest,
  UserDto,
} from '../types/api';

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
  getToken: () => string | null;
  onUnauthorized?: () => void;
}

export class ApiClient {
  private readonly baseUrl: string;
  private readonly getToken: () => string | null;
  private readonly onUnauthorized?: () => void;

  constructor(options: ApiClientOptions) {
    this.baseUrl = (options.baseUrl ?? '').replace(/\/+$/, '');
    this.getToken = options.getToken;
    this.onUnauthorized = options.onUnauthorized;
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

  // --- Authenticated endpoints ---

  async logout(allSessions = false): Promise<void> {
    try {
      const q = allSessions ? '?all_sessions=true' : '';
      await this.request('POST', `/api/auth/logout${q}`, { auth: true, body: {} });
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

  getReminderSettings(): Promise<ReminderSettingsDto> {
    return this.request('GET', '/api/me/reminders', { auth: true });
  }

  updateReminderSettings(payload: UpdateReminderSettingsRequest): Promise<ReminderSettingsDto> {
    return this.request('PATCH', '/api/me/reminders', { auth: true, body: payload });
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

  updateMyLocation(groupId: string, payload: UpdateMyLocationRequest): Promise<GroupDetailDto> {
    return this.request('PATCH', `/api/groups/${encodeURIComponent(groupId)}/my-location`, {
      auth: true,
      body: payload,
    });
  }

  resetMyLocation(groupId: string): Promise<GroupDetailDto> {
    return this.request('DELETE', `/api/groups/${encodeURIComponent(groupId)}/my-location`, {
      auth: true,
    });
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

  getSchedule(groupId: string, date?: string): Promise<DailyScheduleResponse> {
    const q = date ? `?date=${encodeURIComponent(date)}` : '';
    return this.request('GET', `/api/groups/${encodeURIComponent(groupId)}/schedule${q}`, {
      auth: true,
    });
  }

  getLogs(groupId: string, month?: string): Promise<PrayerLogDto[]> {
    const q = month ? `?month=${encodeURIComponent(month)}` : '';
    return this.request('GET', `/api/groups/${encodeURIComponent(groupId)}/logs${q}`, {
      auth: true,
    });
  }

  logPrayer(groupId: string, payload: LogPrayerRequest): Promise<PrayerLogDto> {
    return this.request('POST', `/api/groups/${encodeURIComponent(groupId)}/logs`, {
      auth: true,
      body: payload,
    });
  }

  deleteLog(groupId: string, logId: string): Promise<{ ok: boolean }> {
    return this.request(
      'DELETE',
      `/api/groups/${encodeURIComponent(groupId)}/logs/${encodeURIComponent(logId)}`,
      { auth: true }
    );
  }

  getLeaderboard(groupId: string, month?: string): Promise<LeaderboardResponse> {
    const q = month ? `?month=${encodeURIComponent(month)}` : '';
    return this.request('GET', `/api/groups/${encodeURIComponent(groupId)}/leaderboard${q}`, {
      auth: true,
    });
  }

  // --- Transport ---

  private async request<T>(
    method: 'GET' | 'POST' | 'PATCH' | 'DELETE',
    path: string,
    opts: {
      auth: boolean;
      body?: unknown;
      headers?: Record<string, string>;
    }
  ): Promise<T> {
    const headers: Record<string, string> = {
      Accept: 'application/json',
      ...opts.headers,
    };

    if (opts.auth) {
      const token = this.getToken();
      if (token) {
        headers.Authorization = `Bearer ${token}`;
      }
    }

    let serializedBody: string | undefined;
    if (opts.body !== undefined) {
      headers['Content-Type'] = 'application/json';
      serializedBody = JSON.stringify(opts.body);
    }

    let resp: Response;
    try {
      resp = await fetch(`${this.baseUrl}${path}`, {
        method,
        headers,
        body: serializedBody,
      });
    } catch {
      throw new ApiError(0, 'Network unavailable. Check your connection and try again.', true);
    }

    const rawText = await resp.text();
    let parsedJson: unknown = null;
    if (rawText.trim().length > 0) {
      try {
        parsedJson = JSON.parse(rawText);
      } catch {
        parsedJson = null;
      }
    }

    if (!resp.ok) {
      if (resp.status === 401 && opts.auth) {
        this.onUnauthorized?.();
      }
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
      throw new ApiError(
        resp.status,
        jsonErr || plainTextErr || `Server error (${resp.status})`
      );
    }

    if (parsedJson !== null) {
      return parsedJson as T;
    }
    return {} as T;
  }
}
