# Remote64

An Android remote control for the **C64 Ultimate** (and Ultimate 64 / 1541 Ultimate II+), using the
REST API built into the Ultimate firmware (3.11+).

## What it does

- Connect by IP address, with optional network password (`X-Password` header)
- Shows product, firmware version and hostname from `GET /v1/info`
- Buttons for **Reset**, **Reboot**, **Pause**, **Resume**, **Menu** (toggles the Ultimate menu) and **Power off**
- Reboot and Power off ask for confirmation first
- **Live screen**: watch the C64's video output on the phone (the Ultimate's VIC video
  stream over UDP port 11000), with optional sound (UDP 11001) and quick Reset / Pause /
  Resume / Menu buttons. The C64U streams only through its **wired Ethernet port**, so it
  needs a network cable (the phone can stay on Wi-Fi). No ports need opening.
- **C64U Settings**: browse every settings category from the Ultimate menu, change values
  (choice lists, number ranges, text with presets), then **Save** to flash. Also
  **Load saved** and **Factory defaults**.

## Setup on the C64U

1. Open the Ultimate menu and go to network settings.
2. Turn on web remote control (the REST API).
3. Note the IP address shown there; enter it in the app.

Your phone must be on the same network as the C64U.

## Getting the APK

Every push to `main` builds the app and publishes it as the **latest** release. On your phone, open
https://github.com/jedi12many/remote64/releases/latest and tap `remote64.apk`, then open the
download. Android will ask you to allow installs from your browser or Files app.

## Building locally

Requires JDK 17 and the Android SDK (platform 35):

```
./gradlew assembleDebug
```
