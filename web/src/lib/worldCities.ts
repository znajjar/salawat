import type { CalculationMethod, Madhab } from '../types/api';

export interface CalculationMethodMeta {
  apiKey: CalculationMethod;
  label: string;
  summary: string;
}

export const CALCULATION_METHODS: readonly CalculationMethodMeta[] = [
  {
    apiKey: 'jordan_awqaf',
    label: 'Jordan Ministry of Awqaf',
    summary: 'Fajr 18° · Maghrib 2.12° · Isha 18°',
  },
  {
    apiKey: 'muslim_world_league',
    label: 'Muslim World League (MWL)',
    summary: 'Fajr 18° · Isha 17°',
  },
  {
    apiKey: 'umm_al_qura',
    label: 'Umm al-Qura (Makkah)',
    summary: 'Fajr 18.5° · Isha 90m',
  },
  {
    apiKey: 'north_america',
    label: 'ISNA (North America)',
    summary: 'Fajr 15° · Isha 15°',
  },
  {
    apiKey: 'egyptian',
    label: 'Egyptian General Authority',
    summary: 'Fajr 19.5° · Isha 17.5°',
  },
  {
    apiKey: 'karachi',
    label: 'Univ. of Islamic Sciences, Karachi',
    summary: 'Fajr 18° · Isha 18°',
  },
  {
    apiKey: 'dubai',
    label: 'Dubai',
    summary: 'Fajr 18.2° · Isha 18.2°',
  },
  {
    apiKey: 'moonsighting_committee',
    label: 'Moonsighting Committee',
    summary: 'Fajr 18° · Isha 18°',
  },
  {
    apiKey: 'kuwait',
    label: 'Kuwait',
    summary: 'Fajr 18° · Isha 17.5°',
  },
  {
    apiKey: 'qatar',
    label: 'Qatar',
    summary: 'Fajr 18° · Isha 90m',
  },
  {
    apiKey: 'singapore',
    label: 'Singapore',
    summary: 'Fajr 20° · Isha 18°',
  },
  {
    apiKey: 'tehran',
    label: 'Tehran',
    summary: 'Fajr 17.7° · Isha 14°',
  },
  {
    apiKey: 'turkey',
    label: 'Turkey (Diyanet)',
    summary: 'Fajr 18° · Isha 17°',
  },
] as const;

export interface MadhabMeta {
  apiKey: Madhab;
  label: string;
}

export const MADHABS: readonly MadhabMeta[] = [
  { apiKey: 'shafi', label: 'Shafi / Standard' },
  { apiKey: 'hanafi', label: 'Hanafi' },
] as const;

export function getCalculationMethodMeta(key: string): CalculationMethodMeta {
  return (
    CALCULATION_METHODS.find((m) => m.apiKey.toLowerCase() === key.toLowerCase()) ??
    CALCULATION_METHODS[1] // Muslim World League fallback
  );
}

export function getMadhabMeta(key: string): MadhabMeta {
  return MADHABS.find((m) => m.apiKey.toLowerCase() === key.toLowerCase()) ?? MADHABS[0];
}

export interface WorldCity {
  id: string;
  name: string;
  country: string;
  latitude: number;
  longitude: number;
  timezone: string;
}

export function getCityDisplayName(city: WorldCity): string {
  return city.country.trim().length > 0 ? `${city.name}, ${city.country}` : city.name;
}

export function suggestedMethodForCountry(country: string): CalculationMethod {
  switch (country) {
    case 'Jordan':
      return 'jordan_awqaf';
    case 'Saudi Arabia':
      return 'umm_al_qura';
    case 'Egypt':
      return 'egyptian';
    case 'UAE':
      return 'dubai';
    case 'Qatar':
      return 'qatar';
    case 'Kuwait':
      return 'kuwait';
    case 'Pakistan':
    case 'Bangladesh':
    case 'India':
    case 'Afghanistan':
      return 'karachi';
    case 'Singapore':
    case 'Malaysia':
    case 'Indonesia':
      return 'singapore';
    case 'Iran':
      return 'tehran';
    case 'Turkey':
      return 'turkey';
    case 'USA':
    case 'Canada':
      return 'north_america';
    default:
      return 'muslim_world_league';
  }
}

