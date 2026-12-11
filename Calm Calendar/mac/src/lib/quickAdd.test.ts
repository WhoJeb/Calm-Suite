import { describe, expect, it } from "vitest";
import { parseQuickAdd, type QuickAddContext, type QuickDraft } from "./quickAdd";

// Friday 11 December 2026, 10:07; weeks start on Monday.
const ctx: QuickAddContext = {
  today: "2026-12-11",
  now: "10:07",
  weekStartsOn: 1,
  calendars: [
    { id: "p", name: "Personal" },
    { id: "w", name: "Work" },
    { id: "h", name: "Health" },
  ],
  labels: [
    { id: "l1", name: "Family" },
    { id: "l2", name: "Focus time" },
  ],
};

function draft(text: string, c: QuickAddContext = ctx): QuickDraft {
  const r = parseQuickAdd(text, c);
  if (r.kind !== "event") throw new Error(`expected an event for "${text}", got ${JSON.stringify(r)}`);
  return r.draft;
}
const when = (text: string) => {
  const d = draft(text);
  return { start: d.start, end: d.end, allDay: d.allDay };
};

describe("the examples from the brief", () => {
  it("Lunch with Sam fri 1pm #personal", () => {
    expect(draft("Lunch with Sam fri 1pm #personal")).toMatchObject({
      title: "Lunch with Sam", start: "2026-12-11T13:00:00", end: "2026-12-11T14:00:00", allDay: false,
      calendarId: "p", dated: true, rrule: null,
    });
  });
  it("Dentist tomorrow 9:30 for 45m", () => {
    expect(draft("Dentist tomorrow 9:30 for 45m")).toMatchObject({
      title: "Dentist", start: "2026-12-12T09:30:00", end: "2026-12-12T10:15:00",
    });
  });
  it("Standup every weekday 9am #work", () => {
    expect(draft("Standup every weekday 9am #work")).toMatchObject({
      title: "Standup", rrule: "FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR", repeatText: "Every weekday",
      start: "2026-12-11T09:00:00", end: "2026-12-11T10:00:00", calendarId: "w",
    });
  });
  it("Holiday 23 Dec - 2 Jan (all-day across the new year, end exclusive)", () => {
    expect(draft("Holiday 23 Dec - 2 Jan")).toMatchObject({
      title: "Holiday", allDay: true, start: "2026-12-23", end: "2027-01-03",
    });
  });
  it("Call mum next tuesday 18:00 @home", () => {
    expect(draft("Call mum next tuesday 18:00 @home")).toMatchObject({
      title: "Call mum", location: "home", start: "2026-12-15T18:00:00", end: "2026-12-15T19:00:00",
    });
  });
});

describe("relative days", () => {
  it("today, tomorrow, tmrw, day after tomorrow", () => {
    expect(when("Gym today").start).toBe("2026-12-11");
    expect(when("Gym tomorrow").start).toBe("2026-12-12");
    expect(when("Gym tmrw").start).toBe("2026-12-12");
    expect(when("Gym day after tomorrow").start).toBe("2026-12-13");
  });
  it("tonight defaults to 19:00 unless a time is given", () => {
    expect(when("Film tonight")).toEqual({ start: "2026-12-11T19:00:00", end: "2026-12-11T20:00:00", allDay: false });
    expect(when("Film tonight 21:30").start).toBe("2026-12-11T21:30:00");
  });
  it("in N days / weeks / months", () => {
    expect(when("Review in 3 days").start).toBe("2026-12-14");
    expect(when("Review in 2 weeks").start).toBe("2026-12-25");
    expect(when("Review in 1 month").start).toBe("2027-01-11");
  });
  it("next week and next month", () => {
    expect(when("Plan next week").start).toBe("2026-12-14");
    expect(when("Plan next month").start).toBe("2027-01-01");
  });
  it("a date alone is an all-day event of one day", () => {
    expect(when("Bins tomorrow")).toEqual({ start: "2026-12-12", end: "2026-12-13", allDay: true });
  });
});

