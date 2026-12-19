import React, { useCallback, useEffect, useMemo, useState } from 'react';
import {
  ArrowLeftRight,
  Check,
  Dices,
  RefreshCw,
  RotateCcw,
  Sparkles,
  Trash2,
  WifiOff,
  X,
} from 'lucide-react';
import { SegmentedControl, type SegmentedOption } from '../components/ui';
import {
  DICEBEAR_BACKGROUND_MODES,
  DICEBEAR_BACKGROUND_SWATCHES,
  DICEBEAR_BASE_URL,
  DICEBEAR_STYLES,
  DICEBEAR_STYLE_CATEGORIES,
  buildDiceBearUrl,
  defaultDiceBearConfig,
  fetchDiceBearStyleTraits,
  formatDiceBearLabel,
  parseDiceBearUrl,
  randomDiceBearSeed,
  randomDiceBearStyleId,
  type DiceBearBackgroundMode,
  type DiceBearConfig,
  type DiceBearStyle,
  type DiceBearTraitOption,
} from '../lib/dicebear';
import { useApp } from '../state/AppContext';
import './AvatarStudioScreen.css';

type CreatorTab = 'style' | 'traits' | 'backdrop' | 'adjust';

const CREATOR_TABS: readonly SegmentedOption<CreatorTab>[] = [
  { value: 'style', label: 'Style' },
  { value: 'traits', label: 'Traits' },
  { value: 'backdrop', label: 'Backdrop' },
  { value: 'adjust', label: 'Adjust' },
];

const OPAQUE_BACKDROP_SWATCHES = DICEBEAR_BACKGROUND_SWATCHES.filter(
  (s) => s.hex !== 'transparent'
);

// Session-scoped caches for preview & style tile images
const loadedPreviewUrls = new Set<string>();
const loadedTileUrls = new Set<string>();

// Concurrency-limited paced loader for StyleTile SVGs to avoid DiceBear burst 429s
const MAX_CONCURRENT_TILES = 4;
const TILE_PACE_MS = 40;

type TileListener = (ok: boolean) => void;
const tileListeners = new Map<string, Set<TileListener>>();
const tileQueue: string[] = [];
const activeTiles = new Set<string>();

function styleTileSvgUrl(styleId: string, seed: string): string {
  const cleanStyle = styleId.trim().toLowerCase().replace(/[^a-z0-9-]/g, '') || 'adventurer';
  const cleanSeed = seed.trim() || 'Salawat';
  return `${DICEBEAR_BASE_URL}/${cleanStyle}/svg?seed=${encodeURIComponent(cleanSeed)}`;
}

function drainTileQueue(): void {
  while (activeTiles.size < MAX_CONCURRENT_TILES && tileQueue.length > 0) {
    const nextUrl = tileQueue.shift()!;
    const listeners = tileListeners.get(nextUrl);
    if (!listeners || listeners.size === 0) {
      tileListeners.delete(nextUrl);
      continue;
    }

    activeTiles.add(nextUrl);
    const img = new Image();
    img.decoding = 'async';

    const finish = (ok: boolean) => {
      if (ok) {
        loadedTileUrls.add(nextUrl);
      }
      const current = tileListeners.get(nextUrl);
      tileListeners.delete(nextUrl);
      current?.forEach((cb) => cb(ok));

      window.setTimeout(() => {
        activeTiles.delete(nextUrl);
        drainTileQueue();
      }, TILE_PACE_MS);
    };

    img.onload = () => finish(true);
    img.onerror = () => finish(false);
    img.src = nextUrl;
  }
}

function enqueueTileLoad(url: string, onDone: TileListener): () => void {
  if (loadedTileUrls.has(url)) {
    onDone(true);
    return () => {};
  }

  let listeners = tileListeners.get(url);
  if (!listeners) {
    listeners = new Set<TileListener>();
    tileListeners.set(url, listeners);
    if (!activeTiles.has(url)) {
      tileQueue.push(url);
    }
  }
  listeners.add(onDone);
  drainTileQueue();

  return () => {
    const set = tileListeners.get(url);
    if (!set) return;
    set.delete(onDone);
    if (set.size === 0 && !activeTiles.has(url)) {
      tileListeners.delete(url);
      const idx = tileQueue.indexOf(url);
      if (idx >= 0) tileQueue.splice(idx, 1);
    }
  };
}

