<!--
  Settings: pair this Mac with the home server (the same pairing code and
  `/v1/devices` flow as Calm Calendar and Calm Time), sync now, unpair, and
  pick the look (Switchboard by default, Paper selectable; light/dark follows
  macOS). Before pairing, everything works locally and waits in the outbox.
-->
<script lang="ts">
  import * as api from "$lib/api";
  import { app } from "$lib/app.svelte";
  import { stamp } from "$lib/format";
  import { THEMES } from "$lib/theme";

  let url = $state(app.sync?.server_url ?? "");
  let code = $state("");
  let busy = $state(false);
  let message = $state<string | null>(null);
  let folder = $state("");

  $effect(() => {
    api.dataFolder().then((f) => (folder = f)).catch(() => {});
    app.stripMode = "settings";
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
  <h1>Settings</h1>

  <section>
    <div class="lab"><span>Sync</span></div>
    {#if app.sync?.paired}
      <div class="kv"><span>Server</span><span class="mono">{app.sync.server_url}</span></div>
      <div class="kv"><span>This Mac</span><span class="mono">{app.sync.device_name}</span></div>
      <div class="kv"><span>State</span><span class="mono">{app.sync.state}{app.sync.message ? ` · ${app.sync.message}` : ""}</span></div>
      <div class="kv"><span>Last sync</span><span class="mono">{app.sync.last_synced_at ? stamp(app.sync.last_synced_at) : "never"}</span></div>
      <div class="kv"><span>Waiting</span><span class="mono">{app.sync.pending_count} change{app.sync.pending_count === 1 ? "" : "s"}</span></div>
      <div class="actions">
        <button class="btn" onclick={() => api.syncNow()} disabled={busy}>Sync now</button>
        <button class="btn quiet" onclick={unpair} disabled={busy}>Unpair</button>
      </div>
    {:else}
      <p class="hint">Pair with your home server to sync with your other devices. Until then, everything is kept on this Mac{app.sync?.pending_count ? ` (${app.sync.pending_count} changes waiting)` : ""}.</p>
      <form onsubmit={pair}>
        <label><span>Server address</span><input type="url" bind:value={url} placeholder="http://tower:8787" spellcheck="false" autocomplete="off" required /></label>
        <label><span>Pairing code</span><input type="password" bind:value={code} spellcheck="false" autocomplete="off" required /></label>
        <button class="btn" type="submit" disabled={busy}>{busy ? "Pairing…" : "Pair"}</button>
      </form>
    {/if}
    {#if message}<p class="msg">{message}</p>{/if}
  </section>

  <section>
    <div class="lab"><span>Look</span></div>
    <div class="themes">
      {#each THEMES as t (t.id)}
        <button class="theme" class:on={app.theme === t.id} onclick={() => app.setTheme(t.id)}>{t.label}</button>
      {/each}
    </div>
    <p class="hint">Light and dark follow macOS.</p>
  </section>

  <section>
    <div class="lab"><span>Data</span></div>
    <div class="kv"><span>Folder</span><span class="mono">{folder}</span></div>
    <div class="actions"><button class="btn quiet" onclick={() => api.reindex()}>Rebuild search index</button></div>
  </section>
</div>

<style>
  .settings {
    max-width: 620px;
    margin: 0 auto;
    padding: 30px 24px;
  }
  h1 {
    font: 600 26px/32px var(--sans);
    letter-spacing: -0.02em;
    margin: 0 0 18px;
  }
  section {
    margin-bottom: 28px;
  }
  .lab {
    margin-bottom: 8px;
  }
  .kv {
    display: grid;
    grid-template-columns: 110px 1fr;
    font-size: 13px;
    min-height: 26px;
    align-items: center;
  }
  .kv > span:first-child {
    color: var(--ink2);
    font-size: 12px;
  }
  .mono {
    font: 12px var(--mono);
    word-break: break-all;
  }
  form {
    display: flex;
    flex-direction: column;
    gap: 10px;
    max-width: 380px;
  }
  label {
    display: flex;
    flex-direction: column;
    gap: 4px;
    font-size: 12px;
    color: var(--ink2);
  }
  input {
    height: 30px;
    border: 1px solid var(--hair);
    border-radius: 7px;
    background: var(--surface);
    padding: 0 10px;
    font-size: 13px;
    outline: none;
  }
  input:focus {
    border-color: var(--ink3);
  }
  .actions {
    display: flex;
    gap: 10px;
    margin-top: 10px;
  }
  .btn {
    height: 28px;
    padding: 0 14px;
    border-radius: 7px;
    background: var(--ink);
    color: var(--surface);
    font-size: 12.5px;
    font-weight: 500;
    align-self: flex-start;
  }
  .btn.quiet {
    background: transparent;
    color: var(--ink);
    border: 1px solid var(--hair);
  }
  .btn:disabled {
    opacity: 0.5;
  }
  .hint {
    font-size: 12.5px;
    color: var(--ink2);
    margin: 0 0 12px;
  }
  .msg {
    font: 12px var(--mono);
    color: var(--ink2);
  }
  .themes {
    display: flex;
    gap: 8px;
  }
  .theme {
    height: 30px;
    padding: 0 14px;
    border: 1px solid var(--hair);
    border-radius: 7px;
    font-size: 13px;
  }
  .theme.on {
    background: var(--ink);
    color: var(--surface);
    border-color: var(--ink);
  }
</style>
