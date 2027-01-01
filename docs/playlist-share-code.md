# AzureWaves playlist share code — format `AWPL1`

Version 1. Used by AzureWaves for Android 1.2.0 and later, and by the desktop app.
A share code carries a whole playlist in one text string. No server, no account, no internet
needed to make or to read a code.

## Code text

```
code = "AWPL1." + Base64URL-NoPad( GZIP( UTF-8( payload_json ) ) )
```

- **Prefix**: the ASCII text `AWPL1.` (5 letters, a dot). It names this format and its version.
  A later format gets a new prefix (`AWPL2.`), so old apps can say "another version".
- **Payload**: a UTF-8 JSON object (see below). The encoder SHOULD write it with no spaces
  (`{"v":1,...}`). The decoder MUST ignore key order and any whitespace inside the JSON.
- **GZIP**: standard gzip (RFC 1952). Any compression level is valid. The gzip header fields
  (mtime, XFL, OS) do not matter; the decoder only reads the deflate stream and the CRC32.
- **Base64URL-NoPad**: RFC 4648 section 5 alphabet `A-Z a-z 0-9 - _`, **without** `=` padding.
  A standard base64 (`+`, `/`, `=`) is not valid.
- **Whitespace** in the pasted text (line breaks, spaces from chat apps) is removed before
  decoding. A code must be a single token: no spaces inside the JSON part.

## Payload JSON

```json
{"v":1,"u":"AW-7K3M","n":"Trip","t":[["Kesariya","Arijit Singh","xTvyyoF_LZY"],["Shape of You","Ed Sheeran","JGwWNGJdvx8"]]}
```

| Key | Type | Meaning |
|-----|------|---------|
| `v` | integer | Format version. Must be `1` for `AWPL1`. |
| `u` | string | Sender UID: `AW-` + 4 characters from `23456789ABCDEFGHJKMNPQRSTUVWXYZ` (for example `AW-7K3M`). Empty string if unknown. |
| `n` | string | Playlist name, 1 to 120 characters, trimmed. |
| `t` | array | Songs in playlist order. Each song is `[title, artist, videoId]`. |

Song entry `[title, artist, videoId]`:

- `title`: string, 1 to 200 characters, trimmed. Empty title → skip the song.
- `artist`: string, 0 to 200 characters, trimmed. Empty artist → decoder uses `"Unknown artist"`.
- `videoId`: string, exactly 11 characters from `A-Z a-z 0-9 - _` (a YouTube video id).
  A bad id → skip the song.
- At most **1000** songs. Extra entries are ignored.
- Local files on the sender's phone have no YouTube id and are **not** put in a code.

After decoding, the playlist is saved as a new playlist. Each song becomes a normal YouTube
track of the app: `id = videoId`, `title`, `artist`, `album = ""`, `durationMs = 0`,
`source = "yt"`, and cover `https://i.ytimg.com/vi/<videoId>/mqdefault.jpg`.
The player resolves the stream from `videoId`, exactly like a song found by search.

## Encode steps

1. Keep only tracks with `source != "local"` and a valid `videoId` (valid = 11 characters from
   `A-Z a-z 0-9 - _`). Remove duplicate `videoId`s (keep the first). Cap at 1000 songs.
2. Build the JSON object `{v:1, u:<uid>, n:<name>, t:[[title,artist,id], ...]}`.
3. Encode it as UTF-8 bytes and compress with gzip.
4. Encode the gzip bytes as Base64URL without padding.
5. Put `AWPL1.` in front.

## Decode steps

1. Remove all whitespace characters from the input text.
2. Empty input → "paste a code first".
3. Input must start with `AWPL`. If not → "not an AzureWaves playlist code".
4. Find the first `.`. The characters between `AWPL` and `.` must be a decimal number:
   - not a number → "not an AzureWaves playlist code"
   - no dot → "damaged or incomplete"
   - number is not `1` → "made by another version of AzureWaves"
5. Base64URL-decode the text after the dot. A decoding error → "damaged or incomplete".
6. Gunzip the bytes (stop if the output is larger than 2 MiB) → "damaged or incomplete" on error.
7. Parse the JSON (UTF-8). A parse error → "damaged or incomplete".
8. Check `v == 1` → otherwise "made by another version of AzureWaves".
9. Read `n` (trim, max 120). Empty → "no playlist name".
   Read `u` (trim, max 40), may be empty.
10. Read `t`. For each entry build a track as described above. Skip bad entries and duplicate
    video ids. If no track is left → "no songs that AzureWaves can play".
11. Return `name`, `senderUid`, `tracks`.

Never crash on bad input. A code longer than 100000 characters is rejected before decoding.

## Limits

| Limit | Value |
|-------|-------|
| Code length | 100000 characters |
| Decompressed JSON size | 2 MiB (2097152 bytes) |
| Songs | 1000 |
| Playlist name | 120 characters |
| Title / artist | 200 characters each |

## Test vector

Payload (124 bytes):

```json
{"v":1,"u":"AW-7K3M","n":"Trip","t":[["Kesariya","Arijit Singh","xTvyyoF_LZY"],["Shape of You","Ed Sheeran","JGwWNGJdvx8"]]}
```

Code (188 characters, gzip level 9, mtime 0):

```
AWPL1.H4sIAAAAAAACA6tWKlOyMtRRKlWyUnIM1zX3NvZV0lHKA_JCijILgMwSJavoaCXv1OLEoszKRKCAY1FmVmaJQnBmXnoGkFsRUlZZme8W7xMVqRSrE60UnJFYkKqQn6YQmV8KlHZNUQjOSE0tSswDcrzcy8P93L1SyioslGJjawHc436KfAAAAA
```

Decodes to: name `Trip`, sender uid `AW-7K3M`, 2 songs: `Kesariya` / `Arijit Singh` /
`xTvyyoF_LZY` and `Shape of You` / `Ed Sheeran` / `JGwWNGJdvx8`.
The Android app has this exact vector in `PlaylistShareTest.kt`.

## Error texts (Android app)

| Case | Message |
|------|---------|
| Empty input | This is not shown; the Import button stays off. |
| Not a code | This is not an AzureWaves playlist code. AzureWaves codes start with AWPL1. |
| Other version (prefix or `v`) | This code was made by another version of AzureWaves. Update the app, then try again. |
| Bad base64 / gzip / JSON / missing `t` | This code is damaged or incomplete. Copy the whole code again and paste it. |
| Empty name | This code has no playlist name. |
| No usable songs | This code has no songs that AzureWaves can play. |
| Too long | This is too long to be a playlist code. Check what you pasted. |

The desktop app can use the same texts or shorter ones. The parts that must match are the code
text and the payload.

## Sender UID

The UID is a short local id, made once per install from a secure random generator and kept in
the app settings (Android: `SharedPreferences` key `uid`). It is not an account and is not
checked by a server. The receiver only shows it ("from AW-7K3M") and does not trust it.