export function formatCoords(latitude: number, longitude: number): string {
  const ns = latitude >= 0 ? 'N' : 'S';
  const ew = longitude >= 0 ? 'E' : 'W';
  return `${Math.abs(latitude).toFixed(2)}°${ns}, ${Math.abs(longitude).toFixed(2)}°${ew}`;
}

export function getZoneOffsetMinutes(zoneId: string, now: Date = new Date()): number | null {
  try {
    const formatter = new Intl.DateTimeFormat('en-US', {
      timeZone: zoneId,
      year: 'numeric',
      month: '2-digit',
      day: '2-digit',
      hour: '2-digit',
      minute: '2-digit',
      second: '2-digit',
      hourCycle: 'h23',
    });
    const parts = formatter.formatToParts(now);
    const get = (type: string) => Number(parts.find((p) => p.type === type)?.value ?? 0);
    const hour = get('hour') === 24 ? 0 : get('hour');
    const asUtc = Date.UTC(get('year'), get('month') - 1, get('day'), hour, get('minute'), get('second'));
    const utcSecAligned = Math.floor(now.getTime() / 1000) * 1000;
    return Math.round((asUtc - utcSecAligned) / 60000);
  } catch {
    return null;
  }
}

export function formatZoneUtcOffset(zoneId: string, now: Date = new Date()): string {
  const totalMinutes = getZoneOffsetMinutes(zoneId, now);
  if (totalMinutes === null) return zoneId;
  const sign = totalMinutes >= 0 ? '+' : '-';
  const absMins = Math.abs(totalMinutes);
  const hours = Math.floor(absMins / 60);
  const mins = absMins % 60;
  if (mins === 0) {
    return `UTC${sign}${hours}`;
  }
  return `UTC${sign}${hours}:${String(mins).padStart(2, '0')}`;
}

export function formatZoneSummary(zoneId: string, now: Date = new Date()): string {
  const offset = formatZoneUtcOffset(zoneId, now);
  if (offset === zoneId) return zoneId;
  return `${zoneId} (${offset})`;
}

export const DEFAULT_CITY: WorldCity = {
  id: 'amman',
  name: 'Amman',
  country: 'Jordan',
  latitude: 31.95,
  longitude: 35.945,
  timezone: 'Asia/Amman',
};

/**
 * Curated offline directory of all 146 major cities worldwide (exact port of Android WorldCities.kt).
 */
