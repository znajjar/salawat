export interface DiceBearStyle {
  id: string;
  label: string;
  category: string;
}

export type DiceBearBackgroundMode = 'auto' | 'solid' | 'gradient';

export const DICEBEAR_BACKGROUND_MODES: readonly { value: DiceBearBackgroundMode; label: string }[] = [
  { value: 'auto', label: 'Auto' },
  { value: 'solid', label: 'Solid' },
  { value: 'gradient', label: 'Gradient' },
] as const;

export interface DiceBearSwatch {
  hex: string;
  name: string;
}

export interface DiceBearConfig {
  style: string;
  seed: string;
  flip: boolean;
  scale: number;
  rotate: number;
  backgroundMode: DiceBearBackgroundMode;
  backgroundColor: string;
  backgroundColor2: string;
  styleOptions: Record<string, string>;
}

export type DiceBearTraitOption =
  | {
      kind: 'variant';
      key: string;
      label: string;
      values: string[];
      probabilityKey: string | null;
    }
  | {
      kind: 'color';
      key: string;
      label: string;
      swatches: string[];
    };

export const DICEBEAR_API_VERSION = '9.x';
export const DICEBEAR_BASE_URL = `https://api.dicebear.com/${DICEBEAR_API_VERSION}`;

export const DICEBEAR_STYLES: readonly DiceBearStyle[] = [
  { id: 'adventurer', label: 'Adventurer', category: 'Characters' },
  { id: 'avataaars', label: 'Avataaars', category: 'Characters' },
  { id: 'lorelei', label: 'Lorelei', category: 'Characters' },
  { id: 'micah', label: 'Micah', category: 'Characters' },
  { id: 'notionists', label: 'Notionists', category: 'Characters' },
  { id: 'open-peeps', label: 'Open Peeps', category: 'Characters' },
  { id: 'personas', label: 'Personas', category: 'Characters' },
  { id: 'big-smile', label: 'Big Smile', category: 'Characters' },
  { id: 'big-ears', label: 'Big Ears', category: 'Characters' },
  { id: 'miniavs', label: 'Miniavs', category: 'Characters' },
  { id: 'dylan', label: 'Dylan', category: 'Characters' },
  { id: 'pixel-art', label: 'Pixel Art', category: 'Retro' },
  { id: 'bottts', label: 'Bottts', category: 'Fun' },
  { id: 'bottts-neutral', label: 'Bottts Face', category: 'Fun' },
  { id: 'fun-emoji', label: 'Fun Emoji', category: 'Fun' },
  { id: 'thumbs', label: 'Thumbs', category: 'Fun' },
  { id: 'croodles', label: 'Croodles', category: 'Fun' },
  { id: 'adventurer-neutral', label: 'Simple Face', category: 'Minimal' },
  { id: 'lorelei-neutral', label: 'Line Face', category: 'Minimal' },
  { id: 'initials', label: 'Initials', category: 'Minimal' },
  { id: 'shapes', label: 'Shapes', category: 'Abstract' },
  { id: 'rings', label: 'Rings', category: 'Abstract' },
  { id: 'glass', label: 'Glass', category: 'Abstract' },
  { id: 'icons', label: 'Icons', category: 'Abstract' },
  { id: 'identicon', label: 'Identicon', category: 'Abstract' },
] as const;

export const DICEBEAR_STYLE_CATEGORIES: readonly string[] = [
  'All',
  ...Array.from(new Set(DICEBEAR_STYLES.map((s) => s.category))),
];

export const DICEBEAR_BACKGROUND_SWATCHES: readonly DiceBearSwatch[] = [
  { hex: 'a7f2d9', name: 'Mint' },
  { hex: '0f6b56', name: 'Emerald' },
  { hex: 'ffe5b4', name: 'Sand Gold' },
  { hex: 'c5932c', name: 'Amber' },
  { hex: 'b6e3f4', name: 'Sky' },
  { hex: 'c0aede', name: 'Lavender' },
  { hex: 'd1d4f9', name: 'Periwinkle' },
  { hex: 'ffd5dc', name: 'Blush' },
  { hex: 'ffdfbf', name: 'Peach' },
  { hex: 'c7f9cc', name: 'Sage' },
  { hex: 'fde68a', name: 'Sunbeam' },
  { hex: 'fbcfe8', name: 'Rose' },
  { hex: 'e2e8f0', name: 'Mist' },
  { hex: '1e293b', name: 'Night' },
  { hex: '312e81', name: 'Indigo' },
  { hex: 'transparent', name: 'Clear' },
] as const;

