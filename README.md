# Avg Speed (Android Auto)

A small Android Auto app that shows your **average speed since a point you choose**. It is meant for point-to-point (toll-to-toll) average speed checks: tap **Start** as you pass the entry toll plaza, and the car screen shows your average speed for that stretch.

## What the car screen shows

- **Average** for the segment, with a coloured status: green (OK), amber (within 3 km/h of the limit), red (above the limit).
- **Now**: current GPS speed, and the **time buffer**. A buffer of +1:12 means you have driven this stretch 1 minute 12 seconds slower than the limit allows so far. A negative buffer means your average is above the limit.
- **Distance and time** since Start.
- Buttons: **Start / Reset** (starts a new segment) and **Limit** (cycles 60, 70, 80, 90, 100, 110 km/h).

The average is the GPS distance divided by the total time since Start, stops included, which is how a toll-to-toll check works.

## Install

Android Auto only lists an app like this if Android records Google Play as its installer. Tapping the APK on the phone records the phone's own installer, so Android Auto hides the app and it never appears in Customize launcher.

**Recommended, on the phone only: UnknownAuto**

1. Install [UnknownAuto](https://github.com/GitMag/UnknownAuto/releases) and allow it to install unknown apps.
2. Set up Shizuku once, as the [UnknownAuto wiki](https://github.com/GitMag/UnknownAuto/wiki) shows: turn on Developer options, pair Shizuku through Wireless debugging (Wi-Fi needed, no PC), and tap Start.
3. In UnknownAuto, tap **Load APK**, pick `AvgSpeedAA-debug.apk`, tap **Install**, and allow UnknownAuto in Shizuku. A green tick means Android Auto should accept it.

Shizuku is only needed when installing or updating, not while driving.

**Alternative, with a Windows PC:** extract `AvgSpeedAA-Installer.zip`, connect the phone by USB with USB debugging on, and run `Install-to-AndroidAuto.bat`. On some newer Android versions Android Auto still ignores apps installed this way. If so, use UnknownAuto.

**Then, either way:**

1. In Android Auto settings, tap **Version** 10 times, open Developer settings from the menu and turn on **Unknown sources**.
2. In Android Auto settings, open **Customize launcher** and tick **Avg Speed**.
3. Open Avg Speed on the phone once and allow location.

Install every update the same way. An update installed by tapping the APK makes Android Auto hide the app again.

## Journey log

Every journey is recorded, one GPS fix per second, from when tracking starts until it stops. Tracking starts when you open Avg Speed on the car screen, tap Start, or tap **Start journey log only** on the phone. It stops when you tap **Stop tracking** or 2 minutes after Android Auto disconnects.

When a journey ends, two files are saved in **Downloads/AvgSpeed** (named like `AvgSpeed_2026-12-19_081203`):

- **GPX**: the route as a track, split at every Start or Reset, with a waypoint at the start and end of each segment showing its average speed. Opens in Google Earth, Google My Maps and most map apps.
- **CSV**: one row per fix with local time, latitude, longitude, altitude, GPS speed, accuracy, bearing, segment number, and the segment distance, time and average at that moment. Opens in Excel.

The phone screen shows the last journey's distance and time, with a **Share last journey** button.

**Journey map** on the phone shows any journey, or the one being recorded, on an OpenStreetMap map. The route is coloured by speed against your limit (green under, amber near, red over), and a marker at each segment end shows its average. Map tiles need mobile data the first time an area is viewed. If the app is closed mid-journey, the log is kept and saved the next time the app starts.

## Using it

- Before driving off, open Avg Speed on the phone and tap **Start segment** once. Android then keeps counting while Waze or Google Maps is on the car screen.
- At each entry toll plaza, tap **Reset** on the car screen.
- Tracking stops on its own 2 minutes after Android Auto disconnects, or when you tap **Stop** on the phone or in the notification.

## Limits and accuracy

- GPS distance can read slightly shorter than the official stretch length, which would make the app's average read a little low. Treat amber as the warning and keep a margin below the limit.
- The app does not know where enforcement stretches start. You choose the point by tapping Start or Reset.
- `targetSdk` is 29 on purpose. The app is sideloaded, not on Google Play, and this lets the car screen's Start button launch the GPS service while the phone is locked.
- `HostValidator.ALLOW_ALL_HOSTS_VALIDATOR` is used because this is a personal app.

## Build

GitHub Actions builds the debug APK on every push to `main` and publishes it to the `latest-debug` release. Locally: Android Studio, AGP 8.11.1, Gradle 8.13, compileSdk 36, AndroidX Car App Library 1.7.0.
