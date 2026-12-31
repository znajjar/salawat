import { CacheableResponsePlugin } from 'workbox-cacheable-response';
import { clientsClaim } from 'workbox-core';
import { ExpirationPlugin } from 'workbox-expiration';
import { cleanupOutdatedCaches, createHandlerBoundToURL, precacheAndRoute } from 'workbox-precaching';
import { NavigationRoute, registerRoute } from 'workbox-routing';
import { CacheFirst } from 'workbox-strategies';
import { parseJwtExpiryMs, parseJwtSubject } from './lib/auth/pkce';
import { mintCookieSsoToken, refreshOidcTokens } from './lib/auth/refresh';
import type { AuthSessionTokens } from './lib/auth/types';
import {
  formatTimeInTimezone,
  getSystemPrefers24Hour,
  resolveTimeFormat,
} from './lib/prayerTime';
import {
  formatBedtimeLabel,
  formatPersonalIshaBedtimeCopy,
  formatSpectatorIshaBedtimeBody,
  isValidBedtimeHHMM,
} from './lib/reminders';
import {
  loadSwAuthContext,
  loadSwTimeFormatMode,
  saveSwAuthContext,
  type SwAuthContext,
} from './lib/swAuthBridge';

interface SwExtendableEvent extends Event {
  waitUntil(promise: Promise<unknown>): void;
}

interface SwPushMessageData {
  json(): unknown;
  text(): string;
}

interface SwPushEvent extends SwExtendableEvent {
  data: SwPushMessageData | null;
}

interface SwNotificationAction {
  action: string;
  title: string;
  icon?: string;
}

interface SwNotificationOptions extends NotificationOptions {
  renotify?: boolean;
  actions?: SwNotificationAction[];
}

interface SwNotificationEvent extends SwExtendableEvent {
  action?: string;
  notification: Notification & { data?: Record<string, unknown> };
}

interface SwWindowClient {
  url: string;
  focus(): Promise<SwWindowClient>;
  postMessage(message: unknown): void;
  navigate?(url: string): Promise<SwWindowClient | null>;
}

interface SwClients {
  matchAll(options?: { type?: string; includeUncontrolled?: boolean }): Promise<SwWindowClient[]>;
  openWindow(url: string): Promise<SwWindowClient | null>;
}

interface SwGlobalScope {
  __WB_MANIFEST: Array<{ url: string; revision: string | null } | string>;
  location: Location;
  registration: ServiceWorkerRegistration & {
    showNotification(title: string, options?: SwNotificationOptions): Promise<void>;
    getNotifications?(filter?: { tag?: string }): Promise<Notification[]>;
  };
  clients: SwClients;
  skipWaiting(): Promise<void>;
  addEventListener(type: 'install', listener: (event: SwExtendableEvent) => void): void;
  addEventListener(type: 'message', listener: (event: MessageEvent) => void): void;
  addEventListener(type: 'push', listener: (event: SwPushEvent) => void): void;
  addEventListener(type: 'notificationclick', listener: (event: SwNotificationEvent) => void): void;
}

declare const self: SwGlobalScope;

const ACTION_PRAYED_NOW = 'prayed_now';
const ACTION_EARLIER_TIME = 'earlier_time';

const PRAYER_LABELS: Record<string, string> = {
  fajr: 'Fajr',
  dhuhr: 'Dhuhr',
  asr: 'Asr',
  maghrib: 'Maghrib',
  isha: 'Isha',
};

// --- Workbox App-Shell Precaching & Runtime Caching ---

cleanupOutdatedCaches();
clientsClaim();
precacheAndRoute(self.__WB_MANIFEST);

// Activate updated Service Workers immediately so browsers/PWAs never stay
// stuck on stale pre-migration bundles (including on <SignInScreen>).
self.addEventListener('install', (event) => {
  event.waitUntil(self.skipWaiting());
});

