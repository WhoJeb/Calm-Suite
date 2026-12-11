import { describe, expect, it } from "vitest";
import { lastPageId, pageIdFromUrl } from "./deeplink";

const ID = "3f2b8c1e-9a4d-4e6f-8b7a-1c2d3e4f5a6b";

describe("pageIdFromUrl", () => {
  it("reads the id from a page link", () => {
    expect(pageIdFromUrl(`calm-notes://page/${ID}`)).toBe(ID);
  });

  it("tolerates a trailing slash, query, fragment and surrounding space", () => {
    expect(pageIdFromUrl(`calm-notes://page/${ID}/`)).toBe(ID);
    expect(pageIdFromUrl(`calm-notes://page/${ID}?from=dashboard#x`)).toBe(ID);
    expect(pageIdFromUrl(`  calm-notes://page/${ID}\n`)).toBe(ID);
  });

  it("lowercases the id and accepts an uppercased scheme or host", () => {
    expect(pageIdFromUrl(`calm-notes://page/${ID.toUpperCase()}`)).toBe(ID);
    expect(pageIdFromUrl(`CALM-NOTES://PAGE/${ID}`)).toBe(ID);
  });

  it("returns ids it can't vouch for exist (the page view shows not-found)", () => {
    expect(pageIdFromUrl("calm-notes://page/nope")).toBe("nope");
  });

  it("ignores everything else", () => {
    for (const url of [
      "",
      "not a url",
      `https://page/${ID}`,
      `calm-asset://page/${ID}`,
      `calm-notes://database/${ID}`,
      "calm-notes://page",
      "calm-notes://page/",
      `calm-notes://page/${ID}/extra`,
      `calm-notes:page/${ID}`,
      "calm-notes://page/has%20space",
      "calm-notes://page/..%2F..",
      "calm-notes://page/%E0%A4%A",
      `calm-notes://page/${"a".repeat(65)}`,
    ]) {
      expect(pageIdFromUrl(url), url).toBeNull();
    }
  });
});

describe("lastPageId", () => {
  it("takes the last page link in the batch, skipping others", () => {
    expect(lastPageId([`calm-notes://page/a`, `calm-notes://page/b`, "https://x"])).toBe("b");
  });

  it("is null for no links", () => {
    expect(lastPageId(null)).toBeNull();
    expect(lastPageId([])).toBeNull();
    expect(lastPageId(["https://example.com"])).toBeNull();
  });
});
