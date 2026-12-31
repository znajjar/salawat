import { afterEach, describe, expect, it, vi } from 'vitest';
import {
  clearAuthStorage,
  getCachedIshaBedtime,
  getCachedIshaBedtimeEnabled,
  setCachedIshaBedtime,
  setCachedIshaBedtimeEnabled,
} from '../storage';
import {
  DEFAULT_ISHA_BEDTIME,
  DEFAULT_ISHA_BEDTIME_ENABLED,
  DEFAULT_REMINDER_MINUTES,
  ISHA_BEDTIME_PRESETS,
  MAX_REMINDER_MINUTES,
  MIN_REMINDER_MINUTES,
  NOTIFICATION_ACTION_EARLIER_TIME,
  NOTIFICATION_ACTION_PRAYED_NOW,
  arrayBufferToBase64Url,
  buildReminderActionUrl,
  buildReminderNotificationTag,
  buildSpectatorAlertUrl,
  clampReminderMinutes,
  computePrayerReminderTriggerMs,
  computeReminderTriggerMs,
  dismissLoggedPrayerReminderNotifications,
  dismissPrayerReminderNotification,
  findDueForegroundReminders,
  formatBedtimeLabel,
  formatPersonalIshaBedtimeCopy,
  formatSpectatorAlertTitle,
  formatSpectatorIshaBedtimeBody,
  formatSpectatorParticipantNames,
  getNotificationCapabilities,
  isValidBedtimeHHMM,
  normalizeBedtimeHHMM,
  parseReminderNotificationQuery,
  resolveIshaBedtimeMs,
  urlBase64ToUint8Array,
  validateReminderMinutes,
} from '../reminders';
import { detectPlatform } from '../platform';
import type { DailyScheduleResponse } from '../../types/api';

const SAMPLE_SCHEDULE: DailyScheduleResponse = {
  location_configured: true,
  date: '2026-12-19',
  timezone: 'Asia/Amman',
  location: {
    latitude: 31.95,
    longitude: 35.945,
    timezone: 'Asia/Amman',
    calculation_method: 'jordan_awqaf',
    madhab: 'shafi',
  },
  prayers: [
    {
      prayer: 'fajr',
      window_start: '2026-12-19T02:00:00Z',
      window_end: '2026-12-19T03:30:00Z',
      log: {
        id: 'log-1',
        user_id: 'user-1',
        prayer_date: '2026-12-19',
        prayer: 'fajr',
        prayed_at: '2026-12-19T02:10:00Z',
        logged_at: '2026-12-19T02:10:00Z',
        window_start: '2026-12-19T02:00:00Z',
        window_end: '2026-12-19T03:30:00Z',
        is_late: false,
      },
    },
    {
      prayer: 'asr',
      window_start: '2026-12-19T12:00:00Z',
      window_end: '2026-12-19T13:30:00Z',
      log: null,
    },
    {
      prayer: 'maghrib',
      window_start: '2026-12-19T13:30:00Z',
      window_end: '2026-12-19T14:20:00Z',
      log: null,
    },
  ],
};

describe('reminder settings validation and base64url conversion', () => {
  it('validates and clamps lead time minutes cleanly', () => {
    expect(validateReminderMinutes(MIN_REMINDER_MINUTES)).toBeNull();
    expect(validateReminderMinutes(DEFAULT_REMINDER_MINUTES)).toBeNull();
    expect(validateReminderMinutes(MAX_REMINDER_MINUTES)).toBeNull();
    expect(validateReminderMinutes(0)).not.toBeNull();
    expect(validateReminderMinutes(121)).not.toBeNull();
    expect(validateReminderMinutes(12.5)).not.toBeNull();

    expect(clampReminderMinutes(0)).toBe(MIN_REMINDER_MINUTES);
    expect(clampReminderMinutes(500)).toBe(MAX_REMINDER_MINUTES);
    expect(clampReminderMinutes(NaN)).toBe(DEFAULT_REMINDER_MINUTES);
  });

  it('round-trips base64url VAPID/push keys without padding', () => {
    const sample =
      'BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4';
    const bytes = urlBase64ToUint8Array(sample);
    expect(bytes.length).toBe(65);
    expect(bytes[0]).toBe(0x04);
    expect(arrayBufferToBase64Url(bytes.buffer)).toBe(sample);
  });
});

