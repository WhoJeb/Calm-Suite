// `calm-notes://page/<id>` links (issue #58): the Calm Dashboard, or anything
// else, can open a page in the app. macOS hands the URL to the app (launching
// it if needed); api.ts passes it here and app.svelte.ts opens the page.
//
// Pure: no Tauri, no Svelte. Returns the page id, or null for anything that
// isn't a page link (those are ignored). An id that looks fine but doesn't
// exist still comes back: opening it shows the page view's normal "not found".

const ID = /^[0-9A-Za-z_-]{1,64}$/;

export function pageIdFromUrl(url: string): string | null {
  let u: URL;
  try {
    u = new URL(url.trim());
  } catch {
    return null;
  }
  if (u.protocol !== "calm-notes:") return null;
  // `calm-notes://page/<id>`: "page" parses as the host, the id as the path.
  if (u.hostname.toLowerCase() !== "page") return null;
  const parts = u.pathname.split("/").filter(Boolean);
  if (parts.length !== 1) return null;
  let id: string;
  try {
    id = decodeURIComponent(parts[0]);
  } catch {
    return null;
  }
  // Ids are lowercase UUIDs (spec §2); accept an uppercased copy too.
  return ID.test(id) ? id.toLowerCase() : null;
}

/** The last page link in a batch (macOS can deliver several URLs at once). */
export function lastPageId(urls: readonly string[] | null | undefined): string | null {
  let found: string | null = null;
  for (const url of urls ?? []) found = pageIdFromUrl(url) ?? found;
  return found;
}
