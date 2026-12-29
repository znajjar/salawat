import React, { useEffect, useState } from 'react';
import { Copy, Download, PlusSquare, Share, Smartphone } from 'lucide-react';
import {
  copyToClipboard,
  getPlatformInfo,
  getPwaInstallStatus,
  subscribePwaInstallStatus,
  triggerNativeInstallPrompt,
  type PwaInstallStatus,
} from '../../lib/platform';
import { SheetModal } from './SheetModal';
import './InstallPrompt.css';

export interface InstallGuideModalProps {
  open: boolean;
  onClose: () => void;
  onNotify?: (message: string, kind?: 'info' | 'error') => void;
}

export const InstallGuideModal: React.FC<InstallGuideModalProps> = ({
  open,
  onClose,
  onNotify,
}) => {
  const platform = getPlatformInfo();
  const [status, setStatus] = useState<PwaInstallStatus>(() => getPwaInstallStatus());

  useEffect(() => subscribePwaInstallStatus(setStatus), []);

  const shareUrl =
    typeof window !== 'undefined' ? `${window.location.origin}/` : 'https://salawat.znajjar.dev/';
  const displayHost =
    typeof window !== 'undefined' && window.location.host
      ? window.location.host
      : 'salawat.znajjar.dev';

  const handleNativeInstall = async () => {
    const outcome = await triggerNativeInstallPrompt();
    if (outcome === 'accepted') {
      onNotify?.('Salawat is being installed');
      onClose();
    } else if (outcome === 'error') {
      onNotify?.('Install dialog could not open — try browser menu → Install app', 'error');
    }
  };

  const handleCopyUrl = async () => {
    const ok = await copyToClipboard(shareUrl);
    onNotify?.(
      ok ? 'Link copied — paste it into Safari!' : 'Could not copy link',
      ok ? 'info' : 'error'
    );
  };

  const modalTitle = status.isIOS
    ? platform.isIPad
      ? 'Install on iPad'
      : 'Install on iPhone & iPad'
    : 'Install Salawat';

  return (
    <SheetModal
      open={open}
      onClose={onClose}
      title={modalTitle}
      subtitle="Add Salawat to your Home Screen for a full-screen, offline-ready app experience."
      footer={
        <button type="button" className="btn btn-primary btn-pill" onClick={onClose}>
          Got It
        </button>
      }
    >
      <div className="ios-install-guide">
        <div className="ios-install-app-card">
          <img src="/icons/icon-192.png" alt="Salawat app icon" width={48} height={48} />
          <div style={{ minWidth: 0 }}>
            <div style={{ fontWeight: 700, fontSize: 16 }}>Salawat</div>
            <div className="field-hint">
              Instant launch · Native safe-area layout · Cached prayer schedules
            </div>
          </div>
        </div>

        {status.isIOSSafari ? (
          <>
            <ol className="ios-install-steps">
              <li className="ios-install-step">
                <span className="ios-step-num" aria-hidden="true">
                  1
                </span>
                <span className="ios-glyph-pill ios-glyph-share" aria-hidden="true">
                  <Share size={20} />
                </span>
                <div className="ios-step-copy">
                  <strong>Tap Share in Safari&apos;s toolbar</strong>
                  <span>
                    {platform.isIPad
                      ? 'Look for the square with an upward arrow in the top-right toolbar next to the address bar.'
                      : 'Look for the square with an upward arrow at the bottom of your screen (or top bar on iPad).'}
                  </span>
                </div>
              </li>

              <li className="ios-install-step">
                <span className="ios-step-num" aria-hidden="true">
                  2
                </span>
                <span className="ios-glyph-pill ios-glyph-plus" aria-hidden="true">
                  <PlusSquare size={20} />
                </span>
                <div className="ios-step-copy">
                  <strong>Scroll and tap “Add to Home Screen”, then “Add”</strong>
                  <span>
                    Salawat will appear right alongside your apps — full-screen with cached prayer
                    schedules.
                  </span>
                </div>
              </li>
            </ol>

            <p className="field-hint" style={{ margin: 0 }}>
              Note: On iOS/iPadOS, Home Screen web apps keep their own secure sign-in session
              separate from Safari, so you will sign in once after opening from your Home Screen.
            </p>
          </>
        ) : status.isIOS && !status.isIOSSafari ? (
          <>
            <div className="ios-install-callout" role="note">
              <Smartphone size={18} aria-hidden="true" />
              <span>
                Open <strong>{displayHost}</strong> in <strong>Safari</strong> first —{' '}
                {platform.isIPad ? 'iPadOS' : 'iOS'} only allows Home Screen app installation from
                Safari.
              </span>
            </div>

            <ol className="ios-install-steps">
              <li className="ios-install-step">
                <span className="ios-step-num" aria-hidden="true">
                  1
                </span>
                <div className="ios-step-copy">
                  <strong>Copy the Salawat link &amp; open it in Safari</strong>
                  <div className="ios-url-bar">
                    <code className="font-mono">{shareUrl}</code>
                    <button
                      type="button"
                      className="btn btn-primary btn-pill ios-url-copy-btn"
                      onClick={() => void handleCopyUrl()}
                    >
                      <Copy size={13} aria-hidden="true" />
                      Copy URL
                    </button>
                  </div>
                </div>
              </li>

              <li className="ios-install-step">
                <span className="ios-step-num" aria-hidden="true">
                  2
                </span>
                <span className="ios-glyph-pill ios-glyph-share" aria-hidden="true">
                  <Share size={20} />
                </span>
                <div className="ios-step-copy">
                  <strong>In Safari, tap Share → “Add to Home Screen”</strong>
                  <span>
                    Look for the <PlusSquare size={14} className="ios-inline-ico" aria-hidden="true" />
                    <strong>Add to Home Screen</strong> row in Safari&apos;s Share sheet, then tap{' '}
                    <strong>Add</strong>.
                  </span>
                </div>
              </li>
            </ol>
          </>
        ) : status.hasNativePrompt ? (
          <div style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
            <p style={{ margin: 0, fontSize: 14.5 }}>
              Install Salawat directly to your device for quick access and offline schedule caching.
            </p>
            <button
              type="button"
              className="btn btn-primary btn-pill btn-full"
              onClick={() => void handleNativeInstall()}
            >
              <Download size={18} aria-hidden="true" />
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
