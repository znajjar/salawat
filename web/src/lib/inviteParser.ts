export interface ParsedInvite {
  code: string;
  serverUrl: string | null;
}

const PLAIN_CODE_REGEX = /^[A-Z0-9_-]+$/;

/**
 * Exact TypeScript port of Android `InviteLinkParser.kt`.
 * Accepts:
 *  - Custom deep link: salawat://join?code=ABCD1234&server=https%3A%2F%2F...
 *  - Web invite URL:   https://hudhud.znajjar.dev/join/ABCD1234
 *  - Plain invite code: ABCD1234
 */
export function parseInviteInput(input: string): ParsedInvite | null {
  const trimmed = input.trim();
  if (!trimmed) return null;

  if (/^salawat:\/\//i.test(trimmed)) {
    return parseCustomUri(trimmed);
  }

  if (/^https?:\/\//i.test(trimmed)) {
    return parseWebUrl(trimmed);
  }

  const normalized = trimmed.toUpperCase();
  if (!PLAIN_CODE_REGEX.test(normalized)) {
    return null;
  }
  return { code: normalized, serverUrl: null };
}

function parseCustomUri(raw: string): ParsedInvite | null {
  try {
    const url = new URL(raw);
    const paramCode = url.searchParams.get('code')?.trim().toUpperCase();
    const pathSegments = url.pathname
      .split('/')
      .map((s) => s.trim())
      .filter(Boolean);
    const pathCode = pathSegments.length > 0 ? pathSegments[pathSegments.length - 1].toUpperCase() : '';
    const code = paramCode || pathCode;
    if (!code) return null;

    const rawServer = url.searchParams.get('server')?.trim().replace(/\/+$/, '') ?? '';
    const serverUrl = /^https?:\/\//i.test(rawServer) ? rawServer : null;
    return { code, serverUrl };
  } catch {
    return null;
  }
}

function parseWebUrl(raw: string): ParsedInvite | null {
  try {
    const url = new URL(raw);
    if (!url.hostname) return null;
    const serverUrl = `${url.protocol}//${url.host}`;

    const segments = url.pathname
      .split('/')
      .map((s) => s.trim())
      .filter(Boolean);
    const joinIdx = segments.findIndex((s) => s.toLowerCase() === 'join');
    let rawCode: string | null = null;
    if (joinIdx >= 0 && joinIdx + 1 < segments.length) {
      rawCode = segments[joinIdx + 1];
    } else if (segments.length > 0) {
      rawCode = segments[segments.length - 1];
    } else {
      rawCode = url.searchParams.get('code');
    }

    const code = rawCode?.trim().toUpperCase() ?? '';
    if (!code) return null;

    return { code, serverUrl };
  } catch {
    return null;
  }
}
