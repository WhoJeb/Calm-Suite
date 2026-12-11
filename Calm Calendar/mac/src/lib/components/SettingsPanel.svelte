<!--
  Settings, as a calm overlay over the app: sync with the home server
  (address, pairing, status, Sync now, Unpair), the theme, the week start, .ics import
  and export, and a word on reminders. Esc or "Close" dismisses it.

  Import: "Import .ics…" opens the system file dialog (from Rust), shows what
  the file holds, lets you pick the target calendar (or a new one named after
  the file), then shows the summary. Export writes one calendar or all via
  the save dialog.
-->
<script lang="ts">
  import { onMount, tick } from "svelte";
  import * as api from "$lib/api";
  import { errorText } from "$lib/errorText";
  import { setWeekStartsOn, weekStartsOn, type WeekStart } from "$lib/settings";
  import { THEMES, setTheme, theme } from "$lib/theme.svelte";
  import { sync, watchSyncStatus } from "$lib/syncStatus.svelte";
  import { ago } from "$lib/syncText";
  import type { Calendar, IcsFile, ImportSummary } from "$lib/types";

  interface Props {
    onClose: () => void;
  }
  let { onClose }: Props = $props();

  let serverUrl = $state("");
  let code = $state("");
  let busy = $state(false);
  let error = $state<string | null>(null);
  let weekStart = $state<WeekStart>(weekStartsOn());
  let panel: HTMLElement | undefined = $state();
  let now = $state(new Date());

  // .ics import / export
  let calendars = $state<Calendar[]>([]);
  let icsFile = $state<IcsFile | null>(null);
  /** Target calendar id, or "" for a new calendar. */
  let importTarget = $state("");
  let newCalendarName = $state("");
  let summary = $state<ImportSummary | null>(null);
  let exportTarget = $state("");
  let exported = $state<string | null>(null);

  let status = $derived(sync.status);
  let paired = $derived(!!status?.paired);

  const stateWords: Record<string, string> = {
    idle: "Up to date",
    syncing: "Syncing…",
    offline: "Offline",
    error: "Problem",
    unpaired: "Not paired",
  };

  onMount(() => {
    watchSyncStatus();
    api.getSyncStatus().then(
      (s) => {
        sync.status = s;
        serverUrl = s.server_url;
      },
      (e) => {
        error = errorText(e);
      },
    );
    api.listCalendars().then((c) => (calendars = c), () => {});
    tick().then(() => panel?.querySelector<HTMLElement>("input, button")?.focus());
    const t = setInterval(() => (now = new Date()), 30_000);
    return () => clearInterval(t);
  });

  async function run(f: () => Promise<unknown>) {
    busy = true;
    error = null;
    try {
      await f();
    } catch (e) {
      error = errorText(e);
    } finally {
      busy = false;
      await tick();
      if (!panel?.contains(document.activeElement)) panel?.focus();
    }
  }

  const pair = () =>
    run(async () => {
      sync.status = await api.pairDevice(serverUrl, code);
      code = "";
    });
  const unpair = () =>
    run(async () => {
      sync.status = await api.unpairDevice();
    });
  const syncNow = () =>
    run(async () => {
      sync.status = await api.syncNow();
    });

  const pickIcs = () =>
    runIo(async () => {
      summary = null;
      exported = null;
      const f = await api.pickIcsFile();
      if (!f) return;
      icsFile = f;
      importTarget = "";
      newCalendarName = f.preview.suggested_name;
    });
  const importIcs = () =>
    runIo(async () => {
      const f = icsFile;
      if (!f) return;
      summary = await api.importIcs(f.path, importTarget ? { calendarId: importTarget } : { newCalendarName: newCalendarName.trim() || f.preview.suggested_name });
      icsFile = null;
      calendars = await api.listCalendars();
      api.notifyDataChanged();
    });
  const exportIcs = () =>
    runIo(async () => {
      summary = null;
      const r = await api.exportIcs(exportTarget || null);
      exported = r ? `Saved ${r.events === 1 ? "1 event" : `${r.events} events`} to ${r.path}` : null;
    });

  let ioError = $state<string | null>(null);
  async function runIo(f: () => Promise<unknown>) {
    ioError = null;
    await run(async () => {
      try {
        await f();
      } catch (e) {
        ioError = errorText(e);
      }
    });
  }

  const plural = (n: number, one: string, many = `${one}s`) => `${n} ${n === 1 ? one : many}`;

  function chooseWeekStart(v: WeekStart) {
    weekStart = v;
    setWeekStartsOn(v);
  }

  function onKeydown(e: KeyboardEvent) {
    if (e.key === "Escape") {
      e.preventDefault();
      e.stopPropagation();
      onClose();
    }
  }

  function localTime(iso: string | null): string {
    if (!iso) return "Never";
    const d = new Date(iso);
    return `${d.toLocaleString(undefined, { dateStyle: "medium", timeStyle: "short" })} (${ago(iso, now)})`;
  }
</script>

<!-- Modal: Esc closes it wherever focus is (also after the form re-renders). -->
<svelte:window onkeydowncapture={onKeydown} />

