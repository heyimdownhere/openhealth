# OpenHealth

A private health app for Android. It shows the useful parts of Samsung Health without the cloud
sync, accounts, ads, "AI coaching" or data sharing. The app has no internet permission and no cloud
backup. The only file it exports is one you choose to save.

It's the sister project of [OpenPad](https://github.com/heyimdownhere/openpad), the WalkingPad
controller, and follows the same rules.

## What it does

The app has two sections. **Workouts** shows your steps against your goal, which apps the steps came
from, distance, calories and workouts, by day, week or month. You can swipe back about a year, and
each week or month is compared with the one before. **Health** shows one day at a time: a water and
food log, weight and BMI, sleep, heart rate, blood oxygen and heart rate variability, as far as your
apps share them. You can hide the cards you don't use.

There is also a home-screen steps widget, an optional evening reminder on days you haven't reached
your goal, a warning when an app that used to share data goes quiet, and a CSV export of your daily
steps. The troubleshooting log never contains health values and stays on the phone unless you copy it.

## Where the data comes from

Everything goes through Health Connect, Android's own on-device health store (built in since
Android 14, a separate app on Android 13):

- Samsung Health writes your phone's and Galaxy Watch's data there.
- OpenPad writes your treadmill walks.
- OpenHealth reads it all. It writes only the height, weight, water and food you type in.

If you stop using Samsung Health, OpenHealth can count the phone's steps itself. That's off by
default (Settings → Phone step counting).

When two apps count the same minutes, Health Connect keeps the one higher in its priority list, even
if that one counted fewer steps. OpenHealth tells you when that costs you steps, and how to change
the order.

## What it can't do

The watch needs a bridge: today only Samsung Health gets a Galaxy Watch's data onto the phone.
Dropping it completely would take our own watch app. The research for that is in
[docs/wear-os.md](docs/wear-os.md).

Some Samsung features can't be copied. ECG and blood pressure are regulated medical apps tied to
Samsung's certification. Sleep stages, energy score and body composition use Samsung's own
algorithms, or sensor SDKs that need Samsung's approval. OpenHealth can only show what Samsung
Health shares of these.

## Build and install

You need a JDK, the Android SDK and a phone on Android 13 or later, connected over adb. The script
looks in `~/tools/jdk` and `~/Android/Sdk` unless `JAVA_HOME` and `ANDROID_HOME` say otherwise.

```sh
android/install.sh          # release build
android/install.sh debug    # separate "OpenHealth Debug" app, installs next to the real one
android/install.sh test     # unit tests only, no phone or keys needed
```

Builds that make an APK need signing keys in `android/keystore.properties` (never committed):
`storeFile`, `storePassword`, `keyAlias` and `keyPassword` for release, and the same four with a
`debug.` prefix for debug.

The app is Kotlin and Compose with no third-party SDKs. Open items are in [TODO.md](TODO.md).

## Licence

GPL-3.0. See [LICENSE](LICENSE).
