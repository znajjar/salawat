export type AvatarBackgroundMode = 'solid' | 'gradient';

export type TopCategory = 'all' | 'headwear' | 'short' | 'long';

export interface AvatarSwatch {
  hex: string;
  name: string;
}

export interface AvatarOption {
  id: string | null;
  label: string;
  category?: TopCategory;
}

export interface AvataaarsConfig {
  skinColor: string;
  top: string | null;
  hairColor: string;
  hatColor: string;
  eyes: string;
  eyebrows: string;
  mouth: string;
  facialHair: string | null;
  facialHairColor: string;
  accessories: string | null;
  accessoriesColor: string;
  clothing: string;
  clothesColor: string;
  clothingGraphic: string;
  backgroundMode: AvatarBackgroundMode;
  backgroundColor: string;
  backgroundColor2: string;
  flip: boolean;
}

export const DICEBEAR_API_VERSION = '9.x';
export const DICEBEAR_STYLE = 'avataaars';
export const DICEBEAR_BASE_URL = `https://api.dicebear.com/${DICEBEAR_API_VERSION}/${DICEBEAR_STYLE}`;

const PREVIEW_NEUTRAL_BG = 'f1f5f9';

export const AVATAR_BACKGROUND_MODES: readonly { value: AvatarBackgroundMode; label: string }[] = [
  { value: 'solid', label: 'Solid' },
  { value: 'gradient', label: 'Gradient' },
] as const;

export const TOP_CATEGORIES: readonly { value: TopCategory; label: string }[] = [
  { value: 'all', label: 'All' },
  { value: 'headwear', label: 'Headwear' },
  { value: 'short', label: 'Short' },
  { value: 'long', label: 'Long' },
] as const;

export const SKIN_SWATCHES: readonly AvatarSwatch[] = [
  { hex: 'ffdbb4', name: 'Light' },
  { hex: 'edb98a', name: 'Fair' },
  { hex: 'd08b5b', name: 'Warm Tan' },
  { hex: 'ae5d29', name: 'Brown' },
  { hex: '614335', name: 'Deep' },
  { hex: 'fd9841', name: 'Golden' },
  { hex: 'f8d25c', name: 'Warm Yellow' },
] as const;

export const HAIR_SWATCHES: readonly AvatarSwatch[] = [
  { hex: '2c1b18', name: 'Black' },
  { hex: '4a312c', name: 'Espresso' },
  { hex: '724133', name: 'Dark Brown' },
  { hex: 'a55728', name: 'Auburn' },
  { hex: 'b58143', name: 'Light Brown' },
  { hex: 'd6b370', name: 'Blonde' },
  { hex: 'ecdcbf', name: 'Platinum' },
  { hex: 'c93305', name: 'Copper' },
  { hex: 'e8e1e1', name: 'Silver' },
  { hex: 'f59797', name: 'Rose' },
] as const;

export const FABRIC_SWATCHES: readonly AvatarSwatch[] = [
  { hex: '0f6b56', name: 'Emerald' },
  { hex: '262e33', name: 'Charcoal' },
  { hex: '3c4f5c', name: 'Slate' },
  { hex: '25557c', name: 'Navy' },
  { hex: '5199e4', name: 'Cobalt' },
  { hex: '65c9ff', name: 'Sky' },
  { hex: 'a7ffc4', name: 'Mint' },
  { hex: 'c5932c', name: 'Gold' },
  { hex: 'ffdeb5', name: 'Cream' },
  { hex: 'ffafb9', name: 'Blush' },
  { hex: 'ff5c5c', name: 'Coral' },
  { hex: 'ff488e', name: 'Berry' },
  { hex: '929598', name: 'Gray' },
  { hex: 'e6e6e6', name: 'Silver' },
  { hex: 'ffffff', name: 'White' },
] as const;

export const BACKGROUND_SWATCHES: readonly AvatarSwatch[] = [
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
  { hex: 'e2e8f0', name: 'Mist' },
  { hex: '1e293b', name: 'Night' },
  { hex: '312e81', name: 'Indigo' },
] as const;

const HEADWEAR_IDS = new Set([
  'hijab',
  'turban',
  'hat',
  'winterHat1',
  'winterHat02',
  'winterHat03',
  'winterHat04',
]);