describe('computeReminderTriggerMs & findDueForegroundReminders', () => {
  it('computes trigger time and clamps to window start if lead time exceeds window length', () => {
    const trigger15 = computeReminderTriggerMs(
      '2026-12-19T12:00:00Z',
      '2026-12-19T13:30:00Z',
      15
    );
    expect(trigger15).toBe(Date.parse('2026-12-19T13:15:00Z'));

    // 50-minute window with 120-minute lead time -> clamped to window_start
    const clamped = computeReminderTriggerMs(
      '2026-12-19T13:30:00Z',
      '2026-12-19T14:20:00Z',
      120
    );
    expect(clamped).toBe(Date.parse('2026-12-19T13:30:00Z'));
  });

  it('finds unlogged due reminders per user, skips logged prayers, and respects deduplication', () => {
    // Fajr is already logged: even 5m before Fajr ends, must not fire
    const fajrDue = findDueForegroundReminders(
      SAMPLE_SCHEDULE,
      15,
      Date.parse('2026-12-19T03:25:00Z'),
      new Set()
    );
    expect(fajrDue).toHaveLength(0);

    // 16m before Asr ends -> not yet due
    const beforeAsr = findDueForegroundReminders(
      SAMPLE_SCHEDULE,
      15,
      Date.parse('2026-12-19T13:14:00Z'),
      new Set()
    );
    expect(beforeAsr).toHaveLength(0);

    // 15m before Asr ends -> due!
    const atAsr = findDueForegroundReminders(
      SAMPLE_SCHEDULE,
      15,
      Date.parse('2026-12-19T13:15:00Z'),
      new Set()
    );
    expect(atAsr).toHaveLength(1);
    expect(atAsr[0].key).toBe('2026-12-19:asr');
    expect(atAsr[0].tag).toBe('salawat-reminder-2026-12-19-asr');
    expect(atAsr[0].url).toBe('/?tab=today&date=2026-12-19');
    expect(atAsr[0].prayer).toBe('asr');
    expect(atAsr[0].remainingMinutes).toBe(15);
    expect(atAsr[0].title).toBe('Asr ends in 15 min');
    expect(atAsr[0].body).toContain('16:30'); // 13:30Z in Asia/Amman (+03:00)

    const atAsr12 = findDueForegroundReminders(
      SAMPLE_SCHEDULE,
      15,
      Date.parse('2026-12-19T13:15:00Z'),
      new Set(),
      false
    );
    expect(atAsr12).toHaveLength(1);
    expect(atAsr12[0].body).toContain('4:30 PM');

    // Deduplicated when key is already marked notified
    const deduped = findDueForegroundReminders(
      SAMPLE_SCHEDULE,
      15,
      Date.parse('2026-12-19T13:16:00Z'),
      new Set([atAsr[0].key])
    );
    expect(deduped).toHaveLength(0);

    // Too close to end (< 10s left) -> skipped
    const almostEnded = findDueForegroundReminders(
      SAMPLE_SCHEDULE,
      15,
      Date.parse('2026-12-19T13:29:55Z'),
      new Set()
    );
    expect(almostEnded).toHaveLength(0);
  });

  it('returns no due reminders when user location is unconfigured', () => {
    const unconfigured: DailyScheduleResponse = {
      location_configured: false,
      date: '2026-12-19',
      timezone: null,
      location: null,
      prayers: [],
    };
    const due = findDueForegroundReminders(
      unconfigured,
      15,
      Date.parse('2026-12-19T13:15:00Z'),
      new Set()
    );
    expect(due).toHaveLength(0);
  });
});

describe('getNotificationCapabilities', () => {
  it('flags iOS Safari browser tabs as requiring Home Screen install', () => {
    const iphoneSafari = detectPlatform({
      userAgent:
        'Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1',
      platform: 'iPhone',
      maxTouchPoints: 5,
      standaloneNavigator: false,
      standaloneMedia: false,
    });
    const caps = getNotificationCapabilities(iphoneSafari, {
      hasNotification: false,
      hasServiceWorker: true,
      hasPushManager: false,
      isSecureContext: true,
    });
    expect(caps.needsIOSHomeScreenInstall).toBe(true);
    expect(caps.pushSupported).toBe(false);
  });

  it('enables push on standalone iOS Home Screen PWA', () => {
    const iphonePwa = detectPlatform({
      userAgent:
        'Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148',
      platform: 'iPhone',
      maxTouchPoints: 5,
      standaloneNavigator: true,
      standaloneMedia: true,
    });
    const caps = getNotificationCapabilities(iphonePwa, {
      hasNotification: true,
      hasServiceWorker: true,
      hasPushManager: true,
      isSecureContext: true,
      permission: 'default',
    });
    expect(caps.needsIOSHomeScreenInstall).toBe(false);
    expect(caps.pushSupported).toBe(true);
    expect(caps.permission).toBe('default');
  });
});

