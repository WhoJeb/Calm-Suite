// Node views: how each block looks on screen.
//
// `toDOM` in schema.ts gives plain semantic HTML (used for copy/paste). On
// screen every block also needs the Switchboard chrome: the type gutter, the
// `a` badge, the to-do checkbox, the toggle twisty, the code header with its
// language picker and line numbers, Mermaid's preview, image/bookmark cards.
// A node view is a small class that builds that DOM and tells ProseMirror
// which element holds the editable text (`contentDOM`).
//
// Two rules keep ProseMirror happy:
//   - Chrome outside `contentDOM` is `contenteditable=false`, and
//     `ignoreMutation` says "not your business" for changes we make to it.
//   - `stopEvent` returns true for clicks on our own controls, so ProseMirror
//     doesn't also treat them as text selection.

import type { Node as PMNode } from "prosemirror-model";
import { NodeSelection } from "prosemirror-state";
import type { EditorView, NodeView, ViewMutationRecord } from "prosemirror-view";
import { resolveConflict, setBlockData, toggleTodoAt, type ConflictChoice } from "./commands";
import type { EditorContext, Refreshable } from "./context";
import { LANGUAGES, languageLabel } from "./highlight";
import { renderMermaid } from "./mermaid";
import { plainRun, plainText } from "./richtext";
import { gutterMark, isAtomBlockType } from "./schema";
import type { JsonObject, RichText } from "./types";

type GetPos = () => number | undefined;

function el<K extends keyof HTMLElementTagNameMap>(tag: K, className?: string, text?: string): HTMLElementTagNameMap[K] {
  const e = document.createElement(tag);
  if (className) e.className = className;
  if (text !== undefined) e.textContent = text;
  return e;
}

function noEdit<T extends HTMLElement>(e: T): T {
  e.contentEditable = "false";
  return e;
}

/** The gutter column: Ada badge, type mark, and the drag handle shown on hover. */
class Gutter {
  readonly dom = noEdit(el("div", "calm-gutter"));
  private ada = el("span", "calm-ada", "a");
  private mark = el("span", "calm-mark");
  private handle = el("span", "calm-handle", "⋮⋮");
  // A conflict copy's quiet marker (issue #32): "≠" left of the gutter, like Ada's "a".
  private conflict = el("span", "calm-conflict-mark", "≠");

  constructor() {
    this.ada.title = "Added by Ada — edit it and the mark goes away";
    this.handle.title = "Drag to move · click to select";
    this.handle.setAttribute("data-drag-handle", "");
    this.conflict.title = "Conflict copy: another device changed the same words";
    this.dom.append(this.ada, this.conflict, this.mark, this.handle);
  }

  update(node: PMNode): void {
    this.mark.textContent = gutterMark(node.type.name, node.attrs.data ?? {});
    this.ada.style.display = node.attrs.ada ? "" : "none";
    this.conflict.style.display = node.attrs.conflictOf ? "" : "none";
  }
}

/** Shared outer element and attribute bookkeeping for every block view. */
abstract class BlockViewBase implements NodeView {
  dom: HTMLElement;
  contentDOM?: HTMLElement;
  protected gutter = new Gutter();
  protected body = el("div", "calm-body");
  /** "conflict copy ▾" and its menu: keep this / keep that / keep both (issue #32). */
  protected conflictTag = noEdit(el("span", "calm-conflict"));

  constructor(
    protected node: PMNode,
    protected view: EditorView,
    protected getPos: GetPos,
    protected ctx: EditorContext,
  ) {
    this.dom = el("div");
    this.dom.append(this.gutter.dom, this.body);
    this.buildConflictMenu();
  }

