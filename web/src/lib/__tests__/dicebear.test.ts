import { describe, expect, it } from 'vitest';
import {
  buildAvataaarsUrl,
  clothingPreviewUrl,
  computeAvatarInitials,
  defaultAvataaarsConfig,
  eyesPreviewUrl,
  getAvatarFallbackColor,
  isHeadwearTop,
  parseAvataaarsUrl,
  type AvataaarsConfig,
} from '../dicebear';

describe('dicebear avataaars (parity with Android DiceBearTest)', () => {
  it('round-trips full hair configuration through build + parse', () => {
    const original: AvataaarsConfig = {
      skinColor: 'd08b5b',
      top: 'shortWaved',
      hairColor: '4a312c',
      hatColor: '25557c',
      eyes: 'happy',
      eyebrows: 'raisedExcitedNatural',
      mouth: 'twinkle',
      facialHair: 'beardMedium',
      facialHairColor: '4a312c',
      accessories: 'round',
      accessoriesColor: '262e33',
      clothing: 'hoodie',
      clothesColor: '0f6b56',
      clothingGraphic: 'diamond',
      backgroundMode: 'gradient',
      backgroundColor: 'a7f2d9',
      backgroundColor2: 'ffe5b4',
      flip: true,
    };

    const url = buildAvataaarsUrl(original, { size: 256, format: 'png' });
    expect(url.startsWith('https://api.dicebear.com/9.x/avataaars/png?')).toBe(true);
    expect(url).toContain('top=shortWaved');
    expect(url).toContain('topProbability=100');
    expect(url).toContain('hairColor=4a312c');
    expect(url).not.toContain('hatColor=');
    expect(url).toContain('facialHair=beardMedium');
    expect(url).toContain('facialHairProbability=100');
    expect(url).toContain('accessories=round');
    expect(url).toContain('accessoriesProbability=100');
    expect(url).toContain('backgroundType=gradientLinear');
    expect(url).toContain('flip=true');

    const parsed = parseAvataaarsUrl(url);
    expect(parsed).toEqual(original);
  });

  it('uses hatColor for headwear and sets topProbability=0 for bald', () => {
    expect(isHeadwearTop('hijab')).toBe(true);
    expect(isHeadwearTop('turban')).toBe(true);
    expect(isHeadwearTop('shortFlat')).toBe(false);

    const hijab = { ...defaultAvataaarsConfig('Amina'), top: 'hijab', hatColor: '0f6b56' };
    const hijabUrl = buildAvataaarsUrl(hijab);
    expect(hijabUrl).toContain('top=hijab');
    expect(hijabUrl).toContain('hatColor=0f6b56');
    expect(hijabUrl).not.toContain('hairColor=');
    expect(parseAvataaarsUrl(hijabUrl)?.top).toBe('hijab');
    expect(parseAvataaarsUrl(hijabUrl)?.hatColor).toBe('0f6b56');

    const bald = { ...defaultAvataaarsConfig('Omar'), top: null };
    const baldUrl = buildAvataaarsUrl(bald);
    expect(baldUrl).toContain('topProbability=0');
    expect(parseAvataaarsUrl(baldUrl)?.top).toBeNull();
  });

  it('returns null when parsing non-avataaars URLs', () => {
    expect(parseAvataaarsUrl('https://api.dicebear.com/9.x/adventurer/png?seed=Ahmad')).toBeNull();
    expect(parseAvataaarsUrl('https://lh3.googleusercontent.com/a/some-photo')).toBeNull();
    expect(parseAvataaarsUrl(null)).toBeNull();
    expect(parseAvataaarsUrl('')).toBeNull();
  });

  it('produces deterministic starter config for display name', () => {
    expect(defaultAvataaarsConfig('Ahmad')).toEqual(defaultAvataaarsConfig('  ahmad '));
  });

  it('builds focused preview URLs for option tiles', () => {
    const base = defaultAvataaarsConfig('Zaid');
    const eyesUrl = eyesPreviewUrl(base, 'wink');
    expect(eyesUrl).toContain('/avataaars/svg?');
    expect(eyesUrl).toContain('eyes=wink');
    expect(eyesUrl).toContain('scale=128');

    const clothUrl = clothingPreviewUrl(base, 'blazerAndShirt');
    expect(clothUrl).toContain('clothing=blazerAndShirt');
    expect(clothUrl).toContain('translateY=-20');
  });

  it('computes initials and deterministic fallback color', () => {
    expect(computeAvatarInitials('Zaid Najjar')).toBe('ZN');
    expect(computeAvatarInitials('Ahmad')).toBe('A');
    expect(computeAvatarInitials('   ')).toBe('?');
    expect(getAvatarFallbackColor('Zaid Najjar')).toBe(getAvatarFallbackColor('  zaid najjar  '));
  });
});
