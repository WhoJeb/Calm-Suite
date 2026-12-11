<!-- /settings (spec §10): plain, in the current theme's colours. Rollover hour,
     gap threshold, time zone override, sources on/off, top-strip links, and the
     commitments list. Every change round-trips through /api/*; when the server
     refuses a value its own message is shown next to the form.
     Under `npm run dev`, `?fixture=1` uses an in-memory fake API. -->
<script lang="ts">
  import { onMount } from "svelte";
  import { api, ApiError, type CommitmentRow, type ProjectOption, type Settings } from "$lib/api";
  import { browserZone } from "$lib/snapshot";

  type Api = ReturnType<typeof api>;
  let client: Api = api();

  let settings = $state<Settings | null>(null);
  let projects = $state<ProjectOption[]>([]);
  let commitments = $state<CommitmentRow[]>([]);
  let loadError = $state<string | null>(null);

  // the settings form (strings while editing; numbers are parsed on save)
  let rollover = $state("6");
  let gapMin = $state("15");
  let tzOverride = $state("");
  let sources = $state({ time: true, calendar: true, notes: true, screen: false });
  let links = $state({ time: "", calendar: "", notes: "" });
  let notesScheme = $state("");
  let saving = $state(false);
  let formMsg = $state<{ ok: boolean; text: string } | null>(null);

  // commitments
  type Draft = { name: string; project_id: string; period: "day" | "week"; target: string; plan_prefix: string };
  const emptyDraft = (): Draft => ({ name: "", project_id: projects[0]?.id ?? "", period: "day", target: "30", plan_prefix: "" });
  let drafts = $state<Record<string, Draft>>({});
  let rowMsg = $state<Record<string, { ok: boolean; text: string }>>({});
  let adding = $state<Draft | null>(null);

  const zones: string[] = (() => {
    try {
      return (Intl as unknown as { supportedValuesOf(k: string): string[] }).supportedValuesOf("timeZone");
    } catch {
      return [];
    }
  })();

  const message = (e: unknown) => (e instanceof ApiError || e instanceof Error ? e.message : String(e));

  function fill(s: Settings) {
    settings = s;
    rollover = String(s.rollover_hour);
    gapMin = String(s.gap_min_minutes);
    tzOverride = s.tz_override ?? "";
    const on = s.sources_enabled ?? {};
    sources = { time: on.time ?? true, calendar: on.calendar ?? true, notes: on.notes ?? true, screen: on.screen ?? false };
    links = { time: s.links?.time ?? "", calendar: s.links?.calendar ?? "", notes: s.links?.notes ?? "" };
    notesScheme = s.notes_link_scheme ?? "";
  }

  function toDraft(c: CommitmentRow): Draft {
    return { name: c.name, project_id: c.project_id, period: c.period, target: String(c.target_minutes), plan_prefix: c.plan_prefix ?? "" };
  }

  onMount(async () => {
    if (import.meta.env.DEV && new URLSearchParams(location.search).get("fixture")) {
      const { mockFetch } = await import("$lib/fixtures/mockApi");
      client = api(mockFetch);
    }
    try {
      const [s, p, c] = await Promise.all([client.getSettings(), client.listProjects(), client.listCommitments()]);
      fill(s);
      projects = p;
      commitments = c;
      drafts = Object.fromEntries(c.map((x) => [x.id, toDraft(x)]));
    } catch (e) {
      loadError = message(e);
    }
  });

  /** "6" → 6, "" → NaN (sent as is so the server says what's wrong). */
  const num = (s: string) => (s.trim() === "" ? Number.NaN : Number(s));

  async function saveSettings(e: SubmitEvent) {
    e.preventDefault();
    saving = true;
    formMsg = null;
    try {
      const patch: Partial<Settings> = {
        rollover_hour: num(rollover),
        gap_min_minutes: num(gapMin),
        tz_override: tzOverride.trim() || null,
        sources_enabled: { ...sources },
        links: { time: links.time.trim() || null, calendar: links.calendar.trim() || null, notes: links.notes.trim() || null },
        notes_link_scheme: notesScheme.trim() || null,
      };
      fill(await client.putSettings(patch));
      formMsg = { ok: true, text: "Saved" };
    } catch (err) {
      formMsg = { ok: false, text: message(err) };
    } finally {
      saving = false;
    }
  }

  const payload = (d: Draft) => ({
    name: d.name.trim(),
    project_id: d.project_id,
    period: d.period,
    target_minutes: num(d.target),
    plan_prefix: d.plan_prefix.trim() || null,
  });

  async function saveRow(c: CommitmentRow) {
    try {
      const row = await client.updateCommitment(c.id, payload(drafts[c.id]));
      commitments = commitments.map((x) => (x.id === c.id ? row : x));
      drafts[c.id] = toDraft(row);
      rowMsg[c.id] = { ok: true, text: "Saved" };
    } catch (err) {
      rowMsg[c.id] = { ok: false, text: message(err) };
    }
  }

  async function removeRow(c: CommitmentRow) {
    try {
      await client.deleteCommitment(c.id);
      commitments = commitments.filter((x) => x.id !== c.id);
      delete drafts[c.id];
    } catch (err) {
      rowMsg[c.id] = { ok: false, text: message(err) };
    }
  }

  async function addRow() {
    if (!adding) return;
    try {
      const row = await client.createCommitment({ ...payload(adding), sort: commitments.length });
      commitments = [...commitments, row];
      drafts[row.id] = toDraft(row);
      adding = null;
      rowMsg.new = { ok: true, text: "Added" };
    } catch (err) {
      rowMsg.new = { ok: false, text: message(err) };
    }
  }

  const SOURCE_LABELS = [
    ["time", "Time", "Calm Time: timer, entries, goals"],
    ["calendar", "Calendar", "Calm Calendar events"],
    ["notes", "Notes", "Pinned and recent Calm Notes pages"],
    ["screen", "Screen", "Phone screen time (later phase)"],
  ] as const;
