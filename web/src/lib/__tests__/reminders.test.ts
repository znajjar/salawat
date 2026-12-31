import { describe, expect, it } from 'vitest';
import {
  DEFAULT_REMINDER_MINUTES,
  MAX_REMINDER_MINUTES,
  MIN_REMINDER_MINUTES,
  NOTIFICATION_ACTION_EARLIER_TIME,
  NOTIFICATION_ACTION_PRAYED_NOW,
  arrayBufferToBase64Url,
  buildReminderActionUrl,
  buildReminderNotificationTag,
  buildSpectatorAlertUrl,
  clampReminderMinutes,
  computeReminderTriggerMs,
  dismissLoggedPrayerReminderNotifications,
  dismissPrayerReminderNotification,
  findDueForegroundReminders,
  formatSpectatorAlertTitle,
  formatSpectatorParticipantNames,
  getNotificationCapabilities,
  parseReminderNotificationQuery,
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
