const GIS_SCRIPT_URL = 'https://accounts.google.com/gsi/client';
const OAUTH_STATE_KEY = 'salawat_oauth_state';
const OAUTH_HANDOFF_SESSION_KEY = 'salawat_oauth_handoff';

let gisLoadPromise: Promise<void> | null = null;

export function loadGoogleIdentityScript(): Promise<void> {
  if (typeof window === 'undefined') {
    return Promise.reject(new Error('Google Identity Services requires a browser environment.'));
  }
  if (window.google?.accounts?.id) {
    return Promise.resolve();
  }
  if (gisLoadPromise) return gisLoadPromise;

  gisLoadPromise = new Promise<void>((resolve, reject) => {
    const existing = document.querySelector<HTMLScriptElement>(
      `script[src="${GIS_SCRIPT_URL}"]`
    );
    if (existing) {
      existing.addEventListener('load', () => resolve(), { once: true });
      existing.addEventListener('error', () => reject(new Error('Failed to load Google Sign-In script.')), {
        once: true,
      });
      return;
    }

    const script = document.createElement('script');
    script.src = GIS_SCRIPT_URL;
    script.async = true;
    script.defer = true;
    script.onload = () => resolve();
    script.onerror = () => {
      gisLoadPromise = null;
      reject(new Error('Failed to load Google Sign-In script.'));
    };
    document.head.appendChild(script);
  });

  return gisLoadPromise;
}

export async function renderGoogleSignInButton(
  container: HTMLElement,
  clientId: string,
  onIdToken: (idToken: string) => void,
  options?: { theme?: 'outline' | 'filled_black'; width?: number }
): Promise<void> {
  await loadGoogleIdentityScript();
  const gsi = window.google?.accounts?.id;
  if (!gsi) {
    throw new Error('Google Identity Services did not initialize.');
  }

  gsi.initialize({
    client_id: clientId,
    callback: (resp) => {
      if (resp?.credential) {
        onIdToken(resp.credential);
      }
    },
    ux_mode: 'popup',
    auto_select: false,
    cancel_on_tap_outside: true,
    context: 'signin',
  });

  container.innerHTML = '';
  const measuredWidth = Math.min(
    400,
    Math.max(240, Math.round(options?.width ?? container.clientWidth ?? 320))
  );

  gsi.renderButton(container, {
    type: 'standard',
    theme: options?.theme ?? 'outline',
    size: 'large',
    text: 'continue_with',
    shape: 'pill',
    logo_alignment: 'center',
    width: measuredWidth,
  });
}

function randomHex(byteLength = 16): string {
  const bytes = new Uint8Array(byteLength);
  if (typeof crypto !== 'undefined' && typeof crypto.getRandomValues === 'function') {
    crypto.getRandomValues(bytes);
  } else {
    for (let i = 0; i < bytes.length; i += 1) {
      bytes[i] = Math.floor(Math.random() * 256);
    }
  }
  return Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('');
}

export function buildGoogleOAuthImplicitUrl(params: {
  clientId: string;
  state: string;
  redirectOrigin?: string;
}): string {
  const origin = (params.redirectOrigin ?? window.location.origin).replace(/\/+$/, '');
  const redirectUri = `${origin}/auth/callback`;
  const nonce = randomHex(16);

  const query = new URLSearchParams({
    client_id: params.clientId,
    redirect_uri: redirectUri,
    response_type: 'id_token',
    response_mode: 'fragment',
    scope: 'openid email profile',
    nonce,
    state: params.state,
    prompt: 'select_account',
  });

  return `https://accounts.google.com/o/oauth2/v2/auth?${query.toString()}`;
}

/**
 * Initiates a standard top-level OIDC implicit ID-token redirect (great for mobile Safari tabs).
 */
export function startGoogleRedirectSignIn(clientId: string): void {
  const state = `redirect:${randomHex(12)}`;
  try {
    sessionStorage.setItem(OAUTH_STATE_KEY, state);
  } catch {
    // Non-fatal
  }
  const url = buildGoogleOAuthImplicitUrl({ clientId, state });
  window.location.assign(url);
}

/**
 * Builds the OAuth URL for iOS/iPadOS Standalone PWA Handoff (`state=handoff:<handoff_id>`).
 */
export function buildGoogleHandoffUrl(clientId: string, handoffId: string): string {
  return buildGoogleOAuthImplicitUrl({
    clientId,
    state: `handoff:${handoffId}`,
  });
}

export interface StoredHandoffSession {
  handoffId: string;
  pollSecret: string;
  expiresAt: number;
}

export function savePendingHandoffSession(session: StoredHandoffSession | null): void {
  try {
    if (!session) {
      sessionStorage.removeItem(OAUTH_HANDOFF_SESSION_KEY);
    } else {
      sessionStorage.setItem(OAUTH_HANDOFF_SESSION_KEY, JSON.stringify(session));
    }
  } catch {
    // Non-fatal
  }
}

export function loadPendingHandoffSession(): StoredHandoffSession | null {
  try {
    const raw = sessionStorage.getItem(OAUTH_HANDOFF_SESSION_KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as StoredHandoffSession;
    if (!parsed?.handoffId || !parsed?.pollSecret || Date.now() >= parsed.expiresAt) {
      sessionStorage.removeItem(OAUTH_HANDOFF_SESSION_KEY);
      return null;
    }
    return parsed;
  } catch {
    return null;
  }
}

export interface ParsedAuthCallback {
  idToken: string | null;
  state: string | null;
  error: string | null;
  errorDescription: string | null;
  handoffId: string | null;
  isValidRedirectState: boolean;
}

export function parseAuthCallbackLocation(hash: string, search: string): ParsedAuthCallback {
  const cleanHash = hash.startsWith('#') ? hash.slice(1) : hash;
  const cleanSearch = search.startsWith('?') ? search.slice(1) : search;
  const hashParams = new URLSearchParams(cleanHash);
  const searchParams = new URLSearchParams(cleanSearch);

  const idToken = hashParams.get('id_token') || searchParams.get('id_token');
  const state = hashParams.get('state') || searchParams.get('state');
  const error = hashParams.get('error') || searchParams.get('error');
  const errorDescription =
    hashParams.get('error_description') || searchParams.get('error_description');

  let handoffId: string | null = null;
  if (state && state.startsWith('handoff:')) {
    const extracted = state.slice('handoff:'.length).trim();
    if (extracted) handoffId = extracted;
  }

  let isValidRedirectState = true;
  if (!handoffId && state && state.startsWith('redirect:')) {
    try {
      const expected = sessionStorage.getItem(OAUTH_STATE_KEY);
      if (expected && expected !== state) {
        isValidRedirectState = false;
      }
      sessionStorage.removeItem(OAUTH_STATE_KEY);
    } catch {
      // Non-fatal
    }
  }

  return {
    idToken,
    state,
    error,
    errorDescription,
    handoffId,
    isValidRedirectState,
  };
}
