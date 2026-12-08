# Battery Monitor

## Reliability update

The current `0.5.0-alpha77` synchronization policy is advertising-first:
**Always** retrieves history and optional E6 on contact, every 15 minutes
of continued availability, and at charging end. **At engine start** retrieves
E6 then history at charging start, only history at charging end; optional
buffer protection retrieves both on contact above an estimated 80% of
unknown samples. **Never** disables automatic history and E6. Both manual
Sync buttons retrieve all available data in every mode. An independent
charging warning can evaluate fresh F5 activity at least 30 seconds after
observed charging loss. The temporary three-minute GATT log is removed.
See [current synchronization behavior](docs/features/history-auto-update.md)
and [measurement/implementation cross-check (alpha76)](docs/audits/2026-12-08-alpha76-sync-check/README.md).

Earlier Android background reception, retained readings and device-control
changes are documented in [the reliability notes](docs/APP_RELIABILITY_2026-10-21.md).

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

This is an alpha diagnostic build. The protocol is grounded in V8 firmware
audits, real V9 captures and OEM app analysis; the [canonical reference](docs/BM2_REFERENCE/README.md)
documents the evidence and its limits. History framing, event-slot layout
and the E6 head value are supported by the recorded measurements; exact
firmware-wide timing, buffer wrap and motor-running inference remain open.
The 30-second charging warning is an app heuristic, not a direct motion
or alternator diagnosis. The overview's "Last engine start" label denotes
the BM2's last advertised saved start value, not the curve minimum.

Firmware update support is intentionally out of scope for the MVP.

## License

Open-BM2 is licensed under the GNU General Public License, version 3 or (at your option) any later version (SPDX: `GPL-3.0-or-later`). See [LICENSE](LICENSE) for the full text. Third-party materials retain their respective licenses.
