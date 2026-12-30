# Open-BM2 / Battery Monitor

Open-BM2 is a free, open-source Android client for BM2 battery monitors.
It communicates directly with the monitor over Bluetooth Low Energy (BLE)
and works without an account, internet connection or cloud service.

**Current version: 0.5.9** (version code 106).

## Features

- Live battery voltage, state of charge (SOC), electrical status and the last
  saved cranking voltage via BLE advertising.
- Local voltage history with interactive charts, calendar navigation and
  optional SOC display.
- Trip log derived from the BM2's stored start/stop events, with day filtering
  and an explanation of how trips are calculated.
- Cranking analysis with saved voltage curves and start-voltage ratings.
- Charging test with preparation instructions (headlights on, air conditioning
  and other nonessential electrical loads off) and optional charging-related
  notifications.
- Configurable automatic synchronization, including background reception
  when the required Android permissions are granted.
- Pull-to-refresh in **Trips**, **History** and **Cranking**.
- Support for multiple known monitors, local device names (default: MAC-derived
  serial identifier) and supported
  battery/SOC settings.
- Optional parking location for each monitor.
- CSV export of history, trips, cranking records and the last charging test.
- German and English user interface.

The BM2 stores history in approximately two-minute slots. Open-BM2 anchors new
slots to the E7 receipt time rounded down to the last odd local minute (as in
BM2 3.8.1). Stable raw-slot identities keep repeated downloads from duplicating
records even if the estimated clock time changes. Start/end times are estimates;
trip duration is derived from the number of slots. Previously stored estimates
are not retroactively migrated. To rebuild old history with the current
algorithm, export any needed local records, clear Android app storage (not the
BM2), select the device again and re-download its available history. Only
completed trips are shown; a short interruption may
not produce separate start/stop events, and the final record may become
available only after the next device history write.

History SOC is an estimate, selected by battery type: the V8-A lead-acid
and AGM voltage tables or the saved custom E9 table. The live SOC is
reported by the BM2 and may differ because its internal filter is not
recoverable from two-minute voltage slots. The V9 built-in tables have
not yet been verified directly.

## Offline by design and privacy

**Open-BM2 does not send data over the internet or other IP networks.**
The Android manifest intentionally contains no
`android.permission.INTERNET` permission. There are no accounts, analytics,
telemetry, advertising SDKs, cloud synchronization or firmware-server requests.
Battery measurements, history, cranking curves and settings are stored locally
on the phone. Android app backup is disabled.

### Bluetooth and location permissions

Android requires location permission for the BLE scanning compatibility
path used by Open-BM2. On Android 12 and later, the app also requests the
Nearby devices Bluetooth permissions. The app deliberately does not declare
`neverForLocation`, because that can filter certain manufacturer advertisements.

Background location permission is requested separately to allow detection of
known BM2 monitors even while the app is closed. Granting it is optional;
without it, background monitoring is limited.

With a selected monitor and background location granted, opening the app
starts a foreground service with an ongoing Bluetooth notification. It keeps
listening for filtered advertisements while the screen is locked. The app
opens GATT connections for individual reads and releases them afterwards.
Parking still requires the parking switch and a fresh location fix.
Android or manufacturer power management can interrupt reception.

During a history download the toolbar shows the approximate percentage of
requested slots received. The app reports completion after saving the result.
The cranking screen distinguishes the estimated start time from history
from the time a curve was retrieved. A history event alone cannot recreate
a missing curve.

Location permission for BLE scanning does not mean that Open-BM2 records a
GPS route. Actual geographical coordinates are accessed only for the parking
feature described below.

### Parking location

The **Save parking location** setting (German: **Parkplatz speichern**) can be
disabled at any time. It is enabled by default in the current implementation.

When enabled, the app attempts to obtain a recent phone location when a
monitor's electrical status changes from charging to a non-charging state,
or at a qualifying disconnect event. It uses Android's GPS and network
location providers, when available, and saves the last successful parking
coordinates and timestamp locally for that monitor. It does not continuously
track the vehicle or record a route. The parking position is an estimate based
on the detected event and available phone location.

Turning the feature off cancels pending location requests and clears the saved
parking data for all monitors. Bluetooth monitoring remains available subject
to the Android permissions described above.

The parking button opens a separate installed map application via a
`geo:` intent only when the user requests it. That application receives the
saved coordinates and may use its own internet connection and privacy policy.
Android's system location providers may also use network services independently
of Open-BM2. Similarly, an explicit CSV export uses the Android file picker;
the user chooses where the file is saved, including any external storage
provider they select. These are not automatic uploads by Open-BM2.

### No firmware updates

Firmware updates are intentionally not supported or planned as part of this
offline design. The app does not contact the manufacturer's firmware server,
download firmware or flash the BM2. Reading local firmware information over
Bluetooth is supported and does not require internet access.

The repository contains [firmware research](docs/BM2_REFERENCE/20_25.md) and
a separate [firmware server query script](docs/Firmware_Server_check/README.txt)
for protocol analysis. Those tools are not part of the Android app's runtime
and are not executed by it.

## Synchronization

Open-BM2 uses an advertising-first approach: it listens for BLE broadcasts
and opens a temporary GATT connection only when needed for a read or a
user-initiated device operation.