function isLightHexColor(hex: string): boolean {
  const clean = hex.trim().replace(/^#/, '');
  if (clean.length !== 6) return true;
  const r = Number.parseInt(clean.slice(0, 2), 16) / 255;
  const g = Number.parseInt(clean.slice(2, 4), 16) / 255;
  const b = Number.parseInt(clean.slice(4, 6), 16) / 255;
  if (Number.isNaN(r) || Number.isNaN(g) || Number.isNaN(b)) return true;
  return 0.2126 * r + 0.7152 * g + 0.0722 * b > 0.55;
}

export const AvatarStudioScreen: React.FC = () => {
  const { currentUser, closeAvatarStudio, saveAvatar, savingAvatar, showToast } = useApp();

  const fallbackSeed = currentUser?.display_name?.trim() || 'Salawat';

  const initialConfig = useMemo<DiceBearConfig>(() => {
    return parseDiceBearUrl(currentUser?.avatar_url) ?? defaultDiceBearConfig(fallbackSeed);
  }, [currentUser?.avatar_url, fallbackSeed]);

  const [config, setConfig] = useState<DiceBearConfig>(initialConfig);
  const [selectedTab, setSelectedTab] = useState<CreatorTab>('style');
  const [selectedCategory, setSelectedCategory] = useState<string>('All');

  // Escape key closes modal when not actively saving
  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape' && !savingAvatar) {
        e.preventDefault();
        closeAvatarStudio();
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [closeAvatarStudio, savingAvatar]);

  // Debounced live preview URL (180ms)
  const targetPreviewUrl = useMemo(() => buildDiceBearUrl(config, 256), [config]);
  const [debouncedPreviewUrl, setDebouncedPreviewUrl] = useState<string>(targetPreviewUrl);
  const [debouncedThumbSeed, setDebouncedThumbSeed] = useState<string>(
    config.seed.trim() || fallbackSeed
  );

  useEffect(() => {
    const timer = window.setTimeout(() => {
      setDebouncedPreviewUrl(targetPreviewUrl);
    }, 180);
    return () => window.clearTimeout(timer);
  }, [targetPreviewUrl]);

  useEffect(() => {
    const nextSeed = config.seed.trim() || fallbackSeed;
    const timer = window.setTimeout(() => {
      setDebouncedThumbSeed(nextSeed);
    }, 320);
    return () => window.clearTimeout(timer);
  }, [config.seed, fallbackSeed]);

  // Zero-flicker image preloader: keep previous loaded image visible while next loads
  const [displayedUrl, setDisplayedUrl] = useState<string | null>(() =>
    loadedPreviewUrls.has(targetPreviewUrl) ? targetPreviewUrl : null
  );
  const [loadingPreview, setLoadingPreview] = useState<boolean>(
    () => !loadedPreviewUrls.has(targetPreviewUrl)
  );
  const [previewFailed, setPreviewFailed] = useState<boolean>(false);
  const [previewRetryTick, setPreviewRetryTick] = useState<number>(0);

  useEffect(() => {
    if (loadedPreviewUrls.has(debouncedPreviewUrl)) {
      setDisplayedUrl(debouncedPreviewUrl);
      setLoadingPreview(false);
      setPreviewFailed(false);
      return;
    }

    let cancelled = false;
    setLoadingPreview(true);
    setPreviewFailed(false);

    const img = new Image();
    img.decoding = 'async';
    img.onload = () => {
      if (cancelled) return;
      loadedPreviewUrls.add(debouncedPreviewUrl);
      setDisplayedUrl(debouncedPreviewUrl);
      setLoadingPreview(false);
      setPreviewFailed(false);
    };
    img.onerror = () => {
      if (cancelled) return;
      setLoadingPreview(false);
      setPreviewFailed(true);
    };
    img.src = debouncedPreviewUrl;

    return () => {
      cancelled = true;
    };
  }, [debouncedPreviewUrl, previewRetryTick]);

  // Dynamically fetch style-specific traits from DiceBear schema.json
  const [styleTraits, setStyleTraits] = useState<DiceBearTraitOption[]>([]);
  const [loadingTraits, setLoadingTraits] = useState<boolean>(false);
  const [traitsRetryTick, setTraitsRetryTick] = useState<number>(0);

  useEffect(() => {
    let cancelled = false;
    setLoadingTraits(true);

    fetchDiceBearStyleTraits(config.style)
      .then((traits) => {
        if (cancelled) return;
        setStyleTraits(traits);
        setLoadingTraits(false);
      })
      .catch(() => {
        if (cancelled) return;
        setStyleTraits([]);
        setLoadingTraits(false);
      });

    return () => {
      cancelled = true;
    };
  }, [config.style, traitsRetryTick]);

  const activeStyleLabel = useMemo(() => {
    return (
      DICEBEAR_STYLES.find((s) => s.id === config.style)?.label ??
      formatDiceBearLabel(config.style)
    );
  }, [config.style]);

  const handleSave = useCallback(async () => {
    if (savingAvatar) return;
    const finalUrl = buildDiceBearUrl(config, 256);
    await saveAvatar(finalUrl);
  }, [config, saveAvatar, savingAvatar]);

  const handleClearAvatar = useCallback(async () => {
    if (savingAvatar) return;
    const ok = await saveAvatar('');
    if (ok) {
      showToast('Reverted to initials avatar');
    }
  }, [saveAvatar, savingAvatar, showToast]);

  const handleRandomize = useCallback(() => {
    setConfig((prev) => ({
      ...prev,
      seed: randomDiceBearSeed(),
      styleOptions: {},
    }));
  }, []);

  const handleSurprise = useCallback(() => {
    setConfig((prev) => ({
      ...prev,
      style: randomDiceBearStyleId(),
      seed: randomDiceBearSeed(),
      styleOptions: {},
    }));
  }, []);

  const handleReset = useCallback(() => {
    setConfig((prev) => ({
      ...defaultDiceBearConfig(fallbackSeed),
      style: prev.style,
    }));
  }, [fallbackSeed]);

  const handleSelectStyle = useCallback((styleId: string) => {
    setConfig((prev) => {
      if (prev.style === styleId) return prev;
      return {
        ...prev,
        style: styleId,
        styleOptions: {},
      };
    });
  }, []);

  return (
    <div
      className="avatar-studio"
      role="dialog"
      aria-modal="true"
      aria-label="Avatar Studio"
    >
      {/* Top Bar */}
      <header className="avatar-studio-topbar">
        <div className="avatar-studio-topbar-left">
          <button
            type="button"
            className="icon-btn"
            onClick={closeAvatarStudio}
            disabled={savingAvatar}
            aria-label="Close Avatar Studio"
          >
            <X size={22} />
          </button>
          <div className="avatar-studio-title-wrap">
            <h1 className="avatar-studio-title truncate">Avatar Studio</h1>
            <p className="avatar-studio-subtitle truncate">
              DiceBear • {activeStyleLabel}
            </p>
          </div>
        </div>

        <button
          type="button"
          className="btn btn-primary btn-pill avatar-studio-save-btn"
          onClick={() => void handleSave()}
          disabled={savingAvatar}
        >
          {savingAvatar ? (
            <>
              <span
                className="spinner spinner-sm"
                style={{
                  borderColor: 'rgba(255,255,255,0.35)',
                  borderTopColor: 'var(--color-on-primary)',
                }}
              />
              Saving
            </>
          ) : (
            <>
              <Check size={18} />
              Save
            </>
          )}
        </button>
      </header>

      {/* Main Responsive Body (Stacked on iPhone, Split-Pane on iPad/Desktop) */}
      <div className="avatar-studio-body">
        {/* Live Preview Stage */}
        <section className="avatar-studio-preview-col" aria-label="Avatar live preview">
          <div className="avatar-studio-preview-card">
            <div className="avatar-studio-orb-wrap">
              <div className="avatar-studio-orb">
                {displayedUrl ? (
                  <img src={displayedUrl} alt="Avatar preview" />
                ) : (
                  <div className="avatar-studio-orb-placeholder">
                    {loadingPreview ? (
                      <span className="spinner" aria-label="Loading preview" />
                    ) : previewFailed ? (
                      <>
                        <WifiOff size={20} />
                        <span>Offline</span>
                      </>
                    ) : (
                      <span>Preview</span>
                    )}
                  </div>
                )}
              </div>

              {loadingPreview && displayedUrl && (
                <div
                  className="avatar-studio-orb-badge"
                  aria-label="Updating preview"
                >
                  <span className="spinner spinner-sm" />
                </div>
              )}

              {!loadingPreview && previewFailed && (
                <button
                  type="button"
                  className="avatar-studio-orb-badge avatar-studio-orb-badge-error"
                  onClick={() => setPreviewRetryTick((n) => n + 1)}
                  title="Preview failed to load — tap to retry"
                  aria-label="Retry loading avatar preview"
                >
                  <RefreshCw size={14} />
                </button>
              )}
            </div>

            <div className="avatar-studio-seed-pill" title={`Seed: ${config.seed || fallbackSeed}`}>
              <span className="truncate">
                <strong>{activeStyleLabel}</strong> · {config.seed.trim() || fallbackSeed}
              </span>
            </div>

            <div className="avatar-studio-actions">
              <button
                type="button"
                className="btn btn-tonal btn-pill"
                onClick={handleRandomize}
                disabled={savingAvatar}
              >
                <Dices size={16} />
                Randomize
              </button>
              <button
                type="button"
                className="btn btn-secondary btn-pill"
                onClick={handleSurprise}
                disabled={savingAvatar}
              >
                <Sparkles size={16} />
                Surprise
              </button>
              <button
                type="button"
                className="btn btn-ghost btn-pill avatar-studio-reset-btn"
                onClick={handleReset}
                disabled={savingAvatar}
              >
                <RotateCcw size={15} />
                Reset
              </button>
            </div>
          </div>

          {currentUser?.avatar_url && (
            <div className="avatar-studio-clear-desktop">
              <button
                type="button"
                className="btn btn-danger-ghost btn-pill"
                onClick={() => void handleClearAvatar()}
                disabled={savingAvatar}
              >
                <Trash2 size={15} />
                Clear Avatar (Use Initials)
              </button>
            </div>
          )}
        </section>

        {/* Customization Controls */}
        <section className="avatar-studio-controls-col" aria-label="Avatar customization controls">
          <div className="avatar-studio-tabs-bar">
            <SegmentedControl
              options={CREATOR_TABS}
              value={selectedTab}
              onChange={setSelectedTab}
              ariaLabel="Avatar studio sections"
            />
          </div>

          <div className="avatar-studio-scroll">
            {selectedTab === 'style' && (
              <StylePickerSection
                selectedStyleId={config.style}
                seed={debouncedThumbSeed}
                selectedCategory={selectedCategory}
                onCategorySelected={setSelectedCategory}
                onStyleSelected={handleSelectStyle}
              />
            )}

            {selectedTab === 'traits' && (
              <TraitsSection
                config={config}
                styleLabel={activeStyleLabel}
                traits={styleTraits}
                loadingTraits={loadingTraits}
                onSeedChange={(seed) => setConfig((prev) => ({ ...prev, seed }))}
                onRandomSeed={() =>
                  setConfig((prev) => ({ ...prev, seed: randomDiceBearSeed() }))
                }
                onStyleOptionsChange={(styleOptions) =>
                  setConfig((prev) => ({ ...prev, styleOptions }))
                }
                onRetryTraits={() => setTraitsRetryTick((n) => n + 1)}
              />
            )}

            {selectedTab === 'backdrop' && (
              <BackdropSection config={config} onConfigChange={setConfig} />
            )}

            {selectedTab === 'adjust' && (
              <AdjustSection
                config={config}
                onConfigChange={setConfig}
                hasSavedAvatar={Boolean(currentUser?.avatar_url)}
                savingAvatar={savingAvatar}
                onClearAvatar={() => void handleClearAvatar()}
              />
            )}
          </div>
        </section>
      </div>
    </div>
  );
};

