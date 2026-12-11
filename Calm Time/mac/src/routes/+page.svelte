<!--
  The whole app window: sidebar, the current screen, the entry editor on the
  right, and the overlays (⌘K bar, idle panel, toast).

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
    /         search entries
    \         show / hide the sidebar
    ⌘Z        undo the last delete
    Esc       close the editor / ⌘K bar
-->
<script lang="ts">
  import { onMount, tick } from "svelte";
  import * as api from "$lib/api";
  import { app } from "$lib/app.svelte";
  import type { EditorTarget, Entry, EntryView, SyncStatus, Away } from "$lib/types";
  import Sidebar from "$lib/components/Sidebar.svelte";
  import TimerView from "$lib/components/TimerView.svelte";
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
  let main: HTMLElement | undefined = $state();

  // Toast: a short message, optionally with Undo, that fades after 8 s.
  let toast = $state<{ text: string; undo?: () => void } | null>(null);
  let toastTimer: ReturnType<typeof setTimeout> | undefined;
  let lastDeleted: Entry | null = null;
  function showToast(text: string, undo?: () => void) {
    toast = { text, undo };
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => (toast = null), 8000);
  }

  const selected = $derived(app.entries.find((e) => e.id === selectedId) ?? null);

  onMount(() => {
    const saved = localStorage.getItem("calm-time.sidebar");
    if (saved !== null) app.sidebarOpen = saved === "1";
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
  $effect(() => localStorage.setItem("calm-time.sidebar", app.sidebarOpen ? "1" : "0"));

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

  async function continueSelected() {
    if (!selected) return;
    try {
      await api.continueEntry(selected.id);
      await app.afterEntryChange();
    } catch (e) {
      app.fail("Couldn't continue the entry.", e);
    }
  }

  function moveSelection(step: number) {
    // Same order as on screen: days newest first, entries newest first.
    const list = [...app.entries].sort((a, b) => b.day.localeCompare(a.day) || b.start_at.localeCompare(a.start_at));
    if (!list.length) return;
    const i = list.findIndex((e) => e.id === selectedId);
    const next = list[Math.max(0, Math.min(list.length - 1, i < 0 ? 0 : i + step))];
    selectedId = next.id;
    document.querySelector(`[data-entry="${next.id}"]`)?.scrollIntoView({ block: "nearest" });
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
      commandOpen = true;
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
    const onTimer = app.view === "timer";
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
        if (onTimer) continueSelected();
        break;
      case "e":
      case "E":
      case "Enter":
        if (onTimer && selected) openEditor({ kind: "edit", entry: selected });
        else return;
        break;
      case "ArrowDown":
      case "j":
      case "J":
        if (onTimer) moveSelection(1);
        break;
      case "ArrowUp":
      case "k":
      case "K":
        if (onTimer) moveSelection(-1);
        break;
      case "Backspace":
      case "Delete":
        if (onTimer && selected) deleteSelected();
        break;
      case "t":
      case "T":
        app.view = "timer";
        selectedId = null;
        main?.scrollTo({ top: 0 });
        break;
      case "/":
        app.view = "timer";
        tick().then(() => timerView?.focusSearch());
        break;
      case "\\":
        app.sidebarOpen = !app.sidebarOpen;
        break;
      default:
        return;
    }
    e.preventDefault();
  }
</script>

<svelte:window onkeydown={onKeydown} />

<div class="app">
  {#if app.sidebarOpen}<Sidebar />{/if}

  <main bind:this={main}>
    <IdlePanel />
    {#if app.problem}
      <div class="problem small" role="alert">
        <span>{app.problem.message} <span class="secondary">{app.problem.detail}</span></span>
        {#if app.problem.retry}<button class="action" onclick={() => app.problem?.retry?.()}>Retry</button>{/if}
        <button class="action quiet" onclick={() => (app.problem = null)}>Dismiss</button>
      </div>
    {/if}

    {#if app.view === "timer"}
      <TimerView
        bind:this={timerView}
        {selectedId}
        onSelect={(e: EntryView) => (selectedId = e.id === selectedId ? null : e.id)}
        onOpen={(e: EntryView) => {
          selectedId = e.id;
          openEditor({ kind: "edit", entry: e });
        }}
        onToast={(t: string) => showToast(t)}
      />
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
  <div class="toast small" role="status">
    <span>{toast.text}</span>
    {#if toast.undo}<button class="action" onclick={() => { toast?.undo?.(); toast = null; }}>Undo <kbd>⌘Z</kbd></button>{/if}
  </div>
{/if}

<style>
  .app {
    display: flex;
    height: 100vh;
  }
  main {
    flex: 1;
    min-width: 0;
    overflow-y: auto;
  }
  .problem {
    display: flex;
    gap: var(--space-4);
    align-items: baseline;
    padding: var(--space-2) var(--space-6);
    border-bottom: var(--size-hairline) solid var(--color-ink);
  }
  .problem > span {
    margin-right: auto;
  }
  /* A band along the bottom edge, ruled off with a hairline. */
  .toast {
    position: fixed;
    left: 0;
    right: 0;
    bottom: 0;
    display: flex;
    gap: var(--space-4);
    align-items: baseline;
    padding: var(--space-2) var(--space-6);
    background: var(--color-surface);
    border-top: var(--size-hairline) solid var(--color-ink);
    box-shadow: var(--shape-shadow);
    z-index: 10;
  }
</style>
