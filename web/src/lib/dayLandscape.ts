import {
  PRAYER_LABELS,
  PRAYER_NAMES,
  type PrayerName,
  type PrayerScheduleItemDto,
} from '../types/api';
import {
  formatDurationShort,
  formatTimeInTimezone,
  getTodayInTimezone,
  parseYyyyMmDd,
} from './prayerTime';

export interface PrayerAnchors {
  fajr: number;
  sunrise: number;
  duha: number;
  dhuhr: number;
  asr: number;
  maghrib: number;
  isha: number;
}

export interface LandscapePalette {
  sky: readonly [string, string, string, string];
  horizon: readonly [string, string];
  horizonOpacity: number;
  sunOrb: readonly [string, string, string];
  sunGlow: readonly [string, string];
  cloud: readonly [string, string];
  cloudOpacity: number;
  mtnFar: readonly [string, string];
  mtnMid: readonly [string, string];
  mist: string;
  mistOpacity: number;
  water: readonly [string, string];
  hillLeft: readonly [string, string, string];
  hillRight: readonly [string, string, string];
  rim: string;
  rimOpacity: number;
  trees: string;
  birdsOpacity: number;
  starsOpacity: number;
  mosqueGlow: number;
  accentDot: string;
}

export interface CelestialPositions {
  sunX: number;
  sunY: number;
  sunOpacity: number;
  moonX: number;
  moonY: number;
  moonOpacity: number;
  horizonGlowX: number;
  reflectX: number;
  reflectColor: string;
  reflectOpacity: number;
}

export interface DayLandscapeFrame {
  minutesOfDay: number;
  phaseLabel: string;
  palette: LandscapePalette;
  celestial: CelestialPositions;
}

export type BannerPrayerStateKind =
  | 'active'
  | 'upcoming'
  | 'all_passed'
  | 'past_date'
  | 'future_date'
  | 'empty';

export type FiveSegmentProgresses = [number, number, number, number, number];

export interface BannerPrayerState {
  kind: BannerPrayerStateKind;
  title: string;
  periodText: string | null;
  countdownText: string | null;
  isActivePrayerLogged: boolean;
  progress: number;
  segmentProgresses: FiveSegmentProgresses;
  activeSegmentIndex: number | null;
  prayer: PrayerName | null;
}

export interface ResolveBannerPrayerStateInput {
  prayers?: readonly PrayerScheduleItemDto[] | null;
  nowMs: number;
  timezone: string;
  use24Hour?: boolean;
  isToday?: boolean;
  selectedDate?: string | null;
}

export interface StarSpec {
  x: number;
  y: number;
  r: number;
  fill: string;
  baseOpacity: number;
  twinkleDelaySec: number;
  twinkleDurationSec: number;
}

export interface DiamondStarSpec {
  x: number;
  y: number;
  size: number;
  twinkleDelaySec: number;
}

export interface WaterShimmerSpec {
  y: number;
  width: number;
  height: number;
  opacity: number;
  phaseOffset: number;
}

/**
 * Canonical Amman-like equinox anchor minutes used when no schedule is loaded
 * or if schedule timestamps cannot form a valid ascending day sequence.
 */
export const CANONICAL_PRAYER_ANCHORS: PrayerAnchors = {
  fajr: 285, // 04:45
  sunrise: 375, // 06:15
  duha: 562, // 09:22
  dhuhr: 750, // 12:30
  asr: 945, // 15:45
  maghrib: 1090, // 18:10
  isha: 1205, // 20:05
};

const PALETTE_DEEP_NIGHT: LandscapePalette = {
  sky: ['#050D12', '#091A22', '#0F2D35', '#174046'],
  horizon: ['#3E8F85', '#174046'],
  horizonOpacity: 0.24,
  sunOrb: ['#FFF6D6', '#FFCA66', '#E5883A'],
  sunGlow: ['#FFE6A3', '#FFAE5C'],
  cloud: ['#2D545E', '#11252D'],
  cloudOpacity: 0.26,
  mtnFar: ['#13333A', '#0C2429'],
  mtnMid: ['#0E282D', '#081B1F'],
  mist: '#4EA698',
  mistOpacity: 0.14,
  water: ['#163B43', '#09191E'],
  hillLeft: ['#0E2D2C', '#092020', '#051414'],
  hillRight: ['#0B2525', '#071A1B', '#041011'],
  rim: '#6CD9BC',
  rimOpacity: 0.34,
  trees: '#030C0D',
  birdsOpacity: 0,
  starsOpacity: 0.96,
  mosqueGlow: 0.95,
  accentDot: '#6CD9BC',
};

