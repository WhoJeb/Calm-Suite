import { describe, expect, it } from "vitest";
import { filterCommands, moveSelection, score, type Command } from "./palette";
import { actionFor, combo, isTyping } from "./keys";
import { resolveTheme } from "./theme";

const cmds: Command[] = [
  { id: "new", label: "New page", key: "⌘N", group: "Commands" },
  { id: "today", label: "Today's note", key: "⌘D", group: "Commands", keywords: "journal daily" },
  { id: "insp", label: "Toggle inspector", key: "⌘I", group: "Commands" },
];

describe("palette", () => {
  it("scores substrings above subsequences and 0 for misses", () => {
    expect(score("Toggle inspector", "insp")).toBeGreaterThan(score("Toggle inspector", "tgi"));
    expect(score("New page", "xyz")).toBe(0);
  });
  it("filters and ranks commands, keywords too", () => {
    expect(filterCommands(cmds, "").map((c) => c.id)).toEqual(["new", "today", "insp"]);
    expect(filterCommands(cmds, "tdy").map((c) => c.id)[0]).toBe("today");
    expect(filterCommands(cmds, "journal").map((c) => c.id)).toEqual(["today"]);
  });
  it("wraps the selection", () => {
    expect(moveSelection(0, -1, 3)).toBe(2);
    expect(moveSelection(2, 1, 3)).toBe(0);
    expect(moveSelection(0, 1, 0)).toBe(0);
  });
});

describe("keys", () => {
  const ev = (key: string, mods: Partial<KeyboardEvent> = {}) => ({ key, metaKey: true, ctrlKey: false, shiftKey: false, altKey: false, ...mods });
  it("maps combos to actions", () => {
    expect(combo(ev("K"))).toBe("mod+k");
    expect(actionFor(ev("k"))).toBe("palette");
    expect(actionFor(ev("B", { shiftKey: true }))).toBe("backlinks");
    expect(actionFor(ev("b"))).toBeNull(); // bold belongs to the editor
  });
  it("knows when the user is typing", () => {
    expect(isTyping({ tagName: "INPUT", isContentEditable: false } as unknown as EventTarget)).toBe(true);
    expect(isTyping({ tagName: "DIV", isContentEditable: false } as unknown as EventTarget)).toBe(false);
    expect(isTyping(null)).toBe(false);
  });
});

it("theme falls back to the default", () => {
  const list = [{ id: "switchboard", label: "Switchboard" }, { id: "paper", label: "Paper" }];
  expect(resolveTheme("paper", list)).toBe("paper");
  expect(resolveTheme("nope", list)).toBe("switchboard");
});
