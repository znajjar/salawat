use std::f64::consts::PI;

use chrono::{DateTime, NaiveDate, TimeZone, Utc};
use salah::prelude::*;

use crate::error::AppError;
use crate::models::{CalculationMethodDto, MadhabDto, PrayerName};

const STD_SUNSET_ALT_DEG: f64 = -0.8333;
const MS_PER_MIN: i64 = 60_000;
const MS_PER_MIN_F64: f64 = 60_000.0;
const MS_PER_HOUR: f64 = 3_600_000.0;
const MS_PER_DAY: f64 = 86_400_000.0;
const UNIX_EPOCH_JD: f64 = 2_440_587.5;

// Jordan Ministry of Awqaf official parameters (ported from Falak's PrayerTimesEngine):
// Fajr 18°, Maghrib 2.12°, Isha 18°, round up Dhuhr/Asr/Isha to next whole minute.
const JORDAN_AWQAF_FAJR_DEG: f64 = 18.0;
const JORDAN_AWQAF_MAGHRIB_DEG: f64 = 2.12;
const JORDAN_AWQAF_ISHA_DEG: f64 = 18.0;

#[derive(Debug, Clone)]
pub struct ComputedPrayerWindow {
    pub prayer: PrayerName,
    pub window_start: DateTime<Utc>,
    pub window_end: DateTime<Utc>,
}

