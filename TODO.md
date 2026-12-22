# OpenHealth TODO

Judge every item against the principles in the README: local only, Health
Connect as the hub, easy/small/quick.

## 0. Lock down Samsung Health meanwhile (no code): done 2026-12-07
- [x] Samsung Health → Settings: turn off Samsung Cloud sync, data sharing, research and personalized content
- [x] Keep its Health Connect access (it writes phone + watch steps; it never reads other apps' steps)
- [x] Health Connect → Steps → Data sources and priority: decide watch vs phone vs OpenPad order

## 1. Phone app MVP: daily activity (read-only from Health Connect)
Data comes only from Samsung Health (phone + watch) and OpenPad via Health
Connect. OpenHealth writes no activity (unless own phone step counting, below,
is turned on), so it can't double count. Health Connect removes overlaps between
sources by its priority list.
- [x] New Android app (Kotlin + Compose, minSdk 33, no INTERNET permission; debug build `app.openhealth.debug`)
- [x] Today screen: de-duplicated steps vs goal, per-source breakdown with "counted once" overlap, distance, calories, workout time
- [x] Last 7 days bar chart
- [x] Workouts list with source app; tap for details (distance, steps, pace, calories)
- [x] Settings: goal stepper (500 steps), miles / km, theme
- [x] Swipe between days (back a year), tap a week bar to jump, "Back to today"
- [x] Pull to refresh, "Updated x min ago"
- [x] Goal line on the chart, goal streak + weekly average, one buzz when the goal is reached
- [x] Active calories with total underneath
- [x] "Samsung Health hasn't shared steps today" card with Open Samsung Health
- [x] Home-screen steps widget (reads in the background where allowed, else last count)
- [x] Own release + debug keys, encrypted backup in tower-configs
- [x] First GitHub release (0.1.0)
- [x] Month view (calendar, tap a day)
- [x] CSV export of daily steps; local-only troubleshooting log (no health values)
- [x] 0.2.0: warn when a source's steps were left out by Health Connect's priority list (e.g. phone lying still during an OpenPad walk), with a button to Health Connect
- [x] Own phone step counting, for when Samsung Health is dropped (2026-12-13): Settings → Phone step counting, **off by default**. Reads the phone's step counter about every 15 minutes (inexact alarm, plus whenever the app is open), saves new steps as `StepsRecord` (split at midnight), set again after a restart. A restart resets the counter: steps since the restart still count, at most ~15 min before it are lost. A failed save is retried, not lost. Settings explains that Health Connect keeps an overlapping walk once, by its Steps priority list. Asks for Physical activity and Health Connect steps permission only when turned on
  - [ ] Phone check: turn it on, walk, confirm steps show as "OpenHealth" on Today and Samsung Health's stay counted once (put Samsung Health or OpenHealth first in Health Connect → Steps priority)

## 2. Watch data (Galaxy Watch 7)
- [ ] **Via Health Connect first:** read what Samsung Health writes (steps, exercise, heart rate, sleep sessions, SpO2, weight/body fat if shared) and show it. Check which types Samsung actually writes on this phone
- [x] Heart rate (resting, range, hourly low–high), sleep (duration + stages), blood oxygen: shown when Health Connect has them (optional permission, "See your watch data" card)
- [x] Settings → **What's in Health Connect**: per data type, the newest record in 30 days, which app wrote it, or "Nothing yet" (with a pointer to Samsung Health's Health Connect settings)
- Samsung Health's Health Connect write permissions on this phone (2026-12-07): steps, distance, exercise, heart rate, sleep, SpO2, total calories, weight, body fat, BMR, blood pressure, blood glucose, nutrition, VO2 max, height, speed, power. **Not** resting heart rate or active calories, so those stay empty unless another app writes them
- [ ] Confirm Samsung Health actually writes heart rate / sleep / SpO2 to Health Connect on this phone (none yet on 2026-12-07, though it has the write permissions)
  - [x] What's in Health Connect now also says whether Samsung Health saved each kind in the last 30 days when another app saved the newest record (e.g. OpenPad's steps), and the troubleshooting log lists the kinds Samsung Health shared (names only). Open it after a night with the watch on to check