describe("weekdays", () => {
  it("a plain weekday is the next one, today included", () => {
    expect(when("x fri").start).toBe("2026-12-11");
    expect(when("x friday").start).toBe("2026-12-11");
    expect(when("x saturday").start).toBe("2026-12-12");
    expect(when("x mon").start).toBe("2026-12-14");
    expect(when("x thursday").start).toBe("2026-12-17");
    expect(when("x thurs").start).toBe("2026-12-17");
    expect(when("x tues").start).toBe("2026-12-15");
  });
  it("this <day> is the same as the plain weekday", () => {
    expect(when("x this sunday").start).toBe("2026-12-13");
  });
  it("next <day> is that day in next week", () => {
    expect(when("x next fri").start).toBe("2026-12-18");
    expect(when("x next monday").start).toBe("2026-12-14");
    expect(when("x next sunday").start).toBe("2026-12-20");
  });
  it("next <day> follows the week start", () => {
    const sunday = { ...ctx, weekStartsOn: 0 };
    // Week of Sun 6 – Sat 12 Dec; next week starts Sun 13.
    expect(draft("x next sunday", sunday).start).toBe("2026-12-13");
  });
  it("'on' before a date is dropped from the title", () => {
    expect(draft("Lunch with Sam on fri").title).toBe("Lunch with Sam");
  });
});

describe("absolute dates", () => {
  it("day month, month day, ordinals, 'of'", () => {
    expect(when("x 23 Dec").start).toBe("2026-12-23");
    expect(when("x Dec 23").start).toBe("2026-12-23");
    expect(when("x 23rd of December").start).toBe("2026-12-23");
    expect(when("x December 23rd").start).toBe("2026-12-23");
    expect(when("x 1st sept").start).toBe("2027-09-01");
  });
  it("a day already passed this year means next year", () => {
    expect(when("x 4 Jan").start).toBe("2027-01-04");
    expect(when("x 10 Dec").start).toBe("2027-12-10");
    expect(when("x 11 Dec").start).toBe("2026-12-11");
  });
  it("explicit years", () => {
    expect(when("x 4 Jan 2026").start).toBe("2026-01-04");
    expect(when("x March 3, 2028").start).toBe("2028-03-03");
  });
  it("numeric day/month and ISO dates", () => {
    expect(when("x 23/12").start).toBe("2026-12-23");
    expect(when("x 2/1").start).toBe("2027-01-02");
    expect(when("x 2/1/28").start).toBe("2028-01-02");
    expect(when("x 2027-03-22").start).toBe("2027-03-22");
  });
  it("invalid dates are left in the title", () => {
    const d = draft("x 31/2");
    expect(d.dated).toBe(false);
    expect(d.title).toBe("x 31/2");
  });
});

describe("date ranges (all-day, both ends included)", () => {
  it("23-26 Dec", () => {
    expect(when("Trip 23-26 Dec")).toEqual({ start: "2026-12-23", end: "2026-12-27", allDay: true });
  });
  it("Dec 23 to Jan 2", () => {
    expect(when("Trip Dec 23 to Jan 2")).toEqual({ start: "2026-12-23", end: "2027-01-03", allDay: true });
  });
  it("Dec 28-30", () => {
    expect(when("Trip Dec 28-30")).toEqual({ start: "2026-12-28", end: "2026-12-31", allDay: true });
  });
  it("fri - sun", () => {
    expect(when("Weekend away fri - sun")).toEqual({ start: "2026-12-11", end: "2026-12-14", allDay: true });
  });
  it("from tomorrow until 20 dec", () => {
    expect(when("Course from tomorrow until 20 dec")).toEqual({ start: "2026-12-12", end: "2026-12-21", allDay: true });
  });
  it("for N days", () => {
    expect(when("Conference 3 Feb for 3 days")).toEqual({ start: "2027-02-03", end: "2027-02-06", allDay: true });
  });
});

