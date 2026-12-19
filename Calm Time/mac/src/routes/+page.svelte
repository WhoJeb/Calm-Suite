<!--
  The whole app window: the current screen (each draws its own header: eyebrow
  + big title, the screen switch, Search and the sliders menu), the entry
  editor sheet on the right, and the overlays (⌘K bar, Away card, notices,
  toast).

  Keyboard: this file owns the ONE window-level keydown listener. Components
  that want a key for themselves handle it on their own element and call
  `preventDefault()`; the dispatcher skips any event already handled.
  Single-letter shortcuts are ignored while typing in a field.

    ⌃⌥Space   (anywhere on the Mac) stop, or open with the quick field focused
    ⌘K        quick entry from anywhere in the window
    S         start (focus the field) / stop
    N         new manual entry
    C         continue the selected entry
    E / Enter edit the selected entry
    ⌘D        split the selected entry
    ↑ ↓ J K   move the selection
    ⌫         delete the selected entry (Undo in the toast, or ⌘Z)
    T         today (Timer screen, top)
    /         search entries (Week screen)
    \         show / hide the Timer screen's right panel
    ⌘Z        undo the last delete
    Esc       close the editor / ⌘K bar
-->
<script lang="ts">
  import { onMount, tick } from "svelte";
  import * as api from "$lib/api";
  import { app } from "$lib/app.svelte";
  import type { EditorTarget, Entry, EntryView, SyncStatus, Away } from "$lib/types";
  import TimerView from "$lib/components/TimerView.svelte";
  import WeekView from "$lib/components/WeekView.svelte";
  import EntryEditor from "$lib/components/EntryEditor.svelte";
  import ReportsView from "$lib/components/ReportsView.svelte";
  import ProjectsView from "$lib/components/ProjectsView.svelte";
  import TagsView from "$lib/components/TagsView.svelte";
  import SettingsView from "$lib/components/SettingsView.svelte";
  import IdlePanel from "$lib/components/IdlePanel.svelte";
  import CommandBar from "$lib/components/CommandBar.svelte";

  let selectedId = $state<string | null>(null);
  let editor = $state<EditorTarget | null>(null);
  let editorSplit = $state(false);
  let editorKey = $state(0);
  let commandOpen = $state(false);
  let timerView: ReturnType<typeof TimerView> | undefined = $state();

  // Toast: a short message, optionally with Undo, that fades after 8 s.
  let toast = $state<{ text: string; undo?: () => void } | null>(null);
  let toastTimer: ReturnType<typeof setTimeout> | undefined;
  let lastDeleted: Entry | null = null;
  function showToast(text: string, undo?: () => void) {
    toast = { text, undo };
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => (toast = null), 8000);
  }

  const selected = $derived(app.entries.find((e) => e.id === selectedId) ?? (app.running?.id === selectedId ? app.running : null));

  onMount(() => {
    const saved = localStorage.getItem("calm-time.panel");
    if (saved !== null) app.panelOpen = saved === "1";
    // Browser preview only (npm run dev, mock data): ?view=reports opens that screen.
    if (!api.isTauri) {
      const v = new URLSearchParams(location.search).get("view");
      if (v && ["timer", "week", "reports", "projects", "tags", "settings"].includes(v)) app.view = v as typeof app.view;
    }
    app.loadAll();
    const offs = [
      api.onEvent("data-changed", () => app.afterEntryChange()),
      api.onEvent<SyncStatus>("sync-status", (s) => (app.sync = s)),
      api.onEvent<Away>("idle-away", (a) => (app.away = a)),
      api.onEvent("focus-quick-start", async () => {
        app.view = "timer";
        await app.loadEntries();
        await tick();
        timerView?.focusQuick();
      }),
    ];
    // Coming back to the window: catch up (the day may have changed, sync may have run).
    const onFocus = () => app.loadEntries();
    window.addEventListener("focus", onFocus);
    return () => {
      offs.forEach((off) => off());
      window.removeEventListener("focus", onFocus);
      app.stopClock();
    };
  });

  // Restart the minute clock whenever the running entry changes.
  $effect(() => {
    void app.running?.id;
    app.startClock();
  });
  $effect(() => localStorage.setItem("calm-time.panel", app.panelOpen ? "1" : "0"));

  function openEditor(target: EditorTarget, split = false) {
    editor = target;
    editorSplit = split;
    editorKey++;
  }
  function closeEditor() {
    editor = null;
  }

  async function deleteSelected() {
    if (!selected) return;
    try {
      const gone = await api.deleteEntry(selected.id);
      await app.afterEntryChange();
      onDeleted(gone);
    } catch (e) {
      app.fail("Couldn't delete the entry.", e);
    }
  }
  function onDeleted(e: Entry) {
    lastDeleted = e;
    selectedId = null;
    showToast(`Deleted “${e.description || "entry"}”.`, undo);
  }
  async function undo() {
    if (!lastDeleted) return;
    const e = lastDeleted;
    lastDeleted = null;
    try {
      const back = await api.restoreEntry(e);
      await app.afterEntryChange();
      selectedId = back.id;
      showToast("Entry restored.");
    } catch (err) {
      app.fail("Couldn't undo.", err);
    }
  }

  async function startStop() {
    if (app.running) {
      try {
        await api.stopTimer();
        await app.afterEntryChange();
      } catch (e) {
        app.fail("Couldn't stop the timer.", e);
      }
    } else {
      app.view = "timer";
      await tick();
      timerView?.focusQuick();
    }
  }

  async function quickEntry() {
    if (app.view === "timer" && timerView) timerView.focusQuick();
    else commandOpen = true;
  }

  async function continueSelected() {
    if (!selected) return;
    try {
      await api.continueEntry(selected.id);
      await app.afterEntryChange();
    } catch (e) {
      app.fail("Couldn't continue the entry.", e);
    }
  }

  /** Move through the entry rows on screen, in the order they're drawn. */
  function moveSelection(step: number) {
    const rows = [...document.querySelectorAll<HTMLElement>("[data-entry]")];
    if (!rows.length) return;
    const i = rows.findIndex((r) => r.dataset.entry === selectedId);
    const next = rows[Math.max(0, Math.min(rows.length - 1, i < 0 ? 0 : i + step))];
    selectedId = next.dataset.entry ?? null;
    next.scrollIntoView({ block: "nearest" });
  }

  function isTyping(t: EventTarget | null) {
    const el = t as HTMLElement | null;
    return !!el && (el.isContentEditable || ["INPUT", "TEXTAREA", "SELECT"].includes(el.tagName));
  }

  /** The app's single window-level keyboard dispatcher. */
  function onKeydown(e: KeyboardEvent) {
    if (e.defaultPrevented) return;
    const cmd = e.metaKey || e.ctrlKey;
    if (e.key === "Escape") {
      if (commandOpen) commandOpen = false;
      else if (editor) closeEditor();
      else selectedId = null;
      e.preventDefault();
      return;
    }
    if (cmd && e.key.toLowerCase() === "k") {
      quickEntry();
      e.preventDefault();
      return;
    }
    if (cmd && e.key.toLowerCase() === "d" && selected) {
      openEditor({ kind: "edit", entry: selected }, true);
      e.preventDefault();
      return;
    }
    if (cmd && e.key.toLowerCase() === "z" && !isTyping(e.target) && lastDeleted) {
      undo();
      e.preventDefault();
      return;
    }
    if (isTyping(e.target) || e.metaKey || e.ctrlKey || e.altKey) return;
    const onList = app.view === "timer" || app.view === "week";
    switch (e.key) {
      case "s":
      case "S":
        startStop();
        break;
      case "n":
      case "N":
        openEditor({ kind: "new" });
        break;
      case "c":
      case "C":
        if (onList) continueSelected();
        break;
      case "e":
      case "E":
      case "Enter":
        if (onList && selected) openEditor({ kind: "edit", entry: selected });
        else return;
        break;
      case "ArrowDown":
      case "j":
      case "J":
        if (onList) moveSelection(1);
        break;
      case "ArrowUp":
      case "k":
      case "K":
        if (onList) moveSelection(-1);
        break;
      case "Backspace":
      case "Delete":
        if (onList && selected) deleteSelected();
        break;
      case "t":
      case "T":
        app.view = "timer";
        selectedId = null;
        tick().then(() => timerView?.scrollTop());
        break;
      case "/":
        app.search();
        break;
      case "\\":
        app.panelOpen = !app.panelOpen;
        break;
      default:
        return;
    }
    e.preventDefault();
  }

  const select = (e: EntryView) => (selectedId = e.id === selectedId ? null : e.id);
  const open = (e: EntryView) => {
    selectedId = e.id;
    openEditor({ kind: "edit", entry: e });
  };
