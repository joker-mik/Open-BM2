# Battery Monitor

## Reliability update

The `0.5.0-alpha3` changes cover Android background reception, stable retained
readings, automatic settings refresh and revised device controls. See
[the implementation and device-test notes](docs/APP_RELIABILITY_2026-10-21.md).

Battery Monitor is a small, offline-first Android client for BM2 battery monitors. The first milestone is intentionally read-only: connect over Bluetooth Low Energy, show live battery data and read the device history.

## Current MVP

- Android 16 target (`targetSdk 36`)
- Kotlin + Jetpack Compose / Material 3
- BLE scan for `Battery Monitor`, `ZX-1689` and `Li Battery Monitor`
- protocol detection through the BM2 FFF0 GATT service
- FFF3 write / FFF4 notification communication
- AES-128-CBC / NoPadding BM2 protocol layer
- F5 live data: voltage, status, SOC, timeB and timeC
- E7/E3 history count and multipart history transfer
- raw encrypted/decrypted frame logging in Logcat (`BatteryMonitor`)
- unit tests for crypto and the core parsers
- GitHub Actions build that verifies the generated APK signature

## Offline by design

The Android manifest deliberately contains **no `android.permission.INTERNET` permission**. There is no firmware lookup, analytics, telemetry or cloud client in this milestone.

## Build

GitHub Actions runs the `Android CI` workflow on every push to `main` or `dev`.
A successful run publishes `BatteryMonitor-dev.apk` as the artifact
`BatteryMonitor-dev`. This debug build is labelled **Battery Monitor Dev** and
uses the separate application ID `de.batterymonitor.app.dev`, so it can be
installed alongside the stable app. It has its own permissions, selected
device and stored history. Only one installation should synchronise with the
same BM2 at a time. CI also uploads the unit-test XML results.

Stable in-place updates continue to use the main-only `Signed Android update
APK` workflow and the existing `de.batterymonitor.app` application ID. See
[the signing notes](docs/INSTALL_UPDATES_SIGNING.md). The development APK uses
a CI debug key and is not an update for the stable installation.

Locally, use Android Studio with JDK 17 and Android SDK 36. The CI currently uses Android Gradle Plugin 9.4 and Gradle 9.6.

## Status and validation

This is an early diagnostic build. The protocol implementation is based on static reverse engineering and still needs verification against a real BM2. In particular, history framing, the unknown 16-bit history field and BLE operation timing must be validated with real captures before treating the parser as production-ready.

Firmware update support is intentionally out of scope for the MVP.

## License

Open-BM2 is licensed under the GNU General Public License, version 3 or (at your option) any later version (SPDX: `GPL-3.0-or-later`). See [LICENSE](LICENSE) for the full text. Third-party materials retain their respective licenses.
