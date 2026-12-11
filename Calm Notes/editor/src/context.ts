// Shared state that node views and plugins need but ProseMirror doesn't hold:
// the host (for uploads, page titles, linked views), the current theme, and
// registries of live views that must refresh when something outside their own
// node changes (a table of contents when headings change, Mermaid previews
// when the theme changes).

import type { EditorView } from "prosemirror-view";
import type { EditorHost, Theme } from "./types";

export interface Refreshable {
  refresh(): void;
}

export interface EditorContext {
  host: EditorHost;
  theme: Theme;
  view: EditorView | null;
  /** Table-of-contents blocks; refreshed after every document change. */
  tocViews: Set<Refreshable>;
  /** Mermaid previews; refreshed when the theme changes. */
  themeViews: Set<Refreshable>;
  resolveTitle(pageId: string): string | null;
}

export function makeContext(host: EditorHost, theme: Theme): EditorContext {
  return {
    host,
    theme,
    view: null,
    tocViews: new Set(),
    themeViews: new Set(),
    resolveTitle: (id) => host.resolvePage?.(id)?.title ?? null,
  };
}