describe("times", () => {
  it("12-hour times", () => {
    expect(when("x tomorrow 1pm").start).toBe("2026-12-12T13:00:00");
    expect(when("x tomorrow 1:30 pm").start).toBe("2026-12-12T13:30:00");
    expect(when("x tomorrow 12am").start).toBe("2026-12-12T00:00:00");
    expect(when("x tomorrow 12pm").start).toBe("2026-12-12T12:00:00");
    expect(when("x tomorrow 9 a.m.").start).toBe("2026-12-12T09:00:00");
  });
  it("24-hour times are taken literally", () => {
    expect(when("x tomorrow 18:00").start).toBe("2026-12-12T18:00:00");
    expect(when("x tomorrow 9:30").start).toBe("2026-12-12T09:30:00");
    expect(when("x tomorrow 07:15").start).toBe("2026-12-12T07:15:00");
  });
  it("noon and midnight", () => {
    expect(when("x tomorrow noon").start).toBe("2026-12-12T12:00:00");
    expect(when("x tomorrow at midnight").start).toBe("2026-12-12T00:00:00");
  });
  it("bare hours after 'at': 1–6 mean afternoon", () => {
    expect(when("x tomorrow at 3").start).toBe("2026-12-12T15:00:00");
    expect(when("x tomorrow at 9").start).toBe("2026-12-12T09:00:00");
    expect(when("x tomorrow at 12").start).toBe("2026-12-12T12:00:00");
  });
  it("a bare number without 'at' is not a time", () => {
    const d = draft("Room 5 tomorrow");
    expect(d.title).toBe("Room 5");
    expect(d.allDay).toBe(true);
  });
  it("a time alone means today", () => {
    expect(when("Call Jo 4pm")).toEqual({ start: "2026-12-11T16:00:00", end: "2026-12-11T17:00:00", allDay: false });
  });
  it("'at' before a time is dropped, 'at' elsewhere stays", () => {
    expect(draft("Meet at the cafe at 3pm").title).toBe("Meet at the cafe");
  });
  it("invalid times are not taken", () => {
    expect(draft("x tomorrow 25:00").allDay).toBe(true);
    expect(draft("x tomorrow 13pm").allDay).toBe(true);
  });
});

describe("time ranges", () => {
  it("9-11am, 2-4pm, 11-1pm", () => {
    expect(when("x tomorrow 9-11am")).toMatchObject({ start: "2026-12-12T09:00:00", end: "2026-12-12T11:00:00" });
    expect(when("x tomorrow 2-4pm")).toMatchObject({ start: "2026-12-12T14:00:00", end: "2026-12-12T16:00:00" });
    expect(when("x tomorrow 11-1pm")).toMatchObject({ start: "2026-12-12T11:00:00", end: "2026-12-12T13:00:00" });
  });
  it("24-hour ranges", () => {
    expect(when("x tomorrow 14:00-15:30")).toMatchObject({ start: "2026-12-12T14:00:00", end: "2026-12-12T15:30:00" });
  });
  it("from 9 to 5", () => {
    expect(when("Workshop tomorrow from 9 to 5")).toMatchObject({ start: "2026-12-12T09:00:00", end: "2026-12-12T17:00:00" });
  });
  it("1pm to 2:30pm and between 1pm and 2pm", () => {
    expect(when("x tomorrow 1pm to 2:30pm")).toMatchObject({ start: "2026-12-12T13:00:00", end: "2026-12-12T14:30:00" });
    expect(when("x tomorrow between 1pm and 2pm")).toMatchObject({ start: "2026-12-12T13:00:00", end: "2026-12-12T14:00:00" });
  });
  it("an end before the start runs into the next day", () => {
    expect(when("Party sat 22:00-01:00")).toMatchObject({ start: "2026-12-12T22:00:00", end: "2026-12-13T01:00:00" });
  });
  it("'and' alone is not a range", () => {
    expect(draft("Tom and Jerry 3pm").title).toBe("Tom and Jerry");
  });
});

describe("durations", () => {
  it("minutes and hours in several spellings", () => {
    const len = (t: string) => when(`x tomorrow 10:00 ${t}`).end.slice(11, 16);
    expect(len("for 45m")).toBe("10:45");
    expect(len("for 45 min")).toBe("10:45");
    expect(len("for 90 minutes")).toBe("11:30");
    expect(len("for 1h")).toBe("11:00");
    expect(len("for 1h30")).toBe("11:30");
    expect(len("for 1h 15m")).toBe("11:15");
    expect(len("for 1.5 hours")).toBe("11:30");
    expect(len("for 2 hours")).toBe("12:00");
    expect(len("for an hour")).toBe("11:00");
    expect(len("for half an hour")).toBe("10:30");
    expect(len("30 mins")).toBe("10:30");
  });
  it("a duration past midnight ends the next day", () => {
    expect(when("x tomorrow 23:30 for 1h").end).toBe("2026-12-13T00:30:00");
  });
  it("a duration with no time starts at the next quarter hour today", () => {
    expect(when("Read for 30m")).toEqual({ start: "2026-12-11T10:15:00", end: "2026-12-11T10:45:00", allDay: false });
  });
  it("'for' is dropped from the title", () => {
    expect(draft("Dentist tomorrow 9:30 for 45m").title).toBe("Dentist");
  });
});

