import { describe, expect, it } from 'vitest';
import {
  DICEBEAR_BACKGROUND_SWATCHES,
  DICEBEAR_STYLES,
  buildDiceBearUrl,
  computeAvatarInitials,
  defaultDiceBearConfig,
  formatDiceBearLabel,
  getAvatarFallbackColor,
  parseDiceBearSchema,
  parseDiceBearUrl,
  type DiceBearConfig,
} from '../dicebear';

describe('dicebear (parity with Android DiceBearTest)', () => {
  it('has 25 styles and 16 background swatches', () => {
    expect(DICEBEAR_STYLES.length).toBe(25);
    expect(DICEBEAR_BACKGROUND_SWATCHES.length).toBe(16);
  });

  it('builds clean compact URL for default config', () => {
    const url = buildDiceBearUrl(defaultDiceBearConfig('Ahmad'));
    expect(url).toBe('https://api.dicebear.com/9.x/adventurer/png?seed=Ahmad&size=256');
  });

  it('round-trips full DiceBear configuration through build + parse', () => {
    const original: DiceBearConfig = {
      style: 'avataaars',
      seed: 'Fajr Champion',
      flip: true,
      scale: 120,
      rotate: 15,
      backgroundMode: 'gradient',
      backgroundColor: 'a7f2d9',
      backgroundColor2: 'ffe5b4',
      styleOptions: {
        accessories: 'kurt',
        accessoriesProbability: '100',
        hairColor: '2c1b18',
      },
    };

    const url = buildDiceBearUrl(original, 256);
    expect(url).toContain('seed=Fajr%20Champion');
    expect(url).toContain('flip=true');
    expect(url).toContain('scale=120');
    expect(url).toContain('rotate=15');
    expect(url).toContain('backgroundType=gradientLinear');
    expect(url).toContain('backgroundColor=a7f2d9%2Cffe5b4');
    expect(url).toContain('accessories=kurt');
    expect(url).toContain('accessoriesProbability=100');

    const parsed = parseDiceBearUrl(url);
    expect(parsed).toEqual(original);
  });

  it('returns null when parsing non-DiceBear URLs', () => {
    expect(parseDiceBearUrl('https://lh3.googleusercontent.com/a/some-photo')).toBeNull();
    expect(parseDiceBearUrl(null)).toBeNull();
    expect(parseDiceBearUrl('')).toBeNull();
  });

  it('parses schema traits with exact priority order and probability linkage', () => {
    const sampleSchema = {
      properties: {
        seed: { type: 'string' },
        flip: { type: 'boolean' },
        backgroundColor: { type: 'array', items: { type: 'string' } },
        glasses: {
          type: 'array',
          items: { type: 'string', enum: ['variant01', 'variant02'] },
        },
        glassesProbability: { type: 'integer', minimum: 0, maximum: 100 },
        skinColor: {
          type: 'array',
          items: { type: 'string', pattern: '^(transparent|[a-fA-F0-9]{6})$' },
          default: ['f2d3b1', 'ecad80', '9e5622'],
        },
        eyes: {
          type: 'array',
          items: { type: 'string', enum: ['variant01', 'variant02', 'variant03'] },
        },
      },
    };

    const traits = parseDiceBearSchema(sampleSchema);
    expect(traits).toHaveLength(3);
    expect(traits[0]).toEqual({
      kind: 'color',
      key: 'skinColor',
      label: 'Skin Color',
      swatches: ['f2d3b1', 'ecad80', '9e5622'],
    });
    expect(traits[1]).toEqual({
      kind: 'variant',
      key: 'eyes',
      label: 'Eyes',
      values: ['variant01', 'variant02', 'variant03'],
      probabilityKey: null,
    });
    expect(traits[2]).toEqual({
      kind: 'variant',
      key: 'glasses',
      label: 'Glasses',
      values: ['variant01', 'variant02'],
      probabilityKey: 'glassesProbability',
    });
  });

  it('formats camelCase, numbers, and hyphens accurately', () => {
    expect(formatDiceBearLabel('hairColor')).toBe('Hair Color');
    expect(formatDiceBearLabel('variant01')).toBe('Variant 1');
    expect(formatDiceBearLabel('short12')).toBe('Short 12');
    expect(formatDiceBearLabel('pixel-art')).toBe('Pixel Art');
  });

  it('computes initials and deterministic fallback color', () => {
    expect(computeAvatarInitials('Zaid Najjar')).toBe('ZN');
    expect(computeAvatarInitials('Ahmad')).toBe('A');
    expect(computeAvatarInitials('   ')).toBe('?');
    expect(getAvatarFallbackColor('Zaid Najjar')).toBe(getAvatarFallbackColor('  zaid najjar  '));
  });
});
