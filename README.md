# Greener TV

A home screen for the Amazon Fire TV Stick, built to feel calm and simple, a bit like Apple TV. It replaces Amazon's
busy, advert-filled home screen with large tiles, big readable text and just the things we actually use.

## What it does

- **A Home you can rearrange:** a new photo, NASA picture or painting every day (or a plain gradient), up to three widgets (football, BBC headlines, weather, on this day,
  word of the day and more) and a row of your apps, in four layouts. Scroll down for Films & TV, Live TV, Radio and Football.
- **Continue watching:** land on an app to see what you were watching there and its own picks; Films & TV starts with
  everything you're part-way through. Kept on the TV only. Progress needs notification access, granted once over ADB
  (`cmd notification allow_listener com.greener.aurora/com.greener.aurora.Watching`); without it, only titles opened
  from Greener TV are remembered.
- **A menu on the three-lines button** that jumps to any of them.
- **Football:** your Premier League team's next match, results and the table (Brighton to begin with). While they're playing,
  it shows the live score, match stats, goals and cards.
- **Ambiance:** full-screen scenes such as a fire, a fish tank or rain, with natural sound only.
- **Greener Games:** opens the PlayStation games in the TV's Games folder in RetroArch. It only shows if RetroArch is
  installed, and no games are included. An Xbox One controller works as a PlayStation one (A is X).
- **Your phone as a remote:** scan a code on the TV and your phone becomes a remote, a trackpad for websites and a keyboard, over
  your own Wi-Fi with nothing to install. Off until a code is first shown.
- **Your photos on Home:** send them from the phone page and they take turns as the background. They stay on the Fire TV.
- **Make it yours:** change the colours, background, layout, text size, widgets and app order from your phone, and watch the TV change as you go.
- **How It's Running:** memory, processor and heat, in Settings.
- **Greener TV page:** your own websites under headings you name, also shown when you land on it in the app row, opened full screen with an ad blocker.
- **Easy-read mode:** bigger words, stronger contrast.
- **Picked for you:** new and popular films and series on the services you actually have (data from TMDB).
  Hold OK on one for its details, cast and trailer.
- **Live TV and a TV guide:** a channel guide right on Home, with what's on now and next, and a full two-day guide (Freeview data).
- **Radio:** live UK stations on Home, Brighton & Sussex first, with the song or show that's on where the station shares it. Hold OK to add a favourite.
- **Search and Genie:** search your apps, or ask for something to watch ("a feel-good film") with the TV's keyboard or your phone's.
  Genie uses Google's Gemini. Each TV can have its own free key, added in Settings > Genie & Films.
- **YouTube without adverts:** YouTube's TV web page opens in a built-in player with an ad blocker.
- **Sleep timer:** turns the TV off after 15 minutes to 2 hours, pausing whatever is playing.
- **Gallery screensaver:** about 600 famous paintings and prints, with the title, artist and date.
- **Updates over the internet:** the Fire TV checks this repo once a day and offers new versions itself.

## How it's put together

| Path | What it is |
| --- | --- |
| `assets/index.html` | The whole interface (HTML, CSS and JavaScript in a WebView) |
| `assets/home.js`, `assets/home.css` | Home, its widgets, the menu, Football, Customise and the Greener TV page |
| `assets/scenes.js`, `assets/ambi.js` | Ambiance's scenes, and the script that shows only the video |
| `assets/games.js` | The Greener Games page |
| `assets/phone.html`, `assets/album.js` | The page a phone opens, and the photo album on the TV |
| `assets/yours.js` | Changes to Home made from the phone |
| `assets/sites.js` | Websites that arrive on every TV with an update |
| `assets/sharedkeys.js` | The free TMDB key every TV shares |
| `service/` | An optional key service (a small Cloudflare Worker), not in use |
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

Every copy shares the free TMDB key in `assets/sharedkeys.js`. Genie's AI picks need a Gemini key: copy
`assets/keys.example.js` to `assets/keys.js`: it is never committed, and a Fire TV that has had such a build keeps those keys.
`service/` is an optional Cloudflare Worker that can hold the keys privately; it is not in use.

### The key service

`service/setup.ps1` puts the keys on your own Cloudflare account and writes the service's address into
`assets/service.js`. After that, public updates bring films and Genie to every TV without the keys being in the app.

### Publishing an update

```powershell
.\publish-update.ps1 -VersionCode 61 -VersionName 4.7 -Notes "What's new"
```

This builds without your keys and refreshes `update/`. Commit and push it, and every Fire TV offers the update within
a day (or straight away from Settings > Greener TV Updates). Updates only install if they're signed with the same key
(`%USERPROFILE%\Android\aurora-debug.keystore`): back that file up, and never commit it.
