import { CacheableResponsePlugin } from 'workbox-cacheable-response';
import { ExpirationPlugin } from 'workbox-expiration';
import { cleanupOutdatedCaches, createHandlerBoundToURL, precacheAndRoute } from 'workbox-precaching';
import { NavigationRoute, registerRoute } from 'workbox-routing';
import { CacheFirst } from 'workbox-strategies';
import { loadSwAuthContext } from './lib/swAuthBridge';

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
  };
  clients: SwClients;
  skipWaiting(): Promise<void>;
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
precacheAndRoute(self.__WB_MANIFEST);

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

// Support prompt-to-update reloads triggered by `vite-plugin-pwa`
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
  group_id?: string;
  prayer?: string;
  prayer_date?: string;
}

function buildActionTargetUrl(params: {
  fallbackUrl: string;
  groupId: string | null;
  prayerDate: string | null;
  prayer: string | null;
  action: string | null;
}): string {
  const url = new URL(params.fallbackUrl || '/?tab=today', self.location.origin);
  url.searchParams.set('tab', 'today');
  if (params.groupId) url.searchParams.set('group', params.groupId);
  if (params.prayerDate) url.searchParams.set('date', params.prayerDate);
  if (params.prayer) url.searchParams.set('prayer', params.prayer);
  if (params.action) url.searchParams.set('action', params.action);
  return `${url.pathname}${url.search}`;
}

async function focusOrOpenApp(params: {
  rawUrl: string;
  groupId: string | null;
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
          groupId: params.groupId,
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

async function handlePrayedNowInBackground(params: {
  groupId: string;
  prayerDate: string;
  prayer: string;
  fallbackUrl: string;
}): Promise<void> {
  const auth = await loadSwAuthContext();
  if (!auth || !auth.authToken) {
    const fallbackActionUrl = buildActionTargetUrl({
      fallbackUrl: params.fallbackUrl,
      groupId: params.groupId,
      prayerDate: params.prayerDate,
      prayer: params.prayer,
      action: ACTION_PRAYED_NOW,
    });
    await focusOrOpenApp({
      rawUrl: fallbackActionUrl,
      groupId: params.groupId,
      prayerDate: params.prayerDate,
      prayer: params.prayer,
      action: ACTION_PRAYED_NOW,
    });
    return;
  }

  try {
    const endpoint = `${auth.apiBaseUrl}/api/groups/${encodeURIComponent(params.groupId)}/logs`;
    const resp = await fetch(endpoint, {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${auth.authToken}`,
        'Content-Type': 'application/json',
        Accept: 'application/json',
      },
      body: JSON.stringify({
        prayer_date: params.prayerDate,
        prayer: params.prayer,
        prayed_at: null,
      }),
    });

    if (!resp.ok) {
      throw new Error(`HTTP ${resp.status}`);
    }

    const logged = (await resp.json()) as { points?: number; is_late?: boolean };
    const prayerLabel = PRAYER_LABELS[params.prayer.toLowerCase()] || 'Prayer';
    const points = typeof logged.points === 'number' ? logged.points : 0;
    const title = logged.is_late
      ? `${prayerLabel} logged (late) · +${points} pts`
      : `${prayerLabel} logged · +${points} pts`;

    const clients = await self.clients.matchAll({
      type: 'window',
      includeUncontrolled: true,
    });
    for (const client of clients) {
      try {
        if (new URL(client.url).origin === self.location.origin) {
          client.postMessage({
            type: 'SALAWAT_PRAYER_LOGGED',
            groupId: params.groupId,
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
      groupId: params.groupId,
      prayerDate: params.prayerDate,
      prayer: null,
      action: null,
    });
    await self.registration.showNotification(title, {
      body: "Recorded just now. Tap to view Today's Prayers.",
      icon: '/icons/icon-192.png',
      badge: '/icons/icon-192.png',
      tag: `salawat-logged-${params.groupId}-${params.prayerDate}-${params.prayer}`,
      silent: true,
      data: {
        url: viewUrl,
        groupId: params.groupId,
        prayerDate: params.prayerDate,
      },
    });
  } catch {
    const fallbackActionUrl = buildActionTargetUrl({
      fallbackUrl: params.fallbackUrl,
      groupId: params.groupId,
      prayerDate: params.prayerDate,
      prayer: params.prayer,
      action: ACTION_PRAYED_NOW,
    });
    await focusOrOpenApp({
      rawUrl: fallbackActionUrl,
      groupId: params.groupId,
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

  const title = payload.title?.trim() || 'Salawat Prayer Reminder';
  const body =
    payload.body?.trim() || 'A prayer window is about to end. Open Salawat to pray and log.';
  const tag = payload.tag?.trim() || 'salawat-prayer-reminder';
  const url = payload.url?.trim() || '/?tab=today';
  const hasPrayerContext = Boolean(payload.group_id && payload.prayer && payload.prayer_date);

  const options: SwNotificationOptions = {
    body,
    icon: '/icons/icon-192.png',
    badge: '/icons/icon-192.png',
    tag,
    renotify: true,
    data: {
      url,
      groupId: payload.group_id ?? null,
      prayer: payload.prayer ?? null,
      prayerDate: payload.prayer_date ?? null,
    },
    ...(hasPrayerContext
      ? {
          actions: [
            { action: ACTION_PRAYED_NOW, title: 'Prayed Now' },
            { action: ACTION_EARLIER_TIME, title: 'Earlier Time' },
          ],
        }
      : {}),
  };

  event.waitUntil(self.registration.showNotification(title, options));
});

self.addEventListener('notificationclick', (event) => {
  event.notification.close();

  const data = event.notification.data ?? {};
  const fallbackUrl = typeof data.url === 'string' && data.url.trim() ? data.url : '/?tab=today';
  const groupId = typeof data.groupId === 'string' && data.groupId.trim() ? data.groupId : null;
  const prayer = typeof data.prayer === 'string' && data.prayer.trim() ? data.prayer : null;
  const prayerDate =
    typeof data.prayerDate === 'string' && data.prayerDate.trim() ? data.prayerDate : null;
  const action = typeof event.action === 'string' && event.action.trim() ? event.action : null;

  if (action === ACTION_PRAYED_NOW && groupId && prayer && prayerDate) {
    event.waitUntil(
      handlePrayedNowInBackground({
        groupId,
        prayerDate,
        prayer,
        fallbackUrl,
      })
    );
    return;
  }

  if (action === ACTION_EARLIER_TIME && groupId && prayer) {
    const earlierUrl = buildActionTargetUrl({
      fallbackUrl,
      groupId,
      prayerDate,
      prayer,
      action: ACTION_EARLIER_TIME,
    });
    event.waitUntil(
      focusOrOpenApp({
        rawUrl: earlierUrl,
        groupId,
        prayerDate,
        prayer,
        action: ACTION_EARLIER_TIME,
      })
    );
    return;
  }

  const defaultUrl =
    groupId || prayerDate
      ? buildActionTargetUrl({
          fallbackUrl,
          groupId,
          prayerDate,
          prayer: null,
          action: null,
        })
      : fallbackUrl;

  event.waitUntil(
    focusOrOpenApp({
      rawUrl: defaultUrl,
      groupId,
      prayerDate,
      prayer: null,
      action: null,
    })
  );
});
