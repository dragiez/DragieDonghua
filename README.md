![Dragie Donghua: the Upcoming, Collection and History screens](docs/banner.png)

# Dragie Donghua

An unofficial Android app for watching donghua (Chinese animation) with English subtitles. It reads shows, episodes and video servers from [luciferdonghua.in](https://luciferdonghua.in) and plays them in a clean native player, without the site's ads, pop-ups and redirects.

> **Unofficial.** This app isn't affiliated with luciferdonghua.in, TVmaze, or any studio or streaming service. It doesn't host or upload any video; it only reads pages and streams that the site already links to. If the site changes its layout, parts of the app can stop working until the app is updated.

## Features

- **Your own collection.** Tap **+** on the home screen, search the site, and add any show with one tap. Press and hold a poster to remove a show.
- **Cached browsing.** Automatic refresh runs only on a fresh launch, at most once every six hours. Switching apps or returning from playback keeps the current content. Use the refresh button whenever you want to check sooner.
- **Premium titles** are checked before adding. Restricted titles show a popup with a link to their page on the website.
- **Movies and series** are grouped separately in the collection. Movies support full films and numbered parts, with trailers hidden until the full release.
- **Collection, Upcoming and History tabs**, with a featured banner and "Continue watching".
- **Release dates from [TVmaze](https://www.tvmaze.com)**, so an episode only counts as out once it has aired. The app finds each show on TVmaze and lines up the site's episode numbers with TVmaze's by air date. If TVmaze doesn't list a show or a new season yet, it falls back to the site's posting date, and expects the next episode a week after the last.
- **Preview detection:** a PV or trailer posted ahead of an episode isn't shown as the latest episode.
- **Every server the site lists**, turned into a direct stream: Dailymotion, Rumble, OK.ru, StreamPlay, VidHide-style hosts and others.
- **Automatic fallback:** if a server fails, the player moves on to the next one and resumes where you were.
- **Native player:** captions, quality and speed menus, ±10 s skips, swipe for brightness and volume, fullscreen.
- **Watch progress** is saved for every episode and kept even if you remove and re-add a show.

The app starts with four shows (Renegade Immortal, Beyond the Timescape, Spirit Realm Walker and Martial Universe season 7), which you can remove like any other.

## Install

1. Download the APK from the [latest release](../../releases/latest).
2. Open it on your phone. Android will ask you to allow installs from your browser or file manager the first time.

Requires Android 8.0 (API 26) or newer. Updates install over the previous version and keep your collection and progress.

## Build from source

You need JDK 17 or newer (Android Studio's bundled `jbr` works) and the Android SDK. Create `local.properties` in the project root pointing at the SDK:

```properties
sdk.dir=C\:\\Users\\you\\AppData\\Local\\Android\\Sdk
```

Then:

```powershell
.\gradlew.bat assembleDebug        # APK in app\build\outputs\apk\debug\
.\gradlew.bat testDebugUnitTest    # unit tests
```

On macOS or Linux use `./gradlew` instead.

## How it works

| File | Role |
| --- | --- |
| `CatalogSource.kt` | Searches the site, scrapes show pages, episode lists and mirrors, and turns each host's embed into a playable stream |
| `ReleaseCalendar.kt` | Finds shows on TVmaze and fetches and caches their air dates |
| `Shows.kt` | Show records, the starter shows, title parsing and episode-number alignment |
| `Library.kt` | Saved show list, episodes, watch progress, refresh, add and remove |
| `AddShowScreen.kt` | The search screen behind the **+** button |
| `WatchScreen.kt` | Server selection, fallback and ExoPlayer setup |
| `PlaybackOverlay.kt` | Player controls |
| `CatalogScreen.kt`, `UpcomingScreen.kt` | Home, series and upcoming screens |
| `Design.kt` | Colours, type, icons and artwork loading |
| `assets/*.json` | Episode lists and dates for the starter shows, so the app works before its first refresh |

Artwork isn't bundled. Each show's poster and banner are read from its page on the site, downloaded once, and cached on the device.

Everything is stored on the device in the app's private storage. There are no accounts, analytics or servers of its own; the app only talks to luciferdonghua.in, the video hosts it links to, and TVmaze.

### Network notes

- Some networks block HTTPS to OK.ru's video CDN (`vkuser.net`) while plain HTTP works. [`network_security_config.xml`](app/src/main/res/xml/network_security_config.xml) allows cleartext for those CDN domains only; everything else is HTTPS-only.
- Some phones turn off the system log. The app keeps its own playback log, which you can read from a debug build:

  ```powershell
  adb shell run-as org.dragie.donghua cat files/playback.log
  ```

## Reporting problems

Open an issue with the show, the episode, the server name and what happened. If you can, attach the playback log (see above), since most problems come from a video host changing how its player works.

## Credits

- Episode dates: [TVmaze](https://www.tvmaze.com/api), CC BY-SA 4.0 (see [`release-dates-license.txt`](app/src/main/assets/release-dates-license.txt))
- Fonts: Barlow and DM Sans, SIL Open Font License 1.1 (see [`app/src/main/assets`](app/src/main/assets))
- Show titles, artwork and videos belong to their respective owners. Apart from the screenshots in the banner above, the repository contains none of them: the app loads posters and banners from the site when it runs.

## License

[MIT](LICENSE). Use, fork, change and share it however you like; just keep the copyright notice.
