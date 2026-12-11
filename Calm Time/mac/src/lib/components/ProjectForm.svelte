<!--
  The form for one project (or a new one): name, glyph, colour, client
  (pick or create inline), billable default, hourly/fixed, rate, fixed fee,
  estimate, archive — then its tasks (name, estimate, done) below.

  Money is typed in dollars (A$) and stored as cents.
-->
<script lang="ts">
  import { untrack } from "svelte";
  import * as api from "$lib/api";
  import { app } from "$lib/app.svelte";
  import { centsToDollars, dollarsToCents, hmm } from "$lib/format";
  import { errorText } from "$lib/errorText";
  import { GLYPHS, type Project } from "$lib/types";

  let { project, onDone }: { project: Project | null; onDone: (id: string | null) => void } = $props();

  // The form fields start from the project as it was when it was chosen (the
  // list gives each project a fresh form); `p` follows the saved project.
  const initial = untrack(() => project);
  const p = $derived(initial ? (app.project(initial.id) ?? initial) : null);
  let name = $state(initial?.name ?? "");
  let glyph = $state(initial?.glyph ?? "■");
  let colour = $state(initial?.colour ?? "#5E6B7A");
  let clientId = $state(initial?.client_id ?? "");
  let newClient = $state("");
  let billableDefault = $state(initial?.billable_default ?? true);
  let feeType = $state<"hourly" | "fixed">(initial?.fee_type ?? "hourly");
  let rate = $state(centsToDollars(initial?.rate_cents ?? null));
  let fixedFee = $state(centsToDollars(initial?.fixed_fee_cents ?? null));
  let estimate = $state(initial?.estimate_minutes ? String(initial.estimate_minutes / 60) : "");
  let error = $state("");
  let saved = $state("");
  let newTask = $state("");

  const tasks = $derived(p ? app.tasks.filter((t) => t.project_id === p.id) : []);

  async function save() {
    error = "";
    saved = "";
    const rate_cents = dollarsToCents(rate);
    const fixed_fee_cents = dollarsToCents(fixedFee);
    const est = estimate.trim() === "" ? null : Number(estimate);
    if (rate_cents === undefined || fixed_fee_cents === undefined) return void (error = "Money must be a number like 120 or 120.50.");
    if (est !== null && (!Number.isFinite(est) || est < 0)) return void (error = "Estimate must be a number of hours.");
    if (!name.trim()) return void (error = "A project needs a name.");
    try {
      let client_id = clientId || null;
      if (clientId === "__new") {
        if (!newClient.trim()) return void (error = "Type the new client's name.");
        client_id = (await api.createClient({ name: newClient.trim() })).id;
      }
      const fields = {
        name: name.trim(), glyph, colour, client_id, billable_default: billableDefault, fee_type: feeType, rate_cents,
        fixed_fee_cents, estimate_minutes: est === null ? null : Math.round(est * 60),
      };
      const out = p ? await api.updateProject(p.id, fields) : await api.createProject({ ...fields, active: true });
      await app.loadCatalogue();
      if (clientId === "__new") clientId = client_id ?? "";
      saved = "Saved.";
      if (!p) onDone(out.id);
    } catch (e) {
      error = errorText(e);
    }
  }

  async function run(f: () => Promise<unknown>) {
    error = "";
    try {
      await f();
      await app.loadCatalogue();
    } catch (e) {
      error = errorText(e);
    }
  }

  const archive = () => p && run(() => api.updateProject(p.id, { active: !p.active }));
  async function remove() {
    if (!p) return;
    if (!confirm(`Delete “${p.name}” and its tasks? Its entries keep their time but lose the project name.`)) return;
    await run(() => api.deleteProject(p.id));
    onDone(null);
  }
  async function addTask() {
    if (!p || !newTask.trim()) return;
    await run(() => api.createTask({ project_id: p.id, name: newTask.trim() }));
    newTask = "";
  }
</script>

