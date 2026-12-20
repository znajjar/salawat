import React, { useMemo, useState } from 'react';
import {
  Check,
  ChevronDown,
  Globe,
  LocateFixed,
  MapPin,
  Search,
  X,
} from 'lucide-react';
import {
  CALCULATION_METHODS,
  MADHABS,
  WORLD_CITIES,
  filterWorldCities,
  findMatchingCity,
  findNearestCity,
  formatCoords,
  formatZoneSummary,
  formatZoneUtcOffset,
  getCalculationMethodMeta,
  getCityDisplayName,
  getDeviceTimezone,
  getIanaTimezones,
  suggestedMethodForCountry,
  type WorldCity,
} from '../../lib/worldCities';
import type { CalculationMethod, Madhab } from '../../types/api';
import { SheetModal } from './SheetModal';

export interface LocationEditorValue {
  latText: string;
  lonText: string;
  timezone: string;
  method: CalculationMethod;
  madhab: Madhab;
}

export interface LocationEditorProps {
  latText: string;
  lonText: string;
  timezone: string;
  method: CalculationMethod;
  madhab: Madhab;
  onLatChange: (value: string) => void;
  onLonChange: (value: string) => void;
  onTimezoneChange: (value: string) => void;
  onMethodChange: (value: CalculationMethod) => void;
  onMadhabChange: (value: Madhab) => void;
  showGeolocation?: boolean;
}

export function parseCoordinateInput(raw: string): number | null {
  const cleaned = raw.trim().replace(',', '.');
  if (!cleaned) return null;
  const n = Number(cleaned);
  return Number.isFinite(n) ? n : null;
}

