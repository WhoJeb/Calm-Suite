<!-- The sliders button in the top strip: a small menu with the theme switcher
     and the way to /settings. Closes on a click outside or Escape. -->
<script lang="ts">
  import ThemeSwitcher from "../../components/ThemeSwitcher.svelte";

  let open = $state(false);
  let root: HTMLElement | undefined = $state();

  function outside(e: MouseEvent) {
    if (open && root && !root.contains(e.target as Node)) open = false;
  }
</script>

<svelte:window onclick={outside} onkeydown={(e) => e.key === "Escape" && (open = false)} />

<div class="menu" bind:this={root}>
  <button class="ib" aria-label="Theme and settings" aria-expanded={open} onclick={() => (open = !open)}>
    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true"
      ><path d="M4 6h9M17 6h3M4 12h3M11 12h9M4 18h11M19 18h1M15 4v4M9 10v4M17 16v4" /></svg
    >
  </button>
  {#if open}
    <div class="pop" role="menu">
      <div class="row"><span>Theme</span><ThemeSwitcher /></div>
      <a href="/settings" class="row link" role="menuitem">Settings <span aria-hidden="true">→</span></a>
    </div>
  {/if}
</div>

<style>
  .menu {
    position: relative;
  }
  .ib {
    width: 44px;
    height: 44px;
    border-radius: 10px;
    display: grid;
    place-items: center;
    color: var(--ink);
    background: none;
    border: 0;
    cursor: pointer;
    padding: 0;
  }
  .ib:hover,
  .ib[aria-expanded="true"] {
    background: var(--surface);
  }
  .ib svg {
    width: 22px;
    height: 22px;
  }
  .pop {
    position: absolute;
    right: 0;
    top: 50px;
    z-index: 20;
    min-width: 230px;
    padding: 6px;
    border-radius: 14px;
    background: var(--surface);
    border: 1px solid var(--line);
    box-shadow: var(--menu-shadow);
  }
  .row {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 14px;
    height: 40px;
    padding: 0 10px;
    border-radius: 10px;
    font-size: 14px;
    font-weight: 500;
    color: var(--ink);
    text-decoration: none;
  }
  .link:hover {
    background: var(--surface2);
  }
  .row :global(select) {
    font-size: 13.5px;
    padding: 4px 22px 4px 10px;
    border-radius: 8px;
    border-color: var(--line);
    color: var(--ink);
  }
</style>