describe('notification action URLs and query parsing', () => {
  it('builds and parses group-free Prayed Now and Earlier Time action URLs', () => {
    const earlierUrl = buildReminderActionUrl({
      prayerDate: '2026-12-19',
      prayer: 'isha',
      action: NOTIFICATION_ACTION_EARLIER_TIME,
    });
    expect(earlierUrl).not.toContain('group=');
    const parsedEarlier = parseReminderNotificationQuery(
      new URL(earlierUrl, 'https://salawat.example').searchParams
    );
    expect(parsedEarlier).toEqual({
      prayerDate: '2026-12-19',
      prayer: 'isha',
      action: NOTIFICATION_ACTION_EARLIER_TIME,
    });

    const prayedUrl = buildReminderActionUrl({
      prayerDate: '2026-12-19',
      prayer: 'asr',
      action: NOTIFICATION_ACTION_PRAYED_NOW,
    });
    const parsedPrayed = parseReminderNotificationQuery(
      new URL(prayedUrl, 'https://salawat.example').searchParams
    );
    expect(parsedPrayed.action).toBe(NOTIFICATION_ACTION_PRAYED_NOW);
    expect(parsedPrayed.prayer).toBe('asr');

    // Rejects invalid dates, prayers, and unknown action names safely
    const invalid = parseReminderNotificationQuery(
      new URLSearchParams('date=not-a-date&prayer=unknown&action=bad')
    );
    expect(invalid).toEqual({
      prayerDate: null,
      prayer: null,
      action: null,
    });
  });
});

describe('reminder notification dismissal helpers', () => {
  it('builds consistent reminder tags and closes matching active notifications', async () => {
    expect(buildReminderNotificationTag('2026-12-19', 'asr')).toBe(
      'salawat-reminder-2026-12-19-asr'
    );

    const closedTags: string[] = [];
    const active = [
      {
        tag: 'salawat-reminder-2026-12-19-asr',
        close: () => closedTags.push('asr'),
      },
      {
        tag: 'salawat-reminder-2026-12-19-maghrib',
        close: () => closedTags.push('maghrib'),
      },
    ];
    const mockReg = {
      getNotifications: async (filter?: { tag?: string }) =>
        filter?.tag ? active.filter((n) => n.tag === filter.tag) : active,
    };

    const closedSingle = await dismissPrayerReminderNotification('2026-12-19', 'asr', mockReg);
    expect(closedSingle).toBe(1);
    expect(closedTags).toEqual(['asr']);

    closedTags.length = 0;
    const closedBatch = await dismissLoggedPrayerReminderNotifications(
      '2026-12-19',
      ['fajr', 'maghrib'],
      mockReg
    );
    expect(closedBatch).toBe(1);
    expect(closedTags).toEqual(['maghrib']);

    expect(await dismissLoggedPrayerReminderNotifications('2026-12-19', [], mockReg)).toBe(0);
    expect(await dismissPrayerReminderNotification('2026-12-19', 'asr', null)).toBe(0);
  });
});

