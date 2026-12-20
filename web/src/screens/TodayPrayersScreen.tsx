import React, { useEffect, useMemo, useState } from 'react';
import {
  Calendar,
  CheckCircle2,
  ChevronLeft,
  ChevronRight,
  Clock,
  MapPin,
  RefreshCw,
  Trash2,
} from 'lucide-react';
import {
  DayLandscapeBanner,
  LocationEditor,
  SheetModal,
  UserAvatar,
  parseCoordinateInput,
} from '../components/ui';
import {
  buildPrayedAtIso,
  evaluatePrayerLogTiming,
  formatDateHeading,
  formatElapsedAfterStart,
  formatHourMinute,
  formatTimeInTimezone,
  getActivePrayerWindow,
  getTimePartsInTimezone,
  getTodayInTimezone,
  hour12To24,
  hour24To12,
} from '../lib/prayerTime';
import {
  DEFAULT_CITY,
  WORLD_CITIES,
  findMatchingCity,
  getCalculationMethodMeta,
  getCityDisplayName,
  getDeviceTimezone,
  getMadhabMeta,
  suggestedMethodForCountry,
} from '../lib/worldCities';
import { useApp } from '../state/AppContext';
import {
  PRAYER_LABELS,
  type CalculationMethod,
  type Madhab,
  type PrayerWindowDto,
} from '../types/api';
import './TodayPrayersScreen.css';

const HOURS = Array.from({ length: 24 }, (_, i) => i);
const HOURS_12 = Array.from({ length: 12 }, (_, i) => i + 1);
const MINUTES = Array.from({ length: 60 }, (_, i) => i);

function pad2(n: number): string {
  return String(n).padStart(2, '0');
}

function validateCoordinates(lat: number | null, lon: number | null, tz: string): string | null {
  if (lat === null || lat < -90 || lat > 90) {
    return 'Latitude must be a valid number between -90 and 90.';
  }
  if (lon === null || lon < -180 || lon > 180) {
    return 'Longitude must be a valid number between -180 and 180.';
  }
  if (!tz.trim()) {
    return 'Please choose an IANA timezone.';
  }
  return null;
}

