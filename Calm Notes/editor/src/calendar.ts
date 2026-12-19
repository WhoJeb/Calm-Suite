// The calendar view of a database (spec §2 views `type: "calendar"`, §7 `date_property`).
//
// Framework-free on purpose: the Mac (Svelte) mounts it into a <div>, and the
// Android WebView can load the same code from the IIFE bundle — one calendar,
// two apps. The host turns its rows into `CalendarItem`s (title + the days of
// the view's date property) and gets callbacks back; this file never touches
// rows, patches or sync.
//
// Month view: whole Monday-first weeks, a row's chip on every day it spans.
// Week view: the seven days of one week as tall columns, nothing hidden.
// Drag a chip to another day to move the row (a multi-day row keeps its
// length). Click a chip to open the row; double-click an empty part of a day
// to make a row on it.
//
// Dragging uses pointer events, not HTML5 drag-and-drop: they work the same
// with a mouse, a trackpad and a finger (Android), and in browser tests.
// A press only becomes a drag after the pointer moves 4px, so a click is
// still a click.
//
// Meridian look: hairline grid, Inter day numbers, today in a peach dot, chips
// with the row's colour as a left bar. Colours are the --calm-* variables (views.css).

import "./views.css";
import { addDays, addMonths, daysBetween, monthGrid, monthLabel, weekDays, WEEKDAYS, MONTHS } from "./dates";

export interface CalendarItem {
  id: string;
  title: string;
  /** First day, "YYYY-MM-DD". */
  start: string;
  /** Last day (inclusive), or null for a single day. */
  end?: string | null;
  /** Shown before the title (e.g. "09:30"). */
  time?: string | null;
  /** A small mark before the title, e.g. the status glyph "◆". */
  glyph?: string | null;
  /** Written by Ada and not yet reviewed: a small "a" badge. */
  ada?: boolean;
  /** A CSS colour for the chip's left bar (e.g. the row's project); else the accent. */
  colour?: string | null;
}

export type CalendarMode = "month" | "week";

export interface CalendarOptions {
  items: CalendarItem[];
  /** The device's local date, "YYYY-MM-DD" (spec §7: "today" uses the device's zone). */
  today: string;
  mode?: CalendarMode;
  /** A day inside the month/week to show first (default: today). */
  anchor?: string;
  /** Smaller cells, for a linked view inside a page. */
  compact?: boolean;
  /** Theme for the --calm-* colours when no host sets them. */
  theme?: "light" | "dark";
  /** A chip was dropped on another day: the row's new first and last day. */
  onMove?(id: string, start: string, end: string | null): void;
  onOpen?(id: string): void;
  /** Double-click on a day: make a row there. */
  onCreate?(day: string): void;
  /** The person switched month/week or moved the anchor (hosts may remember it). */
  onNavigate?(mode: CalendarMode, anchor: string): void;
}

export interface ViewHandle<O> {
  update(opts: Partial<O>): void;
  destroy(): void;
  /** The root element (tests). */
  readonly el: HTMLElement;
}

function h<K extends keyof HTMLElementTagNameMap>(tag: K, cls?: string, text?: string): HTMLElementTagNameMap[K] {
  const e = document.createElement(tag);
  if (cls) e.className = cls;
  if (text !== undefined) e.textContent = text;
  return e;
}

/** How many chips a month cell shows before "+N more". */
const MONTH_CHIPS = 4;
const DRAG_THRESHOLD = 4;

