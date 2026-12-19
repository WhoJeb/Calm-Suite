<!--
  Wraps every page: the bundled Inter font (shipped inside the app by Vite, so
  nothing is fetched from the internet), the editor package's styles, the
  design tokens (Meridian) and the global styles. Light and dark follow macOS.
-->
<script lang="ts">
  import "@fontsource-variable/inter";
  import "@calm/notes-editor/style.css";
  import "$lib/styles/tokens.css";
  import "$lib/styles/global.css";

  let { children } = $props();
</script>

{@render children()}