  private buildConflictMenu(): void {
    const tag = el("button", "calm-conflict-tag", "conflict copy ▾");
    tag.title = "Another device changed the same words. Choose which text to keep.";
    const menu = el("div", "calm-conflict-menu");
    menu.style.display = "none";
    menu.append(el("div", "calm-conflict-why", "Two devices changed this at once. This block is the other version."));
    const choices: [ConflictChoice, string, string][] = [
      ["this", "keep this", "Use this text in the block above; remove this copy"],
      ["that", "keep that ↑", "Keep the block above as it is; remove this copy"],
      ["both", "keep both", "Keep both blocks as ordinary text"],
    ];
    for (const [choice, label, hint] of choices) {
      const b = el("button", "calm-conflict-choice", label);
      b.title = hint;
      b.dataset.choice = choice;
      // The original is the block whose id the copy names; light it up while choosing.
      const original = () => this.view.dom.querySelector(`[data-id="${CSS.escape(String(this.node.attrs.conflictOf ?? ""))}"]`);
      b.addEventListener("mouseenter", () => choice !== "both" && original()?.classList.add(choice === "this" ? "is-conflict-loser" : "is-conflict-keeper"));
      b.addEventListener("mouseleave", () => original()?.classList.remove("is-conflict-loser", "is-conflict-keeper"));
      b.addEventListener("click", (e) => {
        e.preventDefault();
        original()?.classList.remove("is-conflict-loser", "is-conflict-keeper");
        menu.style.display = "none";
        resolveConflict(String(this.node.attrs.id), choice)(this.view.state, this.view.dispatch);
      });
      menu.append(b);
    }
    tag.addEventListener("click", (e) => {
      e.preventDefault();
      menu.style.display = menu.style.display === "none" ? "" : "none";
    });
    this.conflictTag.append(tag, menu);
  }

  /** Re-apply everything that depends on the node's attributes. */
  protected render(node: PMNode): void {
    const type = node.type.name;
    this.dom.className = `calm-block calm-${type}`;
    if (node.attrs.conflictOf) this.dom.classList.add("is-conflict");
    if (type === "toggle" && node.attrs.open) this.dom.classList.add("is-open");
    if (type === "to_do" && node.attrs.data?.checked) this.dom.classList.add("is-checked");
    this.dom.setAttribute("data-id", node.attrs.id);
    this.dom.setAttribute("data-type", type);
    this.dom.setAttribute("data-depth", String(node.attrs.depth));
    this.dom.style.setProperty("--depth", String(node.attrs.depth));
    this.gutter.update(node);
    this.conflictTag.style.display = node.attrs.conflictOf ? "" : "none";
  }

  update(node: PMNode): boolean {
    if (node.type !== this.node.type) return false;
    this.node = node;
    this.render(node);
    return true;
  }

  // Our chrome changes are not document edits.
  ignoreMutation(m: ViewMutationRecord): boolean {
    if (m.type === "selection") return false;
    return !this.contentDOM || !this.contentDOM.contains(m.target);
  }

  // Clicks on controls (and the gutter) are ours, not text selection.
  stopEvent(e: Event): boolean {
    const t = e.target as HTMLElement | null;
    if (!t || !t.closest) return false;
    if (this.contentDOM && this.contentDOM.contains(t)) return false;
    return !!t.closest("input, select, button, textarea, .calm-gutter, .calm-check, .calm-twisty, [data-control]");
  }

  protected pos(): number | undefined {
    return this.getPos();
  }
}

// ---------------------------------------------------------------------------
// Text blocks: paragraph, headings, lists, to-do, toggle, quote, callout
// ---------------------------------------------------------------------------

class TextBlockView extends BlockViewBase {
  private prefix: HTMLElement | null = null;

