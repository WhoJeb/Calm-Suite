import { describe, expect, it } from "vitest";
import { NO_PROJECT, SWATCHES, swatchFor } from "./look";

describe("swatchFor", () => {
  it("keeps a swatch as it is (any case, with or without #)", () => {
    for (const s of SWATCHES) expect(swatchFor(s.hex)).toBe(s.hex);
    expect(swatchFor("#3d8bd8")).toBe("#3D8BD8");
    expect(swatchFor("3D8BD8")).toBe("#3D8BD8");
  });

  it("draws an older colour as the nearest swatch by hue", () => {
    expect(swatchFor("#2F5FA6")).toBe("#3D8BD8"); // a blue
    expect(swatchFor("#4D7A55")).not.toBe(NO_PROJECT); // a muted green
    expect(swatchFor("#C0392B")).toMatch(/^#/);
  });

  it("sends greys and nonsense to Grey", () => {
    expect(swatchFor("#5E6B7A")).toBe(NO_PROJECT);
    expect(swatchFor("#808080")).toBe(NO_PROJECT);
    expect(swatchFor("red")).toBe(NO_PROJECT);
    expect(swatchFor(null)).toBe(NO_PROJECT);
  });
});
