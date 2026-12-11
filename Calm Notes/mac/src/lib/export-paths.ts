// The pure half of the page exports (exporter.ts): file names, the folder
// layout of a page tree, and pointing Calm's own links at the exported files.

import { sortByPosition } from "@calm/notes-editor";
import type { Placement } from "./types";

/** A file/folder name from a page title (what Finder and other systems accept). */
export function fileName(title: string): string {
  const s = title.replace(/[/\\:*?"<>|\u0000-\u001f]/g, "-").replace(/^\.+/, "").trim().slice(0, 100);
  return s || "Untitled";
}

/** Give each name in a folder a unique spelling: "Notes", "Notes 2"… (case-insensitive, like macOS). */
export function uniqueNames(names: string[]): string[] {
  const seen = new Map<string, number>();
  return names.map((n) => {
    const key = n.toLowerCase();
    const count = (seen.get(key) ?? 0) + 1;
    seen.set(key, count);
    return count === 1 ? n : `${n} ${count}`;
  });
}

export interface TreeNode {
  id: string;
  /** Path of the page's file without ".md", e.g. "Garden/Roses". */
  path: string;
  children: TreeNode[];
}

/**
 * The pages under `rootId` as a tree of paths: `Root`, `Root/Child`,
 * `Root/Child/Grandchild` — like Notion's export, a page's subpages go in a
 * folder next to its file. A page shown in two places is written once (where
 * we meet it first); cycles can't loop.
 */
export function pageTree(rootId: string, title: (id: string) => string, placements: Pick<Placement, "page_id" | "parent_page_id" | "position" | "id" | "deleted_at">[]): TreeNode {
  const seen = new Set<string>();
  const build = (id: string, path: string): TreeNode => {
    seen.add(id);
    const kids = sortByPosition(placements.filter((p) => p.parent_page_id === id && !p.deleted_at)).filter((p) => !seen.has(p.page_id));
    const unique = [...new Set(kids.map((k) => k.page_id))];
    unique.forEach((k) => seen.add(k));
    const names = uniqueNames(unique.map((k) => fileName(title(k))));
    return { id, path, children: unique.map((k, i) => build(k, `${path}/${names[i]}`)) };
  };
  return build(rootId, fileName(title(rootId)));
}

/** "../" enough times to climb from `fromPath`'s folder to the export root. */
function up(fromPath: string): string {
  return "../".repeat(fromPath.split("/").length - 1);
}

/** Encode each path segment for a Markdown link (spaces → %20). */
function linkPath(p: string): string {
  return p.split("/").map(encodeURIComponent).join("/");
}

/**
 * Point Calm's own links at the exported files: `calm:page/<id>` to the page's
 * .md when it's in the export (else left as is), `calm:asset/<sha>` to the
 * copied file in `assets/`.
 */
export function rewriteLinks(md: string, fromPath: string, pagePaths: Map<string, string>, assetNames: Map<string, string>): string {
  return md
    .replace(/\]\(calm:page\/([0-9a-fA-F-]+)\)/g, (m, id: string) => {
      const p = pagePaths.get(id);
      return p ? `](${up(fromPath)}${linkPath(p)}.md)` : m;
    })
    .replace(/\]\(calm:asset\/([0-9a-f]{64})\)/g, (m, sha: string) => {
      const n = assetNames.get(sha);
      return n ? `](${up(fromPath)}assets/${encodeURIComponent(n)})` : m;
    });
}

