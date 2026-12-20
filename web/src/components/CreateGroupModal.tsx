import React, { useEffect, useState } from 'react';
import { TimezonePickerField, SheetModal } from './ui';
import { getDeviceTimezone } from '../lib/worldCities';

export interface CreateGroupModalProps {
  open: boolean;
  defaultTimezone?: string | null;
  isLoading: boolean;
  onClose: () => void;
  onCreate: (payload: { name: string; timezone: string }) => Promise<void>;
}

export const CreateGroupModal: React.FC<CreateGroupModalProps> = ({
  open,
  defaultTimezone,
  isLoading,
  onClose,
  onCreate,
}) => {
  const initialTz = defaultTimezone?.trim() || getDeviceTimezone();
  const [name, setName] = useState('');
  const [timezone, setTimezone] = useState(initialTz);

  useEffect(() => {
    if (open) {
      setName('');
      setTimezone(defaultTimezone?.trim() || getDeviceTimezone());
    }
  }, [defaultTimezone, open]);

  const isValid = name.trim().length > 0 && timezone.trim().length > 0;

  const handleCreate = async (e?: React.FormEvent) => {
    e?.preventDefault();
    if (!isValid || isLoading) return;
    await onCreate({
      name: name.trim(),
      timezone: timezone.trim(),
    });
  };

  return (
    <SheetModal
      open={open}
      onClose={onClose}
      title="Start New Group"
      subtitle="Each member logs prayers using their own personal city and times"
      footer={
        <>
          <button type="button" className="btn btn-ghost" onClick={onClose} disabled={isLoading}>
            Cancel
          </button>
          <button
            type="button"
            className="btn btn-primary btn-pill"
            onClick={() => void handleCreate()}
            disabled={!isValid || isLoading}
          >
            {isLoading ? <span className="spinner spinner-sm" /> : null}
            Create Group
          </button>
        </>
      }
    >
      <form
        onSubmit={(e) => void handleCreate(e)}
        style={{ display: 'flex', flexDirection: 'column', gap: 14 }}
      >
        <label className="field">
          <span className="field-label">Group Name</span>
          <input
            type="text"
            className="input"
            value={name}
            onChange={(e) => setName(e.target.value)}
            placeholder="Family Salawat"
            autoFocus
          />
        </label>

        <TimezonePickerField
          label="Leaderboard Timezone (IANA)"
          hint="Determines monthly leaderboard calendar boundaries for this group."
          timezone={timezone}
          onTimezoneChange={setTimezone}
        />
      </form>
    </SheetModal>
  );
};
