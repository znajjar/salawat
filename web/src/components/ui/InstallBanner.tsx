import React, { useEffect, useState } from 'react';
import { Download, X } from 'lucide-react';
import {
  getPlatformInfo,
  subscribeNativeInstallPrompt,
  triggerNativeInstallPrompt,
} from '../../lib/platform';
import { isInstallBannerDismissed, setInstallBannerDismissed } from '../../lib/storage';

export interface InstallBannerProps {
  onOpenGuide: () => void;
  onNotify?: (message: string) => void;
}

export const InstallBanner: React.FC<InstallBannerProps> = ({ onOpenGuide, onNotify }) => {
  const platform = getPlatformInfo();
  const [dismissed, setDismissed] = useState<boolean>(() => isInstallBannerDismissed());
  const [canNativePrompt, setCanNativePrompt] = useState(false);

  useEffect(() => {
    return subscribeNativeInstallPrompt(setCanNativePrompt);
  }, []);

  // Never show inside an already-installed standalone PWA
  if (platform.isStandalone || dismissed) return null;

  // Show on iOS/iPadOS OR when Chromium native install prompt is available
  if (!platform.isIOS && !canNativePrompt) return null;

  const handleAction = async () => {
    if (canNativePrompt) {
      const outcome = await triggerNativeInstallPrompt();
      if (outcome === 'accepted') {
        onNotify?.('Salawat is being installed');
      }
      return;
    }
    onOpenGuide();
  };

  const handleDismiss = () => {
    setInstallBannerDismissed(true);
    setDismissed(true);
  };

  return (
    <div
      className="card"
      style={{
        display: 'flex',
        alignItems: 'center',
        gap: 12,
        padding: '12px 14px',
        background: 'var(--color-surface-container-low)',
      }}
    >
      <img
        src="/icons/icon-192.png"
        alt=""
        width={40}
        height={40}
        style={{ borderRadius: 10, flexShrink: 0 }}
      />
      <div style={{ flex: 1, minWidth: 0 }}>
        <div style={{ fontWeight: 700, fontSize: 14 }}>Install Salawat</div>
        <div className="field-hint" style={{ lineHeight: 1.3 }}>
          {platform.isIPad
            ? 'Add to your iPad Home Screen'
            : platform.isIPhone
              ? 'Add to your iPhone Home Screen'
              : 'Install for quick launch & offline mode'}
        </div>
      </div>
      <button
        type="button"
        className="btn btn-tonal btn-pill"
        onClick={handleAction}
        style={{ padding: '0 14px', flexShrink: 0 }}
      >
        <Download size={15} />
        {canNativePrompt ? 'Install' : 'How'}
      </button>
      <button
        type="button"
        className="icon-btn"
        onClick={handleDismiss}
        aria-label="Dismiss install banner"
      >
        <X size={18} />
      </button>
    </div>
  );
};
