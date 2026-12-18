// The one toast at the bottom of the window: "Moved “Run” to Friday · Undo".
// Any part of the app can show one; Undo goes through the Rust undo log.

export interface Toast {
  id: number;
  text: string;
  /** Show an Undo button (the change is the last step in the undo log). */
  undo: boolean;
}

export const toast = $state<{ current: Toast | null }>({ current: null });

let seq = 0;
let timer: ReturnType<typeof setTimeout> | undefined;

export function showToast(text: string, undo = true, ms = 6000): void {
  clearTimeout(timer);
  const id = ++seq;
  toast.current = { id, text, undo };
  timer = setTimeout(() => {
    if (toast.current?.id === id) toast.current = null;
  }, ms);
}

export function hideToast(): void {
  clearTimeout(timer);
  toast.current = null;
}