export const WORLD_CITIES: readonly WorldCity[] = [
  // Jordan & Levant (12)
  DEFAULT_CITY,
  { id: 'irbid', name: 'Irbid', country: 'Jordan', latitude: 32.5568, longitude: 35.8469, timezone: 'Asia/Amman' },
  { id: 'zarqa', name: 'Zarqa', country: 'Jordan', latitude: 32.0728, longitude: 36.088, timezone: 'Asia/Amman' },
  { id: 'aqaba', name: 'Aqaba', country: 'Jordan', latitude: 29.5321, longitude: 35.0063, timezone: 'Asia/Amman' },
  { id: 'jerusalem', name: 'Jerusalem', country: 'Palestine', latitude: 31.7683, longitude: 35.2137, timezone: 'Asia/Jerusalem' },
  { id: 'ramallah', name: 'Ramallah', country: 'Palestine', latitude: 31.9038, longitude: 35.2034, timezone: 'Asia/Hebron' },
  { id: 'gaza', name: 'Gaza', country: 'Palestine', latitude: 31.5017, longitude: 34.4668, timezone: 'Asia/Gaza' },
  { id: 'beirut', name: 'Beirut', country: 'Lebanon', latitude: 33.8938, longitude: 35.5018, timezone: 'Asia/Beirut' },
  { id: 'damascus', name: 'Damascus', country: 'Syria', latitude: 33.5138, longitude: 36.2765, timezone: 'Asia/Damascus' },
  { id: 'aleppo', name: 'Aleppo', country: 'Syria', latitude: 36.2021, longitude: 37.1343, timezone: 'Asia/Damascus' },
  { id: 'baghdad', name: 'Baghdad', country: 'Iraq', latitude: 33.3152, longitude: 44.3661, timezone: 'Asia/Baghdad' },
  { id: 'erbil', name: 'Erbil', country: 'Iraq', latitude: 36.1911, longitude: 44.0092, timezone: 'Asia/Baghdad' },

  // Arabian Peninsula (13)
  { id: 'makkah', name: 'Makkah', country: 'Saudi Arabia', latitude: 21.4225, longitude: 39.8262, timezone: 'Asia/Riyadh' },
  { id: 'madinah', name: 'Madinah', country: 'Saudi Arabia', latitude: 24.4672, longitude: 39.6111, timezone: 'Asia/Riyadh' },
  { id: 'riyadh', name: 'Riyadh', country: 'Saudi Arabia', latitude: 24.7136, longitude: 46.6753, timezone: 'Asia/Riyadh' },
  { id: 'jeddah', name: 'Jeddah', country: 'Saudi Arabia', latitude: 21.4858, longitude: 39.1925, timezone: 'Asia/Riyadh' },
  { id: 'dammam', name: 'Dammam', country: 'Saudi Arabia', latitude: 26.4207, longitude: 50.0888, timezone: 'Asia/Riyadh' },
  { id: 'dubai', name: 'Dubai', country: 'UAE', latitude: 25.2048, longitude: 55.2708, timezone: 'Asia/Dubai' },
  { id: 'abu_dhabi', name: 'Abu Dhabi', country: 'UAE', latitude: 24.4539, longitude: 54.3773, timezone: 'Asia/Dubai' },
  { id: 'sharjah', name: 'Sharjah', country: 'UAE', latitude: 25.3463, longitude: 55.4209, timezone: 'Asia/Dubai' },
  { id: 'doha', name: 'Doha', country: 'Qatar', latitude: 25.2854, longitude: 51.531, timezone: 'Asia/Qatar' },
  { id: 'kuwait_city', name: 'Kuwait City', country: 'Kuwait', latitude: 29.3759, longitude: 47.9774, timezone: 'Asia/Kuwait' },
  { id: 'manama', name: 'Manama', country: 'Bahrain', latitude: 26.2285, longitude: 50.586, timezone: 'Asia/Bahrain' },
  { id: 'muscat', name: 'Muscat', country: 'Oman', latitude: 23.588, longitude: 58.3829, timezone: 'Asia/Muscat' },
  { id: 'sanaa', name: 'Sanaa', country: 'Yemen', latitude: 15.3694, longitude: 44.191, timezone: 'Asia/Aden' },

  // North Africa (9)
  { id: 'cairo', name: 'Cairo', country: 'Egypt', latitude: 30.0444, longitude: 31.2357, timezone: 'Africa/Cairo' },
  { id: 'alexandria', name: 'Alexandria', country: 'Egypt', latitude: 31.2001, longitude: 29.9187, timezone: 'Africa/Cairo' },
  { id: 'tripoli', name: 'Tripoli', country: 'Libya', latitude: 32.8872, longitude: 13.1913, timezone: 'Africa/Tripoli' },
  { id: 'tunis', name: 'Tunis', country: 'Tunisia', latitude: 36.8065, longitude: 10.1815, timezone: 'Africa/Tunis' },
  { id: 'algiers', name: 'Algiers', country: 'Algeria', latitude: 36.7538, longitude: 3.0588, timezone: 'Africa/Algiers' },
  { id: 'casablanca', name: 'Casablanca', country: 'Morocco', latitude: 33.5731, longitude: -7.5898, timezone: 'Africa/Casablanca' },
  { id: 'rabat', name: 'Rabat', country: 'Morocco', latitude: 34.0209, longitude: -6.8416, timezone: 'Africa/Casablanca' },
  { id: 'marrakech', name: 'Marrakech', country: 'Morocco', latitude: 31.6295, longitude: -7.9811, timezone: 'Africa/Casablanca' },
  { id: 'khartoum', name: 'Khartoum', country: 'Sudan', latitude: 15.5007, longitude: 32.5599, timezone: 'Africa/Khartoum' },

  // Sub-Saharan Africa (8)
  { id: 'lagos', name: 'Lagos', country: 'Nigeria', latitude: 6.5244, longitude: 3.3792, timezone: 'Africa/Lagos' },
  { id: 'abuja', name: 'Abuja', country: 'Nigeria', latitude: 9.0765, longitude: 7.3986, timezone: 'Africa/Lagos' },
  { id: 'dakar', name: 'Dakar', country: 'Senegal', latitude: 14.7167, longitude: -17.4677, timezone: 'Africa/Dakar' },
  { id: 'nairobi', name: 'Nairobi', country: 'Kenya', latitude: -1.2921, longitude: 36.8219, timezone: 'Africa/Nairobi' },
  { id: 'mogadishu', name: 'Mogadishu', country: 'Somalia', latitude: 2.0469, longitude: 45.3182, timezone: 'Africa/Mogadishu' },
  { id: 'addis_ababa', name: 'Addis Ababa', country: 'Ethiopia', latitude: 8.9806, longitude: 38.7578, timezone: 'Africa/Addis_Ababa' },
  { id: 'johannesburg', name: 'Johannesburg', country: 'South Africa', latitude: -26.2041, longitude: 28.0473, timezone: 'Africa/Johannesburg' },
  { id: 'cape_town', name: 'Cape Town', country: 'South Africa', latitude: -33.9249, longitude: 18.4241, timezone: 'Africa/Johannesburg' },

  // Turkey, Caucasus & Central Asia (7)
  { id: 'istanbul', name: 'Istanbul', country: 'Turkey', latitude: 41.0082, longitude: 28.9784, timezone: 'Europe/Istanbul' },
  { id: 'ankara', name: 'Ankara', country: 'Turkey', latitude: 39.9334, longitude: 32.8597, timezone: 'Europe/Istanbul' },
  { id: 'izmir', name: 'Izmir', country: 'Turkey', latitude: 38.4237, longitude: 27.1428, timezone: 'Europe/Istanbul' },
  { id: 'baku', name: 'Baku', country: 'Azerbaijan', latitude: 40.4093, longitude: 49.8671, timezone: 'Asia/Baku' },
  { id: 'tehran', name: 'Tehran', country: 'Iran', latitude: 35.6892, longitude: 51.389, timezone: 'Asia/Tehran' },
  { id: 'tashkent', name: 'Tashkent', country: 'Uzbekistan', latitude: 41.2995, longitude: 69.2401, timezone: 'Asia/Tashkent' },
  { id: 'almaty', name: 'Almaty', country: 'Kazakhstan', latitude: 43.2389, longitude: 76.8897, timezone: 'Asia/Almaty' },

  // South Asia (13)
  { id: 'islamabad', name: 'Islamabad', country: 'Pakistan', latitude: 33.6844, longitude: 73.0479, timezone: 'Asia/Karachi' },
  { id: 'karachi', name: 'Karachi', country: 'Pakistan', latitude: 24.8607, longitude: 67.0011, timezone: 'Asia/Karachi' },
  { id: 'lahore', name: 'Lahore', country: 'Pakistan', latitude: 31.5204, longitude: 74.3587, timezone: 'Asia/Karachi' },
  { id: 'peshawar', name: 'Peshawar', country: 'Pakistan', latitude: 34.0151, longitude: 71.5249, timezone: 'Asia/Karachi' },
  { id: 'dhaka', name: 'Dhaka', country: 'Bangladesh', latitude: 23.8103, longitude: 90.4125, timezone: 'Asia/Dhaka' },
  { id: 'new_delhi', name: 'New Delhi', country: 'India', latitude: 28.6139, longitude: 77.209, timezone: 'Asia/Kolkata' },
  { id: 'mumbai', name: 'Mumbai', country: 'India', latitude: 19.076, longitude: 72.8777, timezone: 'Asia/Kolkata' },
  { id: 'hyderabad', name: 'Hyderabad', country: 'India', latitude: 17.385, longitude: 78.4867, timezone: 'Asia/Kolkata' },
  { id: 'bengaluru', name: 'Bengaluru', country: 'India', latitude: 12.9716, longitude: 77.5946, timezone: 'Asia/Kolkata' },
  { id: 'kolkata', name: 'Kolkata', country: 'India', latitude: 22.5726, longitude: 88.3639, timezone: 'Asia/Kolkata' },
  { id: 'srinagar', name: 'Srinagar', country: 'India', latitude: 34.0837, longitude: 74.7973, timezone: 'Asia/Kolkata' },
  { id: 'colombo', name: 'Colombo', country: 'Sri Lanka', latitude: 6.9271, longitude: 79.8612, timezone: 'Asia/Colombo' },
  { id: 'kabul', name: 'Kabul', country: 'Afghanistan', latitude: 34.5553, longitude: 69.2075, timezone: 'Asia/Kabul' },

  // Southeast & East Asia (15)
  { id: 'kuala_lumpur', name: 'Kuala Lumpur', country: 'Malaysia', latitude: 3.139, longitude: 101.6869, timezone: 'Asia/Kuala_Lumpur' },
  { id: 'singapore', name: 'Singapore', country: 'Singapore', latitude: 1.3521, longitude: 103.8198, timezone: 'Asia/Singapore' },
  { id: 'jakarta', name: 'Jakarta', country: 'Indonesia', latitude: -6.2088, longitude: 106.8456, timezone: 'Asia/Jakarta' },
  { id: 'surabaya', name: 'Surabaya', country: 'Indonesia', latitude: -7.2575, longitude: 112.7521, timezone: 'Asia/Jakarta' },
  { id: 'bandung', name: 'Bandung', country: 'Indonesia', latitude: -6.9175, longitude: 107.6191, timezone: 'Asia/Jakarta' },
  { id: 'medan', name: 'Medan', country: 'Indonesia', latitude: 3.5952, longitude: 98.6722, timezone: 'Asia/Jakarta' },
  { id: 'makassar', name: 'Makassar', country: 'Indonesia', latitude: -5.1477, longitude: 119.4327, timezone: 'Asia/Makassar' },
  { id: 'bangkok', name: 'Bangkok', country: 'Thailand', latitude: 13.7563, longitude: 100.5018, timezone: 'Asia/Bangkok' },
  { id: 'manila', name: 'Manila', country: 'Philippines', latitude: 14.5995, longitude: 120.9842, timezone: 'Asia/Manila' },
  { id: 'tokyo', name: 'Tokyo', country: 'Japan', latitude: 35.6762, longitude: 139.6503, timezone: 'Asia/Tokyo' },
  { id: 'osaka', name: 'Osaka', country: 'Japan', latitude: 34.6937, longitude: 135.5023, timezone: 'Asia/Tokyo' },
  { id: 'seoul', name: 'Seoul', country: 'South Korea', latitude: 37.5665, longitude: 126.978, timezone: 'Asia/Seoul' },
  { id: 'beijing', name: 'Beijing', country: 'China', latitude: 39.9042, longitude: 116.4074, timezone: 'Asia/Shanghai' },
  { id: 'shanghai', name: 'Shanghai', country: 'China', latitude: 31.2304, longitude: 121.4737, timezone: 'Asia/Shanghai' },
  { id: 'hong_kong', name: 'Hong Kong', country: 'China', latitude: 22.3193, longitude: 114.1694, timezone: 'Asia/Hong_Kong' },

  // Europe (31)
  { id: 'london', name: 'London', country: 'United Kingdom', latitude: 51.5074, longitude: -0.1278, timezone: 'Europe/London' },
  { id: 'birmingham', name: 'Birmingham', country: 'United Kingdom', latitude: 52.4862, longitude: -1.8904, timezone: 'Europe/London' },
  { id: 'manchester', name: 'Manchester', country: 'United Kingdom', latitude: 53.4808, longitude: -2.2426, timezone: 'Europe/London' },
  { id: 'edinburgh', name: 'Edinburgh', country: 'United Kingdom', latitude: 55.9533, longitude: -3.1883, timezone: 'Europe/London' },
  { id: 'dublin', name: 'Dublin', country: 'Ireland', latitude: 53.3498, longitude: -6.2603, timezone: 'Europe/Dublin' },
  { id: 'paris', name: 'Paris', country: 'France', latitude: 48.8566, longitude: 2.3522, timezone: 'Europe/Paris' },
  { id: 'marseille', name: 'Marseille', country: 'France', latitude: 43.2965, longitude: 5.3698, timezone: 'Europe/Paris' },
  { id: 'lyon', name: 'Lyon', country: 'France', latitude: 45.764, longitude: 4.8357, timezone: 'Europe/Paris' },
  { id: 'brussels', name: 'Brussels', country: 'Belgium', latitude: 50.8503, longitude: 4.3517, timezone: 'Europe/Brussels' },
  { id: 'amsterdam', name: 'Amsterdam', country: 'Netherlands', latitude: 52.3676, longitude: 4.9041, timezone: 'Europe/Amsterdam' },
  { id: 'rotterdam', name: 'Rotterdam', country: 'Netherlands', latitude: 51.9244, longitude: 4.4777, timezone: 'Europe/Amsterdam' },
  { id: 'berlin', name: 'Berlin', country: 'Germany', latitude: 52.52, longitude: 13.405, timezone: 'Europe/Berlin' },
  { id: 'munich', name: 'Munich', country: 'Germany', latitude: 48.1351, longitude: 11.582, timezone: 'Europe/Berlin' },
  { id: 'frankfurt', name: 'Frankfurt', country: 'Germany', latitude: 50.1109, longitude: 8.6821, timezone: 'Europe/Berlin' },
  { id: 'hamburg', name: 'Hamburg', country: 'Germany', latitude: 53.5511, longitude: 9.9937, timezone: 'Europe/Berlin' },
  { id: 'zurich', name: 'Zurich', country: 'Switzerland', latitude: 47.3769, longitude: 8.5417, timezone: 'Europe/Zurich' },
  { id: 'vienna', name: 'Vienna', country: 'Austria', latitude: 48.2082, longitude: 16.3738, timezone: 'Europe/Vienna' },
  { id: 'madrid', name: 'Madrid', country: 'Spain', latitude: 40.4168, longitude: -3.7038, timezone: 'Europe/Madrid' },
  { id: 'barcelona', name: 'Barcelona', country: 'Spain', latitude: 41.3874, longitude: 2.1686, timezone: 'Europe/Madrid' },
  { id: 'rome', name: 'Rome', country: 'Italy', latitude: 41.9028, longitude: 12.4964, timezone: 'Europe/Rome' },
  { id: 'milan', name: 'Milan', country: 'Italy', latitude: 45.4642, longitude: 9.19, timezone: 'Europe/Rome' },
  { id: 'stockholm', name: 'Stockholm', country: 'Sweden', latitude: 59.3293, longitude: 18.0686, timezone: 'Europe/Stockholm' },
  { id: 'oslo', name: 'Oslo', country: 'Norway', latitude: 59.9139, longitude: 10.7522, timezone: 'Europe/Oslo' },
  { id: 'copenhagen', name: 'Copenhagen', country: 'Denmark', latitude: 55.6761, longitude: 12.5683, timezone: 'Europe/Copenhagen' },
  { id: 'helsinki', name: 'Helsinki', country: 'Finland', latitude: 60.1699, longitude: 24.9384, timezone: 'Europe/Helsinki' },
  { id: 'warsaw', name: 'Warsaw', country: 'Poland', latitude: 52.2297, longitude: 21.0122, timezone: 'Europe/Warsaw' },
  { id: 'krakow', name: 'Kraków', country: 'Poland', latitude: 50.0647, longitude: 19.945, timezone: 'Europe/Warsaw' },
  { id: 'athens', name: 'Athens', country: 'Greece', latitude: 37.9838, longitude: 23.7275, timezone: 'Europe/Athens' },
  { id: 'sarajevo', name: 'Sarajevo', country: 'Bosnia & Herzegovina', latitude: 43.8563, longitude: 18.4131, timezone: 'Europe/Sarajevo' },
  { id: 'moscow', name: 'Moscow', country: 'Russia', latitude: 55.7558, longitude: 37.6173, timezone: 'Europe/Moscow' },
  { id: 'reykjavik', name: 'Reykjavik', country: 'Iceland', latitude: 64.1466, longitude: -21.9426, timezone: 'Atlantic/Reykjavik' },

  // North America (26)
  { id: 'new_york', name: 'New York', country: 'USA', latitude: 40.7128, longitude: -74.006, timezone: 'America/New_York' },
  { id: 'washington_dc', name: 'Washington, D.C.', country: 'USA', latitude: 38.9072, longitude: -77.0369, timezone: 'America/New_York' },
  { id: 'boston', name: 'Boston', country: 'USA', latitude: 42.3601, longitude: -71.0589, timezone: 'America/New_York' },
  { id: 'philadelphia', name: 'Philadelphia', country: 'USA', latitude: 39.9526, longitude: -75.1652, timezone: 'America/New_York' },
  { id: 'chicago', name: 'Chicago', country: 'USA', latitude: 41.8781, longitude: -87.6298, timezone: 'America/Chicago' },
  { id: 'detroit', name: 'Detroit', country: 'USA', latitude: 42.3314, longitude: -83.0458, timezone: 'America/Detroit' },
  { id: 'dearborn', name: 'Dearborn', country: 'USA', latitude: 42.3223, longitude: -83.1763, timezone: 'America/Detroit' },
  { id: 'houston', name: 'Houston', country: 'USA', latitude: 29.7604, longitude: -95.3698, timezone: 'America/Chicago' },
  { id: 'dallas', name: 'Dallas', country: 'USA', latitude: 32.7767, longitude: -96.797, timezone: 'America/Chicago' },
  { id: 'atlanta', name: 'Atlanta', country: 'USA', latitude: 33.749, longitude: -84.388, timezone: 'America/New_York' },
  { id: 'miami', name: 'Miami', country: 'USA', latitude: 25.7617, longitude: -80.1918, timezone: 'America/New_York' },
  { id: 'minneapolis', name: 'Minneapolis', country: 'USA', latitude: 44.9778, longitude: -93.265, timezone: 'America/Chicago' },
  { id: 'denver', name: 'Denver', country: 'USA', latitude: 39.7392, longitude: -104.9903, timezone: 'America/Denver' },
  { id: 'phoenix', name: 'Phoenix', country: 'USA', latitude: 33.4484, longitude: -112.074, timezone: 'America/Phoenix' },
  { id: 'los_angeles', name: 'Los Angeles', country: 'USA', latitude: 34.0522, longitude: -118.2437, timezone: 'America/Los_Angeles' },
  { id: 'san_francisco', name: 'San Francisco', country: 'USA', latitude: 37.7749, longitude: -122.4194, timezone: 'America/Los_Angeles' },
  { id: 'san_jose', name: 'San Jose', country: 'USA', latitude: 37.3382, longitude: -121.8863, timezone: 'America/Los_Angeles' },
  { id: 'seattle', name: 'Seattle', country: 'USA', latitude: 47.6062, longitude: -122.3321, timezone: 'America/Los_Angeles' },
  { id: 'honolulu', name: 'Honolulu', country: 'USA', latitude: 21.3069, longitude: -157.8583, timezone: 'Pacific/Honolulu' },
  { id: 'toronto', name: 'Toronto', country: 'Canada', latitude: 43.6532, longitude: -79.3832, timezone: 'America/Toronto' },
  { id: 'montreal', name: 'Montreal', country: 'Canada', latitude: 45.5017, longitude: -73.5673, timezone: 'America/Toronto' },
  { id: 'ottawa', name: 'Ottawa', country: 'Canada', latitude: 45.4215, longitude: -75.6972, timezone: 'America/Toronto' },
  { id: 'vancouver', name: 'Vancouver', country: 'Canada', latitude: 49.2827, longitude: -123.1207, timezone: 'America/Vancouver' },
  { id: 'calgary', name: 'Calgary', country: 'Canada', latitude: 51.0447, longitude: -114.0719, timezone: 'America/Edmonton' },
  { id: 'edmonton', name: 'Edmonton', country: 'Canada', latitude: 53.5461, longitude: -113.4938, timezone: 'America/Edmonton' },
  { id: 'mexico_city', name: 'Mexico City', country: 'Mexico', latitude: 19.4326, longitude: -99.1332, timezone: 'America/Mexico_City' },

  // South America (5)
  { id: 'sao_paulo', name: 'São Paulo', country: 'Brazil', latitude: -23.5505, longitude: -46.6333, timezone: 'America/Sao_Paulo' },
  { id: 'buenos_aires', name: 'Buenos Aires', country: 'Argentina', latitude: -34.6037, longitude: -58.3816, timezone: 'America/Argentina/Buenos_Aires' },
  { id: 'bogota', name: 'Bogotá', country: 'Colombia', latitude: 4.711, longitude: -74.0721, timezone: 'America/Bogota' },
  { id: 'santiago', name: 'Santiago', country: 'Chile', latitude: -33.4489, longitude: -70.6693, timezone: 'America/Santiago' },
  { id: 'lima', name: 'Lima', country: 'Peru', latitude: -12.0464, longitude: -77.0428, timezone: 'America/Lima' },

  // Oceania (7)
  { id: 'sydney', name: 'Sydney', country: 'Australia', latitude: -33.8688, longitude: 151.2093, timezone: 'Australia/Sydney' },
  { id: 'melbourne', name: 'Melbourne', country: 'Australia', latitude: -37.8136, longitude: 144.9631, timezone: 'Australia/Melbourne' },
  { id: 'brisbane', name: 'Brisbane', country: 'Australia', latitude: -27.4698, longitude: 153.0251, timezone: 'Australia/Brisbane' },
  { id: 'perth', name: 'Perth', country: 'Australia', latitude: -31.9505, longitude: 115.8605, timezone: 'Australia/Perth' },
  { id: 'adelaide', name: 'Adelaide', country: 'Australia', latitude: -34.9285, longitude: 138.6007, timezone: 'Australia/Adelaide' },
  { id: 'auckland', name: 'Auckland', country: 'New Zealand', latitude: -36.8509, longitude: 174.7645, timezone: 'Pacific/Auckland' },
  { id: 'wellington', name: 'Wellington', country: 'New Zealand', latitude: -41.2865, longitude: 174.7762, timezone: 'Pacific/Auckland' },
] as const;