pub fn compute_day_windows(
    latitude: f64,
    longitude: f64,
    timezone: chrono_tz::Tz,
    method: CalculationMethodDto,
    madhab: MadhabDto,
    date: NaiveDate,
) -> Result<Vec<ComputedPrayerWindow>, AppError> {
    let next_date = date
        .succ_opt()
        .ok_or_else(|| AppError::BadRequest("Date out of range".to_string()))?;

    let (fajr, sunrise, dhuhr, asr, maghrib, isha, next_fajr) =
        if let Some(salah_method) = method.to_salah_method() {
            let coords = Coordinates::new(latitude, longitude);
            let params = Configuration::with(salah_method, madhab.to_salah_madhab());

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

            (
                today_times.time(Prayer::Fajr),
                today_times.time(Prayer::Sunrise),
                today_times.time(Prayer::Dhuhr),
                today_times.time(Prayer::Asr),
                today_times.time(Prayer::Maghrib),
                today_times.time(Prayer::Isha),
                tomorrow_times.time(Prayer::Fajr),
            )
        } else {
            let shadow_factor = match madhab {
                MadhabDto::Shafi => 1.0,
                MadhabDto::Hanafi => 2.0,
            };
            let today = compute_jordan_awqaf_day(latitude, longitude, timezone, shadow_factor, date)?;
            let tomorrow =
                compute_jordan_awqaf_day(latitude, longitude, timezone, shadow_factor, next_date)?;
            (
                today.fajr,
                today.sunrise,
                today.dhuhr,
                today.asr,
                today.maghrib,
                today.isha,
                tomorrow.fajr,
            )
        };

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

struct MeeusPrayerDay {
    fajr: DateTime<Utc>,
    sunrise: DateTime<Utc>,
    dhuhr: DateTime<Utc>,
    asr: DateTime<Utc>,
    maghrib: DateTime<Utc>,
    isha: DateTime<Utc>,
}

/// Port of Falak's Jean Meeus / NOAA solar ephemeris prayer-time calculation
/// for Jordan Ministry of Awqaf (Fajr 18°, Maghrib 2.12°, Isha 18°,
/// Dhuhr/Asr/Isha rounded up to the next minute, continuous high-latitude guards).
fn compute_jordan_awqaf_day(
    latitude_deg: f64,
    longitude_deg: f64,
    timezone: chrono_tz::Tz,
    asr_shadow_factor: f64,
    date: NaiveDate,
) -> Result<MeeusPrayerDay, AppError> {
    let lat_deg = latitude_deg.clamp(-85.0, 85.0);
    let lat_rad = lat_deg.to_radians();

    let utc_midnight = date
        .and_hms_opt(0, 0, 0)
        .ok_or_else(|| AppError::Internal("Invalid date midnight".to_string()))?
        .and_utc();
    let utc_midnight_ms = utc_midnight.timestamp_millis() as f64;

    let naive_noon = date
        .and_hms_opt(12, 0, 0)
        .ok_or_else(|| AppError::Internal("Invalid date noon".to_string()))?;
    let civil_noon_ms = timezone
        .from_local_datetime(&naive_noon)
        .earliest()
        .or_else(|| timezone.from_local_datetime(&naive_noon).latest())
        .map(|dt| dt.with_timezone(&Utc).timestamp_millis() as f64)
        .unwrap_or(utc_midnight_ms + 12.0 * MS_PER_HOUR);
    let civil_noon_utc_h = (civil_noon_ms - utc_midnight_ms) / MS_PER_HOUR;

    let utc_noon_at = |utc_hour_approx: f64| -> (f64, f64) {
        let jd = (utc_midnight_ms + utc_hour_approx * MS_PER_HOUR) / MS_PER_DAY + UNIX_EPOCH_JD;
        let (decl, eqt) = sun_position_meeus(jd);
        let mut noon_utc = 12.0 - longitude_deg / 15.0 - eqt;
        noon_utc += ((civil_noon_utc_h - noon_utc) / 24.0).round() * 24.0;
        (noon_utc, decl)
    };

    // Exact Dhuhr (2-step fixed-point evaluation for sub-second precision)
    let (dhuhr0, _) = utc_noon_at(civil_noon_utc_h);
    let (dhuhr_utc, _) = utc_noon_at(dhuhr0);

    // Astronomical Sunrise & Sunset (-0.8333°) for night-length & high-latitude guards
    let (sr_noon, sr_decl) = utc_noon_at(dhuhr_utc - 6.0);
    let sr_ha_raw = raw_cos_hour_angle(lat_rad, sr_decl, STD_SUNSET_ALT_DEG);
    let sr_ha = if sr_ha_raw < -1.0 {
        11.5
    } else if sr_ha_raw > 1.0 {
        0.5
    } else {
        sr_ha_raw.acos().to_degrees() / 15.0
    };
    let sunrise_utc = sr_noon - sr_ha;

    let (ss_noon, ss_decl) = utc_noon_at(dhuhr_utc + 6.0);
    let ss_ha_raw = raw_cos_hour_angle(lat_rad, ss_decl, STD_SUNSET_ALT_DEG);
    let ss_ha = if ss_ha_raw < -1.0 {
        11.5
    } else if ss_ha_raw > 1.0 {
        0.5
    } else {
        ss_ha_raw.acos().to_degrees() / 15.0
    };
    let sunset_utc = ss_noon + ss_ha;

    let night_hours = (24.0 - (sunset_utc - sunrise_utc)).clamp(1.0, 23.0);

    // Maghrib (Jordan Awqaf uses 2.12° depression angle)
    let mag_alt_deg = -JORDAN_AWQAF_MAGHRIB_DEG;
    let (m_noon, m_decl) = utc_noon_at(sunset_utc + 0.1);
    let m_cos = raw_cos_hour_angle(lat_rad, m_decl, mag_alt_deg);
    let max_mag_portion = night_hours * (JORDAN_AWQAF_MAGHRIB_DEG / 60.0);
    let maghrib_utc = if (-1.0..=1.0).contains(&m_cos) && ss_ha_raw <= 1.0 {
        let astro_mag = m_noon + m_cos.acos().to_degrees() / 15.0;
        if astro_mag - sunset_utc > max_mag_portion && latitude_deg.abs() > 45.0 {
            sunset_utc + max_mag_portion
        } else {
            astro_mag
        }
    } else {
        sunset_utc + max_mag_portion.min(0.25)
    };

    // Fajr (18° depression with continuous high-latitude protection)
    let (f_noon, f_decl) = utc_noon_at(sunrise_utc - 1.5);
    let f_cos = raw_cos_hour_angle(lat_rad, f_decl, -JORDAN_AWQAF_FAJR_DEG);
    let max_fajr_portion = night_hours * (JORDAN_AWQAF_FAJR_DEG / 60.0);
    let fajr_utc = if (-1.0..=1.0).contains(&f_cos) {
        let astro_fajr = f_noon - f_cos.acos().to_degrees() / 15.0;
        let diff = sunrise_utc - astro_fajr;
        if diff > max_fajr_portion && latitude_deg.abs() > 45.0 {
            sunrise_utc - max_fajr_portion
        } else {
            astro_fajr
        }
    } else {
        sunrise_utc - max_fajr_portion
    }
    .min(sunrise_utc - 0.05);

    // Asr (shadow factor = 1.0 Shafi / 2.0 Hanafi, with polar-night guard)
    let (a_noon, a_decl) = utc_noon_at(dhuhr_utc + 3.0);
    let zenith_rad = (lat_rad - a_decl).abs();
    let asr_utc = if zenith_rad < PI * 0.495 && ss_ha_raw <= 1.0 {
        let asr_alt_deg = (1.0 / (asr_shadow_factor + zenith_rad.tan())).atan().to_degrees();
        let a_cos = raw_cos_hour_angle(lat_rad, a_decl, asr_alt_deg);
        if (-1.0..=1.0).contains(&a_cos) {
            (a_noon + a_cos.acos().to_degrees() / 15.0).clamp(dhuhr_utc + 0.05, maghrib_utc - 0.05)
        } else {
            dhuhr_utc + 0.5 * (maghrib_utc - dhuhr_utc)
        }
    } else {
        dhuhr_utc + 0.5 * (maghrib_utc - dhuhr_utc)
    };

    // Isha (18° depression with continuous high-latitude protection)
    let (i_noon, i_decl) = utc_noon_at(maghrib_utc + 1.5);
    let i_cos = raw_cos_hour_angle(lat_rad, i_decl, -JORDAN_AWQAF_ISHA_DEG);
    let max_isha_portion = night_hours * (JORDAN_AWQAF_ISHA_DEG / 60.0);
    let isha_utc = if (-1.0..=1.0).contains(&i_cos) {
        let astro_isha = i_noon + i_cos.acos().to_degrees() / 15.0;
        let diff = astro_isha - sunset_utc;
        if diff > max_isha_portion && latitude_deg.abs() > 45.0 {
            sunset_utc + max_isha_portion
        } else {
            astro_isha
        }
    } else {
        sunset_utc + max_isha_portion
    }
    .max(maghrib_utc + 0.05);

    // Jordan Awqaf rounds Dhuhr (1), Asr (2), Isha (4) UP to the next minute;
    // Fajr (0), Maghrib (3), Sunrise round to nearest minute.
    let utc_hours = [fajr_utc, dhuhr_utc, asr_utc, maghrib_utc, isha_utc];
    let mut instants_ms = [0i64; 5];
    for (idx, &hour) in utc_hours.iter().enumerate() {
        let raw_ms = utc_midnight_ms + hour * MS_PER_HOUR;
        let exact_minutes = raw_ms / MS_PER_MIN_F64;
        let round_up = idx == 1 || idx == 2 || idx == 4;
        let rounded_min = if round_up {
            exact_minutes.ceil() as i64
        } else {
            (exact_minutes + 0.5).floor() as i64
        };
        instants_ms[idx] = rounded_min * MS_PER_MIN;
    }

    let sunrise_raw_ms = utc_midnight_ms + sunrise_utc * MS_PER_HOUR;
    let sunrise_min = (sunrise_raw_ms / MS_PER_MIN_F64 + 0.5).floor() as i64;
    let sunrise_ms = (sunrise_min * MS_PER_MIN).max(instants_ms[0] + MS_PER_MIN);

    let to_dt = |ms: i64| -> Result<DateTime<Utc>, AppError> {
        Utc.timestamp_millis_opt(ms)
            .single()
            .ok_or_else(|| AppError::Internal("Computed prayer timestamp out of range".to_string()))
    };

    Ok(MeeusPrayerDay {
        fajr: to_dt(instants_ms[0])?,
        sunrise: to_dt(sunrise_ms)?,
        dhuhr: to_dt(instants_ms[1])?,
        asr: to_dt(instants_ms[2])?,
        maghrib: to_dt(instants_ms[3])?,
        isha: to_dt(instants_ms[4])?,
    })
}

/// High-precision solar declination (rad) and equation of time (hours)
/// from Jean Meeus, "Astronomical Algorithms" / NOAA Solar Calculations.
fn sun_position_meeus(jd: f64) -> (f64, f64) {
    let t = (jd - 2_451_545.0) / 36_525.0;
    let l0_deg = ((280.46646 + t * (36_000.76983 + 0.0003032 * t)) % 360.0 + 360.0) % 360.0;
    let m_deg = ((357.52911 + t * (35_999.05029 - 0.0001537 * t)) % 360.0 + 360.0) % 360.0;
    let ecc = 0.016708634 - t * (0.000042037 + 0.0000001267 * t);
    let m_rad = m_deg.to_radians();
    let c_deg = m_rad.sin() * (1.914602 - t * (0.004817 + 0.000014 * t))
        + (2.0 * m_rad).sin() * (0.019993 - 0.000101 * t)
        + (3.0 * m_rad).sin() * 0.000289;
    let true_long_deg = l0_deg + c_deg;
    let omega_rad = (125.04 - 1934.136 * t).to_radians();
    let app_long_rad = (true_long_deg - 0.00569 - 0.00478 * omega_rad.sin()).to_radians();
    let eps0_deg =
        23.0 + (26.0 + (21.448 - t * (46.815 + t * (0.00059 - t * 0.001813))) / 60.0) / 60.0;
    let eps_rad = (eps0_deg + 0.00256 * omega_rad.cos()).to_radians();

    let decl = (eps_rad.sin() * app_long_rad.sin()).asin();
    let tan_half_eps = (eps_rad * 0.5).tan();
    let y = tan_half_eps * tan_half_eps;
    let l0_rad = l0_deg.to_radians();
    let eqt_rad = y * (2.0 * l0_rad).sin()
        - 2.0 * ecc * m_rad.sin()
        + 4.0 * ecc * y * m_rad.sin() * (2.0 * l0_rad).cos()
        - 0.5 * y * y * (4.0 * l0_rad).sin()
        - 1.25 * ecc * ecc * (2.0 * m_rad).sin();
    let eqt_hours = eqt_rad.to_degrees() / 15.0;
    (decl, eqt_hours)
}

fn raw_cos_hour_angle(lat_rad: f64, decl: f64, alt_deg: f64) -> f64 {
    let alt_rad = alt_deg.to_radians();
    let denom = lat_rad.cos() * decl.cos();
    if denom.abs() < 1e-9 {
        return 2.0;
    }
    (alt_rad.sin() - lat_rad.sin() * decl.sin()) / denom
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
    fn jordan_awqaf_amman_matches_expected_behavior() {
        let date = NaiveDate::from_ymd_opt(2026, 12, 19).unwrap();
        let amman_tz: chrono_tz::Tz = "Asia/Amman".parse().unwrap();

        let jordan = compute_day_windows(
            31.9500,
            35.9450,
            amman_tz,
            CalculationMethodDto::JordanAwqaf,
            MadhabDto::Shafi,
            date,
        )
        .unwrap();

        let mwl = compute_day_windows(
            31.9500,
            35.9450,
            amman_tz,
            CalculationMethodDto::MuslimWorldLeague,
            MadhabDto::Shafi,
            date,
        )
        .unwrap();

        assert_eq!(jordan.len(), 5);
        for w in &jordan {
            assert!(w.window_end > w.window_start);
            assert_eq!(w.window_start.timestamp() % 60, 0);
        }
        assert!(jordan[0].window_end < jordan[1].window_start);
        assert_eq!(jordan[1].window_end, jordan[2].window_start);
        assert_eq!(jordan[2].window_end, jordan[3].window_start);
        assert_eq!(jordan[3].window_end, jordan[4].window_start);
        // Jordan Awqaf Maghrib uses 2.12° depression vs standard 0.8333° sunset -> strictly later
        assert!(jordan[3].window_start > mwl[3].window_start);
        // Jordan Awqaf Isha uses 18° vs MWL 17° -> strictly later
        assert!(jordan[4].window_start > mwl[4].window_start);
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
            31.9500,
            35.9450,
            amman_tz,
            CalculationMethodDto::JordanAwqaf,
            MadhabDto::Shafi,
            date,
        )
        .unwrap();

        assert_eq!(warsaw.len(), 5);
        assert_eq!(amman.len(), 5);
        for w in warsaw.iter().chain(amman.iter()) {
            assert!(w.window_end > w.window_start);
        }
        assert_ne!(warsaw[0].window_start, amman[0].window_start);
    }
}
