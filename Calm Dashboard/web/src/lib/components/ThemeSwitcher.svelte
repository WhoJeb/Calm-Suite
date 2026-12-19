<!-- The theme switcher in the top strip: Meridian, Lantern, Logbook, Telemetry and Auto
     (Logbook between local sunrise and sunset, Lantern otherwise). Switching is
     instant, no reload; the choice is saved per browser in
     localStorage["calm-dashboard-theme"]. -->
<script lang="ts">
  import { THEMES } from "../themes/registry";
  import { currentTheme } from "../themes/current.svelte";
</script>

<label class="switch">
  <span class="sr">Theme</span>
  <select value={currentTheme.choice} onchange={(e) => currentTheme.set(e.currentTarget.value)}>
    {#each THEMES as t (t.id)}
      <option value={t.id}>{t.name}</option>
    {/each}
    <option value="auto">Auto</option>
  </select>
</label>

<style>
  .switch {
    display: inline-flex;
    align-items: center;
  }
  .sr {
    position: absolute;
    width: 1px;
    height: 1px;
    overflow: hidden;
    clip: rect(0 0 0 0);
  }
  select {
    appearance: none;
    background: transparent;
    color: var(--ink2);
    border: 1px solid var(--hair);
    border-radius: 3px;
    padding: 1px 20px 1px 8px;
    font: inherit;
    cursor: pointer;
    background-image: linear-gradient(45deg, transparent 50%, var(--ink3) 50%),
      linear-gradient(135deg, var(--ink3) 50%, transparent 50%);
    background-position: calc(100% - 11px) 50%, calc(100% - 7px) 50%;
    background-size: 4px 4px;
    background-repeat: no-repeat;
  }
  select:hover,
  select:focus-visible {
    color: var(--ink);
    border-color: var(--ink3);
    outline: none;
  }
  option {
    background: var(--band);
    color: var(--ink);
  }
</style>