const PALETTE_FAJR: LandscapePalette = {
  sky: ['#0E1730', '#242B52', '#644869', '#D18275'],
  horizon: ['#F5B08C', '#B76870'],
  horizonOpacity: 0.64,
  sunOrb: ['#FFF2D6', '#FFB673', '#D96D59'],
  sunGlow: ['#FFCE9E', '#E37E6E'],
  cloud: ['#F2BAA6', '#5A4364'],
  cloudOpacity: 0.54,
  mtnFar: ['#463C5D', '#2A2942'],
  mtnMid: ['#2A2C43', '#161F30'],
  mist: '#E69F8A',
  mistOpacity: 0.26,
  water: ['#78576D', '#1D2334'],
  hillLeft: ['#1B303C', '#11242D', '#09161D'],
  hillRight: ['#152832', '#0D1E26', '#071218'],
  rim: '#F2B89B',
  rimOpacity: 0.62,
  trees: '#071016',
  birdsOpacity: 0.2,
  starsOpacity: 0.42,
  mosqueGlow: 0.82,
  accentDot: '#E8A28F',
};

const PALETTE_SUNRISE: LandscapePalette = {
  sky: ['#1F5D73', '#528D99', '#E6A87C', '#FFE2AC'],
  horizon: ['#FFEAB3', '#F4A96A'],
  horizonOpacity: 0.78,
  sunOrb: ['#FFFDF0', '#FFD77A', '#F2A343'],
  sunGlow: ['#FFF0B8', '#FFB55E'],
  cloud: ['#FFF1D6', '#D49A7E'],
  cloudOpacity: 0.68,
  mtnFar: ['#6E968E', '#3D6D65'],
  mtnMid: ['#3A6F64', '#1D4D44'],
  mist: '#FFE3B0',
  mistOpacity: 0.34,
  water: ['#CFA684', '#2A5952'],
  hillLeft: ['#246E5D', '#155043', '#0B332A'],
  hillRight: ['#1B5C4D', '#0F4337', '#082821'],
  rim: '#FFE7AD',
  rimOpacity: 0.85,
  trees: '#07221C',
  birdsOpacity: 0.56,
  starsOpacity: 0,
  mosqueGlow: 0.14,
  accentDot: '#FFD678',
};

const PALETTE_DUHA: LandscapePalette = {
  sky: ['#197387', '#4EAAB5', '#9BDAD4', '#E3F6EE'],
  horizon: ['#F3FCF7', '#A7E6D7'],
  horizonOpacity: 0.45,
  sunOrb: ['#FFFFFF', '#FFF1BD', '#F7C95C'],
  sunGlow: ['#FFFBE0', '#FFE494'],
  cloud: ['#FFFFFF', '#BCE3DE'],
  cloudOpacity: 0.74,
  mtnFar: ['#78B7A6', '#468F7C'],
  mtnMid: ['#438F7B', '#216A58'],
  mist: '#D9F5EC',
  mistOpacity: 0.28,
  water: ['#8ED4C8', '#2C7565'],
  hillLeft: ['#237E69', '#14614F', '#0B4134'],
  hillRight: ['#1A6D5A', '#0F5243', '#08352B'],
  rim: '#C8F8E7',
  rimOpacity: 0.65,
  trees: '#072C24',
  birdsOpacity: 0.32,
  starsOpacity: 0,
  mosqueGlow: 0,
  accentDot: '#74DFC3',
};

const PALETTE_DHUHR: LandscapePalette = {
  sky: ['#14667B', '#3E9BA8', '#89CFC8', '#D7F1E7'],
  horizon: ['#EEFAF4', '#98DFD1'],
  horizonOpacity: 0.42,
  sunOrb: ['#FFFFFF', '#FFF4C7', '#F6CC63'],
  sunGlow: ['#FFFFFF', '#FFE89E'],
  cloud: ['#FFFFFF', '#B5DFDA'],
  cloudOpacity: 0.66,
  mtnFar: ['#69A899', '#39816F'],
  mtnMid: ['#357F6C', '#195E4D'],
  mist: '#D0F0E6',
  mistOpacity: 0.24,
  water: ['#7AC5BA', '#216758'],
  hillLeft: ['#1B745E', '#105A48', '#093B2F'],
  hillRight: ['#146350', '#0C4C3D', '#062F25'],
  rim: '#B2F3DC',
  rimOpacity: 0.58,
  trees: '#05271F',
  birdsOpacity: 0.14,
  starsOpacity: 0,
  mosqueGlow: 0,
  accentDot: '#6CD9BC',
};

