# The Windows build's own dependencies

The Windows app (`desktop/`, D-111) uses the Android build's libraries where they run on the JVM,
and these in place of Android's own:

| Component | Used for | License | Source |
|---|---|---|---|
| Compose Multiplatform for desktop, Skiko | The UI and its drawing | Apache License 2.0 | github.com/JetBrains/compose-multiplatform |
| vlcj 4 | Talking to libVLC | GNU GPL-3.0 | github.com/caprica/vlcj |
| libVLC 3.0 (bundled by the installer, with its `COPYING.txt`) | Playing audio | GNU LGPL-2.1 or later (libVLC, libVLCcore); plugins under their own terms, see VLC's `COPYING.txt` | videolan.org |
| JNA | vlcj's native calls | Apache License 2.0 / LGPL-2.1 | github.com/java-native-access/jna |
| jaudiotagger | Reading tags of local files | GNU LGPL-2.1 | bitbucket.org/ijabz/jaudiotagger |
| GraalVM Polyglot, GraalJS (community) | The challenge solver's JavaScript | Universal Permissive License 1.0 (with third-party notices in the jars) | github.com/oracle/graaljs |
| AndroidX Room, SQLite bundled driver (KMP) | The library database | Apache License 2.0; SQLite is public domain | developer.android.com/kotlin/multiplatform |
| librespot 0.8 (bundled by the installer, with its `LICENSE.txt`) | Playing Spotify songs (D-113), as a separate program | MIT | github.com/librespot-org/librespot |
| JSON-java (org.json) | The few small files shared code reads with it | Public domain (since 20231013) | github.com/stleary/JSON-java |

A Java runtime (Eclipse Temurin, GPL-2.0 with the Classpath Exception) is packaged into the installer
by jpackage.
