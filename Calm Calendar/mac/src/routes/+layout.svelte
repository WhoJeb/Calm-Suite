<!--
  Wraps every page: the bundled Inter font (shipped inside the app, nothing is
  fetched from the internet), the design tokens and the base styles.
-->
<script lang="ts">
  import "@fontsource-variable/inter";
  import "$lib/styles/tokens.css";
  import "$lib/styles/global.css";

  let { children } = $props();
</script>

{@render children()}
