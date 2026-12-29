import React, { useEffect, useState } from 'react';
import { Download, Share, X } from 'lucide-react';
import {
  dismissInstallPromptBanner,
  getPlatformInfo,
  getPwaInstallStatus,
  subscribePwaInstallStatus,
  triggerNativeInstallPrompt,
  type PwaInstallStatus,
} from '../../lib/platform';
import './InstallPrompt.css';

export interface InstallBannerProps {
  onOpenGuide: () => void;
  onNotify?: (message: string, kind?: 'info' | 'error') => void;
  compactCopy?: boolean;
}

export const InstallBanner: React.FC<InstallBannerProps> = ({
  onOpenGuide,
  onNotify,
  compactCopy = false,
}) => {
  const platform = getPlatformInfo();
  const [status, setStatus] = useState<PwaInstallStatus>(() => getPwaInstallStatus());

  useEffect(() => subscribePwaInstallStatus(setStatus), []);

  if (!status.shouldShowBanner) return null;

  const isNative = status.hasNativePrompt;
  const title = isNative ? 'Install Salawat' : 'Add Salawat to Home Screen';
  const subtitle = isNative
    ? compactCopy
      ? 'One-tap Home Screen access for quick family updates.'
      : 'One-tap Home Screen access & offline prayer schedules.'
    : platform.isIPad
      ? 'Keep prayer times & streaks one tap away on your iPad.'
      : 'Keep prayer times & streaks one tap away on your iPhone.';

  const handleAction = async () => {
    if (isNative) {
      const outcome = await triggerNativeInstallPrompt();
      if (outcome === 'accepted') {
        onNotify?.('Salawat is being installed');
      } else if (outcome === 'error') {
        onNotify?.('Install dialog could not open — try browser menu → Install app', 'error');
      }
      return;
    }
    onOpenGuide();
  };

  const handleDismiss = () => {
    dismissInstallPromptBanner();
  };

  return (
    <div className="pwa-banner-wrap" role="region" aria-label="Install Salawat app">
      <div className="pwa-banner">
        <div className="pwa-banner-main">
          <span className="pwa-banner-mark" aria-hidden="true">
            <img src="/icons/icon-192.png" alt="" width={40} height={40} />
          </span>
          <div className="pwa-banner-copy">
            <div className="pwa-banner-title">{title}</div>
            <div className="pwa-banner-sub">{subtitle}</div>
          </div>
        </div>
        <div className="pwa-banner-actions">
          <button
            type="button"
            className="btn btn-primary btn-sm btn-pill pwa-banner-cta"
            onClick={() => void handleAction()}
          >
            {isNative ? (
              <>
                <Download size={15} aria-hidden="true" />
                Install
              </>
            ) : (
              <>
                <Share size={15} aria-hidden="true" />
                How to install
              </>
            )}
          </button>
          <button
            type="button"
            className="icon-btn pwa-banner-close"
            onClick={handleDismiss}
            aria-label="Dismiss install banner"
            title="Dismiss"
          >
            <X size={18} aria-hidden="true" />
          </button>
        </div>
      </div>
    </div>
  );
};