</script>

<svelte:window onkeydown={onKeydown} />

<div class="app">
  <main>
    {#if app.view === "timer"}
      <TimerView bind:this={timerView} {selectedId} onSelect={select} onOpen={open} onNew={() => openEditor({ kind: "new" })} onToast={(t: string) => showToast(t)} />
    {:else if app.view === "week"}
      <WeekView {selectedId} onSelect={select} onOpen={open} onNew={() => openEditor({ kind: "new" })} />
    {:else if app.view === "reports"}
      <ReportsView />
    {:else if app.view === "projects"}
      <ProjectsView />
    {:else if app.view === "tags"}
      <TagsView />
    {:else}
      <SettingsView />
    {/if}
  </main>

  <div class="notices">
    <IdlePanel />
    {#if app.problem}
      <div class="problem card" role="alert">
        <span class="dot" aria-hidden="true"></span>
        <span class="msg"><b>{app.problem.message}</b> <span class="muted">{app.problem.detail}</span></span>
        {#if app.problem.retry}<button class="btn primary sm" onclick={() => app.problem?.retry?.()}>Retry</button>{/if}
        <button class="btn quiet sm" onclick={() => (app.problem = null)}>Dismiss</button>
      </div>
    {/if}
  </div>

  {#if editor}
    {#key editorKey}
      <EntryEditor target={editor} focusSplit={editorSplit} onClose={closeEditor} onDeleted={onDeleted} onToast={(t: string) => showToast(t)} />
    {/key}
  {/if}
</div>

{#if commandOpen}
  <CommandBar onClose={() => (commandOpen = false)} onToast={(t: string) => showToast(t)} />
{/if}

{#if toast}
  <div class="toast" role="status">
    <span>{toast.text}</span>
    {#if toast.undo}<button class="undo" onclick={() => { toast?.undo?.(); toast = null; }}>Undo <kbd>⌘Z</kbd></button>{/if}
  </div>
{/if}

<style>
  .app {
    display: flex;
    height: 100vh;
    position: relative;
  }
  main {
    flex: 1;
    min-width: 0;
    display: flex;
    flex-direction: column;
  }
  /* Away card and problems float under the header, centred. */
  .notices {
    position: fixed;
    top: 136px;
    left: 50%;
    transform: translateX(-50%);
    z-index: 15;
    display: flex;
    flex-direction: column;
    gap: 10px;
    width: min(720px, calc(100vw - 48px));
    pointer-events: none;
  }
  .notices > :global(*) {
    pointer-events: auto;
  }
  .problem {
    display: flex;
    align-items: center;
    gap: 12px;
    padding: 12px 14px 12px 18px;
    border: 1px solid var(--color-hairline);
    box-shadow: 0 18px 50px rgba(0, 0, 0, 0.3);
  }
  .problem .dot {
    width: 8px;
    height: 8px;
    border-radius: 50%;
    background: var(--color-danger);
    flex: none;
  }
  .problem .msg {
    flex: 1;
    min-width: 0;
  }
  .toast {
    position: fixed;
    left: 50%;
    bottom: 24px;
    transform: translateX(-50%);
    z-index: 60;
    display: flex;
    align-items: center;
    gap: 16px;
    padding: 0 8px 0 18px;
    height: 46px;
    border-radius: 14px;
    background: var(--color-surface);
    border: 1px solid var(--color-hairline);
    box-shadow: 0 18px 50px rgba(0, 0, 0, 0.35);
    font-size: 14px;
    font-weight: 500;
    white-space: nowrap;
  }
  .toast:not(:has(.undo)) {
    padding-right: 18px;
  }
  .undo {
    height: 32px;
    padding: 0 10px;
    border-radius: 9px;
    font-weight: 700;
    color: var(--color-accent-strong);
    display: flex;
    align-items: center;
    gap: 8px;
  }
  .undo:hover {
    background: var(--color-segment);
  }
</style>