export const LocationEditor: React.FC<LocationEditorProps> = ({
  latText,
  lonText,
  timezone,
  method,
  madhab,
  onLatChange,
  onLonChange,
  onTimezoneChange,
  onMethodChange,
  onMadhabChange,
  showGeolocation = true,
}) => {
  const parsedLat = parseCoordinateInput(latText);
  const parsedLon = parseCoordinateInput(lonText);

  const matchedCity = useMemo(() => {
    if (parsedLat !== null && parsedLon !== null) {
      return findMatchingCity(parsedLat, parsedLon, timezone);
    }
    return null;
  }, [parsedLat, parsedLon, timezone]);

  const [citySheetOpen, setCitySheetOpen] = useState(false);
  const [tzSheetOpen, setTzSheetOpen] = useState(false);
  const [manualOverride, setManualOverride] = useState<boolean | null>(null);
  const [geoLoading, setGeoLoading] = useState(false);
  const [geoError, setGeoError] = useState<string | null>(null);

  const showCustomCoords = manualOverride ?? matchedCity === null;
  const methodMeta = useMemo(() => getCalculationMethodMeta(method), [method]);
  const supportsGeolocation =
    showGeolocation && typeof navigator !== 'undefined' && 'geolocation' in navigator;

  const handleSelectCity = (city: WorldCity) => {
    onLatChange(city.latitude.toFixed(4));
    onLonChange(city.longitude.toFixed(4));
    onTimezoneChange(city.timezone);
    onMethodChange(suggestedMethodForCountry(city.country));
    setManualOverride(false);
    setGeoError(null);
    setCitySheetOpen(false);
  };

  const handleUseMyLocation = () => {
    if (!supportsGeolocation || geoLoading) return;
    setGeoLoading(true);
    setGeoError(null);

    navigator.geolocation.getCurrentPosition(
      (pos) => {
        const lat = pos.coords.latitude;
        const lon = pos.coords.longitude;
        const nearest = findNearestCity(lat, lon, 0.5);
        const deviceTz = getDeviceTimezone();

        onLatChange(lat.toFixed(4));
        onLonChange(lon.toFixed(4));
        onTimezoneChange(nearest ? nearest.timezone : deviceTz);
        if (nearest) {
          onMethodChange(suggestedMethodForCountry(nearest.country));
        }
        setManualOverride(!nearest);
        setGeoLoading(false);
      },
      (err) => {
        setGeoLoading(false);
        if (err.code === err.PERMISSION_DENIED) {
          setGeoError('Location permission denied. Pick a city from the offline directory instead.');
        } else {
          setGeoError('Could not determine location. Pick a city from the list below.');
        }
      },
      { enableHighAccuracy: false, timeout: 10000, maximumAge: 300000 }
    );
  };

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
      {/* City Selector */}
      <div className="field">
        <div
          style={{
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'space-between',
            gap: 8,
          }}
        >
          <span className="field-label">City</span>
          {supportsGeolocation && (
            <button
              type="button"
              className="btn btn-ghost btn-sm"
              onClick={handleUseMyLocation}
              disabled={geoLoading}
              style={{ minHeight: 32, padding: '0 8px', fontSize: 13 }}
            >
              <LocateFixed size={15} />
              {geoLoading ? 'Locating…' : 'Use My Location'}
            </button>
          )}
        </div>

        <button
          type="button"
          onClick={() => setCitySheetOpen(true)}
          style={{
            width: '100%',
            minHeight: 54,
            padding: '10px 14px',
            borderRadius: 'var(--radius-md)',
            border: '1px solid var(--color-outline)',
            background: 'var(--color-surface)',
            color: 'var(--color-on-surface)',
            display: 'flex',
            alignItems: 'center',
            gap: 10,
            textAlign: 'left',
          }}
        >
          <MapPin size={20} style={{ color: 'var(--color-primary)', flexShrink: 0 }} />
          <div style={{ flex: 1, minWidth: 0 }}>
            <div className="truncate" style={{ fontWeight: 600, fontSize: 15 }}>
              {matchedCity ? getCityDisplayName(matchedCity) : 'Custom Coordinates'}
            </div>
            <div
              className="font-mono truncate"
              style={{ fontSize: 12.5, color: 'var(--color-on-surface-variant)' }}
            >
              {parsedLat !== null && parsedLon !== null
                ? formatCoords(parsedLat, parsedLon)
                : 'Tap to pick a city or enter coordinates'}
            </div>
          </div>
          <ChevronDown size={18} style={{ color: 'var(--color-on-surface-variant)', flexShrink: 0 }} />
        </button>

        {geoError && (
          <span className="field-hint text-error" role="alert">
            {geoError}
          </span>
        )}
      </div>

      {/* Custom Coordinates */}
      {showCustomCoords ? (
        <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 10 }}>
          <label className="field">
            <span className="field-label">Latitude</span>
            <input
              type="text"
              inputMode="decimal"
              className="input font-mono"
              value={latText}
              onChange={(e) => onLatChange(e.target.value)}
              placeholder="31.9500"
            />
          </label>
          <label className="field">
            <span className="field-label">Longitude</span>
            <input
              type="text"
              inputMode="decimal"
              className="input font-mono"
              value={lonText}
              onChange={(e) => onLonChange(e.target.value)}
              placeholder="35.9450"
            />
          </label>
        </div>
      ) : (
        <div style={{ marginTop: -4 }}>
          <button
            type="button"
            className="btn btn-ghost btn-sm"
            onClick={() => setManualOverride(true)}
            style={{ padding: '0 6px', minHeight: 34 }}
          >
            Edit coordinates manually
          </button>
        </div>
      )}

      {/* Timezone Picker (never a free-form text input) */}
      <div className="field">
        <span className="field-label">Timezone (IANA)</span>
        <button
          type="button"
          onClick={() => setTzSheetOpen(true)}
          style={{
            width: '100%',
            minHeight: 46,
            padding: '10px 14px',
            borderRadius: 'var(--radius-md)',
            border: '1px solid var(--color-outline)',
            background: 'var(--color-surface)',
            color: 'var(--color-on-surface)',
            display: 'flex',
            alignItems: 'center',
            gap: 10,
            textAlign: 'left',
          }}
        >
          <Globe size={18} style={{ color: 'var(--color-on-surface-variant)', flexShrink: 0 }} />
          <span className="font-mono truncate" style={{ flex: 1, fontSize: 14 }}>
            {formatZoneSummary(timezone)}
          </span>
          <ChevronDown size={18} style={{ color: 'var(--color-on-surface-variant)', flexShrink: 0 }} />
        </button>
      </div>

      {/* Calculation Method */}
      <label className="field">
        <span className="field-label">Calculation Method</span>
        <select
          className="select"
          value={method}
          onChange={(e) => onMethodChange(e.target.value as CalculationMethod)}
        >
          {CALCULATION_METHODS.map((opt) => (
            <option key={opt.apiKey} value={opt.apiKey}>
              {opt.label}
            </option>
          ))}
        </select>
        {methodMeta.summary && <span className="field-hint">{methodMeta.summary}</span>}
      </label>

      {/* Asr Madhab */}
      <div className="field">
        <span className="field-label">Asr Madhab</span>
        <div className="chip-row">
          {MADHABS.map((m) => (
            <button
              key={m.apiKey}
              type="button"
              className={`chip ${madhab === m.apiKey ? 'chip-selected' : ''}`}
              aria-pressed={madhab === m.apiKey}
              onClick={() => onMadhabChange(m.apiKey)}
            >
              {madhab === m.apiKey && <Check size={14} />}
              {m.label}
            </button>
          ))}
        </div>
      </div>

      <CityPickerSheet
        open={citySheetOpen}
        selectedCityId={matchedCity?.id ?? null}
        onClose={() => setCitySheetOpen(false)}
        onSelectCity={handleSelectCity}
        onCustomCoordinates={() => {
          setManualOverride(true);
          setCitySheetOpen(false);
        }}
      />

      <TimezonePickerSheet
        open={tzSheetOpen}
        currentZoneId={timezone}
        onClose={() => setTzSheetOpen(false)}
        onSelectZone={(zone) => {
          onTimezoneChange(zone);
          setTzSheetOpen(false);
        }}
      />
    </div>
  );
};

