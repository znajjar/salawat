import React from 'react';
import type { ThemeMode } from '../../types/api';
import { SegmentedControl } from './SegmentedControl';
import { SheetModal } from './SheetModal';

const THEME_OPTIONS: readonly { value: ThemeMode; label: string }[] = [
  { value: 'system', label: 'System' },
  { value: 'light', label: 'Light' },
  { value: 'dark', label: 'Dark' },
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

export interface ThemeModalProps {
  open: boolean;
  themeMode: ThemeMode;
  resolvedTheme: 'light' | 'dark';
  onThemeModeChanged: (mode: ThemeMode) => void;
  onClose: () => void;
}

export const ThemeModal: React.FC<ThemeModalProps> = ({
  open,
  themeMode,
  resolvedTheme,
  onThemeModeChanged,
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
      <div style={{ display: 'flex', flexDirection: 'column', gap: 10 }}>
        <span className="field-label">Appearance</span>
        <ThemeModeSelector
          value={themeMode}
          resolvedTheme={resolvedTheme}
          onChange={onThemeModeChanged}
        />
      </div>
    </SheetModal>
  );
};
