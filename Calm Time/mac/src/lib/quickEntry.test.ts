import { describe, expect, it } from "vitest";
import { fuzzyFind, isManual, parseQuickEntry, type QuickContext } from "./quickEntry";

const ctx: QuickContext = {
  projects: [
    { id: "p1", name: "Calm Time", active: true },
    { id: "p2", name: "Work", active: true },
    { id: "p3", name: "Personal", active: true },
    { id: "p4", name: "Calm Calendar", active: false },
  ],
  tasks: [
    { id: "t1", project_id: "p1", name: "Sync" },
    { id: "t2", project_id: "p1", name: "Reports" },
    { id: "t3", project_id: "p2", name: "Support", done: false },
  ],
  tags: [
    { id: "g1", name: "dev" },
    { id: "g2", name: "design" },
    { id: "g3", name: "admin" },
  ],
};

describe("fuzzyFind", () => {
  it("prefers exact, then prefix, then word prefix, then contains, then letters in order", () => {
    expect(fuzzyFind("work", ctx.projects)?.id).toBe("p2");
    expect(fuzzyFind("calm", ctx.projects)?.id).toBe("p1"); // shorter of two prefixes
    expect(fuzzyFind("time", ctx.projects)?.id).toBe("p1");
    expect(fuzzyFind("ersona", ctx.projects)?.id).toBe("p3");
    expect(fuzzyFind("clmtm", ctx.projects)?.id).toBe("p1");
    expect(fuzzyFind("calm-time", ctx.projects)?.id).toBe("p1");
    expect(fuzzyFind("calmtime", ctx.projects)?.id).toBe("p1");
    expect(fuzzyFind("zzz", ctx.projects)).toBe(null);
  });
});

describe("parseQuickEntry", () => {
  it("reads a timer line", () => {
    const q = parseQuickEntry("Fix sync bug @calm /sync #dev $", ctx);
    expect(q).toMatchObject({ description: "Fix sync bug", project_id: "p1", task_id: "t1", tag_ids: ["g1"], billable: true, problems: [] });
    expect(isManual(q)).toBe(false);
  });

  it("finds a task in any project and fills the project in", () => {
    const q = parseQuickEntry("Ticket /supp", ctx);
    expect(q).toMatchObject({ project_id: "p2", task_id: "t3", description: "Ticket" });
  });

  it("matches active projects before archived ones", () => {
    expect(parseQuickEntry("@cal", ctx).project_id).toBe("p1");
    expect(parseQuickEntry("@calendar", ctx).project_id).toBe("p4");
  });

  it("reads durations and day words for manual entries", () => {
    expect(parseQuickEntry("Standup @work 45m yesterday", ctx)).toMatchObject({
      description: "Standup", project_id: "p2", duration_minutes: 45, day_offset: -1,
    });
    expect(parseQuickEntry("x 1h30", ctx).duration_minutes).toBe(90);
    expect(parseQuickEntry("x 1h30m", ctx).duration_minutes).toBe(90);
    expect(parseQuickEntry("x 2h", ctx).duration_minutes).toBe(120);
    expect(parseQuickEntry("x 1.5h", ctx).duration_minutes).toBe(90);
  });

  it("reads time ranges", () => {
    expect(parseQuickEntry("Review 9:00-10:30 today", ctx)).toMatchObject({ description: "Review", start: "09:00", end: "10:30", day_offset: 0 });
    expect(parseQuickEntry("Call 14-15:15", ctx)).toMatchObject({ start: "14:00", end: "15:15" });
    expect(parseQuickEntry("Bad 25:00-26:00", ctx).start).toBe(null);
  });

  it("keeps 'today' as a word when there is no time", () => {
    const q = parseQuickEntry("Plan today", ctx);
    expect(q).toMatchObject({ description: "Plan today", day_offset: null });
  });

  it("reports names that match nothing and never invents them", () => {
    const q = parseQuickEntry("Thing @nope #nada", ctx);
    expect(q.project_id).toBe(null);
    expect(q.tag_ids).toEqual([]);
    expect(q.problems).toHaveLength(2);
    expect(q.description).toBe("Thing");
  });

  it("leaves lone symbols in the text", () => {
    expect(parseQuickEntry("A @ B # C /", ctx).description).toBe("A @ B # C /");
  });
});