/* ---------- Tab 1: Style ---------- */

interface StylePickerSectionProps {
  selectedStyleId: string;
  seed: string;
  selectedCategory: string;
  onCategorySelected: (cat: string) => void;
  onStyleSelected: (styleId: string) => void;
}

const StylePickerSection: React.FC<StylePickerSectionProps> = ({
  selectedStyleId,
  seed,
  selectedCategory,
  onCategorySelected,
  onStyleSelected,
}) => {
  const filteredStyles = useMemo(() => {
    if (selectedCategory === 'All') return DICEBEAR_STYLES;
    return DICEBEAR_STYLES.filter((s) => s.category === selectedCategory);
  }, [selectedCategory]);

  return (
    <div className="avatar-studio-section">
      <div className="avatar-studio-hscroll" role="group" aria-label="Style categories">
        {DICEBEAR_STYLE_CATEGORIES.map((category) => {
          const active = selectedCategory === category;
          return (
            <button
              key={category}
              type="button"
              className={`chip avatar-studio-chip ${active ? 'chip-selected' : ''}`}
              aria-pressed={active}
              onClick={() => onCategorySelected(category)}
            >
              {active && <Check size={14} />}
              {category}
            </button>
          );
        })}
      </div>

      <div className="avatar-studio-style-grid">
        {filteredStyles.map((style) => (
          <StyleTile
            key={style.id}
            style={style}
            seed={seed}
            selected={style.id === selectedStyleId}
            onSelect={() => onStyleSelected(style.id)}
          />
        ))}
      </div>
    </div>
  );
};

