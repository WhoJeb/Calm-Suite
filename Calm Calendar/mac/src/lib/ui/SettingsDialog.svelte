<!--
  Settings: how the calendar behaves on this Mac (week start, what it opens on,
  new-event length and calendar, a second time zone, week numbers), how it
  looks (match the Mac, light, dark), and sync with your Calm server (pair,
  status, Sync now, Unpair). Preferences are per device ($lib/prefs).
-->
<script lang="ts">
  import { onMount } from "svelte";
  import * as api from "$lib/api";
  import { errorText } from "$lib/errorText";
  import { prefs, setPref, type Appearance, type OpenOn } from "$lib/prefs.svelte";
  import { sync, watchSyncStatus } from "$lib/syncStatus.svelte";
  import { ago } from "$lib/syncText";
  import type { Calendar } from "$lib/types";
  import Dialog from "./Dialog.svelte";
  import Icon from "./Icon.svelte";
  import { minutesWords, zoneCity } from "./look";

  interface Props {
    calendars: Calendar[];
    timeZone: string;
    onClose: () => void;
  }
  let { calendars, timeZone, onClose }: Props = $props();

  const allZones: string[] = (Intl as unknown as { supportedValuesOf?: (k: string) => string[] }).supportedValuesOf?.("timeZone") ?? [];

  let serverUrl = $state("");
  let code = $state("");
  let busy = $state(false);
  let error = $state<string | null>(null);
  let now = $state(new Date());
  let zoneText = $state(prefs.secondZone?.replaceAll("_", " ") ?? "");

  let status = $derived(sync.status);
  let paired = $derived(!!status?.paired);

  onMount(() => {
    watchSyncStatus();
    api.getSyncStatus().then(
      (s) => {
        sync.status = s;
        serverUrl = s.server_url;
      },
      (e) => (error = errorText(e)),
    );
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
    }
  }
  const pair = () => run(async () => {
    sync.status = await api.pairDevice(serverUrl.trim(), code.trim());
    code = "";
  });
  const unpair = () => run(async () => (sync.status = await api.unpairDevice()));
  const syncNow = () => run(async () => (sync.status = await api.syncNow()));

  function chooseZone() {
    const typed = zoneText.trim().replaceAll(" ", "_").toLowerCase();
    if (!typed) {
      setPref("secondZone", null);
      return;
    }
    const z = allZones.find((x) => x.toLowerCase() === typed) ?? allZones.find((x) => x.toLowerCase().endsWith("/" + typed));
    if (z) setPref("secondZone", z);
    zoneText = prefs.secondZone?.replaceAll("_", " ") ?? "";
  }

  const LENGTHS = [15, 30, 45, 60, 90, 120];
  const OPEN_ON: [OpenOn, string][] = [["last", "Where I left off"], ["month", "Month"], ["week", "Week"], ["day", "Day"], ["agenda", "Agenda"]];
  const LOOKS: [Appearance, string][] = [["system", "Match Mac"], ["light", "Light"], ["dark", "Dark"]];

  const STATE_WORDS: Record<string, string> = { idle: "Up to date", syncing: "Syncing…", offline: "Offline", error: "Problem", unpaired: "Not paired" };
</script>

