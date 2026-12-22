import React, { useId, useMemo } from 'react';
import {
  computeDayLandscapeFrame,
  extractPrayerAnchors,
  getMinutesOfDayInTimezone,
  LANDSCAPE_DIAMOND_STARS,
  LANDSCAPE_STARS,
  resolveBannerPrayerState,
  WATER_SHIMMER_BARS,
  type DayLandscapeFrame,
} from '../../lib/dayLandscape';
import { PRAYER_NAMES, type PrayerScheduleItemDto } from '../../types/api';
import './DayLandscapeBanner.css';

export interface DayLandscapeIllustrationProps {
  frame: DayLandscapeFrame;
  showScrim?: boolean;
  className?: string;
}

export const DayLandscapeIllustration: React.FC<DayLandscapeIllustrationProps> = ({
  frame,
  showScrim = true,
  className = '',
}) => {
  const uid = useId().replace(/:/g, '');
  const id = (name: string) => `dl-${uid}-${name}`;

  const { palette: p, celestial: c } = frame;

  return (
    <svg
      viewBox="0 0 800 400"
      preserveAspectRatio="xMidYMid slice"
      className={`day-landscape-svg ${className}`.trim()}
      aria-hidden="true"
    >
      <defs>
        <linearGradient id={id('sky')} x1="0" y1="0" x2="0" y2="1">
          <stop offset="0%" stopColor={p.sky[0]} />
          <stop offset="38%" stopColor={p.sky[1]} />
          <stop offset="70%" stopColor={p.sky[2]} />
          <stop offset="100%" stopColor={p.sky[3]} />
        </linearGradient>

        <radialGradient id={id('horizon')} cx="50%" cy="69%" r="58%" fx="50%" fy="72%">
          <stop offset="0%" stopColor={p.horizon[0]} stopOpacity={p.horizonOpacity} />
          <stop offset="52%" stopColor={p.horizon[1]} stopOpacity={p.horizonOpacity * 0.32} />
          <stop offset="100%" stopColor={p.horizon[1]} stopOpacity={0} />
        </radialGradient>

        <radialGradient id={id('sunGlow')} cx="50%" cy="50%" r="50%">
          <stop offset="0%" stopColor={p.sunGlow[0]} stopOpacity={0.72} />
          <stop offset="42%" stopColor={p.sunGlow[1]} stopOpacity={0.28} />
          <stop offset="100%" stopColor={p.sunGlow[1]} stopOpacity={0} />
        </radialGradient>

        <linearGradient id={id('sunOrb')} x1="0.3" y1="0" x2="0.7" y2="1">
          <stop offset="0%" stopColor={p.sunOrb[0]} />
          <stop offset="58%" stopColor={p.sunOrb[1]} />
          <stop offset="100%" stopColor={p.sunOrb[2]} />
        </linearGradient>

        <radialGradient id={id('moonGlow')} cx="50%" cy="50%" r="50%">
          <stop offset="0%" stopColor="#D8F8EC" stopOpacity={0.55} />
          <stop offset="45%" stopColor="#6CD9BC" stopOpacity={0.16} />
          <stop offset="100%" stopColor="#6CD9BC" stopOpacity={0} />
        </radialGradient>

        <mask id={id('crescent')}>
          <rect x="-40" y="-40" width="80" height="80" fill="black" />
          <circle cx="0" cy="0" r="19" fill="white" />
          <circle cx="8" cy="-5" r="16.5" fill="black" />
        </mask>

        <linearGradient id={id('cloud')} x1="0" y1="0" x2="0" y2="1">
          <stop offset="0%" stopColor={p.cloud[0]} stopOpacity={0.88} />
          <stop offset="100%" stopColor={p.cloud[1]} stopOpacity={0.48} />
        </linearGradient>

        <linearGradient id={id('mtnFar')} x1="0" y1="0" x2="0" y2="1">
          <stop offset="0%" stopColor={p.mtnFar[0]} />
          <stop offset="100%" stopColor={p.mtnFar[1]} />
        </linearGradient>

        <linearGradient id={id('mtnMid')} x1="0" y1="0" x2="0" y2="1">
          <stop offset="0%" stopColor={p.mtnMid[0]} />
          <stop offset="100%" stopColor={p.mtnMid[1]} />
        </linearGradient>

        <linearGradient id={id('mist')} x1="0" y1="0" x2="0" y2="1">
          <stop offset="0%" stopColor={p.mist} stopOpacity={p.mistOpacity} />
          <stop offset="100%" stopColor={p.mist} stopOpacity={0} />
        </linearGradient>

        <linearGradient id={id('water')} x1="0" y1="0" x2="0" y2="1">
          <stop offset="0%" stopColor={p.water[0]} />
          <stop offset="100%" stopColor={p.water[1]} />
        </linearGradient>

        <linearGradient id={id('hillLeft')} x1="0.25" y1="0" x2="0.45" y2="1">
          <stop offset="0%" stopColor={p.hillLeft[0]} />
          <stop offset="48%" stopColor={p.hillLeft[1]} />
          <stop offset="100%" stopColor={p.hillLeft[2]} />
        </linearGradient>

        <linearGradient id={id('hillRight')} x1="0.7" y1="0" x2="0.5" y2="1">
          <stop offset="0%" stopColor={p.hillRight[0]} />
          <stop offset="50%" stopColor={p.hillRight[1]} />
          <stop offset="100%" stopColor={p.hillRight[2]} />
        </linearGradient>

        <linearGradient id={id('rimLeft')} x1="0" y1="0" x2="1" y2="0">
          <stop offset="0%" stopColor={p.rim} stopOpacity={0.08} />
          <stop offset="48%" stopColor={p.rim} stopOpacity={p.rimOpacity} />
          <stop offset="100%" stopColor={p.rim} stopOpacity={0.12} />
        </linearGradient>

        <linearGradient id={id('rimRight')} x1="0" y1="0" x2="1" y2="0">
          <stop offset="0%" stopColor={p.rim} stopOpacity={0.1} />
          <stop offset="46%" stopColor={p.rim} stopOpacity={p.rimOpacity * 0.95} />
          <stop offset="100%" stopColor={p.rim} stopOpacity={0.18} />
        </linearGradient>

        <radialGradient id={id('mosqueHalo')} cx="50%" cy="50%" r="50%">
          <stop offset="0%" stopColor="#FFD479" stopOpacity={0.72} />
          <stop offset="55%" stopColor="#F6A244" stopOpacity={0.22} />
          <stop offset="100%" stopColor="#F6A244" stopOpacity={0} />
        </radialGradient>

        <linearGradient id={id('scrim')} x1="0" y1="0" x2="0" y2="1">
          <stop offset="0%" stopColor="#071613" stopOpacity={0.44} />
          <stop offset="48%" stopColor="#071613" stopOpacity={0.12} />
          <stop offset="100%" stopColor="#071613" stopOpacity={0.58} />
        </linearGradient>
      </defs>

      {/* 1. Multi-stop Sky & Atmospheric Horizon Glow */}
      <rect width="800" height="400" fill={`url(#${id('sky')})`} />
      <ellipse
        cx={c.horizonGlowX}
        cy={272}
        rx={480}
        ry={155}
        fill={`url(#${id('horizon')})`}
      />

      {/* 2. Starfield */}
      {p.starsOpacity > 0.01 && (
        <g opacity={p.starsOpacity}>
          {LANDSCAPE_STARS.map((st, idx) => (
            <circle
              key={idx}
              cx={st.x}
              cy={st.y}
              r={st.r}
              fill={st.fill}
              className="dl-star"
              style={{
                animationDelay: `${st.twinkleDelaySec}s`,
                animationDuration: `${st.twinkleDurationSec}s`,
              }}
            />
          ))}
          {LANDSCAPE_DIAMOND_STARS.map((st, idx) => (
            <path
              key={`d-${idx}`}
              d={`M ${st.x} ${st.y - st.size} Q ${st.x} ${st.y} ${st.x + st.size} ${st.y} Q ${st.x} ${st.y} ${st.x} ${st.y + st.size} Q ${st.x} ${st.y} ${st.x - st.size} ${st.y} Q ${st.x} ${st.y} ${st.x} ${st.y - st.size} Z`}
              fill="#E8FFF7"
              className="dl-star"
              style={{
                animationDelay: `${st.twinkleDelaySec}s`,
                animationDuration: '3.6s',
              }}
            />
          ))}
        </g>
      )}

      {/* 3. Crescent Moon */}
      {c.moonOpacity > 0.01 && (
        <g transform={`translate(${c.moonX.toFixed(1)}, ${c.moonY.toFixed(1)})`} opacity={c.moonOpacity}>
          <circle cx="0" cy="0" r="56" fill={`url(#${id('moonGlow')})`} />
          <g transform="rotate(-24)">
            <circle cx="0" cy="0" r="19" fill="#F2FCF7" mask={`url(#${id('crescent')})`} />
          </g>
        </g>
      )}

      {/* 4. Sun (behind distant mountains so it rises & sets behind the ridge) */}
      {c.sunOpacity > 0.01 && (
        <g transform={`translate(${c.sunX.toFixed(1)}, ${c.sunY.toFixed(1)})`} opacity={c.sunOpacity}>
          <circle cx="0" cy="0" r="142" fill={`url(#${id('sunGlow')})`} />
          <circle cx="0" cy="0" r="52" fill={p.sunGlow[0]} opacity={0.24} className="dl-sun-corona" />
          <circle cx="0" cy="0" r="31" fill={`url(#${id('sunOrb')})`} />
        </g>
      )}

      {/* 5. Sculpted Drifting Clouds */}
      <g opacity={p.cloudOpacity}>
        <g className="dl-cloud-back">
          <path
            d="M 85 118 H 235 C 242 118 242 108 232 107 C 224 96 205 94 192 99 C 181 84 152 84 142 99 C 128 96 112 102 108 110 C 96 110 80 112 85 118 Z"
            fill={`url(#${id('cloud')})`}
          />
          <path
            d="M 520 96 H 688 C 697 96 696 86 684 85 C 674 74 654 73 640 79 C 626 65 596 66 584 80 C 570 78 552 83 546 89 C 530 89 514 91 520 96 Z"
            fill={`url(#${id('cloud')})`}
            opacity={0.82}
          />
        </g>
        <g className="dl-cloud-front" opacity={0.78}>
          <path
            d="M 290 162 H 458 C 466 162 465 154 454 153 C 446 144 428 144 416 149 C 405 138 380 139 370 150 C 356 149 338 153 332 157 C 314 157 284 158 290 162 Z"
            fill={`url(#${id('cloud')})`}
          />
          <path
            d="M 620 176 H 752 C 758 176 758 169 748 168 C 740 161 726 161 716 165 C 706 157 686 158 678 166 C 664 166 648 169 642 172 C 629 172 615 173 620 176 Z"
            fill={`url(#${id('cloud')})`}
            opacity={0.78}
          />
        </g>
      </g>

      {/* 6. Gliding Birds (dawn & golden afternoon) */}
      {p.birdsOpacity > 0.01 && (
        <g
          className="dl-birds"
          fill="none"
          stroke={p.mtnMid[0]}
          strokeWidth={1.5}
          strokeLinecap="round"
          opacity={p.birdsOpacity}
        >
          <path d="M 176 145 Q 181 140 186 145 Q 191 140 196 145" />
          <path d="M 205 158 Q 209 154 213 158 Q 217 154 221 158" />
          <path d="M 152 162 Q 155.5 158.5 159 162 Q 162.5 158.5 166 162" />
          <path d="M 232 146 Q 235 143 238 146 Q 241 143 244 146" />
        </g>
      )}

      {/* 7. Far Highland Mountains */}
      <path
        d="M -10 278 C 62 238, 124 218, 198 234 C 268 249, 326 262, 412 260 C 492 258, 534 252, 608 232 C 672 215, 742 222, 810 238 L 810 405 L -10 405 Z"
        fill={`url(#${id('mtnFar')})`}
      />
      <rect x="0" y="218" width="800" height="92" fill={`url(#${id('mist')})`} />

      {/* 8. Midground Rolling Ridges + Minimalist Mosque Sanctuary */}
      <g>
        {p.mosqueGlow > 0.01 && (
          <circle
            cx="626"
            cy="230"
            r="60"
            fill={`url(#${id('mosqueHalo')})`}
            opacity={p.mosqueGlow * 0.85}
            className="dl-mosque-glow"
          />
        )}

        <g fill={p.mtnMid[0]} stroke={p.mtnMid[0]}>
          <path d="M 578 254 L 578 233 L 664 233 L 664 256 Z" stroke="none" />
          <path d="M 587 234 C 587 223, 605 223, 605 234 Z" stroke="none" />
          <path d="M 604 234 C 604 212, 617 203, 624 198 C 631 203, 644 212, 644 234 Z" stroke="none" />
          <line x1="624" y1="199" x2="624" y2="189" strokeWidth={1.3} />
          <path d="M 624 185.5 A 2.6 2.6 0 1 0 626.2 189.4 A 2.1 2.1 0 1 1 624 185.5 Z" stroke="none" />
          <path d="M 650 235 L 651.6 190 L 656.4 190 L 658 235 Z" stroke="none" />
          <rect x="649" y="190" width="10" height="3.2" rx="1" stroke="none" />
          <rect x="651.8" y="182.5" width="4.4" height="7.5" stroke="none" />
          <path d="M 651.2 183 L 654 170.5 L 656.8 183 Z" stroke="none" />
          <line x1="654" y1="171" x2="654" y2="165.5" strokeWidth={1.1} />
        </g>

        <path
          d="M -10 264 C 90 250, 178 272, 274 282 C 365 292, 434 286, 512 260 C 565 243, 622 240, 686 254 C 735 265, 775 268, 810 260 L 810 405 L -10 405 Z"
          fill={`url(#${id('mtnMid')})`}
        />

        {p.mosqueGlow > 0.01 && (
          <g opacity={p.mosqueGlow} className="dl-mosque-glow">
            <path d="M 612 242 V 237 A 2.2 2.2 0 0 1 616.4 237 V 242 Z" fill="#FFE094" />
            <path d="M 621.8 242 V 236 A 2.2 2.2 0 0 1 626.2 236 V 242 Z" fill="#FFF0BD" />
            <path d="M 631.6 242 V 237 A 2.2 2.2 0 0 1 636 237 V 242 Z" fill="#FFE094" />
            <rect x="652.8" y="184.4" width="2.4" height="4.4" rx="1" fill="#FFF0BD" />
          </g>
        )}
      </g>

      {/* 9. Still Valley Water Basin & Celestial Reflection */}
      <g>
        <path d="M 120 291 L 680 291 L 680 368 L 120 368 Z" fill={`url(#${id('water')})`} />
        <g opacity={c.reflectOpacity}>
          {WATER_SHIMMER_BARS.map((bar, idx) => (
            <rect
              key={idx}
              x={c.reflectX - bar.width / 2 + bar.phaseOffset}
              y={bar.y}
              width={bar.width}
              height={bar.height}
              rx={1.2}
              fill={c.reflectColor}
              opacity={bar.opacity}
              className="dl-shimmer-bar"
              style={{ animationDelay: `${(idx * 0.45).toFixed(2)}s` }}
            />
          ))}
        </g>
      </g>

      {/* 10. Foreground Overlapping Sweeping Hills (Salawat App Icon Homage) */}
      <path
        d="M -12 272 C 120 266, 265 296, 442 352 C 510 374, 570 390, 620 408 L -12 408 Z"
        fill={`url(#${id('hillLeft')})`}
      />
      <path
        d="M -12 272 C 120 266, 265 296, 442 352"
        fill="none"
        stroke={`url(#${id('rimLeft')})`}
        strokeWidth={2}
        strokeLinecap="round"
      />

      <path
        d="M 812 276 C 665 278, 520 314, 336 368 C 262 389, 200 400, 145 408 L 812 408 Z"
        fill={`url(#${id('hillRight')})`}
      />
      <path
        d="M 812 276 C 665 278, 520 314, 336 368"
        fill="none"
        stroke={`url(#${id('rimRight')})`}
        strokeWidth={2}
        strokeLinecap="round"
      />

      {/* Framing Cypresses */}
      <g fill={p.trees}>
        <path d="M 46 280 C 42 268, 43 248, 47 236 C 51 248, 52 268, 48 280 Z" />
        <path d="M 65 282 C 62 272, 63 257, 66 248 C 69 257, 70 272, 67 282 Z" />
        <path d="M 86 286 C 83.5 279, 84 268, 86.5 261 C 89 268, 89.5 279, 87 286 Z" />
        <path d="M 736 286 C 733 274, 734 256, 737.5 245 C 741 256, 742 274, 739 286 Z" />
        <path d="M 756 283 C 753.5 274, 754 262, 757 254 C 760 262, 760.5 274, 758 283 Z" />
      </g>

      {/* Soft Legibility Scrim */}
      {showScrim && <rect width="800" height="400" fill={`url(#${id('scrim')})`} />}
    </svg>
  );
};