const PALETTE_ASR: LandscapePalette = {
  sky: ['#255A70', '#638C8B', '#D8B173', '#F9DA98'],
  horizon: ['#FFE6A6', '#E5A85C'],
  horizonOpacity: 0.68,
  sunOrb: ['#FFF9DF', '#FFD06E', '#E89B3C'],
  sunGlow: ['#FFE9A6', '#F2AE52'],
  cloud: ['#FFF0CC', '#C59A6E'],
  cloudOpacity: 0.64,
  mtnFar: ['#899577', '#556E5B'],
  mtnMid: ['#4D6C59', '#274A3D'],
  mist: '#F8D494',
  mistOpacity: 0.3,
  water: ['#CCA674', '#315347'],
  hillLeft: ['#2C5F4E', '#1B4639', '#0E2D24'],
  hillRight: ['#225041', '#14392E', '#0A231C'],
  rim: '#FFE099',
  rimOpacity: 0.78,
  trees: '#091E18',
  birdsOpacity: 0.62,
  starsOpacity: 0,
  mosqueGlow: 0.08,
  accentDot: '#F0C060',
};

const PALETTE_MAGHRIB: LandscapePalette = {
  sky: ['#181F40', '#5A3256', '#C25852', '#F59E5B'],
  horizon: ['#FFC170', '#E06B50'],
  horizonOpacity: 0.84,
  sunOrb: ['#FFF1CC', '#FFB25B', '#DF5E3A'],
  sunGlow: ['#FFC678', '#E56D4C'],
  cloud: ['#FFD1A8', '#8D4960'],
  cloudOpacity: 0.72,
  mtnFar: ['#693F54', '#3B2A40'],
  mtnMid: ['#3D2D42', '#1D2030'],
  mist: '#FA9F64',
  mistOpacity: 0.32,
  water: ['#C46C5D', '#28273B'],
  hillLeft: ['#253140', '#16252F', '#0C181E'],
  hillRight: ['#1D2A37', '#101F27', '#081318'],
  rim: '#FFB96E',
  rimOpacity: 0.86,
  trees: '#071015',
  birdsOpacity: 0.44,
  starsOpacity: 0.24,
  mosqueGlow: 0.86,
  accentDot: '#F59E5B',
};

const PALETTE_ISHA: LandscapePalette = {
  sky: ['#08131D', '#0F2432', '#183C47', '#235156'],
  horizon: ['#4A9B90', '#1D464C'],
  horizonOpacity: 0.32,
  sunOrb: ['#FFE5B0', '#F0A458', '#C86442'],
  sunGlow: ['#F6B87A', '#C86442'],
  cloud: ['#38616D', '#152B35'],
  cloudOpacity: 0.34,
  mtnFar: ['#1A3C44', '#102A31'],
  mtnMid: ['#122F35', '#0A2024'],
  mist: '#58B5A6',
  mistOpacity: 0.16,
  water: ['#1E464E', '#0B1E23'],
  hillLeft: ['#113332', '#0A2525', '#061718'],
  hillRight: ['#0D2A2A', '#081E1F', '#041213'],
  rim: '#6CD9BC',
  rimOpacity: 0.42,
  trees: '#040F10',
  birdsOpacity: 0,
  starsOpacity: 0.88,
  mosqueGlow: 0.96,
  accentDot: '#6CD9BC',
};

interface PaletteKeyframe {
  min: number;
  palette: LandscapePalette;
}

function clamp(v: number, lo: number, hi: number): number {
  return Math.max(lo, Math.min(hi, v));
}

function lerp(a: number, b: number, t: number): number {
  return a + (b - a) * t;
}

function smoothstep(t: number): number {
  const c = clamp(t, 0, 1);
  return c * c * (3 - 2 * c);
}

