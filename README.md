<p align="center">
  <img src="docs/logo.svg" width="88" alt="">
</p>

<h1 align="center">OneStyle Widgets</h1>

<p align="center">
  Clock and weather widgets for any Android phone, inspired by the look of OnePlus Widget.
</p>

<p align="center">
  <a href="../../releases/latest"><strong>Download APK</strong></a> ·
  <a href="#getting-started">Getting started</a> ·
  <a href="#build-and-test">Build</a> ·
  <a href="../../issues">Report an issue</a> ·
  <a href="README.uk.md">Українською</a>
</p>

<p align="center">Android 12+ &nbsp; · &nbsp; English and Ukrainian &nbsp; · &nbsp; No ads, no tracking, no root</p>

## Widgets

| Clock | Weather | Weather + clock |
| :---: | :---: | :---: |
| <img src="docs/images/clock.png" width="270" alt="Clock widget: weekday, time with a red first digit, date"> | <img src="docs/images/weather.png" width="270" alt="Weather widget: temperature with a red first digit, conditions, date"> | <img src="docs/images/wclock.png" width="270" alt="Weather and clock widget: date, conditions and temperature, time"> |

### Styles and themes

| Style 2.0 | Classic 1.x | Outline |
| :---: | :---: | :---: |
| <img src="docs/images/v2.png" width="270" alt="Clock in the 2.0 style"> | <img src="docs/images/classic.png" width="270" alt="Weather and clock in the classic style with capital letters"> | <img src="docs/images/outline.png" width="270" alt="Clock with outlined yellow letters on a dark card"> |
| **All yellow** | **Material You** | **Dark card** |
| <img src="docs/images/yellow.png" width="270" alt="Clock with yellow letters"> | <img src="docs/images/dynamic.png" width="270" alt="Weather and clock on a card in wallpaper colors"> | <img src="docs/images/dark.png" width="270" alt="Weather on a dark card with an icon and the place name"> |

<details>
<summary><strong>App screens</strong></summary>

<p align="center">
  <img src="docs/images/main.png" width="248" alt="Main screen: adding widgets, place, weather provider and update interval">
  <img src="docs/images/config.png" width="248" alt="Widget settings with a live preview, style, theme and text size">
  <img src="docs/images/details.png" width="248" alt="Weather details with a five-day forecast">
</p>

</details>

*The images are drawn by the app's own code in an Android test environment with sample weather. On your phone the letters follow its system font.*

## Features

- **The red digit rule.** The first digit of the hour is red; if it is 0, the next one is: **1**5:42, 0**9**:15. The temperature follows the same rule.
- **Time that needs no background process.** The launcher itself draws the clock, so hours, minutes, midnight, time zone and 12/24-hour changes work even when the app is stopped.
- **Fits its space.** Text sizes follow the original by default, or fill the whole widget. The longest weekday and date of your language are measured with your phone's font.
- **Weather from several services.** Open-Meteo and MET Norway work without a key; Google Weather and OpenWeather use your own key. If one service fails, a backup takes over.
- **The right town.** Search shows region, district and population, so places with the same name are easy to tell apart. Coordinates work too.
- **Your own taps.** Time, date, weather and the empty area can each open the clock, the calendar, the weather, any app, or nothing.
- **Updates from the app.** The app finds new releases on GitHub, shows what changed, then downloads and installs them.
- **Readable on any wallpaper.** A light shadow sits under the text and the weather icon; you can turn it off. Text can also turn dark or light by itself to suit the wallpaper.
- **Live previews.** Every style and theme is shown before you choose it.
- **Careful with the battery.** No permanent service, no exact alarms, no request while the data is fresh.

## Getting started

1. Download the APK from [Releases](../../releases/latest) and open it on a phone with Android 12 or later. Allow the browser or file manager to install it if Android asks.
2. Open **OneStyle Widgets**, choose your city or village, and add a widget. You can also long-press the home screen and pick it from the widget list.
3. Tap the empty area of a widget to change its style, theme, text size and taps.

On HyperOS, One UI and ColorOS, weather updates may need autostart and unrestricted battery use. The main screen has a hint and a button for your phone. The clock works without this. If something looks wrong, see [troubleshooting](docs/TROUBLESHOOTING.md) (in Ukrainian).

### Updates

A card at the top of the main screen shows a new version: tap **Update now**. To check yourself, use the card at the bottom. The app also checks once a day while it is open; you can turn this off under **Details**. Before installing, it verifies the checksum, version and signing key. The first time, Android asks you to allow installs from this app.

## Privacy

The app has no server, ads or analytics. Weather services receive the coordinates of the chosen place, search services receive the text you type, and GitHub is asked for the list of releases. Your API keys stay on the phone. Location is optional and is asked for only when you tap **Use my location**.

## Build and test

Kotlin, `RemoteViews` and `WorkManager`. Install JDK 21 and Android SDK Platform 37, then run from the repository root:

```bash
./gradlew :app:assembleRelease
```

```bash
./gradlew :app:testDebugUnitTest :app:lintRelease
```

The APK is written to `app/build/outputs/apk/release/app-release.apk`. Without your own key it gets a debug signature.

- [Build, signing and releases](docs/BUILD.md) (in Ukrainian)
- [How it works inside](docs/ARCHITECTURE.md) (in Ukrainian)
- [Launcher compatibility](docs/LAUNCHERS.md) (in Ukrainian)

<details>
<summary><strong>Releases and changelog</strong></summary>

Pushing a version tag starts the [release workflow](.github/workflows/release.yml). It runs the tests, builds and verifies the APK, writes the changelog from commit messages with [git-cliff](cliff.toml) and publishes a GitHub release. Suffixed tags such as `v1.6.0-rc.1` become prereleases.

```bash
git tag v1.5.0 && git push origin v1.5.0
```

Signing secrets: `SIGNING_KEY` (base64 keystore), `KEY_STORE_PASSWORD`, `ALIAS`, `KEY_PASSWORD`. Optional Telegram secrets: `TG_BOT_TOKEN`, `TG_CHAT_ID`, `TG_CHAT_THREAD_ID`.

</details>

## Contributing

Use [Conventional Commits](https://www.conventionalcommits.org/): `feat:`, `fix:` and `perf:` commits go into the changelog. For translations, start with the [English strings](app/src/main/res/values/strings.xml) and compare the [Ukrainian ones](app/src/main/res/values-uk/strings.xml).

## License and credits

Licensed under the [Apache License 2.0](LICENSE). See [NOTICE](NOTICE) for adapted parts.

This is an independent project. It is not affiliated with or endorsed by OnePlus and contains no OnePlus code, fonts or images. OnePlus and Never Settle are trademarks of their owner.

Weather data: [Open-Meteo](https://open-meteo.com/) (CC BY 4.0, free for non-commercial use), [MET Norway](https://api.met.no/) (CC BY 4.0), Google Weather and OpenWeather with your own key. Place search: © [OpenStreetMap](https://www.openstreetmap.org/copyright) contributors and [GeoNames](https://www.geonames.org/).