interface StyleTileProps {
  style: DiceBearStyle;
  seed: string;
  selected: boolean;
  onSelect: () => void;
}

const StyleTile: React.FC<StyleTileProps> = React.memo(({ style, seed, selected, onSelect }) => {
  const thumbUrl = useMemo(() => styleTileSvgUrl(style.id, seed), [style.id, seed]);
  const [loadedUrl, setLoadedUrl] = useState<string | null>(() =>
    loadedTileUrls.has(thumbUrl) ? thumbUrl : null
  );

  useEffect(() => {
    if (loadedTileUrls.has(thumbUrl)) {
      setLoadedUrl(thumbUrl);
      return;
    }
    let cancelled = false;
    const cancel = enqueueTileLoad(thumbUrl, (ok) => {
      if (cancelled) return;
      if (ok) {
        setLoadedUrl(thumbUrl);
      }
    });
    return () => {
      cancelled = true;
      cancel();
    };
  }, [thumbUrl]);

  return (
    <button
      type="button"
      className={`avatar-studio-style-tile ${selected ? 'avatar-studio-style-tile-selected' : ''}`}
      aria-pressed={selected}
      onClick={onSelect}
    >
      {selected && (
        <span className="avatar-studio-style-check" aria-hidden="true">
          <Check size={12} strokeWidth={3} />
        </span>
      )}
      <span className="avatar-studio-style-thumb">
        {loadedUrl ? (
          <img src={loadedUrl} alt={style.label} decoding="async" />
        ) : (
          <span className="avatar-studio-style-fallback">
            {style.label.slice(0, 2).toUpperCase()}
          </span>
        )}
      </span>
      <span className="avatar-studio-style-label truncate">{style.label}</span>
    </button>
  );
});

