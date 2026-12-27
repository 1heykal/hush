<p align="center">
  <img src="docs/screenshots/icon_512.png" width="96" alt="Hush icon">
</p>

<h1 align="center">Hush</h1>

<p align="center">
  Focus timer · app blocker · sleep tracker · daily reading companion<br>
  <b>Local-only. No account, no ads, no analytics, no internet permission.</b>
</p>

<p align="center">
  <a href="https://github.com/1heykal/hush/releases"><img src="https://img.shields.io/github/v/release/1heykal/hush?color=2F4A87" alt="Release"></a>
  <img src="https://img.shields.io/badge/Kotlin-Compose-4F8160" alt="Kotlin Compose">
  <img src="https://img.shields.io/badge/minSdk-26-C4553A" alt="minSdk 26">
  <img src="https://img.shields.io/badge/license-MIT-D9A21B" alt="MIT">
</p>

<p align="center">
  <img src="docs/screenshots/01-today.png" width="24%" alt="Today">
  <img src="docs/screenshots/02-focus-early-break.png" width="24%" alt="Focus">
  <img src="docs/screenshots/03-tasks-picks.png" width="24%" alt="Daily picks">
  <img src="docs/screenshots/10-wild-poster.png" width="24%" alt="Wild theme">
</p>

Built by [Osama Heykal](https://github.com/1heykal) with AI pair-programming.
The product decisions, design direction, and every "no, not like that" are
mine; the code was written iteratively against real use on my own phone.

## Why it exists

Most focus apps want an account, a subscription, and an accessibility
service. Hush wants none of that. It blocks the apps that pull you away,
tracks sleep honestly, and hands you one podcast, one book, and one thing
to read every day — all from data that never leaves the phone.

## Highlights

| | |
|---|---|
| **Exact sessions** | Type 33 min focus / 7 min break. Overtime, hold-to-end friction. |
| **Early break** | Break mid-block, bank the minutes, a fresh block re-locks after. |
| **Blocking that holds** | Add apps mid-session; removal stays locked. The card self-heals if the system tears it down. |
| **Honest streaks** | 4 freezes a month. A frozen day bridges the streak, never counts, never fills in. |
| **One graph** | Screen, focus, and sleep together — bars or lines, week by week. |
| **Sleep that asks** | Phone used unlocked at 3am? "You're up?" instead of a fake night. |
| **Daily picks** | Podcast / book / watch-read with direct links, from a private local file you curate. Bookmarks keep what matters. |
| **Two design axes** | Mode (System/Light/Dark) × Style (Classic/**Wild** Poster). |

<p align="center">
  <img src="docs/screenshots/05-insights-bars.png" width="24%" alt="Insights bars">
  <img src="docs/screenshots/06-insights-lines.png" width="24%" alt="Insights lines">
  <img src="docs/screenshots/07-block-card.png" width="24%" alt="Block card">
  <img src="docs/screenshots/08-widgets.png" width="24%" alt="Widgets">
</p>

## Decisions worth reading

<details>
<summary><b>No accessibility service</b></summary>

Most blockers use one. My phone (Redmi Note 10 Pro, MIUI/HyperOS)
hard-blocks sideloaded apps that declare an AccessibilityService, so Hush
detects blocked apps by polling usage events every ~700ms during a session
and covers them with a full-screen overlay. Trade-off: a blocked app can
flash for under a second before the card lands. In exchange, Hush installs
cleanly and asks for no scary permissions.

</details>

<details>
<summary><b>The block card self-heals</b></summary>

MIUI sometimes tears the overlay down mid-session while the blocked app
stays in front. The first version only reacted to fresh "app opened"
events, so the app stayed usable until I toggled blocking off and on.
Now every poll checks whether the card is actually up for the foreground
app and re-covers it within a second.

</details>

<details>
<summary><b>Freeze, don't fill</b></summary>

A streak restore that counts the missed day lies to you. Hush's restored
days bridge the streak, render ice-blue with a snowflake everywhere
(graph, widget), and never add to the count. 4 real days + 1 frozen = 4.

</details>

<details>
<summary><b>Content as a local file, not a backend</b></summary>

Daily picks could have been a server. Instead they're a
`suggestions.json` on the phone that I curate and share into the app —
or drop in a watched folder, and Hush picks it up on open. Zero hosting,
zero accounts, fully offline.

</details>

<details>
<summary><b>Share-to-update, by content</b></summary>

Hush registers one share target, "Update Hush". Chat apps share APKs with
generic MIME types and no filename, so Hush sniffs the file itself:
APK → system installer, JSON → picks import.

</details>

## Architecture

Kotlin + Jetpack Compose, single module, no database, no DI framework,
nothing beyond AndroidX.

- `Core.kt` — pure session/streak/sleep logic, plain-Kotlin tests in `tools/tests/`
- `Engine.kt` — session state machine + foreground service
- `Blocker.kt` — usage-events polling + overlay block card
- `Data.kt` — state + versioned JSON codec (`schema: 1`)
- `Daily.kt` — quotes, picks, suggestions import, morning alarm
- `Theme.kt` / `Kit.kt` — one palette drives every screen; Wild swaps
  shapes, borders, and typography through the same components

## Get it

Grab the APK from [Releases](https://github.com/1heykal/hush/releases), or build:

```sh
./gradlew :app:assembleRelease
```

First run needs three switches: draw over other apps, usage access,
notifications. On Redmi/HyperOS also enable Autostart, battery saver
"No restrictions", and pop-ups while running in the background.

## License

MIT — see [LICENSE](LICENSE).
