// The inline toolbar that floats above a text selection: bold, italic,
// underline, strike, code, link, highlight and text colour.
//
// It is a plugin "view": ProseMirror calls update() after every state change,
// and we show, move or hide the bar to match the selection. Buttons act on
// mousedown with preventDefault, so clicking them never steals the selection.

import type { MarkType } from "prosemirror-model";
import { Plugin, PluginKey, TextSelection, type EditorState } from "prosemirror-state";
import type { EditorView } from "prosemirror-view";
import { schema, TINTS } from "./schema";

export function markActive(state: EditorState, type: MarkType): boolean {
  const { from, to, empty, $from } = state.selection;
  if (empty) return !!type.isInSet(state.storedMarks || $from.marks());
  return state.doc.rangeHasMark(from, to, type);
}

function toggleMark(view: EditorView, type: MarkType, attrs?: Record<string, unknown>): void {
  const { state } = view;
  const { from, to } = state.selection;
  const tr = state.tr;
  if (markActive(state, type) && !attrs) tr.removeMark(from, to, type);
  else {
    tr.removeMark(from, to, type);
    tr.addMark(from, to, type.create(attrs));
  }
  view.dispatch(tr);
}

/** Is the selection one the toolbar should appear for? */
function wantsToolbar(state: EditorState): boolean {
  const sel = state.selection;
  if (!(sel instanceof TextSelection) || sel.empty) return false;
  let ok = true;
  state.doc.nodesBetween(sel.from, sel.to, (node) => {
    if (node.isTextblock && (node.type.spec.code || node.type.name === "title")) ok = false;
    return node.isBlock && !node.isTextblock;
  });
  return ok;
}

// ⌘⇧K asks the toolbar to open its link field. The keymap can't reach the
// toolbar's local `mode`, so it bumps a counter in this plugin's state and the
// toolbar's update() notices the change. (⌘K itself belongs to the app's
// command bar, which is why links aren't on ⌘K as in Notion.)
const linkKey = new PluginKey<number>("calm-link-prompt");

/** Keyboard command: open the link field for the selected text. */
export function openLinkPrompt(state: EditorState, dispatch?: EditorView["dispatch"]): boolean {
  if (!wantsToolbar(state)) return false;
  if (dispatch) dispatch(state.tr.setMeta(linkKey, true));
  return true;
}