  constructor(node: PMNode, view: EditorView, getPos: GetPos, ctx: EditorContext) {
    super(node, view, getPos, ctx);
    const type = node.type.name;
    if (type === "to_do") {
      this.prefix = noEdit(el("span", "calm-check"));
      this.prefix.setAttribute("role", "checkbox");
      this.prefix.addEventListener("mousedown", (e) => {
        e.preventDefault();
        const pos = this.pos();
        if (pos !== undefined) toggleTodoAt(pos)(this.view.state, this.view.dispatch);
      });
    } else if (type === "toggle") {
      this.prefix = noEdit(el("span", "calm-twisty", "▸"));
      this.prefix.addEventListener("mousedown", (e) => {
        e.preventDefault();
        const pos = this.pos();
        if (pos === undefined) return;
        const n = this.view.state.doc.nodeAt(pos);
        if (n) this.view.dispatch(this.view.state.tr.setNodeMarkup(pos, undefined, { ...n.attrs, open: !n.attrs.open }));
      });
    } else if (type === "bulleted_list_item" || type === "numbered_list_item") {
      this.prefix = noEdit(el("span", "calm-marker", type === "bulleted_list_item" ? "•" : ""));
    } else if (type === "callout") {
      this.prefix = noEdit(el("span", "calm-callout-icon"));
    }
    const tag = type.startsWith("heading_") ? (`h${type.slice(-1)}` as "h1") : "div";
    this.contentDOM = el(tag, "calm-text");
    if (this.prefix) this.body.append(this.prefix);
    this.body.append(this.contentDOM, this.conflictTag);
    this.render(node);
  }

  protected render(node: PMNode): void {
    super.render(node);
    if (node.type.name === "to_do") {
      const checked = !!node.attrs.data?.checked;
      this.prefix!.textContent = checked ? "✓" : "";
      this.prefix!.setAttribute("aria-checked", String(checked));
    }
    if (node.type.name === "callout") this.prefix!.textContent = String(node.attrs.data?.icon ?? "💡");
  }
}

// ---------------------------------------------------------------------------
// Code and Mermaid
// ---------------------------------------------------------------------------

class CodeBlockView extends BlockViewBase implements Refreshable {
  private lines = noEdit(el("div", "calm-lines"));
  private lang = el("select", "calm-lang");
  private preview: HTMLElement | null = null;
  private renderTimer: ReturnType<typeof setTimeout> | null = null;
  private lastRendered = "";

  constructor(node: PMNode, view: EditorView, getPos: GetPos, ctx: EditorContext) {
    super(node, view, getPos, ctx);
    const isMermaid = node.type.name === "mermaid";
    const box = el("div", "calm-codebox");
    const head = noEdit(el("div", "calm-codehead"));
    if (isMermaid) {
      head.append(el("span", "calm-codelabel", "Mermaid"));
      const toggle = el("button", "calm-codebtn", "source");
      toggle.type = "button";
      toggle.title = "Show or hide the source (⌘⏎)";
      toggle.addEventListener("mousedown", (e) => {
        e.preventDefault();
        this.toggleSource();
      });
      head.append(toggle);
    } else {
      for (const [value, label] of LANGUAGES) {
        const o = el("option", undefined, label);
        o.value = value;
        this.lang.append(o);
      }
      this.lang.addEventListener("change", () => {
        const pos = this.pos();
        if (pos !== undefined) setBlockData(pos, { language: this.lang.value })(this.view.state, this.view.dispatch);
      });
      const copy = el("button", "calm-codebtn", "⧉ copy");
      copy.type = "button";
      copy.addEventListener("mousedown", (e) => {
        e.preventDefault();
        void navigator.clipboard?.writeText(this.node.textContent);
        copy.textContent = "✓ copied";
        setTimeout(() => (copy.textContent = "⧉ copy"), 1200);
      });
      head.append(this.lang, copy);
    }
    const main = el("div", "calm-codemain");
    const pre = el("pre", "calm-pre");
    this.contentDOM = el("code", "calm-codetext");
    pre.append(this.contentDOM);
    main.append(this.lines, pre);
    box.append(head, main);
    if (isMermaid) {
      this.preview = noEdit(el("div", "calm-mermaid-preview"));
      box.append(this.preview);
      ctx.themeViews.add(this);
    }
    this.body.append(box, this.conflictTag);
    this.render(node);
  }

