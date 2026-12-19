<!--
  The Away card, floating under the header: "AWAY · 29 MIN  10:12–10:41" — shown when you come back to the Mac after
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
  <div class="away card" role="alertdialog" aria-label="Time away">
    <div class="what">
      <div class="eyebrow peach"><span class="dot" aria-hidden="true"></span>Away · {app.away.minutes} min</div>
      <div class="when num">{clock(app.away.from)}–{clock(app.away.to)}</div>
      <p class="muted small">You were away while a timer ran.</p>
    </div>
    <div class="buttons">
      <button class="btn primary" onclick={() => choose("discard")}>Discard idle time</button>
      <button class="btn ghost" onclick={() => choose("keep")}>Keep</button>
      <button class="btn ghost" onclick={() => choose("stop")}>Stop at {clock(app.away.from)}</button>
    </div>
  </div>
{/if}

<style>
  .away {
    display: flex;
    align-items: center;
    gap: 20px;
    padding: 18px 20px 18px 22px;
    border: 1px solid var(--color-hairline);
    box-shadow: 0 18px 50px rgba(0, 0, 0, 0.35);
  }
  .what {
    flex: 1;
    min-width: 0;
  }
  .eyebrow {
    display: flex;
    align-items: center;
    gap: 8px;
  }
  .dot {
    width: 7px;
    height: 7px;
    border-radius: 50%;
    background: var(--color-accent);
  }
  .when {
    font-size: 30px;
    font-weight: 900;
    letter-spacing: -0.03em;
    line-height: 1.15;
    margin-top: 4px;
  }
  .buttons {
    display: flex;
    gap: 8px;
    flex: none;
  }
</style>
