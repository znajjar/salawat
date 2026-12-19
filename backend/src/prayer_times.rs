use chrono::{DateTime, NaiveDate, Utc};
use salah::prelude::*;

use crate::error::AppError;
use crate::models::{CalculationMethodDto, MadhabDto, PrayerName};

#[derive(Debug, Clone)]
pub struct ComputedPrayerWindow {
    pub prayer: PrayerName,
    pub window_start: DateTime<Utc>,
    pub window_end: DateTime<Utc>,
}

pub fn compute_day_windows(
    latitude: f64,
    longitude: f64,
    _timezone: chrono_tz::Tz,
    method: CalculationMethodDto,
    madhab: MadhabDto,
    date: NaiveDate,
) -> Result<Vec<ComputedPrayerWindow>, AppError> {
    let next_date = date
        .succ_opt()
        .ok_or_else(|| AppError::BadRequest("Date out of range".to_string()))?;

    let coords = Coordinates::new(latitude, longitude);
    let params = Configuration::with(method.to_salah_method(), madhab.to_salah_madhab());

    let today_times = PrayerSchedule::new()
        .on(date)
        .for_location(coords)
        .with_configuration(params)
        .calculate()
        .map_err(|e| AppError::Internal(format!("Prayer time calculation failed: {e}")))?;

    let tomorrow_times = PrayerSchedule::new()
        .on(next_date)
        .for_location(coords)
        .with_configuration(params)
        .calculate()
        .map_err(|e| AppError::Internal(format!("Prayer time calculation failed: {e}")))?;

    let fajr = today_times.time(Prayer::Fajr);
    let sunrise = today_times.time(Prayer::Sunrise);
    let dhuhr = today_times.time(Prayer::Dhuhr);
    let asr = today_times.time(Prayer::Asr);
    let maghrib = today_times.time(Prayer::Maghrib);
    let isha = today_times.time(Prayer::Isha);
    let next_fajr = tomorrow_times.time(Prayer::Fajr);

    Ok(vec![
        ComputedPrayerWindow {
            prayer: PrayerName::Fajr,
            window_start: fajr,
            window_end: sunrise,
        },
        ComputedPrayerWindow {
            prayer: PrayerName::Dhuhr,
            window_start: dhuhr,
            window_end: asr,
        },
        ComputedPrayerWindow {
            prayer: PrayerName::Asr,
            window_start: asr,
            window_end: maghrib,
        },
        ComputedPrayerWindow {
            prayer: PrayerName::Maghrib,
            window_start: maghrib,
            window_end: isha,
        },
        ComputedPrayerWindow {
            prayer: PrayerName::Isha,
            window_start: isha,
            window_end: next_fajr,
        },
    ])
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn makkah_windows_are_strictly_ordered() {
        let tz: chrono_tz::Tz = "Asia/Riyadh".parse().unwrap();
        let date = NaiveDate::from_ymd_opt(2026, 11, 24).unwrap();
        let windows = compute_day_windows(
            21.4225,
            39.8262,
            tz,
            CalculationMethodDto::UmmAlQura,
            MadhabDto::Shafi,
            date,
        )
        .unwrap();

        assert_eq!(windows.len(), 5);
        for w in &windows {
            assert!(
                w.window_end > w.window_start,
                "{:?} end must be after start",
                w.prayer
            );
        }
        assert!(windows[0].window_end < windows[1].window_start); // Sunrise < Dhuhr
        assert_eq!(windows[1].window_end, windows[2].window_start); // Asr
        assert_eq!(windows[2].window_end, windows[3].window_start); // Maghrib
        assert_eq!(windows[3].window_end, windows[4].window_start); // Isha
    }

    #[test]
    fn new_york_windows_are_strictly_ordered() {
        let tz: chrono_tz::Tz = "America/New_York".parse().unwrap();
        let date = NaiveDate::from_ymd_opt(2026, 6, 21).unwrap();
        let windows = compute_day_windows(
            40.7128,
            -74.0059,
            tz,
            CalculationMethodDto::NorthAmerica,
            MadhabDto::Hanafi,
            date,
        )
        .unwrap();

        assert_eq!(windows.len(), 5);
        for w in &windows {
            assert!(w.window_end > w.window_start);
        }
        assert!(windows[0].window_end < windows[1].window_start);
    }

    #[test]
    fn warsaw_and_amman_produce_distinct_ordered_windows() {
        let date = NaiveDate::from_ymd_opt(2026, 12, 19).unwrap();
        let warsaw_tz: chrono_tz::Tz = "Europe/Warsaw".parse().unwrap();
        let amman_tz: chrono_tz::Tz = "Asia/Amman".parse().unwrap();

        let warsaw = compute_day_windows(
            52.2297,
            21.0122,
            warsaw_tz,
            CalculationMethodDto::MuslimWorldLeague,
            MadhabDto::Shafi,
            date,
        )
        .unwrap();
        let amman = compute_day_windows(
            31.9539,
            35.9106,
            amman_tz,
            CalculationMethodDto::MuslimWorldLeague,
            MadhabDto::Shafi,
            date,
        )
        .unwrap();

        assert_eq!(warsaw.len(), 5);
        assert_eq!(amman.len(), 5);
        for w in warsaw.iter().chain(amman.iter()) {
            assert!(w.window_end > w.window_start);
        }
        // Warsaw is further west/north so Fajr UTC start differs from Amman's Fajr UTC start
        assert_ne!(warsaw[0].window_start, amman[0].window_start);
    }
}
