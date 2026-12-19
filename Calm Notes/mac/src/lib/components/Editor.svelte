<!--
  Hosts the shared block editor (@calm/notes-editor) for one page.

  The editor is framework-free TypeScript on ProseMirror; this component gives
  it a <div>, the page's rows and a `host` object (spec §12) that connects it to
  the app:
    onMutations   → api.applyPatches (saved locally, queued for sync)
    uploadFile    → api.storeAsset (kept in the local cache; uploaded before the
                    block that uses it is pushed)
    assetUrl      → calm-asset://localhost/<sha> (served by Rust from the cache)
    searchPages   → the local FTS5 index (for @ mentions and page links)
    fetchBookmark → Rust fetches the page's title/description (never the server)
    renderLinkedView → mounts LinkedView.svelte inside the block (with a way to
                    save the block's own view config)
    renderTitleAccessory → mounts PropChips.svelte under the title (a database
                    row's properties as pills)
  Rows that a sync pulls in arrive through `applyRemote` (see PageView).

  The parent re-creates this component per page ({#key}), so `page`/`blocks`
  are read once at mount.
-->
<script lang="ts">
  import { onMount, mount, unmount } from "svelte";
  import { createEditor, type EditorHandle, type PageRow } from "@calm/notes-editor";
  import * as api from "$lib/api";
  import { app } from "$lib/app.svelte";
  import type { Block, Page, RowPatch } from "$lib/types";
  import LinkedView from "./LinkedView.svelte";
  import PropChips from "./PropChips.svelte";

  let {
    page,
    blocks,
    onchange,
    handle = $bindable(null),
  }: {
    page: Page;
    blocks: Block[];
    onchange: (patches: RowPatch[]) => void;
    handle?: EditorHandle | null;
  } = $props();

  let el: HTMLDivElement;

  /** Width and height of an image file (so the block can reserve its space). */
  async function imageSize(f: File): Promise<{ width?: number; height?: number }> {
    if (!f.type.startsWith("image/")) return {};
    try {
      const bmp = await createImageBitmap(f);
      const size = { width: bmp.width, height: bmp.height };
      bmp.close();
      return size;
    } catch {
      return {};
    }
  }

  onMount(() => {
    const editor = createEditor(el, {
      page: page as unknown as PageRow, // our Page has every field the editor's PageRow asks for
      blocks,
      theme: app.dark ? "dark" : "light",
      host: {
        onMutations(patches) {
          onchange(patches);
          api.applyPatches(patches).catch((e) => app.fail(e));
        },
        async uploadFile(f) {
          const { width, height } = await imageSize(f);
          const stored = await api.storeAsset(f, width, height);
          return { sha256: stored.sha256, width: stored.width ?? undefined, height: stored.height ?? undefined };
        },
        assetUrl: (sha) => api.assetUrl(sha),
        async searchPages(q) {
          if (!q.trim()) {
            const recent = await api.recents(8);
            return recent.map((p) => ({ id: p.id, title: p.title, icon: p.icon }));
          }
          const hits = await api.search(q, 10);
          return hits.map((h) => ({ id: h.page_id, title: h.title, icon: h.icon }));
        },
        openPage: (id) => app.open(id),
        fetchBookmark: (url) => api.fetchBookmark(url).catch(() => null),
        renderLinkedView(target, attrs, update) {
          // `update` lets the view change its own block's attrs (its filter, sort, type).
          const comp = mount(LinkedView, { target, props: { attrs, update } });
          return () => void unmount(comp);
        },
        renderTitleAccessory(target) {
          const comp = mount(PropChips, { target });
          return () => void unmount(comp);
        },
        resolvePage(id) {
          const p = app.pageById.get(id);
          return p ? { id: p.id, title: p.title, icon: p.icon } : null;
        },
      },
    });
    handle = editor;
    return () => {
      editor.destroy(); // flushes pending patches first
      handle = null;
    };
  });

  // macOS switching light/dark: tell the editor.
  $effect(() => {
    handle?.setTheme(app.dark ? "dark" : "light");
  });
</script>

<div class="host" bind:this={el}></div>

<style>
  .host {
    min-height: 100%;
  }
</style>
