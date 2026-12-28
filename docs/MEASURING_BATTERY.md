# Measuring battery use

No battery figure for Veha has been measured. Do not quote one until you have done this.

## Quick comparison

1. Charge to 100%, unplug, and reset the counters:

```bash
adb shell dumpsys batterystats --reset
```

2. Leave the phone alone with the screen off for at least 6 hours.
3. Save the report:

```bash
adb bugreport veha-battery.zip
```

Repeat for each case, on the same phone, in the same place:

| Case | Setup |
|---|---|
| Baseline | Veha force-stopped |
| Quiet | Power: Auto, no other Veha phone near |
| Neighbours | Power: Auto, two Veha phones near, one message every 30 minutes |
| High | Power: High, no other phone near |

Report the difference from the baseline in percent per hour, with the phone model.
Run each case at least three times; one night proves little.

## Finding the cause

Open the zip in [Battery Historian](https://github.com/google/battery-historian) or in
Android Studio's profiler. Look at `veha:search` under wake locks, Bluetooth scan time,
and how often the phone leaves deep sleep.

## What the app intends

This is the schedule in `core/DutyCycle.kt`, not a measurement:

| Situation, app closed | Searches for |
|---|---|
| Messages waiting and a phone seen in the last 10 minutes | 30 s every minute |
| One of those | 30 s every 2 minutes |
| Neither | 30 s every 6 minutes |

"Low" halves the frequency. Windows start on the same clock minute on every phone, so
quiet phones still find each other. Android's Doze mode may delay them; that is the
first thing to check on real phones. Decorative animation is limited to about 30 frames
a second and stops when the app is not visible.