// SPA navigation fallback, never intercepting /api/* or runtime /config.js
registerRoute(
  new NavigationRoute(createHandlerBoundToURL('/index.html'), {
    denylist: [/^\/api\//, /^\/config\.js$/],
  })
);

registerRoute(
  /^https:\/\/api\.dicebear\.com\/.*/i,
  new CacheFirst({
    cacheName: 'dicebear-avatars-v1',
    plugins: [
      new ExpirationPlugin({
        maxEntries: 250,
        maxAgeSeconds: 60 * 60 * 24 * 30,
      }),
      new CacheableResponsePlugin({
        statuses: [0, 200],
      }),
    ],
  })
);

registerRoute(
  /^https:\/\/lh3\.googleusercontent\.com\/.*/i,
  new CacheFirst({
    cacheName: 'google-avatars-v1',
    plugins: [
      new ExpirationPlugin({
        maxEntries: 100,
        maxAgeSeconds: 60 * 60 * 24 * 14,
      }),
      new CacheableResponsePlugin({
        statuses: [0, 200],
      }),
    ],
  })
);

// Backward-compatible listener for older clients that still send SKIP_WAITING
self.addEventListener('message', (event) => {
  if (event.data && typeof event.data === 'object' && event.data.type === 'SKIP_WAITING') {
    void self.skipWaiting();
  }
});

// --- Web Push Prayer-End Reminder Notifications ---

interface PushPayload {
  title?: string;
  body?: string;
  tag?: string;
  url?: string;
  kind?: string;
  prayer?: string;
  prayer_date?: string;
  window_end?: string;
  timezone?: string;
  group_id?: string;
  group_name?: string;
  participants?: string[];
  remaining_minutes?: number;
  isha_bedtime?: string;
}

const KIND_SPECTATOR_ALERT = 'spectator_alert';

function getViewerTimezone(fallbackTz?: string | null): string {
  try {
    const resolved = Intl.DateTimeFormat().resolvedOptions().timeZone;
    if (resolved && resolved.trim()) return resolved;
  } catch {
    // Fall back to payload timezone
  }
  return fallbackTz?.trim() || 'UTC';
}

function buildSpectatorTargetUrl(fallbackUrl: string, groupId: string | null): string {
  const url = new URL(fallbackUrl || '/?tab=leaderboard', self.location.origin);
  url.searchParams.set('tab', 'leaderboard');
  if (groupId) {
    url.searchParams.set('group', groupId);
  }
  return `${url.pathname}${url.search}`;
}

function buildActionTargetUrl(params: {
  fallbackUrl: string;
  prayerDate: string | null;
  prayer: string | null;
  action: string | null;
}): string {
  const url = new URL(params.fallbackUrl || '/?tab=today', self.location.origin);
  url.searchParams.set('tab', 'today');
  url.searchParams.delete('group');
  if (params.prayerDate) url.searchParams.set('date', params.prayerDate);
  if (params.prayer) url.searchParams.set('prayer', params.prayer);
  if (params.action) url.searchParams.set('action', params.action);
  return `${url.pathname}${url.search}`;
}

async function focusOrOpenApp(params: {
  rawUrl: string;
  kind?: string | null;
  tab?: 'today' | 'leaderboard' | 'settings' | null;
  groupId?: string | null;
  prayerDate: string | null;
  prayer: string | null;
  action: string | null;
}): Promise<void> {
  const targetUrl = new URL(params.rawUrl, self.location.origin).toString();
  const clientList = await self.clients.matchAll({
    type: 'window',
    includeUncontrolled: true,
  });

  for (const client of clientList) {
    try {
      const clientOrigin = new URL(client.url).origin;
      if (clientOrigin === self.location.origin) {
        client.postMessage({
          type: 'SALAWAT_NOTIFICATION_CLICK',
          url: params.rawUrl,
          kind: params.kind ?? null,
          tab: params.tab ?? null,
          groupId: params.groupId ?? null,
          prayerDate: params.prayerDate,
          prayer: params.prayer,
          action: params.action,
        });
        await client.focus();
        return;
      }
    } catch {
      // Ignore malformed client URLs
    }
  }
  await self.clients.openWindow(targetUrl);
}

const SW_PROACTIVE_REFRESH_WINDOW_MS = 60_000;

function canRefreshSwAuthToken(ctx: SwAuthContext): boolean {
  if (ctx.refreshToken && ctx.refreshUrl) {
    return true;
  }
  return Boolean(ctx.ssoBound && ctx.sessionTokenUrl && ctx.clientId);
}

async function refreshSwAuthToken(ctx: SwAuthContext): Promise<SwAuthContext | null> {
  try {
    let refreshed: AuthSessionTokens;
    if (ctx.refreshToken && ctx.refreshUrl) {
      refreshed = await refreshOidcTokens({
        refreshUrl: ctx.refreshUrl,
        refreshFormat: ctx.refreshFormat ?? 'json',
        clientId: ctx.clientId ?? null,
        refreshToken: ctx.refreshToken,
      });
    } else if (ctx.ssoBound && ctx.sessionTokenUrl && ctx.clientId) {
      refreshed = await mintCookieSsoToken({
        sessionTokenUrl: ctx.sessionTokenUrl,
        clientId: ctx.clientId,
      });
      const prevSub = parseJwtSubject(ctx.authToken);
      const nextSub = parseJwtSubject(refreshed.accessToken);
      if (prevSub && nextSub && nextSub !== prevSub) {
        // Cross-account IdP switch detected: do not persist or broadcast the new user's token
        // or replay the previous user's background prayer action on the wrong account.
        return null;
      }
    } else {
      return null;
    }

    const updated: SwAuthContext = {
      ...ctx,
      authToken: refreshed.accessToken,
      refreshToken: refreshed.refreshToken ?? ctx.refreshToken ?? null,
      expiresAtMs: refreshed.expiresAtMs ?? parseJwtExpiryMs(refreshed.accessToken),
    };

    await saveSwAuthContext(updated.apiBaseUrl, updated.authToken, updated);

    const clients = await self.clients.matchAll({
      type: 'window',
      includeUncontrolled: true,
    });
    for (const client of clients) {
      try {
        if (new URL(client.url).origin === self.location.origin) {
          client.postMessage({
            type: 'SALAWAT_AUTH_TOKEN_REFRESHED',
            accessToken: updated.authToken,
            refreshToken: updated.refreshToken ?? null,
            expiresAtMs: updated.expiresAtMs ?? null,
          });
        }
      } catch {
        // Ignore malformed client URLs
      }
    }

    return updated;
  } catch {
    return null;
  }
}

async function handlePrayedNowInBackground(params: {
  prayerDate: string;
  prayer: string;
  fallbackUrl: string;
}): Promise<void> {
  const auth = await loadSwAuthContext();
  if (!auth || !auth.authToken) {
    const fallbackActionUrl = buildActionTargetUrl({
      fallbackUrl: params.fallbackUrl,
      prayerDate: params.prayerDate,
      prayer: params.prayer,
      action: ACTION_PRAYED_NOW,
    });
    await focusOrOpenApp({
      rawUrl: fallbackActionUrl,
      prayerDate: params.prayerDate,
      prayer: params.prayer,
      action: ACTION_PRAYED_NOW,
    });
    return;
  }

  try {
    let activeAuth = auth;
    let didRefresh = false;

    const expiresAtMs = activeAuth.expiresAtMs ?? parseJwtExpiryMs(activeAuth.authToken);
    if (
      canRefreshSwAuthToken(activeAuth) &&
      expiresAtMs !== null &&
      Date.now() + SW_PROACTIVE_REFRESH_WINDOW_MS >= expiresAtMs
    ) {
      const refreshed = await refreshSwAuthToken(activeAuth);
      if (refreshed) {
        activeAuth = refreshed;
        didRefresh = true;
      }
    }

    const endpoint = `${activeAuth.apiBaseUrl}/api/me/logs`;
    const postPrayerLog = (token: string) =>
      fetch(endpoint, {
        method: 'POST',
        headers: {
          Authorization: `Bearer ${token}`,
          'Content-Type': 'application/json',
          Accept: 'application/json',
        },
        body: JSON.stringify({
          prayer_date: params.prayerDate,
          prayer: params.prayer,
          prayed_at: null,
        }),
      });

    let resp = await postPrayerLog(activeAuth.authToken);

    if (resp.status === 401 && !didRefresh && canRefreshSwAuthToken(activeAuth)) {
      const refreshed = await refreshSwAuthToken(activeAuth);
      if (refreshed) {
        activeAuth = refreshed;
        resp = await postPrayerLog(activeAuth.authToken);
      }
    }

    if (!resp.ok) {
      throw new Error(`HTTP ${resp.status}`);
    }

    const logged = (await resp.json()) as { is_late?: boolean };
    if (typeof self.registration.getNotifications === 'function') {
      try {
        const reminderTag = `salawat-reminder-${params.prayerDate}-${params.prayer}`;
        const active = await self.registration.getNotifications({ tag: reminderTag });
        for (const notification of active) {
          notification.close();
        }
      } catch {
        // Best-effort cleanup
      }
    }
    const prayerLabel = PRAYER_LABELS[params.prayer.toLowerCase()] || 'Prayer';
    const title = logged.is_late ? `${prayerLabel} logged (late)` : `${prayerLabel} logged`;

    const clients = await self.clients.matchAll({
      type: 'window',
      includeUncontrolled: true,
    });
    for (const client of clients) {
      try {
        if (new URL(client.url).origin === self.location.origin) {
          client.postMessage({
            type: 'SALAWAT_PRAYER_LOGGED',
            prayerDate: params.prayerDate,
            prayer: params.prayer,
          });
        }
      } catch {
        // Ignore
      }
    }

    const viewUrl = buildActionTargetUrl({
      fallbackUrl: params.fallbackUrl,
      prayerDate: params.prayerDate,
      prayer: null,
      action: null,
    });
    await self.registration.showNotification(title, {
      body: "Recorded just now. Tap to view Today's Prayers.",
      icon: '/icons/icon-192.png',
      badge: '/icons/icon-192.png',
      tag: `salawat-logged-${params.prayerDate}-${params.prayer}`,
      silent: true,
      data: {
        url: viewUrl,
        prayerDate: params.prayerDate,
      },
    });
  } catch {
    const fallbackActionUrl = buildActionTargetUrl({
      fallbackUrl: params.fallbackUrl,
      prayerDate: params.prayerDate,
      prayer: params.prayer,
      action: ACTION_PRAYED_NOW,
    });
    await focusOrOpenApp({
      rawUrl: fallbackActionUrl,
      prayerDate: params.prayerDate,
      prayer: params.prayer,
      action: ACTION_PRAYED_NOW,
    });
  }
}

self.addEventListener('push', (event) => {
  let payload: PushPayload = {};
  if (event.data) {
    try {
      const parsed = event.data.json();
      if (parsed && typeof parsed === 'object') {
        payload = parsed as PushPayload;
      }
    } catch {
      try {
        payload = { body: event.data.text() };
      } catch {
        payload = {};
      }
    }
  }

  const isSpectatorAlert = payload.kind === KIND_SPECTATOR_ALERT;
  const fallbackTitle =
    payload.title?.trim() ||
    (isSpectatorAlert ? 'Participant Prayer Alert' : 'Salawat Prayer Reminder');
  const fallbackBody =
    payload.body?.trim() ||
    (isSpectatorAlert
      ? 'A watched participant has an unlogged prayer ending soon.'
      : 'A prayer window is about to end. Open Salawat to pray and log.');
  const tag =
    payload.tag?.trim() ||
    (isSpectatorAlert ? 'salawat-spectator-alert' : 'salawat-prayer-reminder');
  const groupId = payload.group_id?.trim() || null;
  const url =
    payload.url?.trim() ||
    (isSpectatorAlert
      ? buildSpectatorTargetUrl('/?tab=leaderboard', groupId)
      : '/?tab=today');
  const hasPersonalPrayerActions = !isSpectatorAlert && Boolean(payload.prayer && payload.prayer_date);
  const rawBedtime = payload.isha_bedtime?.trim() || null;
  const hasValidBedtime = Boolean(rawBedtime && isValidBedtimeHHMM(rawBedtime));

  event.waitUntil(
    (async () => {
      let title = fallbackTitle;
      let body = fallbackBody;
      if (isSpectatorAlert && payload.window_end && (hasValidBedtime || payload.prayer)) {
        try {
          const mode = await loadSwTimeFormatMode();
          const use24Hour = resolveTimeFormat(mode, getSystemPrefers24Hour()) === '24h';
          const viewerTz = getViewerTimezone(payload.timezone);
          if (hasValidBedtime && rawBedtime) {
            const bedtimeBody = formatSpectatorIshaBedtimeBody({
              bedtimeHHMM: rawBedtime,
              windowEndIso: payload.window_end,
              timezone: viewerTz,
              use24Hour,
              groupName: payload.group_name,
            });
            if (bedtimeBody) {
              body = bedtimeBody;
            }
          } else if (payload.prayer) {
            const prayerLabel = PRAYER_LABELS[payload.prayer.toLowerCase()] || 'Prayer';
            const endFormatted = formatTimeInTimezone(payload.window_end, viewerTz, use24Hour);
            if (endFormatted && endFormatted !== payload.window_end) {
              const endMs = Date.parse(payload.window_end);
              const liveMins = Number.isNaN(endMs)
                ? null
                : Math.max(1, Math.ceil((endMs - Date.now()) / 60_000));
              const mins =
                typeof payload.remaining_minutes === 'number' && payload.remaining_minutes > 0
                  ? payload.remaining_minutes
                  : liveMins ?? 1;
              const prefix = payload.group_name?.trim() ? `${payload.group_name.trim()} · ` : '';
              body = `${prefix}${prayerLabel} ends in ${mins} min (at ${endFormatted}).`;
            }
          }
        } catch {
          // Keep server-rendered fallback body
        }
      } else if (!isSpectatorAlert && hasValidBedtime && rawBedtime) {
        try {
          const mode = await loadSwTimeFormatMode();
          const use24Hour = resolveTimeFormat(mode, getSystemPrefers24Hour()) === '24h';
          const bedtimeFormatted = formatBedtimeLabel(rawBedtime, use24Hour);
          title = `Isha before bedtime (${bedtimeFormatted})`;
          if (payload.window_end && payload.timezone) {
            const bedtimeCopy = formatPersonalIshaBedtimeCopy({
              bedtimeHHMM: rawBedtime,
              windowEndIso: payload.window_end,
              timezone: payload.timezone,
              use24Hour,
            });
            if (bedtimeCopy) {
              title = bedtimeCopy.title;
              body = bedtimeCopy.body;
            }
          }
        } catch {
          // Keep server-rendered fallback title & body
        }
      } else if (!isSpectatorAlert && payload.prayer && payload.window_end && payload.timezone) {
        try {
          const mode = await loadSwTimeFormatMode();
          const use24Hour = resolveTimeFormat(mode, getSystemPrefers24Hour()) === '24h';
          const prayerLabel = PRAYER_LABELS[payload.prayer.toLowerCase()] || 'Prayer';
          const endFormatted = formatTimeInTimezone(
            payload.window_end,
            payload.timezone,
            use24Hour
          );
          if (endFormatted && endFormatted !== payload.window_end) {
            body = `${prayerLabel} window ends at ${endFormatted}. Pray and log it before time runs out.`;
          }
        } catch {
          // Keep server-rendered fallback body
        }
      }

      const options: SwNotificationOptions = {
        body,
        icon: '/icons/icon-192.png',
        badge: '/icons/icon-192.png',
        tag,
        renotify: true,
        data: {
          url,
          kind: payload.kind ?? null,
          groupId,
          prayer: payload.prayer ?? null,
          prayerDate: payload.prayer_date ?? null,
        },
        ...(hasPersonalPrayerActions
          ? {
              actions: [
                { action: ACTION_PRAYED_NOW, title: 'Prayed Now' },
                { action: ACTION_EARLIER_TIME, title: 'Earlier Time' },
              ],
            }
          : {}),
      };

      await self.registration.showNotification(title, options);
    })()
  );
});

self.addEventListener('notificationclick', (event) => {
  event.notification.close();

  const data = event.notification.data ?? {};
  const kind = typeof data.kind === 'string' && data.kind.trim() ? data.kind.trim() : null;
  const groupId =
    typeof data.groupId === 'string' && data.groupId.trim() ? data.groupId.trim() : null;
  const fallbackUrl =
    typeof data.url === 'string' && data.url.trim()
      ? data.url
      : kind === KIND_SPECTATOR_ALERT
        ? '/?tab=leaderboard'
        : '/?tab=today';
  const prayer = typeof data.prayer === 'string' && data.prayer.trim() ? data.prayer : null;
  const prayerDate =
    typeof data.prayerDate === 'string' && data.prayerDate.trim() ? data.prayerDate : null;
  const action = typeof event.action === 'string' && event.action.trim() ? event.action : null;

  if (kind === KIND_SPECTATOR_ALERT) {
    const spectatorUrl = buildSpectatorTargetUrl(fallbackUrl, groupId);
    event.waitUntil(
      focusOrOpenApp({
        rawUrl: spectatorUrl,
        kind: KIND_SPECTATOR_ALERT,
        tab: 'leaderboard',
        groupId,
        prayerDate: null,
        prayer: null,
        action: null,
      })
    );
    return;
  }

  if (action === ACTION_PRAYED_NOW && prayer && prayerDate) {
    event.waitUntil(
      handlePrayedNowInBackground({
        prayerDate,
        prayer,
        fallbackUrl,
      })
    );
    return;
  }

  if (action === ACTION_EARLIER_TIME && prayer) {
    const earlierUrl = buildActionTargetUrl({
      fallbackUrl,
      prayerDate,
      prayer,
      action: ACTION_EARLIER_TIME,
    });
    event.waitUntil(
      focusOrOpenApp({
        rawUrl: earlierUrl,
        prayerDate,
        prayer,
        action: ACTION_EARLIER_TIME,
      })
    );
    return;
  }

  const defaultUrl = prayerDate
    ? buildActionTargetUrl({
        fallbackUrl,
        prayerDate,
        prayer: null,
        action: null,
      })
    : fallbackUrl;

  event.waitUntil(
    focusOrOpenApp({
      rawUrl: defaultUrl,
      prayerDate,
      prayer: null,
      action: null,
    })
  );
});