function hexToRgb(hex: string): [number, number, number] {
  const clean = hex.replace('#', '');
  const n = Number.parseInt(clean, 16);
  return [(n >> 16) & 255, (n >> 8) & 255, n & 255];
}

function rgbToHex(r: number, g: number, b: number): string {
  const toHex = (v: number) => clamp(Math.round(v), 0, 255).toString(16).padStart(2, '0');
  return `#${toHex(r)}${toHex(g)}${toHex(b)}`;
}

function lerpColor(hexA: string, hexB: string, t: number): string {
  const [r1, g1, b1] = hexToRgb(hexA);
  const [r2, g2, b2] = hexToRgb(hexB);
  return rgbToHex(lerp(r1, r2, t), lerp(g1, g2, t), lerp(b1, b2, t));
}

function lerpPalette(a: LandscapePalette, b: LandscapePalette, t: number): LandscapePalette {
  return {
    sky: [
      lerpColor(a.sky[0], b.sky[0], t),
      lerpColor(a.sky[1], b.sky[1], t),
      lerpColor(a.sky[2], b.sky[2], t),
      lerpColor(a.sky[3], b.sky[3], t),
    ],
    horizon: [lerpColor(a.horizon[0], b.horizon[0], t), lerpColor(a.horizon[1], b.horizon[1], t)],
    horizonOpacity: lerp(a.horizonOpacity, b.horizonOpacity, t),
    sunOrb: [
      lerpColor(a.sunOrb[0], b.sunOrb[0], t),
      lerpColor(a.sunOrb[1], b.sunOrb[1], t),
      lerpColor(a.sunOrb[2], b.sunOrb[2], t),
    ],
    sunGlow: [lerpColor(a.sunGlow[0], b.sunGlow[0], t), lerpColor(a.sunGlow[1], b.sunGlow[1], t)],
    cloud: [lerpColor(a.cloud[0], b.cloud[0], t), lerpColor(a.cloud[1], b.cloud[1], t)],
    cloudOpacity: lerp(a.cloudOpacity, b.cloudOpacity, t),
    mtnFar: [lerpColor(a.mtnFar[0], b.mtnFar[0], t), lerpColor(a.mtnFar[1], b.mtnFar[1], t)],
    mtnMid: [lerpColor(a.mtnMid[0], b.mtnMid[0], t), lerpColor(a.mtnMid[1], b.mtnMid[1], t)],
    mist: lerpColor(a.mist, b.mist, t),
    mistOpacity: lerp(a.mistOpacity, b.mistOpacity, t),
    water: [lerpColor(a.water[0], b.water[0], t), lerpColor(a.water[1], b.water[1], t)],
    hillLeft: [
      lerpColor(a.hillLeft[0], b.hillLeft[0], t),
      lerpColor(a.hillLeft[1], b.hillLeft[1], t),
      lerpColor(a.hillLeft[2], b.hillLeft[2], t),
    ],
    hillRight: [
      lerpColor(a.hillRight[0], b.hillRight[0], t),
      lerpColor(a.hillRight[1], b.hillRight[1], t),
      lerpColor(a.hillRight[2], b.hillRight[2], t),
    ],
    rim: lerpColor(a.rim, b.rim, t),
    rimOpacity: lerp(a.rimOpacity, b.rimOpacity, t),
    trees: lerpColor(a.trees, b.trees, t),
    birdsOpacity: lerp(a.birdsOpacity, b.birdsOpacity, t),
    starsOpacity: lerp(a.starsOpacity, b.starsOpacity, t),
    mosqueGlow: lerp(a.mosqueGlow, b.mosqueGlow, t),
    accentDot: lerpColor(a.accentDot, b.accentDot, t),
  };
}

function safeTimezone(zone: string | undefined | null): string {
  const candidate = zone?.trim();
  if (!candidate) return 'UTC';
  try {
    new Intl.DateTimeFormat('en-US', { timeZone: candidate }).format(new Date(0));
    return candidate;
  } catch {
    try {
      return Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC';
    } catch {
      return 'UTC';
    }
  }
}

/**
 * Returns fractional minutes since midnight [0, 1440) for an epoch timestamp in `timezone`.
 */