  protected render(node: PMNode): void {
    super.render(node);
    const count = Math.max(1, node.textContent.split("\n").length);
    if (this.lines.childElementCount !== count) {
      this.lines.textContent = Array.from({ length: count }, (_, i) => i + 1).join("\n");
    }
    if (node.type.name === "code") {
      const lang = String(node.attrs.data?.language ?? "");
      if (![...this.lang.options].some((o) => o.value === lang)) {
        const o = el("option", undefined, languageLabel(lang));
        o.value = lang;
        this.lang.append(o);
      }
      this.lang.value = lang;
    } else {
      this.dom.classList.toggle("is-source-hidden", !node.attrs.showSource);
      this.schedulePreview();
    }
  }

  private toggleSource(): void {
    const pos = this.pos();
    if (pos === undefined) return;
    const n = this.view.state.doc.nodeAt(pos);
    if (n) this.view.dispatch(this.view.state.tr.setNodeMarkup(pos, undefined, { ...n.attrs, showSource: !n.attrs.showSource }));
  }

  /** Re-render the preview a moment after typing stops (or now, for a theme change). */
  private schedulePreview(delay = 400): void {
    const key = `${this.ctx.theme}\u0000${this.node.textContent}`;
    if (key === this.lastRendered) return;
    if (this.renderTimer) clearTimeout(this.renderTimer);
    this.renderTimer = setTimeout(() => {
      const source = this.node.textContent;
      this.lastRendered = key;
      if (!source.trim()) {
        this.preview!.textContent = "Type a diagram above";
        this.preview!.classList.add("is-empty");
        return;
      }
      this.preview!.classList.remove("is-empty");
      if (!this.preview!.innerHTML) this.preview!.textContent = "Rendering…";
      renderMermaid(source, this.ctx.theme).then(
        (svg) => {
          this.preview!.classList.remove("is-error");
          this.preview!.innerHTML = svg;
        },
        (err: unknown) => {
          this.preview!.classList.add("is-error");
          this.preview!.textContent = `Diagram error: ${String((err as Error)?.message ?? err).split("\n")[0]}`;
        },
      );
    }, delay);
  }

  refresh(): void {
    this.schedulePreview(0);
  }

  destroy(): void {
    this.ctx.themeViews.delete(this);
    if (this.renderTimer) clearTimeout(this.renderTimer);
  }
}

// ---------------------------------------------------------------------------
// Atom blocks: divider, image, file, bookmark, page link, linked view, TOC
// ---------------------------------------------------------------------------

class AtomBlockView extends BlockViewBase implements Refreshable {
  private card = noEdit(el("div", "calm-card"));
  private cleanup: (() => void) | null = null;
  private renderedKey = "";

  constructor(node: PMNode, view: EditorView, getPos: GetPos, ctx: EditorContext) {
    super(node, view, getPos, ctx);
    this.body.append(this.card, this.conflictTag);
    if (node.type.name === "table_of_contents") ctx.tocViews.add(this);
    // Clicking the card (not a control in it) selects the block.
    this.card.addEventListener("mousedown", (e) => {
      if ((e.target as HTMLElement).closest("input, button, a, select, [data-control]")) return;
      e.preventDefault();
      const pos = this.pos();
      if (pos !== undefined) this.view.dispatch(this.view.state.tr.setSelection(NodeSelection.create(this.view.state.doc, pos)));
    });
    this.render(node);
  }

  stopEvent(e: Event): boolean {
    const t = e.target as HTMLElement;
    // Let ProseMirror see drag events on the card so selection works, but keep
    // typing in our inputs to ourselves.
    return super.stopEvent(e) || !!t.closest?.(".calm-card");
  }

  protected render(node: PMNode): void {
    super.render(node);
    // Rebuilding the card on every attribute change would kill focus in its
    // inputs, so only rebuild when what it shows has changed.
    const key = JSON.stringify([node.attrs.data, node.attrs.title, this.ctx.theme]);
    if (key === this.renderedKey) return;
    this.renderedKey = key;
    this.cleanup?.();
    this.cleanup = null;
    this.card.replaceChildren();
    const data = (node.attrs.data ?? {}) as JsonObject;
    switch (node.type.name) {
      case "divider":
        this.card.append(el("hr", "calm-hr"));
        break;
      case "image":
        this.renderImage(data);
        break;
      case "file":
        this.renderFile(data);
        break;
      case "bookmark":
        this.renderBookmark(data);
        break;
      case "page_link":
        this.renderPageLink(data, node.attrs.title);
        break;
      case "linked_view":
        this.renderLinkedView(data);
        break;
      case "table_of_contents":
        this.refresh();
        break;
    }
  }

