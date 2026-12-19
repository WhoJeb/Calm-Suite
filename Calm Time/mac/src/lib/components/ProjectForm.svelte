<!--
  The form for one project (or a new one), on a raised card: name, colour
  (the Meridian swatches), glyph, client (pick or create inline), billable
  default, hourly/fixed, rate, fixed fee, estimate, archive — then its tasks
  (name, estimate, done) below.

  Money is typed in dollars (A$) and stored as cents.
-->
<script lang="ts">
  import { untrack } from "svelte";
  import Icon from "./Icon.svelte";
  import * as api from "$lib/api";
  import { app } from "$lib/app.svelte";
  import { centsToDollars, dollarsToCents, hmm } from "$lib/format";
  import { errorText } from "$lib/errorText";
  import { GLYPHS, type Project } from "$lib/types";
  import { SWATCHES } from "$lib/look";
  import SwatchPicker from "./SwatchPicker.svelte";

  let { project, onDone }: { project: Project | null; onDone: (id: string | null) => void } = $props();

  // The form fields start from the project as it was when it was chosen (the
  // list gives each project a fresh form); `p` follows the saved project.
  const initial = untrack(() => project);
  const p = $derived(initial ? (app.project(initial.id) ?? initial) : null);
  let name = $state(initial?.name ?? "");
  let glyph = $state(initial?.glyph ?? "■");
  let colour = $state(initial?.colour ?? SWATCHES[1].hex);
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
<form class="card form" onsubmit={(e) => { e.preventDefault(); save(); }}>
  <div class="eyebrow">{p ? (p.active ? "Project" : "Archived project") : "New project"}</div>
  <h2>{p ? p.name : name.trim() || "Untitled"}</h2>

  <label class="field"><span>Name</span><input type="text" bind:value={name} placeholder="Project name" /></label>

  <div class="field">
    <span>Colour</span>
    <SwatchPicker value={colour} onPick={(hex) => (colour = hex)} />
  </div>

  <div class="field">
    <span>Glyph</span>
    <div class="glyphs" role="radiogroup" aria-label="Glyph">
      {#each GLYPHS as g (g)}
        <label class="glyphpick" class:on={glyph === g}><input class="visually-hidden" type="radio" bind:group={glyph} value={g} />{g}</label>
      {/each}
    </div>
  </div>

  <label class="field">
    <span>Client</span>
    <select bind:value={clientId}>
      <option value="">No client</option>
      {#each app.clients as c (c.id)}<option value={c.id}>{c.name}</option>{/each}
      <option value="__new">New client…</option>
    </select>
  </label>
  {#if clientId === "__new"}
    <label class="field"><span>New client's name</span><input type="text" bind:value={newClient} /></label>
  {/if}

  <label class="switchrow"><span>New entries are billable</span><input class="switch" type="checkbox" role="switch" bind:checked={billableDefault} /></label>

  <div class="field">
    <span>Fee</span>
    <div class="seg sm" role="radiogroup" aria-label="Fee">
      <button type="button" role="radio" aria-checked={feeType === "hourly"} class:on={feeType === "hourly"} onclick={() => (feeType = "hourly")}>Hourly</button>
      <button type="button" role="radio" aria-checked={feeType === "fixed"} class:on={feeType === "fixed"} onclick={() => (feeType = "fixed")}>Fixed fee</button>
    </div>
  </div>
  <div class="two">
    {#if feeType === "hourly"}
      <label class="field"><span>Rate, A$ / hour</span><input type="text" class="num" bind:value={rate} placeholder={centsToDollars(app.settings?.default_rate_cents ?? 10000)} /></label>
    {:else}
      <label class="field"><span>Fixed fee, A$</span><input type="text" class="num" bind:value={fixedFee} /></label>
    {/if}
    <label class="field"><span>Estimate, hours</span><input type="text" class="num" bind:value={estimate} /></label>
  </div>
  {#if feeType === "hourly"}<p class="muted small">Empty rate = the client's rate, or the default in Settings.</p>{/if}

  {#if error}<p class="error" role="alert">{error}</p>{/if}
  <div class="buttons">
    <button class="btn primary" type="submit">{p ? "Save" : "Create project"}</button>
    {#if saved}<span class="muted small">{saved}</span>{/if}
    {#if p}
      <span class="grow"></span>
      <button class="btn ghost sm" type="button" onclick={archive}>{p.active ? "Archive" : "Unarchive"}</button>
      <button class="btn danger sm" type="button" onclick={remove}>Delete</button>
    {/if}
  </div>
</form>

{#if p}
  <section class="card tasks">
    <div class="eyebrow">Tasks</div>
    <ul>
      {#each tasks as t (t.id)}
        <li>
          <input type="checkbox" checked={t.done} title="Done" aria-label="Done" onchange={() => run(() => api.updateTask(t.id, { done: !t.done }))} />
          <input class="tname" class:done={t.done} type="text" value={t.name} aria-label="Task name"
            onchange={(e) => run(() => api.updateTask(t.id, { name: e.currentTarget.value.trim() || t.name }))} />
          <span class="num small tracked">{hmm(t.tracked_seconds)}</span>
          <span class="small muted">of</span>
          <input class="est num" type="text" value={t.estimate_minutes ? t.estimate_minutes / 60 : ""} placeholder="– h" aria-label="Estimate hours"
            onchange={(e) => { const v = e.currentTarget.value.trim(); run(() => api.updateTask(t.id, { estimate_minutes: v ? Math.round(Number(v) * 60) || null : null })); }} />
          <button class="icon-btn small" onclick={() => run(() => api.deleteTask(t.id))} aria-label="Delete task" title="Delete task"><Icon name="close" size={15} /></button>
        </li>
      {:else}
        <li class="muted small none">No tasks yet.</li>
      {/each}
    </ul>
    <form class="add" onsubmit={(e) => { e.preventDefault(); addTask(); }}>
      <input type="text" bind:value={newTask} placeholder="Add a task, then Enter" />
    </form>
  </section>
{/if}
</div>

<style>
  .pf {
    display: flex;
    flex-direction: column;
    gap: 14px;
  }
  .form,
  .tasks {
    padding: 20px 22px;
    display: flex;
    flex-direction: column;
    gap: 14px;
  }
  h2 {
    font-size: 26px;
    font-weight: 900;
    letter-spacing: -0.02em;
    margin-top: -8px;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  .glyphs {
    display: flex;
    gap: 6px;
  }
  .glyphpick {
    width: 34px;
    height: 34px;
    display: grid;
    place-items: center;
    cursor: pointer;
    border-radius: 9px;
    border: 1px solid var(--color-hairline);
    font-size: 14px;
  }
  .glyphpick:hover {
    background: var(--color-segment);
  }
  .glyphpick.on {
    background: var(--color-segment-active);
    border-color: transparent;
    color: var(--color-accent-strong);
  }
  .switchrow {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 12px;
    font-size: 14px;
    font-weight: 500;
  }
  .seg {
    align-self: flex-start;
  }
  .two {
    display: grid;
    grid-template-columns: 1fr 1fr;
    gap: 12px;
  }
  .buttons {
    display: flex;
    gap: 8px;
    align-items: center;
    margin-top: 4px;
  }
  .grow {
    flex: 1;
  }
  ul {
    display: flex;
    flex-direction: column;
  }
  li {
    display: flex;
    align-items: center;
    gap: 8px;
    border-bottom: 1px solid var(--color-grid-line);
    padding: 4px 0;
  }
  li input[type="text"] {
    border-color: transparent;
    background: none;
  }
  li input[type="text"]:hover {
    border-color: var(--color-hairline);
  }
  .tname {
    flex: 1;
    font-weight: 500;
  }
  .done {
    text-decoration: line-through;
    color: var(--color-ink-secondary);
  }
  .tracked {
    font-weight: 600;
  }
  .est {
    width: 4.2em;
    text-align: right;
  }
  .none {
    padding: 8px 0;
  }
</style>
