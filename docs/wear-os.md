# Own Wear OS app: research notes

How OpenHealth could get Galaxy Watch 7 data without Samsung Health, and without anything leaving the
phone and watch. This comes from Google's and Samsung's developer docs as of 2026-12-10 (sources at
the end). None of it has been tried on the watch.

## Health Services

Health Services (Wear OS 3 and later) sits between apps and the watch's sensors. It runs the
platform's own algorithms and gives apps finished numbers such as heart rate, distance, calories,
elevation, floors, speed and pace. The library is `androidx.health:health-services-client`; it needs
no Google Play services and no network. It has three clients:

- `PassiveMonitoringClient` with `PassiveListenerService` collects all-day data (daily steps, heart
  rate, floors, calories, distance) and delivers it in batches while the app isn't running. It also
  does passive goals and user state (asleep or awake). This would be the core of a Samsung Health
  replacement. `capabilities.supportedDataTypesPassiveMonitoring` says what the watch supports.
- `ExerciseClient` runs one workout at a time, with live metrics, goals, auto-pause and GPS. Useful
  later for walks and runs.
- `MeasureClient` gives fast updates only while our screen is open, such as a spot heart rate. It
  raises sampling and battery use.

Things to know:

- Passive registrations don't survive a reboot, so register again from `BOOT_COMPLETED`. Google
  suggests WorkManager because Health Services can take more than 10 seconds to answer at boot. A
  coroutine in a `goAsync()` receiver, as the phone app uses, may be enough; that needs a test.
- A batch can hold several points and types. Use each point's own timestamp (boot time plus
  elapsed), not the arrival time.
- Permissions: `ACTIVITY_RECOGNITION` for steps and sleep state, `BODY_SENSORS` for heart rate, and
  background body sensors for passive heart rate. Apps targeting Android 16 / Wear OS 6 use new ones
  like `android.permission.health.READ_HEART_RATE` instead (to check).
- Its data types don't include sleep stages, SpO2 trends, HRV, skin temperature, ECG or body
  composition. Sleep stages would need our own algorithm (from heart rate and motion) or Samsung's SDK.

## Getting data from the watch to the phone

The Wearable Data Layer (Google Play services) uses the paired Bluetooth link when there is one. When
Bluetooth is unavailable it goes through Google's servers, end-to-end encrypted. Google's own words:
"Assume that data transmitted using Data Layer may at some point use Google-owned servers." So as it
comes, it doesn't meet "nothing leaves the phone". It needs Google Play services on both sides and
the same package name and signing key on watch and phone, so only our two apps can read the data.
Google says it is the only supported channel and not to open your own sockets.

That leaves these options:

1. **Data Layer, only to a directly connected phone.** Send only when `NodeClient` reports the phone
   as `isNearby`, and queue on the watch otherwise. Easiest to build. We'd have to check that
   "nearby" really rules out a hop through the cloud.
2. **Our own Bluetooth LE link**, with the watch app as GATT server and the phone app connecting. No
   Google Play services, provably local, and OpenPad has BLE code to borrow. It's more work: pairing,
   reconnects, batching, and Android's background limits on both ends. It goes against Google's
   advice, but nothing forbids it.
3. **The watch writes to Health Connect itself.** As far as the docs show, that isn't available on
   Wear OS today. Google's samples send data to the phone app, which writes it to Health Connect.

With option 1 or 2 the phone app would write what arrives (steps, heart rate, sleep, exercise, HRV)
into Health Connect, and the rest of OpenHealth and OpenPad would just work.

## Battery

Not measured; that needs the watch. Passive mode should be the cheap path, because the platform tunes
the sensors and delivers in batches. `MeasureClient` and long exercise sessions cost the most. The
plan is to run a passive-only test build for a few days, with Samsung Health's continuous heart rate
set the same way, and compare the battery graphs.

## Samsung Health Sensor SDK

This gives what Health Services doesn't: raw PPG (green, infrared, red), heart rate with beat-to-beat
intervals (for HRV), skin temperature and accelerometer all the time, and BIA body composition and
ECG on demand. It needs a Galaxy Watch4 or later and doesn't run on emulators. Samsung says the data
is "for fitness and wellness" only, not diagnosis.

Developing works without approval in the SDK's developer mode ("intended only for testing or
debugging"), which may be enough for a private app on your own watch. Distributing an app needs the
Samsung Partner Program (package name and SHA-256 of the signing key). Samsung publishes no criteria,
fees or terms for it.

The SDK "does not share data with Samsung Health". The docs say nothing about network use or a
Samsung account, so read the licence and test with the watch offline. Our app would have no INTERNET
permission either way.

## What can't be replaced

| Feature | Why | Proposal |
|---|---|---|
| ECG, blood pressure | Certified medical apps (Samsung Health Monitor) | Keep Samsung's app for these, or drop them |
| Sleep stages | Samsung's algorithm | Simple stages of our own from heart rate and motion, or via the Sensor SDK |
| Energy score | Samsung's algorithm | Drop; the HRV trend covers some of it |
| Body composition (BIA) | Sensor SDK only, on demand | Use the SDK, or keep entering weight by hand |

Health Services can replace steps, heart rate, calories, floors and workouts.

The decisions still open are in [TODO.md](../TODO.md).

## Sources

- [Health Services on Wear OS](https://developer.android.com/health-and-fitness/guides/health-services)
- [Passive data updates](https://developer.android.com/health-and-fitness/guides/health-services/monitor-background)
- [Data Layer API overview](https://developer.android.com/training/wearables/data/overview)
- [Data Layer messages](https://developer.android.com/training/wearables/data/messages)
- [Samsung Health Sensor SDK](https://developer.samsung.com/health/sensor/overview.html), [FAQ](https://developer.samsung.com/health/sensor/faq.html), [data specifications](https://developer.samsung.com/health/sensor/guide/data-specifications.html)
