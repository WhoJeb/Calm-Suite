# Calm Maps — Android app

Kotlin + Jetpack Compose, MapLibre Native Android, kotlinx.serialization, coroutines.
Package `app.calm.maps`, minSdk 34, compile/target SDK 36, version 0.1.0. Everything runs on the phone.

The visual contract is `Calm Maps/design/mockups.html` (Meridian: navy / peach / Inter).

## Build, test, install

```sh
cd "Calm Maps/android"
./gradlew :core:test :app:assembleDebug            # JVM tests for the logic, then the APK
adb -s <serial> install --user 0 -r app/build/outputs/apk/debug/app-debug.apk
adb -s <serial> shell am start --user 0 -n app.calm.maps/.MainActivity
```

Install on the phone's main user only: always `adb install --user 0`, never for all users.

`local.properties` (gitignored) points Gradle at the Android SDK:
`sdk.dir=/Users/whojeb/Library/Android/sdk`. Create it if it's missing.

## Layout

```
core/                         pure Kotlin/JVM (no Android): all testable logic goes here, test-first
└── src/main/kotlin/app/calm/maps/core/
    └── MapStyles.kt              map style URLs (OpenFreeMap "Liberty" as a placeholder)
app/                          the Compose app, depends on :core
└── src/main/java/app/calm/maps/
    ├── MainActivity.kt           edge to edge, CalmTheme { HomeScreen() }
    └── ui/
        ├── HomeScreen.kt         mockup screen 1, static: map, scrims, attribution, search bar
        ├── CalmMap.kt            MapLibre MapView in Compose, stepped through the lifecycle
        └── theme/
            ├── Theme.kt          Meridian night/day tokens from the mockups, list colours, Inter type
            └── Icons.kt          line icons copied from the mockups' SVG symbols
```

Guidance, search, addresses and driving data belong in `:core` with JUnit tests
(`./gradlew :core:test`); the app module only draws and wires.

## Notes

- Map style: OpenFreeMap's free vector style `https://tiles.openfreemap.org/styles/liberty` until
  Calm Maps has its own Meridian style. It's light in both themes for now. MapLibre's logo and
  attribution button are off; the home screen draws the attribution text above the search bar.
- The map opens on Newtown, Sydney, until location is added.
- MapLibre: `org.maplibre.gl:android-sdk` 13.8.0 (OpenGL ES). The debug APK carries native
  libraries for every ABI, so it's large (~80 MB).
- Font: Inter (variable, opsz + wght) bundled as `res/font/inter.ttf` under the SIL OFL, the same
  file as Calm Calendar; licence in `docs/OFL-Inter.txt`.
- The launcher icon is a placeholder pin on navy until there's a `design/icons/calm-maps.svg`.
