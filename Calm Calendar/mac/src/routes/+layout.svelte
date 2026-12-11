<!--
  Wraps every page. Loads the bundled fonts (shipped inside the app by Vite,
  so nothing is fetched from the internet), the global styles, and puts the
  chosen theme on the page before anything is drawn.
-->
<script lang="ts">
  import "@fontsource/literata/400.css";
  import "@fontsource/literata/500.css";
  import "@fontsource/atkinson-hyperlegible/400.css";
  import "@fontsource/atkinson-hyperlegible/700.css";
  import "@fontsource/manrope/500.css";
  import "@fontsource/manrope/600.css";
  import "@fontsource/manrope/700.css";
  import "$lib/styles/tokens.css";
  import "$lib/styles/global.css";
  import { applyStoredTheme } from "$lib/theme.svelte";

  applyStoredTheme();

  let { children } = $props();
</script>

{@render children()}