- [ ] **Own Wear OS app (later, replaces Samsung Health for the watch):** research notes in [docs/wear-os.md](docs/wear-os.md)
  - [x] Research Health Services on Wear OS: passive steps, heart rate, floors, calories; exercise tracking (passive client fits; no sleep stages or HRV there)
  - [x] Data path watch → phone without any cloud: Wearable Data Layer (Bluetooth, Google Play services) vs a direct BLE channel; check that Data Layer doesn't need the internet. Found: Data Layer falls back to Google's servers (encrypted) when Bluetooth is down, so it's either "nearby phone only" or our own BLE link
  - [ ] Decide the data path (Data Layer to a nearby phone only, or own BLE link)
  - [ ] Battery impact of passive monitoring vs Samsung's own
  - [x] Samsung Health Sensor SDK (raw PPG, skin temperature, BIA): needs Samsung partner approval; check terms and whether data can stay local. Found: developer mode works without approval, distributing needs the Partner Program (terms unpublished); doesn't share with Samsung Health; network use not documented, confirm offline on the watch
  - [ ] Decide what to drop: ECG and blood pressure are certified Samsung apps (not replaceable); sleep staging and energy score are Samsung algorithms

## 3. More Samsung Health features (pick by value)
- [x] Weight and body fat, read from Health Connect (Samsung Health shares the watch's BIA readings there): latest, 30-day change, 90-day line on Today; units setting is now mi · lb / km · kg
- [x] 0.3.0: height and weight entry (Settings → You, or the Today card), saved to Health Connect as entered by hand so OpenPad and Samsung Health can use them; BMI on the weight card
- [x] OpenPad: use the weight from Health Connect for walk calories (the treadmill's own kcal assumes a default weight). Done in OpenPad 0.4.0 (2026-12-08): calories from HC weight, written back as active calories
- [x] Water and food log (simple, manual): Today → Water & food card: a glass per tap ("−" takes back the last), food with optional calories and meal; saved to Health Connect as entered by hand (other apps' entries shown too, only OpenHealth's own can be deleted)
- [x] Stress / HRV trend (only from data the watch provides): Today → Heart rate variability card (latest day vs your 30-day usual, daily line), shown only when an app shares HRV. Samsung Health doesn't list HRV among its Health Connect writes, so this stays empty until a watch app (our own, later) writes it
- [x] Goals and gentle reminders (local notifications only): Settings → Evening reminder, off by default; one notification at the chosen time only when the step goal isn't reached (with "about N minutes of walking"), set again after a restart
- [x] Home-screen widget: today's steps
- [x] Weekly summary on Today (2026-12-22): steps a day, walks, sleep a night and average weight; This week / Last week. Only finished days count, a week in progress is compared with the same weekdays of the week before, and missing days are left out instead of counted as zero. A walk recorded by two apps counts once
- [x] Two sections (2026-12-22): **Workouts** (steps, sources, workouts) by Day, Week or Month, going back a year by arrows or swipe, each week and month compared with the one before; **Health** (water, food, weight, sleep, heart) day by day, with sleep and weight against the week before
- [x] Distance next to the steps on Day, Week and Month (2026-12-22): worked out from the steps and your height ("≈"), because phone steps come without a distance; the Distance tile is what apps recorded
- [x] Week and month steps match the day page (2026-12-22): they were added up by each record's own local time, so records saved with another time zone landed on another day
- [x] Warning when an app stops sharing (2026-12-22): steps, heart rate, sleep, blood oxygen, workouts and weight, judged by that app's own rhythm over 60 days (daily data after two empty days, workouts and weight after at least two weeks). Dismiss per stop; also marked in What's in Health Connect. In the app only, no notifications, no new permissions
  - [ ] Phone check: the weekly numbers look right against the day pages and Samsung Health; no false warning for OpenPad or a source that only writes now and then; Today still opens as fast (log: `hc.span`, `hc.stopped` ms)

## Not doing
- Cloud sync, accounts, social/challenges, "AI" insights, ads, third-party SDKs
