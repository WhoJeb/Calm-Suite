<!--
  Settings: sync with the Calm server (pair with the server's pairing code,
  like Calm Calendar; then status, Sync now, Unpair) and the synced
  preferences (rate, goals, idle, reminders, rounding). The look is Meridian;
  light and dark follow the Mac.

  The token the server hands back at pairing stays in Rust; the UI never sees it.
-->
<script lang="ts">
  import * as api from "$lib/api";
  import { app } from "$lib/app.svelte";
  import { centsToDollars, clock, dollarsToCents } from "$lib/format";
  import { syncText } from "$lib/syncText";
  import { errorText } from "$lib/errorText";
  import Header from "./Header.svelte";

  let url = $state(app.sync?.server_url ?? "");
  let code = $state("");
  let busy = $state(false);
  let syncNote = $state("");
  let error = $state("");
  let saved = $state("");

  const s = $derived(app.settings);

  async function pair() {
    busy = true;
    syncNote = "Pairing…";
    try {
      app.sync = await api.pairDevice(url.trim(), code.trim());
      code = "";
      syncNote = "";
      await app.loadAll();
    } catch (e) {
      syncNote = errorText(e);
    } finally {
      busy = false;
    }
  }
  async function unpair() {
    busy = true;
    try {
      const [status, note] = await api.unpairDevice();
      app.sync = status;
      syncNote = note ?? "";
    } catch (e) {
      syncNote = errorText(e);
    } finally {
      busy = false;
    }
  }
  async function syncNow() {
    syncNote = "Syncing…";
    try {
      app.sync = await api.syncNow();
      syncNote = "";
      await app.loadAll();
    } catch (e) {
      syncNote = errorText(e);
    }
  }

  async function set(field: string, value: unknown) {
    error = "";
    saved = "";
    try {
      app.settings = await api.updateSettings({ [field]: value });
      saved = "Saved.";
      await app.loadEntries(); // rates and rounding change what entries show
    } catch (e) {
      error = errorText(e);
    }
  }
  function setNumber(field: string, text: string, scale = 1) {
    const n = Number(text);
    if (text.trim() === "" || !Number.isFinite(n) || n < 0) return void (error = "Please type a number, 0 or more.");
    set(field, Math.round(n * scale));
  }
  function setRate(text: string) {
    const c = dollarsToCents(text);
    if (c === undefined || c === null) return void (error = "Rate must be a number like 100 or 120.50.");
    set("default_rate_cents", c);
  }
</script>

<Header eyebrow="Calm Time" title="Settings" />

