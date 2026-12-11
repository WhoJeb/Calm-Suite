// Keyboard shortcuts of the app shell (pure; unit-tested).
//
// The editor package owns the keys inside a page: ⌘B bold, ⌘U underline,
// ⌘E code, ⌘⇧X strike, ⌘⇧↑/↓ move block, Tab/⇧Tab nest, Esc then j/k to move
// between blocks. It leaves ⌘I and ⌘K to the app (spec decision "keys"). So
// the app uses:
//
//   ⌘K  palette           ⌘I  inspector         ⌘D  today's note
//   ⌘N  new page          ⌘⇧B backlinks (⌘B is bold in the editor)
//   ⌘\  sidebar           ⌘,  settings          ⌘[ ⌘]  back/forward, or
//   ⌘1/2/3  favourites / pages / databases         the previous/next view on a database
//
// `combo(e)` turns a key event into a string like "mod+shift+b" so the table
// of shortcuts is plain data.

export function combo(e: Pick<KeyboardEvent, "key" | "metaKey" | "ctrlKey" | "shiftKey" | "altKey">): string {
  const parts: string[] = [];
  if (e.metaKey || e.ctrlKey) parts.push("mod");
  if (e.altKey) parts.push("alt");
  if (e.shiftKey) parts.push("shift");
  let k = e.key.toLowerCase();
  if (k === " ") k = "space";
  parts.push(k);
  return parts.join("+");
}

export type AppAction =
  | "palette" | "inspector" | "today" | "newPage" | "backlinks" | "sidebar" | "settings" | "back" | "forward"
  | "focusFavourites" | "focusPages" | "focusDatabases";

export const SHORTCUTS: Record<string, AppAction> = {
  "mod+k": "palette",
  "mod+i": "inspector",
  "mod+d": "today",
  "mod+n": "newPage",
  "mod+shift+b": "backlinks",
  "mod+\\": "sidebar",
  "mod+,": "settings",
  "mod+[": "back",
  "mod+]": "forward",
  "mod+1": "focusFavourites",
  "mod+2": "focusPages",
  "mod+3": "focusDatabases",
};

export function actionFor(e: Pick<KeyboardEvent, "key" | "metaKey" | "ctrlKey" | "shiftKey" | "altKey">): AppAction | null {
  return SHORTCUTS[combo(e)] ?? null;
}

/** Is the event's target a place where typing goes (so single-letter keys must not act)? */
export function isTyping(target: EventTarget | null): boolean {
  const el = target as HTMLElement | null;
  if (!el || !el.tagName) return false;
  return el.isContentEditable || ["INPUT", "TEXTAREA", "SELECT"].includes(el.tagName);
}