export const DICEBEAR_SEED_WORDS: readonly string[] = [
  'Fajr',
  'Noor',
  'Qamar',
  'Sabr',
  'Barakah',
  'Huda',
  'Salam',
  'Safa',
  'Marwa',
  'Hilal',
  'Najm',
  'Rayan',
  'Zayd',
  'Ameen',
  'Kareem',
  'Sadiq',
] as const;

export const AVATAR_FALLBACK_COLORS: readonly string[] = [
  '#0F6B56',
  '#1D6F8A',
  '#B57C1F',
  '#5C4B99',
  '#9E4747',
  '#2E6F40',
] as const;

const URL_REGEX = /^https?:\/\/api\.dicebear\.com\/9\.x\/([a-z0-9-]+)\/(png|svg|webp|jpg)(?:\?(.*))?$/i;
const HEX_6_REGEX = /^[a-fA-F0-9]{6}$/;

export function defaultDiceBearConfig(seed = 'Salawat'): DiceBearConfig {
  return {
    style: 'adventurer',
    seed: seed.trim() || 'Salawat',
    flip: false,
    scale: 100,
    rotate: 0,
    backgroundMode: 'auto',
    backgroundColor: 'a7f2d9',
    backgroundColor2: 'ffe5b4',
    styleOptions: {},
  };
}

export function randomDiceBearSeed(): string {
  const word = DICEBEAR_SEED_WORDS[Math.floor(Math.random() * DICEBEAR_SEED_WORDS.length)];
  const suffix = 100 + Math.floor(Math.random() * 899);
  return `${word}-${suffix}`;
}

export function randomDiceBearStyleId(): string {
  return DICEBEAR_STYLES[Math.floor(Math.random() * DICEBEAR_STYLES.length)].id;
}

function sanitizeStyle(styleId: string): string {
  const clean = styleId.trim().toLowerCase().replace(/[^a-z0-9-]/g, '');
  return clean || 'adventurer';
}