  private setData(patch: JsonObject): void {
    const pos = this.pos();
    if (pos !== undefined) setBlockData(pos, patch)(this.view.state, this.view.dispatch);
  }

  private pickFile(accept: string, onFile: (f: File) => void): void {
    const input = el("input");
    input.type = "file";
    input.accept = accept;
    input.addEventListener("change", () => input.files?.[0] && onFile(input.files[0]));
    input.click();
  }

  private renderImage(data: JsonObject): void {
    if (!data.asset) {
      const b = el("button", "calm-empty-card", "▣  Add an image");
      b.type = "button";
      b.addEventListener("click", () =>
        this.pickFile("image/*", async (f) => {
          b.textContent = "Uploading…";
          const r = await this.ctx.host.uploadFile(f);
          this.setData({ asset: r.sha256 });
        }),
      );
      this.card.append(b);
      return;
    }
    const fig = el("figure", "calm-figure");
    const img = el("img");
    img.src = this.ctx.host.assetUrl(String(data.asset));
    img.alt = plainText(data.caption as RichText);
    if (typeof data.width === "number") img.style.width = `${data.width}%`;
    const cap = el("input", "calm-caption");
    cap.placeholder = "Add a caption";
    cap.value = plainText(data.caption as RichText);
    cap.setAttribute("data-control", "");
    const save = () => {
      if (cap.value !== plainText(data.caption as RichText)) this.setData({ caption: plainRun(cap.value) });
    };
    cap.addEventListener("blur", save);
    cap.addEventListener("keydown", (e) => {
      if (e.key === "Enter") {
        e.preventDefault();
        save();
        this.view.focus();
      }
    });
    fig.append(img, cap);
    this.card.append(fig);
  }

  private renderFile(data: JsonObject): void {
    if (!data.asset) {
      const b = el("button", "calm-empty-card", "▤  Choose a file");
      b.type = "button";
      b.addEventListener("click", () =>
        this.pickFile("*/*", async (f) => {
          b.textContent = "Uploading…";
          const r = await this.ctx.host.uploadFile(f);
          this.setData({ asset: r.sha256 });
        }),
      );
      this.card.append(b);
      return;
    }
    const a = el("a", "calm-file-link");
    a.href = this.ctx.host.assetUrl(String(data.asset));
    a.target = "_blank";
    a.rel = "noopener";
    a.append(el("span", "calm-file-icon", "▤"), el("span", "calm-file-name", "File"), el("span", "calm-file-hash", String(data.asset).slice(0, 8)));
    this.card.append(a);
  }

  private renderBookmark(data: JsonObject): void {
    if (!data.url) {
      const input = el("input", "calm-url-input");
      input.placeholder = "Paste a link and press Enter";
      input.setAttribute("data-control", "");
      input.addEventListener("keydown", async (e) => {
        if (e.key !== "Enter" || !input.value.trim()) return;
        e.preventDefault();
        const url = input.value.trim();
        this.setData({ url });
        const meta = await this.ctx.host.fetchBookmark(url).catch(() => null);
        if (meta) this.setDataById({ ...meta, url });
      });
      this.card.append(input);
      return;
    }
    const a = el("a", "calm-bm-card");
    a.href = String(data.url);
    a.target = "_blank";
    a.rel = "noopener";
    const text = el("div", "calm-bm-text");
    text.append(el("div", "calm-bm-title", String(data.title || data.url)));
    if (data.description) text.append(el("div", "calm-bm-desc", String(data.description)));
    text.append(el("div", "calm-bm-site", String(data.site || hostOf(String(data.url)))));
    a.append(text);
    if (data.image_url) {
      const img = el("img", "calm-bm-img");
      img.src = String(data.image_url);
      img.alt = "";
      a.append(img);
    }
    this.card.append(a);
  }

