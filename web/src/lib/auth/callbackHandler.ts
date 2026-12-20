import type { ApiClient } from '../api';
import { parseAuthCallbackLocation, type ParsedAuthCallback } from '../googleAuth';
import type { UserDto } from '../../types/api';
import type { AuthSessionTokens, HandoffStartResult } from './types';

export const PREPARED_HANDOFF_MIN_REMAINING_MS = 60_000;
export const PREPARED_HANDOFF_LAUNCH_GUARD_MS = 10_000;

export type BuiltinGoogleCallbackDecision =
  | { action: 'error'; message: string }
  | { action: 'complete-handoff'; handoffId: string; idToken: string }
  | {
      action: 'authenticate-direct';
      idToken: string;
      fromStandaloneHandoffReentry: boolean;
    };

/**
 * Pure decision helper for built-in Google OAuth callbacks (`/auth/callback`).
 *
 * When a built-in Google handoff redirect (`state=handoff:<id>` + `id_token`)
 * lands back inside an iOS/iPadOS standalone PWA (`isStandalone === true`),
 * WebKit has auto-dismissed the `SFSafariViewController` sheet (no "Done" button).
 * In that case we MUST authenticate the standalone PWA directly instead of calling
 * `/complete` and stranding the user on a fullscreen "Tap Done" screen.
 */
export function decideBuiltinGoogleCallback(
  parsed: ParsedAuthCallback,
  isStandalone: boolean
): BuiltinGoogleCallbackDecision {
  if (parsed.error) {
    return {
      action: 'error',
      message: parsed.errorDescription || `Google sign-in failed (${parsed.error}).`,
    };
  }

  if (!parsed.idToken) {
    return {
      action: 'error',
      message: 'No sign-in credentials were returned. Please try signing in again.',
    };
  }

  if (!parsed.handoffId && !parsed.isValidRedirectState) {
    return {
      action: 'error',
      message: 'Sign-in verification state mismatch. Please start sign-in again.',
    };
  }

  if (parsed.handoffId && !isStandalone) {
    return {
      action: 'complete-handoff',
      handoffId: parsed.handoffId,
      idToken: parsed.idToken,
    };
  }

  return {
    action: 'authenticate-direct',
    idToken: parsed.idToken,
    fromStandaloneHandoffReentry: Boolean(parsed.handoffId && isStandalone),
  };
}

export type BuiltinGoogleCallbackExecutionResult =
  | {
      kind: 'authenticated';
      tokens: AuthSessionTokens;
      cancelPendingHandoff: boolean;
    }
  | {
      kind: 'handoff-complete';
      user: UserDto;
      idToken: string;
    };

/**
 * Executes a built-in Google `/auth/callback` payload against `api`, respecting
 * standalone PWA scope re-entry (`isStandalone === true`) vs genuine external
 * Safari / `SFSafariViewController` handoff completion (`isStandalone === false`).
 */
export async function executeBuiltinGoogleCallback(params: {
  api: Pick<ApiClient, 'authGoogle' | 'completeAuthHandoff'>;
  hash: string;
  search: string;
  isStandalone: boolean;
}): Promise<BuiltinGoogleCallbackExecutionResult> {
  const parsed = parseAuthCallbackLocation(params.hash, params.search);
  const decision = decideBuiltinGoogleCallback(parsed, params.isStandalone);

  if (decision.action === 'error') {
    throw new Error(decision.message);
  }

  if (decision.action === 'complete-handoff') {
    const res = await params.api.completeAuthHandoff(decision.handoffId, decision.idToken);
    return {
      kind: 'handoff-complete',
      user: res.user,
      idToken: decision.idToken,
    };
  }

  const auth = await params.api.authGoogle(decision.idToken);
  return {
    kind: 'authenticated',
    tokens: {
      accessToken: auth.token,
      refreshToken: null,
      expiresAtMs: null,
      provider: 'builtin',
      ssoBound: '0',
      user: auth.user,
    },
    cancelPendingHandoff: decision.fromStandaloneHandoffReentry,
  };
}

/**
 * Returns true if a pre-prepared standalone PWA handoff session matches the active
 * auth mode, carries a valid launch URL, and has enough remaining TTL to launch safely.
 */
export function isPreparedHandoffUsable(
  session: HandoffStartResult | null,
  expectedProvider: 'oidc' | 'builtin',
  nowMs: number = Date.now(),
  minRemainingMs: number = PREPARED_HANDOFF_MIN_REMAINING_MS
): boolean {
  if (!session) return false;
  if (session.provider !== expectedProvider) return false;
  if (!session.handoffId || !session.pollSecret || !session.loginUrl.trim()) return false;
  return session.expiresAtMs - nowMs > minRemainingMs;
}

export type PreparedHandoffTimerPlan =
  | { action: 'refresh'; delayMs: number }
  | { action: 'expire-only'; delayMs: number }
  | { action: 'none' };

/**
 * Computes the next timer action for a pre-prepared standalone PWA handoff:
 * - Normal TTL (`remainingMs > minRemainingMs`): schedules a single proactive refresh
 *   once remaining TTL reaches `minRemainingMs` (60s).
 * - Short TTL (`launchGuardMs < remainingMs <= minRemainingMs`): never enters a tight
 *   `POST /api/handoff` refresh loop; schedules clearing the prepared link once it
 *   enters the expiry guard window (`10s`).
 * - At/past the expiry guard window: returns `'none'`.
 */
export function getPreparedHandoffTimerPlan(
  session: HandoffStartResult | null,
  nowMs: number = Date.now(),
  minRemainingMs: number = PREPARED_HANDOFF_MIN_REMAINING_MS,
  launchGuardMs: number = PREPARED_HANDOFF_LAUNCH_GUARD_MS
): PreparedHandoffTimerPlan {
  if (!session) return { action: 'none' };
  const remainingMs = session.expiresAtMs - nowMs;
  if (remainingMs <= launchGuardMs) {
    return { action: 'none' };
  }
  if (remainingMs > minRemainingMs) {
    return { action: 'refresh', delayMs: remainingMs - minRemainingMs };
  }
  return { action: 'expire-only', delayMs: remainingMs - launchGuardMs };
}