export const TodayPrayersScreen: React.FC = () => {
  const {
    currentUser,
    myLocation,
    selectedDate,
    schedule,
    isLoading,
    resolvedTimeFormat,
    changeDate,
    setDate,
    refreshSchedule,
    logPrayerNow,
    logPrayerAtLocalTime,
    deletePrayerLog,
    saveMyLocation,
    openAvatarStudio,
    selectTab,
    pendingTimePickerRequest,
    consumePendingTimePickerRequest,
  } = useApp();

  const use24Hour = resolvedTimeFormat === '24h';
  const [pickerTarget, setPickerTarget] = useState<PrayerWindowDto | null>(null);
  const [nowMs, setNowMs] = useState<number>(() => Date.now());

  // Automatically open the Earlier Time picker when launched from a notification action.
  useEffect(() => {
    if (!pendingTimePickerRequest || !schedule || !schedule.location_configured) return;
    if (
      pendingTimePickerRequest.prayerDate &&
      schedule.date !== pendingTimePickerRequest.prayerDate
    ) {
      return;
    }
    const match = schedule.prayers.find((p) => p.prayer === pendingTimePickerRequest.prayer);
    if (match) {
      setPickerTarget(match);
    }
    consumePendingTimePickerRequest();
  }, [consumePendingTimePickerRequest, pendingTimePickerRequest, schedule]);

  // Live 30s ticker for active prayer window & countdown
  useEffect(() => {
    const tick = () => setNowMs(Date.now());
    const id = window.setInterval(tick, 30_000);
    const onVis = () => {
      if (!document.hidden) tick();
    };
    document.addEventListener('visibilitychange', onVis);
    return () => {
      window.clearInterval(id);
      document.removeEventListener('visibilitychange', onVis);
    };
  }, []);

  const locationConfigured = Boolean(schedule?.location_configured ?? myLocation);

  // Keyboard shortcuts [ / ] for previous / next day
  useEffect(() => {
    if (pickerTarget || !locationConfigured) return;
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.metaKey || e.ctrlKey || e.altKey) return;
      const target = e.target as HTMLElement | null;
      if (
        target &&
        (target.tagName === 'INPUT' ||
          target.tagName === 'TEXTAREA' ||
          target.tagName === 'SELECT' ||
          target.isContentEditable)
      ) {
        return;
      }
      if (e.key === '[') changeDate(-1);
      else if (e.key === ']') changeDate(1);
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [changeDate, locationConfigured, pickerTarget]);

  const effectiveLocation = schedule?.location ?? myLocation;
  const effectiveTz = schedule?.timezone || effectiveLocation?.timezone || getDeviceTimezone();
  const todayInTz = useMemo(
    () => getTodayInTimezone(effectiveTz, new Date(nowMs)),
    [effectiveTz, nowMs]
  );
  const isToday = selectedDate === todayInTz;

  const completedCount = useMemo(
    () => schedule?.prayers.filter((p) => p.log !== null).length ?? 0,
    [schedule]
  );
  const onTimeCount = useMemo(
    () => schedule?.prayers.filter((p) => p.log !== null && !p.log.is_late).length ?? 0,
    [schedule]
  );
  const lateCount = useMemo(
    () => schedule?.prayers.filter((p) => p.log !== null && p.log.is_late).length ?? 0,
    [schedule]
  );

  const activeWindow = useMemo(() => {
    if (!schedule || !schedule.location_configured || !isToday) {
      return {
        active: null,
        next: null,
        remainingMs: null,
        elapsedProgress: null,
        remainingLabel: null,
      };
    }
    return getActivePrayerWindow(schedule.prayers, nowMs);
  }, [isToday, nowMs, schedule]);

  const heroStatusPill = useMemo(() => {
    if (!isToday) return formatDateHeading(selectedDate);
    if (activeWindow.active && activeWindow.remainingLabel) {
      return `${PRAYER_LABELS[activeWindow.active.prayer]} • ${activeWindow.remainingLabel} left`;
    }
    if (!activeWindow.active && activeWindow.next && activeWindow.remainingLabel) {
      return `Next: ${PRAYER_LABELS[activeWindow.next.prayer]} in ${activeWindow.remainingLabel}`;
    }
    return completedCount === 5 ? 'All 5 prayers logged' : null;
  }, [activeWindow, completedCount, isToday, selectedDate]);

  const matchedCity = useMemo(() => {
    if (!effectiveLocation) return null;
    return findMatchingCity(
      effectiveLocation.latitude,
      effectiveLocation.longitude,
      effectiveLocation.timezone
    );
  }, [effectiveLocation]);

  const methodMeta = effectiveLocation
    ? getCalculationMethodMeta(effectiveLocation.calculation_method)
    : null;
  const madhabMeta = effectiveLocation ? getMadhabMeta(effectiveLocation.madhab) : null;

  const headerLocationLabel = effectiveLocation
    ? matchedCity
      ? `${getCityDisplayName(matchedCity)} · ${methodMeta?.label ?? ''}`
      : `${effectiveTz} · ${methodMeta?.label ?? ''}`
    : 'Set your prayer location to start tracking';

  // Progress ring geometry
  const ringRadius = 34;
  const ringCircumference = 2 * Math.PI * ringRadius;
  const ringOffset = ringCircumference * (1 - completedCount / 5);

  const progressSubline =
    completedCount === 0
      ? 'Log each prayer as you pray'
      : lateCount > 0
        ? `${onTimeCount} on time · ${lateCount} late`
        : completedCount === 5
          ? 'All 5 prayers on time'
          : `${onTimeCount} on time`;

  return (
    <div className="today-root">
      {/* Screen Header */}
      <header className="today-header">
        <div style={{ minWidth: 0, flex: 1 }}>
          <h1 className="today-header-title truncate">Today</h1>
          <p className="today-header-subtitle truncate">{headerLocationLabel}</p>
        </div>

        <div style={{ display: 'flex', alignItems: 'center', gap: 6, flexShrink: 0 }}>
          <button
            type="button"
            className="icon-btn"
            onClick={() => void refreshSchedule()}
            disabled={isLoading}
            aria-label="Refresh schedule"
            title="Refresh schedule"
          >
            <RefreshCw size={20} className={isLoading ? 'icon-spinning' : ''} />
          </button>
          {currentUser && (
            <UserAvatar
              displayName={currentUser.display_name}
              avatarUrl={currentUser.avatar_url}
              size={42}
              showEditBadge
              borderVariant="primary"
              onClick={openAvatarStudio}
            />
          )}
        </div>
      </header>

      {/* Inline Location Onboarding when user hasn't set a location yet */}
      {!schedule && !myLocation ? (
        <div
          className="card"
          style={{
            display: 'flex',
            alignItems: 'center',
            gap: 12,
            padding: 20,
          }}
        >
          <span className="spinner spinner-sm" aria-hidden="true" />
          <span className="text-muted">Loading prayer schedule…</span>
        </div>
      ) : schedule && !schedule.location_configured ? (
        <InlineLocationSetupCard isLoading={isLoading} onSave={saveMyLocation} />
      ) : (
        <div className="today-layout">
          {/* Primary Column */}
          <div className="today-primary">
            {/* Date Switcher Card */}
            <div className="card date-switcher">
              <button
                type="button"
                className="btn btn-ghost btn-sm"
                onClick={() => changeDate(-1)}
                aria-label="Previous day"
              >
                <ChevronLeft size={18} />
                Prev
              </button>

              <div className="date-switcher-center">
                <div style={{ fontWeight: 700, fontSize: 16 }}>
                  {formatDateHeading(selectedDate)}
                </div>
                <div
                  style={{
                    display: 'flex',
                    alignItems: 'center',
                    justifyContent: 'center',
                    flexWrap: 'wrap',
                    gap: 6,
                  }}
                >
                  <span
                    className={isToday ? 'text-primary' : 'text-muted'}
                    style={{ fontSize: 12.5, fontWeight: isToday ? 600 : 400 }}
                  >
                    {isToday ? `Today (${effectiveTz})` : effectiveTz}
                  </span>
                  {!isToday && (
                    <button
                      type="button"
                      className="btn btn-tonal btn-pill"
                      onClick={() => setDate(todayInTz)}
                      style={{ minHeight: 26, padding: '0 10px', fontSize: 12 }}
                    >
                      Jump to Today
                    </button>
                  )}
                </div>
              </div>

              <button
                type="button"
                className="btn btn-ghost btn-sm"
                onClick={() => changeDate(1)}
                aria-label="Next day"
              >
                Next
                <ChevronRight size={18} />
              </button>
            </div>

            {/* Dynamic Time-of-Day Landscape Hero Banner */}
            <DayLandscapeBanner
              nowMs={nowMs}
              timezone={effectiveTz}
              prayers={schedule?.prayers}
              completedCount={completedCount}
              onTimeCount={onTimeCount}
              lateCount={lateCount}
              statusPillText={heroStatusPill}
              locationSubtitle={
                methodMeta ? `${effectiveTz} · ${methodMeta.label}` : effectiveTz
              }
              use24Hour={use24Hour}
            />

            {/* Prayer Schedule List */}
            {!schedule ? (
              <div
                className="card"
                style={{
                  display: 'flex',
                  alignItems: 'center',
                  gap: 12,
                  padding: 20,
                }}
              >
                <span className="spinner spinner-sm" aria-hidden="true" />
                <span className="text-muted">Loading prayer schedule…</span>
              </div>
            ) : (
              <div className="prayer-list">
                {schedule.prayers.map((item) => {
                  const isActive = isToday && activeWindow.active?.prayer === item.prayer;
                  return (
                    <PrayerCard
                      key={item.prayer}
                      item={item}
                      timezone={effectiveTz}
                      use24Hour={use24Hour}
                      isToday={isToday}
                      isActive={isActive}
                      remainingLabel={isActive ? activeWindow.remainingLabel : null}
                      elapsedProgress={isActive ? activeWindow.elapsedProgress : null}
                      isLoading={isLoading}
                      onPrayedNow={() => void logPrayerNow(item.prayer)}
                      onPickTime={() => setPickerTarget(item)}
                      onDeleteLog={(logId) => void deletePrayerLog(logId)}
                    />
                  );
                })}
              </div>
            )}
          </div>

          {/* Sticky Companion Rail (iPad Landscape & Desktop >= 1024px) */}
          <aside className="today-rail" aria-label="Today overview">
            {/* Daily Progress Ring Card */}
            <div className="card score-ring-card">
              <svg
                width={84}
                height={84}
                viewBox="0 0 84 84"
                aria-hidden="true"
                style={{ flexShrink: 0 }}
              >
                <circle
                  cx={42}
                  cy={42}
                  r={ringRadius}
                  fill="none"
                  stroke="var(--color-surface-variant)"
                  strokeWidth={7}
                />
                <circle
                  cx={42}
                  cy={42}
                  r={ringRadius}
                  fill="none"
                  stroke="var(--color-primary)"
                  strokeWidth={7}
                  strokeLinecap="round"
                  strokeDasharray={ringCircumference}
                  strokeDashoffset={ringOffset}
                  transform="rotate(-90 42 42)"
                  style={{ transition: 'stroke-dashoffset 0.35s var(--ease-ios)' }}
                />
                <text
                  x="42"
                  y="46"
                  textAnchor="middle"
                  fill="var(--color-on-surface)"
                  fontSize="16"
                  fontWeight="800"
                >
                  {completedCount}/5
                </text>
              </svg>

              <div style={{ minWidth: 0 }}>
                <div className="field-label">Daily Progress</div>
                <div
                  style={{
                    fontSize: 24,
                    fontWeight: 800,
                    color: 'var(--color-primary)',
                    lineHeight: 1.2,
                  }}
                >
                  {completedCount === 5 ? 'All Done' : `${completedCount} of 5`}
                </div>
                <div className="field-hint">{progressSubline}</div>
              </div>
            </div>

            {/* Current / Next Prayer Spotlight Card */}
            <div className="card" style={{ display: 'flex', flexDirection: 'column', gap: 10 }}>
              <div
                style={{
                  display: 'flex',
                  alignItems: 'center',
                  gap: 7,
                  fontWeight: 700,
                  fontSize: 14,
                }}
              >
                <Clock size={16} className="text-primary" />
                <span>
                  {!isToday
                    ? 'Selected Date'
                    : activeWindow.active
                      ? 'Active Prayer Window'
                      : activeWindow.next
                        ? 'Next Prayer'
                        : 'All Windows Passed'}
                </span>
              </div>

              {!isToday ? (
                <>
                  <div style={{ fontSize: 14, color: 'var(--color-on-surface-variant)' }}>
                    Viewing {formatDateHeading(selectedDate)}.
                  </div>
                  <button
                    type="button"
                    className="btn btn-tonal btn-sm btn-pill btn-full"
                    onClick={() => setDate(todayInTz)}
                  >
                    <Calendar size={15} />
                    Jump to Today
                  </button>
                </>
              ) : activeWindow.active ? (
                <>
                  <div
                    style={{
                      display: 'flex',
                      alignItems: 'baseline',
                      justifyContent: 'space-between',
                      gap: 8,
                    }}
                  >
                    <span style={{ fontSize: 21, fontWeight: 800 }}>
                      {PRAYER_LABELS[activeWindow.active.prayer]}
                    </span>
                    {activeWindow.remainingLabel && (
                      <span className="badge badge-primary">
                        {activeWindow.remainingLabel} left
                      </span>
                    )}
                  </div>

                  <div className="font-mono field-hint">
                    {formatTimeInTimezone(activeWindow.active.window_start, effectiveTz, use24Hour)} –{' '}
                    {formatTimeInTimezone(activeWindow.active.window_end, effectiveTz, use24Hour)}
                  </div>

                  {activeWindow.elapsedProgress !== null && (
                    <div className="prayer-window-bar">
                      <div
                        className="prayer-window-bar-fill"
                        style={{ width: `${Math.round(activeWindow.elapsedProgress * 100)}%` }}
                      />
                    </div>
                  )}

                  {activeWindow.active.log ? (
                    <div
                      style={{
                        display: 'flex',
                        alignItems: 'center',
                        gap: 6,
                        fontSize: 13.5,
                        fontWeight: 600,
                        color: activeWindow.active.log.is_late
                          ? 'var(--color-secondary)'
                          : 'var(--color-primary)',
                      }}
                    >
                      <CheckCircle2 size={16} />
                      {activeWindow.active.log.is_late
                        ? `Logged at ${formatTimeInTimezone(activeWindow.active.log.prayed_at, effectiveTz, use24Hour)} (Late)`
                        : `Prayed at ${formatTimeInTimezone(activeWindow.active.log.prayed_at, effectiveTz, use24Hour)}`}
                    </div>
                  ) : (
                    <button
                      type="button"
                      className="btn btn-primary btn-sm btn-pill btn-full"
                      disabled={isLoading}
                      onClick={() => void logPrayerNow(activeWindow.active!.prayer)}
                    >
                      Prayed {PRAYER_LABELS[activeWindow.active.prayer]} Now
                    </button>
                  )}
                </>
              ) : activeWindow.next ? (
                <>
                  <div
                    style={{
                      display: 'flex',
                      alignItems: 'baseline',
                      justifyContent: 'space-between',
                      gap: 8,
                    }}
                  >
                    <span style={{ fontSize: 20, fontWeight: 800 }}>
                      {PRAYER_LABELS[activeWindow.next.prayer]}
                    </span>
                    {activeWindow.remainingLabel && (
                      <span className="badge badge-secondary">
                        in {activeWindow.remainingLabel}
                      </span>
                    )}
                  </div>
                  <div className="font-mono field-hint">
                    Starts at{' '}
                    {formatTimeInTimezone(activeWindow.next.window_start, effectiveTz, use24Hour)}
                  </div>
                </>
              ) : (
                <p className="field-hint" style={{ margin: 0 }}>
                  All prayer windows for this day have elapsed. You can still log any missed prayer
                  times.
                </p>
              )}
            </div>

            {/* My Prayer Schedule Meta Card */}
            {effectiveLocation && methodMeta && madhabMeta && (
              <div className="card" style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
                <div
                  style={{
                    display: 'flex',
                    alignItems: 'center',
                    gap: 7,
                    fontWeight: 700,
                    fontSize: 14,
                  }}
                >
                  <MapPin size={16} className="text-primary" />
                  <span>My Prayer Times</span>
                </div>

                {matchedCity && (
                  <div style={{ fontWeight: 600, fontSize: 14 }}>
                    {getCityDisplayName(matchedCity)}
                  </div>
                )}
                <div className="font-mono" style={{ fontSize: 13, fontWeight: 600 }}>
                  {effectiveTz}
                </div>
                <div className="field-hint">
                  {methodMeta.label} · {madhabMeta.label}
                </div>

                <button
                  type="button"
                  className="btn btn-secondary btn-sm btn-pill btn-full"
                  onClick={() => selectTab('settings')}
                >
                  Change Location
                </button>
              </div>
            )}
          </aside>
        </div>
      )}

      {/* Honor-system Earlier / Edit Time Picker Sheet */}
      {pickerTarget && (
        <PrayerTimePickerSheet
          item={pickerTarget}
          prayerDate={selectedDate}
          timezone={effectiveTz}
          use24Hour={use24Hour}
          isToday={isToday}
          isLoading={isLoading}
          onClose={() => setPickerTarget(null)}
          onConfirm={async (hour, minute) => {
            const ok = await logPrayerAtLocalTime(pickerTarget.prayer, hour, minute);
            if (ok) setPickerTarget(null);
          }}
        />
      )}
    </div>
  );
};

