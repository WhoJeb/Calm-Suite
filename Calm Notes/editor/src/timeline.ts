// The timeline (Gantt) view of a database (spec §2 `type: "timeline"`, §7
// `date_property`, `end_property`, `timeline_scale`).
//
// Like calendar.ts it is framework-free so the Mac and the Android WebView
// share it. The host gives one `TimelineItem` per row (title + first/last
// day) and gets back what the person did:
//   - drag a bar          → the row moves (start and end shift together);
//   - drag a bar's edge   → the start or the end changes (a resize);
//   - click an empty track → a row without dates gets a one-day bar there;
//   - click a bar / title  → open the row;
//   - day / week / month   → the scale (hosts save it as `timeline_scale`).
//
// How the picture is made: one horizontal axis of days. Each scale is just a
// different number of pixels per day (PX_PER_DAY), so a bar's left edge is
// `days since the range start × px per day` and its width is `days long × px
// per day` — the same sum at every scale. A drag converts pixels back into
// whole days by dividing and rounding.
//
// Meridian look: hairline grid, Inter dates, bars tinted with the row's colour
// (peach when it has none), a peach "today" line.

import "./views.css";
import { addDays, addMonths, daysBetween, monthStart, weekStart, MONTHS, WEEKDAYS, weekday } from "./dates";
import type { ViewHandle } from "./calendar";

export interface TimelineItem {
  id: string;
  title: string;
  /** First day "YYYY-MM-DD", or null: the row has no date yet. */
  start: string | null;
  /** Last day (inclusive); null = same as start. */
  end: string | null;
  glyph?: string | null;
  ada?: boolean;
  /** A CSS colour for the bar (e.g. the row's project); else the accent. */
  colour?: string | null;
}

export type TimelineScale = "day" | "week" | "month";

export interface TimelineOptions {
  items: TimelineItem[];
  today: string;
  scale?: TimelineScale;
  anchor?: string;
  compact?: boolean;
  theme?: "light" | "dark";
  /** A bar was moved or resized (or a dateless row placed): its new first and last day. */
  onChange?(id: string, start: string, end: string): void;
  onOpen?(id: string): void;
  onScale?(scale: TimelineScale): void;
}

/** Pixels per day at each scale. */
export const PX_PER_DAY: Record<TimelineScale, number> = { day: 36, week: 14, month: 4 };

/** The first and last day drawn for a scale around `anchor`. */
export function timelineRange(scale: TimelineScale, anchor: string): { from: string; to: string } {
  if (scale === "day") {
    const from = addDays(weekStart(anchor), -7);
    return { from, to: addDays(from, 7 * 7 - 1) }; // 7 weeks
  }
  if (scale === "week") {
    const from = addDays(weekStart(anchor), -14);
    return { from, to: addDays(from, 7 * 26 - 1) }; // 26 weeks
  }
  const from = addMonths(monthStart(anchor), -1);
  return { from, to: addDays(addMonths(from, 13), -1) }; // 13 months
}

/** Where a bar sits, in pixels from the range start. */
export function barGeometry(item: { start: string; end: string | null }, from: string, scale: TimelineScale): { left: number; width: number } {
  const ppd = PX_PER_DAY[scale];
  const end = item.end && item.end > item.start ? item.end : item.start;
  return { left: daysBetween(from, item.start) * ppd, width: (daysBetween(item.start, end) + 1) * ppd };
}

/** A drag of `dx` pixels on a bar, as new days. `edge`: which part was grabbed. */
export function dragResult(item: { start: string; end: string | null }, edge: "move" | "start" | "end", dx: number, scale: TimelineScale): { start: string; end: string } {
  const shift = Math.round(dx / PX_PER_DAY[scale]);
  const start = item.start;
  const end = item.end && item.end > item.start ? item.end : item.start;
  if (edge === "move") return { start: addDays(start, shift), end: addDays(end, shift) };
  if (edge === "start") {
    const s = addDays(start, shift);
    return { start: s > end ? end : s, end }; // a bar is never shorter than one day
  }
  const e = addDays(end, shift);
  return { start, end: e < start ? start : e };
}

