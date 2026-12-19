// The Android WebView entry point (built to the single IIFE dist/editor-webview.js).
//
// A WebView can't hand JavaScript objects to Kotlin, so the host interface of
// spec §12 travels as JSON strings:
//
//   Kotlin -> editor   window.calmEditor.receive(json)
//     {"type":"init", "page", "blocks", "theme", "assetUrlTemplate", "pages"?}
//     {"type":"applyRemote", "rows"}   {"type":"setTheme", "theme"}
//     {"type":"focusBlock", "id"}      {"type":"flush"}   {"type":"destroy"}
//     {"type":"pages", "pages": [{id,title,icon}]}      (titles for mentions)
//     {"type":"response", "requestId", "result"?, "error"?}
//     {"type":"command", "name", "blockType"?, "data"?}  (a native toolbar; see bridge-commands.ts)
//
//   editor -> Kotlin   window.CalmBridge.post(json)
//     {"type":"ready"}                 (the bundle has loaded; send "init")
//     {"type":"mutations", "mutations": RowPatch[]}
//     {"type":"openPage", "id"}
//     {"type":"selection", blockId, blockType, canIndent, canOutdent, canMoveUp, canMoveDown}
//        (whenever the caret's block or what the toolbar may do changes)
//     {"type":"request", "requestId", "method", "args"}
//        method: "uploadFile"   args {name, mime, base64}   -> result {sha256, width?, height?}
//                "searchPages"  args {query}                -> result [{id,title,icon}]
//                "fetchBookmark" args {url}                 -> result BookmarkAttrs | null
//
// `assetUrl` must answer synchronously, so the host sends a URL template
// (e.g. "https://appassets.androidplatform.net/assets/{sha256}") in "init".
// Linked views render as a tappable placeholder here; the Android app shows
// database views natively when the person opens one.
//
// The calendar and timeline views (calendar.ts, timeline.ts) ship in this same
// bundle as `window.calmViews.createCalendarView / createTimelineView`, so an
// Android WebView can draw them with the exact code the Mac uses (it passes
// items in and gets onMove/onChange/onOpen callbacks back).

import "./fonts.css";
import { createEditor } from "./editor";
import { createCalendarView } from "./calendar";
import { createTimelineView } from "./timeline";
import { runCommand, selectionInfo, type CommandMessage } from "./bridge-commands";
import type { BlockRow, BookmarkAttrs, EditorHandle, PageRow, PageSummary, Row, RowPatch, Theme } from "./types";

interface Bridge {
  post(json: string): void;
}

type Incoming =
  | { type: "init"; page: PageRow; blocks: BlockRow[]; theme: Theme; assetUrlTemplate?: string; pages?: PageSummary[] }
  | { type: "applyRemote"; rows: Row[] }
  | { type: "setTheme"; theme: Theme }
  | { type: "focusBlock"; id: string }
  | { type: "flush" }
  | { type: "destroy" }
  | { type: "pages"; pages: PageSummary[] }
  | { type: "response"; requestId: number; result?: unknown; error?: string }
  | ({ type: "command" } & CommandMessage);

declare global {
  interface Window {
    CalmBridge?: Bridge;
    calmEditor: { receive(json: string): void };
    calmViews: { createCalendarView: typeof createCalendarView; createTimelineView: typeof createTimelineView };
  }
}

function post(message: Record<string, unknown>): void {
  const json = JSON.stringify(message);
  if (window.CalmBridge) window.CalmBridge.post(json);
  else console.debug("[calm-editor → host]", json); // running outside Android (e.g. a browser test)
}

// Requests waiting for a "response" message, by id.
let nextRequest = 1;
const pending = new Map<number, { resolve(v: unknown): void; reject(e: Error): void }>();

function request<T>(method: string, args: Record<string, unknown>): Promise<T> {
  const requestId = nextRequest++;
  return new Promise<T>((resolve, reject) => {
    pending.set(requestId, { resolve: resolve as (v: unknown) => void, reject });
    post({ type: "request", requestId, method, args });
  });
}

function fileToBase64(f: File): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(String(reader.result).replace(/^data:[^,]*,/, ""));
    reader.onerror = () => reject(reader.error);
    reader.readAsDataURL(f);
  });
}

let editor: EditorHandle | null = null;
const titles = new Map<string, PageSummary>();

// Tell the host where the caret is, so a native toolbar can follow it. Sent
// only when something it shows changes, at most once per frame.
let lastSelection = "";
let selectionQueued = false;
function reportSelection(): void {
  if (selectionQueued) return;
  selectionQueued = true;
  setTimeout(() => {
    selectionQueued = false;
    if (!editor) return;
    const json = JSON.stringify(selectionInfo(editor.view));
    if (json === lastSelection) return;
    lastSelection = json;
    post({ type: "selection", ...JSON.parse(json) });
  }, 0);
}

/** Paint the whole WebView, not just the editor, in the theme's page colour (Meridian background). */
function paintPage(theme: Theme): void {
  document.documentElement.style.background = theme === "dark" ? "#0B1420" : "#F6F3EE";
  document.documentElement.style.colorScheme = theme;
}

function receive(json: string): void {
  const msg = JSON.parse(json) as Incoming;
  switch (msg.type) {
    case "init": {
      editor?.destroy();
      (msg.pages ?? []).forEach((p) => titles.set(p.id, p));
      paintPage(msg.theme);
      const template = msg.assetUrlTemplate ?? "{sha256}";
      const root = document.getElementById("editor") ?? document.body;
      editor = createEditor(root, {
        page: msg.page,
        blocks: msg.blocks,
        theme: msg.theme,
        host: {
          onMutations: (mutations: RowPatch[]) => post({ type: "mutations", mutations }),
          uploadFile: async (f) => request("uploadFile", { name: f.name, mime: f.type, base64: await fileToBase64(f) }),
          assetUrl: (sha256) => template.replace("{sha256}", sha256),
          searchPages: (query) => request<PageSummary[]>("searchPages", { query }),
          openPage: (id) => post({ type: "openPage", id }),
          fetchBookmark: (url) => request<BookmarkAttrs | null>("fetchBookmark", { url }),
          resolvePage: (id) => titles.get(id) ?? null,
        },
      });
      lastSelection = "";
      break;
    }
    case "command":
      if (editor) runCommand(editor.view, msg);
      reportSelection();
      break;
    case "applyRemote":
      editor?.applyRemote(msg.rows);
      break;
    case "setTheme":
      editor?.setTheme(msg.theme);
      paintPage(msg.theme);
      break;
    case "focusBlock":
      editor?.focusBlock(msg.id);
      break;
    case "flush":
      editor?.flush();
      break;
    case "destroy":
      editor?.destroy();
      editor = null;
      break;
    case "pages":
      msg.pages.forEach((p) => titles.set(p.id, p));
      break;
    case "response": {
      const waiting = pending.get(msg.requestId);
      if (!waiting) return;
      pending.delete(msg.requestId);
      if (msg.error) waiting.reject(new Error(msg.error));
      else waiting.resolve(msg.result);
      break;
    }
  }
}

window.calmEditor = { receive };
// ProseMirror moves the DOM selection for every caret move and edit.
document.addEventListener("selectionchange", reportSelection);
document.addEventListener("keyup", reportSelection);
window.calmViews = { createCalendarView, createTimelineView };
// Android pauses WebViews without warning: send pending edits whenever the page is hidden.
document.addEventListener("visibilitychange", () => {
  if (document.visibilityState === "hidden") editor?.flush();
});
post({ type: "ready" });
