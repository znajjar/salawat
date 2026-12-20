import React, {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useRef,
  useState,
} from 'react';
import { ApiClient, ApiError } from '../lib/api';
import {
  buildGoogleHandoffUrl,
  loadPendingHandoffSession,
  savePendingHandoffSession,
  type StoredHandoffSession,
} from '../lib/googleAuth';
import { parseInviteInput } from '../lib/inviteParser';
import { getPlatformInfo, initInstallPromptListener, type PlatformInfo } from '../lib/platform';
import {
  buildPrayedAtIso,
  getCurrentMonthInTimezone,
  getTodayInTimezone,
  shiftDate,
  shiftMonth,
} from '../lib/prayerTime';
import { getApiBaseUrl } from '../lib/runtimeConfig';
import {
  NOTIFICATION_ACTION_EARLIER_TIME,
  NOTIFICATION_ACTION_PRAYED_NOW,
  clampReminderMinutes,
  findDueForegroundReminders,
  getBrowserNotificationPermission,
  getCurrentPushSubscription,
  getNotificationCapabilities,
  parsePrayerNameParam,
  parseReminderNotificationQuery,
  requestBrowserNotificationPermission,
  serializePushSubscription,
  showLocalBrowserNotification,
  subscribeBrowserPush,
  unsubscribeBrowserPush,
  validateReminderMinutes,
  type BrowserNotificationPermission,
  type NotificationActionType,
} from '../lib/reminders';
import { clearSwAuthContext, saveSwAuthContext } from '../lib/swAuthBridge';
import {
  cacheGet,
  cacheSet,
  clearAuthStorage,
  getActiveGroupId,
  getAuthToken,
  getCachedReminderMinutes,
  getDeviceRemindersEnabled,
  getForegroundNotifiedKeys,
  getPendingInviteCode,
  getThemeMode,
  markForegroundNotifiedKey,
  setActiveGroupId,
  setAuthToken,
  setCachedReminderMinutes,
  setDeviceRemindersEnabled,
  setPendingInviteCode as storePendingInviteCode,
  setThemeMode as storeThemeMode,
} from '../lib/storage';
import {
  applyServiceWorkerUpdate,
  dismissServiceWorkerUpdate,
  initServiceWorker,
  subscribeSwStatus,
} from '../lib/sw';
import { getDeviceTimezone } from '../lib/worldCities';
import {
  PRAYER_LABELS,
  type CreateGroupRequest,
  type CreateInviteRequest,
  type DailyScheduleResponse,
  type GroupDetailDto,
  type GroupScoringConfig,
  type GroupSummaryDto,
  type InviteDto,
  type LeaderboardResponse,
  type PrayerName,
  type PublicConfigResponse,
  type ThemeMode,
  type UpdateGroupRequest,
  type UpdateMyLocationRequest,
  type UserDto,
} from '../types/api';

export type MainTab = 'today' | 'leaderboard' | 'settings';

export interface ToastMessage {
  id: number;
  message: string;
  kind: 'info' | 'error';
}

export interface PendingTimePickerRequest {
  groupId: string;
  prayerDate: string | null;
  prayer: PrayerName;
}

export interface AppContextValue {
  api: ApiClient;
  apiBaseUrl: string;
  platform: PlatformInfo;
  isBootstrapping: boolean;
  isLoading: boolean;
  isOnline: boolean;
  isOfflineData: boolean;
  serverConfig: PublicConfigResponse | null;
  currentUser: UserDto | null;
  groups: GroupSummaryDto[];
  activeGroup: GroupDetailDto | null;
  selectedDate: string;
  schedule: DailyScheduleResponse | null;
  selectedMonth: string;
  leaderboard: LeaderboardResponse | null;
  latestInvite: InviteDto | null;
  pendingInviteCode: string | null;
  activeTab: MainTab;
  showAvatarStudio: boolean;
  savingAvatar: boolean;
  themeMode: ThemeMode;
  resolvedTheme: 'light' | 'dark';
  toast: ToastMessage | null;
  swNeedRefresh: boolean;
  handoffSession: StoredHandoffSession | null;
  installGuideOpen: boolean;
  routeJoinCode: string | null;
  isAuthCallbackRoute: boolean;
  pendingTimePickerRequest: PendingTimePickerRequest | null;
  remindersEnabled: boolean;
  reminderMinutesBeforeEnd: number;
  devicePushSubscribed: boolean;
  notificationPermission: BrowserNotificationPermission;
  savingReminders: boolean;
  sendingTestReminder: boolean;

  showToast: (message: string, kind?: 'info' | 'error') => void;
  dismissToast: () => void;
  setThemeMode: (mode: ThemeMode) => void;
  selectTab: (tab: MainTab) => void;
  openAvatarStudio: () => void;
  closeAvatarStudio: () => void;
  openInstallGuide: () => void;
  closeInstallGuide: () => void;
  applySwUpdate: () => Promise<void>;
  dismissSwUpdate: () => void;
  dismissJoinRoute: () => void;
  clearAuthCallbackRoute: () => void;
  setPendingInviteCode: (code: string | null) => void;
  refreshConfig: () => Promise<void>;
  signInWithGoogleIdToken: (idToken: string) => Promise<boolean>;
  signInDev: (displayName: string, email?: string | null) => Promise<boolean>;
  startStandaloneGoogleHandoff: () => Promise<{ url: string; handoffId: string } | null>;
  cancelStandaloneGoogleHandoff: () => void;
  completeSessionFromToken: (token: string, user: UserDto) => Promise<void>;
  signOut: () => Promise<void>;
  refreshGroups: () => Promise<void>;
  openGroup: (groupId: string) => Promise<void>;
  leaveActiveGroupView: () => void;
  leaveGroup: () => Promise<boolean>;
  kickMember: (userId: string, displayName?: string) => Promise<boolean>;
  refreshActiveGroup: () => Promise<void>;
  createGroup: (payload: CreateGroupRequest) => Promise<boolean>;
  joinInviteInput: (rawInput: string) => Promise<boolean>;
  changeDate: (deltaDays: number) => void;
  setDate: (date: string) => void;
  refreshSchedule: () => Promise<void>;
  logPrayerNow: (prayer: PrayerName) => Promise<boolean>;
  logPrayerAtLocalTime: (prayer: PrayerName, hour: number, minute: number) => Promise<boolean>;
  deletePrayerLog: (logId: string) => Promise<boolean>;
  changeMonth: (deltaMonths: number) => void;
  refreshLeaderboard: () => Promise<void>;
  generateInvite: (opts?: CreateInviteRequest) => Promise<InviteDto | null>;
  saveMyLocation: (payload: UpdateMyLocationRequest) => Promise<boolean>;
  resetMyLocation: () => Promise<boolean>;
  saveGroupDetails: (payload: UpdateGroupRequest) => Promise<boolean>;
  saveScoringConfig: (config: GroupScoringConfig) => Promise<boolean>;
  saveAvatar: (avatarUrl: string) => Promise<boolean>;
  saveDisplayName: (displayName: string) => Promise<boolean>;
  toggleReminders: (enabled: boolean) => Promise<boolean>;
  updateReminderMinutes: (minutes: number) => Promise<boolean>;
  sendTestReminder: () => Promise<boolean>;
  consumePendingTimePickerRequest: () => void;
}

const AppContext = createContext<AppContextValue | null>(null);