interface CityPickerSheetProps {
  open: boolean;
  selectedCityId: string | null;
  onClose: () => void;
  onSelectCity: (city: WorldCity) => void;
  onCustomCoordinates: () => void;
}

const CityPickerSheet: React.FC<CityPickerSheetProps> = ({
  open,
  selectedCityId,
  onClose,
  onSelectCity,
  onCustomCoordinates,
}) => {
  const [query, setQuery] = useState('');
  const filtered = useMemo(() => filterWorldCities(query), [query]);

  return (
    <SheetModal
      open={open}
      onClose={onClose}
      title="Select City"
      subtitle={`${WORLD_CITIES.length} offline cities worldwide · auto-fills coordinates, timezone & method`}
      footer={
        <button
          type="button"
          className="btn btn-tonal btn-full btn-pill"
          onClick={onCustomCoordinates}
        >
          <MapPin size={17} />
          Custom Coordinates…
        </button>
      }
    >
      <div style={{ display: 'flex', flexDirection: 'column', gap: 10 }}>
        <SearchInput
          value={query}
          onChange={setQuery}
          placeholder="Search city, country, or timezone…"
        />

        <div
          style={{
            display: 'flex',
            flexDirection: 'column',
            gap: 4,
            maxHeight: 360,
            overflowY: 'auto',
          }}
        >
          {filtered.length === 0 ? (
            <p className="field-hint" style={{ textAlign: 'center', padding: '20px 0' }}>
              No matching cities. Use Custom Coordinates below.
            </p>
          ) : (
            filtered.map((city) => {
              const selected = city.id === selectedCityId;
              return (
                <button
                  key={city.id}
                  type="button"
                  onClick={() => onSelectCity(city)}
                  style={{
                    width: '100%',
                    minHeight: 52,
                    padding: '8px 14px',
                    borderRadius: 'var(--radius-md)',
                    border: 'none',
                    background: selected ? 'var(--color-primary-container)' : 'transparent',
                    color: selected
                      ? 'var(--color-on-primary-container)'
                      : 'var(--color-on-surface)',
                    display: 'flex',
                    alignItems: 'center',
                    gap: 10,
                    textAlign: 'left',
                  }}
                >
                  <div style={{ flex: 1, minWidth: 0 }}>
                    <div
                      className="truncate"
                      style={{ fontWeight: selected ? 700 : 500, fontSize: 15 }}
                    >
                      {getCityDisplayName(city)}
                    </div>
                    <div
                      className="font-mono truncate"
                      style={{
                        fontSize: 12,
                        opacity: selected ? 0.85 : 1,
                        color: selected ? 'inherit' : 'var(--color-on-surface-variant)',
                      }}
                    >
                      {formatCoords(city.latitude, city.longitude)} ·{' '}
                      {formatZoneUtcOffset(city.timezone)}
                    </div>
                  </div>
                  {selected && (
                    <Check size={18} style={{ color: 'var(--color-primary)', flexShrink: 0 }} />
                  )}
                </button>
              );
            })
          )}
        </div>
      </div>
    </SheetModal>
  );
};

export interface TimezonePickerFieldProps {
  label?: string;
  hint?: string;
  timezone: string;
  onTimezoneChange: (zone: string) => void;
}

