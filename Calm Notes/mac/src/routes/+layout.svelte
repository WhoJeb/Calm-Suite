<!--
  Wraps every page. Applies the chosen theme and loads the bundled fonts (shipped
  inside the app by Vite, so nothing is fetched from the internet), the editor
  package's styles and the global styles.
-->
<script lang="ts">
  import "@fontsource/literata/400.css";
  import "@fontsource/literata/600.css";
  import "@fontsource/atkinson-hyperlegible/400.css";
  import "@fontsource/atkinson-hyperlegible/700.css";
  import "@fontsource/geist-sans/400.css";
  import "@fontsource/geist-sans/500.css";
  import "@fontsource/geist-sans/600.css";
  import "@fontsource/geist-mono/400.css";
  import "@fontsource/geist-mono/500.css";
  import "@fontsource/geist-mono/600.css";
  import "@calm/notes-editor/style.css";
  import "$lib/styles/tokens.css";
  import "$lib/styles/global.css";
  import { applyStoredTheme } from "$lib/theme";

  // Before the first render, so the chosen theme never flashes the default.
  applyStoredTheme();

  let { children } = $props();
</script>

{@render children()}
