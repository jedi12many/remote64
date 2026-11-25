# Remote64

An Android remote control for the **C64 Ultimate** (and Ultimate 64 / 1541 Ultimate II+), using the
REST API built into the Ultimate firmware (3.11+).

## What it does (v0.1)

- Connect by IP address, with optional network password (`X-Password` header)
- Shows product, firmware version and hostname from `GET /v1/info`
- Buttons for **Reset**, **Reboot**, **Pause**, **Resume**, **Menu** (toggles the Ultimate menu) and **Power off**
- Reboot and Power off ask for confirmation first

## Setup on the C64U

1. Open the Ultimate menu and go to network settings.
2. Turn on web remote control (the REST API).
3. Note the IP address shown there; enter it in the app.

Your phone must be on the same network as the C64U.

## Getting the APK

Every push builds a debug APK on GitHub Actions. Open the **Actions** tab, pick the latest
"Build APK" run, and download the `remote64-debug-apk` artifact (it's a zip containing
`app-debug.apk`). Copy it to the phone and open it; Android will ask you to allow installs
from that source.

## Building locally

Requires JDK 17 and the Android SDK (platform 35):

```
./gradlew assembleDebug
```
