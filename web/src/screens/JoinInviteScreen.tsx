import React, { useEffect, useState } from 'react';
import { AlertTriangle, CheckCircle2, Eye, Smartphone, Users } from 'lucide-react';
import { ApiError } from '../lib/api';
import { useApp } from '../state/AppContext';
import type { InvitePreviewResponse } from '../types/api';
import './EntryScreens.css';

export interface JoinInviteScreenProps {
  code: string;
}

type PreviewLoadState =
  | { kind: 'loading' }
  | { kind: 'loaded'; preview: InvitePreviewResponse }
  | { kind: 'not-found'; message: string };

function formatInvalidReason(reason: string | null): string {
  switch (reason) {
    case 'expired':
      return 'This invite link has expired. Ask the group admin to generate a new one.';
    case 'revoked':
      return 'This invite link was revoked by the group admin.';
    case 'max_uses':
      return 'This invite link has reached its maximum number of uses.';
    default:
      return 'This invite link is no longer active.';
  }
}

export const JoinInviteScreen: React.FC<JoinInviteScreenProps> = ({ code }) => {
  const {
    api,
    platform,
    currentUser,
    isLoading,
    joinInviteInput,
    setPendingInviteCode,
    dismissJoinRoute,
  } = useApp();

  const normalizedCode = code.trim().toUpperCase();
  const [state, setState] = useState<PreviewLoadState>({ kind: 'loading' });

  useEffect(() => {
    let cancelled = false;
    setState({ kind: 'loading' });

    api
      .previewInvite(normalizedCode)
      .then((preview) => {
        if (!cancelled) setState({ kind: 'loaded', preview });
      })
      .catch((err) => {
        if (cancelled) return;
        if (err instanceof ApiError && err.status === 404) {
          setState({
            kind: 'not-found',
            message: 'We could not find an invite with that code. Double-check the link and try again.',
          });
        } else {
          setState({
            kind: 'not-found',
            message: err instanceof Error ? err.message : 'Unable to check invite right now.',
          });
        }
      });

    return () => {
      cancelled = true;
    };
  }, [api, normalizedCode]);

  const androidAppLink =
    typeof window !== 'undefined'
      ? `salawat://join?code=${encodeURIComponent(normalizedCode)}&server=${encodeURIComponent(
          window.location.origin
        )}`
      : `salawat://join?code=${encodeURIComponent(normalizedCode)}`;

  const handleSignInToJoin = () => {
    setPendingInviteCode(normalizedCode);
    dismissJoinRoute();
  };

  return (
    <div className="entry-page">
      <div className="entry-centered">
        <div className="card status-card">
          <img
            src="/icons/icon-192.png"
            alt="Salawat"
            width={62}
            height={62}
            style={{ borderRadius: 15, boxShadow: 'var(--shadow-sm)' }}
          />

          <span className="badge badge-primary font-mono">{normalizedCode}</span>

          {state.kind === 'loading' && (
            <>
              <span className="spinner" aria-label="Checking invite" />
              <p className="text-muted" style={{ margin: 0 }}>
                Checking invite details…
              </p>
            </>
          )}

          {state.kind === 'not-found' && (
            <>
              <div className="status-icon-circle status-icon-error">
                <AlertTriangle size={28} />
              </div>
              <div>
                <h1 style={{ margin: 0, fontSize: 21, fontWeight: 800 }}>Invite Not Found</h1>
                <p
                  style={{
                    margin: '8px 0 0',
                    fontSize: 14.5,
                    color: 'var(--color-on-surface-variant)',
                  }}
                >
                  {state.message}
                </p>
              </div>
            </>
          )}

          {state.kind === 'loaded' && !state.preview.valid && (
            <>
              <div className="status-icon-circle status-icon-warn">
                <AlertTriangle size={28} />
              </div>
              <div>
                <h1 style={{ margin: 0, fontSize: 21, fontWeight: 800 }}>
                  {state.preview.group_name}
                </h1>
                <p
                  style={{
                    margin: '8px 0 0',
                    fontSize: 14.5,
                    color: 'var(--color-on-surface-variant)',
                  }}
                >
                  {formatInvalidReason(state.preview.reason)}
                </p>
              </div>
            </>
          )}

          {state.kind === 'loaded' && state.preview.valid && (() => {
            const isSpectatorInvite = state.preview.role === 'spectator';
            return (
              <>
                <div
                  className={`status-icon-circle ${
                    isSpectatorInvite ? 'status-icon-spectator' : 'status-icon-success'
                  }`}
                >
                  {isSpectatorInvite ? <Eye size={28} /> : <Users size={28} />}
                </div>
                <div>
                  <div
                    style={{
                      fontSize: 13,
                      fontWeight: 600,
                      color: isSpectatorInvite ? 'var(--spectator-fg)' : 'var(--color-primary)',
                      textTransform: 'uppercase',
                      letterSpacing: '0.04em',
                    }}
                  >
                    {isSpectatorInvite ? 'Spectator Invite' : "You're Invited"}
                  </div>
                  <h1 style={{ margin: '4px 0 0', fontSize: 24, fontWeight: 800 }}>
                    {state.preview.group_name}
                  </h1>
                  <p
                    style={{
                      margin: '8px 0 0',
                      fontSize: 14.5,
                      color: 'var(--color-on-surface-variant)',
                    }}
                  >
                    {isSpectatorInvite
                      ? `Watch ${state.preview.group_name}'s daily prayers and monthly progress — read-only, no prayer logging needed.`
                      : 'Join this Salawat group to track daily prayers together and compete on the monthly leaderboard.'}
                  </p>
                </div>

                {currentUser ? (
                  <button
                    type="button"
                    className="btn btn-primary btn-full btn-pill"
                    disabled={isLoading}
                    onClick={() => void joinInviteInput(state.preview.code)}
                  >
                    {isLoading ? (
                      <span className="spinner spinner-sm" />
                    ) : isSpectatorInvite ? (
                      <Eye size={18} />
                    ) : (
                      <CheckCircle2 size={18} />
                    )}
                    {isSpectatorInvite
                      ? `Watch ${state.preview.group_name}`
                      : `Join ${state.preview.group_name}`}
                  </button>
                ) : (
                  <button
                    type="button"
                    className="btn btn-primary btn-full btn-pill"
                    onClick={handleSignInToJoin}
                  >
                    {isSpectatorInvite
                      ? `Sign in to Watch ${state.preview.group_name}`
                      : `Sign in to Join ${state.preview.group_name}`}
                  </button>
                )}
              </>
            );
          })()}

          {platform.isAndroid && (
            <a href={androidAppLink} className="btn btn-secondary btn-full btn-pill">
              <Smartphone size={17} />
              Open in Android App
            </a>
          )}

          <button
            type="button"
            className="btn btn-ghost btn-sm"
            onClick={dismissJoinRoute}
          >
            Back to Salawat
          </button>
        </div>
      </div>
    </div>
  );
};