export function getMinutesOfDayInTimezone(epochMs: number, timezone: string): number {
  const tz = safeTimezone(timezone);
  const fmt = new Intl.DateTimeFormat('en-US', {
    timeZone: tz,
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
    hourCycle: 'h23',
  });
  const parts = fmt.formatToParts(new Date(epochMs));
  const num = (type: string) => Number(parts.find((p) => p.type === type)?.value ?? 0);
  const rawHour = num('hour');
  const hour = rawHour === 24 ? 0 : rawHour;
  const minute = num('minute');
  const second = num('second');
  return hour * 60 + minute + second / 60;
}

/**
 * Derives astronomical prayer anchor minutes from a user's actual daily schedule so
 * Sunrise, Dhuhr, Asr, Maghrib, and Isha sky phases align with their real city & season.
 */
export function extractPrayerAnchors(
  prayers: readonly PrayerScheduleItemDto[] | null | undefined,
  timezone: string
): PrayerAnchors {
  if (!prayers || prayers.length === 0) return CANONICAL_PRAYER_ANCHORS;

  const byName = new Map<PrayerName, PrayerScheduleItemDto>();
  for (const item of prayers) {
    byName.set(item.prayer, item);
  }

  const fajrItem = byName.get('fajr');
  const dhuhrItem = byName.get('dhuhr');
  const asrItem = byName.get('asr');
  const maghribItem = byName.get('maghrib');
  const ishaItem = byName.get('isha');

  if (!fajrItem || !dhuhrItem || !asrItem || !maghribItem || !ishaItem) {
    return CANONICAL_PRAYER_ANCHORS;
  }

  const parseMin = (iso: string): number | null => {
    const ms = Date.parse(iso);
    if (Number.isNaN(ms)) return null;
    return getMinutesOfDayInTimezone(ms, timezone);
  };

  const fajr = parseMin(fajrItem.window_start);
  const sunrise = parseMin(fajrItem.window_end);
  const dhuhr = parseMin(dhuhrItem.window_start);
  const asr = parseMin(asrItem.window_start);
  const maghrib = parseMin(maghribItem.window_start);
  const rawIsha = parseMin(ishaItem.window_start);

  if (
    fajr === null ||
    sunrise === null ||
    dhuhr === null ||
    asr === null ||
    maghrib === null ||
    rawIsha === null
  ) {
    return CANONICAL_PRAYER_ANCHORS;
  }

  // Handle extreme high-latitude summer where Isha wraps slightly after midnight
  const isha = rawIsha <= maghrib ? Math.min(1425, maghrib + 90) : rawIsha;

  // Verify strict ascending order across the day
  if (
    !(
      fajr > 15 &&
      sunrise > fajr + 15 &&
      dhuhr > sunrise + 30 &&
      asr > dhuhr + 20 &&
      maghrib > asr + 20 &&
      isha > maghrib + 15 &&
      isha < 1435
    )
  ) {
    return CANONICAL_PRAYER_ANCHORS;
  }

  return {
    fajr,
    sunrise,
    duha: (sunrise + dhuhr) / 2,
    dhuhr,
    asr,
    maghrib,
    isha,
  };
}

function buildKeyframes(anchors: PrayerAnchors): PaletteKeyframe[] {
  const preFajr = Math.max(1, anchors.fajr - 55);
  const postIsha = Math.min(1439, anchors.isha + 95);

  return [
    { min: 0, palette: PALETTE_DEEP_NIGHT },
    { min: preFajr, palette: PALETTE_DEEP_NIGHT },
    { min: anchors.fajr, palette: PALETTE_FAJR },
    { min: anchors.sunrise, palette: PALETTE_SUNRISE },
    { min: anchors.duha, palette: PALETTE_DUHA },
    { min: anchors.dhuhr, palette: PALETTE_DHUHR },
    { min: anchors.asr, palette: PALETTE_ASR },
    { min: anchors.maghrib, palette: PALETTE_MAGHRIB },
    { min: anchors.isha, palette: PALETTE_ISHA },
    { min: postIsha, palette: PALETTE_DEEP_NIGHT },
    { min: 1440, palette: PALETTE_DEEP_NIGHT },
  ];
}