<Dialog label="Settings" width={880} onClose={onClose}>
  <div class="wrap">
    <header>
      <div>
        <h2>Settings</h2>
        <p class="muted">These apply to this Mac. Your calendars and events sync through your server.</p>
      </div>
      <button class="icon-btn" onclick={onClose} aria-label="Close"><Icon name="close" /></button>
    </header>

    <div class="cols">
      <section>
        <p class="eyebrow">Calendar</p>
        <label class="row">
          <span>Week starts on</span>
          <select value={String(prefs.weekStartsOn)} onchange={(e) => setPref("weekStartsOn", e.currentTarget.value === "0" ? 0 : 1)}>
            <option value="1">Monday</option><option value="0">Sunday</option>
          </select>
        </label>
        <label class="row">
          <span>Open on</span>
          <select value={prefs.openOn} onchange={(e) => setPref("openOn", e.currentTarget.value as OpenOn)}>
            {#each OPEN_ON as [v, l] (v)}<option value={v}>{l}</option>{/each}
          </select>
        </label>
        <label class="row">
          <span>New events last</span>
          <select value={String(prefs.defaultLength)} onchange={(e) => setPref("defaultLength", Number(e.currentTarget.value))}>
            {#each LENGTHS as m (m)}<option value={String(m)}>{minutesWords(m)}</option>{/each}
          </select>
        </label>
        <label class="row">
          <span>New events go in</span>
          <select value={prefs.defaultCalendarId ?? ""} onchange={(e) => setPref("defaultCalendarId", e.currentTarget.value || null)}>
            <option value="">First shown calendar</option>
            {#each calendars as c (c.id)}<option value={c.id}>{c.name}</option>{/each}
          </select>
        </label>
        <label class="row">
          <span>Second time zone<small>Beside the hours in Week and Day</small></span>
          <input type="text" list="zones2" bind:value={zoneText} onchange={chooseZone} placeholder="None" spellcheck="false" />
          <datalist id="zones2">{#each allZones as z (z)}<option value={z.replaceAll("_", " ")}></option>{/each}</datalist>
        </label>
        <label class="row">
          <span>Week numbers<small>Down the side of the month</small></span>
          <input type="checkbox" class="switch" role="switch" checked={prefs.weekNumbers} onchange={(e) => setPref("weekNumbers", e.currentTarget.checked)} />
        </label>
        <p class="note">Times are 24-hour. Your time zone: {zoneCity(timeZone)}.</p>
      </section>

      <section>
        <p class="eyebrow">Look</p>
        <div class="seg" role="radiogroup" aria-label="Appearance">
          {#each LOOKS as [v, l] (v)}
            <button role="radio" aria-checked={prefs.appearance === v} class:on={prefs.appearance === v} onclick={() => setPref("appearance", v)}>{l}</button>
          {/each}
        </div>

        <p class="eyebrow gap">Reminders</p>
        <p class="note">Reminders come as Mac notifications, also with the window closed: Calm Calendar stays in the menu bar
          (quit it there or with ⌘Q). If none appear, allow Calm Calendar in System Settings → Notifications.
          Each calendar's default reminders are set in Calendars.</p>
      </section>
    </div>

    <section class="sync">
      <div class="sync-head">
        <Icon name="sync" />
        <p class="eyebrow">Sync</p>
      </div>
      {#if !paired}
        <p class="note">Pair this Mac with your Calm server to share calendars with your other devices. The pairing code is in the server's settings.</p>
        <form class="pair" onsubmit={(e) => { e.preventDefault(); pair(); }}>
          <input type="url" bind:value={serverUrl} placeholder="https://server.tailnet.ts.net:8787" spellcheck="false" aria-label="Server address" />
          <input type="text" bind:value={code} placeholder="Pairing code" spellcheck="false" aria-label="Pairing code" />
          <button class="btn primary" type="submit" disabled={busy || !code.trim() || !serverUrl.trim()}>{busy ? "Pairing…" : "Pair this Mac"}</button>
        </form>
      {:else if status}
        <div class="status">
          <span class="led" class:ok={status.state === "idle"}></span>
          <div class="what">
            <b>{status.server_url}</b>
            <span class="muted">{STATE_WORDS[status.state] ?? status.state} · {status.last_synced_at ? `synced ${ago(status.last_synced_at, now)}` : "never synced"}{#if status.pending_count}{" · "}{status.pending_count === 1 ? "1 change" : `${status.pending_count} changes`} waiting{/if} · {status.device_name ?? "this Mac"}</span>
          </div>
          <button class="btn outline" onclick={syncNow} disabled={busy || status.state === "syncing"}>Sync now</button>
          <button class="btn danger" onclick={unpair} disabled={busy}>Unpair</button>
        </div>
      {/if}
      {#if status?.message}<p class="note">{status.message}</p>{/if}
      {#if error}<p class="error" role="alert">{error}</p>{/if}
    </section>
  </div>
</Dialog>

<style>
  .wrap {
    padding: 22px 26px 22px;
  }
  header {
    display: flex;
    justify-content: space-between;
    align-items: flex-start;
    margin-bottom: 10px;
  }
  h2 {
    font-size: 26px;
    font-weight: 900;
    letter-spacing: -0.02em;
  }
  header p {
    margin: 2px 0 0;
    font-size: 13px;
  }
  .cols {
    display: grid;
    grid-template-columns: 1.15fr 1fr;
    gap: 36px;
  }
  .eyebrow {
    margin: 14px 0 6px;
    font-size: 11px;
  }
  .eyebrow.gap {
    margin-top: 24px;
  }
  .row {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 16px;
    min-height: 44px;
    border-bottom: 1px solid var(--color-hairline);
    font-size: 14px;
  }
  .row > span {
    display: flex;
    flex-direction: column;
  }
  small {
    font-size: 12px;
    color: var(--color-ink-secondary);
  }
  .row select,
  .row input[type="text"] {
    width: 190px;
    flex: none;
  }
  .note {
    font-size: 12px;
    color: var(--color-ink-secondary);
    margin: 10px 0 0;
    line-height: 1.5;
  }
  .seg {
    display: inline-flex;
    padding: 4px;
    border-radius: 999px;
    border: 1px solid var(--color-hairline);
    background: var(--color-background);
  }
  .seg button {
    padding: 0 16px;
    height: 32px;
    border-radius: 999px;
    font-weight: 600;
    color: var(--color-ink-secondary);
  }
  .seg button.on {
    background: var(--color-segment-active);
    color: var(--color-accent-strong);
  }
  .sync {
    margin-top: 22px;
    padding: 14px 16px;
    border-radius: 14px;
    background: var(--color-background);
  }
  .sync-head {
    display: flex;
    align-items: center;
    gap: 8px;
    color: var(--color-ink-secondary);
  }
  .sync-head .eyebrow {
    margin: 0;
  }
  .pair {
    display: grid;
    grid-template-columns: 1.4fr 1fr auto;
    gap: 8px;
    margin-top: 10px;
  }
  .status {
    display: flex;
    align-items: center;
    gap: 12px;
    margin-top: 10px;
  }
  .led {
    width: 9px;
    height: 9px;
    border-radius: 50%;
    background: #e5a04a;
    flex: none;
  }
  .led.ok {
    background: var(--color-now);
  }
  .what {
    flex: 1;
    min-width: 0;
    display: flex;
    flex-direction: column;
    font-size: 14px;
  }
  .what span {
    font-size: 12px;
  }
  .error {
    color: #e5747a;
    font-size: 13px;
    margin: 8px 0 0;
  }
</style>
