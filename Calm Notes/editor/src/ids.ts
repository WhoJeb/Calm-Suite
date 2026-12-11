// New row ids are random UUIDs made on the device (spec §2: "client UUID,
// lowercase"). Because each device makes its own, two offline devices can
// create blocks at the same time without ever clashing.

export function newId(): string {
  const c = globalThis.crypto;
  if (c && typeof c.randomUUID === "function") return c.randomUUID();
  // randomUUID only exists in "secure contexts"; a WebView page loaded from a
  // file:// URL may not be one. Build a version-4 UUID by hand instead.
  const bytes = new Uint8Array(16);
  c.getRandomValues(bytes);
  bytes[6] = (bytes[6] & 0x0f) | 0x40; // version 4
  bytes[8] = (bytes[8] & 0x3f) | 0x80; // variant 10xx
  const hex = Array.from(bytes, (b) => b.toString(16).padStart(2, "0")).join("");
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`;
}
