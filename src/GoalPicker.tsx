import { useRef, useState, type PointerEvent } from "react";
import { ArrowRight, Keyboard, Timer } from "lucide-react";
import { GOAL_MAX, GOAL_MIN, GOAL_STEP, formatMinutes } from "./lib";

const hours = Array.from({ length: 25 }, (_, hour) => hour);
const minutes = Array.from({ length: 60 / GOAL_STEP }, (_, index) => index * GOAL_STEP);

function dialPoint(value: number, unit: "hours" | "minutes") {
  const inner = unit === "hours" && value > 12;
  const position = inner ? value - 13 : value;
  const count = unit === "minutes" ? 60 : inner ? 12 : 13;
  const angle = position / count * Math.PI * 2;
  const radius = inner ? 27 : 41;
  return { x: 50 + radius * Math.sin(angle), y: 50 - radius * Math.cos(angle) };
}

export default function GoalPicker({ goal, saving, onSave }: {
  goal: number;
  saving?: boolean;
  onSave: (minutes: number) => void;
}) {
  const dialog = useRef<HTMLDialogElement>(null);
  const dragMinute = useRef(0);
  const minutesTab = useRef<HTMLButtonElement>(null);
  const [unit, setUnit] = useState<"hours" | "minutes">("hours");
  const [typing, setTyping] = useState(false);
  const [hoursText, setHoursText] = useState("");
  const [minutesText, setMinutesText] = useState("");
  const hour = Number(hoursText);
  const minute = Number(minutesText);
  const total = hour * 60 + minute;
  const valid = hoursText !== "" && minutesText !== "" && minute < 60
    && total >= GOAL_MIN && total <= GOAL_MAX;
  const values = unit === "hours" ? hours : [...new Set([...minutes, minute])]
    .filter((value) => hour * 60 + value >= GOAL_MIN && hour * 60 + value <= GOAL_MAX && value < 60);
  const selected = unit === "hours" ? hour : minute;
  const point = dialPoint(selected, unit);

  const open = () => {
    setHoursText(String(Math.floor(goal / 60)));
    setMinutesText(String(goal % 60).padStart(2, "0"));
    setUnit("hours");
    setTyping(false);
    dialog.current?.showModal();
  };

  const select = (value: number, advance: boolean, currentMinute = minute) => {
    if (unit === "minutes") {
      setMinutesText(String(value).padStart(2, "0"));
      return;
    }
    const duration = Math.min(GOAL_MAX, Math.max(GOAL_MIN, value * 60 + currentMinute));
    setHoursText(String(Math.floor(duration / 60)));
    setMinutesText(String(duration % 60).padStart(2, "0"));
    if (advance) {
      setUnit("minutes");
      minutesTab.current?.focus();
    }
  };

  const selectAtPointer = (event: PointerEvent<HTMLDivElement>, advance = false) => {
    const bounds = event.currentTarget.getBoundingClientRect();
    const x = (event.clientX - bounds.left) / bounds.width * 100;
    const y = (event.clientY - bounds.top) / bounds.height * 100;
    const nearest = values.reduce((best, value) => {
      const distance = (candidate: number) => {
        const point = dialPoint(candidate, unit);
        return Math.hypot(point.x - x, point.y - y);
      };
      return distance(value) < distance(best) ? value : best;
    }, values[0]);
    select(nearest, advance, dragMinute.current);
  };

  return (
    <>
      <button type="button" className="goal-picker-trigger" disabled={saving} onClick={open}
        aria-haspopup="dialog" aria-label={`Edit daily goal, ${formatMinutes(goal)}`}>
        <strong>{formatMinutes(goal)}</strong><ArrowRight size={18} aria-hidden="true" />
      </button>
      <dialog className="goal-dialog" ref={dialog} aria-labelledby="goal-dialog-heading">
        <form className="goal-dialog-content" onSubmit={(event) => {
          event.preventDefault();
          if (!valid || saving) return;
          if (total !== goal) onSave(total);
          dialog.current?.close();
        }}>
          <div className="goal-dialog-heading">
            <h2 id="goal-dialog-heading">Set a daily goal</h2>
            <button type="button" className="icon-btn" aria-label={typing ? "Use dial" : "Enter duration with keyboard"}
              onClick={() => {
                if (typing && !valid) {
                  setHoursText(String(Math.floor(goal / 60)));
                  setMinutesText(String(goal % 60).padStart(2, "0"));
                }
                setTyping(!typing);
              }}>
              {typing ? <Timer size={19} aria-hidden="true" /> : <Keyboard size={19} aria-hidden="true" />}
            </button>
          </div>
          {typing ? (
            <div className="goal-dial-values">
              <label>Hours<input inputMode="numeric" value={hoursText} maxLength={2}
                onChange={(event) => setHoursText(event.target.value.replace(/\D/g, ""))} /></label>
              <label>Minutes<input inputMode="numeric" value={minutesText} maxLength={2}
                onChange={(event) => setMinutesText(event.target.value.replace(/\D/g, ""))} /></label>
            </div>
          ) : (
            <>
              <div className="goal-dial-values" role="group" aria-label="Select duration unit">
                <button type="button" aria-pressed={unit === "hours"} onClick={() => setUnit("hours")}>
                  <strong>{hoursText}</strong><span>Hours</span>
                </button>
                <button type="button" ref={minutesTab} aria-pressed={unit === "minutes"} onClick={() => setUnit("minutes")}>
                  <strong>{minutesText}</strong><span>Minutes</span>
                </button>
              </div>
              <div className="goal-dial" role="group" aria-label={`Choose ${unit}`}
                onPointerDown={(event) => {
                  if (event.button !== 0 || !event.isPrimary) return;
                  dragMinute.current = minute;
                  event.currentTarget.setPointerCapture(event.pointerId);
                  selectAtPointer(event);
                }}
                onPointerMove={(event) => {
                  if (event.currentTarget.hasPointerCapture(event.pointerId)) selectAtPointer(event);
                }}
                onPointerUp={(event) => {
                  if (event.currentTarget.hasPointerCapture(event.pointerId)) selectAtPointer(event, true);
                }}>
                <svg viewBox="0 0 100 100" aria-hidden="true">
                  <line x1="50" y1="50" x2={point.x} y2={point.y} />
                  <circle cx="50" cy="50" r="1.25" />
                </svg>
                {values.map((value) => {
                  const { x, y } = dialPoint(value, unit);
                  return <button type="button" key={value} style={{ left: `${x}%`, top: `${y}%` }}
                    aria-label={`${value} ${unit}`} aria-pressed={value === selected}
                    onClick={(event) => { if (event.detail === 0) select(value, true); }}>{value}</button>;
                })}
              </div>
            </>
          )}
          {!valid && <p className="goal-dialog-error" role="alert">Choose a duration from 30 minutes to 24 hours.</p>}
          <div className="goal-dialog-actions">
            <button type="button" className="btn btn-secondary" onClick={() => dialog.current?.close()}>Cancel</button>
            <button type="submit" className="btn btn-primary" disabled={!valid || saving}>Save goal</button>
          </div>
        </form>
      </dialog>
    </>
  );
}
