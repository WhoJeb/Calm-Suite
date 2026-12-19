<!--
  The twelve Meridian swatches as round buttons; the chosen one is ringed.
  A stored colour that isn't a swatch shows as its nearest swatch.
-->
<script lang="ts">
  import { SWATCHES, swatchFor } from "$lib/look";

  let { value, onPick, label = "Colour" }: { value: string | null; onPick: (hex: string) => void; label?: string } = $props();
  const current = $derived(value ? swatchFor(value) : null);
</script>

<div class="swatches" role="radiogroup" aria-label={label}>
  {#each SWATCHES as s (s.hex)}
    <button
      type="button"
      role="radio"
      aria-checked={current === s.hex}
      class:on={current === s.hex}
      style:--c={s.hex}
      title={s.name}
      aria-label={s.name}
      onclick={() => onPick(s.hex)}
    ></button>
  {/each}
</div>

<style>
  .swatches {
    display: flex;
    flex-wrap: wrap;
    gap: 6px;
  }
  button {
    width: 22px;
    height: 22px;
    border-radius: 50%;
    background: var(--c);
  }
  button:hover {
    transform: scale(1.08);
  }
  button.on {
    box-shadow: 0 0 0 2px var(--color-surface), 0 0 0 4px var(--c);
  }
</style>
