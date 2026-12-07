# OpenHealth TODO

Judge every item against the principles in the README: local only, Health
Connect as the hub, easy/small/quick.

## 0. Lock down Samsung Health meanwhile (no code)
- [ ] Samsung Health → Settings: turn off Samsung Cloud sync, data sharing, research and personalized content
- [ ] Keep its Health Connect access (it writes phone + watch steps; it never reads other apps' steps)
- [ ] Health Connect → Steps → Data sources and priority: decide watch vs phone vs OpenPad order

## 1. Phone app MVP: daily activity (read-only from Health Connect)
Data comes only from Samsung Health (phone + watch) and OpenPad via Health
Connect. OpenHealth writes nothing, so it can't double count. Health Connect
removes overlaps between sources by its priority list.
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
- [ ] First GitHub release (0.1.0)
- [x] Month view (calendar, tap a day)
- [x] CSV export of daily steps; local-only troubleshooting log (no health values)
- [ ] Later, if Samsung Health is dropped: own phone step counting (`TYPE_STEP_COUNTER`, ACTIVITY_RECOGNITION, sample every 15 min, survive reboots) writing `StepsRecord`

## 2. Watch data (Galaxy Watch 7)
- [ ] **Via Health Connect first:** read what Samsung Health writes (steps, exercise, heart rate, sleep sessions, SpO2, weight/body fat if shared) and show it. Check which types Samsung actually writes on this phone
- [x] Heart rate (resting, range, hourly low–high), sleep (duration + stages), blood oxygen: shown when Health Connect has them (optional permission, "See your watch data" card)
- [ ] Confirm Samsung Health actually writes heart rate / sleep / SpO2 to Health Connect on this phone (none yet on 2026-12-07, though it has the write permissions)
- [ ] **Own Wear OS app (later, replaces Samsung Health for the watch):**
  - [ ] Research Health Services on Wear OS: passive steps, heart rate, floors, calories; exercise tracking
  - [ ] Data path watch → phone without any cloud: Wearable Data Layer (Bluetooth, Google Play services) vs a direct BLE channel; check that Data Layer doesn't need the internet
  - [ ] Battery impact of passive monitoring vs Samsung's own
  - [ ] Samsung Health Sensor SDK (raw PPG, skin temperature, BIA): needs Samsung partner approval; check terms and whether data can stay local
  - [ ] Decide what to drop: ECG and blood pressure are certified Samsung apps (not replaceable); sleep staging and energy score are Samsung algorithms

## 3. More Samsung Health features (pick by value)
- [ ] Weight and body composition (manual entry, or from the watch's BIA if the SDK allows)
- [ ] Water and food log (simple, manual)
- [ ] Stress / HRV trend (only from data the watch provides)
- [ ] Goals and gentle reminders (local notifications only)
- [x] Home-screen widget: today's steps

## Not doing
- Cloud sync, accounts, social/challenges, "AI" insights, ads, third-party SDKs