<!-- svelte-ignore a11y_click_events_have_key_events, a11y_no_static_element_interactions -->
<div class="scrim" onclick={(e) => e.target === e.currentTarget && onClose()}>
  <div class="panel" role="dialog" aria-modal="true" aria-labelledby="settings-title" tabindex="-1" bind:this={panel}>
    <header>
      <h2 id="settings-title">Settings</h2>
      <button class="link" onclick={onClose}>Close</button>
    </header>

    <h3>Sync</h3>
    {#if !paired}
      <p class="hint">Pair this Mac with your Calm server to share calendars with your other devices. The pairing code is in the server's settings.</p>
      <form onsubmit={(e) => { e.preventDefault(); pair(); }}>
        <label>
          <span>Server address</span>
          <input type="text" bind:value={serverUrl} placeholder="http://127.0.0.1:8787" spellcheck="false" autocomplete="off" />
        </label>
        <label>
          <span>Pairing code</span>
          <input type="text" bind:value={code} spellcheck="false" autocomplete="off" />
        </label>
        <div class="actions">
          <button class="primary" type="submit" disabled={busy || !code.trim() || !serverUrl.trim()}>
            {busy ? "Pairing…" : "Pair this Mac"}
          </button>
        </div>
      </form>
    {:else if status}
      <dl>
        <dt>Server</dt>
        <dd>{status.server_url}</dd>
        <dt>This Mac</dt>
        <dd>{status.device_name ?? "—"}</dd>
        <dt>Status</dt>
        <dd>{stateWords[status.state] ?? status.state}</dd>
        <dt>Last sync</dt>
        <dd>{localTime(status.last_synced_at)}</dd>
        <dt>Waiting to send</dt>
        <dd>{status.pending_count === 1 ? "1 change" : `${status.pending_count} changes`}</dd>
      </dl>
      <div class="actions">
        <button class="primary" onclick={syncNow} disabled={busy || status.state === "syncing"}>Sync now</button>
        <button class="link" onclick={unpair} disabled={busy}>Unpair</button>
      </div>
    {/if}
    {#if status?.message}
      <p class="message">{status.message}</p>
    {/if}
    {#if error}
      <p class="message" role="alert">{error}</p>
    {/if}

    <h3>Appearance</h3>
    <form onsubmit={(e) => e.preventDefault()}>
      <label>
        <span>Theme</span>
        <select aria-label="Theme" value={theme.id} onchange={(e) => setTheme(e.currentTarget.value)}>
          {#each THEMES as t (t.id)}<option value={t.id}>{t.label}</option>{/each}
        </select>
      </label>
    </form>
    <p class="hint">Dark mode follows your Mac.</p>

    <h3>Calendar</h3>
    <fieldset>
      <legend>Week starts on</legend>
      <label class="radio"><input type="radio" name="week-start" checked={weekStart === 1} onchange={() => chooseWeekStart(1)} /> Monday</label>
      <label class="radio"><input type="radio" name="week-start" checked={weekStart === 0} onchange={() => chooseWeekStart(0)} /> Sunday</label>
    </fieldset>

    <h3>Reminders</h3>
    <p class="hint">
      Reminders appear as macOS notifications, also when the window is closed: Calm Calendar keeps running in the
      menu bar (quit it there or with ⌘Q). If none appear, allow Calm Calendar in System Settings → Notifications.
    </p>

    <h3>Import and export</h3>
    {#if !icsFile}
      <div class="actions first">
        <button class="primary" onclick={pickIcs} disabled={busy}>Import .ics…</button>
      </div>
    {:else}
      <p class="hint">
        <strong>{icsFile.file_name}</strong>: {plural(icsFile.preview.events, "event")}{#if icsFile.preview.exceptions}, {plural(icsFile.preview.exceptions, "changed occurrence")}{/if}{#if icsFile.preview.skipped}; {plural(icsFile.preview.skipped, "item")} can't be imported{/if}.
      </p>
      <form onsubmit={(e) => { e.preventDefault(); importIcs(); }}>
        <label>
          <span>Into</span>
          <select bind:value={importTarget}>
            <option value="">A new calendar…</option>
            {#each calendars as c (c.id)}<option value={c.id}>{c.glyph} {c.name}</option>{/each}
          </select>
        </label>
        {#if importTarget === ""}
          <label>
            <span>New calendar's name</span>
            <input type="text" bind:value={newCalendarName} spellcheck="false" autocomplete="off" />
          </label>
        {/if}
        <div class="actions">
          <button class="primary" type="submit" disabled={busy}>{busy ? "Importing…" : "Import"}</button>
          <button class="link" type="button" onclick={() => (icsFile = null)} disabled={busy}>Cancel</button>
        </div>
      </form>
    {/if}
    {#if summary}
      <div class="summary" role="status">
        <p>
          Into {summary.calendar_name}{summary.created_calendar ? " (new)" : ""}: {plural(summary.imported, "new event")}{#if summary.updated}, {summary.updated} updated{/if}{#if summary.unchanged}, {summary.unchanged} unchanged{/if}.
        </p>
        {#if summary.skipped.length}
          <p>Skipped {plural(summary.skipped.length, "item")}:</p>
          <ul>{#each summary.skipped as k, i (i)}<li>{k.title} — {k.reason}</li>{/each}</ul>
        {/if}
        {#if summary.unsupported}
          <p>
            {plural(summary.unsupported, "detail")} Calm doesn't use ({summary.unsupported_names.map(([n, c]) => (c > 1 ? `${n} ×${c}` : n)).join(", ")})
            {summary.unsupported === 1 ? "was" : "were"} kept at the end of the descriptions, under “Imported details”.
          </p>
        {/if}
        {#if summary.labels_created.length}<p>New labels: {summary.labels_created.join(", ")}.</p>{/if}
        {#each summary.notes as n, i (i)}<p>{n}</p>{/each}
        <p class="hint">⌘Z undoes the whole import.</p>
      </div>
    {/if}
    <div class="actions">
      <select bind:value={exportTarget} aria-label="Calendar to export">
        <option value="">All calendars</option>
        {#each calendars as c (c.id)}<option value={c.id}>{c.glyph} {c.name}</option>{/each}
      </select>
      <button class="primary" onclick={exportIcs} disabled={busy}>Export calendar…</button>
    </div>
    {#if exported}<p class="hint export">{exported}</p>{/if}
    {#if ioError}<p class="message" role="alert">{ioError}</p>{/if}
  </div>
</div>

<style>
  .scrim {
    position: fixed;
    inset: 0;
    z-index: 50;
    background: color-mix(in srgb, var(--color-background) 70%, transparent);
    display: grid;
    place-items: center;
  }
  .panel {
    width: min(440px, calc(100vw - 2 * var(--space-5)));
    max-height: calc(100vh - 2 * var(--space-5));
    overflow-y: auto;
    background: var(--color-surface);
    border: var(--size-hairline) solid var(--color-hairline);
    border-radius: var(--shape-radius-large);
    box-shadow: var(--shape-shadow);
    padding: var(--space-5);
    outline: none;
  }
  header {
    display: flex;
    justify-content: space-between;
    align-items: baseline;
    margin-bottom: var(--space-4);
  }
  h2 {
    font-size: var(--font-size-section);
  }
  h3 {
    font-size: var(--font-size-small);
    font-weight: var(--font-weight-medium);
    padding-bottom: var(--space-1);
    margin: var(--space-5) 0 var(--space-3);
    border-bottom: var(--size-hairline) solid var(--color-hairline);
  }
  header + h3 {
    margin-top: 0;
  }
  .hint,
  .message {
    font-size: var(--font-size-small);
    color: var(--color-ink-secondary);
    margin: 0 0 var(--space-3);
  }
  .message {
    color: var(--color-ink);
    margin-top: var(--space-3);
  }
  form label {
    display: block;
    margin-bottom: var(--space-3);
    font-size: var(--font-size-small);
  }
  form label span {
    display: block;
    color: var(--color-ink-secondary);
    font-size: var(--font-size-caption);
  }
  dl {
    display: grid;
    grid-template-columns: max-content 1fr;
    gap: var(--space-1) var(--space-4);
    margin: 0;
    font-size: var(--font-size-small);
  }
  dt {
    color: var(--color-ink-secondary);
  }
  dd {
    margin: 0;
    overflow-wrap: anywhere;
  }
  .actions {
    display: flex;
    gap: var(--space-4);
    align-items: center;
    margin-top: var(--space-4);
  }
  .actions.first {
    margin-top: 0;
  }
  select {
    font: inherit;
    font-size: var(--font-size-small);
  }
  form label select {
    display: block;
  }
  .summary {
    margin-top: var(--space-3);
    font-size: var(--font-size-small);
  }
  .summary p,
  .summary ul {
    margin: 0 0 var(--space-2);
  }
  .summary ul {
    padding-left: var(--space-4);
  }
  .export {
    margin-top: var(--space-2);
    overflow-wrap: anywhere;
  }
  .primary {
    border: var(--size-hairline) solid var(--color-ink);
    border-radius: var(--shape-radius);
    padding: var(--space-1) var(--space-3);
    font-size: var(--font-size-small);
  }
  .primary:hover:not(:disabled) {
    background: var(--color-ink);
    color: var(--color-background);
  }
  .primary:disabled {
    opacity: 0.5;
  }
  .link {
    font-size: var(--font-size-small);
    color: var(--color-ink-secondary);
    text-decoration: underline;
    text-underline-offset: 3px;
  }
  .link:hover {
    color: var(--color-ink);
  }
  fieldset {
    border: none;
    margin: 0;
    padding: 0;
    font-size: var(--font-size-small);
    display: flex;
    gap: var(--space-4);
    align-items: center;
  }
  legend {
    float: left;
    color: var(--color-ink-secondary);
    margin-right: var(--space-2);
  }
  .radio {
    display: flex;
    gap: var(--space-1);
    align-items: center;
    cursor: pointer;
  }
  input[type="radio"] {
    accent-color: var(--color-ink);
  }
</style>
