# AzureWaves for Android

AzureWaves is Frz's music app. The Android version searches and streams YouTube Music (same
`youtubei/v1/search` endpoint and the same JSON parsing helpers as the
[desktop app](https://github.com/surajnet4-stack/azurewaves)), and also plays the audio files saved
on the phone. Warm amber look, small APK (about 1.6 MB), low RAM.

**Made by Frz · 4VILL LABS**

## What it does

- **Home** – search box, Recently played, and YouTube Music shelves (Latest, Today, Charts).
- **Search** – YouTube Music songs, albums and playlists with cover, title, artist and duration.
  Tap a song to stream it. Open an album or playlist and press **Save** to keep it in your library.
- **Now Playing** – big cover, title, artist, seek bar, previous / next, shuffle, repeat, sleep timer,
  queue, add to Liked Songs or a playlist.
- **Local** – audio files on the phone, as a second tab (Songs, Albums, Artists, Folders).
- **Playlists** – Liked Songs, own playlists (rename, delete, reorder, add/remove songs) and saved
  YouTube Music albums and playlists. All saved on the device with DataStore.
- **Share playlists** – on a playlist menu tap **Share** to get a short code (`AWPL1.…`) that holds
  the playlist name and its YouTube songs, compressed and Base64URL-encoded. The sender's short UID
  (like `AW-7K3M`) is shown beside it. **Playlists › Import from code** reads a code, shows the name
  and song count, and saves it as a new playlist. No server, works offline. The exact format is in
  [docs/playlist-share-code.md](docs/playlist-share-code.md) so the desktop app can match it.
- **Settings** – warm accent colours, equalizer presets, local rescan, About.
- **Widgets** – small (2x2) and medium (4x2) home screen widgets with cover, title, artist,
  play/pause and next.
- **Media session** – lock screen and notification controls through `MediaSessionService`.
- **Idle** – when the app is closed and nothing plays, the service asks itself to stop so the
  player is released.

## How streaming works

Each YouTube track is a `MediaItem` with the URI `azurewaves://yt/<videoId>`. ExoPlayer reads it
through a `ResolvingDataSource`: on the loader thread `StreamResolver` calls the InnerTube `player`
endpoint with the anonymous clients (IOS_PRODUCER, VISIONOS, ANDROID_VR, IOS, ANDROID, with a
`visitorData` id from the search response) and returns the best audio-only stream URL (itag 140
AAC, else the highest bitrate audio, else the muxed stream) plus the matching `User-Agent` header.
No WebView, no JavaScript signature solving: only direct URLs with a plain signature are used.

## Build

Requirements: JDK 17, Android SDK (platform 36, build-tools 35), Gradle 8.14.3+ (or Android Studio).

```
gradle :app:assembleRelease
```

The release APK is signed with the Android debug key so it installs directly on a phone.
The CI workflow in `.github/workflows/android.yml` builds the same APK on every push.

## Tests

- `ScreenshotTest` (Robolectric, native graphics) renders each screen and the widgets at
  1080x1920 and 720x1600 and writes PNGs to `app/build/screenshots`.
- `LiveApiTest` calls the real YouTube Music endpoints through the app's own code (needs internet).
- `PlaylistShareTest` checks the share code format: round trip, the fixed test vector from the doc,
  local songs left out, and friendly errors for broken, old or foreign codes.

## Known limits

- YouTube can ask for "Sign in to confirm you're not a bot" on some videos from some networks
  (data centre / VPN IPs). A normal phone connection works for most songs. When a stream fails the
  app shows the reason and tries the next client once.
- The app is a private, personal project. It is not affiliated with YouTube or Google.
- Playback, RAM use and widgets were checked in Robolectric renders and with live API calls, not
  on a physical phone.
