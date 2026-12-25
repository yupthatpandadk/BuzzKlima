# Buzz Klima (Android)

Keeps the climate running all night in a VW ID. Buzz by restarting it in the
Volkswagen app every 28 minutes, while you sleep. Native Kotlin + Jetpack Compose,
Android 11+. English and Danish (follows the phone's language).

## Two versions

| | Full (`BuzzKlima.apk`) | Lite (`BuzzKlima-Lite.apk`) |
|---|---|---|
| Keeps the climate running | Yes | No |
| Battery | Read from the VW app | From Volkswagen's data portal after signing in (read-only, only while the app is open), or typed in |
| Forecast, charger search, level tool, sun and moon, spots, packing list | Yes | Yes |
| Map of chargers, campsites, motorhome parking, water, toilets and dump stations | Yes | Yes |
| Departure checklist, packing list sharing, trip log, backup to a file | Yes | Yes |
| Widgets: battery, tonight, night weather, packing list, latest spot | Yes | Yes |
| Widget with a start button, quick-settings tile | Yes | No |
| Test night, morning summary, evening warning | Yes | No |
| Accessibility access | Needed | Not in the app at all |
| Install by opening the file on the phone | Blocked by Google Play Protect | Yes |

Google Play Protect blocks every app that is opened from a browser or file manager and declares an
accessibility service ([Google's guidance](https://developers.google.com/android/play-protect/warning-dev-guidance)).
Full needs that service to press Start in the VW app, so install it from a computer: turn on USB debugging,
connect the phone and run `adb install BuzzKlima.apk`. Later versions: `adb install -r BuzzKlima.apk`.
Lite is a separate app (`dk.buzzklima.app.lite`), so both can be installed.

## Build it

1. Install **Android Studio** (Ladybug or newer).
2. *File → Open* → choose this `BuzzKlima` folder. Let Gradle sync (it downloads the
   Android SDK pieces and libraries the first time).
3. Plug in your phone (USB debugging on) → press ▶ Run.
4. For a release APK: *Build → Generate Signed App Bundle / APK → APK*.
   Keep the keystore safe — every update must be signed with the same key.

## How it works

| Part | File |
|---|---|
| Presses Start/Stop in the VW app | `automation/VwAccessibilityService.kt`, `automation/VwAutomator.kt` |
| Runs all night, restarts, battery guard, alarms | `camper/CamperService.kt` |
| Exact timers (fire in deep sleep) | `camper/Schedule.kt` |
| Loud alarm on the alarm stream | `camper/WakeAlarm.kt` |
| Settings / session / statistics + forecast model | `data/` |
| Car status (battery, range, town) from the VW app | `data/CarStatus.kt` |
| Weather forecast (Open-Meteo) | `data/Weather.kt` |
| Charger check, nights left, sun and moon, levelling (tested in `src/test`) | `data/Camp.kt` |
| Packing list and camp spots (rating, note, photo) | `data/Lists.kt` |
| One-hour test: one start and two restarts | `data/TestNight.kt`, `camper/CamperService.kt` |
| 18:00 warning when the night looks too cold (off by default) | `camper/Evening.kt` |
| Charger search (OpenStreetMap, only when tapped) | `data/Chargers.kt` |
| Charger map, no map library | `ui/ChargerMap.kt`, `data/Tiles.kt` |
| Screens | `ui/` (Home, Spot, Pack, Settings, Statistics, Night screen, Alarm) |

Each restart: open VW app → find climate → press **Stop** → wait until the VW app
shows it stopped → set the temperature with +/− → press **Start** → wait until the VW
app shows it running. Nothing counts as done until the VW app's own screen confirms it.

## Updates

Every push builds a signed APK and publishes it to the **public** repo
`yupthatpandadk/BuzzKlima-releases` (tag `build-<versionCode>`, notes = the commit message).
The app checks that repo's latest release and offers the download. This needs the secret
`RELEASES_TOKEN`: a fine-grained token with *Contents: read and write* on BuzzKlima-releases only.

## Safety

- **Location** is only asked for when a camp spot is saved (stays on the phone) or chargers are searched for
  (rounded to about 100 m and sent to the public Overpass service). That service is for small apps, roughly 100
  searches a day for all users together, so replace it before the app gets many users.
  The map pictures come from OpenStreetMap's own server under its [tile usage policy](https://operations.osmfoundation.org/policies/tiles/)
  and are kept on the phone for a week. Same limit: for many users, change `SERVER` in `data/Tiles.kt`.
- **Almost no internet.** Apart from the update check and the charger search, the only network use is the weather forecast from Open-Meteo.com (free for
  non-commercial use, CC BY 4.0 – credited in the app). Only the car's town name is sent. Can be turned off
  under Settings → Weather. No VW login, no own server, no tracking.
- The accessibility service is narrowed to the VW app, only acts while a restart it
  started itself is running (max 4 min), and refuses clicks outside the VW app.
- **Never-press list**: buttons containing words like *charging / opladning / lock / lås /
  departure / afgang* are never pressed, even if they say "Stop".
- **Verified restarts** with timeouts and retries (3 × 1 min, then every 5 min).
- **Watchdog wake alarm**: a separate exact alarm rings if the climate hasn't been confirmed
  running for 30 min + your delay (default 15 min). Rings on the alarm stream, so it
  works on silent, and shows full screen over the lock screen.
- **Battery guard**: stops *before* going below your limit (it predicts the next 28 min),
  never lower than 20 % (VW's own cut-off).
- **Animal mode**: alarm after 2 failed restarts in a row, alarm if the battery guard
  stops, screen never dims, wake alarm can't be turned off, and the user must accept a
  "this is not a guarantee" notice.
- Survives a killed app or a phone restart (state saved after every step; warns on reboot).
- Hard limits on all settings (16–29.5 °C, interval 20–29 min, etc.).
- Night screen moves slightly every minute to protect OLED screens from burn-in.

## Before release: test on real phones

I could not run this against the real VW app, so the button detection is based on
button texts. On first use:

1. Open the VW app once yourself and go to the climate screen.
2. In Buzz Klima: *Settings → Setup → Test connection* (it presses nothing).
3. If it can't find the buttons, check *Settings → Advanced → Log*, and add the exact
   texts from the VW app under *Button texts*. The defaults cover Danish, English and German.

Test especially on Samsung, OnePlus and Xiaomi (aggressive battery savers) and with
the phone on silent.

## Google Play note

Google Play is strict about accessibility services used for automation and may reject it.
Distributing the APK from your own website (as you do now) avoids that.
