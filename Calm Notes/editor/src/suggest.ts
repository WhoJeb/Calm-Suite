// A small "type a trigger character, get a filterable menu" engine, shared by
// the slash menu ("/") and page mentions ("@").
//
// Plugin state remembers where the trigger started and what has been typed
// after it (the query). The plugin's view draws the floating menu and the
// keymap steals ↑ ↓ ⏎ ⇥ Esc while the menu is open. Items can come back
// synchronously (slash menu) or as a Promise (page search through the host).

import { Plugin, PluginKey, type EditorState } from "prosemirror-state";
import { Decoration, DecorationSet, type EditorView } from "prosemirror-view";

export interface SuggestItem {
  id: string;
  label: string;
  group?: string;
  /** Small glyph in a box on the left. */
  icon?: string;
  /** A quiet second line under the label ("Big section title"). */
  detail?: string;
  /** Right-aligned mono hint (the markdown shortcut). */
  hint?: string;
  /** Anything the select handler needs. */
  data?: unknown;
}

export interface SuggestRange {
  from: number; // start of the trigger (or of the query when opened without one)
  to: number; // the caret
}

export interface SuggestState {
  active: boolean;
  from: number;
  query: string;
  /** Length of the trigger text (1 for "/" or "@", 0 when opened by code). */
  triggerLength: number;
  mode: string;
}

const CLOSED: SuggestState = { active: false, from: 0, query: "", triggerLength: 0, mode: "" };

export interface SuggestConfig {
  key: PluginKey<SuggestState>;
  char: string;
  className: string;
  /** May the trigger open at this spot? */
  allowed(state: EditorState, pos: number): boolean;
  items(query: string, mode: string): SuggestItem[] | Promise<SuggestItem[]>;
  select(view: EditorView, item: SuggestItem, range: SuggestRange, mode: string, opts: { nest: boolean }): void;
  footer?: string;
  empty?: string;
  /** Class added to the block while the menu is open (the gutter shows "/"). */
  blockClass?: string;
  /** Faint text after the caret while the menu is open. */
  placeholder?: string;
}

/** Open a suggest menu from code (e.g. "Page link" in the slash menu opens the page picker). */
export function openSuggest(view: EditorView, key: PluginKey<SuggestState>, mode: string): void {
  view.dispatch(view.state.tr.setMeta(key, { open: true, from: view.state.selection.head, triggerLength: 0, mode }));
}

export function closeSuggest(view: EditorView, key: PluginKey<SuggestState>): void {
  view.dispatch(view.state.tr.setMeta(key, { close: true }));
}