<div class="pf">
<form class="form" onsubmit={(e) => { e.preventDefault(); save(); }}>
  <h2>{p ? p.name : "New project"}</h2>

  <label><span class="caption">Name</span><input type="text" bind:value={name} /></label>

  <fieldset>
    <legend class="caption">Glyph</legend>
    {#each GLYPHS as g (g)}
      <label class="glyphpick" class:selected={glyph === g}><input class="visually-hidden" type="radio" bind:group={glyph} value={g} />{g}</label>
    {/each}
    <label class="inline"><span class="caption">tint</span><input type="color" bind:value={colour} /></label>
  </fieldset>

  <label>
    <span class="caption">Client</span>
    <select bind:value={clientId}>
      <option value="">No client</option>
      {#each app.clients as c (c.id)}<option value={c.id}>{c.name}</option>{/each}
      <option value="__new">New client…</option>
    </select>
  </label>
  {#if clientId === "__new"}
    <label><span class="caption">New client's name</span><input type="text" bind:value={newClient} /></label>
  {/if}

  <label class="check"><input type="checkbox" bind:checked={billableDefault} /> New entries are billable</label>

  <fieldset>
    <legend class="caption">Fee</legend>
    <label class="check"><input type="radio" bind:group={feeType} value="hourly" /> Hourly</label>
    <label class="check"><input type="radio" bind:group={feeType} value="fixed" /> Fixed fee</label>
  </fieldset>
  {#if feeType === "hourly"}
    <label><span class="caption">Rate, A$ per hour (empty = client's or default)</span><input type="text" class="num" bind:value={rate} placeholder={centsToDollars(app.settings?.default_rate_cents ?? 10000)} /></label>
  {:else}
    <label><span class="caption">Fixed fee, A$</span><input type="text" class="num" bind:value={fixedFee} /></label>
  {/if}
  <label><span class="caption">Estimate, hours</span><input type="text" class="num" bind:value={estimate} /></label>

  {#if error}<p class="small" role="alert">{error}</p>{/if}
  <div class="buttons">
    <button class="button" type="submit">{p ? "Save" : "Create project"}</button>
    {#if saved}<span class="caption">{saved}</span>{/if}
    {#if p}
      <button class="action" type="button" onclick={archive}>{p.active ? "Archive" : "Unarchive"}</button>
      <button class="action quiet" type="button" onclick={remove}>Delete</button>
    {/if}
  </div>
</form>

{#if p}
  <section class="tasks">
    <h3 class="label">Tasks</h3>
    <ul>
      {#each tasks as t (t.id)}
        <li>
          <input type="checkbox" checked={t.done} title="Done" onchange={() => run(() => api.updateTask(t.id, { done: !t.done }))} />
          <input class="tname" class:done={t.done} type="text" value={t.name} aria-label="Task name"
            onchange={(e) => run(() => api.updateTask(t.id, { name: e.currentTarget.value.trim() || t.name }))} />
          <span class="num small">{hmm(t.tracked_seconds)}</span>
          <span class="small secondary">of</span>
          <input class="est num small" type="text" value={t.estimate_minutes ? t.estimate_minutes / 60 : ""} placeholder="– h" aria-label="Estimate hours"
            onchange={(e) => { const v = e.currentTarget.value.trim(); run(() => api.updateTask(t.id, { estimate_minutes: v ? Math.round(Number(v) * 60) || null : null })); }} />
          <button class="action quiet" onclick={() => run(() => api.deleteTask(t.id))} aria-label="Delete task">×</button>
        </li>
      {/each}
    </ul>
    <form class="add" onsubmit={(e) => { e.preventDefault(); addTask(); }}>
      <input type="text" bind:value={newTask} placeholder="Add a task" />
    </form>
  </section>
{/if}
</div>

<style>
  .pf {
    width: 380px;
    flex: none;
  }
  .form {
    display: flex;
    flex-direction: column;
    gap: var(--space-3);
  }
  .tasks {
    margin-top: var(--space-6);
  }
  h2 {
    font-size: var(--font-size-section);
  }
  label {
    display: flex;
    flex-direction: column;
    gap: 2px;
  }
  label.check,
  label.inline {
    flex-direction: row;
    gap: var(--space-2);
    align-items: center;
    font-size: var(--font-size-small);
  }
  fieldset {
    border: none;
    padding: 0;
    margin: 0;
    display: flex;
    gap: var(--space-2) var(--space-3);
    align-items: center;
    flex-wrap: wrap;
  }
  legend {
    padding: 0;
    width: 100%;
  }
  .glyphpick {
    width: 1.8em;
    height: 1.8em;
    display: grid;
    place-items: center;
    cursor: pointer;
    border: var(--size-hairline) solid var(--color-hairline);
  }
  .buttons {
    display: flex;
    gap: var(--space-4);
    align-items: baseline;
  }
  ul {
    list-style: none;
    padding: 0;
    margin: var(--space-2) 0;
  }
  li {
    display: flex;
    align-items: center;
    gap: var(--space-2);
    border-bottom: var(--size-hairline) solid var(--color-hairline);
    padding: 2px 0;
  }
  li input[type="text"] {
    border-bottom-color: transparent;
  }
  .tname {
    flex: 1;
  }
  .done {
    text-decoration: line-through;
    color: var(--color-ink-secondary);
  }
  .est {
    width: 3.5em;
    text-align: right;
  }
</style>
