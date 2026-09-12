# History event-slot cross-check - 2026-09-12

This audit records the concrete V9 cross-check that resolves the apparent contradiction between the OEM trip list, the OEM chart and the raw history sample around the controlled 2026-09-08 engine stop.

## 1. Sources

- Real V9 Android Bluetooth HCI capture, original SHA-256 `96d88697df502703a8977edc7ace509519c0c4072b6860753892a4c56306b31d`.
- Open-BM2 history exports before and after the controlled test.
- Corrected 720-sample history plaintext reconstructed after fixing independent AES-block decryption.
- OEM BM2 3.8.0 screenshots from the same test series.
- V8-B firmware writer audit for the `VVV/K/YYY/E` layout.

The raw/corrected capture files are archived under [`../../captures/2026-09-08/`](../../captures/2026-09-08/).

## 2. Relevant live F5 sequence

Near the end of the charging/engine-running phase, the HCI capture shows the following electrical transition:

```text
12:00:40      14.36 V   F5 status 4
12:00:43      14.15 V   F5 status 4
12:00:44      13.55 V   F5 status 4
12:00:45      13.16 V   F5 status 4
12:00:46.99   13.15 V   F5 status 1
12:01:00      13.06 V   F5 status 1
12:01:30      13.01 V   F5 status 1
12:02:00      12.97 V   F5 status 1
12:02:30      12.94 V   F5 status 1
```

This is consistent with the engine/alternator phase ending around the 12:00:44..12:00:47 interval in this controlled test. It is not a universal rule that a voltage drop proves engine stop; here the conclusion is supported by the controlled action plus the later history stop marker.

## 3. Corrected history sequence

The newest corrected samples after the test are:

```text
index  raw       VVV     K   YYY     E   interpretation
0      50e11113  12.94   1   0x111   3   stop-marked slot
1      5a111111  14.41   1   0x111   1   normal slot
2      5a613802  14.46   1   0x380   2   start-marked slot; 0x380 = 8.96 V
3      4ef11111  12.63   1   0x111   1   normal slot
```

The post-test dump is newest-first. Its first nine samples are new relative to the pre-test dump; `nachtest[9:] == vortest[:711]` byte-for-byte after recovery. This independently confirms that new history samples are prepended.

## 4. Key interpretation

**Confirmed for this capture and consistent with the audited V8 writer:** the event nibble qualifies a 2-minute history slot. It is not an exact event timestamp and the primary `VVV` field is not necessarily the voltage at the exact instant of the event.

For the start slot:

```text
5a613802
VVV = 0x5A6 = 14.46 V     regular slot voltage
K   = 1
YYY = 0x380 = 8.96 V      start-specific stored value
E   = 2                    start event
```

The 8.96-V `YYY` value matches the OEM start-test result from the same controlled event. Therefore the primary 14.46-V value cannot be interpreted as the cranking voltage.

For the stop slot:

```text
50e11113
VVV = 0x50E = 12.94 V     regular slot voltage
K   = 1
YYY = 0x111                fixed filler in audited normal/stop writer
E   = 3                    stop event
```

The HCI live stream reached about 12.94 V only later, around 12:02:30. Therefore the stop event cannot be read as "the engine stopped exactly when the BM2 measured 12.94 V".

## 5. OEM time display versus physical event time

The OEM trip list reported the stop on the 12:02 grid, while the history chart cursor showed approximately 12:01 / 12.94 V. The protocol evidence shows that neither display should be treated as a sub-minute physical stop timestamp.

The OEM parser reconstructs history on a fixed 120-second raster. A slot can contain an event that was detected earlier inside the interval and only becomes represented when that history slot is written. The chart has its own display/cursor alignment and can show a nearby plotted time. The exact chart-offset rule remains open.

Practical rule:

```text
history slot time != exact event time
VVV               != exact event voltage
E=2/E=3           = event occurred in/was assigned to this slot
YYY for E=2       = start-specific stored voltage
YYY for E=1/E=3   = do not interpret 0x111 as a voltage measurement
```

## 6. Consequence for motor-running and charging-system diagnosis

A history `E=3` marker is useful as a device-generated stop boundary, but only on the 2-minute history raster. It must not be used as an exact real-time `engineRunning=false` edge.

For live regulator/alternator diagnosis, voltage alone is insufficient: a failed alternator can produce low voltage while the engine still runs, while an external charger can produce high voltage with the engine off. The current Open-BM2 evidence therefore supports this separation:

- history event 2/3: robust retrospective trip/session markers, coarse timing;
- F5 electrical status/activity: useful electrical state, not an independent engine-running proof;
- `timeC`/fresh start evidence: fine-grained start evidence, not a stop bit;
- MEMS: can influence the internal inactivity path and delay stop/activity transitions, but does not expose a direct motion or engine-running bit.

## 7. How event 3 is produced in the audited V8 firmware

The V8 history writer has an explicit stop branch that serializes:

```text
VVV 1 111 3
```

The stop marker is therefore generated in firmware, not invented by the Android app. The Android app merely parses `E=3` and groups it with `E=2` into trip intervals.

The internal transition feeding this writer is not a pure accelerometer decision. In the audited V8 activity path:

- high averaged voltage can set the internal activity state even without a positive movement result;
- below the low-voltage threshold, an inactivity counter advances;
- detected MEMS movement can reset that counter and therefore postpone the inactive/stop transition;
- after enough low/inactive evaluations without a reset, the internal active state is cleared.

Thus the accelerometer is genuinely evaluated by firmware, but its confirmed role is to influence inactivity/stop timing. It is not an RPM sensor and a positive/negative motion result is not itself the history event number.

## 8. Open points

- Exact V9 machine-code stop-state transition; no V9 firmware image is available.
- Exact mapping from internal event detection time to the following 2-minute slot boundary.
- Exact OEM chart cursor offset/alignment rule that produced the visible 12:01 label for the 12.94-V stop-marked slot.
- Whether any additional V9-only sensor or voltage paths can generate/suppress stop markers.

Can correctness not be guaranteed for all BM2 hardware/firmware variants; verify against additional captures before using these findings for safety-critical diagnosis.
