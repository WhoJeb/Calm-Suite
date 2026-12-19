// Something the host draws right under the page title, inside the document's
// flow (the Mac puts a database row's property chips there, as the Meridian
// page mockup does: title, then "Doing · Due Tue 22 Dec · …", then the text).
//
// It is a ProseMirror widget between the title and the first block: not part
// of the document, never saved, ignored by the caret and by typing. The host
// fills the element (EditorHost.renderTitleAccessory) and returns a cleanup
// function, called when ProseMirror drops the element.

import { Plugin, PluginKey } from "prosemirror-state";
import { Decoration, DecorationSet } from "prosemirror-view";
import type { EditorHost } from "./types";

export const titleAccessoryKey = new PluginKey("calm-title-accessory");

export function titleAccessoryPlugin(host: EditorHost): Plugin | null {
  const render = host.renderTitleAccessory?.bind(host);
  if (!render) return null;
  const cleanups = new WeakMap<Node, () => void>();
  const toDOM = () => {
    const el = document.createElement("div");
    el.className = "calm-title-accessory";
    el.contentEditable = "false";
    cleanups.set(el, render(el));
    return el;
  };
  const spec = {
    // Same key every time: ProseMirror keeps the element instead of redrawing it.
    key: "calm-title-accessory",
    side: 1,
    ignoreSelection: true,
    stopEvent: () => true,
    destroy: (el: Node) => {
      cleanups.get(el)?.();
      cleanups.delete(el);
    },
  };
  return new Plugin({
    key: titleAccessoryKey,
    props: {
      decorations(state) {
        // Just after the title (the document's first child).
        const at = state.doc.firstChild?.nodeSize ?? 0;
        return DecorationSet.create(state.doc, [Decoration.widget(at, toDOM, spec)]);
      },
    },
  });
}
