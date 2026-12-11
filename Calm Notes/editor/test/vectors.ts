// Loads the shared test vectors (Calm Notes/shared/test-vectors) so every
// implementation runs exactly the same cases.
import { readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";

const dir = fileURLToPath(new URL("../../shared/test-vectors/", import.meta.url));

export function loadVectors<T = any>(name: string): T {
  return JSON.parse(readFileSync(dir + name, "utf8")) as T;
}