describe('spectator participant prayer alert helpers', () => {
  it('formats singular, pair, and 3+ combined participant alert titles cleanly', () => {
    expect(formatSpectatorParticipantNames([])).toBe('A participant');
    expect(formatSpectatorParticipantNames(['Ahmad'])).toBe('Ahmad');
    expect(formatSpectatorParticipantNames(['Ahmad', 'Omar'])).toBe('Ahmad & Omar');
    expect(formatSpectatorParticipantNames(['Ahmad', 'Omar', 'Zaid'])).toBe(
      'Ahmad, Omar & 1 other'
    );
    expect(formatSpectatorParticipantNames(['Ahmad', 'Omar', 'Zaid', 'Bilal'])).toBe(
      'Ahmad, Omar & 2 others'
    );

    expect(formatSpectatorAlertTitle(['Ahmad'], 'asr')).toBe("Ahmad hasn't prayed Asr");
    expect(formatSpectatorAlertTitle(['Ahmad', 'Omar'], 'asr')).toBe(
      "Ahmad & Omar haven't prayed Asr"
    );
    expect(formatSpectatorAlertTitle(['Ahmad', 'Omar', 'Zaid'], 'fajr')).toBe(
      "Ahmad, Omar & 1 other haven't prayed Fajr"
    );
    expect(formatSpectatorAlertTitle(['Ahmad', 'Omar', 'Zaid', 'Bilal'], 'isha')).toBe(
      "Ahmad, Omar & 2 others haven't prayed Isha"
    );
  });

  it('builds leaderboard deep-link URLs for spectator alerts', () => {
    expect(buildSpectatorAlertUrl('grp-123')).toBe('/?tab=leaderboard&group=grp-123');
    expect(buildSpectatorAlertUrl('  ')).toBe('/?tab=leaderboard');
  });
});

