import React, { useEffect, useMemo, useState } from 'react';
import { Pencil } from 'lucide-react';
import { computeAvatarInitials, getAvatarFallbackColor } from '../../lib/dicebear';

export interface UserAvatarProps {
  displayName: string;
  avatarUrl?: string | null;
  size?: number;
  showEditBadge?: boolean;
  borderVariant?: 'default' | 'primary' | 'secondary';
  onClick?: () => void;
  ariaLabel?: string;
}

export const UserAvatar: React.FC<UserAvatarProps> = ({
  displayName,
  avatarUrl,
  size = 44,
  showEditBadge = false,
  borderVariant = 'default',
  onClick,
  ariaLabel,
}) => {
  const [imgFailed, setImgFailed] = useState(false);

  useEffect(() => {
    setImgFailed(false);
  }, [avatarUrl]);

  const initials = useMemo(() => computeAvatarInitials(displayName), [displayName]);
  const fallbackBg = useMemo(() => getAvatarFallbackColor(displayName), [displayName]);

  const borderColor =
    borderVariant === 'primary'
      ? 'var(--color-primary)'
      : borderVariant === 'secondary'
        ? 'var(--color-secondary)'
        : 'var(--color-outline-variant)';

  const hasImage = Boolean(avatarUrl && avatarUrl.trim().length > 0 && !imgFailed);
  const fontSize = Math.min(36, Math.max(11, Math.round(size * 0.36)));
  const badgeSize = Math.min(28, Math.max(18, Math.round(size * 0.36)));

  const content = (
    <span
      style={{
        position: 'relative',
        display: 'inline-flex',
        alignItems: 'center',
        justifyContent: 'center',
        width: size,
        height: size,
        flexShrink: 0,
      }}
    >
      <span
        style={{
          width: '100%',
          height: '100%',
          borderRadius: '50%',
          overflow: 'hidden',
          border: `1.5px solid ${borderColor}`,
          background: hasImage ? 'var(--color-surface-variant)' : fallbackBg,
          display: 'flex',
          alignItems: 'center',
          justifyContent: 'center',
        }}
      >
        {hasImage ? (
          <img
            src={avatarUrl ?? ''}
            alt={`${displayName} avatar`}
            onError={() => setImgFailed(true)}
            style={{
              width: '100%',
              height: '100%',
              objectFit: 'cover',
              display: 'block',
            }}
          />
        ) : (
          <span
            style={{
              color: '#FFFFFF',
              fontWeight: 700,
              fontSize,
              lineHeight: 1,
              userSelect: 'none',
            }}
          >
            {initials}
          </span>
        )}
      </span>

      {showEditBadge && (
        <span
          aria-hidden="true"
          style={{
            position: 'absolute',
            right: -1,
            bottom: -1,
            width: badgeSize,
            height: badgeSize,
            borderRadius: '50%',
            background: 'var(--color-primary)',
            color: 'var(--color-on-primary)',
            border: '1.5px solid var(--color-surface)',
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'center',
            boxShadow: 'var(--shadow-sm)',
          }}
        >
          <Pencil size={Math.max(10, Math.round(badgeSize * 0.52))} />
        </span>
      )}
    </span>
  );

  if (onClick) {
    return (
      <button
        type="button"
        onClick={onClick}
        aria-label={ariaLabel ?? `Customize ${displayName} avatar`}
        style={{
          border: 'none',
          background: 'transparent',
          padding: 0,
          borderRadius: '50%',
          display: 'inline-flex',
          alignItems: 'center',
          justifyContent: 'center',
          flexShrink: 0,
        }}
      >
        {content}
      </button>
    );
  }

  return content;
};
