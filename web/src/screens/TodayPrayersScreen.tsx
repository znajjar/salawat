import React, { useEffect, useMemo, useState } from 'react';
import {
  AlertTriangle,
  Calendar,
  Check,
  CheckCircle2,
  ChevronLeft,
  ChevronRight,
  Clock,
  Flame,
  MapPin,
  Pause,
  RefreshCw,
  Trash2,
  X,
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
  formatShortMonthDay,
  formatTimeInTimezone,
  formatTimeUntilIso,
  getActivePrayerWindow,
  getDateInTimezone,
  getTimePartsInTimezone,
  getTodayInTimezone,
  hour12To24,
  hour24To12,
  isFuturePrayer,
  resolveInitialPrayedDate,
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
  type StreakWeekDayDto,
  type UserStreakSummaryDto,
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
    if (match && (match.log !== null || !isFuturePrayer(match, nowMs))) {
      setPickerTarget(match);
    }
    consumePendingTimePickerRequest();
  }, [consumePendingTimePickerRequest, nowMs, pendingTimePickerRequest, schedule]);

  // Live 15s ticker for active prayer window, progress bar & countdown
  useEffect(() => {
    const tick = () => setNowMs(Date.now());
    const id = window.setInterval(tick, 15_000);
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
  const isPastDate = selectedDate < todayInTz;
  const streak = schedule?.streak ?? null;
  const isActivePrayerDay = Boolean(streak && streak.active_prayer_date === selectedDate);
  const canPrayNow = isToday || isActivePrayerDay;
  const dayEndIso = useMemo(
    () => schedule?.prayers.find((p) => p.prayer === 'isha')?.window_end ?? null,
    [schedule]
  );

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
    if (!schedule || !schedule.location_configured || !canPrayNow) {
      return {
        active: null,
        next: null,
        remainingMs: null,
        elapsedProgress: null,
        remainingLabel: null,
      };
    }
    return getActivePrayerWindow(schedule.prayers, nowMs);
  }, [canPrayNow, nowMs, schedule]);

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
          <h1 className="today-header-title truncate">Today&apos;s Prayers</h1>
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
            {/* Dynamic Time-of-Day Landscape Hero Banner */}
            <DayLandscapeBanner
              nowMs={nowMs}
              timezone={effectiveTz}
              prayers={schedule?.prayers}
              completedCount={completedCount}
              locationSubtitle={
                methodMeta ? `${effectiveTz} · ${methodMeta.label}` : effectiveTz
              }
              use24Hour={use24Hour}
              isToday={canPrayNow}
              selectedDate={selectedDate}
            />

            {/* Personal Streak Card (100% Group-Agnostic: Sun–Sat Strip + Conditional At-Risk Banner) */}
            {streak && (
              <TodayStreakCard
                streak={streak}
                selectedDate={selectedDate}
                todayInTz={todayInTz}
                nowMs={nowMs}
                onSelectDate={setDate}
              />
            )}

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
                  const isActive = canPrayNow && activeWindow.active?.prayer === item.prayer;
                  const isFuture = isFuturePrayer(item, nowMs);
                  return (
                    <PrayerCard
                      key={item.prayer}
                      item={item}
                      dayEndIso={dayEndIso}
                      timezone={effectiveTz}
                      use24Hour={use24Hour}
                      canPrayNow={canPrayNow}
                      isPastDate={isPastDate}
                      isActive={isActive}
                      isFuture={isFuture}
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
                  {!canPrayNow
                    ? 'Selected Date'
                    : activeWindow.active
                      ? 'Active Prayer Window'
                      : activeWindow.next
                        ? 'Next Prayer'
                        : 'All Windows Passed'}
                </span>
              </div>

              {!canPrayNow ? (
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

      {/* Floating Bottom Day Selector (shown only when location is configured) */}
      {locationConfigured && (
        <div className="date-switcher-dock">
          <nav className="date-switcher" aria-label="Day selector">
            <button
              type="button"
              className="date-switcher-nav-btn"
              onClick={() => changeDate(-1)}
              aria-label="Previous day"
              title="Previous day ([)"
            >
              <ChevronLeft size={22} strokeWidth={2.1} aria-hidden="true" />
            </button>

            <div className="date-switcher-center">
              <div className="date-switcher-date truncate">
                {formatDateHeading(selectedDate)}
              </div>
              <div className="date-switcher-meta">
                <span
                  className={`date-switcher-tz truncate ${
                    isToday ? 'text-primary date-switcher-tz-today' : 'text-muted'
                  }`}
                >
                  {isToday ? `Today (${effectiveTz})` : effectiveTz}
                </span>
                {!isToday && (
                  <button
                    type="button"
                    className="btn btn-tonal btn-pill date-switcher-today-btn"
                    onClick={() => setDate(todayInTz)}
                  >
                    Jump to Today
                  </button>
                )}
              </div>
            </div>

            <button
              type="button"
              className="date-switcher-nav-btn"
              onClick={() => changeDate(1)}
              aria-label="Next day"
              title="Next day (])"
            >
              <ChevronRight size={22} strokeWidth={2.1} aria-hidden="true" />
            </button>
          </nav>
        </div>
      )}

      {/* Honor-system Earlier / Edit Time Picker Sheet */}
      {pickerTarget && (
        <PrayerTimePickerSheet
          item={pickerTarget}
          dayEndIso={dayEndIso}
          prayerDate={selectedDate}
          todayInTz={todayInTz}
          nowMs={nowMs}
          timezone={effectiveTz}
          use24Hour={use24Hour}
          canUseNow={canPrayNow}
          isLoading={isLoading}
          onClose={() => setPickerTarget(null)}
          onConfirm={async (hour, minute, prayedDate) => {
            const ok = await logPrayerAtLocalTime(pickerTarget.prayer, hour, minute, prayedDate);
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

/* ================= PERSONAL STREAK CARD ================= */

interface TodayStreakCardProps {
  streak: UserStreakSummaryDto;
  selectedDate: string;
  todayInTz: string;
  nowMs: number;
  onSelectDate: (date: string) => void;
}

function getDayNumber(dateStr: string): string {
  const parts = dateStr.split('-');
  const day = Number(parts[2]);
  return Number.isFinite(day) && day > 0 ? String(day) : '';
}

function formatWeekdayShort(weekday: string): string {
  const trimmed = weekday.trim();
  if (!trimmed) return '';
  return trimmed.charAt(0).toUpperCase() + trimmed.slice(1).toLowerCase();
}

function describeWeekDayStatus(day: StreakWeekDayDto): string {
  const label = formatWeekdayShort(day.weekday);
  switch (day.status) {
    case 'completed':
      return `${label} (${day.date}): Completed — all 5 prayers on time`;
    case 'preserved':
      return `${label} (${day.date}): Streak held — 5 same-day prayers (${day.late_count} late)`;
    case 'in_progress':
      return `${label} (${day.date}): In progress — ${day.same_day_count} of 5 prayers logged`;
    case 'at_risk':
      return `${label} (${day.date}): At risk — ${day.same_day_count} of 5 prayers logged before Fajr`;
    case 'missed':
      return `${label} (${day.date}): Missed — ${day.same_day_count} of 5 prayers on that prayer day`;
    case 'before_signup':
      return `${label} (${day.date}): Before account start`;
    case 'upcoming':
      return `${label} (${day.date}): Upcoming`;
  }
}

const TodayStreakCard: React.FC<TodayStreakCardProps> = ({
  streak,
  selectedDate,
  todayInTz,
  nowMs,
  onSelectDate,
}) => {
  const isPreservedWithStreak = streak.active_day_preserved && streak.active_streak > 0;

  const cardStateClass = streak.active_day_completed
    ? 'state-complete'
    : streak.streak_at_risk
      ? 'state-at-risk'
      : isPreservedWithStreak
        ? 'state-preserved'
        : '';

  const badgeToneClass =
    streak.streak_at_risk || isPreservedWithStreak
      ? 'amber'
      : streak.active_streak === 0
        ? 'broken'
        : '';

  const activeDay = useMemo(
    () => streak.week_days.find((d) => d.is_active_prayer_day) ?? null,
    [streak.week_days]
  );

  const timeUntilFajr = useMemo(
    () => (streak.streak_at_risk ? formatTimeUntilIso(streak.active_day_isha_end, nowMs) : null),
    [nowMs, streak.active_day_isha_end, streak.streak_at_risk]
  );

  const unloggedRemaining = Math.max(1, 5 - (activeDay?.same_day_count ?? 0));
  const atRiskTitle = timeUntilFajr
    ? `Streak at risk — ${timeUntilFajr} before Fajr`
    : 'Streak at risk — finish before Fajr';
  const atRiskDetail = !streak.active_day_isha_logged && unloggedRemaining === 1
    ? `Log Isha before Fajr to keep your ${streak.active_streak}-day streak alive.`
    : !streak.active_day_isha_logged && unloggedRemaining > 1
      ? `Log ${unloggedRemaining} remaining prayers (including Isha) before Fajr to keep your ${streak.active_streak}-day streak alive.`
      : `Log ${unloggedRemaining} remaining ${unloggedRemaining === 1 ? 'prayer' : 'prayers'} before Fajr to keep your ${streak.active_streak}-day streak alive.`;

  const showPostMidnightActiveHint =
    Boolean(streak.active_prayer_date) &&
    selectedDate === todayInTz &&
    streak.active_prayer_date !== selectedDate;

  return (
    <section
      className={`streak-card ${cardStateClass}`.trim()}
      aria-label="Weekly prayer streak"
    >
      <div className="streak-top-row">
        <div className="streak-identity">
          <div className={`streak-flame-badge ${badgeToneClass}`.trim()} aria-hidden="true">
            <Flame size={18} />
          </div>
          <div className="streak-count-line">
            <span className="streak-count-num ss-tabular">
              {streak.active_streak}-Day Streak
            </span>
            {streak.streak_at_risk ? (
              <span className="streak-status-chip amber">At Risk</span>
            ) : isPreservedWithStreak ? (
              <span className="streak-status-chip amber">Held Today</span>
            ) : null}
          </div>
        </div>

        <span className="streak-week-count ss-tabular">
          {streak.week_completed_days}/7 completed
        </span>
      </div>

      {/* Sun–Sat 7-Day Strip */}
      <div className="week-grid" role="list" aria-label="This week Sunday to Saturday">
        {streak.week_days.map((day) => {
          const isInteractive = day.status !== 'upcoming' && day.status !== 'before_signup';
          const isAmberDay = day.status === 'at_risk' || day.status === 'preserved';
          const isSelectedOtherDay = day.date === selectedDate && !day.is_active_prayer_day;

          const colClass = [
            'week-day-col',
            isInteractive ? 'clickable' : '',
            day.is_active_prayer_day ? 'is-today' : '',
            day.is_active_prayer_day && isAmberDay ? 'is-amber' : '',
            isSelectedOtherDay ? 'is-selected' : '',
          ]
            .filter(Boolean)
            .join(' ');

          let nodeClass = 'week-day-node';
          let nodeContent: React.ReactNode = getDayNumber(day.date);

          switch (day.status) {
            case 'completed':
              nodeClass += day.is_active_prayer_day ? ' done-today' : ' done';
              nodeContent = <Check size={15} strokeWidth={2.8} aria-hidden="true" />;
              break;
            case 'preserved':
              nodeClass += day.is_active_prayer_day ? ' preserved-today' : ' preserved';
              nodeContent = <Pause size={13} strokeWidth={2.7} aria-hidden="true" />;
              break;
            case 'in_progress':
              nodeClass += ' in-progress ss-tabular';
              nodeContent = `${day.same_day_count}/5`;
              break;
            case 'at_risk':
              nodeClass += ' at-risk ss-tabular';
              nodeContent = `${day.same_day_count}/5`;
              break;
            case 'missed':
              nodeClass += ' missed';
              nodeContent = <X size={14} strokeWidth={2.7} aria-hidden="true" />;
              break;
            case 'before_signup':
              nodeClass += ' before-signup';
              nodeContent = '·';
              break;
            case 'upcoming':
              nodeClass += ' future ss-tabular';
              nodeContent = getDayNumber(day.date);
              break;
          }

          const description = describeWeekDayStatus(day);
          const weekdayLabel = formatWeekdayShort(day.weekday);

          if (isInteractive) {
            return (
              <button
                key={day.date}
                type="button"
                role="listitem"
                className={colClass}
                onClick={() => onSelectDate(day.date)}
                title={description}
                aria-label={description}
                aria-pressed={day.date === selectedDate}
              >
                <span className="week-day-label">{weekdayLabel}</span>
                <span className={nodeClass}>{nodeContent}</span>
              </button>
            );
          }

          return (
            <div
              key={day.date}
              role="listitem"
              className={colClass}
              title={description}
              aria-label={description}
            >
              <span className="week-day-label">{weekdayLabel}</span>
              <span className={nodeClass}>{nodeContent}</span>
            </div>
          );
        })}
      </div>

      {/* Post-midnight helper when yesterday's Isha window is still active before Fajr */}
      {showPostMidnightActiveHint && (
        <div className="streak-post-midnight-row">
          <span className="streak-post-midnight-text">
            Isha for {formatDateHeading(streak.active_prayer_date)} is still open until Fajr.
          </span>
          <button
            type="button"
            className="btn btn-tonal btn-pill"
            style={{ minHeight: 28, padding: '0 10px', fontSize: 12 }}
            onClick={() => onSelectDate(streak.active_prayer_date)}
          >
            Open {activeDay ? formatWeekdayShort(activeDay.weekday) : 'Active Day'}
          </button>
        </div>
      )}

      {/* Conditional At-Risk Banner (ONLY in final pre-Fajr window when streak_at_risk is true) */}
      {streak.streak_at_risk && (
        <div className="streak-at-risk-banner" role="status">
          <AlertTriangle
            size={17}
            aria-hidden="true"
            style={{ flexShrink: 0, marginTop: 1 }}
          />
          <div style={{ minWidth: 0, flex: 1 }}>
            <div className="streak-at-risk-title ss-tabular">{atRiskTitle}</div>
            <div className="streak-at-risk-sub">{atRiskDetail}</div>
          </div>
        </div>
      )}
    </section>
  );
};

/* ================= PRAYER CARD ================= */

interface PrayerCardProps {
  item: PrayerWindowDto;
  dayEndIso: string | null;
  timezone: string;
  use24Hour: boolean;
  canPrayNow: boolean;
  isPastDate: boolean;
  isActive: boolean;
  isFuture: boolean;
  remainingLabel: string | null;
  elapsedProgress: number | null;
  isLoading: boolean;
  onPrayedNow: () => void;
  onPickTime: () => void;
  onDeleteLog: (logId: string) => void;
}

const PrayerCard: React.FC<PrayerCardProps> = ({
  item,
  dayEndIso,
  timezone,
  use24Hour,
  canPrayNow,
  isPastDate,
  isActive,
  isFuture,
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

  const isLaterDayLog = useMemo(() => {
    if (!log || !log.is_late || !dayEndIso) return false;
    const prayedMs = Date.parse(log.prayed_at);
    const dayEndMs = Date.parse(dayEndIso);
    return !Number.isNaN(prayedMs) && !Number.isNaN(dayEndMs) && prayedMs >= dayEndMs;
  }, [dayEndIso, log]);

  const prayedLocalDate = useMemo(
    () => (log && isLaterDayLog ? getDateInTimezone(log.prayed_at, timezone) : null),
    [isLaterDayLog, log, timezone]
  );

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
          <span
            className={`badge ${
              isLaterDayLog
                ? 'badge-later-day'
                : log.is_late
                  ? 'badge-secondary'
                  : 'badge-primary'
            }`}
          >
            {isLaterDayLog ? 'Later Day' : log.is_late ? 'Late' : 'On Time'}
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
              color: isLaterDayLog
                ? 'var(--color-error)'
                : log.is_late
                  ? 'var(--color-secondary)'
                  : 'var(--color-primary)',
            }}
          >
            {isLaterDayLog
              ? prayedLocalDate
                ? `Made up ${formatShortMonthDay(prayedLocalDate)} at ${formatTimeInTimezone(log.prayed_at, timezone, use24Hour)}`
                : `Made up later · ${formatTimeInTimezone(log.prayed_at, timezone, use24Hour)}`
              : log.is_late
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
      ) : !isFuture ? (
        <div className="prayer-actions-row">
          {canPrayNow ? (
            <>
              <button
                type="button"
                className="btn btn-primary btn-pill"
                style={{ flex: 1 }}
                disabled={isLoading}
                onClick={onPrayedNow}
              >
                Prayed Now
              </button>
              <button
                type="button"
                className="btn btn-secondary btn-pill"
                style={{ flex: 1 }}
                disabled={isLoading}
                onClick={onPickTime}
              >
                Earlier Time
              </button>
            </>
          ) : isPastDate ? (
            <>
              <button
                type="button"
                className="btn btn-primary btn-pill"
                style={{ flex: 1 }}
                disabled={isLoading}
                onClick={onPickTime}
              >
                Log Time
              </button>
              <button
                type="button"
                className="btn btn-secondary btn-pill"
                style={{ flex: 1 }}
                disabled={isLoading}
                onClick={onPrayedNow}
              >
                Made Up Now
              </button>
            </>
          ) : (
            <button
              type="button"
              className="btn btn-secondary btn-pill"
              style={{ flex: 1 }}
              disabled={isLoading}
              onClick={onPickTime}
            >
              Log Time
            </button>
          )}
        </div>
      ) : null}
    </article>
  );
};

/* ================= TIME PICKER SHEET ================= */

interface PrayerTimePickerSheetProps {
  item: PrayerWindowDto;
  dayEndIso: string | null;
  prayerDate: string;
  todayInTz: string;
  nowMs: number;
  timezone: string;
  use24Hour: boolean;
  canUseNow: boolean;
  isLoading: boolean;
  onClose: () => void;
  onConfirm: (hour: number, minute: number, prayedDate: string) => Promise<void>;
}

const PrayerTimePickerSheet: React.FC<PrayerTimePickerSheetProps> = ({
  item,
  dayEndIso,
  prayerDate,
  todayInTz,
  nowMs,
  timezone,
  use24Hour,
  canUseNow,
  isLoading,
  onClose,
  onConfirm,
}) => {
  const initial = useMemo(
    () => getTimePartsInTimezone(item.log?.prayed_at ?? item.window_start, timezone),
    [item.log?.prayed_at, item.window_start, timezone]
  );
  const initialPrayedDate = useMemo(
    () => resolveInitialPrayedDate(prayerDate, item.log?.prayed_at, timezone, todayInTz),
    [item.log?.prayed_at, prayerDate, timezone, todayInTz]
  );

  const [hour, setHour] = useState<number>(initial.hour);
  const [minute, setMinute] = useState<number>(initial.minute);
  const [prayedDate, setPrayedDate] = useState<string>(initialPrayedDate);

  useEffect(() => {
    setHour(initial.hour);
    setMinute(initial.minute);
  }, [initial.hour, initial.minute]);

  useEffect(() => {
    setPrayedDate(initialPrayedDate);
  }, [initialPrayedDate]);

  const maxSelectableDate = todayInTz > prayerDate ? todayInTz : prayerDate;
  const canPickDate = prayerDate < todayInTz || prayedDate !== prayerDate;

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
    setPrayedDate(prayerDate);
    setHour(startParts.hour);
    setMinute(startParts.minute);
  };

  const setToNow = () => {
    const nowParts = getTimePartsInTimezone(new Date().toISOString(), timezone);
    setPrayedDate(todayInTz);
    setHour(nowParts.hour);
    setMinute(nowParts.minute);
  };

  // Group-agnostic live timing feedback for the selected date & time
  const timing = useMemo(() => {
    const candidateIso = buildPrayedAtIso({
      prayerDate,
      prayedDate,
      hour,
      minute,
      timezone,
      windowStartIso: item.window_start,
      windowEndIso: item.window_end,
      dayEndIso,
    });
    return evaluatePrayerLogTiming(
      candidateIso,
      item.window_start,
      item.window_end,
      dayEndIso,
      nowMs,
      { prayerDate, timezone }
    );
  }, [dayEndIso, hour, item.window_end, item.window_start, minute, nowMs, prayedDate, prayerDate, timezone]);

  const isInvalidSelection = timing?.kind === 'early' || timing?.kind === 'future';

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
            disabled={isLoading || isInvalidSelection}
            onClick={() => void onConfirm(hour, minute, prayedDate)}
          >
            {isLoading ? <span className="spinner spinner-sm" /> : null}
            Save
          </button>
        </>
      }
    >
      <div style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
        <div className="time-picker-display">
          {canPickDate && (
            <div className="time-picker-date-readout">{formatDateHeading(prayedDate)}</div>
          )}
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
                    : 'badge-later-day'
              }`}
            >
              {timing.label}
            </span>
          )}
        </div>

        {canPickDate && (
          <div className="time-picker-date-section">
            <label className="field">
              <span className="field-label time-picker-date-label">
                <Calendar size={14} aria-hidden="true" />
                <span>Date prayed</span>
              </span>
              <input
                type="date"
                className="input font-mono"
                min={prayerDate}
                max={maxSelectableDate}
                value={prayedDate}
                onChange={(e) => {
                  const val = e.target.value;
                  if (!val) return;
                  if (val < prayerDate) setPrayedDate(prayerDate);
                  else if (val > maxSelectableDate) setPrayedDate(maxSelectableDate);
                  else setPrayedDate(val);
                }}
                aria-label="Date prayed"
              />
            </label>

            <div className="time-date-quick-pills">
              <button
                type="button"
                className={`chip time-date-chip ${prayedDate === prayerDate ? 'chip-selected' : ''}`}
                onClick={() => setPrayedDate(prayerDate)}
              >
                Prayer Day ({formatShortMonthDay(prayerDate)})
              </button>
              {todayInTz > prayerDate && (
                <button
                  type="button"
                  className={`chip time-date-chip ${prayedDate === todayInTz ? 'chip-selected' : ''}`}
                  onClick={() => setPrayedDate(todayInTz)}
                >
                  Today ({formatShortMonthDay(todayInTz)})
                </button>
              )}
            </div>
          </div>
        )}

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
          {(canUseNow || canPickDate) && (
            <button type="button" className="chip" onClick={setToNow}>
              Now
            </button>
          )}
        </div>

        <div className="field-hint" style={{ textAlign: 'center' }}>
          {canPickDate ? (
            <>
              Date: <span className="font-mono">{formatDateHeading(prayedDate)}</span> ·{' '}
              <span className="font-mono">{timezone}</span>
            </>
          ) : (
            <>
              Timezone: <span className="font-mono">{timezone}</span>
            </>
          )}
        </div>
      </div>
    </SheetModal>
  );
};