export function filterWorldCities(query: string): WorldCity[] {
  const q = query.trim().toLowerCase();
  if (!q) return [...WORLD_CITIES];
  return WORLD_CITIES.filter(
    (city) =>
      city.name.toLowerCase().includes(q) ||
      city.country.toLowerCase().includes(q) ||
      city.timezone.toLowerCase().includes(q)
  );
}

/**
 * Matches saved coordinates against the offline city directory using the exact Android tolerances:
 * < 0.06° with matching timezone, OR < 0.02° regardless of timezone.
 */
export function findMatchingCity(
  latitude: number,
  longitude: number,
  timezone: string
): WorldCity | null {
  const tzLower = timezone.toLowerCase();
  const byTz = WORLD_CITIES.find(
    (city) =>
      Math.abs(city.latitude - latitude) < 0.06 &&
      Math.abs(city.longitude - longitude) < 0.06 &&
      city.timezone.toLowerCase() === tzLower
  );
  if (byTz) return byTz;

  return (
    WORLD_CITIES.find(
      (city) =>
        Math.abs(city.latitude - latitude) < 0.02 &&
        Math.abs(city.longitude - longitude) < 0.02
    ) ?? null
  );
}

/**
 * Finds the nearest known city within a rough degree threshold (useful after browser Geolocation).
 */
