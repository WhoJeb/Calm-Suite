# Calm Notes for Android

The phone app of Calm Notes (Pixel 9a, Android 14+). A native Jetpack Compose
app around the shared block editor (`Calm Notes/editor`), which runs in a
WebView. Notes live in a Room (SQLite) database on the phone and sync with
calm-server on Tower over Tailscale. `Calm Notes/spec.md` is the contract.

## What's where

```
app/src/main/java/app/calm/notes/
  core/      pure Kotlin, unit-tested on the JVM
    Tables.kt      the synced tables of spec §2 and their columns
    Store.kt       the storage interface + MemoryStore (the reference, used by tests)
    Writer.kt      the ONLY write path: rows + outbox (one entry per row, coalesced)
    Positions.kt   fractional position keys (spec §3), a port of the Rust one
    Formula.kt     formulas (spec §8)        } ports of the editor's TypeScript,
    Query.kt       filters and sorts (§7)    } checked by the shared test vectors
    Views.kt       board columns, calendar/timeline items (as the Mac's views.ts)
    Notes.kt       tree, daily note, captures, favourites, Trash, search
    Search.kt      what goes into the search index
    Assets.kt      the offline picture cache (files named by sha256)
  data/      Room database (Db.kt), Repository (screens' only door), link cards
  sync/      HTTP client, sync round (push then pull, spec §9), SSE, WorkManager
  editor/    EditorHost: the WebView bridge (spec §12)
  ui/        Compose screens (Meridian look): home / pages / databases tabs, page + keyboard toolbar, database
             (list / board / calendar / timeline), search, settings, capture, Trash
  widget/    the "today's note" home-screen widget
app/src/main/assets/editor/
  index.html  the editor page;  views.html  calendar/timeline page
  (editor-webview.js/.css and editor-mermaid.js are copied in at build time)
```

## Build

You need JDK 17 and the Android SDK (Android Studio installs both).

```sh
cd "Calm Notes/editor" && npm install && npm run build     # the editor bundle, once and after editor changes
cd "../android"
JAVA_HOME=/opt/homebrew/opt/openjdk@17 ./gradlew assembleDebug testDebugUnitTest
```

The Gradle task `copyEditorBundle` copies `../editor/dist/editor-webview.js`,
`editor-webview.css` and `editor-mermaid.js` into the app's assets; the build
stops with a clear message if they haven't been built.

The APK is `app/build/outputs/apk/debug/app-debug.apk`.

Tests (`testDebugUnitTest`) run on the JVM — no phone or emulator:
the shared vectors (positions, formulas, filters/sorts), the outbox rules,
the sync round against a fake server (MockWebServer), the same tests again on
the real Room store (Robolectric), and `ScreenRenderTest`, which draws the
main screens to `docs/android-*.png`.

## Install (later, by you)

Only ever for your own user on the phone:

```sh
adb install --user 0 -r app/build/outputs/apk/debug/app-debug.apk
```

Never install for all users (no plain `adb install`).

## Pair with the server

1. On the Mac, open calm-server's admin page and make a **pairing code**
   (the same flow as Calm Calendar and Calm Time).
2. In Calm Notes on the phone: **⚙ Settings** → check the server URL
   (default `https://unraid-server.tailfc0f2a.ts.net:8787`, Tower over
   Tailscale) →
   type the code → **Pair this phone**.
3. The first sync downloads everything; pictures download the first time a page
   shows them and are kept for offline use.

Unpairing (Settings → Unpair) keeps every note on the phone. If the server
forgets the phone (revoked in the admin page), the app unpairs itself on the
next sync, keeps the notes, and anything unsent is sent after pairing again.

The default server is HTTPS (Tailscale gives Tower a real certificate).
Cleartext HTTP is allowed only to the Mac's Tailscale address (a development
server) and to localhost for `adb reverse` (`res/xml/network_security_config.xml`).
A different plain-HTTP address must be added there first.

## When it syncs

At launch, every time you come back to the app, 1.5 s after you stop editing,
every 15 minutes in the background (WorkManager, when there's a network), and
— while the app is open — within a second of a change elsewhere (the server's
SSE stream). Edits are written to Room the moment the editor reports them, so
nothing typed is lost if the app is closed.

## Fonts

Inter (variable, opsz + wght) is bundled as `res/font/inter.ttf`, under the
SIL Open Font License 1.1 (`docs/OFL-Inter.txt`), the same file as Calm
Calendar's. The look is Meridian (navy / peach / Inter, as in Calm Calendar);
light or dark follows the phone.