/* ================= INLINE FIRST-RUN LOCATION SETUP CARD ================= */

interface InlineLocationSetupCardProps {
  isLoading: boolean;
  onSave: (payload: {
    latitude: number;
    longitude: number;
    timezone: string;
    calculation_method: CalculationMethod;
    madhab: Madhab;
  }) => Promise<boolean>;
}

const InlineLocationSetupCard: React.FC<InlineLocationSetupCardProps> = ({
  isLoading,
  onSave,
}) => {
  const initialCity = useMemo(() => {
    const devTz = getDeviceTimezone().toLowerCase();
    return WORLD_CITIES.find((c) => c.timezone.toLowerCase() === devTz) ?? DEFAULT_CITY;
  }, []);

  const [latText, setLatText] = useState(initialCity.latitude.toFixed(4));
  const [lonText, setLonText] = useState(initialCity.longitude.toFixed(4));
  const [timezone, setTimezone] = useState(initialCity.timezone);
  const [method, setMethod] = useState<CalculationMethod>(() =>
    suggestedMethodForCountry(initialCity.country)
  );
  const [madhab, setMadhab] = useState<Madhab>('shafi');
  const [error, setError] = useState<string | null>(null);

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    const lat = parseCoordinateInput(latText);
    const lon = parseCoordinateInput(lonText);
    const validationErr = validateCoordinates(lat, lon, timezone);
    if (validationErr) {
      setError(validationErr);
      return;
    }
    setError(null);
    await onSave({
      latitude: lat!,
      longitude: lon!,
      timezone: timezone.trim(),
      calculation_method: method,
      madhab,
    });
  };

  return (
    <section className="card today-location-setup">
      <div style={{ display: 'flex', alignItems: 'flex-start', gap: 12 }}>
        <div className="today-location-setup-icon" aria-hidden="true">
          <MapPin size={22} />
        </div>
        <div style={{ minWidth: 0, flex: 1 }}>
          <h2 style={{ margin: 0, fontSize: 19, fontWeight: 800 }}>Set Your Prayer Location</h2>
          <p className="field-hint" style={{ margin: '4px 0 0', fontSize: 13.5 }}>
            Pick your city (or use GPS), calculation method, and madhab to compute your personal
            daily prayer windows. You can update this anytime in Settings.
          </p>
        </div>
      </div>

      <form
        onSubmit={(e) => void handleSubmit(e)}
        style={{ display: 'flex', flexDirection: 'column', gap: 14 }}
      >
        <LocationEditor
          latText={latText}
          lonText={lonText}
          timezone={timezone}
          method={method}
          madhab={madhab}
          onLatChange={(v) => {
            setLatText(v);
            setError(null);
          }}
          onLonChange={(v) => {
            setLonText(v);
            setError(null);
          }}
          onTimezoneChange={(v) => {
            setTimezone(v);
            setError(null);
          }}
          onMethodChange={setMethod}
          onMadhabChange={setMadhab}
          showGeolocation
        />

        {error && (
          <p className="field-hint text-error" role="alert" style={{ margin: 0 }}>
            {error}
          </p>
        )}

        <button
          type="submit"
          className="btn btn-primary btn-full btn-pill"
          disabled={isLoading}
        >
          {isLoading ? <span className="spinner spinner-sm" /> : <MapPin size={17} />}
          Save Location &amp; Load Prayer Times
        </button>
      </form>
    </section>
  );
};

