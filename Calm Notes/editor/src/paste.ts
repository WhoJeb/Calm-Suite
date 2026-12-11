// Paste and drop: files, bare URLs, Markdown and HTML.
//
//   - files (pasted or dropped) are uploaded through the host first, then an
//     image or file block referencing the asset's sha256 is inserted (spec §9:
//     the upload must happen before the block that references it is pushed);
//   - a bare URL on an empty line becomes a bookmark card; the host fetches the
//     title/description (spec §5: "fetched by the client that pastes it");
//     over selected text it becomes a link instead;
//   - HTML from elsewhere goes through html.ts, Markdown text through markdown.ts;
//   - HTML copied from this editor is left to ProseMirror (our toDOM/parseDOM
//     round-trip), and normalise.ts gives the copies fresh ids.

import { Fragment, Slice } from "prosemirror-model";
import { TextSelection } from "prosemirror-state";
import type { EditorView } from "prosemirror-view";
import { findBlockById, indexAt, makeBlock, posOfIndex } from "./commands";
import type { EditorContext } from "./context";
import { htmlToBlocks } from "./html";
import { looksLikeMarkdown, markdownToBlocks, treeToNodes, type ImportBlock } from "./markdown";
import { richTextToInline } from "./model";
import { schema } from "./schema";

const BARE_URL = /^https?:\/\/[^\s<>"]+$/i;

/** Insert a block tree at the caret: inline if it's a single paragraph, else as blocks. */
export function insertBlocks(view: EditorView, tree: ImportBlock[], ctx?: EditorContext): void {
  if (!tree.length) return;
  const { state } = view;
  const $from = state.selection.$from;
  // Inside the title, or a single paragraph: paste the text inline.
  if ((tree.length === 1 && tree[0].type === "paragraph" && !tree[0].children.length) || $from.parent.type === schema.nodes.title) {
    const text = tree.flatMap((b) => b.text);
    const nodes = $from.parent.type === schema.nodes.title || $from.parent.type.spec.code
      ? [schema.text(text.map((r) => ("t" in r ? r.t : "")).join(" ") || " ")]
      : richTextToInline(text, ctx?.resolveTitle);
    view.dispatch(state.tr.replaceSelection(new Slice(Fragment.from(nodes), 0, 0)).scrollIntoView());
    return;
  }
  const tr = state.tr.deleteSelection();
  let index = indexAt(tr.doc, tr.selection.from);
  if (index < 1) index = 1;
  const block = tr.doc.child(index);
  const depth = block.attrs.depth as number;
  const nodes = treeToNodes(tree, depth, ctx?.resolveTitle);
  let at: number;
  const $sel = tr.selection.$from;
  if (block.isTextblock && block.content.size === 0) {
    // Replace an empty block.
    const pos = posOfIndex(tr.doc, index);
    tr.replaceWith(pos, pos + block.nodeSize, nodes);
    at = pos;
  } else if (block.isTextblock && $sel.parentOffset > 0 && $sel.parentOffset < $sel.parent.content.size) {
    // Caret in the middle: split, then insert between the halves.
    tr.split($sel.pos);
    at = posOfIndex(tr.doc, index + 1);
    tr.insert(at, nodes);
  } else {
    if ($sel.parentOffset === 0 && block.isTextblock) {
      at = posOfIndex(tr.doc, index); // caret at the start: insert above
    } else {
      at = posOfIndex(tr.doc, index) + block.nodeSize;
    }
    tr.insert(at, nodes);
  }
  // Caret at the end of the last inserted block.
  const end = at + nodes.reduce((n, b) => n + b.nodeSize, 0);
  tr.setSelection(TextSelection.near(tr.doc.resolve(Math.max(1, end - 1)), -1));
  view.dispatch(tr.scrollIntoView());
}

/** Upload files and insert image/file blocks after the block with id `afterId` (or at the end). */
async function insertFiles(view: EditorView, ctx: EditorContext, files: File[], afterId: string | null): Promise<void> {
  let anchor = afterId;
  for (const f of files) {
    let result: { sha256: string };
    try {
      result = await ctx.host.uploadFile(f);
    } catch {
      continue; // the host reports upload errors itself
    }
    const isImage = f.type.startsWith("image/");
    const data = isImage ? { asset: result.sha256, caption: [], width: null } : { asset: result.sha256 };
    const { state } = view;
    const found = anchor ? findBlockById(state.doc, anchor) : null;
    const depth = found ? found.node.attrs.depth : 0;
    const node = makeBlock(isImage ? "image" : "file", depth, data);
    const at = found ? found.pos + found.node.nodeSize : state.doc.content.size;
    const tr = state.tr;
    // An empty paragraph where we drop/paste is replaced, not kept above.
    if (found && found.node.isTextblock && found.node.content.size === 0 && found.node.type.name === "paragraph") {
      tr.replaceWith(found.pos, found.pos + found.node.nodeSize, node);
    } else {
      tr.insert(at, node);
    }
    view.dispatch(tr);
    anchor = node.attrs.id;
  }
}

/** A bare URL on an empty line: a bookmark card, filled in when the host has fetched it. */
function insertBookmark(view: EditorView, ctx: EditorContext, url: string): void {
  const { state } = view;
  const index = indexAt(state.doc, state.selection.from);
  const blockNode = state.doc.child(index);
  const pos = posOfIndex(state.doc, index);
  const node = makeBlock("bookmark", blockNode.attrs.depth, { url, title: null, description: null, image_url: null, site: null });
  const after = makeBlock("paragraph", blockNode.attrs.depth);
  const tr = state.tr.replaceWith(pos, pos + blockNode.nodeSize, [node, after]);
  tr.setSelection(TextSelection.create(tr.doc, pos + node.nodeSize + 1));
  view.dispatch(tr.scrollIntoView());
  const id = node.attrs.id;
  ctx.host
    .fetchBookmark(url)
    .then((meta) => {
      if (!meta) return;
      const found = findBlockById(view.state.doc, id);
      if (!found) return;
      view.dispatch(view.state.tr.setNodeMarkup(found.pos, undefined, { ...found.node.attrs, data: { ...meta, url } }));
    })
    .catch(() => undefined);
}

export function handlePaste(view: EditorView, event: ClipboardEvent, ctx: EditorContext): boolean {
  const data = event.clipboardData;
  if (!data) return false;
  const files = Array.from(data.files ?? []);
  if (files.length) {
    const index = indexAt(view.state.doc, view.state.selection.from);
    void insertFiles(view, ctx, files, index > 0 ? view.state.doc.child(index).attrs.id : null);
    return true;
  }
  const html = data.getData("text/html");
  const text = data.getData("text/plain");
  const $from = view.state.selection.$from;

  // Code blocks take the text as it is.
  if ($from.parent.type.spec.code) {
    view.dispatch(view.state.tr.insertText(text).scrollIntoView());
    return true;
  }
  // Our own HTML: ProseMirror's parser + normalise.ts handle it.
  if (html && /data-calm-type|data-pm-slice/.test(html)) return false;

  const trimmed = text.trim();
  if (BARE_URL.test(trimmed)) {
    const sel = view.state.selection;
    if (!sel.empty && $from.parent.type !== schema.nodes.title) {
      view.dispatch(view.state.tr.addMark(sel.from, sel.to, schema.marks.link.create({ href: trimmed })));
      return true;
    }
    if ($from.parent.isTextblock && $from.parent.content.size === 0 && $from.parent.type.name === "paragraph") {
      insertBookmark(view, ctx, trimmed);
      return true;
    }
    view.dispatch(view.state.tr.replaceSelectionWith(schema.text(trimmed, [schema.marks.link.create({ href: trimmed })]), false));
    return true;
  }

  let tree: ImportBlock[] | null = null;
  // VS Code puts syntax-coloured HTML on the clipboard; its plain text is what we want.
  const fromCodeEditor = data.types.includes("vscode-editor-data");
  if (html && !fromCodeEditor) tree = htmlToBlocks(html);
  else if (text && looksLikeMarkdown(text)) tree = markdownToBlocks(text);
  if (!tree || !tree.length) return false; // plain text: ProseMirror's default
  insertBlocks(view, tree, ctx);
  return true;
}

export function handleDrop(view: EditorView, event: DragEvent, ctx: EditorContext): boolean {
  const files = Array.from(event.dataTransfer?.files ?? []);
  if (!files.length) return false;
  event.preventDefault();
  const at = view.posAtCoords({ left: event.clientX, top: event.clientY });
  const index = at ? indexAt(view.state.doc, at.pos) : view.state.doc.childCount - 1;
  void insertFiles(view, ctx, files, index > 0 ? view.state.doc.child(index).attrs.id : null);
  return true;
}
