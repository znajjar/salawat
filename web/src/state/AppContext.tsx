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
  AuthManager,
  SessionLifecycleSync,
  clearPkceTransaction,
  loadPendingHandoff,
  normalizeAuthConfig,
  savePendingHandoff,
  type AuthSessionTokens,
  type HandoffStartResult,
} from '../lib/auth';
import { resolveNextActiveGroupId } from '../lib/groupActions';
import {
  coerceTabForRole,
  isPureSpectatorUser,
  type MainTab,
} from '../lib/spectatorMode';
import { parseInviteInput } from '../lib/inviteParser';
import {
  getPlatformInfo,
  getPwaInstallStatus,
  initInstallPromptListener,
  subscribeAppInstalled,
  subscribePwaInstallStatus,
  triggerNativeInstallPrompt,
  type PlatformInfo,
  type PwaInstallStatus,
} from '../lib/platform';
import {
  buildPrayedAtIso,
  getSystemPrefers24Hour,
  getTodayInTimezone,
  resolveTimeFormat,
  shiftDate,
  stepLeaderboardDay,
  stepLeaderboardMonth,
} from '../lib/prayerTime';
import { getApiBaseUrl } from '../lib/runtimeConfig';
import {
  DEFAULT_ISHA_BEDTIME,
  DEFAULT_ISHA_BEDTIME_ENABLED,
  NOTIFICATION_ACTION_EARLIER_TIME,
  NOTIFICATION_ACTION_PRAYED_NOW,
  buildSpectatorAlertUrl,
  clampReminderMinutes,
  dismissLoggedPrayerReminderNotifications,
  dismissPrayerReminderNotification,
  findDueForegroundReminders,
  formatBedtimeLabel,
  getBrowserNotificationPermission,
  getCurrentPushSubscription,
  getNotificationCapabilities,
  isValidBedtimeHHMM,
  normalizeBedtimeHHMM,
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
import { clearSwAuthContext, saveSwTimeFormatMode } from '../lib/swAuthBridge';
import {
  cacheGet,
  cacheSet,
  clearAuthStorage,
  clearAuthTokens,
  getActiveGroupId,
  getAuthSsoBound,
  getAuthToken,
  getCachedIshaBedtime,
  getCachedIshaBedtimeEnabled,
  getCachedReminderMinutes,
  getDeviceRemindersEnabled,
  getForegroundNotifiedKeys,
  getPendingInviteCode,
  getPersonalTrackingOptIn,
  getThemeMode,
  getTimeFormatMode,
  isAutoSsoSuppressed,
  markForegroundNotifiedKey,
  setActiveGroupId,
  setAuthExpiresAt,
  setAuthRefreshToken,
  setAuthToken,
  setAutoSsoSuppressed,
  setCachedIshaBedtime,
  setCachedIshaBedtimeEnabled,
  setCachedReminderMinutes,
  setDeviceRemindersEnabled,
  setPendingInviteCode as storePendingInviteCode,
  setPersonalTrackingOptIn,
  setThemeMode as storeThemeMode,
  setTimeFormatMode as storeTimeFormatMode,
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
  type AssignableGroupRole,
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
  type ResolvedTimeFormat,
  type SpectatorAlertGroupDto,
  type ThemeMode,
  type TimeFormatMode,
  type UpdateGroupRequest,
  type UpdateMyLocationRequest,
  type UpdateReminderSettingsRequest,
  type UpdateSpectatorGroupAlertRequest,
  type UserDto,
  type UserLocationDto,
} from '../types/api';

export type { MainTab };

export interface ToastMessage {
  id: number;
  message: string;
  kind: 'info' | 'error';
}

export interface PendingTimePickerRequest {
  prayerDate: string | null;
  prayer: PrayerName;
}

export interface AppContextValue {
  api: ApiClient;
  authManager: AuthManager;
  apiBaseUrl: string;
  platform: PlatformInfo;
  pwaStatus: PwaInstallStatus;
  isBootstrapping: boolean;
  isLoading: boolean;
  isOnline: boolean;
  isOfflineData: boolean;
  serverConfig: PublicConfigResponse | null;
  currentUser: UserDto | null;
  myLocation: UserLocationDto | null;
  groups: GroupSummaryDto[];
  activeGroup: GroupDetailDto | null;
  isPureSpectator: boolean;
  selectedDate: string;
  schedule: DailyScheduleResponse | null;
  selectedLeaderboardDate: string;
  selectedMonth: string;
  leaderboard: LeaderboardResponse | null;
  latestInvite: InviteDto | null;
  pendingInviteCode: string | null;
  activeTab: MainTab;
  showGroupSettings: boolean;
  showGroupPrayerLog: boolean;
  showAvatarStudio: boolean;
  savingAvatar: boolean;
  themeMode: ThemeMode;
  resolvedTheme: 'light' | 'dark';
  timeFormatMode: TimeFormatMode;
  resolvedTimeFormat: ResolvedTimeFormat;
  toast: ToastMessage | null;
  swNeedRefresh: boolean;
  handoffSession: HandoffStartResult | null;
  installGuideOpen: boolean;
  routeJoinCode: string | null;
  isAuthCallbackRoute: boolean;
  pendingTimePickerRequest: PendingTimePickerRequest | null;
  remindersEnabled: boolean;
  reminderMinutesBeforeEnd: number;
  ishaBedtimeEnabled: boolean;
  ishaBedtime: string;
  devicePushSubscribed: boolean;
  notificationPermission: BrowserNotificationPermission;
  savingReminders: boolean;
  sendingTestReminder: boolean;
  spectatorAlertGroups: SpectatorAlertGroupDto[];
  savingSpectatorAlerts: boolean;
  sendingTestSpectatorAlert: boolean;

  showToast: (message: string, kind?: 'info' | 'error') => void;
  dismissToast: () => void;
  setThemeMode: (mode: ThemeMode) => void;
  setTimeFormatMode: (mode: TimeFormatMode) => void;
  selectTab: (tab: MainTab) => void;
  enablePersonalTracking: () => void;
  openGroupSettings: () => void;
  closeGroupSettings: () => void;
  openGroupPrayerLog: () => void;
  closeGroupPrayerLog: () => void;
  openAvatarStudio: () => void;
  closeAvatarStudio: () => void;
  openInstallGuide: () => void;
  closeInstallGuide: () => void;
  triggerInstallApp: () => Promise<void>;
  applySwUpdate: () => Promise<void>;
  dismissSwUpdate: () => void;
  dismissJoinRoute: () => void;
  clearAuthCallbackRoute: () => void;
  setPendingInviteCode: (code: string | null) => void;
  refreshConfig: () => Promise<PublicConfigResponse | null>;
  startOidcSignIn: () => Promise<void>;
  signInWithGoogleIdToken: (idToken: string) => Promise<boolean>;
  signInDev: (displayName: string, email?: string | null) => Promise<boolean>;
  prepareStandaloneHandoff: () => Promise<HandoffStartResult | null>;
  activateStandaloneHandoff: (
    session: HandoffStartResult,
    options?: { deferStateUpdate?: boolean }
  ) => void;
  startStandaloneHandoff: () => Promise<{ url: string; handoffId: string } | null>;
  cancelStandaloneHandoff: () => void;
  startStandaloneGoogleHandoff: () => Promise<{ url: string; handoffId: string } | null>;
  cancelStandaloneGoogleHandoff: () => void;
  completeSessionFromTokens: (tokens: AuthSessionTokens) => Promise<UserDto>;
  completeSessionFromToken: (token: string, user: UserDto) => Promise<void>;
  signOut: () => Promise<void>;
  refreshGroups: () => Promise<void>;
  openGroup: (groupId: string) => Promise<void>;
  leaveGroup: () => Promise<boolean>;
  kickMember: (userId: string, displayName?: string) => Promise<boolean>;
  updateMemberRole: (
    groupId: string,
    userId: string,
    role: AssignableGroupRole,
    displayName?: string
  ) => Promise<boolean>;
  refreshActiveGroup: () => Promise<void>;
  createGroup: (payload: CreateGroupRequest) => Promise<boolean>;
  joinInviteInput: (rawInput: string) => Promise<boolean>;
  changeDate: (deltaDays: number) => void;
  setDate: (date: string) => void;
  refreshSchedule: () => Promise<void>;
  logPrayerNow: (prayer: PrayerName) => Promise<boolean>;
  logPrayerAtLocalTime: (
    prayer: PrayerName,
    hour: number,
    minute: number,
    prayedDate?: string
  ) => Promise<boolean>;
  deletePrayerLog: (logId: string) => Promise<boolean>;
  changeLeaderboardDay: (deltaDays: number) => void;
  changeLeaderboardMonth: (deltaMonths: number) => void;
  jumpLeaderboardToLatest: () => void;
  setLeaderboardDate: (date: string) => void;
  changeMonth: (deltaMonths: number) => void;
  refreshLeaderboard: () => Promise<void>;
  generateInvite: (opts?: CreateInviteRequest) => Promise<InviteDto | null>;
  saveMyLocation: (payload: UpdateMyLocationRequest) => Promise<boolean>;
  saveGroupDetails: (payload: UpdateGroupRequest) => Promise<boolean>;
  saveScoringConfig: (config: GroupScoringConfig) => Promise<boolean>;
  saveAvatar: (avatarUrl: string) => Promise<boolean>;
  saveDisplayName: (displayName: string) => Promise<boolean>;
  toggleReminders: (enabled: boolean) => Promise<boolean>;
  updateReminderMinutes: (minutes: number) => Promise<boolean>;
  updateIshaBedtime: (opts: { enabled?: boolean; bedtime?: string }) => Promise<boolean>;
  sendTestReminder: () => Promise<boolean>;
  refreshSpectatorAlertSettings: () => Promise<void>;
  updateSpectatorGroupAlert: (
    groupId: string,
    payload: UpdateSpectatorGroupAlertRequest
  ) => Promise<boolean>;
  sendTestSpectatorAlert: (groupId?: string | null) => Promise<boolean>;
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
  const groupId = search.get('group')?.trim() || null;
  const parsedNotif = parseReminderNotificationQuery(search);

  return {
    joinCode,
    tab,
    groupId,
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
  const [selectedLeaderboardDate, setSelectedLeaderboardDate] = useState<string>(() =>
    getTodayInTimezone(deviceTz)
  );
  const selectedMonth = selectedLeaderboardDate.slice(0, 7);
  const leaderboardRequestSeqRef = useRef(0);
  const [leaderboard, setLeaderboard] = useState<LeaderboardResponse | null>(null);
  const [latestInvite, setLatestInvite] = useState<InviteDto | null>(null);

  const [pendingInviteCode, setPendingInviteCodeState] = useState<string | null>(() =>
    getPendingInviteCode()
  );
  const [hasOptedIntoTracking, setHasOptedIntoTracking] = useState<boolean>(() =>
    getPersonalTrackingOptIn()
  );
  const [activeTab, setActiveTab] = useState<MainTab>(initialRoute.tab);
  const [showGroupSettings, setShowGroupSettings] = useState(false);
  const [showGroupPrayerLog, setShowGroupPrayerLog] = useState(false);
  const [showAvatarStudio, setShowAvatarStudio] = useState(false);
  const [savingAvatar, setSavingAvatar] = useState(false);

  const [themeMode, setThemeModeState] = useState<ThemeMode>(() => getThemeMode());
  const [systemDark, setSystemDark] = useState<boolean>(() => getSystemPrefersDark());
  const [timeFormatMode, setTimeFormatModeState] = useState<TimeFormatMode>(() =>
    getTimeFormatMode()
  );
  const [system24Hour, setSystem24Hour] = useState<boolean>(() => getSystemPrefers24Hour());
  const [toast, setToast] = useState<ToastMessage | null>(null);
  const [swNeedRefresh, setSwNeedRefresh] = useState(false);
  const [installGuideOpen, setInstallGuideOpen] = useState(false);
  const [pwaStatus, setPwaStatus] = useState<PwaInstallStatus>(() => getPwaInstallStatus());
  const [handoffSession, setHandoffSession] = useState<HandoffStartResult | null>(() =>
    loadPendingHandoff()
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
  const [ishaBedtimeEnabled, setIshaBedtimeEnabled] = useState<boolean>(() =>
    getCachedIshaBedtimeEnabled()
  );
  const [ishaBedtime, setIshaBedtime] = useState<string>(() => getCachedIshaBedtime());
  const [devicePushSubscribed, setDevicePushSubscribed] = useState<boolean>(false);
  const [notificationPermission, setNotificationPermission] =
    useState<BrowserNotificationPermission>(() => getBrowserNotificationPermission());
  const [savingReminders, setSavingReminders] = useState<boolean>(false);
  const [sendingTestReminder, setSendingTestReminder] = useState<boolean>(false);
  const [spectatorAlertGroups, setSpectatorAlertGroups] = useState<SpectatorAlertGroupDto[]>([]);
  const [savingSpectatorAlerts, setSavingSpectatorAlerts] = useState<boolean>(false);
  const [sendingTestSpectatorAlert, setSendingTestSpectatorAlert] = useState<boolean>(false);

  const toastTimerRef = useRef<number | null>(null);
  const toastCounterRef = useRef(0);
  const groupsRef = useRef<GroupSummaryDto[]>(groups);
  groupsRef.current = groups;
  const activeGroupRef = useRef<GroupDetailDto | null>(activeGroup);
  activeGroupRef.current = activeGroup;
  const spectatorAlertGroupsRef = useRef<SpectatorAlertGroupDto[]>(spectatorAlertGroups);
  spectatorAlertGroupsRef.current = spectatorAlertGroups;
  const remindersEnabledRef = useRef<boolean>(remindersEnabled);
  remindersEnabledRef.current = remindersEnabled;
  const currentUserRef = useRef<UserDto | null>(currentUser);
  currentUserRef.current = currentUser;
  const hasOptedIntoTrackingRef = useRef<boolean>(hasOptedIntoTracking);
  hasOptedIntoTrackingRef.current = hasOptedIntoTracking;
  const serverConfigRef = useRef<PublicConfigResponse | null>(serverConfig);
  serverConfigRef.current = serverConfig;
  const openGroupRef = useRef<(groupId: string, silent?: boolean) => Promise<void>>(async () => {});
  const recoveringGroupIdRef = useRef<string | null>(null);
  const pendingDeferredHandoffIdRef = useRef<string | null>(null);
  const sessionSyncRef = useRef<SessionLifecycleSync | null>(null);
  const completeSessionFromTokensRef = useRef<(tokens: AuthSessionTokens) => Promise<UserDto>>(
    async () => {
      throw new Error('Session handler not initialized');
    }
  );
  const refreshConfigRef = useRef<() => Promise<PublicConfigResponse | null>>(async () => null);

  const myLocation = useMemo<UserLocationDto | null>(
    () => currentUser?.location ?? schedule?.location ?? null,
    [currentUser?.location, schedule?.location]
  );

  const isPureSpectator = useMemo(
    () => isPureSpectatorUser(groups, currentUser, hasOptedIntoTracking),
    [currentUser, groups, hasOptedIntoTracking]
  );
  const isPureSpectatorRef = useRef<boolean>(isPureSpectator);
  isPureSpectatorRef.current = isPureSpectator;

  const effectiveActiveTab = coerceTabForRole(activeTab, isPureSpectator);

  // Keep activeTab synchronized when live role transitions turn the user into a pure spectator
  useEffect(() => {
    if (isPureSpectator && activeTab === 'today') {
      setActiveTab('leaderboard');
    }
  }, [activeTab, isPureSpectator]);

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
    pendingDeferredHandoffIdRef.current = null;
    clearAuthStorage();
    void clearSwAuthContext();
    sessionSyncRef.current?.reset();
    setIsOfflineData(false);
    setCurrentUser(null);
    setGroups([]);
    setActiveGroup(null);
    setSchedule(null);
    setLeaderboard(null);
    setLatestInvite(null);
    setShowGroupSettings(false);
    setShowGroupPrayerLog(false);
    setShowAvatarStudio(false);
    setPendingTimePickerRequest(null);
    setHasOptedIntoTracking(false);
    setRemindersEnabled(false);
    setIshaBedtimeEnabled(DEFAULT_ISHA_BEDTIME_ENABLED);
    setIshaBedtime(DEFAULT_ISHA_BEDTIME);
    setDevicePushSubscribed(false);
    setSpectatorAlertGroups([]);
  }, []);

  const apiBaseUrl = useMemo(() => getApiBaseUrl(), []);

  const { api, authManager, sessionSync } = useMemo(() => {
    const manager = new AuthManager({ apiBaseUrl });
    const client = new ApiClient({
      baseUrl: apiBaseUrl,
      getToken: () => manager.getValidAccessToken(),
      refreshToken: (failedToken) => manager.refreshAccessToken(failedToken),
      onUnauthorized: handleUnauthorized,
    });
    manager.setApi(client);
    const sync = new SessionLifecycleSync({
      authManager: manager,
      api: client,
      isStandalone: platform.isStandalone,
      ensureConfig: () => refreshConfigRef.current(),
      onUnauthorized: handleUnauthorized,
      onAccountSwitched: async (tokens) => {
        await completeSessionFromTokensRef.current(tokens);
      },
      onUserRefreshed: (freshUser) => {
        cacheSet('me', freshUser);
        setCurrentUser(freshUser);
      },
    });
    return { api: client, authManager: manager, sessionSync: sync };
  }, [apiBaseUrl, handleUnauthorized, platform.isStandalone]);
  sessionSyncRef.current = sessionSync;

  const resolvedTheme: 'light' | 'dark' =
    themeMode === 'dark' || (themeMode === 'system' && systemDark) ? 'dark' : 'light';
  const resolvedTimeFormat: ResolvedTimeFormat = resolveTimeFormat(timeFormatMode, system24Hour);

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

  // Re-evaluate system 12h/24h preference when returning to the app or changing locale
  useEffect(() => {
    if (typeof window === 'undefined') return;
    const refreshSystemClock = () => setSystem24Hour(getSystemPrefers24Hour());
    const onVisibility = () => {
      if (!document.hidden) refreshSystemClock();
    };
    window.addEventListener('focus', refreshSystemClock);
    window.addEventListener('languagechange', refreshSystemClock);
    document.addEventListener('visibilitychange', onVisibility);
    return () => {
      window.removeEventListener('focus', refreshSystemClock);
      window.removeEventListener('languagechange', refreshSystemClock);
      document.removeEventListener('visibilitychange', onVisibility);
    };
  }, []);

  // Mirror time format preference to IndexedDB so Web Push notifications in sw.ts match
  useEffect(() => {
    void saveSwTimeFormatMode(timeFormatMode);
  }, [timeFormatMode]);

  // Init SW + install prompt listener + online/offline listeners
  useEffect(() => {
    initInstallPromptListener();
    const unsubPwa = subscribePwaInstallStatus(setPwaStatus);
    const unsubInstalled = subscribeAppInstalled(() => {
      setInstallGuideOpen(false);
      showToast('Salawat installed! Open it anytime from your Home Screen.');
    });
    initServiceWorker();
    const unsubSw = subscribeSwStatus((s) => setSwNeedRefresh(s.needRefresh));

    const handleOnline = () => setIsOnline(true);
    const handleOffline = () => setIsOnline(false);
    window.addEventListener('online', handleOnline);
    window.addEventListener('offline', handleOffline);

    return () => {
      unsubPwa();
      unsubInstalled();
      unsubSw();
      window.removeEventListener('online', handleOnline);
      window.removeEventListener('offline', handleOffline);
    };
  }, [showToast]);

  const triggerInstallApp = useCallback(async () => {
    const current = getPwaInstallStatus();
    if (current.isStandalone) {
      showToast('Salawat is already installed on this device!');
      return;
    }
    if (current.hasNativePrompt) {
      const outcome = await triggerNativeInstallPrompt();
      if (outcome === 'accepted') {
        showToast('Salawat is being installed');
      } else if (outcome === 'error') {
        showToast('Install dialog could not open — try browser menu → Install app', 'error');
      }
      return;
    }
    setInstallGuideOpen(true);
  }, [showToast]);

  const setThemeMode = useCallback((mode: ThemeMode) => {
    storeThemeMode(mode);
    setThemeModeState(mode);
  }, []);

  const setTimeFormatMode = useCallback((mode: TimeFormatMode) => {
    storeTimeFormatMode(mode);
    setTimeFormatModeState(mode);
    void saveSwTimeFormatMode(mode);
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
    async (date: string, silent = false) => {
      if (!silent) setIsLoading(true);
      const cacheKey = `schedule:${date}`;
      try {
        const data = await api.getSchedule(date);
        cacheSet(cacheKey, data);
        setSchedule(data);
        setIsOfflineData(false);
        const loggedPrayers = data.prayers.filter((p) => p.log !== null).map((p) => p.prayer);
        if (loggedPrayers.length > 0) {
          void dismissLoggedPrayerReminderNotifications(data.date, loggedPrayers);
        }
        if (data.location) {
          setCurrentUser((prev) => {
            if (!prev) return prev;
            const next = { ...prev, location: data.location };
            cacheSet('me', next);
            return next;
          });
        }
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

  const recoverFromRemovedGroup = useCallback(
    async (removedGroupId: string, errorMessage?: string) => {
      if (recoveringGroupIdRef.current === removedGroupId) return;
      recoveringGroupIdRef.current = removedGroupId;
      try {
        setShowGroupSettings(false);
        setShowGroupPrayerLog(false);
        setLatestInvite(null);

        let updatedGroups: GroupSummaryDto[];
        try {
          updatedGroups = await api.listGroups();
          cacheSet('groups', updatedGroups);
          setGroups(updatedGroups);
        } catch {
          updatedGroups = groupsRef.current.filter((g) => g.id !== removedGroupId);
          setGroups(updatedGroups);
        }

        const nextGroupId = resolveNextActiveGroupId(updatedGroups, null, removedGroupId);
        if (nextGroupId) {
          await openGroupRef.current(nextGroupId, true);
        } else {
          setActiveGroupId(null);
          setActiveGroup(null);
          setLeaderboard(null);
        }
        showToast(errorMessage || 'You are no longer a member of this group', 'error');
      } finally {
        if (recoveringGroupIdRef.current === removedGroupId) {
          recoveringGroupIdRef.current = null;
        }
      }
    },
    [api, showToast]
  );

  const loadLeaderboard = useCallback(
    async (groupId: string, date: string, silent = false) => {
      const seq = ++leaderboardRequestSeqRef.current;
      if (!silent) setIsLoading(true);
      const cacheKey = `leaderboard:${groupId}:${date}`;
      try {
        const data = await api.getLeaderboard(groupId, { date });
        if (leaderboardRequestSeqRef.current !== seq) return;
        cacheSet(cacheKey, data);
        setLeaderboard(data);
        setIsOfflineData(false);
      } catch (err) {
        if (leaderboardRequestSeqRef.current !== seq) return;
        if (err instanceof ApiError && (err.status === 403 || err.status === 404)) {
          await recoverFromRemovedGroup(groupId, err.message);
          return;
        }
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
        if (!silent && leaderboardRequestSeqRef.current === seq) {
          setIsLoading(false);
        }
      }
    },
    [api, recoverFromRemovedGroup, showToast]
  );

  const openGroup = useCallback(
    async (groupId: string, silent = false) => {
      if (!silent) setIsLoading(true);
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
        const today = getTodayInTimezone(group.timezone || deviceTz);

        setActiveGroup(group);
        setGroups((prev) => {
          const next = prev.map((g) =>
            g.id === group.id
              ? {
                  ...g,
                  name: group.name,
                  timezone: group.timezone,
                  role: group.my_role,
                  member_count: group.members.filter((m) => m.role !== 'spectator').length,
                  spectator_count: group.members.filter((m) => m.role === 'spectator').length,
                }
              : g
          );
          cacheSet('groups', next);
          return next;
        });
        setSelectedLeaderboardDate(today);
        setLatestInvite(null);
        setShowGroupSettings(false);
        setShowGroupPrayerLog(false);
        setLeaderboard((prev) => (prev?.group_id === group.id ? prev : null));
        if (!silent) setIsLoading(false);

        void loadLeaderboard(group.id, today, true);
      } catch (err) {
        if (!silent) setIsLoading(false);
        if (err instanceof ApiError && (err.status === 403 || err.status === 404)) {
          await recoverFromRemovedGroup(groupId, err.message);
          return;
        }
        showToast(err instanceof Error ? err.message : 'Failed to open group', 'error');
      }
    },
    [api, deviceTz, loadLeaderboard, recoverFromRemovedGroup, showToast]
  );
  openGroupRef.current = openGroup;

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

        const today = getTodayInTimezone(group.timezone || deviceTz);

        setGroups(updatedGroups);
        setActiveGroup(group);
        setSelectedLeaderboardDate(today);
        setShowGroupSettings(false);
        setShowGroupPrayerLog(false);
        setActiveTab('leaderboard');
        setLatestInvite(null);
        setIsLoading(false);
        showToast(
          group.my_role === 'spectator'
            ? `Now watching "${group.name}"`
            : `Joined "${group.name}"`
        );

        void loadLeaderboard(group.id, today, true);
        if (
          !isPureSpectatorUser(
            updatedGroups,
            currentUserRef.current,
            hasOptedIntoTrackingRef.current
          )
        ) {
          void loadSchedule(selectedDate, true);
        }
        return true;
      } catch (err) {
        setPendingInviteCode(null);
        setIsLoading(false);
        showToast(err instanceof Error ? err.message : 'Failed to join group', 'error');
        return false;
      }
    },
    [api, deviceTz, dismissJoinRoute, loadLeaderboard, loadSchedule, selectedDate, setPendingInviteCode, showToast]
  );

  const completeSessionFromTokens = useCallback(
    async (tokens: AuthSessionTokens): Promise<UserDto> => {
      setAutoSsoSuppressed(false);
      const user = await authManager.hydrateCanonicalUser(tokens, api);
      cacheSet('me', user);
      sessionSync.markRevalidated();

      const isOnlineNow = typeof navigator === 'undefined' ? true : navigator.onLine;
      const loadedCfg = authManager.getConfig();
      const loadedAuthCfg = loadedCfg ? normalizeAuthConfig(loadedCfg) : null;
      if (
        tokens.provider === 'oidc' &&
        getAuthSsoBound() === null &&
        isOnlineNow &&
        loadedAuthCfg?.mode === 'oidc' &&
        loadedAuthCfg.features.cookie_sso
      ) {
        void authManager
          .probeAndBindCookieSso({ isStandalone: platform.isStandalone })
          .then((bound) => {
            if (bound === '1' || bound === '0') {
              sessionSync.markProbed(tokens.accessToken);
              if (bound === '1') {
                sessionSync.markCookieSsoChecked();
              }
            }
          })
          .catch(() => {});
      }

      const userGroups = await api.listGroups();
      cacheSet('groups', userGroups);

      const effectiveTz = user.location?.timezone || deviceTz;
      const today = getTodayInTimezone(effectiveTz);
      const pending = getPendingInviteCode();
      const pureSpectatorBeforeJoin = isPureSpectatorUser(
        userGroups,
        user,
        hasOptedIntoTrackingRef.current
      );

      pendingDeferredHandoffIdRef.current = null;
      savePendingHandoff(null);
      setHandoffSession(null);
      // Pre-set leaderboard tab when a pending invite or pure spectator role applies
      // so parents never see a flash of Today / InlineLocationSetupCard.
      if (pending || pureSpectatorBeforeJoin) {
        setActiveTab('leaderboard');
      } else {
        setActiveTab('today');
      }
      currentUserRef.current = user;
      setCurrentUser(user);
      setGroups(userGroups);
      setSelectedDate(today);
      setIsLoading(false);
      clearAuthCallbackRoute();
      showToast(`Welcome, ${user.display_name}`);

      if (pending) {
        const joined = await joinInviteInput(pending);
        if (!joined) {
          if (!pureSpectatorBeforeJoin) {
            setActiveTab('today');
            void loadSchedule(today, true);
          }
          const fallbackGroupId = resolveNextActiveGroupId(userGroups, getActiveGroupId());
          if (fallbackGroupId) {
            void openGroup(fallbackGroupId, true);
          }
        }
      } else {
        if (!pureSpectatorBeforeJoin) {
          void loadSchedule(today, true);
        }
        const targetGroupId = resolveNextActiveGroupId(userGroups, getActiveGroupId());
        if (targetGroupId) {
          void openGroup(targetGroupId, true);
        }
      }

      return user;
    },
    [
      api,
      authManager,
      clearAuthCallbackRoute,
      deviceTz,
      joinInviteInput,
      loadSchedule,
      openGroup,
      platform.isStandalone,
      sessionSync,
      showToast,
    ]
  );
  completeSessionFromTokensRef.current = completeSessionFromTokens;

  const completeSessionFromToken = useCallback(
    async (token: string, user: UserDto) => {
      await completeSessionFromTokens({
        accessToken: token,
        refreshToken: null,
        expiresAtMs: null,
        provider: 'builtin',
        user,
      });
    },
    [completeSessionFromTokens]
  );

  const refreshConfig = useCallback(async (): Promise<PublicConfigResponse | null> => {
    try {
      const cfg = await api.getConfig();
      cacheSet('config', cfg);
      authManager.setConfig(cfg);
      setServerConfig(cfg);
      return cfg;
    } catch {
      const cached = cacheGet<PublicConfigResponse>('config');
      if (cached) {
        authManager.setConfig(cached);
        setServerConfig(cached);
        return cached;
      }
      return null;
    }
  }, [api, authManager]);
  refreshConfigRef.current = refreshConfig;

  // Bootstrap on app startup
  useEffect(() => {
    if (isAuthCallbackRoute) return;
    if (currentUserRef.current && serverConfigRef.current) {
      setIsBootstrapping(false);
      return;
    }

    let cancelled = false;
    async function bootstrap() {
      const cfg = await refreshConfig();
      const authCfg = cfg ? normalizeAuthConfig(cfg) : null;

      const syncResult = await sessionSync.syncOnBootstrap(authCfg, () => cancelled);
      if (cancelled) return;

      let token = syncResult.token;
      let signedInViaSilentSso = syncResult.signedInViaSilentSso;

      if (!token && !syncResult.skipSilentSso) {
        if (authCfg?.mode === 'oidc' && authCfg.features.cookie_sso && !isAutoSsoSuppressed()) {
          const ssoTokens = await authManager.trySilentSso();
          if (ssoTokens && !cancelled) {
            authManager.persistTokens(ssoTokens);
            token = ssoTokens.accessToken;
            signedInViaSilentSso = true;
          }
        }
      }

      if (!token) {
        if (!getAuthToken()) {
          void clearSwAuthContext();
        }
        if (!cancelled) setIsBootstrapping(false);
        return;
      }
      void authManager.syncSwAuthBridge();

      try {
        let user: UserDto;
        let userGroups: GroupSummaryDto[];
        try {
          [user, userGroups] = await Promise.all([api.getMe(), api.listGroups()]);
          cacheSet('me', user);
          cacheSet('groups', userGroups);
          sessionSync.markRevalidated();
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
        currentUserRef.current = user;
        setCurrentUser(user);
        setGroups(userGroups);

        const effectiveTz = user.location?.timezone || deviceTz;
        const today = getTodayInTimezone(effectiveTz);
        const targetDate = initialRoute.prayerDate || today;
        setSelectedDate(targetDate);

        const pureSpectator = isPureSpectatorUser(
          userGroups,
          user,
          hasOptedIntoTrackingRef.current
        );

        // If user landed directly on /join/:code, let JoinInviteScreen handle the preview/join cleanly
        if (initialRoute.joinCode) {
          setIsBootstrapping(false);
          if (!pureSpectator) {
            void loadSchedule(targetDate, true);
          }
          return;
        }

        const pending = getPendingInviteCode();
        if (pending) {
          // Resolve pending invite before finishing bootstrap so spectator invites land
          // directly on Leaderboard without flashing Today / location setup.
          setActiveTab('leaderboard');
          const joined = await joinInviteInput(pending);
          if (cancelled) return;
          setIsBootstrapping(false);
          if (!joined) {
            const fallbackTab = coerceTabForRole(initialRoute.tab, pureSpectator);
            setActiveTab(fallbackTab);
            if (!pureSpectator) {
              void loadSchedule(targetDate, true);
            }
            const fallbackGroupId = resolveNextActiveGroupId(userGroups, getActiveGroupId());
            if (fallbackGroupId) {
              void openGroup(fallbackGroupId, true);
            }
          }
          return;
        }

        const resolvedTab = coerceTabForRole(initialRoute.tab, pureSpectator);
        setActiveTab(resolvedTab);

        const requestedGroupId =
          initialRoute.groupId && userGroups.some((g) => g.id === initialRoute.groupId)
            ? initialRoute.groupId
            : null;
        const targetGroupId =
          requestedGroupId || resolveNextActiveGroupId(userGroups, getActiveGroupId());
        setIsBootstrapping(false);

        // Load per-user schedule only for participating / solo users (skip for pure spectators)
        if (!pureSpectator) {
          void loadSchedule(targetDate, true);
        }

        // Silently load active group for Leaderboard if user belongs to any group
        if (targetGroupId) {
          void openGroup(targetGroupId, true);
        } else {
          setActiveGroupId(null);
          setActiveGroup(null);
          setLeaderboard(null);
        }

        // Handle reminder notification deep-link actions (group-agnostic, participants only)
        if (!pureSpectator) {
          if (
            initialRoute.prayer &&
            initialRoute.notificationAction === NOTIFICATION_ACTION_EARLIER_TIME
          ) {
            setActiveTab('today');
            setPendingTimePickerRequest({
              prayerDate: initialRoute.prayerDate,
              prayer: initialRoute.prayer,
            });
          } else if (
            initialRoute.prayer &&
            initialRoute.prayerDate &&
            initialRoute.notificationAction === NOTIFICATION_ACTION_PRAYED_NOW
          ) {
            setActiveTab('today');
            try {
              const log = await api.logPrayer({
                prayer_date: initialRoute.prayerDate,
                prayer: initialRoute.prayer,
                prayed_at: null,
              });
              void loadSchedule(initialRoute.prayerDate, true);
              const label = PRAYER_LABELS[initialRoute.prayer];
              showToast(log.is_late ? `${label} logged (late)` : `${label} logged`);
            } catch (logErr) {
              showToast(
                logErr instanceof Error ? logErr.message : 'Failed to log prayer',
                'error'
              );
            }
          }
        }

        if (
          typeof window !== 'undefined' &&
          (initialRoute.notificationAction ||
            initialRoute.prayer ||
            initialRoute.prayerDate ||
            initialRoute.groupId)
        ) {
          window.history.replaceState({}, '', '/');
        }
      } catch (err) {
        if (cancelled) return;
        if (signedInViaSilentSso && !(err instanceof ApiError && err.isNetworkError)) {
          setAutoSsoSuppressed(true);
          clearAuthTokens();
          void clearSwAuthContext();
        }
        if (err instanceof ApiError && err.status === 401) {
          clearAuthStorage();
          void clearSwAuthContext();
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

  // Synchronize OIDC session state on tab/app resume (visibilitychange + window.focus)
  useEffect(() => {
    if (isAuthCallbackRoute || isBootstrapping || !currentUser) return;

    const triggerSync = () => {
      if (typeof navigator !== 'undefined' && !navigator.onLine) return;
      void sessionSync.syncOnResume();
    };

    const handleVisibilityChange = () => {
      if (document.visibilityState === 'hidden') {
        sessionSync.notifyTabHidden();
      } else if (document.visibilityState === 'visible') {
        triggerSync();
      }
    };

    const handleFocus = () => {
      triggerSync();
    };

    document.addEventListener('visibilitychange', handleVisibilityChange);
    window.addEventListener('focus', handleFocus);

    return () => {
      document.removeEventListener('visibilitychange', handleVisibilityChange);
      window.removeEventListener('focus', handleFocus);
    };
  }, [currentUser, isAuthCallbackRoute, isBootstrapping, sessionSync]);

  // iOS/iPadOS Standalone OAuth Handoff poller (supports both OIDC and built-in Google)
  useEffect(() => {
    if (!handoffSession || currentUser || isAuthCallbackRoute || isBootstrapping) return;

    let cancelled = false;
    let inFlight = false;

    const pollOnce = async () => {
      if (cancelled || inFlight) return;
      if (Date.now() >= handoffSession.expiresAtMs) {
        savePendingHandoff(null);
        setHandoffSession(null);
        showToast('Sign-in link expired. Please try again.', 'error');
        return;
      }

      inFlight = true;
      try {
        const res = await authManager.pollHandoff(handoffSession);
        if (cancelled) return;
        if (res.status === 'completed') {
          savePendingHandoff(null);
          setHandoffSession(null);
          try {
            await completeSessionFromTokens(res.tokens);
          } catch (completeErr) {
            setIsLoading(false);
            showToast(
              completeErr instanceof Error
                ? completeErr.message
                : 'Failed to complete sign-in',
              'error'
            );
          }
        } else if (res.status === 'expired') {
          savePendingHandoff(null);
          setHandoffSession(null);
          showToast(res.message || 'Sign-in session expired. Please try again.', 'error');
        }
      } catch (err) {
        if (cancelled) return;
        if (err instanceof ApiError && (err.status === 404 || err.status === 403)) {
          savePendingHandoff(null);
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
  }, [
    authManager,
    completeSessionFromTokens,
    currentUser,
    handoffSession,
    isAuthCallbackRoute,
    isBootstrapping,
    showToast,
  ]);

  const startOidcSignIn = useCallback(async () => {
    setIsLoading(true);
    try {
      await authManager.startSignIn();
    } catch (err) {
      setIsLoading(false);
      showToast(err instanceof Error ? err.message : 'Failed to start sign-in', 'error');
    }
  }, [authManager, showToast]);

  const signInWithGoogleIdToken = useCallback(
    async (idToken: string): Promise<boolean> => {
      setIsLoading(true);
      try {
        setAutoSsoSuppressed(false);
        const auth = await api.authGoogle(idToken);
        await completeSessionFromTokens({
          accessToken: auth.token,
          refreshToken: null,
          expiresAtMs: null,
          provider: 'builtin',
          user: auth.user,
        });
        return true;
      } catch (err) {
        setIsLoading(false);
        showToast(err instanceof Error ? err.message : 'Google sign-in failed', 'error');
        return false;
      }
    },
    [api, completeSessionFromTokens, showToast]
  );

  const signInDev = useCallback(
    async (displayName: string, email?: string | null): Promise<boolean> => {
      if (!displayName.trim()) {
        showToast('Please enter your name', 'error');
        return false;
      }
      setIsLoading(true);
      try {
        setAutoSsoSuppressed(false);
        const auth = await api.authDev(displayName.trim(), email?.trim() || null);
        await completeSessionFromTokens({
          accessToken: auth.token,
          refreshToken: null,
          expiresAtMs: null,
          provider: 'dev',
          user: auth.user,
        });
        return true;
      } catch (err) {
        setIsLoading(false);
        showToast(err instanceof Error ? err.message : 'Dev sign-in failed', 'error');
        return false;
      }
    },
    [api, completeSessionFromTokens, showToast]
  );

  const prepareStandaloneHandoff = useCallback(async (): Promise<HandoffStartResult | null> => {
    try {
      return await authManager.prepareHandoff();
    } catch {
      return null;
    }
  }, [authManager]);

  const activateStandaloneHandoff = useCallback(
    (session: HandoffStartResult, options?: { deferStateUpdate?: boolean }) => {
      // Persist synchronously inside the click gesture so iOS/iPadOS background eviction
      // cannot lose the handoff session even if Safari opens immediately.
      setAutoSsoSuppressed(false);
      savePendingHandoff(session);
      if (options?.deferStateUpdate) {
        pendingDeferredHandoffIdRef.current = session.handoffId;
        window.setTimeout(() => {
          if (
            currentUserRef.current ||
            pendingDeferredHandoffIdRef.current !== session.handoffId
          ) {
            return;
          }
          pendingDeferredHandoffIdRef.current = null;
          setHandoffSession(session);
        }, 0);
      } else {
        pendingDeferredHandoffIdRef.current = null;
        setHandoffSession(session);
      }
    },
    []
  );

  const startStandaloneHandoff = useCallback(async () => {
    pendingDeferredHandoffIdRef.current = null;
    setIsLoading(true);
    try {
      const session = await authManager.startHandoff();
      savePendingHandoff(session);
      setHandoffSession(session);
      setIsLoading(false);
      return {
        handoffId: session.handoffId,
        url: session.loginUrl,
      };
    } catch (err) {
      setIsLoading(false);
      showToast(err instanceof Error ? err.message : 'Failed to start sign-in', 'error');
      return null;
    }
  }, [authManager, showToast]);

  const cancelStandaloneHandoff = useCallback(() => {
    pendingDeferredHandoffIdRef.current = null;
    savePendingHandoff(null);
    setHandoffSession(null);
  }, []);

  const signOut = useCallback(async () => {
    // 1. Suppress silent Cookie SSO immediately so sign-out never loops back in
    setAutoSsoSuppressed(true);

    const hadToken = Boolean(getAuthToken());
    if (hadToken) {
      // 2. Unsubscribe Web Push while the current access token is still valid
      const oldEndpoint = await unsubscribeBrowserPush();
      if (oldEndpoint) {
        await api.deletePushSubscription(oldEndpoint).catch(() => {});
      }
      // 3. Call provider logout + best-effort backend logout for legacy sessions
      await authManager.logout();
    }

    // 4. Clear pending handoff, PKCE transaction, local storage, SW bridge, and React state
    pendingDeferredHandoffIdRef.current = null;
    savePendingHandoff(null);
    clearPkceTransaction();
    setHandoffSession(null);
    handleUnauthorized();
    showToast('Signed out');
  }, [api, authManager, handleUnauthorized, showToast]);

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
    const removedGroupId = activeGroup.id;
    const prevRole = activeGroup.my_role;
    try {
      const updated = await api.getGroup(removedGroupId);
      cacheSet(`group:${updated.id}`, updated);
      setActiveGroup(updated);
      const updatedToday = getTodayInTimezone(updated.timezone || deviceTz);
      setSelectedLeaderboardDate((prev) => (prev > updatedToday ? updatedToday : prev));
      setIsOfflineData(false);
      // Sync live role promotions/demotions into the groups summary immediately
      setGroups((prev) => {
        const next = prev.map((g) =>
          g.id === updated.id
            ? {
                ...g,
                name: updated.name,
                timezone: updated.timezone,
                role: updated.my_role,
                member_count: updated.members.filter((m) => m.role !== 'spectator').length,
                spectator_count: updated.members.filter((m) => m.role === 'spectator').length,
              }
            : g
        );
        cacheSet('groups', next);
        return next;
      });
      if (updated.my_role !== prevRole) {
        void refreshGroups();
      }
    } catch (err) {
      if (err instanceof ApiError && (err.status === 403 || err.status === 404)) {
        await recoverFromRemovedGroup(removedGroupId, err.message);
      } else if (!(err instanceof ApiError && err.isNetworkError)) {
        showToast(err instanceof Error ? err.message : 'Failed to refresh group', 'error');
      }
    }
  }, [activeGroup, api, deviceTz, recoverFromRemovedGroup, refreshGroups, showToast]);

  const selectTab = useCallback(
    (tab: MainTab) => {
      const nextTab = coerceTabForRole(tab, isPureSpectatorRef.current);
      setActiveTab(nextTab);
      setShowGroupSettings(false);
      setShowGroupPrayerLog(false);
      if (nextTab === 'today') {
        void loadSchedule(selectedDate, true);
      } else if (nextTab === 'leaderboard') {
        if (activeGroup) {
          void loadLeaderboard(activeGroup.id, selectedLeaderboardDate, true);
          void refreshActiveGroup();
        } else if (groups.length > 0) {
          const nextId = resolveNextActiveGroupId(groups, getActiveGroupId());
          if (nextId) void openGroup(nextId, true);
        } else {
          void refreshGroups();
        }
      }
    },
    [
      activeGroup,
      groups,
      loadLeaderboard,
      loadSchedule,
      openGroup,
      refreshActiveGroup,
      refreshGroups,
      selectedDate,
      selectedLeaderboardDate,
    ]
  );

  const enablePersonalTracking = useCallback(() => {
    setPersonalTrackingOptIn(true);
    hasOptedIntoTrackingRef.current = true;
    setHasOptedIntoTracking(true);
    setShowGroupSettings(false);
    setShowGroupPrayerLog(false);
    setActiveTab('today');
    if (currentUserRef.current) {
      void loadSchedule(selectedDate, true);
    }
  }, [loadSchedule, selectedDate]);

  const openGroupSettings = useCallback(() => {
    if (!activeGroup) return;
    setShowGroupPrayerLog(false);
    setShowGroupSettings(true);
    void refreshActiveGroup();
  }, [activeGroup, refreshActiveGroup]);

  const closeGroupSettings = useCallback(() => {
    setShowGroupSettings(false);
  }, []);

  const openGroupPrayerLog = useCallback(() => {
    if (!activeGroup) return;
    setShowGroupSettings(false);
    setShowGroupPrayerLog(true);
    void refreshActiveGroup();
  }, [activeGroup, refreshActiveGroup]);

  const closeGroupPrayerLog = useCallback(() => {
    setShowGroupPrayerLog(false);
  }, []);

  const leaveGroup = useCallback(async (): Promise<boolean> => {
    if (!activeGroup) return false;
    const groupId = activeGroup.id;
    const groupName = activeGroup.name;
    setIsLoading(true);
    try {
      const res = await api.leaveGroup(groupId);
      setShowGroupSettings(false);
      setShowGroupPrayerLog(false);
      setLatestInvite(null);

      let updatedGroups: GroupSummaryDto[];
      try {
        updatedGroups = await api.listGroups();
        cacheSet('groups', updatedGroups);
        setGroups(updatedGroups);
      } catch {
        updatedGroups = groups.filter((g) => g.id !== groupId);
        setGroups(updatedGroups);
      }

      const nextGroupId = resolveNextActiveGroupId(updatedGroups, null, groupId);
      if (nextGroupId) {
        await openGroup(nextGroupId, true);
      } else {
        setActiveGroupId(null);
        setActiveGroup(null);
        setLeaderboard(null);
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
  }, [activeGroup, api, groups, openGroup, showToast]);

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
        void loadLeaderboard(groupId, selectedLeaderboardDate, true);
        return true;
      } catch (err) {
        setIsLoading(false);
        showToast(err instanceof Error ? err.message : 'Failed to remove member', 'error');
        return false;
      }
    },
    [activeGroup, api, loadLeaderboard, refreshGroups, selectedLeaderboardDate, showToast]
  );

  const updateMemberRole = useCallback(
    async (
      groupId: string,
      userId: string,
      role: AssignableGroupRole,
      displayName?: string
    ): Promise<boolean> => {
      const targetName =
        displayName ||
        (activeGroup?.id === groupId
          ? activeGroup.members.find((m) => m.user_id === userId)?.display_name
          : undefined) ||
        'Member';
      setIsLoading(true);
      try {
        const updated = await api.updateMemberRole(groupId, userId, role);
        cacheSet(`group:${updated.id}`, updated);
        if (activeGroup?.id === groupId) {
          setActiveGroup(updated);
        }
        setGroups((prev) => {
          const next = prev.map((g) =>
            g.id === updated.id
              ? {
                  ...g,
                  role: updated.my_role,
                  member_count: updated.members.filter((m) => m.role !== 'spectator').length,
                  spectator_count: updated.members.filter((m) => m.role === 'spectator').length,
                }
              : g
          );
          cacheSet('groups', next);
          return next;
        });
        setIsLoading(false);
        showToast(
          role === 'spectator'
            ? `${targetName} is now a Spectator`
            : `${targetName} is now a Participant`
        );
        void refreshGroups();
        void loadLeaderboard(groupId, selectedLeaderboardDate, true);
        return true;
      } catch (err) {
        setIsLoading(false);
        showToast(err instanceof Error ? err.message : 'Failed to update member role', 'error');
        return false;
      }
    },
    [activeGroup, api, loadLeaderboard, refreshGroups, selectedLeaderboardDate, showToast]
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

        const today = getTodayInTimezone(group.timezone || deviceTz);

        setGroups(list);
        setActiveGroup(group);
        setSelectedLeaderboardDate(today);
        setShowGroupSettings(false);
        setShowGroupPrayerLog(false);
        setActiveTab('leaderboard');
        setLatestInvite(null);
        setIsLoading(false);
        showToast(`Group "${group.name}" created`);

        void loadLeaderboard(group.id, today, true);
        return true;
      } catch (err) {
        setIsLoading(false);
        showToast(err instanceof Error ? err.message : 'Failed to create group', 'error');
        return false;
      }
    },
    [api, deviceTz, loadLeaderboard, showToast]
  );

  const changeDate = useCallback(
    (deltaDays: number) => {
      if (!currentUser) return;
      const next = shiftDate(selectedDate, deltaDays);
      setSelectedDate(next);
      void loadSchedule(next);
    },
    [currentUser, loadSchedule, selectedDate]
  );

  const setDate = useCallback(
    (date: string) => {
      if (!currentUser) return;
      setSelectedDate(date);
      void loadSchedule(date);
    },
    [currentUser, loadSchedule]
  );

  const refreshSchedule = useCallback(async () => {
    if (!currentUser) return;
    await loadSchedule(selectedDate);
  }, [currentUser, loadSchedule, selectedDate]);

  const submitPrayerLog = useCallback(
    async (prayer: PrayerName, prayedAtIso: string | null): Promise<boolean> => {
      if (!currentUser) return false;
      setIsLoading(true);
      try {
        const res = await api.logPrayer({
          prayer_date: selectedDate,
          prayer,
          prayed_at: prayedAtIso,
        });
        const savedLog = {
          id: res.id,
          user_id: res.user_id,
          prayer_date: res.prayer_date,
          prayer: res.prayer,
          prayed_at: res.prayed_at,
          logged_at: res.logged_at,
          window_start: res.window_start,
          window_end: res.window_end,
          is_late: res.is_late,
        };

        setSchedule((prev) => {
          if (!prev || prev.date !== selectedDate) return prev;
          const next: DailyScheduleResponse = {
            ...prev,
            prayers: prev.prayers.map((item) =>
              item.prayer === prayer ? { ...item, log: savedLog } : item
            ),
            day_completed: res.day_completed ?? prev.day_completed,
            day_preserved: res.day_preserved ?? prev.day_preserved,
            streak: res.streak !== undefined ? res.streak : prev.streak,
          };
          cacheSet(`schedule:${selectedDate}`, next);
          return next;
        });
        setIsOfflineData(false);
        setIsLoading(false);
        void dismissPrayerReminderNotification(selectedDate, prayer);

        const label = PRAYER_LABELS[prayer];
        const streakDays = res.streak?.active_streak ?? 0;
        if (res.day_just_completed) {
          showToast(
            streakDays > 0
              ? `All 5 prayers on time! ${streakDays}-day streak`
              : 'All 5 prayers on time!'
          );
        } else if (res.day_just_preserved) {
          showToast(
            streakDays > 0
              ? `${label} logged (late) · ${streakDays}-day streak held`
              : `${label} logged (late)`
          );
        } else {
          showToast(res.is_late ? `${label} logged (late)` : `${label} logged`);
        }

        void loadSchedule(selectedDate, true);
        if (activeGroup) {
          void loadLeaderboard(activeGroup.id, selectedLeaderboardDate, true);
        }
        return true;
      } catch (err) {
        setIsLoading(false);
        showToast(err instanceof Error ? err.message : 'Failed to log prayer', 'error');
        return false;
      }
    },
    [
      activeGroup,
      api,
      currentUser,
      loadLeaderboard,
      loadSchedule,
      selectedDate,
      selectedLeaderboardDate,
      showToast,
    ]
  );

  const logPrayerNow = useCallback(
    (prayer: PrayerName) => submitPrayerLog(prayer, null),
    [submitPrayerLog]
  );

  const logPrayerAtLocalTime = useCallback(
    (prayer: PrayerName, hour: number, minute: number, prayedDate?: string) => {
      if (!currentUser) return Promise.resolve(false);
      const effectiveTz = schedule?.timezone || myLocation?.timezone || deviceTz;
      const item = schedule?.prayers.find((p) => p.prayer === prayer);
      const dayEndIso = schedule?.prayers.find((p) => p.prayer === 'isha')?.window_end;
      const iso = buildPrayedAtIso({
        prayerDate: selectedDate,
        prayedDate,
        hour,
        minute,
        timezone: effectiveTz,
        windowStartIso: item?.window_start,
        windowEndIso: item?.window_end,
        dayEndIso,
      });
      return submitPrayerLog(prayer, iso);
    },
    [currentUser, deviceTz, myLocation?.timezone, schedule, selectedDate, submitPrayerLog]
  );

  const deletePrayerLog = useCallback(
    async (logId: string): Promise<boolean> => {
      if (!currentUser) return false;
      setIsLoading(true);
      try {
        const res = await api.deleteLog(logId);
        setSchedule((prev) => {
          if (!prev || prev.date !== selectedDate) return prev;
          const next: DailyScheduleResponse = {
            ...prev,
            prayers: prev.prayers.map((item) =>
              item.log?.id === logId ? { ...item, log: null } : item
            ),
            day_completed: res.day_completed ?? prev.day_completed,
            day_preserved: res.day_preserved ?? prev.day_preserved,
            streak: res.streak !== undefined ? res.streak : prev.streak,
          };
          cacheSet(`schedule:${selectedDate}`, next);
          return next;
        });
        setIsLoading(false);
        showToast('Log removed');

        void loadSchedule(selectedDate, true);
        if (activeGroup) {
          void loadLeaderboard(activeGroup.id, selectedLeaderboardDate, true);
        }
        return true;
      } catch (err) {
        setIsLoading(false);
        showToast(err instanceof Error ? err.message : 'Failed to remove log', 'error');
        return false;
      }
    },
    [
      activeGroup,
      api,
      currentUser,
      loadLeaderboard,
      loadSchedule,
      selectedDate,
      selectedLeaderboardDate,
      showToast,
    ]
  );

  const changeLeaderboardDay = useCallback(
    (deltaDays: number) => {
      if (!activeGroup) return;
      const today = getTodayInTimezone(activeGroup.timezone || deviceTz);
      const next = stepLeaderboardDay(selectedLeaderboardDate, deltaDays, today);
      if (next === selectedLeaderboardDate) return;
      setSelectedLeaderboardDate(next);
      void loadLeaderboard(activeGroup.id, next);
    },
    [activeGroup, deviceTz, loadLeaderboard, selectedLeaderboardDate]
  );

  const changeLeaderboardMonth = useCallback(
    (deltaMonths: number) => {
      if (!activeGroup) return;
      const today = getTodayInTimezone(activeGroup.timezone || deviceTz);
      const next = stepLeaderboardMonth(selectedLeaderboardDate, deltaMonths, today);
      if (next === selectedLeaderboardDate) return;
      setSelectedLeaderboardDate(next);
      void loadLeaderboard(activeGroup.id, next);
    },
    [activeGroup, deviceTz, loadLeaderboard, selectedLeaderboardDate]
  );

  const jumpLeaderboardToLatest = useCallback(() => {
    if (!activeGroup) return;
    const today = getTodayInTimezone(activeGroup.timezone || deviceTz);
    setSelectedLeaderboardDate(today);
    void loadLeaderboard(activeGroup.id, today);
  }, [activeGroup, deviceTz, loadLeaderboard]);

  const clampSelectedLeaderboardDate = useCallback(
    (date: string, timezone?: string | null): string => {
      const today = getTodayInTimezone(timezone || activeGroup?.timezone || deviceTz);
      return date > today ? today : date;
    },
    [activeGroup?.timezone, deviceTz]
  );

  const setLeaderboardDate = useCallback(
    (date: string) => {
      if (!activeGroup) return;
      const clamped = clampSelectedLeaderboardDate(date, activeGroup.timezone);
      setSelectedLeaderboardDate(clamped);
      void loadLeaderboard(activeGroup.id, clamped);
    },
    [activeGroup, clampSelectedLeaderboardDate, loadLeaderboard]
  );

  const changeMonth = changeLeaderboardMonth;

  const refreshLeaderboard = useCallback(async () => {
    if (!activeGroup) return;
    const clamped = clampSelectedLeaderboardDate(selectedLeaderboardDate, activeGroup.timezone);
    if (clamped !== selectedLeaderboardDate) {
      setSelectedLeaderboardDate(clamped);
    }
    await Promise.all([
      loadLeaderboard(activeGroup.id, clamped),
      refreshActiveGroup(),
    ]);
  }, [
    activeGroup,
    clampSelectedLeaderboardDate,
    loadLeaderboard,
    refreshActiveGroup,
    selectedLeaderboardDate,
  ]);

  const generateInvite = useCallback(
    async (opts?: CreateInviteRequest): Promise<InviteDto | null> => {
      if (!activeGroup) return null;
      setIsLoading(true);
      try {
        const invite = await api.createInvite(activeGroup.id, opts ?? {});
        setLatestInvite(invite);
        setIsLoading(false);
        const effectiveRole = invite.role ?? opts?.role ?? 'member';
        showToast(
          effectiveRole === 'spectator'
            ? `Spectator invite created: ${invite.code}`
            : `Invite created: ${invite.code}`
        );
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
      if (!currentUser) return false;
      setIsLoading(true);
      try {
        const res = await api.updateMyLocation(payload);
        const savedLoc = res.location ?? payload;
        setCurrentUser((prev) => {
          if (!prev) return prev;
          const next = { ...prev, location: savedLoc };
          cacheSet('me', next);
          return next;
        });
        setSchedule((prev) => (prev && !prev.location_configured ? null : prev));
        const today = getTodayInTimezone(savedLoc.timezone);
        setSelectedDate(today);
        await loadSchedule(today, true);
        setIsLoading(false);
        showToast(`Prayer location updated (${savedLoc.timezone})`);
        if (activeGroup) {
          void refreshActiveGroup();
        }
        return true;
      } catch (err) {
        setIsLoading(false);
        showToast(err instanceof Error ? err.message : 'Failed to save your location', 'error');
        return false;
      }
    },
    [activeGroup, api, currentUser, loadSchedule, refreshActiveGroup, showToast]
  );

  const saveGroupDetails = useCallback(
    async (payload: UpdateGroupRequest): Promise<boolean> => {
      if (!activeGroup) return false;
      setIsLoading(true);
      try {
        const updated = await api.updateGroup(activeGroup.id, payload);
        cacheSet(`group:${updated.id}`, updated);
        setActiveGroup(updated);
        const clamped = clampSelectedLeaderboardDate(selectedLeaderboardDate, updated.timezone);
        if (clamped !== selectedLeaderboardDate) {
          setSelectedLeaderboardDate(clamped);
        }
        setIsLoading(false);
        showToast('Group settings saved');
        void refreshGroups();
        void loadLeaderboard(updated.id, clamped, true);
        return true;
      } catch (err) {
        setIsLoading(false);
        showToast(err instanceof Error ? err.message : 'Failed to save group settings', 'error');
        return false;
      }
    },
    [
      activeGroup,
      api,
      clampSelectedLeaderboardDate,
      loadLeaderboard,
      refreshGroups,
      selectedLeaderboardDate,
      showToast,
    ]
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
        void loadLeaderboard(updated.id, selectedLeaderboardDate, true);
        return true;
      } catch (err) {
        setIsLoading(false);
        showToast(err instanceof Error ? err.message : 'Failed to save scoring rules', 'error');
        return false;
      }
    },
    [activeGroup, api, loadLeaderboard, selectedLeaderboardDate, showToast]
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

  const spectatorGroupKey = useMemo(
    () =>
      groups
        .filter((g) => g.role === 'spectator')
        .map((g) => g.id)
        .sort()
        .join(','),
    [groups]
  );
  const spectatorGroupKeyRef = useRef<string>(spectatorGroupKey);
  spectatorGroupKeyRef.current = spectatorGroupKey;

  const refreshSpectatorAlertSettings = useCallback(async () => {
    if (
      !currentUserRef.current ||
      (!spectatorGroupKeyRef.current && activeGroupRef.current?.my_role !== 'spectator')
    ) {
      setSpectatorAlertGroups([]);
      return;
    }
    try {
      const res = await api.getSpectatorAlertSettings();
      setSpectatorAlertGroups(res.groups);
    } catch {
      // Offline or transient error: preserve existing state
    }
  }, [api]);

  // Sync spectator alert groups whenever signed-in user's spectated groups change
  useEffect(() => {
    if (!currentUser || !spectatorGroupKey) {
      setSpectatorAlertGroups([]);
      return;
    }
    let cancelled = false;
    void api
      .getSpectatorAlertSettings()
      .then((res) => {
        if (!cancelled) {
          setSpectatorAlertGroups(res.groups);
        }
      })
      .catch(() => {
        // Offline or transient error
      });
    return () => {
      cancelled = true;
    };
  }, [api, currentUser, spectatorGroupKey]);

  // Sync reminder preferences & browser Web Push subscription status whenever signed in
  // (works for both participants and pure spectators with participant prayer alerts).
  useEffect(() => {
    if (!currentUser) return;
    let cancelled = false;

    async function syncReminders() {
      const perm = getBrowserNotificationPermission();
      if (!cancelled) setNotificationPermission(perm);

      let serverPersonalEnabled: boolean | null = null;
      if (!isPureSpectator) {
        try {
          const serverSettings = await api.getReminderSettings();
          if (cancelled) return;
          serverPersonalEnabled = serverSettings.enabled;
          const clamped = clampReminderMinutes(serverSettings.minutes_before_end);
          setReminderMinutesBeforeEnd(clamped);
          setCachedReminderMinutes(clamped);
          const nextBedtimeEnabled =
            typeof serverSettings.isha_bedtime_enabled === 'boolean'
              ? serverSettings.isha_bedtime_enabled
              : DEFAULT_ISHA_BEDTIME_ENABLED;
          const nextBedtime = normalizeBedtimeHHMM(serverSettings.isha_bedtime);
          setIshaBedtimeEnabled(nextBedtimeEnabled);
          setCachedIshaBedtimeEnabled(nextBedtimeEnabled);
          setIshaBedtime(nextBedtime);
          setCachedIshaBedtime(nextBedtime);
        } catch {
          // Offline or transient error: keep locally cached value
        }
      }

      const existingSub = await getCurrentPushSubscription();
      if (cancelled) return;

      if (existingSub && perm === 'granted') {
        setDevicePushSubscribed(true);
        const payload = serializePushSubscription(existingSub);
        if (payload) {
          // Keep subscription active on the server without forcing personal reminder_enabled = 1
          void api
            .upsertPushSubscription({
              ...payload,
              enable_personal_reminders: false,
            })
            .catch(() => {});
        }
        if (!isPureSpectator) {
          const personalActive =
            serverPersonalEnabled !== null ? serverPersonalEnabled : getDeviceRemindersEnabled();
          setRemindersEnabled(personalActive);
          setDeviceRemindersEnabled(personalActive);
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
  }, [api, currentUser, isPureSpectator]);

  // Listen for Service Worker token refresh, notification click & background log messages
  useEffect(() => {
    if (typeof navigator === 'undefined' || !('serviceWorker' in navigator)) return;
    const onMessage = (event: MessageEvent) => {
      const data = event.data as {
        type?: string;
        kind?: string | null;
        tab?: string | null;
        groupId?: string | null;
        prayerDate?: string | null;
        prayer?: string | null;
        action?: string | null;
        accessToken?: string | null;
        refreshToken?: string | null;
        expiresAtMs?: number | null;
      } | null;
      if (!data) return;

      if (data.type === 'SALAWAT_AUTH_TOKEN_REFRESHED') {
        if (getAuthToken() && typeof data.accessToken === 'string' && data.accessToken.trim()) {
          setAuthToken(data.accessToken.trim());
          if (typeof data.refreshToken === 'string' && data.refreshToken.trim()) {
            setAuthRefreshToken(data.refreshToken.trim());
          }
          if (typeof data.expiresAtMs === 'number' && Number.isFinite(data.expiresAtMs)) {
            setAuthExpiresAt(data.expiresAtMs);
          }
        }
        return;
      }

      if (data.type === 'SALAWAT_PRAYER_LOGGED') {
        if (currentUser) {
          if (!isPureSpectatorRef.current) {
            void loadSchedule(selectedDate, true);
          }
          if (activeGroup) {
            void loadLeaderboard(activeGroup.id, selectedLeaderboardDate, true);
          }
        }
        return;
      }

      if (data.type !== 'SALAWAT_NOTIFICATION_CLICK') return;
      if (data.kind === 'spectator_alert' || data.tab === 'leaderboard') {
        setActiveTab('leaderboard');
        setShowGroupSettings(false);
        setShowGroupPrayerLog(false);
        setShowAvatarStudio(false);
        const targetGroupId =
          typeof data.groupId === 'string' && data.groupId.trim() ? data.groupId.trim() : null;
        if (targetGroupId) {
          void openGroupRef.current(targetGroupId, true);
        } else if (activeGroup) {
          void loadLeaderboard(activeGroup.id, selectedLeaderboardDate, true);
        }
        return;
      }
      if (isPureSpectatorRef.current) {
        setActiveTab('leaderboard');
        setShowGroupSettings(false);
        setShowGroupPrayerLog(false);
        setShowAvatarStudio(false);
        return;
      }
      setActiveTab('today');
      setShowGroupSettings(false);
      setShowGroupPrayerLog(false);
      setShowAvatarStudio(false);

      const targetDate =
        data.prayerDate && /^\d{4}-\d{2}-\d{2}$/.test(data.prayerDate)
          ? data.prayerDate
          : null;
      const targetPrayer = parsePrayerNameParam(data.prayer);
      const action = data.action?.trim().toLowerCase() || null;

      const tz = myLocation?.timezone || schedule?.timezone || deviceTz;
      const resolvedDate = targetDate || getTodayInTimezone(tz);
      setSelectedDate(resolvedDate);
      if (currentUser) {
        void loadSchedule(resolvedDate, true);
      }

      if (targetPrayer && action === NOTIFICATION_ACTION_EARLIER_TIME) {
        setPendingTimePickerRequest({
          prayerDate: targetDate,
          prayer: targetPrayer,
        });
      } else if (
        currentUser &&
        targetPrayer &&
        targetDate &&
        action === NOTIFICATION_ACTION_PRAYED_NOW
      ) {
        void (async () => {
          try {
            const log = await api.logPrayer({
              prayer_date: targetDate,
              prayer: targetPrayer,
              prayed_at: null,
            });
            void dismissPrayerReminderNotification(targetDate, targetPrayer);
            void loadSchedule(targetDate, true);
            if (activeGroup) {
              void loadLeaderboard(activeGroup.id, selectedLeaderboardDate, true);
            }
            const label = PRAYER_LABELS[targetPrayer];
            showToast(log.is_late ? `${label} logged (late)` : `${label} logged`);
          } catch (err) {
            showToast(err instanceof Error ? err.message : 'Failed to log prayer', 'error');
          }
        })();
      }
    };
    navigator.serviceWorker.addEventListener('message', onMessage);
    return () => navigator.serviceWorker.removeEventListener('message', onMessage);
  }, [
    activeGroup,
    api,
    currentUser,
    deviceTz,
    loadLeaderboard,
    loadSchedule,
    myLocation?.timezone,
    schedule?.timezone,
    selectedDate,
    selectedLeaderboardDate,
    showToast,
  ]);

  const consumePendingTimePickerRequest = useCallback(() => {
    setPendingTimePickerRequest(null);
  }, []);

  // Foreground fallback reminder loop when browser notifications are enabled without Web Push
  useEffect(() => {
    if (
      !currentUser ||
      isPureSpectator ||
      !schedule ||
      !schedule.location_configured ||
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
        notifiedSet,
        resolvedTimeFormat === '24h',
        ishaBedtimeEnabled,
        ishaBedtime
      );
      for (const item of due) {
        markForegroundNotifiedKey(item.key);
        void showLocalBrowserNotification(item.title, item.body, item.tag, item.url, {
          prayerDate: item.prayerDate,
          prayer: item.prayer,
        });
      }
    };

    checkForegroundReminders();
    const intervalId = window.setInterval(checkForegroundReminders, 30_000);
    return () => window.clearInterval(intervalId);
  }, [
    currentUser,
    devicePushSubscribed,
    isPureSpectator,
    ishaBedtime,
    ishaBedtimeEnabled,
    notificationPermission,
    reminderMinutesBeforeEnd,
    remindersEnabled,
    resolvedTimeFormat,
    schedule,
  ]);

  const toggleReminders = useCallback(
    async (enable: boolean): Promise<boolean> => {
      setSavingReminders(true);
      try {
        if (!enable) {
          await api.updateReminderSettings({ enabled: false }).catch(() => {});
          setRemindersEnabled(false);
          setDeviceRemindersEnabled(false);
          const anySpectatorEnabled = spectatorAlertGroupsRef.current.some((g) => g.enabled);
          if (!anySpectatorEnabled) {
            const oldEndpoint = await unsubscribeBrowserPush();
            setDevicePushSubscribed(false);
            if (oldEndpoint) {
              await api.deletePushSubscription(oldEndpoint).catch(() => {});
            }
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
        const nextBedtimeEnabled =
          typeof saved.isha_bedtime_enabled === 'boolean'
            ? saved.isha_bedtime_enabled
            : DEFAULT_ISHA_BEDTIME_ENABLED;
        const nextBedtime = normalizeBedtimeHHMM(saved.isha_bedtime);
        setIshaBedtimeEnabled(nextBedtimeEnabled);
        setCachedIshaBedtimeEnabled(nextBedtimeEnabled);
        setIshaBedtime(nextBedtime);
        setCachedIshaBedtime(nextBedtime);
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
        const nextBedtimeEnabled =
          typeof updated.isha_bedtime_enabled === 'boolean'
            ? updated.isha_bedtime_enabled
            : DEFAULT_ISHA_BEDTIME_ENABLED;
        const nextBedtime = normalizeBedtimeHHMM(updated.isha_bedtime);
        setIshaBedtimeEnabled(nextBedtimeEnabled);
        setCachedIshaBedtimeEnabled(nextBedtimeEnabled);
        setIshaBedtime(nextBedtime);
        setCachedIshaBedtime(nextBedtime);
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

  const updateIshaBedtime = useCallback(
    async (opts: { enabled?: boolean; bedtime?: string }): Promise<boolean> => {
      const payload: UpdateReminderSettingsRequest = {};
      if (opts.enabled !== undefined) {
        payload.isha_bedtime_enabled = opts.enabled;
      }
      if (opts.bedtime !== undefined) {
        const trimmed = opts.bedtime.trim();
        if (!isValidBedtimeHHMM(trimmed)) {
          showToast('Please enter a valid bedtime (HH:MM).', 'error');
          return false;
        }
        payload.isha_bedtime = trimmed;
      }
      if (payload.isha_bedtime_enabled === undefined && payload.isha_bedtime === undefined) {
        return true;
      }

      setSavingReminders(true);
      try {
        const updated = await api.updateReminderSettings(payload);
        const nextEnabled =
          typeof updated.isha_bedtime_enabled === 'boolean'
            ? updated.isha_bedtime_enabled
            : DEFAULT_ISHA_BEDTIME_ENABLED;
        const nextBedtime = normalizeBedtimeHHMM(updated.isha_bedtime);
        setIshaBedtimeEnabled(nextEnabled);
        setCachedIshaBedtimeEnabled(nextEnabled);
        setIshaBedtime(nextBedtime);
        setCachedIshaBedtime(nextBedtime);

        const label = formatBedtimeLabel(nextBedtime, resolvedTimeFormat === '24h');
        if (opts.enabled === false) {
          showToast('Isha bedtime turned off — alerts will follow Fajr');
        } else if (opts.enabled === true && opts.bedtime === undefined) {
          showToast(`Isha bedtime enabled (${label})`);
        } else if (opts.bedtime !== undefined) {
          showToast(`Isha bedtime set to ${label}`);
        }
        return true;
      } catch (err) {
        showToast(
          err instanceof Error ? err.message : 'Failed to save Isha bedtime',
          'error'
        );
        return false;
      } finally {
        setSavingReminders(false);
      }
    },
    [api, resolvedTimeFormat, showToast]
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

  const updateSpectatorGroupAlert = useCallback(
    async (groupId: string, payload: UpdateSpectatorGroupAlertRequest): Promise<boolean> => {
      if (payload.minutes_before_end !== undefined) {
        const validationErr = validateReminderMinutes(payload.minutes_before_end);
        if (validationErr) {
          showToast(validationErr, 'error');
          return false;
        }
      }
      let requestPayload: UpdateSpectatorGroupAlertRequest = payload;
      if (payload.isha_bedtime !== undefined) {
        const trimmedBedtime = payload.isha_bedtime.trim();
        if (!isValidBedtimeHHMM(trimmedBedtime)) {
          showToast('Please enter a valid bedtime (HH:MM).', 'error');
          return false;
        }
        requestPayload = { ...payload, isha_bedtime: trimmedBedtime };
      }

      setSavingSpectatorAlerts(true);
      try {
        let subscribedPush = devicePushSubscribed;

        if (requestPayload.enabled === true) {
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
            showToast(
              perm === 'denied'
                ? 'Notifications are blocked. Enable them in your browser or device settings.'
                : 'Notification permission was not granted.',
              'error'
            );
            return false;
          }

          const vapidKey = serverConfig?.vapid_public_key?.trim() || null;
          if (caps.pushSupported && vapidKey) {
            try {
              const subPayload = await subscribeBrowserPush(vapidKey);
              if (subPayload) {
                await api.upsertPushSubscription({
                  ...subPayload,
                  enable_personal_reminders: false,
                });
                subscribedPush = true;
                setDevicePushSubscribed(true);
              }
            } catch (err) {
              showToast(
                err instanceof Error
                  ? `Push setup failed (${err.message}).`
                  : 'Push setup failed for this device.',
                'error'
              );
            }
          }
        }

        const updated = await api.updateSpectatorGroupAlert(groupId, requestPayload);
        const nextGroups = spectatorAlertGroupsRef.current.some(
          (g) => g.group_id === updated.group_id
        )
          ? spectatorAlertGroupsRef.current.map((g) =>
              g.group_id === updated.group_id ? updated : g
            )
          : [...spectatorAlertGroupsRef.current, updated];
        spectatorAlertGroupsRef.current = nextGroups;
        setSpectatorAlertGroups(nextGroups);

        if (requestPayload.enabled === false) {
          const anyStillEnabled = nextGroups.some((g) => g.enabled);
          if (!anyStillEnabled && !remindersEnabledRef.current) {
            const oldEndpoint = await unsubscribeBrowserPush();
            setDevicePushSubscribed(false);
            if (oldEndpoint) {
              await api.deletePushSubscription(oldEndpoint).catch(() => {});
            }
          }
          showToast(`Participant alerts turned off for ${updated.group_name}`);
        } else if (requestPayload.enabled === true) {
          showToast(
            subscribedPush
              ? `Participant alerts enabled for ${updated.group_name} (${updated.minutes_before_end} min before end)`
              : `Participant alerts saved for ${updated.group_name}`
          );
        } else if (requestPayload.minutes_before_end !== undefined) {
          showToast(
            `${updated.group_name} alerts set to ${updated.minutes_before_end} min before prayer ends`
          );
        } else if (requestPayload.isha_bedtime_enabled === false) {
          showToast(`Isha bedtime turned off for ${updated.group_name}`);
        } else if (
          requestPayload.isha_bedtime_enabled === true &&
          requestPayload.isha_bedtime === undefined
        ) {
          const label = formatBedtimeLabel(
            normalizeBedtimeHHMM(updated.isha_bedtime),
            resolvedTimeFormat === '24h'
          );
          showToast(`Isha bedtime enabled for ${updated.group_name} (${label})`);
        } else if (requestPayload.isha_bedtime !== undefined) {
          const label = formatBedtimeLabel(
            normalizeBedtimeHHMM(updated.isha_bedtime),
            resolvedTimeFormat === '24h'
          );
          showToast(`${updated.group_name} Isha bedtime set to ${label}`);
        } else if (requestPayload.muted_participant_ids !== undefined) {
          const watchedCount = updated.participants.filter((p) => p.watched).length;
          showToast(
            watchedCount === updated.participants.length
              ? `Watching all participants in ${updated.group_name}`
              : `Watching ${watchedCount} of ${updated.participants.length} in ${updated.group_name}`
          );
        }

        return true;
      } catch (err) {
        showToast(
          err instanceof Error ? err.message : 'Failed to update participant prayer alerts',
          'error'
        );
        return false;
      } finally {
        setSavingSpectatorAlerts(false);
      }
    },
    [
      api,
      devicePushSubscribed,
      platform,
      resolvedTimeFormat,
      serverConfig?.vapid_public_key,
      showToast,
    ]
  );

  const sendTestSpectatorAlert = useCallback(
    async (groupId?: string | null): Promise<boolean> => {
      setSendingTestSpectatorAlert(true);
      try {
        const targetGroup =
          spectatorAlertGroupsRef.current.find((g) => g.group_id === groupId) ??
          spectatorAlertGroupsRef.current.find((g) => g.enabled) ??
          spectatorAlertGroupsRef.current[0] ??
          null;

        if (devicePushSubscribed) {
          const currentSub = await getCurrentPushSubscription();
          const res = await api.sendTestSpectatorAlert({
            groupId: targetGroup?.group_id ?? groupId ?? null,
            endpoint: currentSub?.endpoint ?? null,
          });
          if (res.sent > 0) {
            showToast('Test participant alert sent');
            return true;
          }
          if (res.removed > 0) {
            setDevicePushSubscribed(false);
            showToast(
              'Push subscription expired — tap Enable Push on This Device to reconnect.',
              'error'
            );
            return false;
          }
          showToast('Could not deliver test push notification.', 'error');
          return false;
        }

        const fallbackGroupId = targetGroup?.group_id ?? groupId ?? '';
        const groupName =
          targetGroup?.group_name ??
          (activeGroupRef.current?.id === fallbackGroupId ? activeGroupRef.current.name : null) ??
          'Your group';
        const leadMins = targetGroup?.minutes_before_end ?? 15;
        const shown = await showLocalBrowserNotification(
          'Participant Prayer Alerts Active',
          `${groupName} · You'll be alerted ${leadMins} min before unlogged prayers end.`,
          `salawat-spectator-test-${fallbackGroupId || 'default'}`,
          buildSpectatorAlertUrl(fallbackGroupId),
          undefined,
          { kind: 'spectator_alert', groupId: fallbackGroupId || null }
        );
        if (shown) {
          showToast('Test alert shown');
          return true;
        }
        showToast('Enable notifications first to send a test alert.', 'error');
        return false;
      } catch (err) {
        showToast(err instanceof Error ? err.message : 'Failed to send test alert', 'error');
        return false;
      } finally {
        setSendingTestSpectatorAlert(false);
      }
    },
    [api, devicePushSubscribed, showToast]
  );

  // Auto-refresh active screen when coming back online
  useEffect(() => {
    if (!isOnline || !currentUser || !isOfflineData) return;
    if (effectiveActiveTab === 'today' && !isPureSpectator) {
      void loadSchedule(selectedDate, true);
    } else if (effectiveActiveTab === 'leaderboard' && activeGroup) {
      void loadLeaderboard(activeGroup.id, selectedLeaderboardDate, true);
      void refreshActiveGroup();
    }
  }, [
    activeGroup,
    currentUser,
    effectiveActiveTab,
    isOfflineData,
    isOnline,
    isPureSpectator,
    loadLeaderboard,
    loadSchedule,
    refreshActiveGroup,
    selectedDate,
    selectedLeaderboardDate,
  ]);

  const value = useMemo<AppContextValue>(
    () => ({
      api,
      authManager,
      apiBaseUrl,
      platform,
      pwaStatus,
      isBootstrapping,
      isLoading,
      isOnline,
      isOfflineData,
      serverConfig,
      currentUser,
      myLocation,
      groups,
      activeGroup,
      isPureSpectator,
      selectedDate,
      schedule,
      selectedLeaderboardDate,
      selectedMonth,
      leaderboard,
      latestInvite,
      pendingInviteCode,
      activeTab: effectiveActiveTab,
      showGroupSettings,
      showGroupPrayerLog,
      showAvatarStudio,
      savingAvatar,
      themeMode,
      resolvedTheme,
      timeFormatMode,
      resolvedTimeFormat,
      toast,
      swNeedRefresh,
      handoffSession,
      installGuideOpen,
      routeJoinCode,
      isAuthCallbackRoute,
      pendingTimePickerRequest,
      remindersEnabled,
      reminderMinutesBeforeEnd,
      ishaBedtimeEnabled,
      ishaBedtime,
      devicePushSubscribed,
      notificationPermission,
      savingReminders,
      sendingTestReminder,
      spectatorAlertGroups,
      savingSpectatorAlerts,
      sendingTestSpectatorAlert,
      showToast,
      dismissToast,
      setThemeMode,
      setTimeFormatMode,
      selectTab,
      enablePersonalTracking,
      openGroupSettings,
      closeGroupSettings,
      openGroupPrayerLog,
      closeGroupPrayerLog,
      openAvatarStudio: () => {
        if (currentUser) setShowAvatarStudio(true);
      },
      closeAvatarStudio: () => {
        if (!savingAvatar) setShowAvatarStudio(false);
      },
      openInstallGuide: () => setInstallGuideOpen(true),
      closeInstallGuide: () => setInstallGuideOpen(false),
      triggerInstallApp,
      applySwUpdate: applyServiceWorkerUpdate,
      dismissSwUpdate: dismissServiceWorkerUpdate,
      dismissJoinRoute,
      clearAuthCallbackRoute,
      setPendingInviteCode,
      refreshConfig,
      startOidcSignIn,
      signInWithGoogleIdToken,
      signInDev,
      prepareStandaloneHandoff,
      activateStandaloneHandoff,
      startStandaloneHandoff,
      cancelStandaloneHandoff,
      startStandaloneGoogleHandoff: startStandaloneHandoff,
      cancelStandaloneGoogleHandoff: cancelStandaloneHandoff,
      completeSessionFromTokens,
      completeSessionFromToken,
      signOut,
      refreshGroups,
      openGroup,
      leaveGroup,
      kickMember,
      updateMemberRole,
      refreshActiveGroup,
      createGroup,
      joinInviteInput,
      changeDate,
      setDate,
      refreshSchedule,
      logPrayerNow,
      logPrayerAtLocalTime,
      deletePrayerLog,
      changeLeaderboardDay,
      changeLeaderboardMonth,
      jumpLeaderboardToLatest,
      setLeaderboardDate,
      changeMonth,
      refreshLeaderboard,
      generateInvite,
      saveMyLocation,
      saveGroupDetails,
      saveScoringConfig,
      saveAvatar,
      saveDisplayName,
      toggleReminders,
      updateReminderMinutes,
      updateIshaBedtime,
      sendTestReminder,
      refreshSpectatorAlertSettings,
      updateSpectatorGroupAlert,
      sendTestSpectatorAlert,
      consumePendingTimePickerRequest,
    }),
    [
      activeGroup,
      activateStandaloneHandoff,
      api,
      apiBaseUrl,
      authManager,
      cancelStandaloneHandoff,
      changeDate,
      changeLeaderboardDay,
      changeLeaderboardMonth,
      changeMonth,
      clearAuthCallbackRoute,
      closeGroupPrayerLog,
      closeGroupSettings,
      completeSessionFromToken,
      completeSessionFromTokens,
      consumePendingTimePickerRequest,
      createGroup,
      currentUser,
      deletePrayerLog,
      devicePushSubscribed,
      dismissJoinRoute,
      dismissToast,
      effectiveActiveTab,
      enablePersonalTracking,
      generateInvite,
      groups,
      handoffSession,
      installGuideOpen,
      isAuthCallbackRoute,
      isBootstrapping,
      isLoading,
      isOfflineData,
      isOnline,
      isPureSpectator,
      ishaBedtime,
      ishaBedtimeEnabled,
      joinInviteInput,
      jumpLeaderboardToLatest,
      kickMember,
      latestInvite,
      leaderboard,
      leaveGroup,
      logPrayerAtLocalTime,
      logPrayerNow,
      myLocation,
      notificationPermission,
      openGroup,
      openGroupPrayerLog,
      openGroupSettings,
      pendingInviteCode,
      pendingTimePickerRequest,
      platform,
      pwaStatus,
      prepareStandaloneHandoff,
      refreshActiveGroup,
      refreshConfig,
      refreshGroups,
      refreshLeaderboard,
      refreshSchedule,
      refreshSpectatorAlertSettings,
      reminderMinutesBeforeEnd,
      remindersEnabled,
      resolvedTheme,
      resolvedTimeFormat,
      routeJoinCode,
      saveAvatar,
      saveDisplayName,
      saveGroupDetails,
      saveMyLocation,
      saveScoringConfig,
      savingAvatar,
      savingReminders,
      savingSpectatorAlerts,
      schedule,
      selectTab,
      selectedDate,
      selectedLeaderboardDate,
      selectedMonth,
      sendTestReminder,
      sendTestSpectatorAlert,
      sendingTestReminder,
      sendingTestSpectatorAlert,
      serverConfig,
      setDate,
      setLeaderboardDate,
      setPendingInviteCode,
      setThemeMode,
      setTimeFormatMode,
      showAvatarStudio,
      showGroupPrayerLog,
      showGroupSettings,
      showToast,
      signInDev,
      signInWithGoogleIdToken,
      signOut,
      spectatorAlertGroups,
      startOidcSignIn,
      startStandaloneHandoff,
      swNeedRefresh,
      themeMode,
      timeFormatMode,
      toast,
      toggleReminders,
      triggerInstallApp,
      updateIshaBedtime,
      updateMemberRole,
      updateReminderMinutes,
      updateSpectatorGroupAlert,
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
