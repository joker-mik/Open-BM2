# Battery Monitor

## 0.5.0-alpha8 · overview and start display

The overview now fits voltage/SOC inside the gauge and uses the same battery,
start-status and chemistry labels as the other screens. The latest saved E6
start result is shared with the start page; advertising is only a provisional
fallback. The start page uses the full available height for retrieval time,
a voltage bar with a reference range, and a larger chart with five page dots.
See [the change and verification notes](docs/UI_START_2026-10-22.md).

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

GitHub Actions runs the `Android CI` workflow on every push to `main`. A successful run publishes the debug APK as the artifact `BatteryMonitor-debug`.

Locally, use Android Studio with JDK 17 and Android SDK 36. The CI currently uses Android Gradle Plugin 9.4 and Gradle 9.6.

## Status and validation

This is an early diagnostic build. The protocol implementation is based on static reverse engineering and still needs verification against a real BM2. In particular, history framing, the unknown 16-bit history field and BLE operation timing must be validated with real captures before treating the parser as production-ready.

Firmware update support is intentionally out of scope for the MVP.