</script>

<svelte:head><title>Settings · Calm Dashboard</title></svelte:head>

<main>
  <header>
    <a href="/" class="back">← Dashboard</a>
    <h1>Settings</h1>
  </header>

  {#if loadError}
    <p class="err">Couldn't load settings: {loadError}</p>
  {:else if !settings}
    <p class="quiet">Loading…</p>
  {:else}
    <form onsubmit={saveSettings}>
      <section>
        <h2>Shift</h2>
        <label class="row">
          <span class="k">Rollover hour</span>
          <select bind:value={rollover}>
            {#each Array.from({ length: 13 }, (_, i) => i) as h (h)}
              <option value={String(h)}>{String(h).padStart(2, "0")}:00</option>
            {/each}
          </select>
          <span class="hint">The day ends at this local hour. 0–12.</span>
        </label>
        <label class="row">
          <span class="k">Gap threshold</span>
          <span class="with-unit"><input type="text" inputmode="numeric" bind:value={gapMin} size="4" /> min</span>
          <span class="hint">Shorter untracked stretches aren't gaps. 5–120.</span>
        </label>
        <label class="row">
          <span class="k">Time zone override</span>
          <input type="text" list="zones" bind:value={tzOverride} placeholder={browserZone() ?? "Australia/Sydney"} />
          <span class="hint">Empty: the browser's zone, else Calm Time's home zone.</span>
        </label>
        <datalist id="zones">
          {#each zones as z (z)}<option value={z}></option>{/each}
        </datalist>
      </section>

      <section>
        <h2>Sources</h2>
        {#each SOURCE_LABELS as [key, label, hint] (key)}
          <label class="row check">
            <span class="k">{label}</span>
            <input type="checkbox" bind:checked={sources[key]} />
            <span class="hint">{hint}</span>
          </label>
        {/each}
      </section>

      <section>
        <h2>Top-strip links</h2>
        {#each [["time", "Time"], ["calendar", "Calendar"], ["notes", "Notes"]] as const as [key, label] (key)}
          <label class="row">
            <span class="k">{label}</span>
            <input type="text" bind:value={links[key]} placeholder="none" />
            <span class="hint"></span>
          </label>
        {/each}
        <label class="row">
          <span class="k">Notes page links</span>
          <input type="text" bind:value={notesScheme} placeholder="calm-notes://page/" />
          <span class="hint">Prefix for opening a note from the dashboard.</span>
        </label>
      </section>

      <div class="actions">
        <button type="submit" disabled={saving}>{saving ? "Saving…" : "Save"}</button>
        {#if formMsg}<span class:err={!formMsg.ok} class:ok={formMsg.ok}>{formMsg.text}</span>{/if}
      </div>
    </form>

    <section class="commit">
      <h2>Commitments</h2>
      <div class="grid head">
        <span>Name</span><span>Calm Time project</span><span>Per</span><span>Target</span><span>Plan prefix</span><span></span>
      </div>
      {#each commitments as c (c.id)}
        {#if drafts[c.id]}
          <div class="grid">
            <input type="text" bind:value={drafts[c.id].name} aria-label="Name" />
            <select bind:value={drafts[c.id].project_id} aria-label="Project">
              {#each projects as p (p.id)}<option value={p.id}>{p.name}</option>{/each}
              {#if !projects.some((p) => p.id === c.project_id)}<option value={c.project_id}>{c.project_id}</option>{/if}
            </select>
            <select bind:value={drafts[c.id].period} aria-label="Period">
              <option value="day">day</option>
              <option value="week">week</option>
            </select>
            <span class="with-unit"><input type="text" inputmode="numeric" bind:value={drafts[c.id].target} size="4" aria-label="Target minutes" /> min</span>
            <input type="text" bind:value={drafts[c.id].plan_prefix} placeholder="none" aria-label="Plan prefix" />
            <span class="btns">
              <button type="button" onclick={() => saveRow(c)}>Save</button>
              <button type="button" class="ghost" onclick={() => removeRow(c)}>Remove</button>
            </span>
          </div>
          {#if rowMsg[c.id]}<p class="rowmsg" class:err={!rowMsg[c.id].ok} class:ok={rowMsg[c.id].ok}>{rowMsg[c.id].text}</p>{/if}
        {/if}
      {:else}
        <p class="quiet">No commitments yet.</p>
      {/each}

      {#if adding}
        <div class="grid new">
          <input type="text" bind:value={adding.name} placeholder="Reading" aria-label="Name" />
          <select bind:value={adding.project_id} aria-label="Project">
            {#each projects as p (p.id)}<option value={p.id}>{p.name}</option>{/each}
          </select>
          <select bind:value={adding.period} aria-label="Period">
            <option value="day">day</option>
            <option value="week">week</option>
          </select>
          <span class="with-unit"><input type="text" inputmode="numeric" bind:value={adding.target} size="4" aria-label="Target minutes" /> min</span>
          <input type="text" bind:value={adding.plan_prefix} placeholder="none" aria-label="Plan prefix" />
          <span class="btns">
            <button type="button" onclick={addRow}>Add</button>
            <button type="button" class="ghost" onclick={() => (adding = null)}>Cancel</button>
          </span>
        </div>
      {:else}
        <button type="button" class="ghost add" onclick={() => (adding = emptyDraft())}>+ Add a commitment</button>
      {/if}
      {#if rowMsg.new}<p class="rowmsg" class:err={!rowMsg.new.ok} class:ok={rowMsg.new.ok}>{rowMsg.new.text}</p>{/if}
      <p class="hint foot">
        Target is minutes per day or per week. From Phase 2, calendar events whose title starts with the plan prefix count as
        planned time.
      </p>
    </section>
  {/if}
</main>

<style>
  main {
    max-width: 980px;
    margin: 0 auto;
    padding: 40px 64px 80px;
    color: var(--ink);
    font: 400 14px/20px var(--font-body);
  }
  header {
    display: flex;
    align-items: baseline;
    gap: 28px;
    margin-bottom: 28px;
  }
  h1 {
    margin: 0;
    font: 500 28px/34px var(--font-display);
    letter-spacing: -0.01em;
  }
  h2 {
    margin: 0 0 12px;
    font: 700 10.5px/14px var(--font-body);
    letter-spacing: 0.16em;
    text-transform: uppercase;
    color: var(--ink2);
  }
  a {
    color: var(--ink2);
    text-decoration: none;
  }
  a:hover {
    color: var(--ink);
  }
  section {
    border-top: 1px solid var(--hair);
    padding: 16px 0 20px;
  }
  .row {
    display: grid;
    grid-template-columns: 190px 280px 1fr;
    align-items: center;
    column-gap: 18px;
    min-height: 38px;
  }
  .row.check input {
    justify-self: start;
  }
  .k {
    color: var(--ink);
  }
  .hint {
    color: var(--ink3);
    font-size: 12.5px;
  }
  .foot {
    margin-top: 14px;
  }
  input[type="text"],
  select {
    background: var(--band);
    color: var(--ink);
    border: 1px solid var(--hair);
    border-radius: 3px;
    padding: 5px 8px;
    font: 400 13.5px var(--font-body);
    width: 100%;
    min-width: 0;
  }
  input[inputmode="numeric"] {
    font-family: var(--font-mono);
    width: 5.5em;
  }
  input:focus,
  select:focus {
    outline: none;
    border-color: var(--accent-dim);
  }
  input[type="checkbox"] {
    accent-color: var(--accent);
    width: 16px;
    height: 16px;
  }
  .with-unit {
    display: inline-flex;
    align-items: center;
    gap: 6px;
    color: var(--ink2);
  }
  button {
    background: var(--accent);
    color: var(--on-accent);
    border: 0;
    border-radius: 3px;
    padding: 6px 14px;
    font: 700 12.5px var(--font-body);
    cursor: pointer;
  }
  button:disabled {
    opacity: 0.6;
  }
  button.ghost {
    background: transparent;
    color: var(--ink2);
    border: 1px solid var(--hair);
    font-weight: 400;
  }
  button.ghost:hover {
    color: var(--ink);
    border-color: var(--ink3);
  }
  .actions {
    display: flex;
    align-items: center;
    gap: 16px;
    padding: 4px 0 28px;
  }
  .ok {
    color: var(--ink2);
  }
  .err {
    color: var(--red);
  }
  .quiet {
    color: var(--ink3);
  }
  .grid {
    display: grid;
    grid-template-columns: 1.2fr 1.3fr 90px 110px 1fr 150px;
    column-gap: 10px;
    align-items: center;
    padding: 5px 0;
  }
  .grid.head {
    font-size: 12px;
    color: var(--ink3);
    padding-bottom: 2px;
  }
  .btns {
    display: flex;
    gap: 6px;
    justify-content: flex-end;
  }
  .rowmsg {
    margin: 0 0 6px;
    font-size: 12.5px;
  }
  .add {
    margin-top: 8px;
  }
</style>