  /** After an async fetch the block may have moved: find it by id. */
  private setDataById(patch: JsonObject): void {
    const id = this.node.attrs.id;
    let target = -1;
    this.view.state.doc.forEach((n, p) => {
      if (n.attrs.id === id) target = p;
    });
    if (target >= 0) setBlockData(target, patch)(this.view.state, this.view.dispatch);
  }

  private renderPageLink(data: JsonObject, title: string | null): void {
    const a = el("a", "calm-pagelink");
    a.href = "#";
    const resolved = data.page_id ? (title ?? this.ctx.resolveTitle(String(data.page_id))) : null;
    a.append(el("span", "calm-pagelink-arrow", "↗"), el("span", "calm-pagelink-title", resolved || "Untitled"));
    a.addEventListener("click", (e) => {
      e.preventDefault();
      if (data.page_id) this.ctx.host.openPage(String(data.page_id));
    });
    this.card.append(a);
  }

  private renderLinkedView(data: JsonObject): void {
    const box = el("div", "calm-linked-view");
    this.card.append(box);
    if (this.ctx.host.renderLinkedView && data.database_id) {
      // The third argument lets the host change the block's own attrs (its view
      // config: filter, sorts, type…) from inside the rendered view. It goes
      // through a normal transaction, so it becomes a block patch like any edit.
      this.cleanup = this.ctx.host.renderLinkedView(box, data, (patch) => this.setData(patch));
    } else {
      box.classList.add("is-placeholder");
      const title = data.database_id ? this.ctx.resolveTitle(String(data.database_id)) : null;
      box.textContent = `⌗ ${title ?? "Linked view"}`;
      if (data.database_id) {
        box.style.cursor = "pointer";
        box.addEventListener("click", () => this.ctx.host.openPage(String(data.database_id)));
      }
    }
  }

  /** Table of contents: re-read the headings (called after every change). */
  refresh(): void {
    if (this.node.type.name !== "table_of_contents" || !this.view) return;
    const list = el("div", "calm-toc");
    let any = false;
    this.view.state.doc.forEach((n) => {
      if (!n.type.name.startsWith("heading_")) return;
      any = true;
      const item = el("a", `calm-toc-item calm-toc-${n.type.name}`, n.textContent || "Untitled");
      item.href = "#";
      const id = n.attrs.id;
      item.addEventListener("click", (e) => {
        e.preventDefault();
        this.view.dom.querySelector(`[data-id="${CSS.escape(id)}"]`)?.scrollIntoView({ behavior: "smooth", block: "start" });
      });
      list.append(item);
    });
    if (!any) list.append(el("div", "calm-toc-empty", "Headings will be listed here"));
    this.card.replaceChildren(list);
  }

  destroy(): void {
    this.cleanup?.();
    this.ctx.tocViews.delete(this);
  }
}

function hostOf(url: string): string {
  try {
    return new URL(url).hostname;
  } catch {
    return url;
  }
}

/** The `nodeViews` prop for EditorView: one factory per block type. */
export function makeNodeViews(ctx: EditorContext): Record<string, (node: PMNode, view: EditorView, getPos: GetPos) => NodeView> {
  const views: Record<string, (node: PMNode, view: EditorView, getPos: GetPos) => NodeView> = {};
  const types = [
    "paragraph",
    "heading_1",
    "heading_2",
    "heading_3",
    "bulleted_list_item",
    "numbered_list_item",
    "to_do",
    "toggle",
    "quote",
    "callout",
    "code",
    "mermaid",
    "divider",
    "image",
    "file",
    "bookmark",
    "page_link",
    "linked_view",
    "table_of_contents",
  ];
  for (const t of types) {
    views[t] = (node, view, getPos) => {
      if (t === "code" || t === "mermaid") return new CodeBlockView(node, view, getPos, ctx);
      if (isAtomBlockType(t)) return new AtomBlockView(node, view, getPos, ctx);
      return new TextBlockView(node, view, getPos, ctx);
    };
  }
  return views;
}