function sanitizeColor(color: string, fallback = 'a7f2d9'): string {
  const clean = color.trim().replace(/^#/, '').toLowerCase();
  if (clean === 'transparent') return 'transparent';
  if (HEX_6_REGEX.test(clean)) return clean;
  return fallback;
}

function encodeParam(value: string): string {
  return encodeURIComponent(value);
}

function decodeParam(value: string): string {
  try {
    return decodeURIComponent(value.replace(/\+/g, '%20'));
  } catch {
    return value;
  }
}

export function diceBearSchemaUrl(styleId: string): string {
  return `${DICEBEAR_BASE_URL}/${sanitizeStyle(styleId)}/schema.json`;
}

export function diceBearStylePreviewUrl(styleId: string, seed: string, size = 96): string {
  const cleanSeed = seed.trim() || 'Salawat';
  const clampedSize = Math.min(256, Math.max(32, Math.round(size)));
  return `${DICEBEAR_BASE_URL}/${sanitizeStyle(styleId)}/png?seed=${encodeParam(cleanSeed)}&size=${clampedSize}`;
}

export function buildDiceBearUrl(config: DiceBearConfig, size = 256): string {
  const style = sanitizeStyle(config.style);
  const params: Array<[string, string]> = [];

  params.push(['seed', config.seed.trim() || 'Salawat']);
  params.push(['size', String(Math.min(512, Math.max(32, Math.round(size))))]);

  if (config.flip) {
    params.push(['flip', 'true']);
  }

  const clampedScale = Math.min(150, Math.max(50, Math.round(config.scale)));
  if (clampedScale !== 100) {
    params.push(['scale', String(clampedScale)]);
  }

  const normalizedRotate = ((Math.round(config.rotate) % 360) + 360) % 360;
  if (normalizedRotate !== 0) {
    params.push(['rotate', String(normalizedRotate)]);
  }

  if (config.backgroundMode === 'solid') {
    params.push(['backgroundType', 'solid']);
    params.push(['backgroundColor', sanitizeColor(config.backgroundColor)]);
  } else if (config.backgroundMode === 'gradient') {
    const c1 = sanitizeColor(config.backgroundColor, 'a7f2d9');
    const c2 = sanitizeColor(config.backgroundColor2, 'ffe5b4');
    params.push(['backgroundType', 'gradientLinear']);
    params.push(['backgroundColor', `${c1},${c2}`]);
  }

  const sortedOptionKeys = Object.keys(config.styleOptions).sort((a, b) => a.localeCompare(b));
  for (const key of sortedOptionKeys) {
    const cleanKey = key.trim();
    const cleanVal = (config.styleOptions[key] ?? '').trim();
    if (cleanKey && cleanVal) {
      params.push([cleanKey, cleanVal]);
    }
  }

  const query = params.map(([k, v]) => `${encodeParam(k)}=${encodeParam(v)}`).join('&');
  return `${DICEBEAR_BASE_URL}/${style}/png?${query}`;
}

export function parseDiceBearUrl(url: string | null | undefined): DiceBearConfig | null {
  if (!url || !url.trim()) return null;
  const match = URL_REGEX.exec(url.trim());
  if (!match) return null;

  const style = match[1].toLowerCase();
  const rawQuery = match[3] ?? '';

  let seed = 'Salawat';
  let flip = false;
  let scale = 100;
  let rotate = 0;
  let bgType: string | null = null;
  let bgColors: string[] = [];
  const styleOptions: Record<string, string> = {};

  if (rawQuery) {
    for (const pair of rawQuery.split('&')) {
      if (!pair) continue;
      const idx = pair.indexOf('=');
      const rawKey = idx >= 0 ? pair.slice(0, idx) : pair;
      const rawVal = idx >= 0 ? pair.slice(idx + 1) : '';
      const key = decodeParam(rawKey);
      const value = decodeParam(rawVal);

      switch (key) {
        case 'seed':
          if (value.trim()) seed = value;
          break;
        case 'size':
        case 'radius':
          break;
        case 'flip':
          flip = value.toLowerCase() === 'true';
          break;
        case 'scale': {
          const parsed = Number.parseInt(value, 10);
          scale = Number.isNaN(parsed) ? 100 : Math.min(150, Math.max(50, parsed));
          break;
        }
        case 'rotate': {
          const parsed = Number.parseInt(value, 10);
          rotate = Number.isNaN(parsed) ? 0 : ((parsed % 360) + 360) % 360;
          break;
        }
        case 'backgroundType':
          bgType = value;
          break;
        case 'backgroundColor':
          bgColors = value
            .split(',')
            .map((part) => part.trim().replace(/^#/, '').toLowerCase())
            .filter((clean) => clean === 'transparent' || HEX_6_REGEX.test(clean));
          break;
        default:
          if (key.trim() && value.trim()) {
            styleOptions[key] = value;
          }
          break;
      }
    }
  }

  let backgroundMode: DiceBearBackgroundMode = 'auto';
  if (bgType?.toLowerCase() === 'gradientlinear' && bgColors.length >= 2) {
    backgroundMode = 'gradient';
  } else if (bgColors.length >= 2) {
    backgroundMode = 'gradient';
  } else if (bgColors.length === 1) {
    backgroundMode = 'solid';
  }

  return {
    style,
    seed,
    flip,
    scale,
    rotate,
    backgroundMode,
    backgroundColor: bgColors[0] ?? 'a7f2d9',
    backgroundColor2: bgColors[1] ?? 'ffe5b4',
    styleOptions,
  };
}

export function formatDiceBearLabel(raw: string): string {
  if (!raw.trim()) return raw;
  const spaced = raw
    .replace(/([a-z])([A-Z])/g, '$1 $2')
    .replace(/([a-zA-Z])(\d+)/g, '$1 $2')
    .replace(/_/g, ' ')
    .replace(/-/g, ' ')
    .trim();

  return spaced
    .split(/\s+/)
    .map((word) => {
      if (/^\d+$/.test(word)) {
        return String(Number.parseInt(word, 10));
      }
      return word.charAt(0).toUpperCase() + word.slice(1);
    })
    .join(' ');
}

const IGNORED_SCHEMA_KEYS = new Set([
  'seed',
  'flip',
  'rotate',
  'scale',
  'radius',
  'size',
  'backgroundColor',
  'backgroundType',
  'backgroundRotation',
  'translateX',
  'translateY',
  'clip',
  'randomizeIds',
]);

const SCHEMA_PRIORITY_ORDER: readonly string[] = [
  'skinColor',
  'hair',
  'hairColor',
  'top',
  'eyes',
  'eyebrows',
  'mouth',
  'nose',
  'glasses',
  'accessories',
  'facialHair',
  'facialHairColor',
  'clothing',
  'clothesColor',
  'hat',
  'earrings',
  'features',
  'head',
  'face',
  'baseColor',
];

interface RawSchemaProperty {
  items?: {
    enum?: unknown[];
    pattern?: string;
  };
  default?: unknown[];
}

export function parseDiceBearSchema(schemaInput: string | Record<string, unknown>): DiceBearTraitOption[] {
  let root: Record<string, unknown>;
  try {
    root = typeof schemaInput === 'string' ? (JSON.parse(schemaInput) as Record<string, unknown>) : schemaInput;
  } catch {
    return [];
  }

  const props = root?.properties as Record<string, RawSchemaProperty> | undefined;
  if (!props || typeof props !== 'object') return [];

  const allKeys = Object.keys(props);
  const probabilityKeys = new Set(allKeys.filter((k) => k.endsWith('Probability')));
  const result: DiceBearTraitOption[] = [];

  for (const key of allKeys) {
    if (IGNORED_SCHEMA_KEYS.has(key) || key.endsWith('Probability')) continue;
    const def = props[key];
    const items = def?.items;
    if (!items || typeof items !== 'object') continue;

    if (Array.isArray(items.enum) && items.enum.length > 0) {
      const values = items.enum
        .map((v) => String(v ?? '').trim())
        .filter((v) => v.length > 0);
      if (values.length > 0) {
        const probKey = probabilityKeys.has(`${key}Probability`) ? `${key}Probability` : null;
        result.push({
          kind: 'variant',
          key,
          label: formatDiceBearLabel(key),
          values,
          probabilityKey: probKey,
        });
      }
      continue;
    }

    const pattern = typeof items.pattern === 'string' ? items.pattern : '';
    const isColor =
      pattern.includes('[a-fA-F0-9]{6}') ||
      key.toLowerCase().endsWith('color') ||
      key.toLowerCase() === 'color';

    if (isColor) {
      const defaultArr = Array.isArray(def.default) ? def.default : [];
      const swatches: string[] = [];
      for (const entry of defaultArr) {
        const clean = String(entry ?? '')
          .trim()
          .replace(/^#/, '')
          .toLowerCase();
        if (HEX_6_REGEX.test(clean) && !swatches.includes(clean)) {
          swatches.push(clean);
        }
      }
      if (swatches.length > 0) {
        result.push({
          kind: 'color',
          key,
          label: formatDiceBearLabel(key),
          swatches,
        });
      }
    }
  }

  return result.sort((a, b) => {
    const idxA = SCHEMA_PRIORITY_ORDER.indexOf(a.key);
    const idxB = SCHEMA_PRIORITY_ORDER.indexOf(b.key);
    const rankA = idxA >= 0 ? idxA : SCHEMA_PRIORITY_ORDER.length;
    const rankB = idxB >= 0 ? idxB : SCHEMA_PRIORITY_ORDER.length;
    if (rankA !== rankB) return rankA - rankB;
    return a.label.localeCompare(b.label);
  });
}

const schemaCache = new Map<string, DiceBearTraitOption[]>();

export async function fetchDiceBearStyleTraits(styleId: string): Promise<DiceBearTraitOption[]> {
  const clean = sanitizeStyle(styleId);
  const cached = schemaCache.get(clean);
  if (cached) return cached;

  try {
    const resp = await fetch(diceBearSchemaUrl(clean));
    if (!resp.ok) return [];
    const data = (await resp.json()) as Record<string, unknown>;
    const parsed = parseDiceBearSchema(data);
    if (parsed.length > 0) {
      schemaCache.set(clean, parsed);
    }
    return parsed;
  } catch {
    return [];
  }
}

export function computeAvatarInitials(displayName: string): string {
  const parts = displayName
    .trim()
    .split(/\s+/)
    .filter(Boolean);
  if (parts.length === 0) return '?';
  if (parts.length === 1) return parts[0].slice(0, 1).toUpperCase();
  return (parts[0].slice(0, 1) + parts[1].slice(0, 1)).toUpperCase();
}

/**
 * Mirrors Java/Kotlin `String.hashCode()` over `displayName.trim().lowercase()`
 * so fallback initials colors match Android 1:1.
 */
export function getAvatarFallbackColor(displayName: string): string {
  const normalized = displayName.trim().toLowerCase();
  let hash = 0;
  for (let i = 0; i < normalized.length; i += 1) {
    hash = (Math.imul(31, hash) + normalized.charCodeAt(i)) | 0;
  }
  const idx = Math.abs(hash % AVATAR_FALLBACK_COLORS.length);
  return AVATAR_FALLBACK_COLORS[idx];
}
