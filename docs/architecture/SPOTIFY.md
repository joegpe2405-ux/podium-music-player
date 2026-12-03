# Spotify (D-113)

Spotify is Podium's second online service on Windows, built the way
[spotifast](https://github.com/crmne/spotifast) does it. Everything provider-specific is in
`sources/spotify`; screens see facets and capabilities only.

## What the listener does once

1. With a **Spotify Premium** account, make an app at developer.spotify.com/dashboard:
   redirect URI `http://127.0.0.1:8989/login`, **Web API** ticked. Add your account (and up to four
   friends') under User Management.
2. In Podium, choose **Spotify** on the top bar, open the account, paste the app's **Client ID** and
   choose **Sign in with your browser**. Approve in the browser.
3. Spotify asks once more, for playback. After that Podium signs in by itself.

## How it fits

```
DeskServices (top bar) ─► SourceSettings.move: Spotify first among ONLINE sources
SpotifySource ─ SpotifyApi (Web API, PKCE grant, refresh) ─ SpotifyMapper (model, ISRC)
             └ playback ─► LibrespotStreams
                             librespot.exe --backend pipe ──PCM──► WAV on 127.0.0.1 ──► libVLC
                             Web API: PUT /me/player/play on device "Podium" at the WAV's position
```

| Piece | File |
|---|---|
| Sign-in (PKCE, local redirect server on port 8989) | `SpotifyAuth.kt` |
| Authorised calls, refresh, error mapping | `SpotifyApi.kt` |
| JSON to `Track`, `AlbumSummary`, … | `SpotifyMapper.kt` |
| Facets (catalogue, account, shelves, artwork, playback) | `SpotifySource.kt` |
| librespot process, WAV server, Connect control | `LibrespotStreams.kt` |
| The switcher and the Client ID form | `desktop/modules/app/.../DeskServices.desktop.kt`, `DeskAccount.desktop.kt` |

## Limits

- Premium only, for making the app and for playing. Five accounts per app.
- Ten search results per kind; no recommendations, radio or autoplay from Spotify.
- librespot is unofficial: Spotify can refuse a song's audio key or change its protocol.
- A short glitch is possible at the start of a song after a skip (the old song's last bytes).
- The installer builds librespot 0.8.0 from crates.io (`.github/workflows/desktop-windows.yml`).
  Running from Gradle needs `librespot` on the PATH.