StyleTile.displayName = 'StyleTile';

/* ---------- Tab 2: Traits ---------- */

interface TraitsSectionProps {
  config: DiceBearConfig;
  styleLabel: string;
  traits: DiceBearTraitOption[];
  loadingTraits: boolean;
  onSeedChange: (seed: string) => void;
  onRandomSeed: () => void;
  onStyleOptionsChange: (options: Record<string, string>) => void;
  onRetryTraits: () => void;
}

const TraitsSection: React.FC<TraitsSectionProps> = ({
  config,
  styleLabel,
  traits,
  loadingTraits,
  onSeedChange,
  onRandomSeed,
  onStyleOptionsChange,
  onRetryTraits,
}) => {
  return (
    <div className="avatar-studio-section">
      <div className="field">
        <label htmlFor="avatar-seed-input" className="field-label">
          Avatar Seed
        </label>
        <div className="avatar-studio-seed-row">
          <input
            id="avatar-seed-input"
            type="text"
            className="input"
            value={config.seed}
            onChange={(e) => onSeedChange(e.target.value)}
            placeholder="Salawat"
            autoComplete="off"
          />
          <button
            type="button"
            className="btn btn-tonal"
            onClick={onRandomSeed}
            aria-label="Generate random seed"
            title="Random seed"
            style={{ width: 44, padding: 0, flexShrink: 0 }}
          >
            <Dices size={18} />
          </button>
        </div>
        <span className="field-hint">
          Any word or name deterministically generates a unique avatar.
        </span>
      </div>

      {loadingTraits ? (
        <div className="card-subtle" style={{ display: 'flex', flexDirection: 'column', gap: 10 }}>
          <span className="field-hint">
            Loading {styleLabel} customization options…
          </span>
          <div className="avatar-studio-progress-track" role="progressbar" aria-busy="true">
            <div className="avatar-studio-progress-bar" />
          </div>
        </div>
      ) : traits.length === 0 ? (
        <div className="card-subtle" style={{ display: 'flex', flexDirection: 'column', gap: 10 }}>
          <p className="field-hint" style={{ margin: 0, fontSize: 13.5 }}>
            Customize this style by changing the seed above, picking a backdrop, or adjusting zoom
            and rotation.
          </p>
          <div>
            <button
              type="button"
              className="btn btn-ghost"
              onClick={onRetryTraits}
              style={{ paddingLeft: 0 }}
            >
              <RefreshCw size={15} />
              Retry loading traits
            </button>
          </div>
        </div>
      ) : (
        traits.map((trait) => {
          if (trait.kind === 'color') {
            const selectedHex = config.styleOptions[trait.key];
            return (
              <div key={trait.key} className="avatar-studio-trait-group">
                <div className="avatar-studio-trait-header">
                  <h3 className="avatar-studio-trait-title">{trait.label}</h3>
                  <span className="avatar-studio-trait-meta font-mono">
                    {selectedHex ? `#${selectedHex.toUpperCase()}` : 'Auto'}
                  </span>
                </div>
                <div className="avatar-studio-hscroll">
                  <button
                    type="button"
                    className={`chip avatar-studio-chip ${!selectedHex ? 'chip-selected' : ''}`}
                    aria-pressed={!selectedHex}
                    onClick={() => {
                      const next = { ...config.styleOptions };
                      delete next[trait.key];
                      onStyleOptionsChange(next);
                    }}
                  >
                    {!selectedHex && <Check size={14} />}
                    Auto
                  </button>
                  {trait.swatches.map((hex) => (
                    <ColorSwatchButton
                      key={hex}
                      hex={hex}
                      label={`${trait.label} #${hex}`}
                      selected={selectedHex?.toLowerCase() === hex.toLowerCase()}
                      onClick={() =>
                        onStyleOptionsChange({
                          ...config.styleOptions,
                          [trait.key]: hex,
                        })
                      }
                    />
                  ))}
                </div>
              </div>
            );
          }

          // Variant trait
          const currentValue = config.styleOptions[trait.key];
          const currentProb = trait.probabilityKey
            ? config.styleOptions[trait.probabilityKey]
            : undefined;
          const isExplicitNone = Boolean(
            trait.probabilityKey && currentProb === '0' && !currentValue
          );
          const isAuto = !currentValue && !isExplicitNone;

          return (
            <div key={trait.key} className="avatar-studio-trait-group">
              <div className="avatar-studio-trait-header">
                <h3 className="avatar-studio-trait-title">{trait.label}</h3>
                <span className="avatar-studio-trait-meta">
                  {isExplicitNone
                    ? 'None'
                    : currentValue
                      ? formatDiceBearLabel(currentValue)
                      : 'Auto'}
                </span>
              </div>
              <div className="avatar-studio-hscroll">
                <button
                  type="button"
                  className={`chip avatar-studio-chip ${isAuto ? 'chip-selected' : ''}`}
                  aria-pressed={isAuto}
                  onClick={() => {
                    const next = { ...config.styleOptions };
                    delete next[trait.key];
                    if (trait.probabilityKey) delete next[trait.probabilityKey];
                    onStyleOptionsChange(next);
                  }}
                >
                  {isAuto && <Check size={14} />}
                  Auto
                </button>

                {trait.probabilityKey && (
                  <button
                    type="button"
                    className={`chip avatar-studio-chip ${isExplicitNone ? 'chip-selected' : ''}`}
                    aria-pressed={isExplicitNone}
                    onClick={() => {
                      const next = { ...config.styleOptions };
                      delete next[trait.key];
                      next[trait.probabilityKey!] = '0';
                      onStyleOptionsChange(next);
                    }}
                  >
                    {isExplicitNone && <Check size={14} />}
                    None
                  </button>
                )}

                {trait.values.map((variant) => {
                  const selected = currentValue === variant;
                  return (
                    <button
                      key={variant}
                      type="button"
                      className={`chip avatar-studio-chip ${selected ? 'chip-selected' : ''}`}
                      aria-pressed={selected}
                      onClick={() => {
                        const next = { ...config.styleOptions };
                        next[trait.key] = variant;
                        if (trait.probabilityKey) {
                          next[trait.probabilityKey] = '100';
                        }
                        onStyleOptionsChange(next);
                      }}
                    >
                      {selected && <Check size={14} />}
                      {formatDiceBearLabel(variant)}
                    </button>
                  );
                })}
              </div>
            </div>
          );
        })
      )}
    </div>
  );
};