export function findNearestCity(
  latitude: number,
  longitude: number,
  maxDeltaDeg = 0.5
): WorldCity | null {
  let best: WorldCity | null = null;
  let bestDistSq = maxDeltaDeg * maxDeltaDeg;
  for (const city of WORLD_CITIES) {
    const dLat = city.latitude - latitude;
    const dLon = city.longitude - longitude;
    const distSq = dLat * dLat + dLon * dLon;
    if (distSq < bestDistSq) {
      bestDistSq = distSq;
      best = city;
    }
  }
  return best;
}

export function getDeviceTimezone(): string {
  try {
    return Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC';
  } catch {
    return 'UTC';
  }
}

export function getIanaTimezones(): string[] {
  const deviceZone = getDeviceTimezone();
  let rawZones: string[];
  try {
    const intlWithSupported = Intl as typeof Intl & {
      supportedValuesOf?: (key: string) => string[];
    };
    if (typeof intlWithSupported.supportedValuesOf === 'function') {
      rawZones = intlWithSupported.supportedValuesOf('timeZone');
    } else {
      rawZones = Array.from(new Set(WORLD_CITIES.map((c) => c.timezone)));
    }
  } catch {
    rawZones = Array.from(new Set(WORLD_CITIES.map((c) => c.timezone)));
  }

  const filtered = rawZones
    .filter(
      (tz) =>
        tz.includes('/') &&
        !tz.startsWith('Etc/') &&
        !tz.startsWith('SystemV/') &&
        tz !== deviceZone
    )
    .sort((a, b) => a.localeCompare(b));

  return [deviceZone, ...filtered];
}
