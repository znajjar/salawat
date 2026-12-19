import { CacheableResponsePlugin } from 'workbox-cacheable-response';
import { ExpirationPlugin } from 'workbox-expiration';
import { cleanupOutdatedCaches, createHandlerBoundToURL, precacheAndRoute } from 'workbox-precaching';
import { NavigationRoute, registerRoute } from 'workbox-routing';
import { CacheFirst } from 'workbox-strategies';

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

interface SwNotificationEvent extends SwExtendableEvent {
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
  registration: ServiceWorkerRegistration;
  clients: SwClients;
  skipWaiting(): Promise<void>;
  addEventListener(type: 'message', listener: (event: MessageEvent) => void): void;
  addEventListener(type: 'push', listener: (event: SwPushEvent) => void): void;
  addEventListener(type: 'notificationclick', listener: (event: SwNotificationEvent) => void): void;
}

declare const self: SwGlobalScope;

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

  const options: NotificationOptions & { renotify?: boolean } = {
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
  };

  event.waitUntil(self.registration.showNotification(title, options));
});

self.addEventListener('notificationclick', (event) => {
  event.notification.close();

  const data = event.notification.data ?? {};
  const rawUrl = typeof data.url === 'string' && data.url.trim() ? data.url : '/?tab=today';
  const groupId = typeof data.groupId === 'string' ? data.groupId : null;
  const targetUrl = new URL(rawUrl, self.location.origin).toString();

  event.waitUntil(
    self.clients.matchAll({ type: 'window', includeUncontrolled: true }).then(async (clientList) => {
      for (const client of clientList) {
        try {
          const clientOrigin = new URL(client.url).origin;
          if (clientOrigin === self.location.origin) {
            client.postMessage({
              type: 'SALAWAT_NOTIFICATION_CLICK',
              url: rawUrl,
              groupId,
            });
            await client.focus();
            return;
          }
        } catch {
          // Ignore malformed client URLs
        }
      }
      await self.clients.openWindow(targetUrl);
    })
  );
});
