// The app's shared state: what every screen reads (projects, tags, the
// running timer, recent entries …) plus the functions that reload it.
//
// It's a class with `$state` fields. In Svelte 5, `$state` makes a value
// "reactive": any component that reads `app.running` re-draws by itself when
// it changes. Because this file ends in `.svelte.ts`, Svelte compiles the
// runes here too, so one shared instance (`app`) works across components.
//
// The clock: durations on screen are minutes only, so `now` only moves when
// the running timer's minute changes (and at least every minute for "today").

import * as api from "./api";
import { addDays, today as getToday, weekStartOf } from "./format";
import { errorText } from "./errorText";
import { makeLookup } from "./report";
import type { Away, Client, EntryView, Favourite, Project, Recent, Settings, SyncStatus, Tag, Task } from "./types";

export type View = "timer" | "reports" | "projects" | "tags" | "settings";

class AppState {
  view = $state<View>("timer");
  sidebarOpen = $state(true);

  projects = $state<Project[]>([]);
  tasks = $state<Task[]>([]);
  tags = $state<Tag[]>([]);
  clients = $state<Client[]>([]);
  favourites = $state<Favourite[]>([]);
  recent = $state<Recent[]>([]);
  settings = $state<Settings | null>(null);
  sync = $state<SyncStatus | null>(null);
  away = $state<Away | null>(null);

  running = $state<EntryView | null>(null);
  /** Entries shown on the Timer screen: from `listFrom` to today. */
  entries = $state<EntryView[]>([]);
  listFrom = $state(addDays(getToday(), -13));

  /** Milliseconds; moves once a minute (see `startClock`). */
  now = $state(Date.now());
  today = $state(getToday());

  /** A calm notice with an optional Retry, shown at the top of the main area. */
  problem = $state<{ message: string; detail: string; retry?: () => void } | null>(null);

  lookup = $derived(makeLookup(this.projects, this.tasks, this.tags, this.clients));
  weekStart = $derived(weekStartOf(this.today, this.settings?.week_start ?? 1));

  /** Seconds of an entry right now (a running entry keeps growing). */
  seconds(e: EntryView): number {
    return e.running ? Math.max(0, Math.floor((this.now - Date.parse(e.start_at)) / 1000)) : e.duration_seconds;
  }

  /** Total seconds tracked on `day` (live). */
  dayTotal(day: string): number {
    return this.entries.filter((e) => e.day === day).reduce((s, e) => s + this.seconds(e), 0);
  }

  /** Total seconds tracked this week (live). */
  weekTotal = $derived(
    this.entries.filter((e) => e.day >= this.weekStart && e.day <= addDays(this.weekStart, 6)).reduce((s, e) => s + this.seconds(e), 0),
  );

  project(id: string | null | undefined): Project | undefined {
    return id ? this.lookup.projects.get(id) : undefined;
  }
  task(id: string | null | undefined): Task | undefined {
    return id ? this.lookup.tasks.get(id) : undefined;
  }
  tag(id: string): Tag | undefined {
    return this.lookup.tags.get(id);
  }

  fail(message: string, e: unknown, retry?: () => void) {
    this.problem = { message, detail: errorText(e), retry };
  }

  /** Projects, tasks, tags, clients, settings, favourites. */
  async loadCatalogue() {
    try {
      [this.projects, this.tasks, this.tags, this.clients, this.settings, this.favourites] = await Promise.all([
        api.listProjects(), api.listTasks(), api.listTags(), api.listClients(), api.getSettings(), api.listFavourites(),
      ]);
    } catch (e) {
      this.fail("Couldn't load your projects and settings.", e, () => this.loadAll());
    }
  }

  // Only the newest entries request may write its result.
  #latest = 0;
  /** The running timer, the Timer screen's entries and "recent". */
  async loadEntries() {
    const seq = ++this.#latest;
    const from = this.listFrom < this.weekStart ? this.listFrom : this.weekStart;
    try {
      const [running, entries, recent] = await Promise.all([api.getRunning(), api.listEntries(from, addDays(this.today, 1)), api.listRecent()]);
      if (seq !== this.#latest) return;
      this.running = running;
      this.entries = entries;
      this.recent = recent;
      this.now = Date.now();
      if (this.problem?.retry) this.problem = null;
    } catch (e) {
      if (seq === this.#latest) this.fail("Couldn't load your entries.", e, () => this.loadEntries());
    }
  }

  async loadAll() {
    this.problem = null;
    await this.loadCatalogue();
    await this.loadEntries();
    try {
      this.sync = await api.syncStatus();
      this.away = await api.getPendingAway();
    } catch {
      /* not important enough to complain about */
    }
  }

  /** Projects carry tracked time, so they change when entries do. */
  async afterEntryChange() {
    await this.loadEntries();
    try {
      [this.projects, this.tasks] = await Promise.all([api.listProjects(), api.listTasks()]);
    } catch {
      /* the next full load will catch up */
    }
  }

  #clock: ReturnType<typeof setTimeout> | undefined;
  /** Move `now` exactly when the running timer's minute changes (else every minute). */
  startClock() {
    clearTimeout(this.#clock);
    const t = Date.now();
    const base = this.running ? Date.parse(this.running.start_at) : 0;
    const wait = 60_000 - ((t - base) % 60_000) + 50;
    this.#clock = setTimeout(() => {
      this.now = Date.now();
      const d = getToday();
      if (d !== this.today) {
        this.today = d;
        this.loadEntries();
      }
      this.startClock();
    }, wait);
  }
  stopClock() {
    clearTimeout(this.#clock);
  }
}

export const app = new AppState();