describe('Isha bedtime validation, formatting, and trigger math', () => {
  it('validates, normalizes, and formats HH:MM bedtime values cleanly', () => {
    expect(DEFAULT_ISHA_BEDTIME).toBe('22:00');
    expect(DEFAULT_ISHA_BEDTIME_ENABLED).toBe(true);
    expect(ISHA_BEDTIME_PRESETS).toEqual(['21:00', '21:30', '22:00', '22:30', '23:00', '00:00']);

    expect(isValidBedtimeHHMM('00:00')).toBe(true);
    expect(isValidBedtimeHHMM('09:05')).toBe(true);
    expect(isValidBedtimeHHMM('22:00')).toBe(true);
    expect(isValidBedtimeHHMM('23:59')).toBe(true);
    expect(isValidBedtimeHHMM('24:00')).toBe(false);
    expect(isValidBedtimeHHMM('22:60')).toBe(false);
    expect(isValidBedtimeHHMM('9:00')).toBe(false);
    expect(isValidBedtimeHHMM('-01:00')).toBe(false);
    expect(isValidBedtimeHHMM('22:00:00')).toBe(false);
    expect(isValidBedtimeHHMM('')).toBe(false);
    expect(isValidBedtimeHHMM('not-a-time')).toBe(false);

    expect(normalizeBedtimeHHMM(' 23:15 ')).toBe('23:15');
    expect(normalizeBedtimeHHMM('invalid')).toBe('22:00');
    expect(normalizeBedtimeHHMM(null)).toBe('22:00');
    expect(normalizeBedtimeHHMM(undefined)).toBe('22:00');

    expect(formatBedtimeLabel('22:00', false)).toBe('10:00 PM');
    expect(formatBedtimeLabel('22:00', true)).toBe('22:00');
    expect(formatBedtimeLabel('00:00', false)).toBe('12:00 AM');
    expect(formatBedtimeLabel('00:00', true)).toBe('00:00');
    expect(formatBedtimeLabel('21:30', false)).toBe('9:30 PM');
    expect(formatBedtimeLabel('21:30', true)).toBe('21:30');
    expect(formatBedtimeLabel('12:00', false)).toBe('12:00 PM');
    expect(formatBedtimeLabel('00:30', false)).toBe('12:30 AM');
    expect(formatBedtimeLabel('invalid', false)).toBe('invalid');
  });

  it('resolves evening and post-midnight bedtimes in local timezone accurately', () => {
    // Asia/Amman is UTC+03:00 in winter: 22:00 on 2026-12-19 => 19:00Z
    expect(resolveIshaBedtimeMs('2026-12-19', 'Asia/Amman', '22:00')).toBe(
      Date.parse('2026-12-19T19:00:00Z')
    );

    // Post-midnight 00:30 anchors to 2026-12-20 00:30 Asia/Amman => 2026-12-19T21:30:00Z
    expect(resolveIshaBedtimeMs('2026-12-19', 'Asia/Amman', '00:30')).toBe(
      Date.parse('2026-12-19T21:30:00Z')
    );

    // Year rollover at midnight 00:00
    expect(resolveIshaBedtimeMs('2026-12-31', 'UTC', '00:00')).toBe(
      Date.parse('2027-01-01T00:00:00Z')
    );

    // Negative offset timezone (America/New_York EST -05:00)
    expect(resolveIshaBedtimeMs('2026-12-19', 'America/New_York', '22:00')).toBe(
      Date.parse('2026-12-20T03:00:00Z')
    );
    expect(resolveIshaBedtimeMs('2026-12-19', 'America/New_York', '00:30')).toBe(
      Date.parse('2026-12-20T05:30:00Z')
    );

    // DST fall-back overlap picks earliest occurrence (America/New_York & Europe/Berlin)
    expect(resolveIshaBedtimeMs('2026-10-31', 'America/New_York', '01:30')).toBe(
      Date.parse('2026-11-01T05:30:00Z')
    );
    expect(resolveIshaBedtimeMs('2026-10-24', 'Europe/Berlin', '02:30')).toBe(
      Date.parse('2026-10-25T00:30:00Z')
    );

    // DST spring-forward gap steps forward cleanly (America/New_York & Europe/Berlin)
    expect(resolveIshaBedtimeMs('2026-03-07', 'America/New_York', '02:30')).toBe(
      Date.parse('2026-03-08T07:30:00Z')
    );
    expect(resolveIshaBedtimeMs('2026-03-28', 'Europe/Berlin', '02:30')).toBe(
      Date.parse('2026-03-29T01:30:00Z')
    );

    // Invalid dates and times return null
    expect(resolveIshaBedtimeMs('2026-02-31', 'UTC', '22:00')).toBeNull();
    expect(resolveIshaBedtimeMs('bad-date', 'UTC', '22:00')).toBeNull();
    expect(resolveIshaBedtimeMs('2026-12-19', 'UTC', '25:00')).toBeNull();
  });

  it('computes bedtime-aware trigger times across all edge cases', () => {
    // Winter Isha in Asia/Amman (+03:00): 18:10 local (15:10Z) -> Fajr 05:10 local next day (02:10Z)
    const winterStart = '2026-12-19T15:10:00Z';
    const winterEnd = '2026-12-20T02:10:00Z';

    // 1. Normal 22:00 bedtime with 15m lead -> fires at 21:45 local (18:45Z)
    expect(
      computePrayerReminderTriggerMs({
        prayer: 'isha',
        prayerDate: '2026-12-19',
        windowStartIso: winterStart,
        windowEndIso: winterEnd,
        timezone: 'Asia/Amman',
        minutesBeforeEnd: 15,
        ishaBedtimeEnabled: true,
        ishaBedtime: '22:00',
      })
    ).toEqual({
      triggerMs: Date.parse('2026-12-19T18:45:00Z'),
      usedBedtime: true,
      bedtimeHHMM: '22:00',
    });

    // 2. Post-midnight 00:30 bedtime with 15m lead -> fires at 00:15 local (21:15Z)
    expect(
      computePrayerReminderTriggerMs({
        prayer: 'isha',
        prayerDate: '2026-12-19',
        windowStartIso: winterStart,
        windowEndIso: winterEnd,
        timezone: 'Asia/Amman',
        minutesBeforeEnd: 15,
        ishaBedtimeEnabled: true,
        ishaBedtime: '00:30',
      })
    ).toEqual({
      triggerMs: Date.parse('2026-12-19T21:15:00Z'),
      usedBedtime: true,
      bedtimeHHMM: '00:30',
    });

    // 3. Bedtime before Isha start (summer Isha starts 22:15 local, bedtime 22:00) -> clamps to Isha start
    const summerStart = '2026-06-21T19:15:00Z'; // 22:15 Asia/Amman (+03:00)
    const summerEnd = '2026-06-22T01:00:00Z'; // 04:00 Asia/Amman
    expect(
      computePrayerReminderTriggerMs({
        prayer: 'isha',
        prayerDate: '2026-06-21',
        windowStartIso: summerStart,
        windowEndIso: summerEnd,
        timezone: 'Asia/Amman',
        minutesBeforeEnd: 15,
        ishaBedtimeEnabled: true,
        ishaBedtime: '22:00',
      })
    ).toEqual({
      triggerMs: Date.parse(summerStart),
      usedBedtime: true,
      bedtimeHHMM: '22:00',
    });

    // 4. Bedtime after Fajr (05:30 local > 05:10 Fajr) -> falls back to Fajr - lead (04:55 local / 01:55Z)
    expect(
      computePrayerReminderTriggerMs({
        prayer: 'isha',
        prayerDate: '2026-12-19',
        windowStartIso: winterStart,
        windowEndIso: winterEnd,
        timezone: 'Asia/Amman',
        minutesBeforeEnd: 15,
        ishaBedtimeEnabled: true,
        ishaBedtime: '05:30',
      })
    ).toEqual({
      triggerMs: Date.parse('2026-12-20T01:55:00Z'),
      usedBedtime: false,
      bedtimeHHMM: null,
    });

    // 5. Bedtime disabled -> uses Fajr - lead
    expect(
      computePrayerReminderTriggerMs({
        prayer: 'isha',
        prayerDate: '2026-12-19',
        windowStartIso: winterStart,
        windowEndIso: winterEnd,
        timezone: 'Asia/Amman',
        minutesBeforeEnd: 15,
        ishaBedtimeEnabled: false,
        ishaBedtime: '22:00',
      })
    ).toEqual({
      triggerMs: Date.parse('2026-12-20T01:55:00Z'),
      usedBedtime: false,
      bedtimeHHMM: null,
    });

    // 6. Non-Isha prayer ignores bedtime completely
    expect(
      computePrayerReminderTriggerMs({
        prayer: 'maghrib',
        prayerDate: '2026-12-19',
        windowStartIso: '2026-12-19T13:30:00Z',
        windowEndIso: '2026-12-19T14:20:00Z',
        timezone: 'Asia/Amman',
        minutesBeforeEnd: 15,
        ishaBedtimeEnabled: true,
        ishaBedtime: '22:00',
      })
    ).toEqual({
      triggerMs: Date.parse('2026-12-19T14:05:00Z'),
      usedBedtime: false,
      bedtimeHHMM: null,
    });
  });

  it('triggers foreground Isha bedtime reminders with bedtime copy while counting down to Fajr', () => {
    const scheduleWithIsha: DailyScheduleResponse = {
      ...SAMPLE_SCHEDULE,
      prayers: [
        {
          prayer: 'isha',
          window_start: '2026-12-19T15:10:00Z', // 18:10 Asia/Amman
          window_end: '2026-12-20T02:10:00Z', // 05:10 Asia/Amman
          log: null,
        },
      ],
    };

    // 21:44 local (18:44Z) -> 1 min before trigger -> not due yet
    expect(
      findDueForegroundReminders(
        scheduleWithIsha,
        15,
        Date.parse('2026-12-19T18:44:00Z'),
        new Set(),
        false,
        true,
        '22:00'
      )
    ).toHaveLength(0);

    // 21:45 local (18:45Z) -> due! 12h formatting
    const due12h = findDueForegroundReminders(
      scheduleWithIsha,
      15,
      Date.parse('2026-12-19T18:45:00Z'),
      new Set(),
      false,
      true,
      '22:00'
    );
    expect(due12h).toHaveLength(1);
    expect(due12h[0].title).toBe('Isha before bedtime (10:00 PM)');
    expect(due12h[0].body).toBe(
      'Bedtime is at 10:00 PM (Isha ends at 5:10 AM). Pray and log it before bed.'
    );
    expect(due12h[0].usedBedtime).toBe(true);
    expect(due12h[0].bedtimeHHMM).toBe('22:00');
    // Countdown still runs until Fajr (05:10 - 21:45 = 7h 25m = 445 min)
    expect(due12h[0].remainingMinutes).toBe(445);

    // 24h formatting
    const due24h = findDueForegroundReminders(
      scheduleWithIsha,
      15,
      Date.parse('2026-12-19T18:45:00Z'),
      new Set(),
      true,
      true,
      '22:00'
    );
    expect(due24h).toHaveLength(1);
    expect(due24h[0].title).toBe('Isha before bedtime (22:00)');
    expect(due24h[0].body).toBe(
      'Bedtime is at 22:00 (Isha ends at 05:10). Pray and log it before bed.'
    );

    // Still active after bedtime (e.g. 22:30 local = 19:30Z) until 10s before Fajr
    const afterBedtime = findDueForegroundReminders(
      scheduleWithIsha,
      15,
      Date.parse('2026-12-19T19:30:00Z'),
      new Set(),
      false,
      true,
      '22:00'
    );
    expect(afterBedtime).toHaveLength(1);
    expect(afterBedtime[0].remainingMinutes).toBe(400);

    // Expired when < 10s remain before actual Fajr
    expect(
      findDueForegroundReminders(
        scheduleWithIsha,
        15,
        Date.parse('2026-12-20T02:09:55Z'),
        new Set(),
        false,
        true,
        '22:00'
      )
    ).toHaveLength(0);

    // When bedtime is disabled: does not fire at 21:45, fires at 04:55 (15m before Fajr)
    expect(
      findDueForegroundReminders(
        scheduleWithIsha,
        15,
        Date.parse('2026-12-19T18:45:00Z'),
        new Set(),
        false,
        false,
        '22:00'
      )
    ).toHaveLength(0);

    const disabledAtFajr = findDueForegroundReminders(
      scheduleWithIsha,
      15,
      Date.parse('2026-12-20T01:55:00Z'),
      new Set(),
      false,
      false,
      '22:00'
    );
    expect(disabledAtFajr).toHaveLength(1);
    expect(disabledAtFajr[0].title).toBe('Isha ends in 15 min');
    expect(disabledAtFajr[0].body).toContain('5:10 AM');
    expect(disabledAtFajr[0].usedBedtime).toBe(false);
  });

  it('formats personal and spectator Service Worker bedtime push notifications for 12h and 24h', () => {
    const personal12 = formatPersonalIshaBedtimeCopy({
      bedtimeHHMM: '22:00',
      windowEndIso: '2026-12-20T02:10:00Z',
      timezone: 'Asia/Amman',
      use24Hour: false,
    });
    expect(personal12).toEqual({
      title: 'Isha before bedtime (10:00 PM)',
      body: 'Bedtime is at 10:00 PM (Isha ends at 5:10 AM). Pray and log it before bed.',
    });

    const personal24 = formatPersonalIshaBedtimeCopy({
      bedtimeHHMM: '00:00',
      windowEndIso: '2026-12-20T02:10:00Z',
      timezone: 'Asia/Amman',
      use24Hour: true,
    });
    expect(personal24).toEqual({
      title: 'Isha before bedtime (00:00)',
      body: 'Bedtime is at 00:00 (Isha ends at 05:10). Pray and log it before bed.',
    });

    const spectator12 = formatSpectatorIshaBedtimeBody({
      bedtimeHHMM: '22:00',
      windowEndIso: '2026-12-20T02:10:00Z',
      timezone: 'Asia/Amman',
      use24Hour: false,
      groupName: 'Family',
    });
    expect(spectator12).toBe('Family · Bedtime at 10:00 PM (Isha ends at 5:10 AM).');

    const spectator24NoGroup = formatSpectatorIshaBedtimeBody({
      bedtimeHHMM: '22:30',
      windowEndIso: '2026-12-20T02:10:00Z',
      timezone: 'Asia/Amman',
      use24Hour: true,
    });
    expect(spectator24NoGroup).toBe('Bedtime at 22:30 (Isha ends at 05:10).');
  });

  it('persists cached Isha bedtime settings in localStorage with safe defaults and clears on sign-out', () => {
    const store = new Map<string, string>();
    const mockStorage: Storage = {
      get length() {
        return store.size;
      },
      clear: () => store.clear(),
      getItem: (key: string) => store.get(key) ?? null,
      key: (index: number) => Array.from(store.keys())[index] ?? null,
      removeItem: (key: string) => {
        store.delete(key);
      },
      setItem: (key: string, value: string) => {
        store.set(key, value);
      },
    };
    vi.stubGlobal('localStorage', mockStorage);
    try {
      // Defaults when unset
      expect(getCachedIshaBedtimeEnabled()).toBe(true);
      expect(getCachedIshaBedtime()).toBe('22:00');

      // Round-trip valid values
      setCachedIshaBedtimeEnabled(false);
      setCachedIshaBedtime('23:15');
      expect(getCachedIshaBedtimeEnabled()).toBe(false);
      expect(getCachedIshaBedtime()).toBe('23:15');

      // Invalid bedtime falls back to 22:00
      setCachedIshaBedtime('invalid');
      expect(getCachedIshaBedtime()).toBe('22:00');

      // Re-enable and clearAuthStorage resets to defaults
      setCachedIshaBedtimeEnabled(false);
      setCachedIshaBedtime('21:30');
      clearAuthStorage();
      expect(getCachedIshaBedtimeEnabled()).toBe(true);
      expect(getCachedIshaBedtime()).toBe('22:00');
    } finally {
      vi.unstubAllGlobals();
    }
  });
});

afterEach(() => {
  vi.unstubAllGlobals();
});