export const TimezonePickerField: React.FC<TimezonePickerFieldProps> = ({
  label = 'Timezone (IANA)',
  hint,
  timezone,
  onTimezoneChange,
}) => {
  const [tzSheetOpen, setTzSheetOpen] = useState(false);

  return (
    <div className="field">
      <span className="field-label">{label}</span>
      <button
        type="button"
        onClick={() => setTzSheetOpen(true)}
        style={{
          width: '100%',
          minHeight: 46,
          padding: '10px 14px',
          borderRadius: 'var(--radius-md)',
          border: '1px solid var(--color-outline)',
          background: 'var(--color-surface)',
          color: 'var(--color-on-surface)',
          display: 'flex',
          alignItems: 'center',
          gap: 10,
          textAlign: 'left',
        }}
      >
        <Globe size={18} style={{ color: 'var(--color-on-surface-variant)', flexShrink: 0 }} />
        <span className="font-mono truncate" style={{ flex: 1, fontSize: 14 }}>
          {formatZoneSummary(timezone)}
        </span>
        <ChevronDown size={18} style={{ color: 'var(--color-on-surface-variant)', flexShrink: 0 }} />
      </button>
      {hint && <span className="field-hint">{hint}</span>}

      <TimezonePickerSheet
        open={tzSheetOpen}
        currentZoneId={timezone}
        onClose={() => setTzSheetOpen(false)}
        onSelectZone={(zone) => {
          onTimezoneChange(zone);
          setTzSheetOpen(false);
        }}
      />
    </div>
  );
};

interface TimezonePickerSheetProps {
  open: boolean;
  currentZoneId: string;
  onClose: () => void;
  onSelectZone: (zone: string) => void;
}

const TimezonePickerSheet: React.FC<TimezonePickerSheetProps> = ({
  open,
  currentZoneId,
  onClose,
  onSelectZone,
}) => {
  const deviceZone = useMemo(() => getDeviceTimezone(), []);
  const allZones = useMemo(() => getIanaTimezones(), []);
  const [query, setQuery] = useState('');

  const filtered = useMemo(() => {
    const q = query.trim().toLowerCase();
    if (!q) return allZones;
    return allZones.filter((z) => z.toLowerCase().includes(q));
  }, [allZones, query]);

  return (
    <SheetModal
      open={open}
      onClose={onClose}
      title="Select Timezone"
      subtitle={`Device timezone: ${deviceZone}`}
    >
      <div style={{ display: 'flex', flexDirection: 'column', gap: 10 }}>
        <SearchInput
          value={query}
          onChange={setQuery}
          placeholder="Search timezone (e.g. Amman, Warsaw, Europe)…"
        />

        <div
          style={{
            display: 'flex',
            flexDirection: 'column',
            gap: 4,
            maxHeight: 380,
            overflowY: 'auto',
          }}
        >
          {filtered.map((zoneId) => {
            const selected = zoneId === currentZoneId;
            return (
              <button
                key={zoneId}
                type="button"
                onClick={() => onSelectZone(zoneId)}
                style={{
                  width: '100%',
                  minHeight: 46,
                  padding: '8px 14px',
                  borderRadius: 'var(--radius-sm)',
                  border: 'none',
                  background: selected ? 'var(--color-primary-container)' : 'transparent',
                  color: selected
                    ? 'var(--color-on-primary-container)'
                    : 'var(--color-on-surface)',
                  display: 'flex',
                  alignItems: 'center',
                  gap: 8,
                  textAlign: 'left',
                }}
              >
                <span
                  className="font-mono truncate"
                  style={{
                    flex: 1,
                    fontSize: 13.5,
                    fontWeight: selected ? 700 : 400,
                  }}
                >
                  {formatZoneSummary(zoneId)}
                </span>
                {selected && (
                  <Check size={17} style={{ color: 'var(--color-primary)', flexShrink: 0 }} />
                )}
              </button>
            );
          })}
        </div>
      </div>
    </SheetModal>
  );
};

interface SearchInputProps {
  value: string;
  onChange: (value: string) => void;
  placeholder: string;
}

const SearchInput: React.FC<SearchInputProps> = ({ value, onChange, placeholder }) => (
  <div style={{ position: 'relative', display: 'flex', alignItems: 'center' }}>
    <Search
      size={18}
      style={{
        position: 'absolute',
        left: 14,
        color: 'var(--color-on-surface-variant)',
        pointerEvents: 'none',
      }}
    />
    <input
      type="search"
      className="input"
      value={value}
      onChange={(e) => onChange(e.target.value)}
      placeholder={placeholder}
      style={{
        paddingLeft: 40,
        paddingRight: value ? 42 : 14,
        borderRadius: 'var(--radius-pill)',
      }}
    />
    {value && (
      <button
        type="button"
        className="icon-btn"
        onClick={() => onChange('')}
        aria-label="Clear search"
        style={{ position: 'absolute', right: 2 }}
      >
        <X size={16} />
      </button>
    )}
  </div>
);
