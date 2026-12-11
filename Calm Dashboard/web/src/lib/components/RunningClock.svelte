<!-- The running timer, ticking every second in the browser from `start`
     (spec §10). It never waits for a refresh: it reads the page's live now. -->
<script lang="ts">
  import { feed } from "../feed.svelte";
  import { hm, hms } from "../format";

  let { start, seconds = false }: { start: string; seconds?: boolean } = $props();
  const elapsed = $derived(Math.max(0, Math.floor((feed.now - Date.parse(start)) / 1000)));
</script>

<span class="running-clock">{seconds ? hms(elapsed) : hm(elapsed)}</span>
