import { describe, expect, it } from 'vitest';
import {
  CALCULATION_METHODS,
  WORLD_CITIES,
  filterWorldCities,
  findMatchingCity,
  formatCoords,
  getIanaTimezones,
  suggestedMethodForCountry,
} from '../worldCities';

describe('worldCities (parity with Android WorldCitiesTest)', () => {
  it('contains all 146 curated offline cities including Amman and Warsaw', () => {
    expect(WORLD_CITIES.length).toBe(146);
    expect(CALCULATION_METHODS.length).toBe(13);

    const amman = filterWorldCities('amman').find((c) => c.id === 'amman');
    expect(amman).toBeDefined();
    expect(amman?.country).toBe('Jordan');
    expect(amman?.timezone).toBe('Asia/Amman');
    expect(suggestedMethodForCountry(amman!.country)).toBe('jordan_awqaf');

    const warsaw = filterWorldCities('warsaw').find((c) => c.id === 'warsaw');
    expect(warsaw).toBeDefined();
    expect(warsaw?.country).toBe('Poland');
    expect(warsaw?.timezone).toBe('Europe/Warsaw');
    expect(suggestedMethodForCountry(warsaw!.country)).toBe('muslim_world_league');
  });

  it('filters by country and timezone', () => {
    const jordan = filterWorldCities('jordan');
    expect(jordan.some((c) => c.id === 'amman')).toBe(true);
    expect(jordan.some((c) => c.id === 'irbid')).toBe(true);
    expect(jordan.some((c) => c.id === 'aqaba')).toBe(true);

    const byTz = filterWorldCities('Europe/Warsaw');
    expect(byTz.some((c) => c.id === 'warsaw')).toBe(true);
  });

  it('matches saved coordinates using exact Android tolerances', () => {
    expect(findMatchingCity(31.9539, 35.9106, 'Asia/Amman')?.id).toBe('amman');
    expect(findMatchingCity(52.2297, 21.0122, 'Europe/Warsaw')?.id).toBe('warsaw');
    // Within 0.02° even with different timezone
    expect(findMatchingCity(31.955, 35.94, 'UTC')?.id).toBe('amman');
    // Far coordinates return null
    expect(findMatchingCity(0.1, 0.1, 'UTC')).toBeNull();
  });

  it('lists IANA timezones including Amman & Warsaw without Etc/', () => {
    const zones = getIanaTimezones();
    expect(zones).toContain('Asia/Amman');
    expect(zones).toContain('Europe/Warsaw');
    expect(zones.some((z) => z.startsWith('Etc/'))).toBe(false);
  });

  it('formats coordinates cleanly with N/S/E/W suffixes', () => {
    expect(formatCoords(31.95, 35.945)).toBe('31.95°N, 35.95°E');
    expect(formatCoords(-33.8688, -74.006)).toBe('33.87°S, 74.01°W');
  });
});
