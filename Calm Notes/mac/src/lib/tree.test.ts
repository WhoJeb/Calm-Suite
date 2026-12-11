import { describe, expect, it } from "vitest";
import { dropPlacement, endPosition, homePath, visibleRows, wouldCycle } from "./tree";
import type { Page, Placement } from "./types";

const meta = { version: 1, created_at: "", updated_at: "", deleted_at: null };
const page = (id: string, title = id): Page => ({ ...meta, id, title, icon: null, cover: null, cover_position: 50, database_id: null, is_database: false, is_template: false, template_of: null, journal_date: null, full_width: false, source: "mac", ada_unreviewed: false });
const pl = (id: string, page_id: string, parent: string | null, position: string, is_home = true): Placement => ({ ...meta, id, page_id, parent_page_id: parent, position, is_home });

// work ─ projects ─ notes
//      └ meetings
// home
// notes is ALSO shown under home (multi-homing).
const pages = ["work", "projects", "notes", "meetings", "home"].map((id) => page(id));
const placements = [
  pl("p-work", "work", null, "a0"), pl("p-home", "home", null, "a1"),
  pl("p-projects", "projects", "work", "a0"), pl("p-meetings", "meetings", "work", "a1"),
  pl("p-notes", "notes", "projects", "a0"), pl("p-notes2", "notes", "home", "a0", false),
];

describe("visibleRows", () => {
  it("shows only top level when nothing is expanded", () => {
    expect(visibleRows(pages, placements, new Set()).map((r) => r.page.id)).toEqual(["work", "home"]);
  });
  it("walks expanded placements depth-first with depth and path", () => {
    const rows = visibleRows(pages, placements, new Set(["p-work", "p-projects"]));
    expect(rows.map((r) => `${r.depth}:${r.page.id}`)).toEqual(["0:work", "1:projects", "2:notes", "1:meetings", "0:home"]);
    expect(rows[2].path).toEqual(["work", "projects", "notes"]);
    expect(rows[0].hasChildren).toBe(true);
    expect(rows[2].hasChildren).toBe(false);
  });
  it("shows a multi-homed page in each place, expanding each copy on its own", () => {
    const rows = visibleRows(pages, placements, new Set(["p-home"]));
    expect(rows.map((r) => r.page.id)).toEqual(["work", "home", "notes"]);
    expect(rows[2].path).toEqual(["home", "notes"]);
  });
  it("skips deleted placements and placements under hidden pages", () => {
    const rows = visibleRows(pages.filter((p) => p.id !== "projects"), placements, new Set(["p-work"]));
    expect(rows.map((r) => r.page.id)).toEqual(["work", "meetings", "home"]);
  });
  it("never loops on a half-synced cycle", () => {
    const cyc = [...placements, pl("p-loop", "work", "notes", "a9")];
    const rows = visibleRows(pages, cyc, new Set(["p-work", "p-projects", "p-notes"]));
    expect(rows.filter((r) => r.page.id === "work")).toHaveLength(1);
  });
});

describe("homePath", () => {
  it("follows home placements upwards", () => {
    expect(homePath("notes", placements)).toEqual(["work", "projects", "notes"]);
  });
  it("is just the page at the top level", () => {
    expect(homePath("home", placements)).toEqual(["home"]);
  });
});

describe("wouldCycle", () => {
  it("refuses moving a page under itself or its descendants", () => {
    expect(wouldCycle("work", "work", placements)).toBe(true);
    expect(wouldCycle("work", "notes", placements)).toBe(true);
    expect(wouldCycle("notes", "meetings", placements)).toBe(false);
    expect(wouldCycle("projects", null, placements)).toBe(false);
  });
  it("counts every placement of the new parent", () => {
    // home is not under projects, but notes is shown under home: home → notes → … fine;
    // moving home under notes WOULD cycle (notes is under home).
    expect(wouldCycle("home", "notes", placements)).toBe(true);
  });
});

describe("dropPlacement", () => {
  const meetings = placements.find((p) => p.id === "p-meetings")!;
  const projects = placements.find((p) => p.id === "p-projects")!;
  it("drops before a sibling", () => {
    const r = dropPlacement(meetings, projects, "before", placements)!;
    expect(r.parent_page_id).toBe("work");
    expect(r.position < "a0").toBe(true);
  });
  it("drops inside, after the last child", () => {
    const r = dropPlacement(meetings, projects, "inside", placements)!;
    expect(r.parent_page_id).toBe("projects");
    expect(r.position > "a0").toBe(true);
  });
  it("drops after a row between it and the next", () => {
    const work = placements.find((p) => p.id === "p-work")!;
    const r = dropPlacement(meetings, work, "after", placements)!;
    expect(r.parent_page_id).toBeNull();
    expect(r.position > "a0" && r.position < "a1").toBe(true);
  });
  it("refuses a cycle", () => {
    const work = placements.find((p) => p.id === "p-work")!;
    expect(dropPlacement(work, projects, "inside", placements)).toBeNull();
  });
  it("handles equal neighbour positions", () => {
    const same = [...placements, pl("p-x", "meetings", "home", "a0")];
    const notes2 = same.find((p) => p.id === "p-notes2")!;
    const r = dropPlacement(projects, notes2, "after", same)!;
    expect(r.position > "a0").toBe(true);
  });
});

it("endPosition is after every sibling", () => {
  expect(endPosition("work", placements) > "a1").toBe(true);
  expect(endPosition("nobody", placements)).toBe("a0");
});
