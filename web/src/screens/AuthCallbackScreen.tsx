import React, { useEffect, useRef, useState } from 'react';
import { AlertCircle, CheckCircle2 } from 'lucide-react';
import { UserAvatar } from '../components/ui';
import {
  clearPkceTransaction,
  exchangeOidcPkceCallback,
  executeBuiltinGoogleCallback,
  type AuthCallbackResult,
} from '../lib/auth';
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
    platform,
    refreshConfig,
    completeSessionFromTokens,
    cancelStandaloneHandoff,
    clearAuthCallbackRoute,
  } = useApp();
  const [status, setStatus] = useState<CallbackState>({ kind: 'loading' });
  const [continuingInSafari, setContinuingInSafari] = useState(false);
  const [continueError, setContinueError] = useState<string | null>(null);
  const startedRef = useRef(false);
  const pendingIdTokenRef = useRef<string | null>(null);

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
        let handoffFallbackIdToken: string | null = null;

        if (authCode) {
          // OAuth2 / OIDC PKCE or custom authorization-code provider
          if (provider && provider.id !== 'builtin') {
            result = await provider.handleCallback({
              search: rawSearch,
              hash: rawHash,
              isStandalone: platform.isStandalone,
            });
          } else {
            result = await exchangeOidcPkceCallback({ search: rawSearch, hash: rawHash });
          }
        } else if (idToken) {
          // Built-in Google implicit ID-token redirect or iOS/iPadOS standalone PWA handoff.
          // When platform.isStandalone === true, authenticate directly into the standalone PWA
          // instead of calling /complete and stranding the user on a fullscreen "Tap Done" card.
          if (provider && provider.id === 'builtin') {
            result = await provider.handleCallback({
              search: rawSearch,
              hash: rawHash,
              isStandalone: platform.isStandalone,
            });
            if (result.kind === 'handoff-complete') {
              handoffFallbackIdToken = idToken;
            }
          } else {
            const executed = await executeBuiltinGoogleCallback({
              api,
              hash: rawHash,
              search: rawSearch,
              isStandalone: platform.isStandalone,
            });
            if (executed.kind === 'handoff-complete') {
              handoffFallbackIdToken = executed.idToken;
              result = { kind: 'handoff-complete', user: executed.user };
            } else {
              result = { kind: 'authenticated', tokens: executed.tokens };
            }
          }
        } else if (provider && provider.id !== 'oidc' && provider.id !== 'builtin') {
          // Custom registered AuthProvider with provider-specific callback parameters
          result = await provider.handleCallback({
            search: rawSearch,
            hash: rawHash,
            isStandalone: platform.isStandalone,
          });
        } else {
          throw new Error('No sign-in credentials were returned. Please try signing in again.');
        }

        if (result.kind === 'authenticated') {
          pendingIdTokenRef.current = null;
          await completeSessionFromTokens(result.tokens);
          cancelStandaloneHandoff();
          clearAuthCallbackRoute();
        } else {
          pendingIdTokenRef.current = handoffFallbackIdToken;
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
  }, [
    api,
    authManager,
    cancelStandaloneHandoff,
    clearAuthCallbackRoute,
    completeSessionFromTokens,
    platform.isStandalone,
    refreshConfig,
  ]);

  const handleContinueInSafari = async () => {
    if (continuingInSafari) return;
    const idToken = pendingIdTokenRef.current;
    if (!idToken) {
      clearAuthCallbackRoute();
      return;
    }

    setContinuingInSafari(true);
    setContinueError(null);
    try {
      const auth = await api.authGoogle(idToken);
      pendingIdTokenRef.current = null;
      await completeSessionFromTokens({
        accessToken: auth.token,
        refreshToken: null,
        expiresAtMs: null,
        provider: 'builtin',
        ssoBound: '0',
        user: auth.user,
      });
      clearAuthCallbackRoute();
    } catch (err) {
      setContinuingInSafari(false);
      setContinueError(
        err instanceof Error
          ? err.message
          : 'Could not sign in to Safari. Please try signing in again.'
      );
    }
  };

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
                  Tap <strong>Done</strong> at the top of this window — or switch back to the{' '}
                  <strong>Salawat</strong> app.
                </p>
              </div>

              {continueError && (
                <p className="text-error" role="alert" style={{ margin: 0, fontSize: 13.5 }}>
                  {continueError}
                </p>
              )}

              <div style={{ display: 'flex', flexDirection: 'column', gap: 8, width: '100%' }}>
                <button
                  type="button"
                  className="btn btn-ghost btn-sm btn-full"
                  onClick={() => void handleContinueInSafari()}
                  disabled={continuingInSafari}
                >
                  {continuingInSafari ? (
                    <>
                      <span className="spinner spinner-sm" aria-hidden="true" />
                      Continuing in Safari…
                    </>
                  ) : (
                    'Continue in Safari instead'
                  )}
                </button>

                {continueError && (
                  <button
                    type="button"
                    className="btn btn-secondary btn-sm btn-full"
                    onClick={clearAuthCallbackRoute}
                  >
                    Back to Sign In
                  </button>
                )}
              </div>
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