/* ---------- Tab 3: Backdrop ---------- */

interface BackdropSectionProps {
  config: DiceBearConfig;
  onConfigChange: React.Dispatch<React.SetStateAction<DiceBearConfig>>;
}

const BackdropSection: React.FC<BackdropSectionProps> = ({ config, onConfigChange }) => {
  const handleModeChange = (mode: DiceBearBackgroundMode) => {
    onConfigChange((prev) => ({
      ...prev,
      backgroundMode: mode,
      backgroundColor:
        mode === 'gradient' && prev.backgroundColor === 'transparent'
          ? 'a7f2d9'
          : prev.backgroundColor,
      backgroundColor2:
        mode === 'gradient' && prev.backgroundColor2 === 'transparent'
          ? 'ffe5b4'
          : prev.backgroundColor2,
    }));
  };

  const activeSolidName =
    DICEBEAR_BACKGROUND_SWATCHES.find(
      (s) => s.hex.toLowerCase() === config.backgroundColor.toLowerCase()
    )?.name ?? `#${config.backgroundColor}`;

  const startColorName =
    OPAQUE_BACKDROP_SWATCHES.find(
      (s) => s.hex.toLowerCase() === config.backgroundColor.toLowerCase()
    )?.name ?? `#${config.backgroundColor}`;

  const endColorName =
    OPAQUE_BACKDROP_SWATCHES.find(
      (s) => s.hex.toLowerCase() === config.backgroundColor2.toLowerCase()
    )?.name ?? `#${config.backgroundColor2}`;

  return (
    <div className="avatar-studio-section">
      <div className="field">
        <span className="field-label">Background Style</span>
        <SegmentedControl
          options={DICEBEAR_BACKGROUND_MODES}
          value={config.backgroundMode}
          onChange={handleModeChange}
          ariaLabel="Background style"
        />
      </div>

      {config.backgroundMode === 'auto' && (
        <div className="card-subtle">
          <p className="field-hint" style={{ margin: 0, fontSize: 13.5 }}>
            Uses each DiceBear style&apos;s default background.
          </p>
        </div>
      )}

      {config.backgroundMode === 'solid' && (
        <div className="avatar-studio-trait-group">
          <div className="avatar-studio-trait-header">
            <span className="field-label">Solid Color</span>
            <span className="avatar-studio-trait-meta">{activeSolidName}</span>
          </div>
          <div className="avatar-studio-swatch-grid">
            {DICEBEAR_BACKGROUND_SWATCHES.map((swatch) => (
              <ColorSwatchButton
                key={swatch.hex}
                hex={swatch.hex}
                label={swatch.name}
                selected={config.backgroundColor.toLowerCase() === swatch.hex.toLowerCase()}
                onClick={() =>
                  onConfigChange((prev) => ({ ...prev, backgroundColor: swatch.hex }))
                }
              />
            ))}
          </div>
        </div>
      )}

      {config.backgroundMode === 'gradient' && (
        <>
          <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
            <div className="avatar-studio-trait-header">
              <span className="field-label">Gradient Preview</span>
              <button
                type="button"
                className="btn btn-ghost"
                onClick={() =>
                  onConfigChange((prev) => ({
                    ...prev,
                    backgroundColor: prev.backgroundColor2,
                    backgroundColor2: prev.backgroundColor,
                  }))
                }
                style={{ padding: '0 10px' }}
              >
                <ArrowLeftRight size={15} />
                Swap
              </button>
            </div>
            <div
              className="avatar-studio-gradient-bar"
              style={{
                background: `linear-gradient(90deg, #${config.backgroundColor}, #${config.backgroundColor2})`,
              }}
              aria-label={`Gradient from ${startColorName} to ${endColorName}`}
            />
          </div>

          <div className="avatar-studio-trait-group">
            <div className="avatar-studio-trait-header">
              <span className="field-label">Start Color</span>
              <span className="avatar-studio-trait-meta">{startColorName}</span>
            </div>
            <div className="avatar-studio-swatch-grid">
              {OPAQUE_BACKDROP_SWATCHES.map((swatch) => (
                <ColorSwatchButton
                  key={swatch.hex}
                  hex={swatch.hex}
                  label={`Start ${swatch.name}`}
                  selected={config.backgroundColor.toLowerCase() === swatch.hex.toLowerCase()}
                  onClick={() =>
                    onConfigChange((prev) => ({ ...prev, backgroundColor: swatch.hex }))
                  }
                />
              ))}
            </div>
          </div>

          <div className="avatar-studio-trait-group">
            <div className="avatar-studio-trait-header">
              <span className="field-label">End Color</span>
              <span className="avatar-studio-trait-meta">{endColorName}</span>
            </div>
            <div className="avatar-studio-swatch-grid">
              {OPAQUE_BACKDROP_SWATCHES.map((swatch) => (
                <ColorSwatchButton
                  key={swatch.hex}
                  hex={swatch.hex}
                  label={`End ${swatch.name}`}
                  selected={config.backgroundColor2.toLowerCase() === swatch.hex.toLowerCase()}
                  onClick={() =>
                    onConfigChange((prev) => ({ ...prev, backgroundColor2: swatch.hex }))
                  }
                />
              ))}
            </div>
          </div>
        </>
      )}
    </div>
  );
};

