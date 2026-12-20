import React, { useEffect, useRef, useState } from 'react';
import { AlertCircle, CheckCircle2 } from 'lucide-react';
import { UserAvatar } from '../components/ui';
import {
  clearPkceTransaction,
  exchangeOidcPkceCallback,
  type AuthCallbackResult,
} from '../lib/auth';
import { parseAuthCallbackLocation } from '../lib/googleAuth';
import { useApp } from '../state/AppContext';
import type { UserDto } from '../types/api';
import './EntryScreens.css';

type CallbackState =
  | { kind: 'loading' }
  | { kind: 'handoff-complete'; user: UserDto }
  | { kind: 'error'; message: string };

export const AuthCallbackScreen: React.FC = () => {
  const {
    api,
    authManager,
    refreshConfig,
    completeSessionFromTokens,
    clearAuthCallbackRoute,
  } = useApp();
  const [status, setStatus] = useState<CallbackState>({ kind: 'loading' });
  const startedRef = useRef(false);

  useEffect(() => {
    if (startedRef.current) return;
    startedRef.current = true;

    const rawHash = window.location.hash;
    const rawSearch = window.location.search;
    // Strip sensitive authorization code / id_token from address bar & history immediately
    window.history.replaceState({}, '', '/auth/callback');

    const cleanSearch = rawSearch.startsWith('?') ? rawSearch.slice(1) : rawSearch;
    const cleanHash = rawHash.startsWith('#') ? rawHash.slice(1) : rawHash;
    const searchParams = new URLSearchParams(cleanSearch);
    const hashParams = new URLSearchParams(cleanHash);

    const oauthError = searchParams.get('error') || hashParams.get('error');
    const oauthErrorDescription =
      searchParams.get('error_description') || hashParams.get('error_description');

    if (oauthError) {
      clearPkceTransaction();
      setStatus({
        kind: 'error',
        message: oauthErrorDescription || `Sign-in failed (${oauthError}).`,
      });
      return;
    }

    const authCode = searchParams.get('code') || hashParams.get('code');
    const idToken = hashParams.get('id_token') || searchParams.get('id_token');

    void (async () => {
      try {
        // Hydrate serverConfig so AuthManager resolves the active or custom-registered provider.
        // Non-fatal on transient failure so persisted PKCE / built-in callbacks still succeed.
        await refreshConfig().catch(() => null);
        const provider = authManager.getProvider();

        let result: AuthCallbackResult;

        if (authCode) {
          // OAuth2 / OIDC PKCE or custom authorization-code provider
          if (provider && provider.id !== 'builtin') {
            result = await provider.handleCallback({ search: rawSearch, hash: rawHash });
          } else {
            result = await exchangeOidcPkceCallback({ search: rawSearch, hash: rawHash });
          }
        } else if (idToken) {
          // Built-in Google implicit ID-token redirect or iOS standalone PWA handoff
          if (provider && provider.id === 'builtin') {
            result = await provider.handleCallback({ search: rawSearch, hash: rawHash });
          } else {
            const parsed = parseAuthCallbackLocation(rawHash, rawSearch);
            if (!parsed.idToken) {
              throw new Error('No sign-in credentials were returned. Please try signing in again.');
            }
            if (!parsed.handoffId && !parsed.isValidRedirectState) {
              throw new Error('Sign-in verification state mismatch. Please start sign-in again.');
            }
            if (parsed.handoffId) {
              const res = await api.completeAuthHandoff(parsed.handoffId, parsed.idToken);
              result = { kind: 'handoff-complete', user: res.user };
            } else {
              const auth = await api.authGoogle(parsed.idToken);
              result = {
                kind: 'authenticated',
                tokens: {
                  accessToken: auth.token,
                  refreshToken: null,
                  expiresAtMs: null,
                  provider: 'builtin',
                  user: auth.user,
                },
              };
            }
          }
        } else if (provider && provider.id !== 'oidc' && provider.id !== 'builtin') {
          // Custom registered AuthProvider with provider-specific callback parameters
          result = await provider.handleCallback({ search: rawSearch, hash: rawHash });
        } else {
          throw new Error('No sign-in credentials were returned. Please try signing in again.');
        }

        if (result.kind === 'authenticated') {
          await completeSessionFromTokens(result.tokens);
          clearAuthCallbackRoute();
        } else {
          setStatus({ kind: 'handoff-complete', user: result.user });
        }
      } catch (err) {
        setStatus({
          kind: 'error',
          message:
            err instanceof Error
              ? err.message
              : 'Could not complete sign-in. Please try again.',
        });
      }
    })();
  }, [api, authManager, clearAuthCallbackRoute, completeSessionFromTokens, refreshConfig]);

  return (
    <div className="entry-page">
      <div className="entry-centered">
        <div className="card status-card">
          {status.kind === 'loading' && (
            <>
              <img
                src="/icons/icon-192.png"
                alt="Salawat"
                width={56}
                height={56}
                style={{ borderRadius: 14 }}
              />
              <span className="spinner" aria-label="Completing sign-in" />
              <div>
                <h1 style={{ margin: 0, fontSize: 20, fontWeight: 700 }}>Completing Sign-In…</h1>
                <p className="field-hint" style={{ margin: '6px 0 0' }}>
                  Verifying your account with Salawat.
                </p>
              </div>
            </>
          )}

          {status.kind === 'handoff-complete' && (
            <>
              <div className="status-icon-circle status-icon-success">
                <CheckCircle2 size={32} />
              </div>

              <UserAvatar
                displayName={status.user.display_name}
                avatarUrl={status.user.avatar_url}
                size={60}
                borderVariant="primary"
              />

              <div>
                <h1 style={{ margin: 0, fontSize: 22, fontWeight: 800 }}>
                  Signed in as {status.user.display_name}!
                </h1>
                <p style={{ margin: '8px 0 0', fontSize: 15, color: 'var(--color-on-surface-variant)' }}>
                  Tap <strong>Done</strong> at the top of this window to return to{' '}
                  <strong>Salawat</strong>.
                </p>
              </div>

              <button
                type="button"
                className="btn btn-ghost btn-sm"
                onClick={clearAuthCallbackRoute}
              >
                Continue in Safari instead
              </button>
            </>
          )}

          {status.kind === 'error' && (
            <>
              <div className="status-icon-circle status-icon-error">
                <AlertCircle size={30} />
              </div>

              <div>
                <h1 style={{ margin: 0, fontSize: 20, fontWeight: 700 }}>Sign-In Incomplete</h1>
                <p style={{ margin: '8px 0 0', fontSize: 14.5, color: 'var(--color-on-surface-variant)' }}>
                  {status.message}
                </p>
              </div>

              <button
                type="button"
                className="btn btn-primary btn-full btn-pill"
                onClick={clearAuthCallbackRoute}
              >
                Back to Sign In
              </button>
            </>
          )}
        </div>
      </div>
    </div>
  );
};