export function getDayPhaseLabel(
  minutesOfDay: number,
  anchors: PrayerAnchors = CANONICAL_PRAYER_ANCHORS
): string {
  const m = ((minutesOfDay % 1440) + 1440) % 1440;
  if (m < anchors.fajr - 25) return 'Late Night';
  if (m < anchors.sunrise - 15) return 'Fajr Dawn';
  if (m < anchors.sunrise + 55) return 'Sunrise';
  if (m < anchors.dhuhr - 30) return 'Duha Morning';
  if (m < anchors.asr - 25) return 'Dhuhr';
  if (m < anchors.maghrib - 30) return 'Asr Golden';
  if (m < anchors.isha - 10) return 'Maghrib Dusk';
  return 'Isha Night';
}

export function formatPrayerPeriod(
  startIso: string,
  endIso: string,
  timezone: string,
  use24Hour = true
): string {
  const start = formatTimeInTimezone(startIso, timezone, use24Hour);
  const end = formatTimeInTimezone(endIso, timezone, use24Hour);
  return `${start} – ${end}`;
}

function formatShortDateLabel(dateStr: string | null | undefined): string | null {
  if (!dateStr) return null;
  const { year, month, day } = parseYyyyMmDd(dateStr);
  if (!year || !month || !day) return null;
  const dt = new Date(Date.UTC(year, month - 1, day, 12, 0, 0));
  if (Number.isNaN(dt.getTime())) return null;
  return new Intl.DateTimeFormat('en-US', {
    timeZone: 'UTC',
    weekday: 'short',
    month: 'short',
    day: 'numeric',
  }).format(dt);
}

function formatCountdownDuration(ms: number): string {
  const clampedMs = Math.max(0, ms);
  if (clampedMs < 60_000) return '< 1m';
  return formatDurationShort(clampedMs);
}

/**
 * Resolves the prominent current/next prayer heading, start–end period, countdown pill text,
 * and 5-section segmented live progress (0..1 per prayer) displayed in `DayLandscapeBanner`
 * with cross-platform parity.
 */
