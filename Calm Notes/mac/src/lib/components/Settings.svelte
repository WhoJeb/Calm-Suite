<!--
  Settings: pair this Mac with the home server (the same pairing code and
  `/v1/devices` flow as Calm Calendar and Calm Time), sync now, unpair, and
  the data folder. The look is Meridian; light and dark follow macOS. Before
  pairing, everything works locally and waits in the outbox.
-->
<script lang="ts">
  import * as api from "$lib/api";
  import { app } from "$lib/app.svelte";
  import { stamp } from "$lib/format";

  let url = $state(app.sync?.server_url ?? "");
  let code = $state("");
  let busy = $state(false);
  let message = $state<string | null>(null);
  let folder = $state("");

  $effect(() => {
    api.dataFolder().then((f) => (folder = f)).catch(() => {});
    app.hints = [];
  });

  async function pair(e: Event) {
    e.preventDefault();
    busy = true;
    message = null;
    try {
      app.sync = await api.pair(url.trim(), code.trim());
      code = "";
      message = "Paired. Syncing now.";
    } catch (err) {
      message = String(err);
    } finally {
      busy = false;
    }
  }

  async function unpair() {
    busy = true;
    try {
      app.sync = await api.unpair();
      message = "Unpaired. Your notes stay on this Mac.";
    } catch (err) {
      message = String(err);
    } finally {
      busy = false;
    }
  }
</script>

<div class="settings">
  <div class="eyebrow">Calm Notes</div>
  <h1 class="title">Settings</h1>

  <section class="card">
    <div class="lab"><span>Sync</span></div>
    {#if app.sync?.paired}
      <div class="kv"><span>Server</span><span class="v">{app.sync.server_url}</span></div>
      <div class="kv"><span>This Mac</span><span class="v">{app.sync.device_name}</span></div>
      <div class="kv"><span>State</span><span class="v">{app.sync.state}{app.sync.message ? ` · ${app.sync.message}` : ""}</span></div>
      <div class="kv"><span>Last sync</span><span class="v">{app.sync.last_synced_at ? stamp(app.sync.last_synced_at) : "never"}</span></div>
      <div class="kv"><span>Waiting</span><span class="v">{app.sync.pending_count} change{app.sync.pending_count === 1 ? "" : "s"}</span></div>
      <div class="actions">
        <button class="btn" onclick={() => api.syncNow()} disabled={busy}>Sync now</button>
        <button class="btn ghost" onclick={unpair} disabled={busy}>Unpair</button>
      </div>
    {:else}
      <p class="hint">Pair with your home server to sync with your other devices. Until then, everything is kept on this Mac{app.sync?.pending_count ? ` (${app.sync.pending_count} changes waiting)` : ""}.</p>
      <form onsubmit={pair}>
        <label><span>Server address</span><input class="field" type="url" bind:value={url} placeholder="http://tower:8787" spellcheck="false" autocomplete="off" required /></label>
        <label><span>Pairing code</span><input class="field" type="password" bind:value={code} spellcheck="false" autocomplete="off" required /></label>
        <button class="btn" type="submit" disabled={busy}>{busy ? "Pairing…" : "Pair"}</button>
      </form>
    {/if}
    {#if message}<p class="msg">{message}</p>{/if}
  </section>

  <section class="card">
    <div class="lab"><span>Look</span></div>
    <p class="hint">Meridian, the look of the whole Calm suite. Light and dark follow macOS.</p>
  </section>

  <section class="card">
    <div class="lab"><span>Data</span></div>
    <div class="kv"><span>Folder</span><span class="v">{folder}</span></div>
    <div class="actions"><button class="btn ghost" onclick={() => api.reindex()}>Rebuild search index</button></div>
  </section>
</div>

<style>
  .settings {
    max-width: 680px;
    padding: 34px 56px 60px;
  }
  .title {
    margin: 2px 0 26px;
  }
  .card {
    background: var(--surface);
    border-radius: 18px;
    padding: 20px 22px;
    margin-bottom: 16px;
  }
  .lab {
    margin-bottom: 12px;
  }
  .kv {
    display: grid;
    grid-template-columns: 120px 1fr;
    font-size: 14px;
    min-height: 32px;
    align-items: center;
  }
  .kv > span:first-child {
    color: var(--ink2);
    font-size: 13px;
  }
  .v {
    word-break: break-all;
    font-variant-numeric: tabular-nums;
  }
  form {
    display: flex;
    flex-direction: column;
    gap: 12px;
    max-width: 400px;
  }
  label {
    display: flex;
    flex-direction: column;
    gap: 6px;
    font-size: 13px;
    color: var(--ink2);
  }
  label .field {
    background: var(--bg);
    color: var(--ink);
  }
  .actions {
    display: flex;
    gap: 10px;
    margin-top: 14px;
  }
  form .btn {
    align-self: flex-start;
  }
  .hint {
    font-size: 14px;
    color: var(--ink2);
    margin: 0 0 14px;
    line-height: 1.5;
  }
  .card .hint:last-child {
    margin-bottom: 0;
  }
  .msg {
    font-size: 13px;
    color: var(--ink2);
    margin: 12px 0 0;
  }
</style>
