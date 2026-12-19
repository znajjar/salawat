import React, { useEffect, useRef, useState } from 'react';
import { AlertCircle, CheckCircle2 } from 'lucide-react';
import { UserAvatar } from '../components/ui';
import { parseAuthCallbackLocation } from '../lib/googleAuth';
import { useApp } from '../state/AppContext';
import type { UserDto } from '../types/api';
import './EntryScreens.css';

type CallbackState =
  | { kind: 'loading' }
  | { kind: 'handoff-complete'; user: UserDto }
  | { kind: 'error'; message: string };

export const AuthCallbackScreen: React.FC = () => {
  const { api, signInWithGoogleIdToken, clearAuthCallbackRoute } = useApp();
  const [status, setStatus] = useState<CallbackState>({ kind: 'loading' });
  const startedRef = useRef(false);

  useEffect(() => {
    if (startedRef.current) return;
    startedRef.current = true;

    const parsed = parseAuthCallbackLocation(window.location.hash, window.location.search);
    // Strip sensitive id_token fragment from address bar / history immediately
    window.history.replaceState({}, '', '/auth/callback');

    if (parsed.error) {
      setStatus({
        kind: 'error',
        message: parsed.errorDescription || `Google sign-in failed (${parsed.error}).`,
      });
      return;
    }

    if (!parsed.idToken) {
      setStatus({
        kind: 'error',
        message: 'No Google sign-in token was returned. Please try signing in again.',
      });
      return;
    }

    if (!parsed.handoffId && !parsed.isValidRedirectState) {
      setStatus({
        kind: 'error',
        message: 'Sign-in verification state mismatch. Please start sign-in again.',
      });
      return;
    }

    const token = parsed.idToken;
    const handoffId = parsed.handoffId;

    if (handoffId) {
      // iOS/iPadOS Standalone PWA OAuth Handoff inside SFSafariViewController
      api
        .completeAuthHandoff(handoffId, token)
        .then((res) => {
          setStatus({ kind: 'handoff-complete', user: res.user });
        })
        .catch((err) => {
          setStatus({
            kind: 'error',
            message:
              err instanceof Error
                ? err.message
                : 'Could not complete sign-in handoff. Please try again from Salawat.',
          });
        });
      return;
    }

    // Standard browser OAuth redirect
    signInWithGoogleIdToken(token).then((ok) => {
      if (ok) {
        clearAuthCallbackRoute();
      } else {
        setStatus({
          kind: 'error',
          message: 'Could not verify your Google sign-in with the server. Please try again.',
        });
      }
    });
  }, [api, clearAuthCallbackRoute, signInWithGoogleIdToken]);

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
                  Verifying your Google account with Salawat.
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