export function resolveBannerPrayerState(
  input: ResolveBannerPrayerStateInput
): BannerPrayerState {
  const {
    prayers,
    nowMs,
    timezone,
    use24Hour = true,
    isToday = true,
    selectedDate = null,
  } = input;

  const validWindows: Array<{
    item: PrayerScheduleItemDto;
    startMs: number;
    endMs: number;
  }> = [];

  if (prayers) {
    for (const item of prayers) {
      const startMs = Date.parse(item.window_start);
      const endMs = Date.parse(item.window_end);
      if (Number.isNaN(startMs) || Number.isNaN(endMs)) continue;
      validWindows.push({ item, startMs, endMs });
    }
  }

  if (!isToday) {
    const todayInTz = getTodayInTimezone(timezone, new Date(nowMs));
    let isPast = false;
    if (selectedDate && selectedDate !== todayInTz) {
      isPast = selectedDate < todayInTz;
    } else if (validWindows.length > 0) {
      const lastEndMs = Math.max(...validWindows.map((w) => w.endMs));
      isPast = nowMs >= lastEndMs;
    }

    return {
      kind: isPast ? 'past_date' : 'future_date',
      title: isPast ? 'Past Schedule' : 'Upcoming Schedule',
      periodText: formatShortDateLabel(selectedDate),
      countdownText: null,
      isActivePrayerLogged: false,
      progress: isPast ? 1 : 0,
      segmentProgresses: isPast ? [1, 1, 1, 1, 1] : [0, 0, 0, 0, 0],
      activeSegmentIndex: null,
      prayer: null,
    };
  }

  if (validWindows.length === 0) {
    return {
      kind: 'empty',
      title: 'Prayer Schedule',
      periodText: null,
      countdownText: null,
      isActivePrayerLogged: false,
      progress: 0,
      segmentProgresses: [0, 0, 0, 0, 0],
      activeSegmentIndex: null,
      prayer: null,
    };
  }

  const byPrayer = new Map<
    PrayerName,
    { item: PrayerScheduleItemDto; startMs: number; endMs: number }
  >();
  for (const w of validWindows) {
    byPrayer.set(w.item.prayer, w);
  }

  const segmentProgresses: FiveSegmentProgresses = [0, 0, 0, 0, 0];
  let activeWindow: { item: PrayerScheduleItemDto; startMs: number; endMs: number } | null = null;
  let activeSegmentIndex: number | null = null;
  let nextWindow: { item: PrayerScheduleItemDto; startMs: number; endMs: number } | null = null;

  for (let i = 0; i < PRAYER_NAMES.length; i++) {
    const w = byPrayer.get(PRAYER_NAMES[i]);
    if (!w) continue;

    if (nowMs >= w.endMs) {
      segmentProgresses[i] = 1;
    } else if (nowMs >= w.startMs && nowMs < w.endMs) {
      const duration = Math.max(1, w.endMs - w.startMs);
      segmentProgresses[i] = clamp((nowMs - w.startMs) / duration, 0, 1);
      if (!activeWindow) {
        activeWindow = w;
        activeSegmentIndex = i;
      }
    } else {
      segmentProgresses[i] = 0;
      if (!nextWindow || w.startMs < nextWindow.startMs) {
        nextWindow = w;
      }
    }
  }

  if (activeWindow && activeSegmentIndex !== null) {
    const remainingMs = Math.max(0, activeWindow.endMs - nowMs);
    const isActivePrayerLogged = activeWindow.item.log !== null;
    return {
      kind: 'active',
      title: PRAYER_LABELS[activeWindow.item.prayer],
      periodText: formatPrayerPeriod(
        activeWindow.item.window_start,
        activeWindow.item.window_end,
        timezone,
        use24Hour
      ),
      countdownText: isActivePrayerLogged ? null : `${formatCountdownDuration(remainingMs)} left`,
      isActivePrayerLogged,
      progress: segmentProgresses[activeSegmentIndex],
      segmentProgresses,
      activeSegmentIndex,
      prayer: activeWindow.item.prayer,
    };
  }

  if (nextWindow) {
    const remainingMs = Math.max(0, nextWindow.startMs - nowMs);
    const isNextLogged = nextWindow.item.log !== null;
    return {
      kind: 'upcoming',
      title: `Next: ${PRAYER_LABELS[nextWindow.item.prayer]}`,
      periodText: formatPrayerPeriod(
        nextWindow.item.window_start,
        nextWindow.item.window_end,
        timezone,
        use24Hour
      ),
      countdownText: isNextLogged ? null : `in ${formatCountdownDuration(remainingMs)}`,
      isActivePrayerLogged: false,
      progress: 0,
      segmentProgresses,
      activeSegmentIndex: null,
      prayer: nextWindow.item.prayer,
    };
  }

  return {
    kind: 'all_passed',
    title: 'Day Complete',
    periodText: null,
    countdownText: null,
    isActivePrayerLogged: false,
    progress: 1,
    segmentProgresses: [1, 1, 1, 1, 1],
    activeSegmentIndex: null,
    prayer: null,
  };
}