export const TOP_OPTIONS: readonly AvatarOption[] = [
  { id: null, label: 'None', category: 'short' },
  // Headwear
  { id: 'hijab', label: 'Hijab', category: 'headwear' },
  { id: 'turban', label: 'Turban', category: 'headwear' },
  { id: 'hat', label: 'Classic Hat', category: 'headwear' },
  { id: 'winterHat1', label: 'Beanie', category: 'headwear' },
  { id: 'winterHat02', label: 'Knit Cap', category: 'headwear' },
  { id: 'winterHat03', label: 'Pom Beanie', category: 'headwear' },
  { id: 'winterHat04', label: 'Earflap', category: 'headwear' },
  // Short Hair
  { id: 'shortFlat', label: 'Short Flat', category: 'short' },
  { id: 'shortRound', label: 'Short Round', category: 'short' },
  { id: 'shortWaved', label: 'Short Waved', category: 'short' },
  { id: 'shortCurly', label: 'Short Curly', category: 'short' },
  { id: 'theCaesar', label: 'Caesar', category: 'short' },
  { id: 'theCaesarAndSidePart', label: 'Side Part', category: 'short' },
  { id: 'shaggy', label: 'Shaggy', category: 'short' },
  { id: 'frizzle', label: 'Frizzle', category: 'short' },
  { id: 'dreads01', label: 'Short Locs', category: 'short' },
  { id: 'dreads02', label: 'Medium Locs', category: 'short' },
  { id: 'sides', label: 'Classic Sides', category: 'short' },
  { id: 'shaggyMullet', label: 'Mullet', category: 'short' },
  // Long & Medium Hair
  { id: 'straight01', label: 'Straight', category: 'long' },
  { id: 'straight02', label: 'Long Straight', category: 'long' },
  { id: 'straightAndStrand', label: 'Parted', category: 'long' },
  { id: 'bob', label: 'Bob', category: 'long' },
  { id: 'bun', label: 'Bun', category: 'long' },
  { id: 'curly', label: 'Curly', category: 'long' },
  { id: 'curvy', label: 'Curvy', category: 'long' },
  { id: 'bigHair', label: 'Voluminous', category: 'long' },
  { id: 'longButNotTooLong', label: 'Shoulder', category: 'long' },
  { id: 'miaWallace', label: 'Bangs Bob', category: 'long' },
  { id: 'fro', label: 'Afro', category: 'long' },
  { id: 'froBand', label: 'Afro Band', category: 'long' },
  { id: 'dreads', label: 'Long Locs', category: 'long' },
  { id: 'frida', label: 'Crown Braid', category: 'long' },
  { id: 'shavedSides', label: 'Undercut', category: 'long' },
] as const;

export const EYES_OPTIONS: readonly AvatarOption[] = [
  { id: 'default', label: 'Default' },
  { id: 'happy', label: 'Happy' },
  { id: 'wink', label: 'Wink' },
  { id: 'winkWacky', label: 'Playful' },
  { id: 'side', label: 'Side Look' },
  { id: 'surprised', label: 'Surprised' },
  { id: 'closed', label: 'Peaceful' },
  { id: 'squint', label: 'Squint' },
  { id: 'hearts', label: 'Hearts' },
  { id: 'eyeRoll', label: 'Eye Roll' },
  { id: 'cry', label: 'Teary' },
  { id: 'xDizzy', label: 'Dizzy' },
] as const;

export const EYEBROWS_OPTIONS: readonly AvatarOption[] = [
  { id: 'defaultNatural', label: 'Natural' },
  { id: 'default', label: 'Classic' },
  { id: 'raisedExcitedNatural', label: 'Raised' },
  { id: 'flatNatural', label: 'Flat' },
  { id: 'upDownNatural', label: 'Curious' },
  { id: 'sadConcernedNatural', label: 'Soft' },
  { id: 'frownNatural', label: 'Focused' },
  { id: 'angryNatural', label: 'Stern' },
  { id: 'unibrowNatural', label: 'Unibrow' },
  { id: 'raisedExcited', label: 'Bold Raised' },
  { id: 'upDown', label: 'Bold Curious' },
  { id: 'sadConcerned', label: 'Bold Soft' },
  { id: 'angry', label: 'Bold Stern' },
] as const;

