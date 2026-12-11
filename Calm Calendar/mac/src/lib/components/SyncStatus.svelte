<!--
  One quiet line at the bottom of the sidebar: "Synced 2 min ago",
  "Offline · 3 changes waiting", "Not syncing" … Clicking it opens settings.
-->
<script lang="ts">
  import { onMount } from "svelte";
  import { sync, watchSyncStatus } from "$lib/syncStatus.svelte";
  import { syncLine } from "$lib/syncText";

  interface Props {
    onOpen: () => void;
  }
  let { onOpen }: Props = $props();

  let now = $state(new Date());
  onMount(() => {
    watchSyncStatus();
    const t = setInterval(() => (now = new Date()), 30_000);
    return () => clearInterval(t);
  });

  let text = $derived(syncLine(sync.status, now));
  let problem = $derived(sync.status?.state === "error" || sync.status?.state === "offline");
</script>

{#if text}
  <button class="sync" class:problem onclick={onOpen} title={sync.status?.message ?? "Sync settings"}>
    {text}
  </button>
{/if}

<style>
  .sync {
    font-size: var(--font-size-caption);
    color: var(--color-ink-secondary);
    text-align: left;
    padding-top: var(--space-2);
    border-top: var(--size-hairline) solid var(--color-hairline);
    width: 100%;
  }
  .sync:hover {
    color: var(--color-ink);
  }
  .problem {
    color: var(--color-ink);
  }
</style>
