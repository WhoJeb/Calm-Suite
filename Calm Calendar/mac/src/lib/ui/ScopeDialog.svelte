<!--
  "Change repeating event": which occurrences a move, edit or delete applies to.
  What each choice means is worked out in Rust (series_edit.rs).
-->
<script lang="ts">
  import { untrack } from "svelte";
  import type { Scope } from "$lib/types";
  import Dialog from "./Dialog.svelte";

  interface Props {
    action: "move" | "edit" | "delete";
    title: string;
    /** "Mon 21 Dec" — the occurrence's date. */
    dateText: string;
    /** "This event" is not possible (e.g. the repeat itself changed). */
    allowThis?: boolean;
    onPick: (scope: Scope) => void;
    onCancel: () => void;
  }
  let { action, title, dateText, allowThis = true, onPick, onCancel }: Props = $props();

  let scope = $state<Scope>(untrack(() => (allowThis ? "this" : "following")));
  let question = $derived({ move: "should move", edit: "should change", delete: "should be deleted" }[action]);
  let heading = $derived({ move: "Move repeating event", edit: "Change repeating event", delete: "Delete repeating event" }[action]);
</script>

<Dialog label={heading} width={400} onClose={onCancel}>
  <form class="body" onsubmit={(e) => { e.preventDefault(); onPick(scope); }}>
    <h2>{heading}</h2>
    <p class="muted">“{title}” repeats. Which events {question}?</p>
    <label class:off={!allowThis}>
      <input type="radio" name="scope" value="this" bind:group={scope} disabled={!allowThis} />
      <span><b>This event</b><small>{allowThis ? `Only ${dateText}` : "Not possible when the repeat itself changes"}</small></span>
    </label>
    <label>
      <input type="radio" name="scope" value="following" bind:group={scope} />
      <span><b>This and following</b><small>From {dateText} on</small></span>
    </label>
    <label>
      <input type="radio" name="scope" value="all" bind:group={scope} />
      <span><b>All events</b><small>Every time it repeats, past ones too</small></span>
    </label>
    <div class="buttons">
      <button type="button" class="btn quiet" onclick={onCancel}>Cancel</button>
      <button type="submit" class="btn primary" class:danger-fill={action === "delete"} data-autofocus>{action === "delete" ? "Delete" : "Save"}</button>
    </div>
  </form>
</Dialog>

<style>
  .body {
    padding: 20px 22px 16px;
  }
  h2 {
    font-size: 18px;
    margin-bottom: 4px;
  }
  p {
    margin: 0 0 12px;
    font-size: 13px;
  }
  label {
    display: flex;
    gap: 12px;
    align-items: center;
    padding: 10px 12px;
    border-radius: 10px;
    cursor: pointer;
  }
  label:has(input:checked) {
    background: var(--color-background);
  }
  label.off {
    opacity: 0.5;
    cursor: default;
  }
  label span {
    display: flex;
    flex-direction: column;
  }
  b {
    font-weight: 600;
    font-size: 14px;
  }
  small {
    font-size: 12px;
    color: var(--color-ink-secondary);
  }
  .buttons {
    display: flex;
    justify-content: flex-end;
    gap: 8px;
    margin-top: 14px;
  }
  .danger-fill {
    background: #e5747a;
    color: #1c0c0d;
  }
</style>