export const MOUTH_OPTIONS: readonly AvatarOption[] = [
  { id: 'smile', label: 'Smile' },
  { id: 'default', label: 'Calm' },
  { id: 'twinkle', label: 'Grin' },
  { id: 'serious', label: 'Serious' },
  { id: 'eating', label: 'Cheeky' },
  { id: 'tongue', label: 'Playful' },
  { id: 'concerned', label: 'Concerned' },
  { id: 'disbelief', label: 'Surprised' },
  { id: 'sad', label: 'Sad' },
  { id: 'grimace', label: 'Grimace' },
  { id: 'screamOpen', label: 'Whoa' },
] as const;

export const FACIAL_HAIR_OPTIONS: readonly AvatarOption[] = [
  { id: null, label: 'None' },
  { id: 'beardLight', label: 'Light Beard' },
  { id: 'beardMedium', label: 'Medium Beard' },
  { id: 'beardMajestic', label: 'Full Beard' },
  { id: 'moustacheFancy', label: 'Fancy Stache' },
  { id: 'moustacheMagnum', label: 'Thick Stache' },
] as const;

export const ACCESSORIES_OPTIONS: readonly AvatarOption[] = [
  { id: null, label: 'None' },
  { id: 'round', label: 'Round' },
  { id: 'prescription01', label: 'Classic' },
  { id: 'prescription02', label: 'Modern' },
  { id: 'wayfarers', label: 'Wayfarers' },
  { id: 'sunglasses', label: 'Sunglasses' },
  { id: 'kurt', label: 'Retro' },
  { id: 'eyepatch', label: 'Eyepatch' },
] as const;

export const CLOTHING_OPTIONS: readonly AvatarOption[] = [
  { id: 'hoodie', label: 'Hoodie' },
  { id: 'collarAndSweater', label: 'Sweater' },
  { id: 'blazerAndShirt', label: 'Blazer' },
  { id: 'blazerAndSweater', label: 'Blazer Knit' },
  { id: 'shirtCrewNeck', label: 'Crew Neck' },
  { id: 'shirtVNeck', label: 'V-Neck' },
  { id: 'shirtScoopNeck', label: 'Scoop Neck' },
  { id: 'graphicShirt', label: 'Graphic Tee' },
  { id: 'overall', label: 'Overalls' },
] as const;

export const GRAPHIC_OPTIONS: readonly AvatarOption[] = [
  { id: 'diamond', label: 'Diamond' },
  { id: 'bear', label: 'Bear' },
  { id: 'deer', label: 'Deer' },
  { id: 'pizza', label: 'Pizza' },
  { id: 'hola', label: 'Hola' },
  { id: 'cumbia', label: 'Cumbia' },
  { id: 'bat', label: 'Bat' },
  { id: 'resist', label: 'Star' },
] as const;

export const AVATAR_FALLBACK_COLORS: readonly string[] = [
  '#0F6B56',
  '#1D6F8A',
  '#B57C1F',
  '#5C4B99',
  '#9E4747',
  '#2E6F40',
] as const;

const VALID_TOPS = new Set(TOP_OPTIONS.map((o) => o.id).filter((id): id is string => Boolean(id)));
const VALID_EYES = new Set(EYES_OPTIONS.map((o) => o.id).filter((id): id is string => Boolean(id)));
const VALID_EYEBROWS = new Set(EYEBROWS_OPTIONS.map((o) => o.id).filter((id): id is string => Boolean(id)));
const VALID_MOUTHS = new Set([...MOUTH_OPTIONS.map((o) => o.id).filter((id): id is string => Boolean(id)), 'vomit']);
const VALID_FACIAL_HAIRS = new Set(FACIAL_HAIR_OPTIONS.map((o) => o.id).filter((id): id is string => Boolean(id)));
const VALID_ACCESSORIES = new Set(ACCESSORIES_OPTIONS.map((o) => o.id).filter((id): id is string => Boolean(id)));
const VALID_CLOTHING = new Set(CLOTHING_OPTIONS.map((o) => o.id).filter((id): id is string => Boolean(id)));
const VALID_GRAPHICS = new Set([
  ...GRAPHIC_OPTIONS.map((o) => o.id).filter((id): id is string => Boolean(id)),
  'skull',
  'skullOutline',
]);

const AVATAAARS_URL_REGEX = /^https?:\/\/api\.dicebear\.com\/9\.x\/avataaars\/(png|svg|webp|jpg)(?:\?(.*))?$/i;
const HEX_6_REGEX = /^[a-fA-F0-9]{6}$/;

export function isHeadwearTop(topId: string | null | undefined): boolean {
  return Boolean(topId && HEADWEAR_IDS.has(topId));
}

