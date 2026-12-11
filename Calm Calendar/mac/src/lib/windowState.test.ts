import { describe, expect, it } from "vitest";
import { parseWindowState } from "./windowState";

const fallback = { sidebarOpen: true, year: 2026, month: 12 };

describe("parseWindowState", () => {
  it("uses the fallback for missing or broken data", () => {
    expect(parseWindowState(null, fallback)).toEqual(fallback);
    expect(parseWindowState("{nope", fallback)).toEqual(fallback);
    expect(parseWindowState('{"year": 2027, "month": 13}', fallback)).toEqual(fallback);
  });
  it("restores saved values", () => {
    expect(parseWindowState('{"sidebarOpen": false, "year": 2027, "month": 2}', fallback)).toEqual({
      sidebarOpen: false, year: 2027, month: 2,
    });
  });
  it("restores the view and date, ignoring bad ones", () => {
    expect(parseWindowState('{"view": "week", "date": "2027-03-22"}', fallback)).toEqual({ ...fallback, view: "week", date: "2027-03-22" });
    expect(parseWindowState('{"view": "year", "date": "soon"}', fallback)).toEqual(fallback);
  });
});