describe("repeats", () => {
  const rule = (t: string) => draft(t).rrule;
  it("daily, weekly, monthly, yearly", () => {
    expect(rule("x daily")).toBe("FREQ=DAILY");
    expect(rule("x every day")).toBe("FREQ=DAILY");
    expect(rule("x weekly")).toBe("FREQ=WEEKLY");
    expect(rule("x every week")).toBe("FREQ=WEEKLY");
    expect(rule("x monthly")).toBe("FREQ=MONTHLY");
    expect(rule("x every month")).toBe("FREQ=MONTHLY");
    expect(rule("x yearly")).toBe("FREQ=YEARLY");
    expect(rule("x annually")).toBe("FREQ=YEARLY");
    expect(rule("x every year")).toBe("FREQ=YEARLY");
  });
  it("intervals", () => {
    expect(rule("x every 3 days")).toBe("FREQ=DAILY;INTERVAL=3");
    expect(rule("x every 2 weeks")).toBe("FREQ=WEEKLY;INTERVAL=2");
    expect(rule("x every other week")).toBe("FREQ=WEEKLY;INTERVAL=2");
    expect(rule("x fortnightly")).toBe("FREQ=WEEKLY;INTERVAL=2");
    expect(rule("x every 6 months")).toBe("FREQ=MONTHLY;INTERVAL=6");
  });
  it("one weekday: the picker's FREQ=WEEKLY, starting on that day", () => {
    const d = draft("Yoga every tuesday 18:00");
    expect(d).toMatchObject({ rrule: "FREQ=WEEKLY", start: "2026-12-15T18:00:00", repeatText: "Every Tuesday", title: "Yoga" });
    expect(draft("Run every other saturday").rrule).toBe("FREQ=WEEKLY;INTERVAL=2");
  });
  it("several weekdays", () => {
    const d = draft("Swim every mon, wed and fri 7am");
    expect(d.rrule).toBe("FREQ=WEEKLY;BYDAY=MO,WE,FR");
    expect(d.start).toBe("2026-12-11T07:00:00"); // today is a Friday
    expect(d.repeatText).toBe("Every Monday, Wednesday and Friday");
  });
  it("weekdays and weekends", () => {
    expect(rule("x weekdays")).toBe("FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR");
    expect(draft("x every weekend").start).toBe("2026-12-12");
    expect(rule("x every weekend")).toBe("FREQ=WEEKLY;BYDAY=SA,SU");
  });
  it("every weekday starting on a weekend moves to Monday", () => {
    expect(draft("Standup every weekday 9am", { ...ctx, today: "2026-12-12" }).start).toBe("2026-12-14T09:00:00");
  });
  it("nth / last weekday of the month (the picker's rules)", () => {
    const d = draft("Book club every 2nd tuesday 19:00");
    expect(d.rrule).toBe("FREQ=MONTHLY;BYDAY=2TU");
    expect(d.start).toBe("2027-01-12T19:00:00"); // 8 Dec has passed
    expect(d.repeatText).toBe("Every month on the 2nd Tuesday");
    const last = draft("Review every last friday of the month");
    expect(last.rrule).toBe("FREQ=MONTHLY;BYDAY=-1FR");
    expect(last.start).toBe("2026-12-25");
  });
  it("an explicit start date is kept when it fits", () => {
    expect(draft("Rent every month 1 Jan").start).toBe("2027-01-01");
  });
  it("until and count", () => {
    expect(rule("Standup every weekday 9am until 31 Jan")).toBe("FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR;UNTIL=20270131T235959");
    expect(rule("Course every monday until 1 Feb")).toBe("FREQ=WEEKLY;UNTIL=20270201");
    expect(rule("Physio every week 10 times")).toBe("FREQ=WEEKLY;COUNT=10");
  });
  it("words that merely contain 'every' are not repeats", () => {
    expect(draft("Everyone meeting tomorrow").rrule).toBeNull();
  });
});