| Mode | Automatic behavior |
| --- | --- |
| Always | History and optional E6 on contact, every 15 minutes of continued availability, and at charging end. |
| At engine start | E6 followed by history at charging start; history only at charging end. Optional buffer protection retrieves data on contact when more than an estimated 80% of the history is unknown. |
| Never | No automatic history or E6 reads. Manual retrieval remains available. |

Default settings: At engine start with buffer protection enabled (above
80% estimated unknown history), and periodic voltage reports enabled
(the existing default interval of 9 hours is unchanged). Previously saved
settings are not overwritten.

Manual retrieval works in every mode:

- **Trips / History:** pull down to retrieve the available history when the
  selected BM2 is in range.
- **Cranking:** pull down to retrieve the last available E6 cranking curve.
  An already retrieved curve may not be delivered again.
- **History updates (settings):** the Sync button retrieves device information,
  available history and the last available cranking curve.

No new cranking or charging test is started by these manual reads.
Stored data remains available if the BM2 is out of range or a read fails.
Notification reports are evaluated on fresh advertising or F5 measurements,
without starting additional BLE connections for periodic reports. Android
permission and notification-channel checks prevent blocked posts from
consuming the next reporting interval. Battery notifications identify the
monitor by its custom display name, or its MAC-derived serial identifier
when no custom name is configured.
A separate charging warning can evaluate fresh F5 activity at least
30 seconds after observed charging loss.

See [current synchronization behavior](docs/features/history-auto-update.md)
and [measurement/implementation cross-check (alpha76)](docs/audits/2026-12-08-alpha76-sync-check/README.md).

### Broadcast debug

Open **Broadcast debug** in the drawer and tap **Record**. The app keeps the
latest 100 packets for the selected device in memory until cleared or the
process exits. Pause before copying. The output includes device identifiers,
the scan record, manufacturer bytes, decoded fields and the parser result.
A rejected packet can still show candidate bytes for inspection. Recording
uses the existing scan and does not open a connection.

### History transfer

After a verified sync, the app requests the E7 count increase plus 32 previous
slots. It checks the raw words and slot positions against local data before
committing. An unknown baseline, a suspected reset or wrap, an implausible
time gap or a failed comparison triggers a full download. A fresh installation
therefore needs one full read. The percentage refers to the current request.

## Technical details

- Android 8.0 and later (minSdk 26); Android 16 target (targetSdk 36).
- Kotlin + Jetpack Compose / Material 3.
- BLE scan for `Battery Monitor`, `ZX-1689` and `Li Battery Monitor`.
- Protocol detection through the BM2 FFF0 GATT service; FFF3 write /
  FFF4 notification communication.
- AES-128-CBC / NoPadding BM2 protocol layer.
- F5 live data; E8/E9 battery configuration; E7/E3 history transfer; E6
  cranking results.
- Unit tests for protocol, parsers, history processing and other app logic.

## Installation and build

For normal installation and updates, use the
[Signed Android update APK workflow](https://github.com/joker-mik/Open-BM2/actions/workflows/signed-apk.yml)
on `main`. Successful runs publish the artifact
`BatteryMonitor-stable-update`, containing `BatteryMonitor-update.apk`.
Sign in to GitHub if needed to download the artifact ZIP, extract the APK
and install it. Updates signed with the same stable certificate can be installed
over the existing app (`de.batterymonitor.app`) without uninstalling.
See [the signing notes](docs/INSTALL_UPDATES_SIGNING.md).

[Android CI](https://github.com/joker-mik/Open-BM2/actions/workflows/android.yml)
runs on pushes to `main` or `dev` and pull requests to `main`.
A successful run publishes `BatteryMonitor-dev.apk` as the artifact
`BatteryMonitor-dev` and uploads unit-test XML results. The debug build is
labelled **Battery Monitor Dev** and uses a separate application ID
(`de.batterymonitor.app.dev`), so it can be installed alongside the stable app.
It has its own permissions, selected device and stored history. It is not
an in-place update for the stable app. Only one installation should
synchronize with the same BM2 at a time.

Locally, use Android Studio with JDK 17 and Android SDK 36. CI currently
uses Android Gradle Plugin 9.4 and Gradle 9.6.

## Status and validation

Open-BM2 is an actively developed diagnostic app. The protocol is grounded
in V8 firmware audits, real V9 captures and OEM app analysis.
The [canonical BM2 reference](docs/BM2_REFERENCE/README.md) documents the
evidence and its limits. History framing, event-slot layout and the E6 head
value are supported by the recorded measurements; exact firmware-wide timing,
buffer wrap and motor-running inference remain open.

Electrical charging activity is not a reliable proof of physical engine
operation. The 30-second charging warning is an app heuristic, not a direct
motion or alternator diagnosis. The overview shows the E6 header voltage with its curve retrieval date
and the BM2's advertised start register with its own reception time. A new
advertisement may repeat an older register. Neither timestamp establishes
when the engine started. The minimum of the waveform is a separate value.

Earlier Android background reception, retained readings and device-control
changes are documented in [the reliability notes](docs/APP_RELIABILITY_2026-10-21.md).

## License

Open-BM2 is licensed under the GNU General Public License, version 3 or
(at your option) any later version (SPDX: `GPL-3.0-or-later`).
See [LICENSE](LICENSE) for the full text. Third-party materials retain their
respective licenses.
