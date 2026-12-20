import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  ArrowLeftRight,
  Check,
  Dices,
  RefreshCw,
  RotateCcw,
  Trash2,
  WifiOff,
  X,
} from 'lucide-react';
import { SegmentedControl } from '../components/ui';
import {
  ACCESSORIES_OPTIONS,
  AVATAR_BACKGROUND_MODES,
  BACKGROUND_SWATCHES,
  CLOTHING_OPTIONS,
  EYEBROWS_OPTIONS,
  EYES_OPTIONS,
  FABRIC_SWATCHES,
  FACIAL_HAIR_OPTIONS,
  GRAPHIC_OPTIONS,
  HAIR_SWATCHES,
  MOUTH_OPTIONS,
  SKIN_SWATCHES,
  TOP_CATEGORIES,
  TOP_OPTIONS,
  accessoriesPreviewUrl,
  buildAvataaarsUrl,
  clothingPreviewUrl,
  defaultAvataaarsConfig,
  eyebrowsPreviewUrl,
  eyesPreviewUrl,
  facialHairPreviewUrl,
  graphicPreviewUrl,
  isHeadwearTop,
  mouthPreviewUrl,
  parseAvataaarsUrl,
  randomAvataaarsConfig,
  skinPreviewUrl,
  topPreviewUrl,
  type AvataaarsConfig,
  type AvatarSwatch,
  type TopCategory,
} from '../lib/dicebear';
import { useApp } from '../state/AppContext';
import './AvatarStudioScreen.css';

type BuilderTab =
  | 'hair'
  | 'skin'
  | 'eyes'
  | 'brows'
  | 'mouth'
  | 'beard'
  | 'glasses'
  | 'outfit'
  | 'backdrop';

const BUILDER_TABS: readonly { id: BuilderTab; label: string }[] = [
  { id: 'hair', label: 'Hair' },
  { id: 'skin', label: 'Skin' },
  { id: 'eyes', label: 'Eyes' },
  { id: 'brows', label: 'Brows' },
  { id: 'mouth', label: 'Mouth' },
  { id: 'beard', label: 'Beard' },
  { id: 'glasses', label: 'Glasses' },
  { id: 'outfit', label: 'Outfit' },
  { id: 'backdrop', label: 'Backdrop' },
] as const;

interface VisualOptionItem {
  key: string;
  label: string;
  previewUrl: string;
  selected: boolean;
  onSelect: () => void;
}

// Session-scoped caches for preview & option tile images
const loadedPreviewUrls = new Set<string>();
const loadedTileUrls = new Set<string>();

// Concurrency-limited paced loader for option SVGs to avoid DiceBear burst 429s
const MAX_CONCURRENT_TILES = 4;
const TILE_PACE_MS = 35;

type TileListener = (ok: boolean) => void;
const tileListeners = new Map<string, Set<TileListener>>();
const tileQueue: string[] = [];
const activeTiles = new Set<string>();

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
  return 0.2126 * r + 0.7152 * g + 0.722 * b > 0.55;
}