function parseInitialRoute(): {
  joinCode: string | null;
  tab: MainTab;
  groupId: string | null;
  prayerDate: string | null;
  prayer: PrayerName | null;
  notificationAction: NotificationActionType | null;
  isAuthCallback: boolean;
} {
  if (typeof window === 'undefined') {
    return {
      joinCode: null,
      tab: 'today',
      groupId: null,
      prayerDate: null,
      prayer: null,
      notificationAction: null,
      isAuthCallback: false,
    };
  }
  const pathname = window.location.pathname;
  const search = new URLSearchParams(window.location.search);

  const isAuthCallback = pathname === '/auth/callback' || pathname === '/auth/callback/';

  let joinCode: string | null = null;
  const joinMatch = /^\/join\/([^/?#]+)/i.exec(pathname);
  if (joinMatch?.[1]) {
    try {
      joinCode = decodeURIComponent(joinMatch[1]).trim().toUpperCase();
    } catch {
      joinCode = joinMatch[1].trim().toUpperCase();
    }
  } else {
    const queryJoin = search.get('join')?.trim();
    if (queryJoin) {
      joinCode = queryJoin.toUpperCase();
    }
  }

  const rawTab = search.get('tab')?.toLowerCase();
  const tab: MainTab =
    rawTab === 'leaderboard' || rawTab === 'settings' || rawTab === 'today' ? rawTab : 'today';
  const parsedNotif = parseReminderNotificationQuery(search);

  return {
    joinCode,
    tab,
    groupId: parsedNotif.groupId,
    prayerDate: parsedNotif.prayerDate,
    prayer: parsedNotif.prayer,
    notificationAction: parsedNotif.action,
    isAuthCallback,
  };
}

function getSystemPrefersDark(): boolean {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') {
    return false;
  }
  return window.matchMedia('(prefers-color-scheme: dark)').matches;
}

export const AppProvider: React.FC<{ children: React.ReactNode }> = ({ children }) => {
  const initialRoute = useMemo(() => parseInitialRoute(), []);
  const platform = useMemo(() => getPlatformInfo(), []);

  const [isBootstrapping, setIsBootstrapping] = useState(!initialRoute.isAuthCallback);
  const [isLoading, setIsLoading] = useState(false);
  const [isOnline, setIsOnline] = useState(
    typeof navigator !== 'undefined' ? navigator.onLine : true
  );
  const [isOfflineData, setIsOfflineData] = useState(false);

  const [serverConfig, setServerConfig] = useState<PublicConfigResponse | null>(null);
  const [currentUser, setCurrentUser] = useState<UserDto | null>(null);
  const [groups, setGroups] = useState<GroupSummaryDto[]>([]);
  const [activeGroup, setActiveGroup] = useState<GroupDetailDto | null>(null);

  const deviceTz = useMemo(() => getDeviceTimezone(), []);
  const [selectedDate, setSelectedDate] = useState<string>(() => getTodayInTimezone(deviceTz));
  const [schedule, setSchedule] = useState<DailyScheduleResponse | null>(null);
  const [selectedMonth, setSelectedMonth] = useState<string>(() =>
    getCurrentMonthInTimezone(deviceTz)
  );
  const [leaderboard, setLeaderboard] = useState<LeaderboardResponse | null>(null);
  const [latestInvite, setLatestInvite] = useState<InviteDto | null>(null);

  const [pendingInviteCode, setPendingInviteCodeState] = useState<string | null>(() =>
    getPendingInviteCode()
  );
  const [activeTab, setActiveTab] = useState<MainTab>(initialRoute.tab);
  const [showAvatarStudio, setShowAvatarStudio] = useState(false);
  const [savingAvatar, setSavingAvatar] = useState(false);

  const [themeMode, setThemeModeState] = useState<ThemeMode>(() => getThemeMode());
  const [systemDark, setSystemDark] = useState<boolean>(() => getSystemPrefersDark());
  const [toast, setToast] = useState<ToastMessage | null>(null);
  const [swNeedRefresh, setSwNeedRefresh] = useState(false);
  const [installGuideOpen, setInstallGuideOpen] = useState(false);
  const [handoffSession, setHandoffSession] = useState<StoredHandoffSession | null>(() =>
    loadPendingHandoffSession()
  );
  const [routeJoinCode, setRouteJoinCode] = useState<string | null>(initialRoute.joinCode);
  const [isAuthCallbackRoute, setIsAuthCallbackRoute] = useState<boolean>(
    initialRoute.isAuthCallback
  );
  const [pendingTimePickerRequest, setPendingTimePickerRequest] =
    useState<PendingTimePickerRequest | null>(null);
  const [remindersEnabled, setRemindersEnabled] = useState<boolean>(() =>
    getDeviceRemindersEnabled()
  );
  const [reminderMinutesBeforeEnd, setReminderMinutesBeforeEnd] = useState<number>(() =>
    getCachedReminderMinutes()
  );
  const [devicePushSubscribed, setDevicePushSubscribed] = useState<boolean>(false);
  const [notificationPermission, setNotificationPermission] =
    useState<BrowserNotificationPermission>(() => getBrowserNotificationPermission());
  const [savingReminders, setSavingReminders] = useState<boolean>(false);
  const [sendingTestReminder, setSendingTestReminder] = useState<boolean>(false);

  const toastTimerRef = useRef<number | null>(null);
  const toastCounterRef = useRef(0);

  const showToast = useCallback((message: string, kind: 'info' | 'error' = 'info') => {
    if (!message.trim()) return;
    if (toastTimerRef.current !== null) {
      window.clearTimeout(toastTimerRef.current);
    }
    toastCounterRef.current += 1;
    const id = toastCounterRef.current;
    setToast({ id, message, kind });
    toastTimerRef.current = window.setTimeout(() => {
      setToast((curr) => (curr?.id === id ? null : curr));
    }, kind === 'error' ? 4800 : 3200);
  }, []);

  const dismissToast = useCallback(() => {
    if (toastTimerRef.current !== null) {
      window.clearTimeout(toastTimerRef.current);
      toastTimerRef.current = null;
    }
    setToast(null);
  }, []);

  const handleUnauthorized = useCallback(() => {
    clearAuthStorage();
    void clearSwAuthContext();
    setCurrentUser(null);
    setGroups([]);
    setActiveGroup(null);
    setSchedule(null);
    setLeaderboard(null);
    setLatestInvite(null);
    setShowAvatarStudio(false);
    setPendingTimePickerRequest(null);
    setRemindersEnabled(false);
    setDevicePushSubscribed(false);
  }, []);

  const apiBaseUrl = useMemo(() => getApiBaseUrl(), []);

  const api = useMemo(
    () =>
      new ApiClient({
        baseUrl: apiBaseUrl,
        getToken: getAuthToken,
        onUnauthorized: handleUnauthorized,
      }),
    [apiBaseUrl, handleUnauthorized]
  );

  const resolvedTheme: 'light' | 'dark' =
    themeMode === 'dark' || (themeMode === 'system' && systemDark) ? 'dark' : 'light';

  // Apply theme attribute + iOS dynamic theme-color meta tags
  useEffect(() => {
    document.documentElement.setAttribute('data-theme', resolvedTheme);
    const metaLight = document.getElementById('meta-theme-light') as HTMLMetaElement | null;
    const metaDark = document.getElementById('meta-theme-dark') as HTMLMetaElement | null;
    const lightHex = '#F6FAF8';
    const darkHex = '#0F1513';
    if (themeMode === 'system') {
      if (metaLight) metaLight.content = lightHex;
      if (metaDark) metaDark.content = darkHex;
    } else {
      const forced = resolvedTheme === 'dark' ? darkHex : lightHex;
      if (metaLight) metaLight.content = forced;
      if (metaDark) metaDark.content = forced;
    }
  }, [themeMode, resolvedTheme]);

  // Listen to OS dark mode changes
  useEffect(() => {
    if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return;
    const mq = window.matchMedia('(prefers-color-scheme: dark)');
    const handler = (e: MediaQueryListEvent) => setSystemDark(e.matches);
    mq.addEventListener('change', handler);
    return () => mq.removeEventListener('change', handler);
  }, []);

  // Init SW + install prompt listener + online/offline listeners
  useEffect(() => {
    initInstallPromptListener();
    initServiceWorker();
    const unsubSw = subscribeSwStatus((s) => setSwNeedRefresh(s.needRefresh));

    const handleOnline = () => setIsOnline(true);
    const handleOffline = () => setIsOnline(false);
    window.addEventListener('online', handleOnline);
    window.addEventListener('offline', handleOffline);

    return () => {
      unsubSw();
      window.removeEventListener('online', handleOnline);
      window.removeEventListener('offline', handleOffline);
    };
  }, []);

  const setThemeMode = useCallback((mode: ThemeMode) => {
    storeThemeMode(mode);
    setThemeModeState(mode);
  }, []);

  const setPendingInviteCode = useCallback((code: string | null) => {
    const clean = code ? code.trim().toUpperCase() : null;
    storePendingInviteCode(clean);
    setPendingInviteCodeState(clean);
  }, []);

  const dismissJoinRoute = useCallback(() => {
    setRouteJoinCode(null);
    if (typeof window !== 'undefined' && window.location.pathname.startsWith('/join/')) {
      window.history.replaceState({}, '', '/');
    }
  }, []);

  const clearAuthCallbackRoute = useCallback(() => {
    setIsAuthCallbackRoute(false);
    if (typeof window !== 'undefined' && window.location.pathname.startsWith('/auth/callback')) {
      window.history.replaceState({}, '', '/');
    }
  }, []);

  const loadSchedule = useCallback(
    async (groupId: string, date: string, silent = false) => {
      if (!silent) setIsLoading(true);
      const cacheKey = `schedule:${groupId}:${date}`;
      try {
        const data = await api.getSchedule(groupId, date);
        cacheSet(cacheKey, data);
        setSchedule(data);
        setIsOfflineData(false);
      } catch (err) {
        if (err instanceof ApiError && err.isNetworkError) {
          const cached = cacheGet<DailyScheduleResponse>(cacheKey);
          if (cached) {
            setSchedule(cached);
            setIsOfflineData(true);
            return;
          }
        }
        showToast(err instanceof Error ? err.message : 'Failed to load schedule', 'error');
      } finally {
        if (!silent) setIsLoading(false);
      }
    },
    [api, showToast]
  );

  const loadLeaderboard = useCallback(
    async (groupId: string, month: string, silent = false) => {
      if (!silent) setIsLoading(true);
      const cacheKey = `leaderboard:${groupId}:${month}`;
      try {
        const data = await api.getLeaderboard(groupId, month);
        cacheSet(cacheKey, data);
        setLeaderboard(data);
        setIsOfflineData(false);
      } catch (err) {
        if (err instanceof ApiError && err.isNetworkError) {
          const cached = cacheGet<LeaderboardResponse>(cacheKey);
          if (cached) {
            setLeaderboard(cached);
            setIsOfflineData(true);
            return;
          }
        }
        showToast(err instanceof Error ? err.message : 'Failed to load leaderboard', 'error');
      } finally {
        if (!silent) setIsLoading(false);
      }
    },
    [api, showToast]
  );

  const openGroup = useCallback(
    async (groupId: string, initialDateOverride?: string | null) => {
      setIsLoading(true);
      const cacheKey = `group:${groupId}`;
      try {
        let group: GroupDetailDto;
        try {
          group = await api.getGroup(groupId);
          cacheSet(cacheKey, group);
          setIsOfflineData(false);
        } catch (err) {
          if (err instanceof ApiError && err.isNetworkError) {
            const cached = cacheGet<GroupDetailDto>(cacheKey);
            if (cached) {
              group = cached;
              setIsOfflineData(true);
            } else {
              throw err;
            }
          } else {
            throw err;
          }
        }

        setActiveGroupId(group.id);
        const tz = group.my_location.timezone || group.timezone;
        const today = getTodayInTimezone(tz);
        const targetDate = initialDateOverride || today;
        const month = getCurrentMonthInTimezone(group.timezone || tz);

        setActiveGroup(group);
        setSelectedDate(targetDate);
        setSelectedMonth(month);
        setLatestInvite(null);
        setIsLoading(false);

        void loadSchedule(group.id, targetDate, true);
        void loadLeaderboard(group.id, month, true);
      } catch (err) {
        setIsLoading(false);
        showToast(err instanceof Error ? err.message : 'Failed to open group', 'error');
      }
    },
    [api, loadLeaderboard, loadSchedule, showToast]
  );

  const joinInviteInput = useCallback(
    async (rawInput: string): Promise<boolean> => {
      const parsed = parseInviteInput(rawInput);
      if (!parsed) {
        showToast('Invalid invite link or code', 'error');
        return false;
      }

      if (!getAuthToken()) {
        setPendingInviteCode(parsed.code);
        showToast(`Invite code ${parsed.code} ready — sign in to join`);
        return true;
      }

      setIsLoading(true);
      try {
        const group = await api.joinInvite(parsed.code);
        const updatedGroups = await api.listGroups();
        cacheSet('groups', updatedGroups);
        cacheSet(`group:${group.id}`, group);

        setPendingInviteCode(null);
        setActiveGroupId(group.id);
        dismissJoinRoute();

        const tz = group.my_location.timezone || group.timezone;
        const today = getTodayInTimezone(tz);
        const month = getCurrentMonthInTimezone(group.timezone || tz);

        setGroups(updatedGroups);
        setActiveGroup(group);
        setSelectedDate(today);
        setSelectedMonth(month);
        setActiveTab('today');
        setLatestInvite(null);
        setIsLoading(false);
        showToast(`Joined "${group.name}"`);

        void loadSchedule(group.id, today, true);
        void loadLeaderboard(group.id, month, true);
        return true;
      } catch (err) {
        setPendingInviteCode(null);
        setIsLoading(false);
        showToast(err instanceof Error ? err.message : 'Failed to join group', 'error');
        return false;
      }
    },
    [api, dismissJoinRoute, loadLeaderboard, loadSchedule, setPendingInviteCode, showToast]
  );

  const completeSessionFromToken = useCallback(
    async (token: string, user: UserDto) => {
      setAuthToken(token);
      void saveSwAuthContext(apiBaseUrl, token);
      cacheSet('me', user);
      const userGroups = await api.listGroups();
      cacheSet('groups', userGroups);

      setCurrentUser(user);
      setGroups(userGroups);
      setIsLoading(false);
      showToast(`Welcome, ${user.display_name}`);

      const pending = getPendingInviteCode();
      if (pending) {
        await joinInviteInput(pending);
      } else if (userGroups.length === 1) {
        await openGroup(userGroups[0].id);
      }
    },
    [api, apiBaseUrl, joinInviteInput, openGroup, showToast]
  );

  const refreshConfig = useCallback(async () => {
    try {
      const cfg = await api.getConfig();
      cacheSet('config', cfg);
      setServerConfig(cfg);
    } catch {
      const cached = cacheGet<PublicConfigResponse>('config');
      if (cached) setServerConfig(cached);
    }
  }, [api]);

  // Bootstrap on app startup
  useEffect(() => {
    if (isAuthCallbackRoute) return;

    let cancelled = false;
    async function bootstrap() {
      await refreshConfig();

      const token = getAuthToken();
      if (!token) {
        void clearSwAuthContext();
        if (!cancelled) setIsBootstrapping(false);
        return;
      }
      void saveSwAuthContext(apiBaseUrl, token);

      try {
        let user: UserDto;
        let userGroups: GroupSummaryDto[];
        try {
          [user, userGroups] = await Promise.all([api.getMe(), api.listGroups()]);
          cacheSet('me', user);
          cacheSet('groups', userGroups);
          if (!cancelled) setIsOfflineData(false);
        } catch (err) {
          if (err instanceof ApiError && err.isNetworkError) {
            const cachedUser = cacheGet<UserDto>('me');
            const cachedGroups = cacheGet<GroupSummaryDto[]>('groups');
            if (cachedUser && cachedGroups) {
              user = cachedUser;
              userGroups = cachedGroups;
              if (!cancelled) setIsOfflineData(true);
            } else {
              throw err;
            }
          } else {
            throw err;
          }
        }

        if (cancelled) return;
        setCurrentUser(user);
        setGroups(userGroups);

        // If user landed directly on /join/:code, let JoinInviteScreen handle the preview/join cleanly
        if (initialRoute.joinCode) {
          setIsBootstrapping(false);
          return;
        }

        const pending = getPendingInviteCode();
        if (pending) {
          setIsBootstrapping(false);
          await joinInviteInput(pending);
          return;
        }

        const routeGroupId = initialRoute.groupId;
        const savedGroupId = getActiveGroupId();
        const targetGroupId =
          (routeGroupId && userGroups.some((g) => g.id === routeGroupId)
            ? routeGroupId
            : savedGroupId && userGroups.some((g) => g.id === savedGroupId)
              ? savedGroupId
              : userGroups[0]?.id) ?? null;

        setIsBootstrapping(false);
        if (targetGroupId) {
          const isNotifGroup = routeGroupId === targetGroupId;
          const dateOverride = isNotifGroup ? initialRoute.prayerDate : null;
          await openGroup(targetGroupId, dateOverride);

          if (
            isNotifGroup &&
            initialRoute.prayer &&
            initialRoute.notificationAction === NOTIFICATION_ACTION_EARLIER_TIME
          ) {
            setActiveTab('today');
            setPendingTimePickerRequest({
              groupId: targetGroupId,
              prayerDate: initialRoute.prayerDate,
              prayer: initialRoute.prayer,
            });
          } else if (
            isNotifGroup &&
            initialRoute.prayer &&
            initialRoute.prayerDate &&
            initialRoute.notificationAction === NOTIFICATION_ACTION_PRAYED_NOW
          ) {
            setActiveTab('today');
            try {
              const log = await api.logPrayer(targetGroupId, {
                prayer_date: initialRoute.prayerDate,
                prayer: initialRoute.prayer,
                prayed_at: null,
              });
              void loadSchedule(targetGroupId, initialRoute.prayerDate, true);
              const label = PRAYER_LABELS[initialRoute.prayer];
              showToast(
                log.is_late
                  ? `${label} logged (late): +${log.points} pts`
                  : `${label} logged: +${log.points} pts`
              );
            } catch (logErr) {
              showToast(
                logErr instanceof Error ? logErr.message : 'Failed to log prayer',
                'error'
              );
            }
          }

          if (
            typeof window !== 'undefined' &&
            (initialRoute.notificationAction || initialRoute.prayer || initialRoute.prayerDate)
          ) {
            window.history.replaceState({}, '', '/');
          }
        }
      } catch (err) {
        if (cancelled) return;
        if (err instanceof ApiError && err.status === 401) {
          clearAuthStorage();
          setCurrentUser(null);
        } else {
          showToast(err instanceof Error ? err.message : 'Failed to restore session', 'error');
        }
        setIsBootstrapping(false);
      }
    }

    void bootstrap();
    return () => {
      cancelled = true;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [isAuthCallbackRoute]);

  // iOS/iPadOS Standalone OAuth Handoff poller
  useEffect(() => {
    if (!handoffSession || currentUser) return;

    let cancelled = false;
    let inFlight = false;

    const pollOnce = async () => {
      if (cancelled || inFlight) return;
      if (Date.now() >= handoffSession.expiresAt) {
        savePendingHandoffSession(null);
        setHandoffSession(null);
        showToast('Sign-in link expired. Please try again.', 'error');
        return;
      }

      inFlight = true;
      try {
        const res = await api.pollAuthHandoff(
          handoffSession.handoffId,
          handoffSession.pollSecret
        );
        if (cancelled) return;
        if (res.status === 'completed') {
          savePendingHandoffSession(null);
          setHandoffSession(null);
          await completeSessionFromToken(res.token, res.user);
        }
      } catch (err) {
        if (cancelled) return;
        if (err instanceof ApiError && (err.status === 404 || err.status === 403)) {
          savePendingHandoffSession(null);
          setHandoffSession(null);
          showToast('Sign-in session expired. Please try again.', 'error');
        }
      } finally {
        inFlight = false;
      }
    };

    const intervalId = window.setInterval(() => void pollOnce(), 1500);
    const handleResume = () => {
      if (!document.hidden) void pollOnce();
    };
    document.addEventListener('visibilitychange', handleResume);
    window.addEventListener('focus', handleResume);

    void pollOnce();

    return () => {
      cancelled = true;
      window.clearInterval(intervalId);
      document.removeEventListener('visibilitychange', handleResume);
      window.removeEventListener('focus', handleResume);
    };
  }, [api, completeSessionFromToken, currentUser, handoffSession, showToast]);

  const signInWithGoogleIdToken = useCallback(
    async (idToken: string): Promise<boolean> => {
      setIsLoading(true);
      try {
        const auth = await api.authGoogle(idToken);
        await completeSessionFromToken(auth.token, auth.user);
        return true;
      } catch (err) {
        setIsLoading(false);
        showToast(err instanceof Error ? err.message : 'Google sign-in failed', 'error');
        return false;
      }
    },
    [api, completeSessionFromToken, showToast]
  );

  const signInDev = useCallback(
    async (displayName: string, email?: string | null): Promise<boolean> => {
      if (!displayName.trim()) {
        showToast('Please enter your name', 'error');
        return false;
      }
      setIsLoading(true);
      try {
        const auth = await api.authDev(displayName.trim(), email?.trim() || null);
        await completeSessionFromToken(auth.token, auth.user);
        return true;
      } catch (err) {
        setIsLoading(false);
        showToast(err instanceof Error ? err.message : 'Dev sign-in failed', 'error');
        return false;
      }
    },
    [api, completeSessionFromToken, showToast]
  );

  const startStandaloneGoogleHandoff = useCallback(async () => {
    const clientId = serverConfig?.google_client_id?.trim();
    if (!clientId) {
      showToast('Google Sign-In is not configured on this server.', 'error');
      return null;
    }
    setIsLoading(true);
    try {
      const res = await api.createAuthHandoff();
      const session: StoredHandoffSession = {
        handoffId: res.handoff_id,
        pollSecret: res.poll_secret,
        expiresAt: Date.now() + res.expires_in_seconds * 1000,
      };
      savePendingHandoffSession(session);
      setHandoffSession(session);
      setIsLoading(false);
      return {
        handoffId: res.handoff_id,
        url: buildGoogleHandoffUrl(clientId, res.handoff_id),
      };
    } catch (err) {
      setIsLoading(false);
      showToast(err instanceof Error ? err.message : 'Failed to start Google sign-in', 'error');
      return null;
    }
  }, [api, serverConfig?.google_client_id, showToast]);

  const cancelStandaloneGoogleHandoff = useCallback(() => {
    savePendingHandoffSession(null);
    setHandoffSession(null);
  }, []);

  const signOut = useCallback(async () => {
    const hadToken = Boolean(getAuthToken());
    if (hadToken) {
      const oldEndpoint = await unsubscribeBrowserPush();
      if (oldEndpoint) {
        await api.deletePushSubscription(oldEndpoint).catch(() => {});
      }
      void api.logout(false);
    }
    savePendingHandoffSession(null);
    setHandoffSession(null);
    handleUnauthorized();
    showToast('Signed out');
  }, [api, handleUnauthorized, showToast]);

  const refreshGroups = useCallback(async () => {
    try {
      const list = await api.listGroups();
      cacheSet('groups', list);
      setGroups(list);
      setIsOfflineData(false);
    } catch (err) {
      showToast(err instanceof Error ? err.message : 'Failed to load groups', 'error');
    }
  }, [api, showToast]);

  const refreshActiveGroup = useCallback(async () => {
    if (!activeGroup) return;
    try {
      const updated = await api.getGroup(activeGroup.id);
      cacheSet(`group:${updated.id}`, updated);
      setActiveGroup(updated);
      setIsOfflineData(false);
    } catch (err) {
      if (err instanceof ApiError && (err.status === 403 || err.status === 404)) {
        setActiveGroupId(null);
        setActiveGroup(null);
        setSchedule(null);
        setLeaderboard(null);
        setLatestInvite(null);
        void refreshGroups();
        showToast(err.message || 'You are no longer a member of this group', 'error');
      } else if (!(err instanceof ApiError && err.isNetworkError)) {
        showToast(err instanceof Error ? err.message : 'Failed to refresh group', 'error');
      }
    }
  }, [activeGroup, api, refreshGroups, showToast]);

  const selectTab = useCallback(
    (tab: MainTab) => {
      setActiveTab(tab);
      if (!activeGroup) return;
      if (tab === 'today') {
        void loadSchedule(activeGroup.id, selectedDate, true);
      } else if (tab === 'leaderboard') {
        void loadLeaderboard(activeGroup.id, selectedMonth, true);
      } else {
        void refreshActiveGroup();
      }
    },
    [activeGroup, loadLeaderboard, loadSchedule, refreshActiveGroup, selectedDate, selectedMonth]
  );

  const leaveActiveGroupView = useCallback(() => {
    setActiveGroupId(null);
    setActiveGroup(null);
    setSchedule(null);
    setLeaderboard(null);
    setLatestInvite(null);
    void refreshGroups();
  }, [refreshGroups]);

  const leaveGroup = useCallback(async (): Promise<boolean> => {
    if (!activeGroup) return false;
    const groupId = activeGroup.id;
    const groupName = activeGroup.name;
    setIsLoading(true);
    try {
      const res = await api.leaveGroup(groupId);
      setActiveGroupId(null);
      setActiveGroup(null);
      setSchedule(null);
      setLeaderboard(null);
      setLatestInvite(null);
      try {
        const updatedGroups = await api.listGroups();
        cacheSet('groups', updatedGroups);
        setGroups(updatedGroups);
      } catch {
        setGroups((prev) => prev.filter((g) => g.id !== groupId));
      }
      setIsLoading(false);
      showToast(
        res.group_deleted
          ? `Left and deleted "${groupName}"`
          : `You left "${groupName}"`
      );
      return true;
    } catch (err) {
      setIsLoading(false);
      showToast(err instanceof Error ? err.message : 'Failed to leave group', 'error');
      return false;
    }
  }, [activeGroup, api, showToast]);

  const kickMember = useCallback(
    async (userId: string, displayName?: string): Promise<boolean> => {
      if (!activeGroup) return false;
      const groupId = activeGroup.id;
      const targetName =
        displayName ||
        activeGroup.members.find((m) => m.user_id === userId)?.display_name ||
        'Member';
      setIsLoading(true);
      try {
        const updated = await api.kickMember(groupId, userId);
        cacheSet(`group:${updated.id}`, updated);
        setActiveGroup(updated);
        setIsLoading(false);
        showToast(`Removed ${targetName} from "${updated.name}"`);
        void refreshGroups();
        void loadLeaderboard(groupId, selectedMonth, true);
        return true;
      } catch (err) {
        setIsLoading(false);
        showToast(err instanceof Error ? err.message : 'Failed to remove member', 'error');
        return false;
      }
    },
    [activeGroup, api, loadLeaderboard, refreshGroups, selectedMonth, showToast]
  );

  const createGroup = useCallback(
    async (payload: CreateGroupRequest): Promise<boolean> => {
      setIsLoading(true);
      try {
        const group = await api.createGroup(payload);
        const list = await api.listGroups();
        cacheSet('groups', list);
        cacheSet(`group:${group.id}`, group);
        setActiveGroupId(group.id);

        const tz = group.my_location.timezone || group.timezone;
        const today = getTodayInTimezone(tz);
        const month = getCurrentMonthInTimezone(group.timezone || tz);

        setGroups(list);
        setActiveGroup(group);
        setSelectedDate(today);
        setSelectedMonth(month);
        setActiveTab('today');
        setLatestInvite(null);
        setIsLoading(false);
        showToast(`Group "${group.name}" created`);

        void loadSchedule(group.id, today, true);
        void loadLeaderboard(group.id, month, true);
        return true;
      } catch (err) {
        setIsLoading(false);
        showToast(err instanceof Error ? err.message : 'Failed to create group', 'error');
        return false;
      }
    },
    [api, loadLeaderboard, loadSchedule, showToast]
  );

  const changeDate = useCallback(
    (deltaDays: number) => {
      if (!activeGroup) return;
      const next = shiftDate(selectedDate, deltaDays);
      setSelectedDate(next);
      void loadSchedule(activeGroup.id, next);
    },
    [activeGroup, loadSchedule, selectedDate]
  );

  const setDate = useCallback(
    (date: string) => {
      if (!activeGroup) return;
      setSelectedDate(date);
      void loadSchedule(activeGroup.id, date);
    },
    [activeGroup, loadSchedule]
  );

  const refreshSchedule = useCallback(async () => {
    if (!activeGroup) return;
    await loadSchedule(activeGroup.id, selectedDate);
  }, [activeGroup, loadSchedule, selectedDate]);

  const submitPrayerLog = useCallback(
    async (prayer: PrayerName, prayedAtIso: string | null): Promise<boolean> => {
      if (!activeGroup) return false;
      setIsLoading(true);
      try {
        const log = await api.logPrayer(activeGroup.id, {
          prayer_date: selectedDate,
          prayer,
          prayed_at: prayedAtIso,
        });
        const sched = await api.getSchedule(activeGroup.id, selectedDate);
        cacheSet(`schedule:${activeGroup.id}:${selectedDate}`, sched);
        setSchedule(sched);
        setIsOfflineData(false);
        setIsLoading(false);

        const label = PRAYER_LABELS[prayer];
        showToast(
          log.is_late
            ? `${label} logged (late): +${log.points} pts`
            : `${label} logged: +${log.points} pts`
        );
        return true;
      } catch (err) {
        setIsLoading(false);
        showToast(err instanceof Error ? err.message : 'Failed to log prayer', 'error');
        return false;
      }
    },
    [activeGroup, api, selectedDate, showToast]
  );

  const logPrayerNow = useCallback(
    (prayer: PrayerName) => submitPrayerLog(prayer, null),
    [submitPrayerLog]
  );

  const logPrayerAtLocalTime = useCallback(
    (prayer: PrayerName, hour: number, minute: number) => {
      if (!activeGroup) return Promise.resolve(false);
      const effectiveTz = schedule?.timezone || activeGroup.my_location.timezone;
      const item = schedule?.prayers.find((p) => p.prayer === prayer);
      const iso = buildPrayedAtIso({
        prayerDate: selectedDate,
        hour,
        minute,
        timezone: effectiveTz,
        windowStartIso: item?.window_start,
        windowEndIso: item?.window_end,
      });
      return submitPrayerLog(prayer, iso);
    },
    [activeGroup, schedule, selectedDate, submitPrayerLog]
  );

  const deletePrayerLog = useCallback(
    async (logId: string): Promise<boolean> => {
      if (!activeGroup) return false;
      setIsLoading(true);
      try {
        await api.deleteLog(activeGroup.id, logId);
        const sched = await api.getSchedule(activeGroup.id, selectedDate);
        cacheSet(`schedule:${activeGroup.id}:${selectedDate}`, sched);
        setSchedule(sched);
        setIsLoading(false);
        showToast('Log removed');
        return true;
      } catch (err) {
        setIsLoading(false);
        showToast(err instanceof Error ? err.message : 'Failed to remove log', 'error');
        return false;
      }
    },
    [activeGroup, api, selectedDate, showToast]
  );

  const changeMonth = useCallback(
    (deltaMonths: number) => {
      if (!activeGroup) return;
      const next = shiftMonth(selectedMonth, deltaMonths);
      setSelectedMonth(next);
      void loadLeaderboard(activeGroup.id, next);
    },
    [activeGroup, loadLeaderboard, selectedMonth]
  );

  const refreshLeaderboard = useCallback(async () => {
    if (!activeGroup) return;
    await loadLeaderboard(activeGroup.id, selectedMonth);
  }, [activeGroup, loadLeaderboard, selectedMonth]);

  const generateInvite = useCallback(
    async (opts?: CreateInviteRequest): Promise<InviteDto | null> => {
      if (!activeGroup) return null;
      setIsLoading(true);
      try {
        const invite = await api.createInvite(activeGroup.id, opts ?? {});
        setLatestInvite(invite);
        setIsLoading(false);
        showToast(`Invite created: ${invite.code}`);
        return invite;
      } catch (err) {
        setIsLoading(false);
        showToast(err instanceof Error ? err.message : 'Failed to create invite', 'error');
        return null;
      }
    },
    [activeGroup, api, showToast]
  );

  const saveMyLocation = useCallback(
    async (payload: UpdateMyLocationRequest): Promise<boolean> => {
      if (!activeGroup) return false;
      setIsLoading(true);
      try {
        const updated = await api.updateMyLocation(activeGroup.id, payload);
        cacheSet(`group:${updated.id}`, updated);
        const today = getTodayInTimezone(updated.my_location.timezone);
        setActiveGroup(updated);
        setSelectedDate(today);
        setIsLoading(false);
        showToast(`Your prayer location updated (${updated.my_location.timezone})`);
        void loadSchedule(updated.id, today, true);
        return true;
      } catch (err) {
        setIsLoading(false);
        showToast(err instanceof Error ? err.message : 'Failed to save your location', 'error');
        return false;
      }
    },
    [activeGroup, api, loadSchedule, showToast]
  );

  const resetMyLocation = useCallback(async (): Promise<boolean> => {
    if (!activeGroup) return false;
    setIsLoading(true);
    try {
      const updated = await api.resetMyLocation(activeGroup.id);
      cacheSet(`group:${updated.id}`, updated);
      const today = getTodayInTimezone(updated.my_location.timezone);
      setActiveGroup(updated);
      setSelectedDate(today);
      setIsLoading(false);
      showToast(`Reset to group default (${updated.my_location.timezone})`);
      void loadSchedule(updated.id, today, true);
      return true;
    } catch (err) {
      setIsLoading(false);
      showToast(err instanceof Error ? err.message : 'Failed to reset location', 'error');
      return false;
    }
  }, [activeGroup, api, loadSchedule, showToast]);

  const saveGroupDetails = useCallback(
    async (payload: UpdateGroupRequest): Promise<boolean> => {
      if (!activeGroup) return false;
      setIsLoading(true);
      try {
        const updated = await api.updateGroup(activeGroup.id, payload);
        cacheSet(`group:${updated.id}`, updated);
        setActiveGroup(updated);
        setIsLoading(false);
        showToast('Group settings saved');
        void loadSchedule(updated.id, selectedDate, true);
        return true;
      } catch (err) {
        setIsLoading(false);
        showToast(err instanceof Error ? err.message : 'Failed to save group settings', 'error');
        return false;
      }
    },
    [activeGroup, api, loadSchedule, selectedDate, showToast]
  );

  const saveScoringConfig = useCallback(
    async (config: GroupScoringConfig): Promise<boolean> => {
      if (!activeGroup) return false;
      setIsLoading(true);
      try {
        const updated = await api.updateScoring(activeGroup.id, config);
        cacheSet(`group:${updated.id}`, updated);
        setActiveGroup(updated);
        setIsLoading(false);
        showToast('Scoring rules updated');
        void loadSchedule(updated.id, selectedDate, true);
        return true;
      } catch (err) {
        setIsLoading(false);
        showToast(err instanceof Error ? err.message : 'Failed to save scoring rules', 'error');
        return false;
      }
    },
    [activeGroup, api, loadSchedule, selectedDate, showToast]
  );

  const patchUserInState = useCallback((updatedUser: UserDto) => {
    cacheSet('me', updatedUser);
    setCurrentUser(updatedUser);
    setActiveGroup((prev) =>
      prev
        ? {
            ...prev,
            members: prev.members.map((m) =>
              m.user_id === updatedUser.id
                ? {
                    ...m,
                    display_name: updatedUser.display_name,
                    avatar_url: updatedUser.avatar_url,
                  }
                : m
            ),
          }
        : null
    );
    setLeaderboard((prev) =>
      prev
        ? {
            ...prev,
            entries: prev.entries.map((e) =>
              e.user_id === updatedUser.id
                ? {
                    ...e,
                    display_name: updatedUser.display_name,
                    avatar_url: updatedUser.avatar_url,
                  }
                : e
            ),
          }
        : null
    );
  }, []);

  const saveAvatar = useCallback(
    async (avatarUrl: string): Promise<boolean> => {
      setSavingAvatar(true);
      try {
        const updated = await api.updateMe({ avatar_url: avatarUrl });
        patchUserInState(updated);
        setSavingAvatar(false);
        setShowAvatarStudio(false);
        showToast('Avatar saved');
        return true;
      } catch (err) {
        setSavingAvatar(false);
        showToast(err instanceof Error ? err.message : 'Failed to save avatar', 'error');
        return false;
      }
    },
    [api, patchUserInState, showToast]
  );

  const saveDisplayName = useCallback(
    async (displayName: string): Promise<boolean> => {
      const trimmed = displayName.trim();
      if (!trimmed) {
        showToast('Display name cannot be empty', 'error');
        return false;
      }
      setIsLoading(true);
      try {
        const updated = await api.updateMe({ display_name: trimmed });
        patchUserInState(updated);
        setIsLoading(false);
        showToast('Name updated');
        return true;
      } catch (err) {
        setIsLoading(false);
        showToast(err instanceof Error ? err.message : 'Failed to update name', 'error');
        return false;
      }
    },
    [api, patchUserInState, showToast]
  );

  // Sync reminder preferences & browser Web Push subscription status whenever signed in
  useEffect(() => {
    if (!currentUser) return;
    let cancelled = false;

    async function syncReminders() {
      const perm = getBrowserNotificationPermission();
      if (!cancelled) setNotificationPermission(perm);

      try {
        const serverSettings = await api.getReminderSettings();
        if (cancelled) return;
        const clamped = clampReminderMinutes(serverSettings.minutes_before_end);
        setReminderMinutesBeforeEnd(clamped);
        setCachedReminderMinutes(clamped);
      } catch {
        // Offline or transient error: keep locally cached value
      }

      const existingSub = await getCurrentPushSubscription();
      if (cancelled) return;

      if (existingSub && perm === 'granted') {
        setDevicePushSubscribed(true);
        setRemindersEnabled(true);
        setDeviceRemindersEnabled(true);
        const payload = serializePushSubscription(existingSub);
        if (payload) {
          void api.upsertPushSubscription(payload).catch(() => {});
        }
      } else {
        setDevicePushSubscribed(false);
        if (perm === 'denied' || perm === 'unsupported') {
          setRemindersEnabled(false);
          setDeviceRemindersEnabled(false);
        }
      }
    }

    void syncReminders();
    return () => {
      cancelled = true;
    };
  }, [api, currentUser]);

  // Listen for Service Worker notification click & background log messages
  useEffect(() => {
    if (typeof navigator === 'undefined' || !('serviceWorker' in navigator)) return;
    const onMessage = (event: MessageEvent) => {
      const data = event.data as {
        type?: string;
        groupId?: string | null;
        prayerDate?: string | null;
        prayer?: string | null;
        action?: string | null;
      } | null;
      if (!data) return;

      if (data.type === 'SALAWAT_PRAYER_LOGGED') {
        if (activeGroup && (!data.groupId || data.groupId === activeGroup.id)) {
          void loadSchedule(activeGroup.id, selectedDate, true);
          void loadLeaderboard(activeGroup.id, selectedMonth, true);
        }
        return;
      }

      if (data.type !== 'SALAWAT_NOTIFICATION_CLICK') return;
      setActiveTab('today');
      setShowAvatarStudio(false);

      const targetGroupId = data.groupId?.trim() || activeGroup?.id || null;
      const targetDate =
        data.prayerDate && /^\d{4}-\d{2}-\d{2}$/.test(data.prayerDate)
          ? data.prayerDate
          : null;
      const targetPrayer = parsePrayerNameParam(data.prayer);
      const action = data.action?.trim().toLowerCase() || null;

      if (targetGroupId && targetGroupId !== activeGroup?.id) {
        void openGroup(targetGroupId, targetDate);
      } else if (activeGroup) {
        const tz = activeGroup.my_location.timezone || activeGroup.timezone;
        const resolvedDate = targetDate || getTodayInTimezone(tz);
        setSelectedDate(resolvedDate);
        void loadSchedule(activeGroup.id, resolvedDate, true);
      }

      if (targetGroupId && targetPrayer && action === NOTIFICATION_ACTION_EARLIER_TIME) {
        setPendingTimePickerRequest({
          groupId: targetGroupId,
          prayerDate: targetDate,
          prayer: targetPrayer,
        });
      } else if (
        targetGroupId &&
        targetPrayer &&
        targetDate &&
        action === NOTIFICATION_ACTION_PRAYED_NOW
      ) {
        void (async () => {
          try {
            const log = await api.logPrayer(targetGroupId, {
              prayer_date: targetDate,
              prayer: targetPrayer,
              prayed_at: null,
            });
            void loadSchedule(targetGroupId, targetDate, true);
            const label = PRAYER_LABELS[targetPrayer];
            showToast(
              log.is_late
                ? `${label} logged (late): +${log.points} pts`
                : `${label} logged: +${log.points} pts`
            );
          } catch (err) {
            showToast(err instanceof Error ? err.message : 'Failed to log prayer', 'error');
          }
        })();
      }
    };
    navigator.serviceWorker.addEventListener('message', onMessage);
    return () => navigator.serviceWorker.removeEventListener('message', onMessage);
  }, [activeGroup, api, loadLeaderboard, loadSchedule, openGroup, selectedDate, selectedMonth, showToast]);

  const consumePendingTimePickerRequest = useCallback(() => {
    setPendingTimePickerRequest(null);
  }, []);

  // Foreground fallback reminder loop when browser notifications are enabled without Web Push
  useEffect(() => {
    if (
      !currentUser ||
      !activeGroup ||
      !schedule ||
      !remindersEnabled ||
      devicePushSubscribed ||
      notificationPermission !== 'granted'
    ) {
      return;
    }

    const checkForegroundReminders = () => {
      const notifiedSet = new Set(getForegroundNotifiedKeys());
      const due = findDueForegroundReminders(
        schedule,
        reminderMinutesBeforeEnd,
        Date.now(),
        notifiedSet
      );
      for (const item of due) {
        markForegroundNotifiedKey(item.key);
        void showLocalBrowserNotification(item.title, item.body, item.tag, item.url, {
          groupId: item.groupId,
          prayerDate: item.prayerDate,
          prayer: item.prayer,
        });
      }
    };

    checkForegroundReminders();
    const intervalId = window.setInterval(checkForegroundReminders, 30_000);
    return () => window.clearInterval(intervalId);
  }, [
    activeGroup,
    currentUser,
    devicePushSubscribed,
    notificationPermission,
    reminderMinutesBeforeEnd,
    remindersEnabled,
    schedule,
  ]);

  const toggleReminders = useCallback(
    async (enable: boolean): Promise<boolean> => {
      setSavingReminders(true);
      try {
        if (!enable) {
          const oldEndpoint = await unsubscribeBrowserPush();
          setDevicePushSubscribed(false);
          setRemindersEnabled(false);
          setDeviceRemindersEnabled(false);
          if (oldEndpoint) {
            await api.deletePushSubscription(oldEndpoint).catch(() => {});
          }
          showToast('Prayer reminders turned off for this device');
          return true;
        }

        const caps = getNotificationCapabilities(platform);
        if (caps.needsIOSHomeScreenInstall) {
          showToast(
            'Add Salawat to your Home Screen first to enable notifications on iPhone/iPad.',
            'error'
          );
          return false;
        }
        if (!caps.notificationSupported) {
          showToast('Notifications are not supported in this browser context.', 'error');
          return false;
        }

        const perm =
          caps.permission === 'granted'
            ? 'granted'
            : await requestBrowserNotificationPermission();
        setNotificationPermission(perm);

        if (perm !== 'granted') {
          setRemindersEnabled(false);
          setDeviceRemindersEnabled(false);
          showToast(
            perm === 'denied'
              ? 'Notifications are blocked. Enable them in your browser or device settings.'
              : 'Notification permission was not granted.',
            'error'
          );
          return false;
        }

        let subscribedPush = false;
        const vapidKey = serverConfig?.vapid_public_key?.trim() || null;
        if (caps.pushSupported && vapidKey) {
          try {
            const subPayload = await subscribeBrowserPush(vapidKey);
            if (subPayload) {
              await api.upsertPushSubscription(subPayload);
              subscribedPush = true;
            }
          } catch (err) {
            showToast(
              err instanceof Error
                ? `Push setup failed (${err.message}); using in-app alerts instead.`
                : 'Push setup unavailable; using in-app alerts instead.',
              'error'
            );
          }
        }

        const saved = await api.updateReminderSettings({
          enabled: true,
          minutes_before_end: reminderMinutesBeforeEnd,
        });
        const clamped = clampReminderMinutes(saved.minutes_before_end);
        setReminderMinutesBeforeEnd(clamped);
        setCachedReminderMinutes(clamped);
        setDevicePushSubscribed(subscribedPush);
        setRemindersEnabled(true);
        setDeviceRemindersEnabled(true);

        showToast(
          subscribedPush
            ? `Background prayer reminders enabled (${clamped} min before end)`
            : `In-app prayer reminders enabled (${clamped} min before end)`
        );
        return true;
      } catch (err) {
        showToast(
          err instanceof Error ? err.message : 'Failed to update reminder settings',
          'error'
        );
        return false;
      } finally {
        setSavingReminders(false);
      }
    },
    [api, platform, reminderMinutesBeforeEnd, serverConfig?.vapid_public_key, showToast]
  );

  const updateReminderMinutes = useCallback(
    async (minutes: number): Promise<boolean> => {
      const validationErr = validateReminderMinutes(minutes);
      if (validationErr) {
        showToast(validationErr, 'error');
        return false;
      }
      setSavingReminders(true);
      try {
        const updated = await api.updateReminderSettings({ minutes_before_end: minutes });
        const clamped = clampReminderMinutes(updated.minutes_before_end);
        setReminderMinutesBeforeEnd(clamped);
        setCachedReminderMinutes(clamped);
        showToast(`Reminder timing set to ${clamped} min before prayer ends`);
        return true;
      } catch (err) {
        showToast(
          err instanceof Error ? err.message : 'Failed to save reminder timing',
          'error'
        );
        return false;
      } finally {
        setSavingReminders(false);
      }
    },
    [api, showToast]
  );

  const sendTestReminder = useCallback(async (): Promise<boolean> => {
    setSendingTestReminder(true);
    try {
      if (devicePushSubscribed) {
        const currentSub = await getCurrentPushSubscription();
        const res = await api.sendTestReminder(currentSub?.endpoint ?? null);
        if (res.sent > 0) {
          showToast('Test push notification sent');
          return true;
        }
        if (res.removed > 0) {
          setDevicePushSubscribed(false);
          showToast('Push subscription expired — toggle reminders off and on to reconnect.', 'error');
          return false;
        }
        showToast('Could not deliver test push notification.', 'error');
        return false;
      }

      const shown = await showLocalBrowserNotification(
        'Salawat Reminders Active',
        `You'll be reminded ${reminderMinutesBeforeEnd} min before each unlogged prayer ends.`,
        'salawat-test-reminder',
        '/?tab=settings'
      );
      if (shown) {
        showToast('Test notification shown');
        return true;
      }
      showToast('Enable notifications first to send a test alert.', 'error');
      return false;
    } catch (err) {
      showToast(err instanceof Error ? err.message : 'Failed to send test notification', 'error');
      return false;
    } finally {
      setSendingTestReminder(false);
    }
  }, [api, devicePushSubscribed, reminderMinutesBeforeEnd, showToast]);

  // Auto-refresh active screen when coming back online
  useEffect(() => {
    if (!isOnline || !activeGroup || !isOfflineData) return;
    if (activeTab === 'today') {
      void loadSchedule(activeGroup.id, selectedDate, true);
    } else if (activeTab === 'leaderboard') {
      void loadLeaderboard(activeGroup.id, selectedMonth, true);
    } else {
      void refreshActiveGroup();
    }
  }, [
    activeGroup,
    activeTab,
    isOfflineData,
    isOnline,
    loadLeaderboard,
    loadSchedule,
    refreshActiveGroup,
    selectedDate,
    selectedMonth,
  ]);

  const value = useMemo<AppContextValue>(
    () => ({
      api,
      apiBaseUrl,
      platform,
      isBootstrapping,
      isLoading,
      isOnline,
      isOfflineData,
      serverConfig,
      currentUser,
      groups,
      activeGroup,
      selectedDate,
      schedule,
      selectedMonth,
      leaderboard,
      latestInvite,
      pendingInviteCode,
      activeTab,
      showAvatarStudio,
      savingAvatar,
      themeMode,
      resolvedTheme,
      toast,
      swNeedRefresh,
      handoffSession,
      installGuideOpen,
      routeJoinCode,
      isAuthCallbackRoute,
      pendingTimePickerRequest,
      remindersEnabled,
      reminderMinutesBeforeEnd,
      devicePushSubscribed,
      notificationPermission,
      savingReminders,
      sendingTestReminder,
      showToast,
      dismissToast,
      setThemeMode,
      selectTab,
      openAvatarStudio: () => {
        if (currentUser) setShowAvatarStudio(true);
      },
      closeAvatarStudio: () => {
        if (!savingAvatar) setShowAvatarStudio(false);
      },
      openInstallGuide: () => setInstallGuideOpen(true),
      closeInstallGuide: () => setInstallGuideOpen(false),
      applySwUpdate: applyServiceWorkerUpdate,
      dismissSwUpdate: dismissServiceWorkerUpdate,
      dismissJoinRoute,
      clearAuthCallbackRoute,
      setPendingInviteCode,
      refreshConfig,
      signInWithGoogleIdToken,
      signInDev,
      startStandaloneGoogleHandoff,
      cancelStandaloneGoogleHandoff,
      completeSessionFromToken,
      signOut,
      refreshGroups,
      openGroup,
      leaveActiveGroupView,
      leaveGroup,
      kickMember,
      refreshActiveGroup,
      createGroup,
      joinInviteInput,
      changeDate,
      setDate,
      refreshSchedule,
      logPrayerNow,
      logPrayerAtLocalTime,
      deletePrayerLog,
      changeMonth,
      refreshLeaderboard,
      generateInvite,
      saveMyLocation,
      resetMyLocation,
      saveGroupDetails,
      saveScoringConfig,
      saveAvatar,
      saveDisplayName,
      toggleReminders,
      updateReminderMinutes,
      sendTestReminder,
      consumePendingTimePickerRequest,
    }),
    [
      activeGroup,
      activeTab,
      api,
      apiBaseUrl,
      cancelStandaloneGoogleHandoff,
      changeDate,
      changeMonth,
      clearAuthCallbackRoute,
      completeSessionFromToken,
      consumePendingTimePickerRequest,
      createGroup,
      currentUser,
      deletePrayerLog,
      devicePushSubscribed,
      dismissJoinRoute,
      dismissToast,
      generateInvite,
      groups,
      handoffSession,
      installGuideOpen,
      isAuthCallbackRoute,
      isBootstrapping,
      isLoading,
      isOfflineData,
      isOnline,
      joinInviteInput,
      kickMember,
      latestInvite,
      leaderboard,
      leaveActiveGroupView,
      leaveGroup,
      logPrayerAtLocalTime,
      logPrayerNow,
      notificationPermission,
      openGroup,
      pendingInviteCode,
      pendingTimePickerRequest,
      platform,
      refreshActiveGroup,
      refreshConfig,
      refreshGroups,
      refreshLeaderboard,
      refreshSchedule,
      reminderMinutesBeforeEnd,
      remindersEnabled,
      resetMyLocation,
      resolvedTheme,
      routeJoinCode,
      saveAvatar,
      saveDisplayName,
      saveGroupDetails,
      saveMyLocation,
      saveScoringConfig,
      savingAvatar,
      savingReminders,
      schedule,
      selectTab,
      selectedDate,
      selectedMonth,
      sendTestReminder,
      sendingTestReminder,
      serverConfig,
      setDate,
      setPendingInviteCode,
      setThemeMode,
      showAvatarStudio,
      showToast,
      signInDev,
      signInWithGoogleIdToken,
      signOut,
      startStandaloneGoogleHandoff,
      swNeedRefresh,
      themeMode,
      toast,
      toggleReminders,
      updateReminderMinutes,
    ]
  );

  return <AppContext.Provider value={value}>{children}</AppContext.Provider>;
};

export function useApp(): AppContextValue {
  const ctx = useContext(AppContext);
  if (!ctx) {
    throw new Error('useApp must be used inside <AppProvider>');
  }
  return ctx;
}
