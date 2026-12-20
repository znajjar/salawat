import type { AuthMode } from '../../types/api';
import { ApiError, type ApiClient } from '../api';
import {
  buildGoogleHandoffUrl,
  parseAuthCallbackLocation,
  startGoogleRedirectSignIn,
} from '../googleAuth';
import type {
  AuthCallbackResult,
  AuthProvider,
  AuthProviderContext,
  HandoffPollResult,
  HandoffStartResult,
} from './types';

/**
 * Built-in Google Sign-In AuthProvider (`AUTH_MODE=builtin`).
 *
 * Wraps Salawat's existing Google Identity Services redirect and built-in
 * backend iOS PWA handoff (`web/src/lib/googleAuth.ts`) behind the shared
 * `AuthProvider` contract so self-hosted Google deployments work unchanged.
 */
export class BuiltinGoogleProvider implements AuthProvider {
  readonly id = 'builtin';
  readonly mode: AuthMode = 'builtin';
  readonly displayName: string;

  private readonly api: ApiClient;
  private readonly googleClientId: string;

  constructor(ctx: AuthProviderContext) {
    this.api = ctx.api;
    this.googleClientId =
      ctx.authConfig.google_client_id?.trim() || ctx.config.google_client_id?.trim() || '';
    const configuredName = ctx.authConfig.provider_name?.trim();
    this.displayName =
      configuredName && configuredName.toLowerCase() !== 'account' ? configuredName : 'Google';
  }

  async startSignIn(): Promise<void> {
    if (!this.googleClientId) {
      throw new Error('Google Sign-In is not configured on this server.');
    }
    startGoogleRedirectSignIn(this.googleClientId);
  }

  async handleCallback(params: { search: string; hash: string }): Promise<AuthCallbackResult> {
    const parsed = parseAuthCallbackLocation(params.hash, params.search);

    if (parsed.error) {
      throw new Error(parsed.errorDescription || `Google sign-in failed (${parsed.error}).`);
    }

    if (!parsed.idToken) {
      throw new Error('No Google sign-in token was returned. Please try signing in again.');
    }

    if (!parsed.handoffId && !parsed.isValidRedirectState) {
      throw new Error('Sign-in verification state mismatch. Please start sign-in again.');
    }

    if (parsed.handoffId) {
      const res = await this.api.completeAuthHandoff(parsed.handoffId, parsed.idToken);
      return {
        kind: 'handoff-complete',
        user: res.user,
      };
    }

    const auth = await this.api.authGoogle(parsed.idToken);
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
    };
  }

  async startHandoff(): Promise<HandoffStartResult> {
    if (!this.googleClientId) {
      throw new Error('Google Sign-In is not configured on this server.');
    }

    const res = await this.api.createAuthHandoff();
    return {
      handoffId: res.handoff_id,
      pollSecret: res.poll_secret,
      loginUrl: buildGoogleHandoffUrl(this.googleClientId, res.handoff_id),
      expiresAtMs: Date.now() + res.expires_in_seconds * 1000,
      provider: 'builtin',
    };
  }

  async pollHandoff(session: HandoffStartResult): Promise<HandoffPollResult> {
    try {
      const res = await this.api.pollAuthHandoff(session.handoffId, session.pollSecret);
      if (res.status === 'completed') {
        return {
          status: 'completed',
          tokens: {
            accessToken: res.token,
            refreshToken: null,
            expiresAtMs: null,
            provider: 'builtin',
            ssoBound: '0',
            user: res.user,
          },
        };
      }
      return { status: 'pending' };
    } catch (err) {
      if (err instanceof ApiError && (err.status === 403 || err.status === 404)) {
        return {
          status: 'expired',
          message: 'Sign-in session expired. Please try again.',
        };
      }
      throw err;
    }
  }

  async logout(): Promise<void> {
    await this.api.logout(false);
  }
}