export function suggestPlugin(cfg: SuggestConfig): Plugin<SuggestState> {
  // The menu's UI state lives in this closure, shared by the view and the keymap.
  let items: SuggestItem[] = [];
  let index = 0;
  let menu: HTMLElement | null = null;
  let requestSeq = 0;
  let editorView: EditorView | null = null;

  const choose = (view: EditorView, nest: boolean) => {
    const st = cfg.key.getState(view.state)!;
    const item = items[index];
    if (!item) return false;
    const range = { from: st.from, to: view.state.selection.head };
    view.dispatch(view.state.tr.setMeta(cfg.key, { close: true }));
    cfg.select(view, item, range, st.mode, { nest });
    return true;
  };

  const render = () => {
    if (!menu || !editorView) return;
    const st = cfg.key.getState(editorView.state)!;
    menu.replaceChildren();
    let group: string | undefined;
    items.forEach((item, i) => {
      if (item.group && item.group !== group) {
        group = item.group;
        const g = document.createElement("div");
        g.className = "calm-menu-group";
        g.textContent = item.group;
        menu!.append(g);
      }
      const row = document.createElement("div");
      row.className = "calm-menu-item" + (i === index ? " is-active" : "");
      row.setAttribute("role", "option");
      row.setAttribute("data-item", item.id);
      if (item.icon !== undefined) {
        const ico = document.createElement("span");
        ico.className = "calm-menu-icon";
        ico.textContent = item.icon;
        row.append(ico);
      }
      const label = document.createElement("span");
      label.className = "calm-menu-label";
      // Underline the first letter the query matched, as the mockup does.
      const q = st.query.toLowerCase();
      const at = q ? item.label.toLowerCase().indexOf(q[0]) : -1;
      if (at >= 0) {
        label.append(item.label.slice(0, at));
        const em = document.createElement("em");
        em.textContent = item.label[at];
        label.append(em, item.label.slice(at + 1));
      } else label.textContent = item.label;
      if (item.detail) {
        const text = document.createElement("span");
        text.className = "calm-menu-text";
        const detail = document.createElement("span");
        detail.className = "calm-menu-detail";
        detail.textContent = item.detail;
        text.append(label, detail);
        row.append(text);
      } else row.append(label);
      if (item.hint) {
        const hint = document.createElement("span");
        hint.className = "calm-menu-hint";
        hint.textContent = item.hint;
        row.append(hint);
      }
      row.addEventListener("mousedown", (e) => {
        e.preventDefault();
        index = i;
        choose(editorView!, false);
      });
      row.addEventListener("mousemove", () => {
        if (index !== i) {
          index = i;
          render();
        }
      });
      menu!.append(row);
    });
    if (!items.length) {
      const none = document.createElement("div");
      none.className = "calm-menu-empty";
      none.textContent = cfg.empty ?? "No matches";
      menu.append(none);
    }
    if (cfg.footer) {
      const f = document.createElement("div");
      f.className = "calm-menu-footer";
      f.textContent = cfg.footer;
      menu.append(f);
    }
    menu.querySelector(".is-active")?.scrollIntoView({ block: "nearest" });
  };

  const position = (view: EditorView, st: SuggestState) => {
    if (!menu) return;
    const host = menu.offsetParent as HTMLElement | null;
    const coords = view.coordsAtPos(st.from);
    const base = host?.getBoundingClientRect() ?? { left: 0, top: 0 };
    const scrollTop = host?.scrollTop ?? 0;
    menu.style.left = `${coords.left - base.left - 2}px`;
    menu.style.top = `${coords.bottom - base.top + scrollTop + 6}px`;
  };

  return new Plugin<SuggestState>({
    key: cfg.key,
    state: {
      init: () => CLOSED,
      apply(tr, prev, _old, state) {
        const meta = tr.getMeta(cfg.key);
        if (meta?.close) return CLOSED;
        if (meta?.open) {
          return { active: true, from: meta.from, query: "", triggerLength: meta.triggerLength ?? 1, mode: meta.mode ?? "" };
        }
        if (!prev.active) return prev;
        const from = tr.mapping.map(prev.from, -1);
        const sel = state.selection;
        const start = from + prev.triggerLength;
        if (!sel.empty || sel.head < start || !state.doc.resolve(sel.head).sameParent(state.doc.resolve(Math.min(start, state.doc.content.size)))) {
          return CLOSED;
        }
        // The trigger character was deleted: close.
        if (prev.triggerLength && state.doc.textBetween(from, start) !== cfg.char) return CLOSED;
        const query = state.doc.textBetween(start, sel.head, "\n", " ");
        if (query.length > 40 || query.includes("\n")) return CLOSED;
        return { ...prev, from, query };
      },
    },
    props: {
      handleTextInput(view, from, to, text) {
        if (text !== cfg.char || cfg.key.getState(view.state)?.active) return false;
        if (!cfg.allowed(view.state, from)) return false;
        const tr = view.state.tr.insertText(text, from, to);
        tr.setMeta(cfg.key, { open: true, from, triggerLength: text.length, mode: "" });
        view.dispatch(tr);
        return true;
      },
      handleKeyDown(view, event) {
        const st = cfg.key.getState(view.state);
        if (!st?.active) return false;
        if (event.key === "ArrowDown" || event.key === "ArrowUp") {
          if (items.length) index = (index + (event.key === "ArrowDown" ? 1 : items.length - 1)) % items.length;
          render();
          return true;
        }
        if (event.key === "Enter" || event.key === "Tab") {
          if (!items.length) {
            closeSuggest(view, cfg.key);
            return false;
          }
          return choose(view, event.key === "Tab");
        }
        if (event.key === "Escape") {
          closeSuggest(view, cfg.key);
          return true;
        }
        return false;
      },
      decorations(state) {
        const st = cfg.key.getState(state);
        if (!st?.active || (!cfg.blockClass && !cfg.placeholder)) return null;
        const decos: Decoration[] = [];
        const $from = state.doc.resolve(st.from);
        if (cfg.blockClass && $from.depth >= 1) {
          decos.push(Decoration.node($from.before(1), $from.after(1), { class: cfg.blockClass }));
        }
        if (cfg.placeholder) {
          decos.push(
            Decoration.widget(state.selection.head, () => {
              const s = document.createElement("span");
              s.className = "calm-menu-placeholder";
              s.textContent = cfg.placeholder!;
              return s;
            }, { side: 1, ignoreSelection: true }),
          );
        }
        return DecorationSet.create(state.doc, decos);
      },
    },
    view(view) {
      editorView = view;
      return {
        update(view, prevState) {
          const st = cfg.key.getState(view.state)!;
          const prev = cfg.key.getState(prevState)!;
          if (!st.active) {
            menu?.remove();
            menu = null;
            return;
          }
          if (!menu) {
            menu = document.createElement("div");
            menu.className = `calm-menu ${cfg.className}`;
            menu.setAttribute("role", "listbox");
            (view.dom.parentElement ?? document.body).append(menu);
            index = 0;
          }
          position(view, st);
          if (prev.active && prev.query === st.query && prev.mode === st.mode && menu.childElementCount) return;
          const seq = ++requestSeq;
          const result = cfg.items(st.query, st.mode);
          const apply = (list: SuggestItem[]) => {
            if (seq !== requestSeq) return; // an older, slower answer
            items = list;
            index = Math.min(index, Math.max(0, items.length - 1));
            if (prev.query !== st.query) index = 0;
            render();
          };
          if (Array.isArray(result)) apply(result);
          else result.then(apply, () => apply([]));
        },
        destroy() {
          menu?.remove();
          menu = null;
          editorView = null;
        },
      };
    },
  });
}