<div class="body">
  <div class="inner">
    <section class="card">
      <div class="eyebrow">Sync</div>
      {#if !app.sync?.paired}
        <p class="muted small">
          Calm Time works fully on this Mac. Pair it with your Calm server to share entries with your phone and Ada.
          The pairing code is in the server's settings (the same one Calm Calendar uses).
        </p>
        <form class="pair" onsubmit={(e) => { e.preventDefault(); pair(); }}>
          <div class="grid">
            <label class="field"><span>Server address</span><input type="url" bind:value={url} placeholder="https://tower:8787" spellcheck="false" autocomplete="off" /></label>
            <label class="field"><span>Pairing code</span><input type="text" bind:value={code} spellcheck="false" autocomplete="off" /></label>
          </div>
          <div class="buttons">
            <button class="btn primary" type="submit" disabled={busy || !url.trim() || !code.trim()}>{busy ? "Pairing…" : "Pair this Mac"}</button>
          </div>
        </form>
      {:else}
        <dl>
          <dt>Server</dt><dd class="num">{app.sync.server_url}</dd>
          <dt>This Mac</dt><dd>{app.sync.device_name ?? "—"}</dd>
        </dl>
        <div class="buttons">
          <button class="btn primary" onclick={syncNow} disabled={busy || app.sync.mode === "syncing"}>Sync now</button>
          <button class="btn ghost" onclick={unpair} disabled={busy}>Unpair</button>
        </div>
      {/if}
      {#if app.sync}
        <p class="status">
          <span class="led {app.sync.mode}"></span>{syncText(app.sync)}{#if app.sync.error}<span class="muted">{" "}— {app.sync.error}</span>{/if}
        </p>
        {#if app.sync.rejected}<p class="muted small">The server refused: {app.sync.rejected}</p>{/if}
        {#if app.sync.last_synced_at && app.sync.mode !== "synced"}<p class="muted small">Last synced {clock(app.sync.last_synced_at)}</p>{/if}
      {/if}
      {#if syncNote}<p class="muted small">{syncNote}</p>{/if}
    </section>

    {#if s}
      <section class="card">
        <div class="eyebrow">Money</div>
        <div class="grid">
          <label class="field"><span>Currency</span><input type="text" value="A$ ({s.currency})" disabled /></label>
          <label class="field"><span>Default rate, A$ per hour</span>
            <input type="text" class="num" value={centsToDollars(s.default_rate_cents)} onchange={(e) => setRate(e.currentTarget.value)} /></label>
        </div>
      </section>

      <section class="card">
        <div class="eyebrow">Goals</div>
        <div class="grid">
          <label class="field"><span>Daily goal, hours</span>
            <input type="text" class="num" value={s.daily_goal_minutes / 60} onchange={(e) => setNumber("daily_goal_minutes", e.currentTarget.value, 60)} /></label>
          <label class="field"><span>Weekly goal, hours</span>
            <input type="text" class="num" value={s.weekly_goal_minutes / 60} onchange={(e) => setNumber("weekly_goal_minutes", e.currentTarget.value, 60)} /></label>
        </div>
      </section>

      <section class="card">
        <div class="eyebrow">Timer</div>
        <div class="grid">
          <label class="field"><span>Ask about idle time after, minutes (0 = never)</span>
            <input type="text" class="num" value={s.idle_minutes} onchange={(e) => setNumber("idle_minutes", e.currentTarget.value)} /></label>
          <label class="field"><span>Remind me when a timer runs for, hours (0 = never)</span>
            <input type="text" class="num" value={s.long_timer_hours} onchange={(e) => setNumber("long_timer_hours", e.currentTarget.value)} /></label>
          <label class="field"><span>Round each entry in reports to</span>
            <select value={s.rounding_minutes} onchange={(e) => set("rounding_minutes", Number(e.currentTarget.value))}>
              {#each [0, 1, 5, 6, 10, 15, 30, 60] as m (m)}<option value={m}>{m === 0 ? "Off" : `${m} minutes`}</option>{/each}
            </select></label>
          <label class="field"><span>Home time zone</span><input type="text" value={s.home_timezone} disabled /></label>
        </div>
        <p class="muted small">Weeks start on Monday. Global shortcut: <kbd>⌃⌥Space</kbd> starts typing or stops the timer. Light and dark follow your Mac.</p>
      </section>
      {#if error}<p class="error" role="alert">{error}</p>{:else if saved}<p class="muted small">{saved}</p>{/if}
    {/if}
  </div>
</div>

<style>
  .body {
    flex: 1;
    min-height: 0;
    overflow-y: auto;
  }
  .inner {
    max-width: 780px;
    padding: 22px 28px 48px;
    display: flex;
    flex-direction: column;
    gap: 14px;
  }
  section {
    padding: 20px 22px;
    display: flex;
    flex-direction: column;
    gap: 14px;
  }
  .grid {
    display: grid;
    grid-template-columns: 1fr 1fr;
    gap: 14px 18px;
  }
  .pair {
    display: flex;
    flex-direction: column;
    gap: 14px;
  }
  dl {
    display: grid;
    grid-template-columns: max-content 1fr;
    gap: 6px 18px;
    margin: 0;
    align-items: baseline;
    font-size: 14.5px;
  }
  dt {
    color: var(--color-ink-secondary);
    font-size: 13px;
    font-weight: 600;
  }
  dd {
    margin: 0;
    font-weight: 500;
  }
  .buttons {
    display: flex;
    gap: 8px;
    align-items: center;
  }
  .status {
    display: flex;
    align-items: center;
    gap: 8px;
    font-size: 14px;
  }
  .led {
    width: 8px;
    height: 8px;
    border-radius: 50%;
    background: var(--color-ink-secondary);
    flex: none;
  }
  .led.synced {
    background: var(--color-now);
  }
  .led.syncing {
    background: var(--color-accent);
  }
  .led.offline {
    background: #e5a04a;
  }
</style>
