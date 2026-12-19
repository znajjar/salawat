import React, { useEffect, useState } from 'react';
import { Copy, Download, PlusSquare, Share, Smartphone, Tablet } from 'lucide-react';
import {
  copyToClipboard,
  getPlatformInfo,
  subscribeNativeInstallPrompt,
  triggerNativeInstallPrompt,
} from '../../lib/platform';
import { SheetModal } from './SheetModal';

export interface InstallGuideModalProps {
  open: boolean;
  onClose: () => void;
  onNotify?: (message: string) => void;
}

export const InstallGuideModal: React.FC<InstallGuideModalProps> = ({
  open,
  onClose,
  onNotify,
}) => {
  const platform = getPlatformInfo();
  const [canPrompt, setCanPrompt] = useState(false);

  useEffect(() => {
    return subscribeNativeInstallPrompt(setCanPrompt);
  }, []);

  const handleNativeInstall = async () => {
    const outcome = await triggerNativeInstallPrompt();
    if (outcome === 'accepted') {
      onNotify?.('Salawat is being installed');
      onClose();
    }
  };

  const handleCopyUrl = async () => {
    const ok = await copyToClipboard(window.location.href);
    onNotify?.(ok ? 'Link copied — open in Safari to install' : 'Could not copy link');
  };

  return (
    <SheetModal
      open={open}
      onClose={onClose}
      title="Install Salawat"
      subtitle="Add Salawat to your Home Screen for a full-screen, offline-ready app experience."
      footer={
        <button type="button" className="btn btn-primary" onClick={onClose}>
          Got It
        </button>
      }
    >
      <div style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
        <div
          style={{
            display: 'flex',
            alignItems: 'center',
            gap: 12,
            padding: 12,
            borderRadius: 'var(--radius-md)',
            background: 'var(--color-surface-container-low)',
          }}
        >
          <img
            src="/icons/icon-192.png"
            alt="Salawat app icon"
            width={52}
            height={52}
            style={{ borderRadius: 12, flexShrink: 0 }}
          />
          <div>
            <div style={{ fontWeight: 700, fontSize: 16 }}>Salawat</div>
            <div className="field-hint">
              Instant launch · Native safe-area layout · Cached prayer schedules
            </div>
          </div>
        </div>

        {platform.isIOS && platform.isSafari ? (
          <div style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
            <div
              style={{
                display: 'flex',
                alignItems: 'center',
                gap: 8,
                fontWeight: 600,
                color: 'var(--color-primary)',
                fontSize: 14,
              }}
            >
              {platform.isIPad ? <Tablet size={18} /> : <Smartphone size={18} />}
              <span>
                {platform.isIPad ? 'iPadOS Safari Instructions' : 'iPhone Safari Instructions'}
              </span>
            </div>

            <ol
              style={{
                margin: 0,
                paddingLeft: 20,
                display: 'flex',
                flexDirection: 'column',
                gap: 12,
                fontSize: 14.5,
              }}
            >
              <li>
                Tap the{' '}
                <strong style={{ display: 'inline-flex', alignItems: 'center', gap: 4 }}>
                  <Share size={15} /> Share
                </strong>{' '}
                button in{' '}
                {platform.isIPad
                  ? 'the top-right toolbar next to the address bar.'
                  : 'the bottom Safari toolbar.'}
              </li>
              <li>
                Scroll down and tap{' '}
                <strong style={{ display: 'inline-flex', alignItems: 'center', gap: 4 }}>
                  <PlusSquare size={15} /> Add to Home Screen
                </strong>
                .
              </li>
              <li>
                Tap <strong>Add</strong> in the top-right corner, then open{' '}
                <strong>Salawat</strong> from your Home Screen.
              </li>
            </ol>

            <p className="field-hint" style={{ margin: 0 }}>
              Note: On iOS/iPadOS, Home Screen web apps keep their own secure sign-in session
              separate from Safari, so you will sign in once after opening from your Home Screen.
            </p>
          </div>
        ) : platform.isIOS && !platform.isSafari ? (
          <div style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
            <p style={{ margin: 0, fontSize: 14.5 }}>
              On {platform.isIPad ? 'iPadOS' : 'iOS'}, Apple requires opening this page in{' '}
              <strong>Safari</strong> to add Salawat to your Home Screen.
            </p>
            <button
              type="button"
              className="btn btn-tonal btn-full"
              onClick={handleCopyUrl}
            >
              <Copy size={17} />
              Copy Page Link for Safari
            </button>
          </div>
        ) : canPrompt ? (
          <div style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
            <p style={{ margin: 0, fontSize: 14.5 }}>
              Install Salawat directly to your device for quick access and offline schedule caching.
            </p>
            <button
              type="button"
              className="btn btn-primary btn-full"
              onClick={handleNativeInstall}
            >
              <Download size={18} />
              Install Salawat
            </button>
          </div>
        ) : (
          <p style={{ margin: 0, fontSize: 14.5 }}>
            Open your browser menu and select <strong>Install app</strong> or{' '}
            <strong>Add to Home Screen</strong> to install Salawat.
          </p>
        )}
      </div>
    </SheetModal>
  );
};