export function createCalendarView(host: HTMLElement, initial: CalendarOptions): ViewHandle<CalendarOptions> {
  let opts: CalendarOptions = { mode: "month", ...initial };
  let mode: CalendarMode = opts.mode ?? "month";
  let anchor = opts.anchor ?? opts.today;
  const root = h("div", "calm-dbview calm-cal");
  host.append(root);

  // ---- drag state ----
  let drag: {
    item: CalendarItem;
    fromDay: string; // the cell the chip was grabbed in (a multi-day chip shows in several)
    x: number;
    y: number;
    pointerId: number;
    chip: HTMLElement;
    ghost: HTMLElement | null;
    over: HTMLElement | null;
  } | null = null;

  function itemsOn(day: string): CalendarItem[] {
    return opts.items.filter((it) => it.start <= day && (it.end && it.end > it.start ? it.end : it.start) >= day);
  }

  function navigate(nextMode: CalendarMode, nextAnchor: string) {
    mode = nextMode;
    anchor = nextAnchor;
    render();
    opts.onNavigate?.(mode, anchor);
  }

  function header(): HTMLElement {
    const bar = h("div", "calm-cal-bar");
    const step = (n: number) => (mode === "month" ? addMonths(anchor, n) : addDays(anchor, 7 * n));
    const prev = h("button", "calm-vbtn", "‹");
    prev.title = mode === "month" ? "Previous month" : "Previous week";
    prev.onclick = () => navigate(mode, step(-1));
    const next = h("button", "calm-vbtn", "›");
    next.title = mode === "month" ? "Next month" : "Next week";
    next.onclick = () => navigate(mode, step(1));
    const days = weekDays(anchor);
    const label =
      mode === "month"
        ? monthLabel(anchor)
        : `${Number(days[0].slice(8))} ${MONTHS[Number(days[0].slice(5, 7)) - 1]} – ${Number(days[6].slice(8))} ${MONTHS[Number(days[6].slice(5, 7)) - 1]} ${days[6].slice(0, 4)}`;
    const title = h("span", "calm-cal-title", label);
    const todayBtn = h("button", "calm-vbtn calm-vbtn-text", "today");
    todayBtn.onclick = () => navigate(mode, opts.today);
    const seg = h("span", "calm-seg");
    for (const m of ["month", "week"] as CalendarMode[]) {
      const b = h("button", m === mode ? "on" : "", m);
      b.onclick = () => navigate(m, anchor);
      seg.append(b);
    }
    bar.append(prev, next, title, todayBtn, h("span", "calm-spacer"), seg);
    return bar;
  }

  function chip(it: CalendarItem, day: string): HTMLElement {
    const c = h("div", "calm-cal-chip");
    c.dataset.id = it.id;
    c.tabIndex = 0;
    if (it.colour) c.style.setProperty("--c", it.colour);
    const multi = !!it.end && it.end > it.start;
    if (multi && day > it.start) c.classList.add("is-cont"); // continues from yesterday
    if (multi && day < it.end!) c.classList.add("is-more"); // continues tomorrow
    if (it.glyph) c.append(h("span", "calm-cal-glyph", it.glyph));
    if (it.time && day === it.start) c.append(h("span", "calm-cal-time", it.time));
    c.append(h("span", "calm-cal-name", it.title || "Untitled"));
    if (it.ada) c.append(h("span", "calm-ada-badge", "a"));
    c.title = it.title || "Untitled";
    c.addEventListener("pointerdown", (e) => startPress(e, it, day, c));
    c.addEventListener("keydown", (e) => {
      if (e.key === "Enter") opts.onOpen?.(it.id);
    });
    return c;
  }

  function cell(day: string, inMonth: boolean, full: boolean): HTMLElement {
    const c = h("div", "calm-cal-day");
    c.dataset.day = day;
    if (!inMonth) c.classList.add("is-out");
    if (day === opts.today) c.classList.add("is-today");
    const head = h("div", "calm-cal-num");
    const num = h("span", "calm-cal-n", String(Number(day.slice(8))));
    head.append(num);
    if (day.slice(8) === "01" && mode === "month") head.prepend(h("span", "calm-cal-mon", MONTHS[Number(day.slice(5, 7)) - 1]));
    c.append(head);
    const list = itemsOn(day);
    const shown = full ? list : list.slice(0, MONTH_CHIPS);
    for (const it of shown) c.append(chip(it, day));
    if (list.length > shown.length) {
      const more = h("button", "calm-cal-more", `+${list.length - shown.length} more`);
      more.onclick = () => navigate("week", day);
      c.append(more);
    }
    c.addEventListener("dblclick", (e) => {
      if ((e.target as HTMLElement).closest(".calm-cal-chip, button")) return;
      opts.onCreate?.(day);
    });
    return c;
  }

  function render() {
    root.className = `calm-dbview calm-cal calm-theme-${opts.theme ?? "light"} is-${mode}${opts.compact ? " is-compact" : ""}`;
    root.replaceChildren(header());
    const head = h("div", "calm-cal-week calm-cal-wkhead");
    const days = mode === "month" ? monthGrid(anchor) : weekDays(anchor);
    for (let i = 0; i < 7; i++) {
      const wd = h("div", "calm-cal-wd", WEEKDAYS[i]);
      if (mode === "week") {
        const d = days[i];
        wd.textContent = `${WEEKDAYS[i]} ${Number(d.slice(8))}`;
        if (d === opts.today) wd.classList.add("is-today");
      }
      head.append(wd);
    }
    root.append(head);
    const grid = h("div", "calm-cal-grid");
    const month = anchor.slice(0, 7);
    for (let w = 0; w < days.length / 7; w++) {
      const row = h("div", "calm-cal-week");
      for (let i = 0; i < 7; i++) {
        const day = days[w * 7 + i];
        row.append(cell(day, mode === "week" || day.slice(0, 7) === month, mode === "week"));
      }
      grid.append(row);
    }
    root.append(grid);
  }

  // ---- pointer drag ----
  function startPress(e: PointerEvent, item: CalendarItem, day: string, chipEl: HTMLElement) {
    if (e.button !== 0) return;
    e.preventDefault();
    drag = { item, fromDay: day, x: e.clientX, y: e.clientY, pointerId: e.pointerId, chip: chipEl, ghost: null, over: null };
    window.addEventListener("pointermove", onMove);
    window.addEventListener("pointerup", onUp);
    window.addEventListener("pointercancel", onCancel);
  }

  function dayUnder(x: number, y: number): HTMLElement | null {
    const hit = document.elementFromPoint(x, y) as HTMLElement | null;
    const c = hit?.closest<HTMLElement>(".calm-cal-day");
    return c && root.contains(c) ? c : null;
  }

  function onMove(e: PointerEvent) {
    if (!drag || e.pointerId !== drag.pointerId) return;
    if (!drag.ghost) {
      if (Math.hypot(e.clientX - drag.x, e.clientY - drag.y) < DRAG_THRESHOLD) return;
      // Became a drag: a copy of the chip follows the pointer.
      const r = drag.chip.getBoundingClientRect();
      drag.ghost = drag.chip.cloneNode(true) as HTMLElement;
      drag.ghost.classList.add("calm-cal-ghost");
      drag.ghost.style.width = `${r.width}px`;
      root.append(drag.ghost);
      root.classList.add("is-dragging");
      for (const c of root.querySelectorAll<HTMLElement>(`.calm-cal-chip[data-id="${CSS.escape(drag.item.id)}"]`)) c.classList.add("is-drag-source");
    }
    const rr = root.getBoundingClientRect();
    drag.ghost.style.left = `${e.clientX - rr.left + 8}px`;
    drag.ghost.style.top = `${e.clientY - rr.top + 4}px`;
    const over = dayUnder(e.clientX, e.clientY);
    if (over !== drag.over) {
      drag.over?.classList.remove("is-drop");
      over?.classList.add("is-drop");
      drag.over = over;
    }
  }

  function finish() {
    window.removeEventListener("pointermove", onMove);
    window.removeEventListener("pointerup", onUp);
    window.removeEventListener("pointercancel", onCancel);
    root.classList.remove("is-dragging");
    drag = null;
  }

  function onCancel() {
    finish();
    render();
  }

  function onUp(e: PointerEvent) {
    if (!drag || e.pointerId !== drag.pointerId) return;
    const d = drag;
    if (!d.ghost) {
      finish();
      opts.onOpen?.(d.item.id);
      return;
    }
    const target = d.over?.dataset.day;
    finish();
    if (target && target !== d.fromDay) {
      const shift = daysBetween(d.fromDay, target);
      const start = addDays(d.item.start, shift);
      const end = d.item.end && d.item.end > d.item.start ? addDays(d.item.end, shift) : null;
      // Show the move at once; the host's update() (after saving) confirms it.
      opts.items = opts.items.map((it) => (it.id === d.item.id ? { ...it, start, end } : it));
      render();
      opts.onMove?.(d.item.id, start, end);
    } else {
      render();
    }
  }

  render();

  return {
    el: root,
    update(next) {
      opts = { ...opts, ...next };
      if (next.mode) mode = next.mode;
      if (next.anchor) anchor = next.anchor;
      if (!drag) render(); // never redraw under a drag in progress
    },
    destroy() {
      finish();
      root.remove();
    },
  };
}
