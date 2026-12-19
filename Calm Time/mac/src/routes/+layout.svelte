<!--
  Wraps every page: the bundled Inter font (shipped inside the app by Vite, so
  nothing is fetched from the internet), the design tokens and the base styles.
  Meridian is the only look; light and dark follow the Mac.
-->
<script lang="ts">
  import "@fontsource-variable/inter";
  import "$lib/styles/tokens.css";
  import "$lib/styles/global.css";

  let { children } = $props();
</script>

{@render children()}
