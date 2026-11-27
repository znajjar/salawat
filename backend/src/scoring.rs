use chrono::{DateTime, Utc};

use crate::models::{DecayCurve, PrayerScoringRule};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ScoreOutcome {
    pub points: i32,
    pub is_late: bool,
}

pub fn calculate_points(
    rule: &PrayerScoringRule,
    late_points: i32,
    window_start: DateTime<Utc>,
    window_end: DateTime<Utc>,
    prayed_at: DateTime<Utc>,
) -> Result<ScoreOutcome, String> {
    if prayed_at < window_start {
        return Err("Prayer cannot be logged before its start time".to_string());
    }
    if window_end <= window_start {
        return Err("Invalid prayer window".to_string());
    }

    if prayed_at > window_end {
        return Ok(ScoreOutcome {
            points: late_points,
            is_late: true,
        });
    }

    let elapsed_secs = (prayed_at - window_start).num_seconds().max(0) as f64;
    let window_secs = (window_end - window_start).num_seconds() as f64;
    let grace_secs = (rule.grace_minutes as f64) * 60.0;

    let points = match &rule.curve {
        DecayCurve::Flat => rule.max_points,
        DecayCurve::Stepped { steps } => {
            let elapsed_minutes = elapsed_secs / 60.0;
            let mut sorted: Vec<_> = steps.iter().collect();
            sorted.sort_by_key(|s| s.within_minutes);
            sorted
                .into_iter()
                .find(|s| elapsed_minutes <= s.within_minutes as f64)
                .map(|s| s.points)
                .unwrap_or(rule.min_points)
        }
        DecayCurve::Linear | DecayCurve::Power { .. } => {
            if elapsed_secs <= grace_secs || grace_secs >= window_secs {
                rule.max_points
            } else {
                let effective_window = (window_secs - grace_secs).max(1.0);
                let progress = ((elapsed_secs - grace_secs) / effective_window).clamp(0.0, 1.0);
                let curved = match &rule.curve {
                    DecayCurve::Power { exponent } => progress.powf(*exponent),
                    _ => progress,
                };
                let span = (rule.max_points - rule.min_points) as f64;
                let raw = rule.max_points as f64 - (span * curved);
                raw.round()
                    .clamp(rule.min_points as f64, rule.max_points as f64) as i32
            }
        }
    };

    Ok(ScoreOutcome {
        points,
        is_late: false,
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::models::ScoreStep;
    use chrono::Duration;

    fn base_time() -> DateTime<Utc> {
        DateTime::parse_from_rfc3339("2026-11-24T05:00:00Z")
            .unwrap()
            .with_timezone(&Utc)
    }

    #[test]
    fn rejects_before_window_start() {
        let start = base_time();
        let end = start + Duration::minutes(90);
        let rule = PrayerScoringRule {
            max_points: 100,
            min_points: 20,
            grace_minutes: 15,
            curve: DecayCurve::Linear,
        };
        let err = calculate_points(&rule, 0, start, end, start - Duration::minutes(1)).unwrap_err();
        assert!(err.contains("before its start time"));
    }

    #[test]
    fn gives_max_points_within_grace_and_min_at_end() {
        let start = base_time();
        let end = start + Duration::minutes(75);
        let rule = PrayerScoringRule {
            max_points: 100,
            min_points: 20,
            grace_minutes: 15,
            curve: DecayCurve::Linear,
        };

        let at_start = calculate_points(&rule, 0, start, end, start).unwrap();
        assert_eq!(at_start, ScoreOutcome { points: 100, is_late: false });

        let in_grace = calculate_points(&rule, 0, start, end, start + Duration::minutes(15)).unwrap();
        assert_eq!(in_grace, ScoreOutcome { points: 100, is_late: false });

        // Remaining window after 15m grace is 60m; +30m into decay => +45m total => 50% => 60 pts
        let mid = calculate_points(&rule, 0, start, end, start + Duration::minutes(45)).unwrap();
        assert_eq!(mid, ScoreOutcome { points: 60, is_late: false });

        let at_end = calculate_points(&rule, 0, start, end, end).unwrap();
        assert_eq!(at_end, ScoreOutcome { points: 20, is_late: false });
    }

    #[test]
    fn power_curve_shapes_decay() {
        let start = base_time();
        let end = start + Duration::minutes(60);

        let fast_drop = PrayerScoringRule {
            max_points: 100,
            min_points: 0,
            grace_minutes: 0,
            curve: DecayCurve::Power { exponent: 0.5 },
        };
        let slow_drop = PrayerScoringRule {
            max_points: 100,
            min_points: 0,
            grace_minutes: 0,
            curve: DecayCurve::Power { exponent: 2.0 },
        };

        let mid = start + Duration::minutes(30);
        let fast = calculate_points(&fast_drop, 0, start, end, mid).unwrap();
        let slow = calculate_points(&slow_drop, 0, start, end, mid).unwrap();
        // progress = 0.5: sqrt(0.5)=0.707 => ~29 pts; 0.5^2=0.25 => 75 pts
        assert_eq!(fast.points, 29);
        assert_eq!(slow.points, 75);
    }

    #[test]
    fn stepped_curve_selects_tier_or_fallback() {
        let start = base_time();
        let end = start + Duration::minutes(90);
        let rule = PrayerScoringRule {
            max_points: 100,
            min_points: 10,
            grace_minutes: 0,
            curve: DecayCurve::Stepped {
                steps: vec![
                    ScoreStep { within_minutes: 45, points: 60 },
                    ScoreStep { within_minutes: 15, points: 100 },
                ],
            },
        };

        assert_eq!(calculate_points(&rule, 5, start, end, start + Duration::minutes(10)).unwrap().points, 100);
        assert_eq!(calculate_points(&rule, 5, start, end, start + Duration::minutes(30)).unwrap().points, 60);
        assert_eq!(calculate_points(&rule, 5, start, end, start + Duration::minutes(60)).unwrap().points, 10);
    }

    #[test]
    fn flat_and_late_scoring() {
        let start = base_time();
        let end = start + Duration::minutes(60);
        let rule = PrayerScoringRule {
            max_points: 120,
            min_points: 40,
            grace_minutes: 10,
            curve: DecayCurve::Flat,
        };

        let on_time = calculate_points(&rule, 15, start, end, start + Duration::minutes(59)).unwrap();
        assert_eq!(on_time, ScoreOutcome { points: 120, is_late: false });

        let late = calculate_points(&rule, 15, start, end, end + Duration::seconds(1)).unwrap();
        assert_eq!(late, ScoreOutcome { points: 15, is_late: true });
    }
}