describe("calendars, labels and location", () => {
  it("#tag matches a calendar exactly or by prefix, case-insensitive", () => {
    expect(draft("x #Work").calendarId).toBe("w");
    expect(draft("x #heal").calendarId).toBe("h");
    expect(draft("x #work").title).toBe("x");
  });
  it("a tag matching no calendar picks a label", () => {
    const d = draft("Dinner #family #focus_time");
    expect(d.calendarId).toBeNull();
    expect(d.labelIds).toEqual(["l1", "l2"]);
  });
  it("unknown tags are reported", () => {
    expect(draft("x #nope").unknownTags).toEqual(["nope"]);
  });
  it("the first matching calendar wins; later calendar tags may be labels", () => {
    expect(draft("x #work #personal").calendarId).toBe("w");
  });
  it("location runs to the end and may have several words", () => {
    const d = draft("Coffee with Ana @Cafe Nero, Soho tomorrow 10am");
    expect(d.title).toBe("Coffee with Ana");
    expect(d.location).toBe("Cafe Nero, Soho");
    expect(d.start).toBe("2026-12-12T10:00:00");
  });
  it("an email address is not a location", () => {
    const d = draft("Email bob@example.com tomorrow");
    expect(d.title).toBe("Email bob@example.com");
    expect(d.location).toBe("");
  });
});

describe("commands", () => {
  it("views and today", () => {
    expect(parseQuickAdd("week", ctx)).toEqual({ kind: "view", view: "week" });
    expect(parseQuickAdd("Agenda view", ctx)).toEqual({ kind: "view", view: "agenda" });
    expect(parseQuickAdd("today", ctx)).toEqual({ kind: "today" });
  });
  it("go to <date>", () => {
    expect(parseQuickAdd("go to 25 dec", ctx)).toEqual({ kind: "goto", date: "2026-12-25" });
    expect(parseQuickAdd("goto next friday", ctx)).toEqual({ kind: "goto", date: "2026-12-18" });
    expect(parseQuickAdd("go to march 2027", ctx)).toEqual({ kind: "goto", date: "2027-03-01" });
    expect(parseQuickAdd("jump to 2027-05", ctx)).toEqual({ kind: "goto", date: "2027-05-01" });
  });
  it("go to a past day-month stays in this year", () => {
    expect(parseQuickAdd("go to 1 dec", ctx)).toEqual({ kind: "goto", date: "2026-12-01" });
  });
  it("go to nonsense is reported, not created", () => {
    expect(parseQuickAdd("go to the moon", ctx).kind).toBe("invalid");
  });
});

describe("edge cases", () => {
  it("empty input", () => {
    expect(parseQuickAdd("   ", ctx)).toEqual({ kind: "empty" });
  });
  it("nothing date-like: not dated, so the full editor opens", () => {
    const d = draft("Buy milk");
    expect(d).toMatchObject({ title: "Buy milk", dated: false, allDay: true, start: "2026-12-11" });
  });
  it("only a date: empty title", () => {
    expect(draft("tomorrow 3pm").title).toBe("");
  });
  it("month names inside words are not dates", () => {
    const d = draft("Marching band tomorrow");
    expect(d.title).toBe("Marching band");
    expect(d.start).toBe("2026-12-12");
  });
  it("weekday-like words inside other words are ignored", () => {
    expect(draft("Sunday roast prep").start).toBe("2026-12-13");
    expect(draft("Monitor setup").dated).toBe(false);
  });
  it("leap day", () => {
    expect(when("x 29 Feb 2028").start).toBe("2028-02-29");
    expect(draft("x 29 Feb 2027").dated).toBe(false);
  });
  it("year rollover for a range written in December", () => {
    expect(when("Break 30 Dec - 3 Jan")).toEqual({ start: "2026-12-30", end: "2027-01-04", allDay: true });
  });
  it("words in any order", () => {
    expect(draft("#work 9am tomorrow Standup")).toMatchObject({ title: "Standup", calendarId: "w", start: "2026-12-12T09:00:00" });
  });
});
