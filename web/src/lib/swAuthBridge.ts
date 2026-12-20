const DB_NAME = 'salawat_sw_bridge';
const STORE_NAME = 'session';
const AUTH_KEY = 'auth';

export interface SwAuthContext {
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

export async function saveSwAuthContext(apiBaseUrl: string, authToken: string): Promise<void> {
  const db = await openBridgeDb();
  if (!db) return;
  await new Promise<void>((resolve) => {
    try {
      const tx = db.transaction(STORE_NAME, 'readwrite');
      const store = tx.objectStore(STORE_NAME);
      const record: SwAuthContext = {
        apiBaseUrl: apiBaseUrl.replace(/\/+$/, ''),
        authToken,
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
