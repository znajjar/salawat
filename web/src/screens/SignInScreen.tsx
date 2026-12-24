import React, { useEffect, useMemo, useRef, useState } from 'react';
import {
  Clock,
  ExternalLink,
  Eye,
  Globe2,
  LogIn,
  RefreshCw,
  Settings,
  Sliders,
  Trophy,
  X,
} from 'lucide-react';
import { InstallBanner, ThemeModal } from '../components/ui';
import {
  PREPARED_HANDOFF_LAUNCH_GUARD_MS,
  getPreparedHandoffTimerPlan,
  isPreparedHandoffUsable,
  normalizeAuthConfig,
  type HandoffStartResult,
} from '../lib/auth';
import {
  buildGoogleHandoffUrl,
  renderGoogleSignInButton,
  startGoogleRedirectSignIn,
} from '../lib/googleAuth';
import { useApp } from '../state/AppContext';
import type { InvitePreviewResponse } from '../types/api';
import './EntryScreens.css';

export const SignInScreen: React.FC = () => {
  const {
    api,
    platform,
    serverConfig,
    pendingInviteCode,
    setPendingInviteCode,
    isLoading,
    isOnline,
    themeMode,
    resolvedTheme,
    setThemeMode,
    timeFormatMode,
    resolvedTimeFormat,
    setTimeFormatMode,
    showToast,
    openInstallGuide,
    swNeedRefresh,
    applySwUpdate,
    dismissSwUpdate,
    refreshConfig,
    startOidcSignIn,
    signInWithGoogleIdToken,
    signInDev,
    prepareStandaloneHandoff,
    activateStandaloneHandoff,
    startStandaloneHandoff,
    cancelStandaloneHandoff,
    handoffSession,
  } = useApp();

  const [devName, setDevName] = useState('');
  const [devEmail, setDevEmail] = useState('');
  const [themeOpen, setThemeOpen] = useState(false);
  const [invitePreview, setInvitePreview] = useState<InvitePreviewResponse | null>(null);
  const [gisFailed, setGisFailed] = useState(false);
  const [handoffUrl, setHandoffUrl] = useState<string | null>(null);
  const [preparedHandoff, setPreparedHandoff] = useState<HandoffStartResult | null>(null);
  const [prepareEpoch, setPrepareEpoch] = useState(0);

  const gisHostRef = useRef<HTMLDivElement | null>(null);
  const preparedHandoffRef = useRef<HandoffStartResult | null>(null);
  preparedHandoffRef.current = preparedHandoff;
  const activatingHandoffIdRef = useRef<string | null>(null);
  const prepareInFlightRef = useRef(false);
  const prepareRequestIdRef = useRef(0);

  const authConfig = useMemo(
    () => (serverConfig ? normalizeAuthConfig(serverConfig) : null),
    [serverConfig]
  );

  const isOidcMode = authConfig?.mode === 'oidc';
  const providerName = authConfig?.provider_name?.trim() || 'Account';
  const googleClientId =
    authConfig?.google_client_id?.trim() || serverConfig?.google_client_id?.trim() || '';
  const builtinGoogleEnabled = Boolean(
    authConfig && authConfig.mode === 'builtin' && authConfig.features.builtin_google && googleClientId
  );
  const devAuthEnabled = Boolean(
    authConfig ? authConfig.features.dev_auth : serverConfig?.dev_auth_enabled
  );
  const isIosStandalone = platform.isIOS && platform.isStandalone;
  const useExternalPwaHandoff = Boolean(
    isOidcMode && isIosStandalone && authConfig?.features.pwa_handoff
  );
  const useBuiltinGoogleHandoff = Boolean(
    !isOidcMode && isIosStandalone && builtinGoogleEnabled
  );
  const standaloneHandoffProvider: 'oidc' | 'builtin' | null = useExternalPwaHandoff
    ? 'oidc'
    : useBuiltinGoogleHandoff
      ? 'builtin'
      : null;

  // Fetch invite preview if a pending invite code is waiting
  useEffect(() => {
    if (!pendingInviteCode) {
      setInvitePreview(null);
      return;
    }
    let cancelled = false;
    api
      .previewInvite(pendingInviteCode)
      .then((res) => {
        if (!cancelled) setInvitePreview(res);
      })
      .catch(() => {
        if (!cancelled) setInvitePreview(null);
      });
    return () => {
      cancelled = true;
    };
  }, [api, pendingInviteCode]);

  // Restore handoff launch URL if a pending handoff session was restored from storage
  useEffect(() => {
    if (handoffSession && !handoffUrl) {
      if (handoffSession.loginUrl) {
        setHandoffUrl(handoffSession.loginUrl);
      } else if (handoffSession.provider === 'builtin' && googleClientId) {
        setHandoffUrl(buildGoogleHandoffUrl(googleClientId, handoffSession.handoffId));
      }
    } else if (!handoffSession) {
      activatingHandoffIdRef.current = null;
      if (handoffUrl) {
        setHandoffUrl(null);
      }
    }
  }, [googleClientId, handoffSession, handoffUrl]);

  // Lazily pre-prepare a pending handoff URL on iOS/iPadOS standalone PWAs so Tap #1
  // opens Safari / SFSafariViewController synchronously via a native <a target="_blank">
  // (immune to WebKit's async popup blocker). Polling only starts once clicked.
  useEffect(() => {
    if (!standaloneHandoffProvider || handoffSession || !isOnline || !serverConfig) {
      prepareRequestIdRef.current += 1;
      prepareInFlightRef.current = false;
      setPreparedHandoff(null);
      return;
    }

    let cancelled = false;
    let refreshTimer: number | null = null;

    const scheduleTimer = (session: HandoffStartResult) => {
      if (refreshTimer !== null) {
        window.clearTimeout(refreshTimer);
        refreshTimer = null;
      }
      const plan = getPreparedHandoffTimerPlan(session);
      if (plan.action === 'none') return;

      refreshTimer = window.setTimeout(() => {
        if (cancelled) return;
        if (plan.action === 'expire-only' || document.hidden) {
          // Do not churn background POST /api/handoff requests while hidden or on short TTLs;
          // foreground resume or tap fallback will fetch cleanly when needed.
          setPreparedHandoff(null);
          return;
        }
        setPrepareEpoch((n) => n + 1);
      }, plan.delayMs);
    };

    const existing = preparedHandoffRef.current;
    if (isPreparedHandoffUsable(existing, standaloneHandoffProvider)) {
      prepareInFlightRef.current = false;
      scheduleTimer(existing!);
    } else {
      const requestId = ++prepareRequestIdRef.current;
      prepareInFlightRef.current = true;
      void prepareStandaloneHandoff()
        .then((session) => {
          if (cancelled || prepareRequestIdRef.current !== requestId) return;
          if (
            session &&
            isPreparedHandoffUsable(
              session,
              standaloneHandoffProvider,
              Date.now(),
              PREPARED_HANDOFF_LAUNCH_GUARD_MS
            )
          ) {
            setPreparedHandoff(session);
            scheduleTimer(session);
          } else {
            setPreparedHandoff(null);
          }
        })
        .finally(() => {
          if (prepareRequestIdRef.current === requestId) {
            prepareInFlightRef.current = false;
          }
        });
    }

    const handleResume = () => {
      if (document.hidden || cancelled || prepareInFlightRef.current) return;
      if (!isPreparedHandoffUsable(preparedHandoffRef.current, standaloneHandoffProvider)) {
        prepareInFlightRef.current = true;
        setPreparedHandoff(null);
        setPrepareEpoch((n) => n + 1);
      }
    };

    document.addEventListener('visibilitychange', handleResume);
    window.addEventListener('focus', handleResume);

    return () => {
      cancelled = true;
      if (refreshTimer !== null) {
        window.clearTimeout(refreshTimer);
      }
      document.removeEventListener('visibilitychange', handleResume);
      window.removeEventListener('focus', handleResume);
    };
  }, [
    handoffSession,
    isOnline,
    prepareEpoch,
    prepareStandaloneHandoff,
    serverConfig,
    standaloneHandoffProvider,
  ]);

  // Render Google Identity Services button ONLY in built-in Google mode on non-standalone browsers
  useEffect(() => {
    if (isOidcMode || isIosStandalone || !builtinGoogleEnabled || !googleClientId) return;
    const host = gisHostRef.current;
    if (!host) return;

    let cancelled = false;
    setGisFailed(false);

    renderGoogleSignInButton(
      host,
      googleClientId,
      (idToken) => {
        if (!cancelled) {
          void signInWithGoogleIdToken(idToken);
        }
      },
      {
        theme: resolvedTheme === 'dark' ? 'filled_black' : 'outline',
        width: host.clientWidth || 320,
      }
    ).catch(() => {
      if (!cancelled) setGisFailed(true);
    });

    return () => {
      cancelled = true;
    };
  }, [
    builtinGoogleEnabled,
    googleClientId,
    isIosStandalone,
    isOidcMode,
    resolvedTheme,
    signInWithGoogleIdToken,
  ]);

  const handleStandaloneHandoffClick = async () => {
    const started = await startStandaloneHandoff();
    if (!started) return;
    setPreparedHandoff(null);
    setHandoffUrl(started.url);
    window.open(started.url, '_blank', 'noopener,noreferrer');
  };

  const handlePreparedHandoffClick = (e: React.MouseEvent<HTMLAnchorElement>) => {
    const session = preparedHandoffRef.current;
    if (!session || isLoading) {
      e.preventDefault();
      return;
    }
    if (activatingHandoffIdRef.current === session.handoffId) {
      e.preventDefault();
      return;
    }
    // Guard against tapping an almost-expired link (e.g. device just woke from sleep)
    if (Date.now() >= session.expiresAtMs - PREPARED_HANDOFF_LAUNCH_GUARD_MS) {
      e.preventDefault();
      setPreparedHandoff(null);
      void handleStandaloneHandoffClick();
      return;
    }

    activatingHandoffIdRef.current = session.handoffId;
    // Persist to localStorage synchronously inside the user gesture and defer unmounting
    // this <a> by one tick so WebKit never cancels the native target="_blank" navigation.
    activateStandaloneHandoff(session, { deferStateUpdate: true });
  };

  const handleInWindowOidcSignIn = () => {
    cancelStandaloneHandoff();
    void startOidcSignIn();
  };

  const handleDevSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    await signInDev(devName, devEmail.trim() || null);
  };

  const readyPreparedHandoff =
    standaloneHandoffProvider &&
    isPreparedHandoffUsable(
      preparedHandoff,
      standaloneHandoffProvider,
      Date.now(),
      PREPARED_HANDOFF_LAUNCH_GUARD_MS
    )
      ? preparedHandoff
      : null;

  const activeHandoffUrl =
    handoffUrl ||
    handoffSession?.loginUrl ||
    (handoffSession && handoffSession.provider === 'builtin' && googleClientId
      ? buildGoogleHandoffUrl(googleClientId, handoffSession.handoffId)
      : null);

  const handoffProviderLabel = isOidcMode ? providerName : 'Google';

  return (
    <div className="entry-page entry-page-signin">
      <div className="signin-wrapper">
        {/* Top bar */}
        <header className="entry-topbar">
          <div className="entry-brand-row signin-mobile-brand">
            <img src="/icons/icon-192.png" alt="Salawat" className="entry-brand-icon" />
            <h1 className="entry-brand-title">Salawat</h1>
          </div>
          <div style={{ marginLeft: 'auto' }}>
            <button
              type="button"
              className="icon-btn"
              onClick={() => setThemeOpen(true)}
              aria-label="App settings"
              title="Appearance"
            >
              <Settings size={21} />
            </button>
          </div>
        </header>

        <p
          className="signin-mobile-brand text-muted"
          style={{ margin: '-6px 0 0', fontSize: 15.5 }}
        >
          Pray on time with your siblings and track your monthly score.
        </p>

        {swNeedRefresh && (
          <div className="status-banner status-banner-update" role="status" style={{ marginBottom: 0 }}>
            <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
              <RefreshCw size={16} />
              <span>A new version of Salawat is available.</span>
            </div>
            <div style={{ display: 'flex', gap: 6 }}>
              <button
                type="button"
                className="btn btn-primary btn-sm btn-pill"
                onClick={() => void applySwUpdate()}
              >
                Reload
              </button>
              <button
                type="button"
                className="btn btn-ghost btn-sm"
                onClick={dismissSwUpdate}
              >
                Later
              </button>
            </div>
          </div>
        )}

        <InstallBanner onOpenGuide={openInstallGuide} onNotify={showToast} />

        <div className="signin-grid">
          {/* Desktop / iPad Landscape Hero Brand Card */}
          <section className="signin-hero-desktop" aria-label="About Salawat">
            <div className="entry-brand-row">
              <img
                src="/icons/icon-192.png"
                alt="Salawat"
                width={60}
                height={60}
                style={{ borderRadius: 15, boxShadow: 'var(--shadow-sm)' }}
              />
              <div>
                <h1 className="entry-brand-title" style={{ fontSize: 34 }}>
                  Salawat
                </h1>
                <span className="field-hint">Family Prayer Accountability</span>
              </div>
            </div>

            <p style={{ margin: '4px 0 0', fontSize: 16, color: 'var(--color-on-surface-variant)' }}>
              Pray on time with your siblings and track your monthly score.
            </p>

            <div className="signin-feature-list">
              <div className="signin-feature-item">
                <div className="signin-feature-icon">
                  <Globe2 size={19} />
                </div>
                <div>
                  <div style={{ fontWeight: 700, fontSize: 14.5 }}>Per-City Prayer Times</div>
                  <div className="field-hint">
                    146 offline cities &amp; 13 calculation methods — siblings in different timezones
                    compete fairly on their own local windows.
                  </div>
                </div>
              </div>

              <div className="signin-feature-item">
                <div className="signin-feature-icon">
                  <Sliders size={19} />
                </div>
                <div>
                  <div style={{ fontWeight: 700, fontSize: 14.5 }}>Custom Scoring Curves</div>
                  <div className="field-hint">
                    Reward praying early with Linear, Power, Stepped, or Flat decay curves and
                    configurable grace periods.
                  </div>
                </div>
              </div>

              <div className="signin-feature-item">
                <div className="signin-feature-icon">
                  <Trophy size={19} />
                </div>
                <div>
                  <div style={{ fontWeight: 700, fontSize: 14.5 }}>Monthly Leaderboards</div>
                  <div className="field-hint">
                    Track on-time streaks, per-prayer totals, and crown a monthly winner together.
                  </div>
                </div>
              </div>
            </div>
          </section>

          {/* Auth Column */}
          <div className="signin-auth-col">
            {pendingInviteCode && (() => {
              const isSpectatorInvite = Boolean(
                invitePreview?.valid && invitePreview.role === 'spectator'
              );
              return (
                <div className="card-secondary" role="status">
                  <div
                    style={{
                      display: 'flex',
                      alignItems: 'flex-start',
                      justifyContent: 'space-between',
                      gap: 10,
                    }}
                  >
                    <div style={{ display: 'flex', flexDirection: 'column', gap: 4 }}>
                      {isSpectatorInvite && (
                        <span
                          className="badge badge-spectator"
                          style={{ alignSelf: 'flex-start', fontSize: 11.5, marginBottom: 2 }}
                        >
                          <Eye size={12} aria-hidden="true" />
                          Spectator Invite
                        </span>
                      )}
                      <div style={{ fontWeight: 700, fontSize: 15 }}>
                        {invitePreview?.valid
                          ? isSpectatorInvite
                            ? `Invited to watch "${invitePreview.group_name}" as a Spectator`
                            : `Invited to "${invitePreview.group_name}"`
                          : `Invite code ready: ${pendingInviteCode}`}
                      </div>
                      <div style={{ fontSize: 13.5, opacity: 0.9 }}>
                        {isSpectatorInvite
                          ? "Sign in below to watch daily prayers and monthly progress — read-only, no prayer logging needed."
                          : 'Sign in below and you will automatically join the group.'}
                      </div>
                      <span
                        className="font-mono"
                        style={{
                          fontSize: 12,
                          fontWeight: 700,
                          marginTop: 2,
                          opacity: 0.85,
                        }}
                      >
                        Code: {pendingInviteCode}
                      </span>
                    </div>
                    <button
                      type="button"
                      className="icon-btn"
                      onClick={() => setPendingInviteCode(null)}
                      aria-label="Clear pending invite"
                      style={{ color: 'inherit' }}
                    >
                      <X size={18} />
                    </button>
                  </div>
                </div>
              );
            })()}

            {/* Primary Sign In Card */}
            <section className="card" style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
              <div>
                <h2 style={{ margin: 0, fontSize: 19, fontWeight: 700 }}>Sign In</h2>
                <p className="field-hint" style={{ margin: '4px 0 0' }}>
                  {invitePreview?.valid && invitePreview.role === 'spectator'
                    ? `Sign in to watch "${invitePreview.group_name}" in a simple, read-only view.`
                    : isOidcMode
                      ? 'Sign in to sync your prayers across iPhone, iPad, and Android.'
                      : 'Use your Google account to sync your prayers across iPhone, iPad, and Android.'}
                </p>
              </div>

              {!serverConfig || !authConfig ? (
                <div style={{ display: 'flex', flexDirection: 'column', gap: 10 }}>
                  <p className="field-hint" style={{ margin: 0 }}>
                    Connecting to the Salawat server…
                  </p>
                  <button
                    type="button"
                    className="btn btn-secondary btn-full"
                    onClick={() => void refreshConfig()}
                    disabled={isLoading}
                  >
                    <RefreshCw size={16} />
                    Retry Server Connection
                  </button>
                </div>
              ) : isOidcMode ? (
                !authConfig.features.pkce_web && !useExternalPwaHandoff ? (
                  <p className="field-hint" style={{ margin: 0 }}>
                    External sign-in is not fully configured on this server.
                    {devAuthEnabled ? ' Use Dev Sign-In below for testing.' : ''}
                  </p>
                ) : useExternalPwaHandoff ? (
                  handoffSession ? (
                    <div className="handoff-box" role="status">
                      <div style={{ display: 'flex', alignItems: 'center', gap: 10 }}>
                        <span className="spinner spinner-sm" aria-hidden="true" />
                        <div style={{ fontWeight: 700, fontSize: 14.5 }}>
                          Waiting for {handoffProviderLabel} Sign-In…
                        </div>
                      </div>
                      <p
                        style={{
                          margin: 0,
                          fontSize: 13.5,
                          color: 'var(--color-on-surface-variant)',
                        }}
                      >
                        Finish signing in with {handoffProviderLabel} in the browser window, then
                        tap <strong>Done</strong> — or switch back to <strong>Salawat</strong>.
                      </p>
                      <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
                        {activeHandoffUrl && (
                          <a
                            href={activeHandoffUrl}
                            target="_blank"
                            rel="noopener noreferrer"
                            className="btn btn-primary btn-full btn-pill"
                          >
                            <ExternalLink size={16} />
                            Continue Sign-In
                          </a>
                        )}
                        <button
                          type="button"
                          className="btn btn-ghost btn-full btn-sm"
                          onClick={cancelStandaloneHandoff}
                        >
                          Cancel
                        </button>
                        {authConfig.features.pkce_web && (
                          <button
                            type="button"
                            className="btn btn-ghost btn-full btn-sm"
                            onClick={handleInWindowOidcSignIn}
                            disabled={isLoading}
                          >
                            Sign in in this window instead
                          </button>
                        )}
                      </div>
                    </div>
                  ) : (
                    <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
                      {readyPreparedHandoff && !isLoading ? (
                        <a
                          href={readyPreparedHandoff.loginUrl}
                          target="_blank"
                          rel="noopener noreferrer"
                          className="btn btn-primary btn-full btn-pill"
                          onClick={handlePreparedHandoffClick}
                        >
                          <LogIn size={17} />
                          Sign in with {providerName}
                        </a>
                      ) : (
                        <button
                          type="button"
                          className="btn btn-primary btn-full btn-pill"
                          onClick={() => void handleStandaloneHandoffClick()}
                          disabled={isLoading}
                        >
                          {isLoading ? <span className="spinner spinner-sm" /> : <LogIn size={17} />}
                          Sign in with {providerName}
                        </button>
                      )}
                      <span className="field-hint" style={{ textAlign: 'center' }}>
                        Opens {providerName} securely in your browser and returns you to Salawat.
                      </span>
                      {authConfig.features.pkce_web && (
                        <button
                          type="button"
                          className="btn btn-ghost btn-sm btn-full"
                          onClick={handleInWindowOidcSignIn}
                          disabled={isLoading}
                        >
                          Sign in in this window instead
                        </button>
                      )}
                    </div>
                  )
                ) : (
                  <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
                    <button
                      type="button"
                      className="btn btn-primary btn-full btn-pill"
                      onClick={() => void startOidcSignIn()}
                      disabled={isLoading}
                    >
                      {isLoading ? <span className="spinner spinner-sm" /> : <LogIn size={17} />}
                      Sign in with {providerName}
                    </button>
                  </div>
                )
              ) : !builtinGoogleEnabled ? (
                <p className="field-hint" style={{ margin: 0 }}>
                  Google Sign-In is not configured on this server (
                  <code className="font-mono">GOOGLE_CLIENT_ID</code> is empty).
                  {devAuthEnabled ? ' Use Dev Sign-In below for testing.' : ''}
                </p>
              ) : isIosStandalone ? (
                handoffSession ? (
                  <div className="handoff-box" role="status">
                    <div style={{ display: 'flex', alignItems: 'center', gap: 10 }}>
                      <span className="spinner spinner-sm" aria-hidden="true" />
                      <div style={{ fontWeight: 700, fontSize: 14.5 }}>
                        Waiting for Google Sign-In…
                      </div>
                    </div>
                    <p style={{ margin: 0, fontSize: 13.5, color: 'var(--color-on-surface-variant)' }}>
                      Finish signing in with Google in the browser window, then tap{' '}
                      <strong>Done</strong> — or switch back to <strong>Salawat</strong>.
                    </p>
                    <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
                      {activeHandoffUrl && (
                        <a
                          href={activeHandoffUrl}
                          target="_blank"
                          rel="noopener noreferrer"
                          className="btn btn-primary btn-full btn-pill"
                        >
                          <ExternalLink size={16} />
                          Continue Sign-In
                        </a>
                      )}
                      <button
                        type="button"
                        className="btn btn-ghost btn-full btn-sm"
                        onClick={cancelStandaloneHandoff}
                      >
                        Cancel
                      </button>
                    </div>
                  </div>
                ) : (
                  <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
                    {readyPreparedHandoff && !isLoading ? (
                      <a
                        href={readyPreparedHandoff.loginUrl}
                        target="_blank"
                        rel="noopener noreferrer"
                        className="btn btn-primary btn-full btn-pill"
                        onClick={handlePreparedHandoffClick}
                      >
                        Sign in with Google
                      </a>
                    ) : (
                      <button
                        type="button"
                        className="btn btn-primary btn-full btn-pill"
                        onClick={() => void handleStandaloneHandoffClick()}
                        disabled={isLoading}
                      >
                        {isLoading ? <span className="spinner spinner-sm" /> : null}
                        Sign in with Google
                      </button>
                    )}
                    <span className="field-hint" style={{ textAlign: 'center' }}>
                      Opens Google securely in your browser and returns you to Salawat.
                    </span>
                  </div>
                )
              ) : (
                <div style={{ display: 'flex', flexDirection: 'column', gap: 10 }}>
                  {!gisFailed ? (
                    <div ref={gisHostRef} className="gis-button-host" />
                  ) : (
                    <button
                      type="button"
                      className="btn btn-primary btn-full btn-pill"
                      disabled={isLoading}
                      onClick={() => startGoogleRedirectSignIn(googleClientId)}
                    >
                      Sign in with Google
                    </button>
                  )}

                  {!gisFailed && (
                    <button
                      type="button"
                      className="btn btn-ghost btn-sm btn-full"
                      disabled={isLoading}
                      onClick={() => startGoogleRedirectSignIn(googleClientId)}
                    >
                      Trouble with popup? Sign in via redirect
                    </button>
                  )}
                </div>
              )}

              {isLoading && !handoffSession && (
                <div style={{ display: 'flex', justifyContent: 'center', paddingTop: 4 }}>
                  <span className="spinner" aria-label="Signing in" />
                </div>
              )}
            </section>

            {/* Dev Sign-In Card (only when ALLOW_DEV_AUTH=true on backend) */}
            {devAuthEnabled && (
              <section className="card-subtle">
                <form
                  onSubmit={handleDevSubmit}
                  style={{ display: 'flex', flexDirection: 'column', gap: 12 }}
                >
                  <div>
                    <h2 style={{ margin: 0, fontSize: 17, fontWeight: 700 }}>
                      Dev Sign-In
                    </h2>
                    <p className="field-hint" style={{ margin: '3px 0 0' }}>
                      Enabled on your backend via <code className="font-mono">ALLOW_DEV_AUTH=true</code>{' '}
                      for quick local or family testing.
                    </p>
                  </div>

                  <label className="field">
                    <span className="field-label">Display Name</span>
                    <input
                      type="text"
                      className="input"
                      value={devName}
                      onChange={(e) => setDevName(e.target.value)}
                      placeholder="Your name"
                      autoComplete="name"
                      required
                    />
                  </label>

                  <label className="field">
                    <span className="field-label">Email (optional, keeps identity consistent)</span>
                    <input
                      type="email"
                      className="input"
                      value={devEmail}
                      onChange={(e) => setDevEmail(e.target.value)}
                      placeholder="name@example.com"
                      autoComplete="email"
                    />
                  </label>

                  <button
                    type="submit"
                    className="btn btn-secondary btn-full btn-pill"
                    disabled={isLoading || !devName.trim()}
                  >
                    <Clock size={16} />
                    Continue with Dev Account
                  </button>
                </form>
              </section>
            )}
          </div>
        </div>
      </div>

      <ThemeModal
        open={themeOpen}
        themeMode={themeMode}
        resolvedTheme={resolvedTheme}
        onThemeModeChanged={setThemeMode}
        timeFormatMode={timeFormatMode}
        resolvedTimeFormat={resolvedTimeFormat}
        onTimeFormatModeChanged={setTimeFormatMode}
        onClose={() => setThemeOpen(false)}
      />
    </div>
  );
};
