import type { AuthRequestFormat, TimeFormatMode } from '../types/api';

const DB_NAME = 'salawat_sw_bridge';
const STORE_NAME = 'session';
const AUTH_KEY = 'auth';
const TIME_FORMAT_KEY = 'time_format_mode';

export interface SwAuthContextExtras {
  refreshToken?: string | null;
  expiresAtMs?: number | null;
  refreshUrl?: string | null;
  refreshFormat?: AuthRequestFormat | null;
  clientId?: string | null;
  ssoBound?: boolean;
  sessionTokenUrl?: string | null;
}

export interface SwAuthContext extends SwAuthContextExtras {
  apiBaseUrl: string;
  authToken: string;
}

function openBridgeDb(): Promise<IDBDatabase | null> {
  if (typeof indexedDB === 'undefined') {
    return Promise.resolve(null);
  }
  return new Promise((resolve) => {
    try {
      const req = indexedDB.open(DB_NAME, 1);
      req.onupgradeneeded = () => {
        const db = req.result;
        if (!db.objectStoreNames.contains(STORE_NAME)) {
          db.createObjectStore(STORE_NAME);
        }
      };
      req.onsuccess = () => resolve(req.result);
      req.onerror = () => resolve(null);
    } catch {
      resolve(null);
    }
  });
}

export async function saveSwAuthContext(
  apiBaseUrl: string,
  authToken: string,
  extras?: SwAuthContextExtras
): Promise<void> {
  const db = await openBridgeDb();
  if (!db) return;
  await new Promise<void>((resolve) => {
    try {
      const tx = db.transaction(STORE_NAME, 'readwrite');
      const store = tx.objectStore(STORE_NAME);
      const record: SwAuthContext = {
        apiBaseUrl: apiBaseUrl.replace(/\/+$/, ''),
        authToken,
        refreshToken:
          typeof extras?.refreshToken === 'string' && extras.refreshToken.trim()
            ? extras.refreshToken.trim()
            : null,
        expiresAtMs:
          typeof extras?.expiresAtMs === 'number' && Number.isFinite(extras.expiresAtMs)
            ? extras.expiresAtMs
            : null,
        refreshUrl:
          typeof extras?.refreshUrl === 'string' && extras.refreshUrl.trim()
            ? extras.refreshUrl.trim()
            : null,
        refreshFormat:
          extras?.refreshFormat === 'form' || extras?.refreshFormat === 'json'
            ? extras.refreshFormat
            : null,
        clientId:
          typeof extras?.clientId === 'string' && extras.clientId.trim()
            ? extras.clientId.trim()
            : null,
        ssoBound: extras?.ssoBound === true,
        sessionTokenUrl:
          typeof extras?.sessionTokenUrl === 'string' && extras.sessionTokenUrl.trim()
            ? extras.sessionTokenUrl.trim()
            : null,
      };
      store.put(record, AUTH_KEY);
      tx.oncomplete = () => {
        db.close();
        resolve();
      };
      tx.onerror = () => {
        db.close();
        resolve();
      };
    } catch {
      db.close();
      resolve();
    }
  });
}

export async function loadSwAuthContext(): Promise<SwAuthContext | null> {
  const db = await openBridgeDb();
  if (!db) return null;
  return new Promise<SwAuthContext | null>((resolve) => {
    try {
      const tx = db.transaction(STORE_NAME, 'readonly');
      const store = tx.objectStore(STORE_NAME);
      const req = store.get(AUTH_KEY);
      req.onsuccess = () => {
        const val = req.result as Partial<SwAuthContext> | undefined;
        db.close();
        if (val && typeof val.authToken === 'string' && val.authToken.trim()) {
          resolve({
            apiBaseUrl: typeof val.apiBaseUrl === 'string' ? val.apiBaseUrl.replace(/\/+$/, '') : '',
            authToken: val.authToken,
            refreshToken:
              typeof val.refreshToken === 'string' && val.refreshToken.trim()
                ? val.refreshToken.trim()
                : null,
            expiresAtMs:
              typeof val.expiresAtMs === 'number' && Number.isFinite(val.expiresAtMs)
                ? val.expiresAtMs
                : null,
            refreshUrl:
              typeof val.refreshUrl === 'string' && val.refreshUrl.trim()
                ? val.refreshUrl.trim()
                : null,
            refreshFormat:
              val.refreshFormat === 'form' || val.refreshFormat === 'json'
                ? val.refreshFormat
                : null,
            clientId:
              typeof val.clientId === 'string' && val.clientId.trim() ? val.clientId.trim() : null,
            ssoBound: val.ssoBound === true,
            sessionTokenUrl:
              typeof val.sessionTokenUrl === 'string' && val.sessionTokenUrl.trim()
                ? val.sessionTokenUrl.trim()
                : null,
          });
        } else {
          resolve(null);
        }
      };
      req.onerror = () => {
        db.close();
        resolve(null);
      };
    } catch {
      db.close();
      resolve(null);
    }
  });
}

export async function clearSwAuthContext(): Promise<void> {
  const db = await openBridgeDb();
  if (!db) return;
  await new Promise<void>((resolve) => {
    try {
      const tx = db.transaction(STORE_NAME, 'readwrite');
      tx.objectStore(STORE_NAME).delete(AUTH_KEY);
      tx.oncomplete = () => {
        db.close();
        resolve();
      };
      tx.onerror = () => {
        db.close();
        resolve();
      };
    } catch {
      db.close();
      resolve();
    }
  });
}

export async function saveSwTimeFormatMode(mode: TimeFormatMode): Promise<void> {
  const db = await openBridgeDb();
  if (!db) return;
  await new Promise<void>((resolve) => {
    try {
      const tx = db.transaction(STORE_NAME, 'readwrite');
      tx.objectStore(STORE_NAME).put(mode, TIME_FORMAT_KEY);
      tx.oncomplete = () => {
        db.close();
        resolve();
      };
      tx.onerror = () => {
        db.close();
        resolve();
      };
    } catch {
      db.close();
      resolve();
    }
  });
}

export async function loadSwTimeFormatMode(): Promise<TimeFormatMode> {
  const db = await openBridgeDb();
  if (!db) return 'system';
  return new Promise<TimeFormatMode>((resolve) => {
    try {
      const tx = db.transaction(STORE_NAME, 'readonly');
      const req = tx.objectStore(STORE_NAME).get(TIME_FORMAT_KEY);
      req.onsuccess = () => {
        const val = typeof req.result === 'string' ? req.result.trim().toLowerCase() : '';
        db.close();
        if (val === '12h' || val === '24h' || val === 'system') {
          resolve(val);
        } else {
          resolve('system');
        }
      };
      req.onerror = () => {
        db.close();
        resolve('system');
      };
    } catch {
      db.close();
      resolve('system');
    }
  });
}
