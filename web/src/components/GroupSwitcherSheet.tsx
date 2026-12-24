import React, { useEffect, useState } from 'react';
import { Check, Eye, Plus, UserPlus, Users } from 'lucide-react';
import { SheetModal } from './ui';
import { formatMemberRoleLabel, getRoleBadgeClass } from '../lib/spectatorMode';
import type { GroupSummaryDto } from '../types/api';

export interface GroupSwitcherSheetProps {
  open: boolean;
  groups: GroupSummaryDto[];
  activeGroupId: string | null;
  pendingInviteCode: string | null;
  isPureSpectator?: boolean;
  isLoading: boolean;
  onClose: () => void;
  onSelectGroup: (groupId: string) => Promise<void>;
  onOpenCreateGroup: () => void;
  onJoinInvite: (rawInput: string) => Promise<boolean>;
}

export const GroupSwitcherSheet: React.FC<GroupSwitcherSheetProps> = ({
  open,
  groups,
  activeGroupId,
  pendingInviteCode,
  isPureSpectator = false,
  isLoading,
  onClose,
  onSelectGroup,
  onOpenCreateGroup,
  onJoinInvite,
}) => {
  const [inviteInput, setInviteInput] = useState(pendingInviteCode ?? '');

  useEffect(() => {
    if (open) {
      setInviteInput(pendingInviteCode ?? '');
    }
  }, [open, pendingInviteCode]);

  const handleJoin = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!inviteInput.trim() || isLoading) return;
    const ok = await onJoinInvite(inviteInput);
    if (ok) {
      setInviteInput('');
      onClose();
    }
  };

  return (
    <SheetModal
      open={open}
      onClose={onClose}
      title="Switch Group"
      subtitle={
        groups.length === 1
          ? isPureSpectator
            ? '1 group · or join another with an invite'
            : '1 group · or create / join another'
          : `${groups.length} groups · choose a leaderboard to view`
      }
      size="lg"
    >
      <div style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
        {/* Group List */}
        <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
          <div
            style={{
              display: 'flex',
              alignItems: 'center',
              justifyContent: 'space-between',
              gap: 8,
            }}
          >
            <span className="field-label" style={{ display: 'inline-flex', alignItems: 'center', gap: 6 }}>
              <Users size={14} className="text-primary" aria-hidden="true" />
              Your Groups
            </span>
            {!isPureSpectator && (
              <button
                type="button"
                className="btn btn-tonal btn-sm btn-pill"
                disabled={isLoading}
                onClick={() => {
                  onClose();
                  onOpenCreateGroup();
                }}
              >
                <Plus size={15} />
                New Group
              </button>
            )}
          </div>

          <div className="switcher-group-list">
            {groups.map((group) => {
              const selected = group.id === activeGroupId;
              const memberLabel =
                group.member_count === 1 ? '1 member' : `${group.member_count} members`;
              const spectatorCount = group.spectator_count ?? 0;
              const spectatorLabel =
                spectatorCount > 0
                  ? ` · ${spectatorCount} ${spectatorCount === 1 ? 'spectator' : 'spectators'}`
                  : '';
              return (
                <button
                  key={group.id}
                  type="button"
                  className={`switcher-group-item ${selected ? 'switcher-group-item-active' : ''}`}
                  aria-current={selected ? 'true' : undefined}
                  disabled={isLoading}
                  onClick={async () => {
                    if (!selected) {
                      await onSelectGroup(group.id);
                    }
                    onClose();
                  }}
                >
                  <div style={{ minWidth: 0, flex: 1 }}>
                    <div
                      className="truncate"
                      style={{ fontWeight: 700, fontSize: 15.5, marginBottom: 2 }}
                    >
                      {group.name}
                    </div>
                    <div
                      style={{
                        fontSize: 12.5,
                        color: 'var(--color-on-surface-variant)',
                        lineHeight: 1.35,
                      }}
                    >
                      {memberLabel}
                      {spectatorLabel} • <span className="font-mono">{group.timezone}</span>
                    </div>
                  </div>

                  <div style={{ display: 'flex', alignItems: 'center', gap: 8, flexShrink: 0 }}>
                    <span
                      className={`badge ${getRoleBadgeClass(group.role)}`}
                      style={{ fontSize: 11.5 }}
                    >
                      {group.role === 'spectator' && <Eye size={11} aria-hidden="true" />}
                      {formatMemberRoleLabel(group.role)}
                    </span>
                    {selected && (
                      <Check size={18} className="text-primary" aria-label="Selected group" />
                    )}
                  </div>
                </button>
              );
            })}
          </div>
        </div>

        <hr className="ss-divider" />

        {/* Join via Invite Code / Link */}
        <form
          onSubmit={(e) => void handleJoin(e)}
          style={{ display: 'flex', flexDirection: 'column', gap: 10 }}
        >
          <div style={{ display: 'flex', alignItems: 'center', gap: 6, fontWeight: 700, fontSize: 14.5 }}>
            <UserPlus size={16} className="text-primary" aria-hidden="true" />
            <span>Join Another Group</span>
          </div>

          <div className="switcher-join-row">
            <input
              type="text"
              className="input"
              value={inviteInput}
              onChange={(e) => setInviteInput(e.target.value)}
              placeholder="Paste invite link or code"
              autoCapitalize="characters"
              autoCorrect="off"
              spellCheck={false}
              aria-label="Invite link or code"
            />
            <button
              type="submit"
              className="btn btn-primary btn-pill"
              disabled={!inviteInput.trim() || isLoading}
            >
              {isLoading ? <span className="spinner spinner-sm" /> : null}
              Join
            </button>
          </div>
        </form>

        {isPureSpectator && (
          <button
            type="button"
            className="btn btn-ghost btn-sm btn-full"
            disabled={isLoading}
            onClick={() => {
              onClose();
              onOpenCreateGroup();
            }}
          >
            <Plus size={15} />
            Create a new group instead
          </button>
        )}
      </div>
    </SheetModal>
  );
};