export function computeDayLandscapeFrame(
  minutesOfDay: number,
  anchors: PrayerAnchors = CANONICAL_PRAYER_ANCHORS
): DayLandscapeFrame {
  const m = ((minutesOfDay % 1440) + 1440) % 1440;
  const keyframes = buildKeyframes(anchors);

  let a = keyframes[0];
  let b = keyframes[1];
  for (let i = 0; i < keyframes.length - 1; i++) {
    if (m >= keyframes[i].min && m <= keyframes[i + 1].min) {
      a = keyframes[i];
      b = keyframes[i + 1];
      break;
    }
  }

  const span = Math.max(0.001, b.min - a.min);
  const t = smoothstep((m - a.min) / span);
  const palette = lerpPalette(a.palette, b.palette, t);

  // Sun arc anchored directly to sunrise & maghrib so the orb rises and sets
  // right inside the valley saddle beside the hillside sanctuary silhouette.
  const daySpan = Math.max(120, anchors.maghrib - anchors.sunrise);
  const sunRiseEdge = anchors.sunrise - daySpan * 0.05;
  const sunSetEdge = anchors.maghrib + daySpan * 0.048;
  const sunProgress = (m - sunRiseEdge) / Math.max(1, sunSetEdge - sunRiseEdge);
  const clampedP = clamp(sunProgress, -0.08, 1.08);
  const sunX = 248 + clampedP * 286;
  const sunSin = Math.sin(clamp(sunProgress, -0.12, 1.12) * Math.PI);
  const sunY = 258 - sunSin * 174;

  let sunOpacity = 0;
  if (m >= sunRiseEdge - 28 && m <= sunSetEdge + 28) {
    const fadeIn = smoothstep((m - (sunRiseEdge - 28)) / 46);
    const fadeOut = 1 - smoothstep((m - (sunSetEdge - 18)) / 46);
    sunOpacity = clamp(fadeIn * fadeOut, 0, 1);
  }

  // Crescent moon arc spans Maghrib+15 through midnight until Sunrise-35
  const moonStart = Math.min(1430, anchors.maghrib + 15);
  const moonEnd = Math.max(10, anchors.sunrise - 35);
  const nightSpan = Math.max(60, 1440 - moonStart + moonEnd);
  let nightElapsed = -1;
  if (m >= moonStart) {
    nightElapsed = m - moonStart;
  } else if (m <= moonEnd) {
    nightElapsed = m + (1440 - moonStart);
  }

  let moonOpacity = 0;
  let moonX = 240;
  let moonY = 250;
  if (nightElapsed >= 0 && nightElapsed <= nightSpan) {
    const mp = nightElapsed / nightSpan;
    moonX = 205 + mp * 340;
    moonY = 228 - Math.sin(mp * Math.PI) * 144;
    const mFadeIn = smoothstep(mp / 0.14);
    const mFadeOut = 1 - smoothstep((mp - 0.84) / 0.16);
    moonOpacity = clamp(mFadeIn * mFadeOut, 0, 1);
  }

  const sunDominant = sunOpacity >= moonOpacity;
  const horizonGlowX = sunOpacity > 0.1 ? lerp(400, sunX, 0.55) : lerp(400, moonX, 0.35);
  const reflectX = clamp(sunDominant ? sunX : moonX, 210, 565);
  const reflectColor = sunDominant ? palette.sunOrb[1] : '#B8F5E3';
  const reflectOpacity = Math.max(sunOpacity * 0.72, moonOpacity * 0.56, 0.22);

  return {
    minutesOfDay: m,
    phaseLabel: getDayPhaseLabel(m, anchors),
    palette,
    celestial: {
      sunX,
      sunY,
      sunOpacity,
      moonX,
      moonY,
      moonOpacity,
      horizonGlowX,
      reflectX,
      reflectColor,
      reflectOpacity,
    },
  };
}

// Deterministic starfield shared identically across renders (zero flicker on re-render)
function createDeterministicStars(): readonly StarSpec[] {
  const result: StarSpec[] = [];
  let seed = 4219;
  const nextRand = () => {
    seed = (seed * 1664525 + 1013904223) % 4294967296;
    return seed / 4294967296;
  };

  for (let i = 0; i < 42; i++) {
    const x = 18 + nextRand() * 764;
    const y = 14 + nextRand() * 190;
    const r = 0.75 + nextRand() * 1.3;
    const baseOpacity = 0.48 + nextRand() * 0.52;
    const twinkleDelaySec = Number((nextRand() * 4.5).toFixed(2));
    const twinkleDurationSec = Number((2.6 + nextRand() * 2.8).toFixed(2));
    result.push({
      x: Number(x.toFixed(1)),
      y: Number(y.toFixed(1)),
      r: Number(r.toFixed(2)),
      fill: i % 5 === 0 ? '#C7F6E6' : '#FFFFFF',
      baseOpacity: Number(baseOpacity.toFixed(2)),
      twinkleDelaySec,
      twinkleDurationSec,
    });
  }
  return result;
}

export const LANDSCAPE_STARS: readonly StarSpec[] = createDeterministicStars();

export const LANDSCAPE_DIAMOND_STARS: readonly DiamondStarSpec[] = [
  { x: 142, y: 58, size: 4.5, twinkleDelaySec: 0.4 },
  { x: 465, y: 42, size: 5.2, twinkleDelaySec: 1.7 },
  { x: 692, y: 68, size: 4.0, twinkleDelaySec: 2.9 },
];

export const WATER_SHIMMER_BARS: readonly WaterShimmerSpec[] = Array.from({ length: 8 }, (_, i) => ({
  y: Number((295 + i * 5.3).toFixed(1)),
  width: Number(Math.max(16, 70 - i * 6.4).toFixed(1)),
  height: i < 3 ? 2.3 : 1.9,
  opacity: Number((0.76 - i * 0.068).toFixed(2)),
  phaseOffset: (i % 2 === 0 ? 1 : -1) * (2.5 + i * 0.55),
}));
