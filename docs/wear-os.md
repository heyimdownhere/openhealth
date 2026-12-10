# Own Wear OS app: research notes

Background for TODO phase 2, "Own Wear OS app". The goal is to get Galaxy Watch 7 data
without Samsung Health, and without anything leaving the phone and watch. Researched
2026-12-10 from Google's and Samsung's developer docs (sources at the end). Nothing here has
been tried on the watch yet.

## 1. Health Services (Wear OS 3+)

Health Services sits between apps and the watch's sensors. It runs the platform's own
algorithms and power-tuned sensor settings, and gives apps finished numbers such as heart
rate, distance, calories, elevation, floors, speed and pace. Library:
`androidx.health:health-services-client` (no Google Play services, no network).

| Client | For | Fits OpenHealth? |
|---|---|---|
| `PassiveMonitoringClient` + `PassiveListenerService` | All-day background data, delivered in **batches** while the app isn't running (steps daily, heart rate, floors, calories, distance; whatever `capabilities.supportedDataTypesPassiveMonitoring` lists on the watch). Also passive goals (e.g. "10,000 steps today") and user state (asleep / awake, needs ACTIVITY_RECOGNITION) | **Yes: the core of a Samsung Health replacement** |
| `ExerciseClient` | One workout at a time owned by our app: live metrics, goals, auto-pause, GPS | Yes, later (walks, runs) |
| `MeasureClient` | Fast updates only while our screen is open (spot heart rate); raises sampling and battery use | Small extra |

Things to know:
- Passive registrations **don't survive a reboot**: re-register from `BOOT_COMPLETED`. Google
  suggests WorkManager because Health Services can take 10+ s to answer at boot; a plain
  coroutine in a `goAsync()` receiver (as the phone app's reminder does) may be enough, to test.
- Batches can hold several points and types: use each point's own timestamp (boot time +
  elapsed), not the arrival time.
- Permissions: BODY_SENSORS (heart rate; apps targeting Android 16 / Wear OS 6
  use the new `android.permission.health.READ_HEART_RATE`-style permissions instead, to check), background body sensors for passive heart
  rate, ACTIVITY_RECOGNITION for steps and sleep state.
- **Not in Health Services** (in the data types listed today): sleep stages, SpO2 trends, HRV, skin temperature, ECG, body
  composition. Sleep stages need our own algorithm (from heart rate + motion) or Samsung's SDK
  (below).

## 2. Getting data from the watch to the phone

### Wearable Data Layer (Google Play services)
- Uses the paired Bluetooth link when there is one. **When Bluetooth is unavailable it
  routes through Google's servers** (end-to-end encrypted). Google's own words: "Assume that
  data transmitted using Data Layer may at some point use Google-owned servers."
- Needs Google Play services on both sides, and the same package name and signing key on
  watch and phone (only our two apps can read it).
- Google says it is the only supported channel and not to open your own sockets.

So Data Layer **doesn't meet "nothing leaves the phone"** as is: data is encrypted on the
way, but it can pass Google's servers, and that isn't under our control.

### Options
1. **Data Layer, only to a directly connected phone.** Send only when `NodeClient` reports
   the phone as `isNearby` (directly connected), and keep data queued on the watch otherwise.
   Easiest to build. Needs checking: whether "nearby" really guarantees no cloud hop.
2. **Our own Bluetooth LE link** (watch app as GATT server, phone app connects). No Google
   Play services, provably local, and OpenPad already has BLE code to borrow. More work:
   pairing, reconnects, batching, and Android's background limits on both ends. Against
   Google's advice, but nothing forbids it.
3. **Watch writes to Health Connect itself.** Not available on Wear OS today as far as the
   docs show; Google's samples send data to the phone app, which writes to Health Connect.

Whichever route, the phone app writes what arrives into Health Connect (steps, heart rate,
sleep, exercise, HRV), so the rest of OpenHealth and OpenPad just work. This needs a decision
from you (see the end).

## 3. Battery

Not measured yet: needs the watch. Health Services' passive mode is the battery-friendly
path (sensor settings tuned by the platform, batched delivery); MeasureClient and long
exercise sessions cost the most. Plan: run a passive-only test build for a few days with
Samsung Health's continuous heart rate set the same way, and compare the battery graph.

## 4. Samsung Health Sensor SDK

- Gives what Health Services doesn't: raw PPG (green, infrared, red), heart rate with
  beat-to-beat intervals (for HRV), skin temperature, accelerometer (continuous trackers);
  BIA body composition and ECG on demand. Galaxy Watch4 and later, on the watch only, not on
  emulators. Samsung says its data is "for fitness and wellness" only, not diagnosis.
- **Development works without approval** in the SDK's developer mode ("intended only for
  testing or debugging"). **Distributing** an app needs the Samsung Partner Program (package
  name + SHA-256 of the signing key); no criteria, fees or terms are published.
- The SDK "does not share data with Samsung Health". The docs say nothing about network use
  or a Samsung account: to confirm by reading the SDK licence and by testing with the watch
  offline. Our app would hold no INTERNET permission either way.
- For a private app on your own watch, developer mode may be enough; for a release to
  others, partner approval is needed.

## 5. What can't be replaced (decision for you)

| Feature | Why | Proposal |
|---|---|---|
| ECG, blood pressure | Samsung Health Monitor: certified medical apps | Keep Samsung's app for these, or drop them |
| Sleep stages | Samsung's algorithm | Own simple stages from heart rate + motion, or stages via the Sensor SDK |
| Energy score | Samsung's algorithm | Drop; OpenHealth's HRV trend covers some of it |
| Body composition (BIA) | Sensor SDK, on demand | Possible with the SDK; otherwise keep entering weight by hand |
| Steps, heart rate, calories, floors, workouts | Health Services | Replace |

## Open decisions (yours)
- Data path: option 1 (Data Layer, nearby only) or 2 (own BLE link)?
- Use the Samsung Health Sensor SDK in developer mode, or stick to Health Services only?
- Which of the features in section 5 to drop.

## Sources
- [Health Services on Wear OS](https://developer.android.com/health-and-fitness/guides/health-services)
- [Passive data updates](https://developer.android.com/health-and-fitness/guides/health-services/monitor-background)
- [Data Layer API overview](https://developer.android.com/training/wearables/data/overview)
- [Data Layer messages](https://developer.android.com/training/wearables/data/messages)
- [Samsung Health Sensor SDK](https://developer.samsung.com/health/sensor/overview.html), [FAQ](https://developer.samsung.com/health/sensor/faq.html), [data specifications](https://developer.samsung.com/health/sensor/guide/data-specifications.html)
