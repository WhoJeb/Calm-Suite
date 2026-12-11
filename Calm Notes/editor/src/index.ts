// @calm/notes-editor — the public surface of the package.
//
// Hosts (the Mac app, the Android WebView bridge) use `createEditor`. Views of
// databases on both platforms use the query and formula engines. The rest is
// exported for tests and for hosts that want to convert rows themselves.



export { createEditor } from "./editor";
export type * from "./types";

// Database views (spec §7, §8)
export * from "./query";
export * from "./formula";

// Rows, positions and rich text helpers
export { generateKeyBetween, generateNKeysBetween, sortByPosition, compareCodePoint } from "./positions";
export { normaliseRichText, richTextEqual, plainText, isMention } from "./richtext";
export { RowTracker, rowsToDoc, docToFlat, orderBlocks, assignPositions } from "./model";
export { markdownToBlocks, type ImportBlock } from "./markdown";
export { blocksToMarkdown, inlineToMarkdown, rowsToTree, type ExportBlock } from "./markdown-export";
export { pageToHtml, pageBodyHtml, escapeHtml, PAGE_HTML_STYLE, type HtmlExportOptions } from "./html-export";
export { resolveConflict, type ConflictChoice } from "./commands";

// Calendar and timeline views (framework-free; the Android WebView bundle exposes them too)
export { createCalendarView, type CalendarItem, type CalendarMode, type CalendarOptions, type ViewHandle } from "./calendar";
export { createTimelineView, barGeometry, dragResult, timelineRange, PX_PER_DAY, type TimelineItem, type TimelineOptions, type TimelineScale } from "./timeline";
export * as dates from "./dates";
export { daySpan, rescheduleDate } from "./dates";
export { newId } from "./ids";
export { schema } from "./schema";
