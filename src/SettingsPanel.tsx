import { useState } from "react";
import { Bell, ChevronDown, LogOut, Moon, Target } from "lucide-react";
import { Button, Card, ScreenHeader } from "./ui";
import GoalPicker from "./GoalPicker";
import "./settings.css";

type Props = {
  dark: boolean;
  setDark: (value: boolean) => void;
  notifications: boolean;
  setNotifications: (value: boolean) => void;
  goal: number;
  setGoal: (minutes: number) => void;
  onReset: () => void;
  onLogout?: () => void;
  apiError?: string | null;
  saving?: boolean;
  signingOut?: boolean;
  signOutError?: string | null;
};

function Toggle({ checked, disabled, onChange, label }: {
  checked: boolean;
  disabled?: boolean;
  onChange: () => void;
  label: string;
}) {
  return (
    <button type="button" className="preference-switch" role="switch"
      aria-checked={checked} aria-label={label} disabled={disabled} onClick={onChange}>
      <span aria-hidden="true"><i /></span>
    </button>
  );
}

export default function SettingsPanel({
  dark, setDark, notifications, setNotifications, goal, setGoal, onReset, onLogout, apiError, saving, signingOut, signOutError,
}: Props) {
  const [resetDone, setResetDone] = useState(false);
  const [resetConfirm, setResetConfirm] = useState(false);
  return (
    <div className="screen settings-screen">
      <ScreenHeader title="Settings" />

      <Card className="settings-goal">
        <div className="settings-goal-heading">
          <span className="row-icon teal"><Target size={20} aria-hidden="true" /></span>
          <div>
            <h2 id="settings-goal">Daily screen-time goal</h2>
            <p>Choose how much screen time to aim for each day.</p>
          </div>
        </div>
        <GoalPicker goal={goal} saving={saving} onSave={setGoal} />
      </Card>

      <Card className="settings-preferences">
        <h2>Preferences</h2>
        <div className="preference-row">
          <span className="row-icon blue"><Moon size={18} aria-hidden="true" /></span>
          <strong>Dark mode</strong>
          <Toggle checked={dark} disabled={saving} onChange={() => setDark(!dark)} label="Dark mode" />
        </div>
        <div className="preference-row">
          <span className="row-icon blue"><Bell size={18} aria-hidden="true" /></span>
          <strong>Notifications</strong>
          <Toggle checked={notifications} disabled={saving} onChange={() => setNotifications(!notifications)} label="Notifications" />
        </div>
      </Card>

      <div className="settings-feedback" aria-live="polite">
        {saving && <p>Saving settings...</p>}
        {resetDone && <p>Local demo data reset.</p>}
      </div>
      {apiError && <div className="notice notice-error" role="alert">{apiError}</div>}

      <Card className="settings-account">
        <h2>Account</h2>
        {signOutError && <p className="notice notice-error" role="alert">{signOutError}</p>}
        {onLogout && <Button variant="secondary" block icon={<LogOut size={17} aria-hidden="true" />} disabled={signingOut} onClick={onLogout}>
          {signingOut ? "Signing out…" : "Sign out"}
        </Button>}
      </Card>

      <details className="settings-demo" onToggle={(event) => {
        if (!event.currentTarget.open) setResetConfirm(false);
      }}>
        <summary>Demo data <ChevronDown size={16} aria-hidden="true" /></summary>
        <p>Reset sample stats, groups, and preferences on this device.</p>
        {resetConfirm ? (
          <div className="settings-demo-actions">
            <Button variant="danger" onClick={() => { onReset(); setResetConfirm(false); setResetDone(true); }}>
              Confirm reset
            </Button>
            <Button variant="secondary" onClick={() => setResetConfirm(false)}>Cancel</Button>
          </div>
        ) : (
          <Button variant="secondary" onClick={() => { setResetDone(false); setResetConfirm(true); }}>Reset demo data</Button>
        )}
      </details>
    </div>
  );
}