/* ================= PRAYER CARD ================= */

interface PrayerCardProps {
  item: PrayerWindowDto;
  timezone: string;
  use24Hour: boolean;
  isToday: boolean;
  isActive: boolean;
  remainingLabel: string | null;
  elapsedProgress: number | null;
  isLoading: boolean;
  onPrayedNow: () => void;
  onPickTime: () => void;
  onDeleteLog: (logId: string) => void;
}

const PrayerCard: React.FC<PrayerCardProps> = ({
  item,
  timezone,
  use24Hour,
  isToday,
  isActive,
  remainingLabel,
  elapsedProgress,
  isLoading,
  onPrayedNow,
  onPickTime,
  onDeleteLog,
}) => {
  const startLocal = formatTimeInTimezone(item.window_start, timezone, use24Hour);
  const endLocal = formatTimeInTimezone(item.window_end, timezone, use24Hour);
  const log = item.log;
  const label = PRAYER_LABELS[item.prayer];
  const elapsedLabel =
    log && !log.is_late ? formatElapsedAfterStart(log.prayed_at, log.window_start) : null;

  const classes = [
    'prayer-card',
    log ? 'prayer-card-logged' : '',
    isActive ? 'prayer-card-active' : '',
  ]
    .filter(Boolean)
    .join(' ');

  return (
    <article className={classes}>
      <div className="prayer-card-top">
        <div style={{ minWidth: 0, flex: 1 }}>
          <div className="prayer-name-row">
            <h2 className="prayer-name">{label}</h2>
            {isActive && remainingLabel && (
              <span className="prayer-active-pill">
                <span className="prayer-active-dot" aria-hidden="true" />
                Active now • {remainingLabel} left
              </span>
            )}
          </div>

          <div
            style={{
              fontSize: 14.5,
              color: 'var(--color-on-surface-variant)',
              marginTop: 4,
            }}
          >
            Window:{' '}
            <span className="font-mono" style={{ fontWeight: 600 }}>
              {startLocal} – {endLocal}
            </span>
          </div>
        </div>

        {log && (
          <span className={`badge ${log.is_late ? 'badge-secondary' : 'badge-primary'}`}>
            {log.is_late ? 'Late' : 'On Time'}
          </span>
        )}
      </div>

      {isActive && elapsedProgress !== null && (
        <div className="prayer-window-bar" aria-hidden="true">
          <div
            className="prayer-window-bar-fill"
            style={{ width: `${Math.round(elapsedProgress * 100)}%` }}
          />
        </div>
      )}

      {log ? (
        <div className="prayer-logged-row">
          <div
            style={{
              fontSize: 14.5,
              fontWeight: 600,
              color: log.is_late ? 'var(--color-secondary)' : 'var(--color-primary)',
            }}
          >
            {log.is_late
              ? `Logged at ${formatTimeInTimezone(log.prayed_at, timezone, use24Hour)} (Late)`
              : `Prayed at ${formatTimeInTimezone(log.prayed_at, timezone, use24Hour)}${
                  elapsedLabel ? ` · ${elapsedLabel}` : ''
                }`}
          </div>

          <div style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
            <button
              type="button"
              className="btn btn-secondary btn-sm btn-pill"
              onClick={onPickTime}
              disabled={isLoading}
            >
              Edit Time
            </button>
            <button
              type="button"
              className="icon-btn"
              onClick={() => onDeleteLog(log.id)}
              disabled={isLoading}
              aria-label={`Remove ${label} log`}
              title="Remove log"
              style={{ color: 'var(--color-on-surface-variant)' }}
            >
              <Trash2 size={18} />
            </button>
          </div>
        </div>
      ) : (
        <div className="prayer-actions-row">
          {isToday && (
            <button
              type="button"
              className="btn btn-primary btn-pill"
              style={{ flex: 1 }}
              disabled={isLoading}
              onClick={onPrayedNow}
            >
              Prayed Now
            </button>
          )}
          <button
            type="button"
            className="btn btn-secondary btn-pill"
            style={{ flex: 1 }}
            disabled={isLoading}
            onClick={onPickTime}
          >
            {isToday ? 'Earlier Time' : 'Log Time'}
          </button>
        </div>
      )}
    </article>
  );
};

