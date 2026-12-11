<!--
  Settings: the sync server (address, token, Sync now, status) and the
  synced preferences (rate, goals, idle, reminders, rounding).

  The token is never shown back: Rust only tells the UI whether one is saved.
  Leave the token field empty to keep the saved one.
-->
<script lang="ts">
  import * as api from "$lib/api";
  import { app } from "$lib/app.svelte";
  import { centsToDollars, clock, dollarsToCents } from "$lib/format";
  import { syncText } from "$lib/syncText";
  import { errorText } from "$lib/errorText";

  let url = $state(app.sync?.server_url ?? "");
  let token = $state("");
  let syncNote = $state("");
  let error = $state("");
  let saved = $state("");

  const s = $derived(app.settings);

  async function connect() {
    syncNote = "Connecting…";
    try {
      app.sync = await api.setServer(url.trim(), token.trim() ? token.trim() : null);
      token = "";
      syncNote = "";
      await app.loadAll();
    } catch (e) {
      syncNote = errorText(e);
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

<div class="settings">
  <h1>Settings</h1>

  <section>
    <h2>Sync</h2>
    <p class="small secondary">
      Calm Time works fully on this Mac. To share entries with your phone and Ada, point it at your Calm server
      (e.g. <span class="num">http://tower:8787</span> over Tailscale) with a device token.
    </p>
    <label><span class="caption">Server address (empty = local only)</span><input type="url" bind:value={url} placeholder="http://tower:8787" /></label>
    <label>
      <span class="caption">Device token {app.sync?.has_token ? "(one is saved — leave empty to keep it)" : ""}</span>
      <input type="password" bind:value={token} autocomplete="off" placeholder={app.sync?.has_token ? "••••••••" : "paste the token"} />
    </label>
    <div class="buttons">
      <button class="button" onclick={connect}>Save</button>
      <button class="action" onclick={syncNow} disabled={!app.sync?.server_url}>Sync now</button>
    </div>
    {#if app.sync}
      <p class="small">
        {syncText(app.sync)}{#if app.sync.error}<span class="secondary">{" "}— {app.sync.error}</span>{/if}
      </p>
      {#if app.sync.rejected}<p class="caption">The server refused: {app.sync.rejected}</p>{/if}
      {#if app.sync.last_synced_at && app.sync.mode !== "synced"}<p class="caption">Last synced {clock(app.sync.last_synced_at)}</p>{/if}
    {/if}
    {#if syncNote}<p class="caption">{syncNote}</p>{/if}
  </section>

  {#if s}
    <section>
      <h2>Money</h2>
      <div class="grid">
        <label><span class="caption">Currency</span><input type="text" value="A$ ({s.currency})" disabled /></label>
        <label><span class="caption">Default rate, A$ per hour</span>
          <input type="text" class="num" value={centsToDollars(s.default_rate_cents)} onchange={(e) => setRate(e.currentTarget.value)} /></label>
      </div>
    </section>

    <section>
      <h2>Goals</h2>
      <div class="grid">
        <label><span class="caption">Daily goal, hours</span>
          <input type="text" class="num" value={s.daily_goal_minutes / 60} onchange={(e) => setNumber("daily_goal_minutes", e.currentTarget.value, 60)} /></label>
        <label><span class="caption">Weekly goal, hours</span>
          <input type="text" class="num" value={s.weekly_goal_minutes / 60} onchange={(e) => setNumber("weekly_goal_minutes", e.currentTarget.value, 60)} /></label>
      </div>
    </section>

    <section>
      <h2>Timer</h2>
      <div class="grid">
        <label><span class="caption">Ask about idle time after, minutes (0 = never)</span>
          <input type="text" class="num" value={s.idle_minutes} onchange={(e) => setNumber("idle_minutes", e.currentTarget.value)} /></label>
        <label><span class="caption">Remind me when a timer runs for, hours (0 = never)</span>
          <input type="text" class="num" value={s.long_timer_hours} onchange={(e) => setNumber("long_timer_hours", e.currentTarget.value)} /></label>
        <label><span class="caption">Round each entry in reports to</span>
          <select value={s.rounding_minutes} onchange={(e) => set("rounding_minutes", Number(e.currentTarget.value))}>
            {#each [0, 1, 5, 6, 10, 15, 30, 60] as m (m)}<option value={m}>{m === 0 ? "Off" : `${m} minutes`}</option>{/each}
          </select></label>
        <label><span class="caption">Home time zone</span><input type="text" value={s.home_timezone} disabled /></label>
      </div>
      <p class="caption">Weeks start on Monday. Global shortcut: ⌃⌥Space starts typing or stops the timer.</p>
    </section>
    {#if error}<p class="small" role="alert">{error}</p>{:else if saved}<p class="caption">{saved}</p>{/if}
  {/if}
</div>

<style>
  .settings {
    max-width: 640px;
    padding: var(--space-5) var(--space-6) var(--space-6);
  }
  h1 {
    font-size: var(--font-size-title);
  }
  section {
    margin-top: var(--space-5);
    display: flex;
    flex-direction: column;
    gap: var(--space-3);
  }
  h2 {
    font-size: var(--font-size-section);
    border-bottom: var(--size-hairline) solid var(--color-ink);
    padding-bottom: var(--space-1);
  }
  label {
    display: flex;
    flex-direction: column;
    gap: 2px;
  }
  .grid {
    display: grid;
    grid-template-columns: 1fr 1fr;
    gap: var(--space-3) var(--space-5);
  }
  .buttons {
    display: flex;
    gap: var(--space-4);
    align-items: baseline;
  }
  p {
    margin: 0;
  }
  input:disabled {
    color: var(--color-ink-secondary);
  }
</style>
