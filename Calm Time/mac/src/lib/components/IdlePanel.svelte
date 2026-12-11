<!--
  "Away 10:12–10:41 (29 min)" — shown when you come back to the Mac after
  being idle while a timer ran. Three choices:
    Discard idle time  stop the entry at 10:12 and start the same thing again now
    Keep               count the time away as worked
    Stop at 10:12      stop the entry when you went away
-->
<script lang="ts">
  import * as api from "$lib/api";
  import { app } from "$lib/app.svelte";
  import { clock } from "$lib/format";

  async function choose(action: "keep" | "discard" | "stop") {
    try {
      await api.resolveAway(action);
      app.away = null;
      await app.afterEntryChange();
    } catch (e) {
      app.fail("Couldn't apply that.", e);
    }
  }
</script>

{#if app.away}
  <div class="away" role="alertdialog" aria-label="Time away">
    <span>Away <span class="num">{clock(app.away.from)}–{clock(app.away.to)}</span> ({app.away.minutes} min)</span>
    <button class="button" onclick={() => choose("discard")}>Discard idle time</button>
    <button class="action" onclick={() => choose("keep")}>Keep</button>
    <button class="action" onclick={() => choose("stop")}>Stop at {clock(app.away.from)}</button>
  </div>
{/if}

<style>
  .away {
    display: flex;
    align-items: baseline;
    gap: var(--space-4);
    padding: var(--space-3) var(--space-6);
    border-bottom: var(--size-hairline) solid var(--color-ink);
    background: var(--color-band);
  }
  .away > span {
    font-size: var(--font-size-date);
    font-family: var(--font-family-display);
    margin-right: auto;
  }
  .away .num {
    font-family: var(--font-family-numeric);
  }
</style>
