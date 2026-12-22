# Greener TV

A home screen for the Amazon Fire TV Stick, built to feel calm and simple, a bit like Apple TV. It replaces Amazon's
busy, advert-filled home screen with large tiles, big readable text and just the things we actually use.

## What it does

- **Your apps, three to a row:** Netflix, YouTube, Disney+, Prime Video, BBC iPlayer, Channel 4, Channel 5, NOW,
  Twitch, Luna, Apple TV and Spotify, plus a folder of favourite websites with up/down status lights.
- **Picked for you:** new and popular films and series on the services you actually have (data from TMDB).
  Hold OK on one for its details, cast and trailer.
- **Live TV and a TV guide:** what's on now across the free UK channels, and a two-day guide (Freeview data).
- **Radio:** a row of live UK stations at the bottom of Home, with Brighton & Sussex first. Hold OK to add a favourite.
- **Search and Genie:** search your apps, or ask for something to watch ("a feel-good film") by voice or keyboard.
  Genie uses Google's Gemini.
- **YouTube without adverts:** YouTube's TV web page opens in a built-in player with an ad blocker.
- **Sleep timer:** turns the TV off after 15 minutes to 2 hours, pausing whatever is playing.
- **Gallery screensaver, weather for Brighton, themes and highlight styles.**
- **Updates over the internet:** the Fire TV checks this repo once a day and offers new versions itself.

## How it's put together

| Path | What it is |
| --- | --- |
| `assets/index.html` | The whole interface (HTML, CSS and JavaScript in a WebView) |
| `assets/radio.js` | The radio station list |
| `assets/sitenav.js`, `assets/yt-tv.js` | Remote control and ad skipping for websites and YouTube |
| `assets/adblock-*.txt` | Ad blocker lists (`tools/build-adlists.js` rebuilds them) |
| `src/com/greener/aurora/` | The Android side: apps, live TV, radio player, installer, sleep timer, home-button watcher |
| `update/` | The latest public update (`version.json` + `aurora.apk`), read by every Fire TV running Greener TV |

The app ID is still `com.greener.aurora` (from its first name, Aurora). Keep it: changing it would make Fire TV see a
different app, losing settings and stopping updates.

## Building

Needs Java 17 and the Android SDK (build-tools 34, platform android-30) in `%USERPROFILE%\Android`.

```powershell
.\build.ps1 -VersionCode 60 -VersionName 4.6
```

### API keys

Copy `assets/keys.example.js` to `assets/keys.js` and add a TMDB key and a Gemini key. `keys.js` is never committed.
A build made with it is private: install it on a new Fire TV once over ADB (`adb install -r aurora.apk`). The Fire TV
keeps the keys, so later public updates (built without them) carry on working.

### Publishing an update

```powershell
.\publish-update.ps1 -VersionCode 61 -VersionName 4.7 -Notes "What's new"
```

This builds without your keys and refreshes `update/`. Commit and push it, and every Fire TV offers the update within
a day (or straight away from Settings > Greener TV Updates). Updates only install if they're signed with the same key
(`%USERPROFILE%\Android\aurora-debug.keystore`): back that file up, and never commit it.
