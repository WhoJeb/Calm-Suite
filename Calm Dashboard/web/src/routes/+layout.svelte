<script lang="ts">
  import { feed } from "$lib/feed.svelte";
  import { browserZone } from "$lib/snapshot";
  import { currentTheme } from "$lib/themes/current.svelte";
  import { tokenStyle } from "$lib/themes/types";

  let { children } = $props();

  currentTheme.load();

  // Paint the page root in the current theme's tokens, so every route (the
  // dashboard and /settings) shares its colours and fonts.
  const tz = $derived(feed.snapshot?.tz ?? browserZone() ?? "UTC");
  const theme = $derived(currentTheme.resolve(feed.now, tz));
  $effect(() => {
    document.documentElement.setAttribute("style", tokenStyle(currentTheme.tokens(theme)));
    document.documentElement.dataset.theme = theme.id;
  });
</script>

{@render children()}

<style>
  :global(*) {
    box-sizing: border-box;
  }
  :global(html),
  :global(body) {
    margin: 0;
    background: var(--bg, #0b0907);
    color: var(--ink, #c9b79c);
    font-family: var(--font-body, system-ui, sans-serif);
    -webkit-font-smoothing: antialiased;
  }
</style>
