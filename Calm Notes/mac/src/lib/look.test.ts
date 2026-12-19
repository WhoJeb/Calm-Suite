import { describe, expect, it } from "vitest";
import { dateRangeWords, idSwatch, optionSwatch, rowColour, shortDate, SWATCHES } from "./look";
import type { Page, Property } from "./types";

const meta = { version: 1, created_at: "", updated_at: "", deleted_at: null };

describe("look", () => {
  it("maps option colour names onto Meridian swatches", () => {
    expect(optionSwatch("orange")).toBe("var(--terra)");
    expect(optionSwatch("purple")).toBe("var(--violet)");
    expect(optionSwatch(undefined)).toBeNull();
  });
  it("gives an id the same swatch every time", () => {
    expect(idSwatch("abc")).toBe(idSwatch("abc"));
    expect(SWATCHES).toContain(idSwatch("abc"));
  });
  it("colours a row by its first coloured select, else by its database", () => {
    const project: Property = { ...meta, id: "p", database_id: "db", name: "Project", type: "select", position: "a0", config: { options: [{ id: "o1", name: "Notes", colour: "green" }, { id: "o2", name: "Misc", colour: "grey" }] } };
    const row = (v: string) => ({ ...meta, id: "r", title: "", database_id: "db", props: { p: v } }) as unknown as Page;
    expect(rowColour(row("o1"), [project])).toBe("var(--green)");
    expect(rowColour(row("o2"), [project])).toBe(idSwatch("db"));
  });
  it("writes dates as short words", () => {
    expect(shortDate("2026-12-12", 2026)).toBe("Sat 12 Dec");
    expect(shortDate("2025-01-01", 2026)).toBe("Wed 1 Jan 2025");
    expect(shortDate("soon")).toBe("soon");
    expect(dateRangeWords("2026-12-12 → 2026-12-16", 2026)).toBe("Sat 12 Dec → Wed 16 Dec");
  });
});

it("tells a chosen icon from a default glyph", async () => {
  const { customIcon } = await import("./look");
  expect(customIcon("¶")).toBeNull();
  expect(customIcon("🌱")).toBe("🌱");
  expect(customIcon(null)).toBeNull();
});
