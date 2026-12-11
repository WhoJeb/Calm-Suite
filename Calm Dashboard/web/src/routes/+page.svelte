<!-- The dashboard: loads the shift snapshot every 30 s and draws it in the
     current theme. Under `npm run dev`, `?fixture=<name>` draws a fixture
     instead (see $lib/fixtures); add `&unreachable=1` to simulate the dashboard
     going away after the first load. `?now=<ISO>` is passed through to the
     backend (honoured only with DASHBOARD_ALLOW_FAKE_NOW=1). -->
<script lang="ts">
  import { onMount } from "svelte";
  import { feed } from "$lib/feed.svelte";
  import { browserZone, fetchSnapshot, type Snapshot } from "$lib/snapshot";
  import { currentTheme } from "$lib/themes/current.svelte";

  onMount(() => {
    const q = new URLSearchParams(location.search);
    const name = q.get("fixture");
    let load: () => Promise<Snapshot>;
    if (import.meta.env.DEV && name) {
      let calls = 0;
      const failAfterFirst = q.get("unreachable") === "1";
      load = async () => {
        calls++;
        if (failAfterFirst && calls > 1) throw new Error("unreachable (fixture)");
        const { fixture } = await import("$lib/fixtures");
        const s = fixture(name);
        if (!s) throw new Error(`no fixture "${name}"`);
        return s;
      };
    } else {
      const now = q.get("now");
      // A `tz` in the page URL (e.g. the demo link) wins over the browser's zone.
      const tz = q.get("tz") ?? browserZone();
      load = () => fetchSnapshot({ tz, now });
    }
    const interval = import.meta.env.DEV && q.get("unreachable") === "1" ? 3000 : undefined;
    return feed.start(load, interval);
  });

  const theme = $derived(feed.snapshot ? currentTheme.resolve(feed.now, feed.snapshot.tz) : null);
</script>

<svelte:head><title>Calm Dashboard</title></svelte:head>

{#if feed.snapshot && theme}
  {@const Layout = theme.component}
  <Layout snapshot={feed.snapshot} />
{:else if feed.failedFirst}
  <p class="empty">Dashboard unreachable. Retrying every 30 s.</p>
{:else}
  <p class="empty">Loading the shift…</p>
{/if}

<style>
  .empty {
    margin: 0;
    padding: 64px;
    color: var(--ink3);
    font-size: 14px;
  }
</style>