function javaHashCode(input: string): number {
  let hash = 0;
  for (let i = 0; i < input.length; i += 1) {
    hash = (Math.imul(31, hash) + input.charCodeAt(i)) | 0;
  }
  return hash;
}

function sanitizeHex(color: string | undefined, fallback: string): string {
  const clean = (color ?? '').trim().replace(/^#/, '').toLowerCase();
  return HEX_6_REGEX.test(clean) ? clean : fallback;
}

function decodeParam(value: string): string {
  try {
    return decodeURIComponent(value.replace(/\+/g, '%20'));
  } catch {
    return value;
  }
}

export function defaultAvataaarsConfig(displayName = 'Salawat'): AvataaarsConfig {
  const normalized = displayName.trim().toLowerCase() || 'salawat';
  const seed = Math.abs(javaHashCode(normalized));
  const starterSkins = ['ffdbb4', 'edb98a', 'd08b5b', 'ae5d29', '614335'];
  const starterTops = ['shortFlat', 'shortWaved', 'shortRound', 'theCaesar', 'hijab', 'curly', 'bob'];
  const starterHair = ['2c1b18', '4a312c', '724133', 'a55728'];
  const starterClothes = ['hoodie', 'collarAndSweater', 'shirtCrewNeck', 'blazerAndShirt'];
  const starterClothColors = ['0f6b56', '25557c', '3c4f5c', '262e33', '5199e4'];
  const starterBgs = ['a7f2d9', 'ffe5b4', 'b6e3f4', 'c0aede', 'c7f9cc', 'ffdfbf'];

  const hair = starterHair[seed % starterHair.length];
  return {
    skinColor: starterSkins[seed % starterSkins.length],
    top: starterTops[Math.floor(seed / 3) % starterTops.length],
    hairColor: hair,
    hatColor: starterClothColors[Math.floor(seed / 5) % starterClothColors.length],
    eyes: 'default',
    eyebrows: 'defaultNatural',
    mouth: 'smile',
    facialHair: null,
    facialHairColor: hair,
    accessories: null,
    accessoriesColor: '262e33',
    clothing: starterClothes[Math.floor(seed / 7) % starterClothes.length],
    clothesColor: starterClothColors[Math.floor(seed / 11) % starterClothColors.length],
    clothingGraphic: 'diamond',
    backgroundMode: 'solid',
    backgroundColor: starterBgs[Math.floor(seed / 13) % starterBgs.length],
    backgroundColor2: 'ffe5b4',
    flip: false,
  };
}

export function randomAvataaarsConfig(): AvataaarsConfig {
  const pick = <T,>(arr: readonly T[]): T => arr[Math.floor(Math.random() * arr.length)];
  const naturalSkins = SKIN_SWATCHES.slice(0, 5);
  const naturalHair = HAIR_SWATCHES.slice(0, 6);
  const friendlyEyes = ['default', 'happy', 'wink', 'side', 'surprised'];
  const friendlyBrows = ['defaultNatural', 'default', 'raisedExcitedNatural', 'flatNatural', 'upDownNatural'];
  const friendlyMouths = ['smile', 'default', 'twinkle', 'serious'];

  const skin = pick(naturalSkins).hex;
  const hair = pick(naturalHair).hex;
  const topChoice = pick(TOP_OPTIONS).id;
  const hat = pick(FABRIC_SWATCHES).hex;
  const hasBeard = topChoice !== 'hijab' && Math.random() < 0.3;
  const beard = hasBeard
    ? pick(FACIAL_HAIR_OPTIONS.map((o) => o.id).filter((id): id is string => Boolean(id)))
    : null;
  const hasGlasses = Math.random() < 0.3;
  const glasses = hasGlasses
    ? pick(ACCESSORIES_OPTIONS.map((o) => o.id).filter((id): id is string => Boolean(id) && id !== 'eyepatch'))
    : null;
  const bgMode: AvatarBackgroundMode = Math.random() < 0.35 ? 'gradient' : 'solid';
  const bg1 = pick(BACKGROUND_SWATCHES).hex;
  const bg2 = pick(BACKGROUND_SWATCHES.filter((s) => s.hex !== bg1)).hex;

  return {
    skinColor: skin,
    top: topChoice,
    hairColor: hair,
    hatColor: hat,
    eyes: pick(friendlyEyes),
    eyebrows: pick(friendlyBrows),
    mouth: pick(friendlyMouths),
    facialHair: beard,
    facialHairColor: hair,
    accessories: glasses,
    accessoriesColor: pick(FABRIC_SWATCHES.slice(0, 5)).hex,
    clothing: pick(CLOTHING_OPTIONS).id ?? 'hoodie',
    clothesColor: pick(FABRIC_SWATCHES).hex,
    clothingGraphic: pick(GRAPHIC_OPTIONS).id ?? 'diamond',
    backgroundMode: bgMode,
    backgroundColor: bg1,
    backgroundColor2: bg2,
    flip: false,
  };
}

export interface BuildAvatarUrlOptions {
  size?: number;
  format?: 'png' | 'svg';
  scaleOverride?: number;
  translateYOverride?: number;
}

export function buildAvataaarsUrl(config: AvataaarsConfig, opts: BuildAvatarUrlOptions = {}): string {
  const format = opts.format ?? 'png';
  const size = Math.min(512, Math.max(32, Math.round(opts.size ?? 256)));
  const params: Array<[string, string]> = [];

  if (format === 'png') {
    params.push(['size', String(size)]);
  }

  if (config.flip) {
    params.push(['flip', 'true']);
  }

  if (opts.scaleOverride != null && opts.scaleOverride !== 100) {
    params.push(['scale', String(Math.min(160, Math.max(50, Math.round(opts.scaleOverride))))]);
  }

  if (opts.translateYOverride != null && opts.translateYOverride !== 0) {
    params.push(['translateY', String(Math.min(40, Math.max(-40, Math.round(opts.translateYOverride))))]);
  }

  if (config.backgroundMode === 'gradient') {
    const c1 = sanitizeHex(config.backgroundColor, 'a7f2d9');
    const c2 = sanitizeHex(config.backgroundColor2, 'ffe5b4');
    params.push(['backgroundType', 'gradientLinear']);
    params.push(['backgroundColor', `${c1},${c2}`]);
  } else {
    params.push(['backgroundType', 'solid']);
    params.push(['backgroundColor', sanitizeHex(config.backgroundColor, 'a7f2d9')]);
  }

  params.push(['skinColor', sanitizeHex(config.skinColor, 'edb98a')]);

  if (config.top && VALID_TOPS.has(config.top)) {
    params.push(['top', config.top]);
    params.push(['topProbability', '100']);
    if (isHeadwearTop(config.top)) {
      params.push(['hatColor', sanitizeHex(config.hatColor, '25557c')]);
    } else {
      params.push(['hairColor', sanitizeHex(config.hairColor, '2c1b18')]);
    }
  } else {
    params.push(['topProbability', '0']);
  }

  params.push(['eyes', VALID_EYES.has(config.eyes) ? config.eyes : 'default']);
  params.push(['eyebrows', VALID_EYEBROWS.has(config.eyebrows) ? config.eyebrows : 'defaultNatural']);
  params.push(['mouth', VALID_MOUTHS.has(config.mouth) ? config.mouth : 'smile']);

  if (config.facialHair && VALID_FACIAL_HAIRS.has(config.facialHair)) {
    params.push(['facialHair', config.facialHair]);
    params.push(['facialHairProbability', '100']);
    params.push(['facialHairColor', sanitizeHex(config.facialHairColor, config.hairColor)]);
  } else {
    params.push(['facialHairProbability', '0']);
  }

  if (config.accessories && VALID_ACCESSORIES.has(config.accessories)) {
    params.push(['accessories', config.accessories]);
    params.push(['accessoriesProbability', '100']);
    params.push(['accessoriesColor', sanitizeHex(config.accessoriesColor, '262e33')]);
  } else {
    params.push(['accessoriesProbability', '0']);
  }

  const cloth = VALID_CLOTHING.has(config.clothing) ? config.clothing : 'hoodie';
  params.push(['clothing', cloth]);
  params.push(['clothesColor', sanitizeHex(config.clothesColor, '0f6b56')]);
  if (cloth === 'graphicShirt') {
    params.push([
      'clothingGraphic',
      VALID_GRAPHICS.has(config.clothingGraphic) ? config.clothingGraphic : 'diamond',
    ]);
  }

  const query = params.map(([k, v]) => `${encodeURIComponent(k)}=${encodeURIComponent(v)}`).join('&');
  return `${DICEBEAR_BASE_URL}/${format}?${query}`;
}

function previewBase(overrides: Partial<AvataaarsConfig>): AvataaarsConfig {
  return {
    skinColor: 'edb98a',
    top: 'shortFlat',
    hairColor: '2c1b18',
    hatColor: '25557c',
    eyes: 'default',
    eyebrows: 'defaultNatural',
    mouth: 'smile',
    facialHair: null,
    facialHairColor: '2c1b18',
    accessories: null,
    accessoriesColor: '262e33',
    clothing: 'shirtCrewNeck',
    clothesColor: '3c4f5c',
    clothingGraphic: 'diamond',
    backgroundMode: 'solid',
    backgroundColor: PREVIEW_NEUTRAL_BG,
    backgroundColor2: PREVIEW_NEUTRAL_BG,
    flip: false,
    ...overrides,
  };
}

export function skinPreviewUrl(base: AvataaarsConfig, skinHex: string): string {
  return buildAvataaarsUrl(
    previewBase({
      skinColor: skinHex,
      top: base.top,
      hairColor: base.hairColor,
      hatColor: base.hatColor,
    }),
    { format: 'svg', scaleOverride: 110 }
  );
}

export function topPreviewUrl(base: AvataaarsConfig, topId: string | null): string {
  return buildAvataaarsUrl(
    previewBase({
      skinColor: base.skinColor,
      top: topId,
      hairColor: base.hairColor,
      hatColor: base.hatColor,
    }),
    { format: 'svg', scaleOverride: 100 }
  );
}

export function eyesPreviewUrl(base: AvataaarsConfig, eyesId: string): string {
  return buildAvataaarsUrl(
    previewBase({
      skinColor: base.skinColor,
      top: base.top,
      hairColor: base.hairColor,
      hatColor: base.hatColor,
      eyes: eyesId,
      mouth: 'default',
    }),
    { format: 'svg', scaleOverride: 128, translateYOverride: 8 }
  );
}

export function eyebrowsPreviewUrl(base: AvataaarsConfig, browsId: string): string {
  return buildAvataaarsUrl(
    previewBase({
      skinColor: base.skinColor,
      top: base.top,
      hairColor: base.hairColor,
      hatColor: base.hatColor,
      eyebrows: browsId,
      mouth: 'default',
    }),
    { format: 'svg', scaleOverride: 128, translateYOverride: 10 }
  );
}

export function mouthPreviewUrl(base: AvataaarsConfig, mouthId: string): string {
  return buildAvataaarsUrl(
    previewBase({
      skinColor: base.skinColor,
      top: base.top,
      hairColor: base.hairColor,
      hatColor: base.hatColor,
      mouth: mouthId,
    }),
    { format: 'svg', scaleOverride: 128, translateYOverride: -8 }
  );
}

export function facialHairPreviewUrl(base: AvataaarsConfig, facialHairId: string | null): string {
  return buildAvataaarsUrl(
    previewBase({
      skinColor: base.skinColor,
      top: 'shortFlat',
      hairColor: base.hairColor,
      facialHair: facialHairId,
      facialHairColor: base.facialHairColor,
    }),
    { format: 'svg', scaleOverride: 122, translateYOverride: -8 }
  );
}

export function accessoriesPreviewUrl(base: AvataaarsConfig, accessoriesId: string | null): string {
  return buildAvataaarsUrl(
    previewBase({
      skinColor: base.skinColor,
      top: base.top,
      hairColor: base.hairColor,
      hatColor: base.hatColor,
      accessories: accessoriesId,
      accessoriesColor: base.accessoriesColor,
    }),
    { format: 'svg', scaleOverride: 126, translateYOverride: 6 }
  );
}

export function clothingPreviewUrl(base: AvataaarsConfig, clothingId: string): string {
  return buildAvataaarsUrl(
    previewBase({
      skinColor: base.skinColor,
      top: null,
      clothing: clothingId,
      clothesColor: base.clothesColor,
      clothingGraphic: base.clothingGraphic,
    }),
    { format: 'svg', scaleOverride: 108, translateYOverride: -20 }
  );
}

export function graphicPreviewUrl(base: AvataaarsConfig, graphicId: string): string {
  return buildAvataaarsUrl(
    previewBase({
      skinColor: base.skinColor,
      top: null,
      clothing: 'graphicShirt',
      clothesColor: base.clothesColor,
      clothingGraphic: graphicId,
    }),
    { format: 'svg', scaleOverride: 115, translateYOverride: -26 }
  );
}

export function parseAvataaarsUrl(url: string | null | undefined): AvataaarsConfig | null {
  if (!url || !url.trim()) return null;
  const match = AVATAAARS_URL_REGEX.exec(url.trim());
  if (!match) return null;

  const rawQuery = match[2] ?? '';
  const map = new Map<string, string>();
  if (rawQuery) {
    for (const pair of rawQuery.split('&')) {
      if (!pair) continue;
      const idx = pair.indexOf('=');
      const k = decodeParam(idx >= 0 ? pair.slice(0, idx) : pair);
      const v = decodeParam(idx >= 0 ? pair.slice(idx + 1) : '');
      if (k) map.set(k, v);
    }
  }

  const defaults: AvataaarsConfig = {
    skinColor: 'edb98a',
    top: 'shortFlat',
    hairColor: '2c1b18',
    hatColor: '25557c',
    eyes: 'default',
    eyebrows: 'defaultNatural',
    mouth: 'smile',
    facialHair: null,
    facialHairColor: '2c1b18',
    accessories: null,
    accessoriesColor: '262e33',
    clothing: 'hoodie',
    clothesColor: '0f6b56',
    clothingGraphic: 'diamond',
    backgroundMode: 'solid',
    backgroundColor: 'a7f2d9',
    backgroundColor2: 'ffe5b4',
    flip: false,
  };

  const topProb = map.get('topProbability');
  const topVal = map.get('top');
  const top =
    topProb === '0' ? null : topVal && VALID_TOPS.has(topVal) ? topVal : defaults.top;

  const facialProb = map.get('facialHairProbability');
  const facialVal = map.get('facialHair');
  const facialHair =
    facialProb === '0'
      ? null
      : facialVal && VALID_FACIAL_HAIRS.has(facialVal)
        ? facialVal
        : null;

  const accProb = map.get('accessoriesProbability');
  const accVal = map.get('accessories');
  const accessories =
    accProb === '0'
      ? null
      : accVal && VALID_ACCESSORIES.has(accVal)
        ? accVal
        : null;

  const bgColors = (map.get('backgroundColor') ?? '')
    .split(',')
    .map((part) => part.trim().replace(/^#/, '').toLowerCase())
    .filter((clean) => HEX_6_REGEX.test(clean));

  const bgType = map.get('backgroundType');
  const backgroundMode: AvatarBackgroundMode =
    bgType?.toLowerCase() === 'gradientlinear' || bgColors.length >= 2 ? 'gradient' : 'solid';

  const hairColor = sanitizeHex(map.get('hairColor'), defaults.hairColor);

  return {
    skinColor: sanitizeHex(map.get('skinColor'), defaults.skinColor),
    top,
    hairColor,
    hatColor: sanitizeHex(map.get('hatColor'), defaults.hatColor),
    eyes: map.get('eyes') && VALID_EYES.has(map.get('eyes')!) ? map.get('eyes')! : defaults.eyes,
    eyebrows:
      map.get('eyebrows') && VALID_EYEBROWS.has(map.get('eyebrows')!)
        ? map.get('eyebrows')!
        : defaults.eyebrows,
    mouth: map.get('mouth') && VALID_MOUTHS.has(map.get('mouth')!) ? map.get('mouth')! : defaults.mouth,
    facialHair,
    facialHairColor: sanitizeHex(map.get('facialHairColor'), hairColor),
    accessories,
    accessoriesColor: sanitizeHex(map.get('accessoriesColor'), defaults.accessoriesColor),
    clothing:
      map.get('clothing') && VALID_CLOTHING.has(map.get('clothing')!)
        ? map.get('clothing')!
        : defaults.clothing,
    clothesColor: sanitizeHex(map.get('clothesColor'), defaults.clothesColor),
    clothingGraphic:
      map.get('clothingGraphic') && VALID_GRAPHICS.has(map.get('clothingGraphic')!)
        ? map.get('clothingGraphic')!
        : defaults.clothingGraphic,
    backgroundMode,
    backgroundColor: bgColors[0] ?? defaults.backgroundColor,
    backgroundColor2: bgColors[1] ?? defaults.backgroundColor2,
    flip: (map.get('flip') ?? '').toLowerCase() === 'true',
  };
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
  const idx = Math.abs(javaHashCode(normalized) % AVATAR_FALLBACK_COLORS.length);
  return AVATAR_FALLBACK_COLORS[idx];
}
