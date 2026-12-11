// Dragging blocks by their gutter handle.
//
// We don't use the browser's HTML5 drag-and-drop here: it gives poor control
// over the drop indicator and behaves differently in WebViews. Instead:
// pointerdown on a gutter remembers the block, pointermove draws an orange
// drop line in the gap nearest the pointer, pointerup moves the block and its
// subtree there (one transaction, so ⌘Z undoes it, and the diff emits one
// patch: the block's new parent/position). A click without movement selects
// the block instead (the concept's "click the mark to select").

import { NodeSelection } from "prosemirror-state";
import type { EditorView } from "prosemirror-view";
import { indexAt, moveBlocks, posOfIndex, subtreeEnd } from "./commands";

interface DragState {
  from: number;
  end: number;
  startY: number;
  dragging: boolean;
  target: number | null;
  targetDepth: number;
}

export function installBlockDrag(view: EditorView, wrapper: HTMLElement): () => void {
  let drag: DragState | null = null;
  const line = document.createElement("div");
  line.className = "calm-drop-line";
  line.style.display = "none";
  wrapper.append(line);

  const blockDom = (i: number) => view.nodeDOM(posOfIndex(view.state.doc, i)) as HTMLElement | null;

  /** The gap the pointer is nearest to: drop before block `target` (childCount = the end). */
  const findTarget = (y: number): { target: number; depth: number; top: number; left: number } | null => {
    const { doc } = view.state;
    const base = wrapper.getBoundingClientRect();
    let last: DOMRect | null = null;
    for (let i = 1; i < doc.childCount; i++) {
      const dom = blockDom(i);
      if (!dom) continue;
      const rect = dom.getBoundingClientRect();
      if (rect.height === 0) continue; // hidden in a collapsed toggle
      last = rect;
      if (y < rect.top + rect.height / 2) {
        const depth = doc.child(i).attrs.depth as number;
        const content = (dom.querySelector(".calm-body") as HTMLElement | null)?.getBoundingClientRect() ?? rect;
        return { target: i, depth, top: rect.top - base.top + wrapper.scrollTop, left: content.left - base.left };
      }
    }
    if (!last) return null;
    const lastDom = blockDom(doc.childCount - 1);
    const content = (lastDom?.querySelector(".calm-body") as HTMLElement | null)?.getBoundingClientRect() ?? last;
    return { target: doc.childCount, depth: 0, top: last.bottom - base.top + wrapper.scrollTop, left: content.left - base.left - (doc.lastChild!.attrs.depth as number) * 24 };
  };

  const onDown = (e: PointerEvent) => {
    const t = e.target as HTMLElement;
    const gutter = t.closest?.(".calm-gutter");
    if (!gutter || e.button !== 0) return;
    const blockEl = gutter.closest(".calm-block") as HTMLElement | null;
    if (!blockEl || !view.dom.contains(blockEl)) return;
    e.preventDefault();
    const pos = view.posAtDOM(blockEl, 0);
    const from = indexAt(view.state.doc, pos);
    if (from < 1) return;
    drag = { from, end: subtreeEnd(view.state.doc, from), startY: e.clientY, dragging: false, target: null, targetDepth: 0 };
    window.addEventListener("pointermove", onMove);
    window.addEventListener("pointerup", onUp, { once: true });
  };

  const onMove = (e: PointerEvent) => {
    if (!drag) return;
    if (!drag.dragging && Math.abs(e.clientY - drag.startY) < 4) return;
    if (!drag.dragging) {
      drag.dragging = true;
      wrapper.classList.add("is-dragging");
      for (let i = drag.from; i < drag.end; i++) blockDom(i)?.classList.add("is-drag-source");
    }
    const hit = findTarget(e.clientY);
    // Dropping into (or right next to) itself changes nothing.
    if (!hit || (hit.target >= drag.from && hit.target <= drag.end)) {
      drag.target = null;
      line.style.display = "none";
      return;
    }
    drag.target = hit.target;
    drag.targetDepth = hit.depth;
    line.style.display = "";
    line.style.top = `${hit.top - 1}px`;
    line.style.left = `${hit.left}px`;
  };

  const onUp = () => {
    window.removeEventListener("pointermove", onMove);
    const d = drag;
    drag = null;
    line.style.display = "none";
    wrapper.classList.remove("is-dragging");
    view.dom.querySelectorAll(".is-drag-source").forEach((n) => n.classList.remove("is-drag-source"));
    if (!d) return;
    if (!d.dragging) {
      // A click: select the block.
      const pos = posOfIndex(view.state.doc, d.from);
      view.dispatch(view.state.tr.setSelection(NodeSelection.create(view.state.doc, pos)));
      view.focus();
      return;
    }
    if (d.target === null) return;
    const depth = view.state.doc.child(d.from).attrs.depth as number;
    view.dispatch(moveBlocks(view.state, d.from, d.end, d.target, d.targetDepth - depth));
    view.focus();
  };

  view.dom.addEventListener("pointerdown", onDown);
  return () => {
    view.dom.removeEventListener("pointerdown", onDown);
    window.removeEventListener("pointermove", onMove);
    line.remove();
  };
}
