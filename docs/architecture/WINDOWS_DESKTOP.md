# Podium for Windows (D-111)

The owner's Windows build is named **pluggereproducer.yy** (D-117): the window, the installer and
the Start menu and the boot animation use that name; the data folder stays `%APPDATA%\Podium`. It is Podium (GPL-3.0).

The same Podium — the device, the Wheel, every screen — as a native Windows app, built with
**Compose Multiplatform for desktop** from the Android code. Nothing is rewritten for the PC: the
screens, the design system, the queue, the sources and the database are the Android files,
compiled a second time for the JVM. Only what Android itself provides (an Activity, ExoPlayer,
MediaStore, the Keystore, WebView, the vibrator) has a Windows twin.

## Layout

```
desktop/                      a Gradle build of its own; no Android SDK needed
  settings.gradle.kts         includes the pure modules as they are, and desktop/modules/*
  build-logic/                podium.jvm.library, podium.desktop.compose (sharedSources, androidR)
  modules/
    compat/                   the few Android APIs shared code uses trivially, over the JVM and Skia
    core-interaction/ …       one module per Android module that has Android-only pieces
    app/                      AppGraph, the window (Main.kt), the installer
```

- **Pure modules** (`core:model`, `core:common`, `core:lyrics`, `sources:api`,
  `sources:youtubemusic`, `sources:addon`, `player:api`) are included unchanged.
- **Android modules** are compiled from their own `src/main/kotlin` through `sharedSources()`.
  Files named `*.android.kt` are Android-only and left out; each has a `*.desktop.kt` twin in
  `desktop/modules/<module>/`. A few whole files are excluded by name in the module's build
  (MainActivity, WebSignInActivity, the Keystore store…) and replaced the same way.
- **`R`** is generated from each module's `res/` (`androidR()`): fonts are registered so
  `Font(R.font.x)` loads them from the classpath.
- **`compat`** reimplements, in the `android.*` / `androidx.*` packages, only what is trivial:
  `SystemClock`, `Log`, `SharedPreferences` (a properties file per name), `Context` (Podium's folder
  in `%APPDATA%\Podium`), `Bitmap`/`BitmapFactory`/`Canvas`/`Matrix` over Skia, `Uri`, `LruCache`,
  `ExifInterface` (orientation only), `BackHandler` (Esc), the photo picker (Windows' Open dialog)
  and `Intent.ACTION_VIEW` (the browser). Anything with behaviour of its own is a `*.desktop.kt`.

To keep shared files compiling on both, Android-only parts were moved out of a few shared files
into `*.android.kt` siblings, without changing what they do on the phone: `Theme`
(reduced motion), `StatusPills` (soft shadow), `BootScreen` (the wordmark's outlines), `Glitter`,
`PodiumDatabase` (the builder), `CustomSources` (the clipboard), `ContinuousLine` (the canvas) and
`PodiumApp` (the haptic engine, the system bars, the share sheet). `PodiumApp` also takes an optional
`InputRouter`, so the window can feed it the keyboard and the mouse wheel.

## The desk (D-112)

On Windows Podium is built wide, 16:9 (`DeviceForm.DESK`, `DeskLayout`), laid out like a desktop
music app (owner, 2026-12-02): a side display with the places (each with its symbol) and "Your
library" (the listener's playlists with their covers), the main display with the usual paper, and the
player's bar across the foot: the song at the left, the transport (glass keys) over the seek bar in
the middle, favorite, lyrics, Up Next and the volume at the right. No Wheel on the computer. The side
display's edge can be dragged to resize it; the width is remembered. Now Playing shows the cover
alone on the left half and the lyrics as a list on the right, the sung line lit, a click on a timed
line seeking there. In Glass the body wears the playing cover, blurred, under frosted displays. Dark
by default; dark mode, adding a music folder and the computer's own music live in Settings.
`Main.kt` passes `form = DeviceForm.DESK`; the phone keeps the handheld form.

## What's different on Windows

| | Android | Windows |
|---|---|---|
| Player | Media3 `PlaybackService` | `VlcPlaybackController`: the same `QueueManager` and `QueueItemResolver`, libVLC (vlcj) as the engine; streams that need headers go through a local proxy |
| Local music | MediaStore | Folders (`~/Music` to begin with; the top bar's **Add a music folder** key), tags read with jaudiotagger |
| Sign-in | The provider's page in a locked-down WebView | The listener signs in in Firefox (or Zen, Floorp, LibreWolf, Waterfox) and Podium takes that session with one click (`FirefoxSession`); with another browser they paste the request's Cookie header. Podium never sees the password. The JVM runs with `sun.net.http.allowRestrictedHeaders=true`: the JDK's HttpURLConnection otherwise drops the `Origin` header, and YouTube Music refuses a signed-in request without it (Android's doesn't drop it) |
| Secrets | AES-GCM, key in the Android Keystore | AES-GCM, key in a file in Podium's folder (readable by that Windows user) |
| Challenge solver (D-98) | JavaScriptSandbox / WebView | GraalJS, in a context without host, file or network access |
| PoTokens | A hidden WebView page | None yet (the resolver's other clients) |
| Stickers' subject | MagicTouch on LiteRT | A colour region grown from the mark, refined with the same brushes |
| Haptics | The vibrator | None |
| Sounds | SoundPool | Java Sound, the same chord and clicks as WAV |
| Updates | Android's installer | The release page in the browser |
| Layout | The handheld: one screen above the Wheel | The desk: side display, main display, deck with the Wheel (D-112) |
| Input | Touch on the Wheel | The mouse on the Wheel; ↑/↓ and the mouse wheel turn it; Enter is the centre (hold for more), Space plays or pauses, ←/→ previous and next, Esc and Backspace are MENU |

**Spotify (D-113):** a second online service, chosen on the top bar beside YouTube Music; the
installer bundles librespot to play it. See [SPOTIFY.md](SPOTIFY.md).

**Layout (D-115):** places along the top bar (Home, Explore, Library), the main display across the
whole width with the online service's card home, and a player bar beneath it.

**SoundCloud (D-114):** the third online service on the switcher, through soundcloud.com's own API;
sign in from Firefox or Zen like YouTube Music. See `docs/decision-log.md` D-114.

**Not on Windows yet:** crossfade, the equaliser and effects, autoplay after the queue, the audio
meter (the orb and lyrics don't move with the music), the battery LED, tilt for the glitter, media
keys outside the window and Windows' media overlay, PoTokens.

## Building

```bash
cd desktop
./gradlew :app:run              # run from source (uses the computer's VLC 3, 64-bit)
./gradlew :app:packageMsi       # the installer, on Windows (JDK 21)
```

The **Windows desktop** workflow (`.github/workflows/desktop-windows.yml`) builds the `.msi` on a
Windows runner with libVLC 3.0.21 bundled (`resources/windows/vlc/`, LGPL-2.1, with VLC's
`COPYING.txt`), and attaches it to a `desktop-v*` release. The installed app finds its own libVLC
first and the computer's VLC otherwise. Podium's data lives in `%APPDATA%\Podium`.