export const AvatarStudioScreen: React.FC = () => {
  const { currentUser, closeAvatarStudio, saveAvatar, savingAvatar, showToast } = useApp();

  const starterConfig = useMemo<AvataaarsConfig>(
    () => defaultAvataaarsConfig(currentUser?.display_name ?? 'Salawat'),
    [currentUser?.display_name]
  );

  const initialConfig = useMemo<AvataaarsConfig>(
    () => parseAvataaarsUrl(currentUser?.avatar_url) ?? starterConfig,
    [currentUser?.avatar_url, starterConfig]
  );

  const [config, setConfig] = useState<AvataaarsConfig>(initialConfig);
  const [selectedTab, setSelectedTab] = useState<BuilderTab>('hair');
  const [topCategory, setTopCategory] = useState<TopCategory>('all');
  const scrollRef = useRef<HTMLDivElement>(null);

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

  useEffect(() => {
    scrollRef.current?.scrollTo({ top: 0 });
  }, [selectedTab]);

  // Debounced live preview URL
  const targetPreviewUrl = useMemo(() => buildAvataaarsUrl(config, { size: 256, format: 'png' }), [config]);
  const [debouncedPreviewUrl, setDebouncedPreviewUrl] = useState<string>(targetPreviewUrl);

  useEffect(() => {
    const timer = window.setTimeout(() => {
      setDebouncedPreviewUrl(targetPreviewUrl);
    }, 120);
    return () => window.clearTimeout(timer);
  }, [targetPreviewUrl]);

  // Zero-flicker preview image loader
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

  const handleSave = useCallback(async () => {
    if (savingAvatar) return;
    const finalUrl = buildAvataaarsUrl(config, { size: 256, format: 'png' });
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
    setConfig(randomAvataaarsConfig());
  }, []);

  const handleReset = useCallback(() => {
    setConfig(starterConfig);
  }, [starterConfig]);

  return (
    <div
      className="avatar-studio"
      role="dialog"
      aria-modal="true"
      aria-label="Customize Avatar"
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
            <h1 className="avatar-studio-title truncate">Customize Avatar</h1>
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
                <div className="avatar-studio-orb-badge" aria-label="Updating preview">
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
                className="btn btn-ghost btn-pill"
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

        {/* Memoji-style Category Bar + Visual Pickers */}
        <section className="avatar-studio-controls-col" aria-label="Avatar customization controls">
          <div className="avatar-studio-tabs-bar">
            <div className="avatar-studio-hscroll" role="tablist" aria-label="Avatar features">
              {BUILDER_TABS.map((tab) => {
                const active = selectedTab === tab.id;
                return (
                  <button
                    key={tab.id}
                    type="button"
                    role="tab"
                    aria-selected={active}
                    className={`chip avatar-studio-chip ${active ? 'chip-selected' : ''}`}
                    onClick={() => setSelectedTab(tab.id)}
                  >
                    {tab.label}
                  </button>
                );
              })}
            </div>
          </div>

          <div ref={scrollRef} className="avatar-studio-scroll">
            {selectedTab === 'hair' && (
              <HairSection
                config={config}
                topCategory={topCategory}
                onCategoryChange={setTopCategory}
                onConfigChange={setConfig}
              />
            )}

            {selectedTab === 'skin' && (
              <SkinSection config={config} onConfigChange={setConfig} />
            )}

            {selectedTab === 'eyes' && (
              <EyesSection config={config} onConfigChange={setConfig} />
            )}

            {selectedTab === 'brows' && (
              <BrowsSection config={config} onConfigChange={setConfig} />
            )}

            {selectedTab === 'mouth' && (
              <MouthSection config={config} onConfigChange={setConfig} />
            )}

            {selectedTab === 'beard' && (
              <BeardSection config={config} onConfigChange={setConfig} />
            )}

            {selectedTab === 'glasses' && (
              <GlassesSection config={config} onConfigChange={setConfig} />
            )}

            {selectedTab === 'outfit' && (
              <OutfitSection config={config} onConfigChange={setConfig} />
            )}

            {selectedTab === 'backdrop' && (
              <BackdropSection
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

/* ---------- Feature Sections ---------- */

interface SectionProps {
  config: AvataaarsConfig;
  onConfigChange: React.Dispatch<React.SetStateAction<AvataaarsConfig>>;
}

const HairSection: React.FC<
  SectionProps & {
    topCategory: TopCategory;
    onCategoryChange: (cat: TopCategory) => void;
  }
> = ({ config, topCategory, onCategoryChange, onConfigChange }) => {
  const showHeadwearColor =
    topCategory === 'headwear' || (topCategory === 'all' && isHeadwearTop(config.top));

  const filtered = useMemo(() => {
    if (topCategory === 'all') return TOP_OPTIONS;
    return TOP_OPTIONS.filter((o) => o.category === topCategory);
  }, [topCategory]);

  const items = useMemo<VisualOptionItem[]>(
    () =>
      filtered.map((opt) => ({
        key: opt.id ?? 'none',
        label: opt.label,
        previewUrl: topPreviewUrl(config, opt.id),
        selected: config.top === opt.id,
        onSelect: () => onConfigChange((prev) => ({ ...prev, top: opt.id })),
      })),
    [filtered, config.skinColor, config.hairColor, config.hatColor, config.top, onConfigChange]
  );

  return (
    <div className="avatar-studio-section">
      {(config.top !== null || topCategory === 'headwear') &&
        (showHeadwearColor ? (
          <ColorSwatchStrip
            title="Headwear Color"
            swatches={FABRIC_SWATCHES}
            selectedHex={config.hatColor}
            onSelect={(hex) => onConfigChange((prev) => ({ ...prev, hatColor: hex }))}
          />
        ) : (
          <ColorSwatchStrip
            title="Hair Color"
            swatches={HAIR_SWATCHES}
            selectedHex={config.hairColor}
            onSelect={(hex) =>
              onConfigChange((prev) => ({
                ...prev,
                hairColor: hex,
                facialHairColor: prev.facialHair === null ? hex : prev.facialHairColor,
              }))
            }
          />
        ))}

      <div className="avatar-studio-hscroll" role="group" aria-label="Hair and headwear categories">
        {TOP_CATEGORIES.map((cat) => {
          const active = topCategory === cat.value;
          return (
            <button
              key={cat.value}
              type="button"
              className={`chip avatar-studio-chip ${active ? 'chip-selected' : ''}`}
              aria-pressed={active}
              onClick={() => onCategoryChange(cat.value)}
            >
              {active && <Check size={14} />}
              {cat.label}
            </button>
          );
        })}
      </div>

      <VisualOptionGrid items={items} />
    </div>
  );
};

const SkinSection: React.FC<SectionProps> = ({ config, onConfigChange }) => {
  const items = useMemo<VisualOptionItem[]>(
    () =>
      SKIN_SWATCHES.map((swatch) => ({
        key: swatch.hex,
        label: swatch.name,
        previewUrl: skinPreviewUrl(config, swatch.hex),
        selected: config.skinColor.toLowerCase() === swatch.hex.toLowerCase(),
        onSelect: () => onConfigChange((prev) => ({ ...prev, skinColor: swatch.hex })),
      })),
    [config.top, config.hairColor, config.hatColor, config.skinColor, onConfigChange]
  );

  return (
    <div className="avatar-studio-section">
      <h3 className="avatar-studio-trait-title">Skin Tone</h3>
      <VisualOptionGrid items={items} />
    </div>
  );
};

const EyesSection: React.FC<SectionProps> = ({ config, onConfigChange }) => {
  const items = useMemo<VisualOptionItem[]>(
    () =>
      EYES_OPTIONS.map((opt) => {
        const id = opt.id ?? 'default';
        return {
          key: id,
          label: opt.label,
          previewUrl: eyesPreviewUrl(config, id),
          selected: config.eyes === id,
          onSelect: () => onConfigChange((prev) => ({ ...prev, eyes: id })),
        };
      }),
    [config.skinColor, config.top, config.hairColor, config.hatColor, config.eyes, onConfigChange]
  );

  return (
    <div className="avatar-studio-section">
      <h3 className="avatar-studio-trait-title">Eyes</h3>
      <VisualOptionGrid items={items} />
    </div>
  );
};

const BrowsSection: React.FC<SectionProps> = ({ config, onConfigChange }) => {
  const items = useMemo<VisualOptionItem[]>(
    () =>
      EYEBROWS_OPTIONS.map((opt) => {
        const id = opt.id ?? 'defaultNatural';
        return {
          key: id,
          label: opt.label,
          previewUrl: eyebrowsPreviewUrl(config, id),
          selected: config.eyebrows === id,
          onSelect: () => onConfigChange((prev) => ({ ...prev, eyebrows: id })),
        };
      }),
    [config.skinColor, config.top, config.hairColor, config.hatColor, config.eyebrows, onConfigChange]
  );

  return (
    <div className="avatar-studio-section">
      <h3 className="avatar-studio-trait-title">Eyebrows</h3>
      <VisualOptionGrid items={items} />
    </div>
  );
};

const MouthSection: React.FC<SectionProps> = ({ config, onConfigChange }) => {
  const items = useMemo<VisualOptionItem[]>(
    () =>
      MOUTH_OPTIONS.map((opt) => {
        const id = opt.id ?? 'smile';
        return {
          key: id,
          label: opt.label,
          previewUrl: mouthPreviewUrl(config, id),
          selected: config.mouth === id,
          onSelect: () => onConfigChange((prev) => ({ ...prev, mouth: id })),
        };
      }),
    [config.skinColor, config.top, config.hairColor, config.hatColor, config.mouth, onConfigChange]
  );

  return (
    <div className="avatar-studio-section">
      <h3 className="avatar-studio-trait-title">Mouth</h3>
      <VisualOptionGrid items={items} />
    </div>
  );
};

const BeardSection: React.FC<SectionProps> = ({ config, onConfigChange }) => {
  const items = useMemo<VisualOptionItem[]>(
    () =>
      FACIAL_HAIR_OPTIONS.map((opt) => ({
        key: opt.id ?? 'none',
        label: opt.label,
        previewUrl: facialHairPreviewUrl(config, opt.id),
        selected: config.facialHair === opt.id,
        onSelect: () =>
          onConfigChange((prev) => ({
            ...prev,
            facialHair: opt.id,
            facialHairColor:
              prev.facialHair === null && opt.id !== null ? prev.hairColor : prev.facialHairColor,
          })),
      })),
    [config.skinColor, config.hairColor, config.facialHairColor, config.facialHair, onConfigChange]
  );

  return (
    <div className="avatar-studio-section">
      {config.facialHair !== null && (
        <ColorSwatchStrip
          title="Beard Color"
          swatches={HAIR_SWATCHES}
          selectedHex={config.facialHairColor}
          onSelect={(hex) => onConfigChange((prev) => ({ ...prev, facialHairColor: hex }))}
        />
      )}
      <h3 className="avatar-studio-trait-title">Facial Hair</h3>
      <VisualOptionGrid items={items} />
    </div>
  );
};

const GlassesSection: React.FC<SectionProps> = ({ config, onConfigChange }) => {
  const items = useMemo<VisualOptionItem[]>(
    () =>
      ACCESSORIES_OPTIONS.map((opt) => ({
        key: opt.id ?? 'none',
        label: opt.label,
        previewUrl: accessoriesPreviewUrl(config, opt.id),
        selected: config.accessories === opt.id,
        onSelect: () => onConfigChange((prev) => ({ ...prev, accessories: opt.id })),
      })),
    [
      config.skinColor,
      config.top,
      config.hairColor,
      config.hatColor,
      config.accessoriesColor,
      config.accessories,
      onConfigChange,
    ]
  );

  return (
    <div className="avatar-studio-section">
      {config.accessories !== null && (
        <ColorSwatchStrip
          title="Frame Color"
          swatches={FABRIC_SWATCHES}
          selectedHex={config.accessoriesColor}
          onSelect={(hex) => onConfigChange((prev) => ({ ...prev, accessoriesColor: hex }))}
        />
      )}
      <h3 className="avatar-studio-trait-title">Glasses & Eyewear</h3>
      <VisualOptionGrid items={items} />
    </div>
  );
};

const OutfitSection: React.FC<SectionProps> = ({ config, onConfigChange }) => {
  const outfitItems = useMemo<VisualOptionItem[]>(
    () =>
      CLOTHING_OPTIONS.map((opt) => {
        const id = opt.id ?? 'hoodie';
        return {
          key: id,
          label: opt.label,
          previewUrl: clothingPreviewUrl(config, id),
          selected: config.clothing === id,
          onSelect: () => onConfigChange((prev) => ({ ...prev, clothing: id })),
        };
      }),
    [config.skinColor, config.clothesColor, config.clothingGraphic, config.clothing, onConfigChange]
  );

  const graphicItems = useMemo<VisualOptionItem[]>(
    () =>
      GRAPHIC_OPTIONS.map((opt) => {
        const id = opt.id ?? 'diamond';
        return {
          key: id,
          label: opt.label,
          previewUrl: graphicPreviewUrl(config, id),
          selected: config.clothingGraphic === id,
          onSelect: () => onConfigChange((prev) => ({ ...prev, clothingGraphic: id })),
        };
      }),
    [config.skinColor, config.clothesColor, config.clothingGraphic, onConfigChange]
  );

  return (
    <div className="avatar-studio-section">
      <ColorSwatchStrip
        title="Outfit Color"
        swatches={FABRIC_SWATCHES}
        selectedHex={config.clothesColor}
        onSelect={(hex) => onConfigChange((prev) => ({ ...prev, clothesColor: hex }))}
      />

      <h3 className="avatar-studio-trait-title">Outfit Style</h3>
      <VisualOptionGrid items={outfitItems} />

      {config.clothing === 'graphicShirt' && (
        <>
          <h3 className="avatar-studio-trait-title">Shirt Graphic</h3>
          <VisualOptionGrid items={graphicItems} />
        </>
      )}
    </div>
  );
};

const BackdropSection: React.FC<
  SectionProps & {
    hasSavedAvatar: boolean;
    savingAvatar: boolean;
    onClearAvatar: () => void;
  }
> = ({ config, onConfigChange, hasSavedAvatar, savingAvatar, onClearAvatar }) => {
  return (
    <div className="avatar-studio-section">
      <div className="avatar-studio-trait-group">
        <h3 className="avatar-studio-trait-title">Background Style</h3>
        <SegmentedControl
          options={AVATAR_BACKGROUND_MODES}
          value={config.backgroundMode}
          onChange={(mode) => onConfigChange((prev) => ({ ...prev, backgroundMode: mode }))}
          ariaLabel="Background style"
        />
      </div>

      {config.backgroundMode === 'solid' ? (
        <div className="avatar-studio-trait-group">
          <h3 className="avatar-studio-trait-title">Color</h3>
          <div className="avatar-studio-swatch-grid">
            {BACKGROUND_SWATCHES.map((swatch) => (
              <ColorSwatchButton
                key={swatch.hex}
                hex={swatch.hex}
                label={swatch.name}
                selected={config.backgroundColor.toLowerCase() === swatch.hex.toLowerCase()}
                onClick={() => onConfigChange((prev) => ({ ...prev, backgroundColor: swatch.hex }))}
              />
            ))}
          </div>
        </div>
      ) : (
        <>
          <div
            className="avatar-studio-gradient-bar"
            style={{
              background: `linear-gradient(90deg, #${config.backgroundColor}, #${config.backgroundColor2})`,
            }}
            aria-label="Gradient preview"
          />
          <div className="avatar-studio-trait-group">
            <h3 className="avatar-studio-trait-title">Start Color</h3>
            <div className="avatar-studio-swatch-grid">
              {BACKGROUND_SWATCHES.map((swatch) => (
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
            <h3 className="avatar-studio-trait-title">End Color</h3>
            <div className="avatar-studio-swatch-grid">
              {BACKGROUND_SWATCHES.map((swatch) => (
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

      <div className="card">
        <div className="avatar-studio-switch-row">
          <div style={{ display: 'flex', alignItems: 'center', gap: 10, minWidth: 0 }}>
            <ArrowLeftRight size={18} style={{ color: 'var(--color-primary)', flexShrink: 0 }} />
            <div style={{ minWidth: 0 }}>
              <div style={{ fontWeight: 650, fontSize: 15 }}>Flip Horizontally</div>
              <div className="field-hint">Mirror your avatar left-to-right</div>
            </div>
          </div>
          <button
            type="button"
            role="switch"
            aria-checked={config.flip}
            aria-label="Flip horizontally"
            className="avatar-studio-ios-switch"
            onClick={() => onConfigChange((prev) => ({ ...prev, flip: !prev.flip }))}
          >
            <span className="avatar-studio-ios-switch-track">
              <span className="avatar-studio-ios-switch-thumb" />
            </span>
          </button>
        </div>
      </div>

      {hasSavedAvatar && (
        <div className="avatar-studio-clear-mobile">
          <button
            type="button"
            className="btn btn-danger-ghost btn-pill"
            style={{ width: '100%' }}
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

/* ---------- Shared Visual Components ---------- */

const ColorSwatchStrip: React.FC<{
  title: string;
  swatches: readonly AvatarSwatch[];
  selectedHex: string;
  onSelect: (hex: string) => void;
}> = ({ title, swatches, selectedHex, onSelect }) => {
  const activeName =
    swatches.find((s) => s.hex.toLowerCase() === selectedHex.toLowerCase())?.name ??
    `#${selectedHex.toUpperCase()}`;

  return (
    <div className="avatar-studio-trait-group">
      <div className="avatar-studio-trait-header">
        <h3 className="avatar-studio-trait-title">{title}</h3>
        <span className="avatar-studio-trait-meta">{activeName}</span>
      </div>
      <div className="avatar-studio-hscroll">
        {swatches.map((swatch) => (
          <ColorSwatchButton
            key={swatch.hex}
            hex={swatch.hex}
            label={`${title}: ${swatch.name}`}
            selected={selectedHex.toLowerCase() === swatch.hex.toLowerCase()}
            onClick={() => onSelect(swatch.hex)}
          />
        ))}
      </div>
    </div>
  );
};

const VisualOptionGrid: React.FC<{ items: readonly VisualOptionItem[] }> = ({ items }) => (
  <div className="avatar-studio-style-grid">
    {items.map((item) => (
      <VisualOptionTile key={item.key} item={item} />
    ))}
  </div>
);

const VisualOptionTile: React.FC<{ item: VisualOptionItem }> = React.memo(({ item }) => {
  const [loadedUrl, setLoadedUrl] = useState<string | null>(() =>
    loadedTileUrls.has(item.previewUrl) ? item.previewUrl : null
  );

  useEffect(() => {
    if (loadedTileUrls.has(item.previewUrl)) {
      setLoadedUrl(item.previewUrl);
      return;
    }
    let cancelled = false;
    const cancel = enqueueTileLoad(item.previewUrl, (ok) => {
      if (cancelled) return;
      if (ok) {
        setLoadedUrl(item.previewUrl);
      }
    });
    return () => {
      cancelled = true;
      cancel();
    };
  }, [item.previewUrl]);

  return (
    <button
      type="button"
      className={`avatar-studio-style-tile ${item.selected ? 'avatar-studio-style-tile-selected' : ''}`}
      aria-pressed={item.selected}
      onClick={item.onSelect}
    >
      {item.selected && (
        <span className="avatar-studio-style-check" aria-hidden="true">
          <Check size={12} strokeWidth={3} />
        </span>
      )}
      <span className="avatar-studio-option-thumb">
        {loadedUrl ? (
          <img src={loadedUrl} alt={item.label} decoding="async" />
        ) : (
          <span className="avatar-studio-option-shimmer" aria-hidden="true" />
        )}
      </span>
      <span className="avatar-studio-style-label truncate">{item.label}</span>
    </button>
  );
});

VisualOptionTile.displayName = 'VisualOptionTile';

const ColorSwatchButton: React.FC<{
  hex: string;
  label: string;
  selected: boolean;
  onClick: () => void;
}> = ({ hex, label, selected, onClick }) => {
  const checkColor = isLightHexColor(hex) ? '#141e1b' : '#ffffff';

  return (
    <button
      type="button"
      className="avatar-studio-swatch-btn"
      aria-label={label}
      title={label}
      aria-pressed={selected}
      onClick={onClick}
    >
      <span
        className="avatar-studio-swatch-circle"
        style={{ backgroundColor: `#${hex}` }}
      >
        {selected && <Check size={17} strokeWidth={3} color={checkColor} />}
      </span>
    </button>
  );
};
