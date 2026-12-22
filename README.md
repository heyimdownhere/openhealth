# OpenHealth

A private, local-only health app for Android: the useful parts of Samsung
Health without the cloud sync, accounts, ads, "AI coaching" or data sharing.
Sister project to [OpenPad](https://github.com/heyimdownhere/openpad) (the
WalkingPad controller), and shares its rules.

**Status:** phase 1 done, waiting on a phone check of the new step counting: a day view from Health Connect (steps from every source counted once, sources, distance, calories, workouts), two sections (Workouts by day, week or month; Health with everything else), watch data when Health Connect has it (heart rate, sleep, blood oxygen, HRV), weight and body fat, weeks and months compared with the one before, a warning when an app that shared data regularly stops, a steps widget, an optional evening reminder when the step goal isn't reached (a local notification), height and weight entry, a water and food log, CSV export, and opt-in phone step counting (off by default). OpenHealth saves to Health Connect only what you type in, plus your phone's steps if you turn that on. Design rules: the private `design` repo. See [TODO.md](TODO.md).

Build and install: `android/install.sh debug` (separate "OpenHealth Debug" app), `android/install.sh test` for unit tests.

## Principles
1. **Nothing leaves the phone.** No internet permission, no accounts, no
   analytics, no cloud backup, no AI services. Export is a file you choose to save.
2. **Health Connect is the hub.** Android's on-device health store (built in
   since Android 14). OpenHealth reads there (and writes only what you type in: height, weight, water and food, plus your phone's steps if you turn on step counting), so OpenPad, the watch
   and other apps all meet in one local place.
3. **Easy, small, quick.** One clear daily screen. No frameworks beyond what
   Android needs (Kotlin + Compose, like OpenPad).

## How data gets in

| Source | Path | When |
|---|---|---|
| Phone steps | Samsung Health → Health Connect; or OpenHealth's own phone step counting (Settings, off by default) once Samsung Health is dropped | phase 1 |
| Treadmill walks | OpenPad → Health Connect | already works (OpenPad 0.3.0) |
| Galaxy Watch 7 | Samsung Health (locked down, local only) → Health Connect | phase 2 |
| Galaxy Watch 7, without Samsung Health | own Wear OS app (Health Services) | later: [research notes](docs/wear-os.md) |

## Honest limits
- **Watch data needs a bridge.** Today only Samsung Health syncs the Galaxy
  Watch's data to the phone. Dropping it entirely needs our own watch app.
- **Some Samsung features can't be copied.** ECG and blood pressure are
  regulated medical apps tied to Samsung's certification. Sleep stages, energy
  score and body composition use Samsung's own algorithms or sensor SDKs that
  need Samsung's approval. The TODO tracks what's realistic.