export interface DayLandscapeBannerProps {
  nowMs: number;
  timezone: string;
  prayers?: readonly PrayerScheduleItemDto[] | null;
  completedCount: number;
  locationSubtitle?: string;
  use24Hour?: boolean;
  isToday?: boolean;
  selectedDate?: string | null;
}

export const DayLandscapeBanner: React.FC<DayLandscapeBannerProps> = ({
  nowMs,
  timezone,
  prayers,
  completedCount,
  locationSubtitle,
  use24Hour = true,
  isToday = true,
  selectedDate = null,
}) => {
  const anchors = useMemo(() => extractPrayerAnchors(prayers, timezone), [prayers, timezone]);
  const minutesOfDay = useMemo(() => getMinutesOfDayInTimezone(nowMs, timezone), [nowMs, timezone]);
  const frame = useMemo(
    () => computeDayLandscapeFrame(minutesOfDay, anchors),
    [minutesOfDay, anchors]
  );
  const prayerState = useMemo(
    () =>
      resolveBannerPrayerState({
        prayers,
        nowMs,
        timezone,
        use24Hour,
        isToday,
        selectedDate,
      }),
    [prayers, nowMs, timezone, use24Hour, isToday, selectedDate]
  );

  const desktopKicker =
    prayerState.kind === 'active'
      ? 'Current Prayer'
      : prayerState.kind === 'upcoming'
        ? 'Next Prayer'
        : 'Schedule';

  const progressPercent =
    prayerState.kind === 'active'
      ? Math.round(prayerState.progress * 100)
      : Math.round(
          (prayerState.segmentProgresses.reduce((sum, seg) => sum + seg, 0) /
            prayerState.segmentProgresses.length) *
            100
        );
  const progressAriaLabel =
    prayerState.kind === 'active'
      ? `${prayerState.title} prayer window progress`
      : prayerState.kind === 'upcoming'
        ? `Daily schedule progress, ${prayerState.title}`
        : `${prayerState.title} progress`;

  return (
    <section
      className="day-landscape-card"
      aria-label={
        prayerState.periodText
          ? `${prayerState.title}, ${prayerState.periodText}`
          : prayerState.title
      }
    >
      <div className="day-landscape-art">
        <DayLandscapeIllustration frame={frame} showScrim />
      </div>

      <div className="day-landscape-content">
        <div className="day-landscape-top">
          {/* Mobile (<1024px): Daily Progress Hero */}
          <div className="day-landscape-mobile-only">
            <div className="day-landscape-kicker">
              {isToday ? "Today's Prayers" : 'Daily Prayers'}
            </div>
            <div className="day-landscape-headline">{completedCount} / 5</div>
          </div>

          {/* Desktop/iPad Landscape (>=1024px): Current Prayer Hero (Progress Ring lives in rail) */}
          <div className="day-landscape-desktop-only day-landscape-desktop-hero">
            <div className="day-landscape-kicker">{desktopKicker}</div>
            <div className="day-landscape-headline truncate">{prayerState.title}</div>
          </div>
        </div>

        <div className="day-landscape-bottom">
          <div className="day-landscape-meta-row">
            {/* Mobile (<1024px): Prominent Current Prayer Name */}
            <div className="day-landscape-prayer-heading">
              <span
                className="day-landscape-pill-dot day-landscape-prayer-dot"
                style={{ backgroundColor: frame.palette.accentDot }}
                aria-hidden="true"
              />
              <span className="day-landscape-prayer-name truncate">{prayerState.title}</span>
            </div>

            {/* Desktop/iPad Landscape (>=1024px): Location & Method Meta */}
            <span className="day-landscape-location-chip truncate">
              <span
                className="day-landscape-pill-dot"
                style={{ backgroundColor: frame.palette.accentDot }}
                aria-hidden="true"
              />
              <span className="truncate">{locationSubtitle || timezone}</span>
            </span>

            {/* Bottom-right (Mobile & Desktop): Countdown pill stacked directly above time range */}
            {(prayerState.countdownText || prayerState.periodText) && (
              <div className="day-landscape-right-meta">
                {prayerState.countdownText && (
                  <div className="day-landscape-pill">
                    <span
                      className="day-landscape-pill-dot"
                      style={{ backgroundColor: frame.palette.accentDot }}
                      aria-hidden="true"
                    />
                    <span>{prayerState.countdownText}</span>
                  </div>
                )}
                {prayerState.periodText && (
                  <span className="day-landscape-period font-mono">
                    {prayerState.periodText}
                  </span>
                )}
              </div>
            )}
          </div>

          <div
            className="day-landscape-segments"
            role="progressbar"
            aria-label={progressAriaLabel}
            aria-valuemin={0}
            aria-valuemax={100}
            aria-valuenow={progressPercent}
          >
            {prayerState.segmentProgresses.map((fraction, idx) => (
              <div
                key={PRAYER_NAMES[idx]}
                className={`day-landscape-seg-track${
                  prayerState.activeSegmentIndex === idx ? ' active' : ''
                }`}
              >
                <div
                  className="day-landscape-seg-fill"
                  style={{ width: `${(fraction * 100).toFixed(2)}%` }}
                />
              </div>
            ))}
          </div>
        </div>
      </div>
    </section>
  );
};
