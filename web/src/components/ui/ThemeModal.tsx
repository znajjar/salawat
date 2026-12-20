import React from 'react';
import type { ResolvedTimeFormat, ThemeMode, TimeFormatMode } from '../../types/api';
import { SegmentedControl } from './SegmentedControl';
import { SheetModal } from './SheetModal';

const THEME_OPTIONS: readonly { value: ThemeMode; label: string }[] = [
  { value: 'system', label: 'System' },
  { value: 'light', label: 'Light' },
  { value: 'dark', label: 'Dark' },
];

const TIME_FORMAT_OPTIONS: readonly { value: TimeFormatMode; label: string }[] = [
  { value: 'system', label: 'System' },
  { value: '12h', label: '12-hour' },
  { value: '24h', label: '24-hour' },
];

export interface ThemeModeSelectorProps {
  value: ThemeMode;
  resolvedTheme: 'light' | 'dark';
  onChange: (mode: ThemeMode) => void;
}

export const ThemeModeSelector: React.FC<ThemeModeSelectorProps> = ({
  value,
  resolvedTheme,
  onChange,
}) => {
  const helperText =
    value === 'system'
      ? `Matches your device theme (currently ${resolvedTheme === 'dark' ? 'Dark' : 'Light'}).`
      : value === 'light'
        ? 'Always use light theme'
        : 'Always use dark theme';

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
      <SegmentedControl
        options={THEME_OPTIONS}
        value={value}
        onChange={onChange}
        ariaLabel="Appearance theme"
      />
      <span className="field-hint">{helperText}</span>
    </div>
  );
};

export interface TimeFormatSelectorProps {
  value: TimeFormatMode;
  resolvedTimeFormat: ResolvedTimeFormat;
  onChange: (mode: TimeFormatMode) => void;
}

export const TimeFormatSelector: React.FC<TimeFormatSelectorProps> = ({
  value,
  resolvedTimeFormat,
  onChange,
}) => {
  const helperText =
    value === 'system'
      ? `Matches your device setting (currently ${resolvedTimeFormat === '24h' ? '24-hour' : '12-hour'}).`
      : value === '12h'
        ? 'Always use 12-hour time (e.g. 5:30 PM)'
        : 'Always use 24-hour time (e.g. 17:30)';

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
      <SegmentedControl
        options={TIME_FORMAT_OPTIONS}
        value={value}
        onChange={onChange}
        ariaLabel="Time format"
      />
      <span className="field-hint">{helperText}</span>
    </div>
  );
};

export interface ThemeModalProps {
  open: boolean;
  themeMode: ThemeMode;
  resolvedTheme: 'light' | 'dark';
  onThemeModeChanged: (mode: ThemeMode) => void;
  timeFormatMode?: TimeFormatMode;
  resolvedTimeFormat?: ResolvedTimeFormat;
  onTimeFormatModeChanged?: (mode: TimeFormatMode) => void;
  onClose: () => void;
}

export const ThemeModal: React.FC<ThemeModalProps> = ({
  open,
  themeMode,
  resolvedTheme,
  onThemeModeChanged,
  timeFormatMode,
  resolvedTimeFormat,
  onTimeFormatModeChanged,
  onClose,
}) => {
  return (
    <SheetModal
      open={open}
      onClose={onClose}
      title="App Settings"
      footer={
        <button type="button" className="btn btn-primary" onClick={onClose}>
          Done
        </button>
      }
    >
      <div style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
        <div style={{ display: 'flex', flexDirection: 'column', gap: 10 }}>
          <span className="field-label">Appearance</span>
          <ThemeModeSelector
            value={themeMode}
            resolvedTheme={resolvedTheme}
            onChange={onThemeModeChanged}
          />
        </div>
        {timeFormatMode && resolvedTimeFormat && onTimeFormatModeChanged && (
          <div
            style={{
              display: 'flex',
              flexDirection: 'column',
              gap: 10,
              paddingTop: 12,
              borderTop: '1px solid var(--color-outline-variant)',
            }}
          >
            <span className="field-label">Time Format</span>
            <TimeFormatSelector
              value={timeFormatMode}
              resolvedTimeFormat={resolvedTimeFormat}
              onChange={onTimeFormatModeChanged}
            />
          </div>
        )}
      </div>
    </SheetModal>
  );
};
