// Markdown shortcuts while typing ("input rules").
//
// At the start of a block:   "# " heading 1 · "## " · "### " · "- " or "* "
// bullet · "1. " numbered · "[] " or "[ ] " to-do · "[x] " done to-do ·
// ">> " toggle · "> " quote · ">! " callout · "--- " divider ·
// "```ts " code (with language) · "```mmd " / "```mermaid " Mermaid.
// Inside text: **bold**, *italic*, _italic_, `code`, ~~strike~~.
//
// Block rules convert the block in place (same id = same row), so the only
// patch is a type change. Backspace right after a rule undoes it.

import type { MarkType } from "prosemirror-model";
import { InputRule, inputRules } from "prosemirror-inputrules";
import type { EditorState } from "prosemirror-state";
import { turnIntoTr } from "./commands";
import { schema } from "./schema";
import type { BlockType, JsonObject } from "./types";

/** A rule that fires only at the start of an ordinary text block. */
function blockRule(pattern: RegExp, type: BlockType | ((m: RegExpMatchArray) => [BlockType, JsonObject?])): InputRule {
  return new InputRule(pattern, (state: EditorState, match, start, end) => {
    const $start = state.doc.resolve(start);
    const parent = $start.parent;
    if (!parent.isTextblock || parent.type.spec.code || parent.type.name === "title") return null;
    if ($start.parentOffset !== 0) return null;
    const [target, data] = typeof type === "function" ? type(match) : [type];
    if (parent.type.name === target && target !== "to_do") return null;
    // Delete the typed marker, then convert, all in one transaction.
    const tr = state.tr.delete(start, end);
    return turnIntoTr(tr, target, data) ? tr : null;
  });
}

/** **text** -> bold etc.: wraps the inner text in `markType`, removing the delimiters. */
function markRule(pattern: RegExp, markType: MarkType): InputRule {
  return new InputRule(pattern, (state, match, start, end) => {
    const $start = state.doc.resolve(start);
    if ($start.parent.type.spec.code || $start.parent.type.name === "title") return null;
    // match[0] may begin with the space before the opening delimiter; keep it.
    const prefix = match[0].length - match[0].trimStart().length;
    // [start + prefix, end) holds "**inner*" (the last "*" is being typed and
    // isn't in the document yet). Replace it with the marked inner text.
    const tr = state.tr.replaceWith(start + prefix, end, schema.text(match[1], [markType.create()]));
    tr.removeStoredMark(markType);
    return tr;
  });
}

export function calmInputRules() {
  return inputRules({
    rules: [
      blockRule(/^#\s$/, "heading_1"),
      blockRule(/^##\s$/, "heading_2"),
      blockRule(/^###\s$/, "heading_3"),
      blockRule(/^[-*+]\s$/, "bulleted_list_item"),
      blockRule(/^1[.)]\s$/, "numbered_list_item"),
      blockRule(/^\[\s?\]\s$/, () => ["to_do", { checked: false }]),
      blockRule(/^\[[xX]\]\s$/, () => ["to_do", { checked: true }]),
      blockRule(/^>>\s$/, "toggle"),
      blockRule(/^>!\s$/, () => ["callout", { icon: "💡" }]),
      blockRule(/^>\s$/, "quote"),
      blockRule(/^---$/, "divider"),
      blockRule(/^```(mmd|mermaid)\s$/, "mermaid"),
      blockRule(/^```([A-Za-z0-9+#-]*)\s$/, (m) => ["code", { language: m[1] || "" }]),
      // Inline marks. The last delimiter character is the one being typed.
      markRule(/(?:^|\s)\*\*([^*\s](?:[^*]*[^*\s])?)\*\*$/, schema.marks.b),
      markRule(/(?:^|\s)\*([^*\s](?:[^*]*[^*\s])?)\*$/, schema.marks.i),
      markRule(/(?:^|\s)_([^_\s](?:[^_]*[^_\s])?)_$/, schema.marks.i),
      markRule(/(?:^|\s)~~([^~\s](?:[^~]*[^~\s])?)~~$/, schema.marks.s),
      markRule(/(?:^|\s)`([^`]+)`$/, schema.marks.c),
    ],
  });
}
