<!--
  Wraps every page. Loads the bundled fonts (shipped inside the app by Vite,
  so nothing is fetched from the internet) and the global styles.
-->
<script lang="ts">
  import "@fontsource/literata/400.css";
  import "@fontsource/literata/500.css";
  import "@fontsource/atkinson-hyperlegible/400.css";
  import "@fontsource/atkinson-hyperlegible/700.css";
  import "$lib/styles/tokens.css";
  import "$lib/styles/global.css";

  let { children } = $props();
</script>

{@render children()}