/* ================= TIME PICKER SHEET ================= */

interface PrayerTimePickerSheetProps {
  item: PrayerWindowDto;
  prayerDate: string;
  timezone: string;
  use24Hour: boolean;
  isToday: boolean;
  isLoading: boolean;
  onClose: () => void;
  onConfirm: (hour: number, minute: number) => Promise<void>;
}

const PrayerTimePickerSheet: React.FC<PrayerTimePickerSheetProps> = ({
  item,
  prayerDate,
  timezone,
  use24Hour,
  isToday,
  isLoading,
  onClose,
  onConfirm,
}) => {
  const initial = useMemo(
    () => getTimePartsInTimezone(item.log?.prayed_at ?? item.window_start, timezone),
    [item.log?.prayed_at, item.window_start, timezone]
  );

  const [hour, setHour] = useState<number>(initial.hour);
  const [minute, setMinute] = useState<number>(initial.minute);

  useEffect(() => {
    setHour(initial.hour);
    setMinute(initial.minute);
  }, [initial.hour, initial.minute]);

  const startLocal = formatTimeInTimezone(item.window_start, timezone, use24Hour);
  const endLocal = formatTimeInTimezone(item.window_end, timezone, use24Hour);
  const label = PRAYER_LABELS[item.prayer];
  const { hour12, period } = hour24To12(hour);

  const adjustMinutes = (delta: number) => {
    const total = (((hour * 60 + minute + delta) % 1440) + 1440) % 1440;
    setHour(Math.floor(total / 60));
    setMinute(total % 60);
  };

  const setToWindowStart = () => {
    const startParts = getTimePartsInTimezone(item.window_start, timezone);
    setHour(startParts.hour);
    setMinute(startParts.minute);
  };

  const setToNow = () => {
    const nowParts = getTimePartsInTimezone(new Date().toISOString(), timezone);
    setHour(nowParts.hour);
    setMinute(nowParts.minute);
  };

  // Group-agnostic live timing feedback for the selected time
  const timing = useMemo(() => {
    const candidateIso = buildPrayedAtIso({
      prayerDate,
      hour,
      minute,
      timezone,
      windowStartIso: item.window_start,
      windowEndIso: item.window_end,
    });
    return evaluatePrayerLogTiming(candidateIso, item.window_start, item.window_end);
  }, [hour, item.window_end, item.window_start, minute, prayerDate, timezone]);

  return (
    <SheetModal
      open
      onClose={onClose}
      title={`When did you pray ${label}?`}
      subtitle={`Window: ${startLocal} – ${endLocal} • ${timezone}`}
      footer={
        <>
          <button type="button" className="btn btn-ghost" onClick={onClose} disabled={isLoading}>
            Cancel
          </button>
          <button
            type="button"
            className="btn btn-primary btn-pill"
            disabled={isLoading}
            onClick={() => void onConfirm(hour, minute)}
          >
            {isLoading ? <span className="spinner spinner-sm" /> : null}
            Save
          </button>
        </>
      }
    >
      <div style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
        <div className="time-picker-display">
          <div className="time-picker-readout" aria-live="polite">
            {formatHourMinute(hour, minute, use24Hour)}
          </div>
          {timing && (
            <span
              className={`badge ${
                timing.kind === 'ontime'
                  ? 'badge-primary'
                  : timing.kind === 'late'
                    ? 'badge-secondary'
                    : ''
              }`}
              style={
                timing.kind === 'early'
                  ? {
                      background: 'var(--color-error-container)',
                      color: 'var(--color-on-error-container)',
                    }
                  : undefined
              }
            >
              {timing.label}
            </span>
          )}
        </div>

        <div className={`time-picker-selects ${use24Hour ? '' : 'time-picker-selects-12h'}`.trim()}>
          {use24Hour ? (
            <label className="field">
              <span className="field-label">Hour (24h)</span>
              <select
                className="select font-mono"
                value={hour}
                onChange={(e) => setHour(Number(e.target.value))}
                aria-label="Hour"
              >
                {HOURS.map((h) => (
                  <option key={h} value={h}>
                    {pad2(h)}
                  </option>
                ))}
              </select>
            </label>
          ) : (
            <label className="field">
              <span className="field-label">Hour</span>
              <select
                className="select font-mono"
                value={hour12}
                onChange={(e) => setHour(hour12To24(Number(e.target.value), period))}
                aria-label="Hour"
              >
                {HOURS_12.map((h) => (
                  <option key={h} value={h}>
                    {h}
                  </option>
                ))}
              </select>
            </label>
          )}

          <span className="time-picker-colon" aria-hidden="true">
            :
          </span>

          <label className="field">
            <span className="field-label">Minute</span>
            <select
              className="select font-mono"
              value={minute}
              onChange={(e) => setMinute(Number(e.target.value))}
              aria-label="Minute"
            >
              {MINUTES.map((m) => (
                <option key={m} value={m}>
                  {pad2(m)}
                </option>
              ))}
            </select>
          </label>

          {!use24Hour && (
            <label className="field">
              <span className="field-label">Period</span>
              <select
                className="select font-mono"
                value={period}
                onChange={(e) =>
                  setHour(hour12To24(hour12, e.target.value === 'PM' ? 'PM' : 'AM'))
                }
                aria-label="AM or PM"
              >
                <option value="AM">AM</option>
                <option value="PM">PM</option>
              </select>
            </label>
          )}
        </div>

        <div className="time-quick-pills">
          <button type="button" className="chip" onClick={() => adjustMinutes(-5)}>
            -5m
          </button>
          <button type="button" className="chip" onClick={() => adjustMinutes(5)}>
            +5m
          </button>
          <button type="button" className="chip" onClick={setToWindowStart}>
            Window Start ({startLocal})
          </button>
          {isToday && (
            <button type="button" className="chip" onClick={setToNow}>
              Now
            </button>
          )}
        </div>

        <div className="field-hint" style={{ textAlign: 'center' }}>
          Timezone: <span className="font-mono">{timezone}</span>
        </div>
      </div>
    </SheetModal>
  );
};
