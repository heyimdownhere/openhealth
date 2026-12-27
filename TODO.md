# TODO

Anything added here has to fit the app: local only, Health Connect as the hub, easy, small and quick.

## Check on the phone

- [ ] Phone step counting: turn it on, walk, and confirm the steps show as "OpenHealth" on Today and
      an overlap with Samsung Health is counted once (put one of the two first in Health Connect's
      Steps priority list).
- [ ] The week and month numbers match the day pages and Samsung Health. No false "stopped sharing"
      warning for OpenPad or for a source that only writes now and then. Today still opens as fast as
      before (`hc.span` and `hc.stopped` in the log give the milliseconds).
- [ ] Samsung Health really writes heart rate, sleep and blood oxygen to Health Connect. It had
      written none by 2026-12-07. Look at Settings → What's in Health Connect after a night with the
      watch on; the log also lists the kinds Samsung Health shared, by name only.

Samsung Health's write permissions on this phone (2026-12-07): steps, distance, exercise, heart rate,
sleep, SpO2, total calories, weight, body fat, BMR, blood pressure, blood glucose, nutrition, VO2
max, height, speed and power. Resting heart rate, active calories and HRV aren't among them, so those
stay empty unless another app writes them.

## Own Wear OS app

This would replace Samsung Health for the watch. Background in [docs/wear-os.md](docs/wear-os.md).

- [ ] Decide how data gets from watch to phone: the Data Layer to a nearby phone only, or our own
      Bluetooth LE link.
- [ ] Decide between Health Services only and Samsung's Sensor SDK in developer mode.
- [ ] Decide which Samsung features to drop.
- [ ] Measure the battery cost of passive monitoring against Samsung's own.

## Not doing

Cloud sync, accounts, social features or challenges, "AI" insights, ads, third-party SDKs.
