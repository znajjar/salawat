import React, { useEffect, useState } from 'react';
import { Moon } from 'lucide-react';
import {
  ISHA_BEDTIME_PRESETS,
  formatBedtimeLabel,
  isValidBedtimeHHMM,
  normalizeBedtimeHHMM,
} from '../../lib/reminders';

export interface IshaBedtimeSectionProps {
  enabled: boolean;
  bedtime: string;
  minutesBeforeEnd: number;
  use24Hour: boolean;
  isSaving: boolean;
  scopeLabel?: string;
  onToggle: (enabled: boolean) => Promise<boolean>;
  onChangeBedtime: (bedtime: string) => Promise<boolean>;
}

export const IshaBedtimeSection: React.FC<IshaBedtimeSectionProps> = ({
  enabled,
  bedtime,
  minutesBeforeEnd,
  use24Hour,
  isSaving,
  scopeLabel,
  onToggle,
  onChangeBedtime,
}) => {
  const normalizedBedtime = normalizeBedtimeHHMM(bedtime);
  const [customTime, setCustomTime] = useState(normalizedBedtime);
  const [inputError, setInputError] = useState<string | null>(null);

  useEffect(() => {
    setCustomTime(normalizedBedtime);
    setInputError(null);
  }, [normalizedBedtime]);

  const trimmedDraft = customTime.trim();
  const isDraftValid = isValidBedtimeHHMM(trimmedDraft);
  const customDirty = isDraftValid && trimmedDraft !== normalizedBedtime;
  const bedtimeLabel = formatBedtimeLabel(normalizedBedtime, use24Hour);

  const handleApplyCustom = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!isDraftValid) {
      setInputError('Please enter a valid bedtime.');
      return;
    }
    setInputError(null);
    await onChangeBedtime(trimmedDraft);
  };

  const scopeSuffix = scopeLabel ? ` for ${scopeLabel}` : '';

  return (
    <div className="isha-bedtime-section">
      <span className="field-label isha-bedtime-label">
        <Moon size={14} aria-hidden="true" />
        Isha Bedtime
      </span>

      <div className="reminder-switch-row">
        <div className="reminder-switch-copy">
          <span className="isha-bedtime-switch-title">Use bedtime for Isha</span>
        </div>
        <button
          type="button"
          role="switch"
          aria-checked={enabled}
          aria-label={`Use bedtime for Isha alerts${scopeSuffix}`}
          className={`ios-switch ios-switch-compact ${enabled ? 'ios-switch-on' : ''}`}
          disabled={isSaving}
          onClick={() => void onToggle(!enabled)}
        >
          <span className="ios-switch-thumb" />
        </button>
      </div>

      {enabled && (
        <>
          <div
            className="chip-row"
            role="group"
            aria-label={`Isha bedtime presets${scopeSuffix}`}
          >
            {ISHA_BEDTIME_PRESETS.map((preset) => {
              const selected = normalizedBedtime === preset;
              return (
                <button
                  key={preset}
                  type="button"
                  className={`chip ss-tabular ${selected ? 'chip-selected' : ''}`}
                  aria-pressed={selected}
                  disabled={isSaving}
                  onClick={() => void onChangeBedtime(preset)}
                >
                  {formatBedtimeLabel(preset, use24Hour)}
                </button>
              );
            })}
          </div>

          <form
            className="isha-bedtime-custom-row"
            onSubmit={(e) => void handleApplyCustom(e)}
          >
            <div className="isha-bedtime-input-wrap">
              <input
                type="time"
                step={60}
                className="input isha-bedtime-time-input ss-tabular"
                aria-label={`Custom Isha bedtime${scopeSuffix}`}
                value={customTime}
                onChange={(e) => {
                  setCustomTime(e.target.value);
                  setInputError(null);
                }}
                disabled={isSaving}
              />
              <span className="reminder-custom-unit">custom bedtime</span>
            </div>
            <button
              type="submit"
              className="btn btn-primary btn-sm"
              disabled={isSaving || !customDirty}
            >
              Save
            </button>
          </form>
        </>
      )}

      {inputError ? (
        <span className="field-hint text-error" role="alert">
          {inputError}
        </span>
      ) : enabled ? (
        <span className="field-hint">
          Isha alerts fire <strong>{minutesBeforeEnd} min</strong> before{' '}
          <strong>{bedtimeLabel}</strong> (countdown still runs until Fajr).
        </span>
      ) : (
        <span className="field-hint">
          Isha alerts follow the standard <strong>{minutesBeforeEnd} min</strong> before Fajr rule.
        </span>
      )}
    </div>
  );
};
