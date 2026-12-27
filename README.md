# Hush

A focus timer, app blocker, sleep tracker, and daily reading companion for Android.
Local-only: no account, no ads, no analytics, no internet permission. Everything
lives on the phone, and the whole state exports to one versioned JSON file.

Built by [Osama Heykal](https://github.com/1heykal) with AI pair-programming.
The product decisions, design direction, and every "no, not like that" are mine;
the code was written iteratively against real use on my own phone.

| Today | Focus | Tasks & picks | Insights |
|---|---|---|---|
| ![Today](docs/screenshots/01-today.png) | ![Focus](docs/screenshots/02-focus-early-break.png) | ![Tasks](docs/screenshots/03-tasks-picks.png) | ![Insights](docs/screenshots/05-insights-bars.png) |

## What it does

- **Focus sessions** with exact durations (type 33 min focus / 7 min break, not
  just presets), overtime, and hold-to-end friction so quitting early is a
  decision, not a reflex.
- **Early break**: break mid-block, elapsed minutes are banked as focused time,
  and when the break ends a fresh full block starts and re-locks.
- **App blocking** during sessions, with a block card over the blocked app.
  Apps can be added to the block list mid-session (applies within a second);
  removing them stays locked until the session ends.
- **Streaks with freezes**: 4 restores a month. A restored day bridges the
  streak but does not count and is never filled in — 4 real days + 1 frozen
  day = a 4-day streak, shown ice-blue with a snowflake.
- **One graph** for screen time, focused time, and sleep: grouped bars or
  lines, per-column value labels, week arrows, an hours axis.
- **Sleep tracking**: start before bed, "I'm awake" in the morning. If the
  phone is used unlocked for 90 seconds straight after a 10-minute grace
  period, Hush asks "You're up?" instead of silently logging a fake night.
  Sleep counts toward the wake-up day; 16-hour auto-stop.
- **Daily quote** on Today plus a 9am notification, from a bundled offline list.
- **Today's picks**: one podcast, one book, one watch/read item a day, with
  verified direct links to the specific episode/post/video. Content comes
  from a private local `suggestions.json` I update myself — share it into
  Hush, import it in Settings, or drop it in a watched folder and the app
  picks it up on open. No app update needed, nothing hosted anywhere.
- **Bookmarks**: save any pick to a read-later list that suggestions-file
  changes never touch.
- **Widgets**: focus quick-start with live countdown, streak, and today stats.
  Native RemoteViews, no polling.
- **Themes**: System / Light / Dark, plus **Wild** ("Poster") — a
  neo-brutalist design system with sharp corners, thick borders, hard offset
  shadows, and a marquee header. It changes the design, not just the colors.

## Design decisions worth reading

**No accessibility service.** Most blockers use one. My phone (Redmi Note 10
Pro, MIUI/HyperOS) hard-blocks sideloaded apps that declare an
AccessibilityService, so Hush detects blocked apps by polling usage events
every ~700ms during a session and covers them with a full-screen overlay.
Trade-off: a blocked app can flash for under a second before the card lands.
In exchange, Hush installs cleanly and asks for no scary permissions.

**The block card self-heals.** MIUI sometimes tears the overlay down
mid-session while the blocked app stays in front. The first version only
reacted to fresh "app opened" events, so the app stayed usable until I
toggled blocking off and on. Now every poll checks whether the card is
actually up for the foreground app and re-covers it within a second.

**Freeze, don't fill.** A streak restore that counts the missed day lies to
you. Hush's restored days bridge the streak, render differently everywhere
(graph, widget), and never add to the count.

**Content as a local file, not a backend.** Daily picks could have been a
server. Instead they're a JSON file on the phone that I curate and share into
the app. Zero hosting, zero accounts, and the app works fully offline —
it doesn't even hold the internet permission.

**Share-to-update.** Hush registers as a share target: share a new APK into
it and it hands the file to the system installer; share `suggestions.json`
and picks update. One entry ("Update Hush") routes by file, because chat
apps share files with generic MIME types.

## Architecture

- Kotlin + Jetpack Compose, single module, no database, no DI framework,
  no third-party libraries beyond AndroidX.
- `Core.kt` — pure session/streak/sleep logic, covered by plain-Kotlin tests
  in `tools/tests/CoreTest.kt`.
- `Engine.kt` — session state machine and foreground service.
- `Blocker.kt` — usage-events polling and the overlay block card.
- `Data.kt` — state + versioned JSON codec (`schema: 1`, with an `account`
  field reserved so accounts could be added without a migration).
- `Daily.kt` — quotes, picks, suggestions import, morning alarm.
- `Theme.kt` / `Kit.kt` — one palette object drives every screen; the Wild
  theme swaps shapes, borders, and typography through the same components.

## Build

Open in Android Studio, or:

```sh
./gradlew :app:assembleRelease
```

Every push to `main` also builds an APK in GitHub Actions (Actions tab →
Build APK → download the `hush-apk` artifact).

First run needs three switches: draw over other apps, usage access, and
notifications. On Redmi/HyperOS also enable Autostart, set battery saver to
"No restrictions", and allow pop-ups while running in the background.

## License

MIT. See [LICENSE](LICENSE).