/* ---------- Tab 4: Adjust ---------- */

interface AdjustSectionProps {
  config: DiceBearConfig;
  onConfigChange: React.Dispatch<React.SetStateAction<DiceBearConfig>>;
  hasSavedAvatar: boolean;
  savingAvatar: boolean;
  onClearAvatar: () => void;
}

const AdjustSection: React.FC<AdjustSectionProps> = ({
  config,
  onConfigChange,
  hasSavedAvatar,
  savingAvatar,
  onClearAvatar,
}) => {
  return (
    <div className="avatar-studio-section">
      {/* Flip Horizontally */}
      <div className="card">
        <div className="avatar-studio-switch-row">
          <div>
            <div style={{ fontWeight: 700, fontSize: 15 }}>Flip Horizontally</div>
            <div className="field-hint">Mirror the avatar left-to-right</div>
          </div>
          <button
            type="button"
            role="switch"
            aria-checked={config.flip}
            aria-label="Flip Horizontally"
            className="avatar-studio-ios-switch"
            onClick={() => onConfigChange((prev) => ({ ...prev, flip: !prev.flip }))}
          >
            <span className="avatar-studio-ios-switch-track">
              <span className="avatar-studio-ios-switch-thumb" />
            </span>
          </button>
        </div>
      </div>

      {/* Zoom / Scale */}
      <div className="card" style={{ display: 'flex', flexDirection: 'column', gap: 6 }}>
        <div className="avatar-studio-slider-header">
          <label htmlFor="avatar-scale-slider" style={{ fontWeight: 700, fontSize: 15 }}>
            Zoom / Scale
          </label>
          <span className="badge badge-primary font-mono">{config.scale}%</span>
        </div>
        <input
          id="avatar-scale-slider"
          type="range"
          min={50}
          max={150}
          step={5}
          value={config.scale}
          onChange={(e) =>
            onConfigChange((prev) => ({
              ...prev,
              scale: Number.parseInt(e.target.value, 10),
            }))
          }
          className="avatar-studio-slider"
        />
        <div className="avatar-studio-slider-ticks font-mono">
          <span>50%</span>
          <span>100%</span>
          <span>150%</span>
        </div>
      </div>

      {/* Rotation */}
      <div className="card" style={{ display: 'flex', flexDirection: 'column', gap: 6 }}>
        <div className="avatar-studio-slider-header">
          <label htmlFor="avatar-rotate-slider" style={{ fontWeight: 700, fontSize: 15 }}>
            Rotation
          </label>
          <span className="badge badge-primary font-mono">{config.rotate}°</span>
        </div>
        <input
          id="avatar-rotate-slider"
          type="range"
          min={0}
          max={345}
          step={15}
          value={config.rotate}
          onChange={(e) =>
            onConfigChange((prev) => ({
              ...prev,
              rotate: Number.parseInt(e.target.value, 10),
            }))
          }
          className="avatar-studio-slider"
        />
        <div className="avatar-studio-slider-ticks font-mono">
          <span>0°</span>
          <span>90°</span>
          <span>180°</span>
          <span>270°</span>
          <span>345°</span>
        </div>
      </div>

      {hasSavedAvatar && (
        <div className="avatar-studio-clear-mobile">
          <button
            type="button"
            className="btn btn-danger-ghost btn-full"
            onClick={onClearAvatar}
            disabled={savingAvatar}
          >
            <Trash2 size={16} />
            Clear Avatar (Use Initials)
          </button>
        </div>
      )}
    </div>
  );
};

/* ---------- Shared Color Swatch ---------- */

interface ColorSwatchButtonProps {
  hex: string;
  label: string;
  selected: boolean;
  onClick: () => void;
}

const ColorSwatchButton: React.FC<ColorSwatchButtonProps> = ({
  hex,
  label,
  selected,
  onClick,
}) => {
  const isTransparent = hex.toLowerCase() === 'transparent';
  const checkColor = isTransparent || isLightHexColor(hex) ? '#141E1B' : '#FFFFFF';

  return (
    <button
      type="button"
      className="avatar-studio-swatch-btn"
      aria-label={label}
      aria-pressed={selected}
      title={label}
      onClick={onClick}
    >
      <span
        className={`avatar-studio-swatch-circle ${
          isTransparent ? 'avatar-studio-swatch-clear' : ''
        }`}
        style={isTransparent ? undefined : { backgroundColor: `#${hex}` }}
      >
        {selected ? (
          <Check size={18} strokeWidth={2.75} style={{ color: checkColor }} />
        ) : isTransparent ? (
          <span
            aria-hidden="true"
            style={{ fontSize: 15, fontWeight: 700, lineHeight: 1 }}
          >
            ∅
          </span>
        ) : null}
      </span>
    </button>
  );
};