export function toolbarPlugin(): Plugin {
  return new Plugin({
    key: linkKey,
    state: {
      init: () => 0,
      apply: (tr, count: number) => (tr.getMeta(linkKey) ? count + 1 : count),
    },
    view(view) {
      const bar = document.createElement("div");
      bar.className = "calm-toolbar";
      bar.style.display = "none";
      bar.setAttribute("role", "toolbar");
      (view.dom.parentElement ?? document.body).append(bar);
      let mode: "marks" | "link" | "colour" = "marks";

      const button = (label: string, title: string, active: boolean, run: () => void, cls = "") => {
        const b = document.createElement("button");
        b.type = "button";
        b.className = `calm-tb-btn ${cls}` + (active ? " is-on" : "");
        b.innerHTML = label;
        b.title = title;
        b.addEventListener("mousedown", (e) => {
          e.preventDefault();
          run();
        });
        bar.append(b);
        return b;
      };

      const draw = () => {
        const { state } = view;
        bar.replaceChildren();
        if (mode === "link") {
          const input = document.createElement("input");
          input.className = "calm-tb-input";
          input.placeholder = "Paste or type a link, ⏎";
          const { from, to } = state.selection;
          let existing = "";
          state.doc.nodesBetween(from, to, (n) => {
            const m = schema.marks.link.isInSet(n.marks);
            if (m) existing = m.attrs.href;
          });
          input.value = existing;
          input.addEventListener("keydown", (e) => {
            if (e.key === "Enter") {
              e.preventDefault();
              const href = input.value.trim();
              const tr = view.state.tr.removeMark(from, to, schema.marks.link);
              if (href) tr.addMark(from, to, schema.marks.link.create({ href }));
              view.dispatch(tr);
              mode = "marks";
              view.focus();
            } else if (e.key === "Escape") {
              mode = "marks";
              view.focus();
              draw();
            }
          });
          bar.append(input);
          setTimeout(() => input.focus(), 0);
          return;
        }
        if (mode === "colour") {
          for (const t of TINTS) {
            button(`<span class="calm-fg-${t}">A</span>`, `${t} text`, false, () => toggleMark(view, schema.marks.color, { name: t }), "calm-tb-swatch");
          }
          for (const t of TINTS) {
            button(`<span class="calm-bg-${t}">&nbsp;&nbsp;</span>`, `${t} highlight`, false, () => toggleMark(view, schema.marks.bg, { name: t }), "calm-tb-swatch");
          }
          button("✕", "Remove colour", false, () => {
            const { from, to } = view.state.selection;
            view.dispatch(view.state.tr.removeMark(from, to, schema.marks.color).removeMark(from, to, schema.marks.bg));
          });
          return;
        }
        button("<b>B</b>", "Bold ⌘B", markActive(state, schema.marks.b), () => toggleMark(view, schema.marks.b));
        button("<i>I</i>", "Italic ⌘⇧I", markActive(state, schema.marks.i), () => toggleMark(view, schema.marks.i));
        button("<u>U</u>", "Underline ⌘U", markActive(state, schema.marks.u), () => toggleMark(view, schema.marks.u));
        button("<s>S</s>", "Strikethrough ⌘⇧X", markActive(state, schema.marks.s), () => toggleMark(view, schema.marks.s));
        button("&lt;/&gt;", "Code ⌘E", markActive(state, schema.marks.c), () => toggleMark(view, schema.marks.c), "is-mono");
        button("↗", "Link ⌘⇧K", markActive(state, schema.marks.link), () => {
          mode = "link";
          draw();
        });
        button('<span class="calm-tb-hl">A</span>', "Colour and highlight", markActive(state, schema.marks.bg) || markActive(state, schema.marks.color), () => {
          mode = "colour";
          draw();
        });
      };

      const place = () => {
        const { from, to } = view.state.selection;
        const start = view.coordsAtPos(from);
        const end = view.coordsAtPos(to);
        const host = bar.offsetParent as HTMLElement | null;
        const base = host?.getBoundingClientRect() ?? { left: 0, top: 0 };
        const left = (start.left + end.left) / 2 - base.left;
        bar.style.left = `${Math.max(0, left - bar.offsetWidth / 2)}px`;
        bar.style.top = `${start.top - base.top + (host?.scrollTop ?? 0) - bar.offsetHeight - 8}px`;
      };

      return {
        update(view, prev) {
          const show = wantsToolbar(view.state) && view.hasFocus();
          if (!show) {
            // Keep the link input open while it has focus.
            if (mode !== "marks" && bar.contains(document.activeElement)) return;
            mode = "marks";
            bar.style.display = "none";
            return;
          }
          const linkAsked = !!prev && linkKey.getState(view.state) !== linkKey.getState(prev);
          if (linkAsked) mode = "link";
          else if (prev && prev.doc.eq(view.state.doc) && prev.selection.eq(view.state.selection) && bar.style.display !== "none") return;
          bar.style.display = "";
          draw();
          place();
        },
        destroy() {
          bar.remove();
        },
      };
    },
  });
}

/** Keyboard versions of the toolbar. */
export function markCommand(type: MarkType) {
  return (state: EditorState, dispatch?: EditorView["dispatch"]) => {
    if (state.selection.$from.parent.type.spec.code) return false;
    if (!dispatch) return true;
    const { from, to, empty } = state.selection;
    if (empty) {
      const active = markActive(state, type);
      dispatch(active ? state.tr.removeStoredMark(type) : state.tr.addStoredMark(type.create()));
      return true;
    }
    const tr = state.tr;
    if (state.doc.rangeHasMark(from, to, type)) tr.removeMark(from, to, type);
    else tr.addMark(from, to, type.create());
    dispatch(tr);
    return true;
  };
}