function h<K extends keyof HTMLElementTagNameMap>(tag: K, cls?: string, text?: string): HTMLElementTagNameMap[K] {
  const e = document.createElement(tag);
  if (cls) e.className = cls;
  if (text !== undefined) e.textContent = text;
  return e;
}

const DRAG_THRESHOLD = 3;

export function createTimelineView(host: HTMLElement, initial: TimelineOptions): ViewHandle<TimelineOptions> {
  let opts: TimelineOptions = { ...initial };
  let scale: TimelineScale = opts.scale ?? "week";
  let anchor = opts.anchor ?? opts.today;
  const root = h("div", "calm-dbview calm-tl");
  host.append(root);
  let scroller: HTMLElement | null = null;
  let scrollLeft: number | null = null; // kept across redraws so a drag doesn't jump the view

  let drag: {
    item: TimelineItem & { start: string };
    edge: "move" | "start" | "end";
    x: number;
    pointerId: number;
    bar: HTMLElement;
    moved: boolean;
    from: string;
  } | null = null;

  function setScale(s: TimelineScale) {
    scale = s;
    scrollLeft = null; // a new scale: scroll to today again
    render();
    opts.onScale?.(s);
  }

  function header(): HTMLElement {
    const bar = h("div", "calm-cal-bar");
    const step = (n: number) => (scale === "day" ? addDays(anchor, 7 * n) : scale === "week" ? addDays(anchor, 28 * n) : addMonths(anchor, 3 * n));
    const prev = h("button", "calm-vbtn", "‹");
    prev.title = "Earlier";
    prev.onclick = () => {
      anchor = step(-1);
      scrollLeft = null;
      render();
    };
    const next = h("button", "calm-vbtn", "›");
    next.title = "Later";
    next.onclick = () => {
      anchor = step(1);
      scrollLeft = null;
      render();
    };
    const todayBtn = h("button", "calm-vbtn calm-vbtn-text", "today");
    todayBtn.onclick = () => {
      anchor = opts.today;
      scrollLeft = null;
      render();
    };
    const { from, to } = timelineRange(scale, anchor);
    const label = h("span", "calm-cal-title", `${Number(from.slice(8))} ${MONTHS[Number(from.slice(5, 7)) - 1]} ${from.slice(0, 4)} – ${Number(to.slice(8))} ${MONTHS[Number(to.slice(5, 7)) - 1]} ${to.slice(0, 4)}`);
    const seg = h("span", "calm-seg");
    for (const s of ["day", "week", "month"] as TimelineScale[]) {
      const b = h("button", s === scale ? "on" : "", s);
      b.onclick = () => setScale(s);
      seg.append(b);
    }
    bar.append(prev, next, label, todayBtn, h("span", "calm-spacer"), seg);
    return bar;
  }

  /** The two header rows (coarse labels on top, fine ticks below) and the vertical grid lines. */
  function axis(from: string, to: string): { head: HTMLElement; lines: HTMLElement } {
    const ppd = PX_PER_DAY[scale];
    const head = h("div", "calm-tl-axis");
    const top = h("div", "calm-tl-axis-top");
    const bottom = h("div", "calm-tl-axis-bottom");
    const lines = h("div", "calm-tl-lines");
    const total = daysBetween(from, to) + 1;
    const place = (e: HTMLElement, day: string, days: number) => {
      e.style.left = `${daysBetween(from, day) * ppd}px`;
      e.style.width = `${days * ppd}px`;
    };
    // Coarse row: months (day/week scale) or years (month scale).
    for (let d = from; d <= to; ) {
      const next = scale === "month" ? `${Number(d.slice(0, 4)) + 1}-01-01` : addMonths(monthStart(d), 1);
      const end = next > to ? addDays(to, 1) : next;
      const lab = h("span", "calm-tl-tick");
      lab.append(h("span", "calm-tl-tick-s", scale === "month" ? d.slice(0, 4) : `${MONTHS[Number(d.slice(5, 7)) - 1]} ${d.slice(0, 4)}`));
      place(lab, d, daysBetween(d, end));
      top.append(lab);
      d = end;
    }
    // Fine row + grid lines.
    for (let i = 0; i < total; i++) {
      const day = addDays(from, i);
      let label: string | null = null;
      let line = false;
      if (scale === "day") {
        label = `${WEEKDAYS[weekday(day)][0]} ${Number(day.slice(8))}`;
        line = true;
        if (weekday(day) >= 5) {
          const we = h("div", "calm-tl-weekend");
          place(we, day, 1);
          lines.append(we);
        }
      } else if (scale === "week" && weekday(day) === 0) {
        label = String(Number(day.slice(8)));
        line = true;
      } else if (scale === "month" && day.slice(8) === "01") {
        label = MONTHS[Number(day.slice(5, 7)) - 1];
        line = true;
      }
      if (label !== null) {
        const span = scale === "day" ? 1 : scale === "week" ? 7 : daysBetween(day, addMonths(day, 1));
        const t = h("span", "calm-tl-tick", label);
        place(t, day, Math.min(span, total - i));
        if (day === opts.today && scale === "day") t.classList.add("is-today");
        bottom.append(t);
      }
      if (line) {
        const l = h("div", "calm-tl-line");
        l.style.left = `${i * ppd}px`;
        lines.append(l);
      }
    }
    head.append(top, bottom);
    head.style.width = lines.style.width = `${total * ppd}px`;
    return { head, lines };
  }

  function render() {
    if (scroller) scrollLeft = scroller.scrollLeft;
    root.className = `calm-dbview calm-tl calm-theme-${opts.theme ?? "light"} is-${scale}${opts.compact ? " is-compact" : ""}`;
    root.replaceChildren(header());
    const { from, to } = timelineRange(scale, anchor);
    const ppd = PX_PER_DAY[scale];
    const total = daysBetween(from, to) + 1;

    const frame = h("div", "calm-tl-frame");
    // Left: the titles (they stay put while the chart scrolls sideways).
    const names = h("div", "calm-tl-names");
    names.append(h("div", "calm-tl-corner", `${opts.items.length} row${opts.items.length === 1 ? "" : "s"}`));
    // Right: the chart.
    scroller = h("div", "calm-tl-scroll");
    const chart = h("div", "calm-tl-chart");
    chart.style.width = `${total * ppd}px`;
    const { head, lines } = axis(from, to);
    chart.append(head);
    const body = h("div", "calm-tl-body");
    body.append(lines);

    if (opts.today >= from && opts.today <= to) {
      const now = h("div", "calm-tl-today");
      now.style.left = `${(daysBetween(from, opts.today) + 0.5) * ppd}px`;
      body.append(now);
    }

    for (const it of opts.items) {
      const name = h("button", "calm-tl-name");
      if (it.glyph) name.append(h("span", "calm-cal-glyph", it.glyph));
      name.append(h("span", "calm-tl-name-t", it.title || "Untitled"));
      if (it.ada) name.append(h("span", "calm-ada-badge", "a"));
      name.onclick = () => opts.onOpen?.(it.id);
      names.append(name);

      const track = h("div", "calm-tl-track");
      track.dataset.id = it.id;
      if (it.start) {
        const g = barGeometry({ start: it.start, end: it.end }, from, scale);
        const bar = h("div", "calm-tl-bar");
        bar.dataset.id = it.id;
        if (it.colour) bar.style.setProperty("--c", it.colour);
        bar.style.left = `${g.left}px`;
        bar.style.width = `${g.width}px`;
        const end = it.end && it.end > it.start ? it.end : it.start;
        bar.title = `${it.title || "Untitled"} · ${it.start}${end !== it.start ? ` → ${end}` : ""}`;
        const left = h("span", "calm-tl-handle is-start");
        const right = h("span", "calm-tl-handle is-end");
        const label = h("span", "calm-tl-bar-t", it.title || "Untitled");
        bar.append(left, label, right);
        // Too short to hold its title: the title sits just past the bar instead
        // of showing one clipped letter.
        if (g.width < 100) bar.classList.add("is-narrow");
        left.addEventListener("pointerdown", (e) => press(e, it as TimelineItem & { start: string }, "start", bar, from));
        right.addEventListener("pointerdown", (e) => press(e, it as TimelineItem & { start: string }, "end", bar, from));
        bar.addEventListener("pointerdown", (e) => press(e, it as TimelineItem & { start: string }, "move", bar, from));
        // A bar that starts or ends outside the range is clipped: say so.
        if (it.start < from) bar.classList.add("is-cut-start");
        if (end > to) bar.classList.add("is-cut-end");
        track.append(bar);
      } else {
        track.classList.add("is-empty");
        track.title = "Click to give this row a date";
        track.addEventListener("click", (e) => {
          const r = track.getBoundingClientRect();
          const day = addDays(from, Math.floor((e.clientX - r.left) / ppd));
          opts.onChange?.(it.id, day, day);
        });
      }
      body.append(track);
    }
    if (!opts.items.length) body.append(h("div", "calm-tl-none", "No rows in this view."));
    chart.append(body);
    scroller.append(chart);
    frame.append(names, scroller);
    root.append(frame);

    // Scroll so today (or the anchor) is near the left, unless we're redrawing in place.
    const sc = scroller;
    const target = scrollLeft ?? Math.max(0, (daysBetween(from, anchor) - (scale === "day" ? 3 : scale === "week" ? 10 : 20)) * ppd);
    sc.scrollLeft = target;
    requestAnimationFrame(() => (sc.scrollLeft = target)); // after layout, in hosts that mount before attaching
  }

  // ---- pointer drag (move / resize) ----
  function press(e: PointerEvent, item: TimelineItem & { start: string }, edge: "move" | "start" | "end", bar: HTMLElement, from: string) {
    if (e.button !== 0 || drag) return;
    e.preventDefault();
    e.stopPropagation(); // a handle's press must not also start a "move" on the bar
    drag = { item, edge, x: e.clientX, pointerId: e.pointerId, bar, moved: false, from };
    window.addEventListener("pointermove", onMove);
    window.addEventListener("pointerup", onUp);
    window.addEventListener("pointercancel", onCancel);
  }

  function onMove(e: PointerEvent) {
    if (!drag || e.pointerId !== drag.pointerId) return;
    const dx = e.clientX - drag.x;
    if (!drag.moved && Math.abs(dx) < DRAG_THRESHOLD) return;
    drag.moved = true;
    root.classList.add("is-dragging");
    drag.bar.classList.add("is-dragging");
    // Snap to whole days while dragging, so what you see is what you get.
    const r = dragResult(drag.item, drag.edge, dx, scale);
    const g = barGeometry(r, drag.from, scale);
    drag.bar.style.left = `${g.left}px`;
    drag.bar.style.width = `${g.width}px`;
    drag.bar.dataset.preview = r.start === r.end ? r.start : `${r.start} → ${r.end}`;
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
    finish();
    if (!d.moved) {
      if (d.edge === "move") opts.onOpen?.(d.item.id);
      return;
    }
    const r = dragResult(d.item, d.edge, e.clientX - d.x, scale);
    const oldEnd = d.item.end && d.item.end > d.item.start ? d.item.end : d.item.start;
    if (r.start === d.item.start && r.end === oldEnd) return render();
    opts.items = opts.items.map((it) => (it.id === d.item.id ? { ...it, start: r.start, end: r.end } : it));
    render();
    opts.onChange?.(d.item.id, r.start, r.end);
  }

  render();

  return {
    el: root,
    update(next) {
      opts = { ...opts, ...next };
      if (next.scale) scale = next.scale;
      if (next.anchor) anchor = next.anchor;
      if (!drag) render();
    },
    destroy() {
      finish();
      root.remove();
    },
  };
}
