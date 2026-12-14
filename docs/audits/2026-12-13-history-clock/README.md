# History time anchor and notification delivery

## Evidence

BM2 3.8.1 APK (local user-provided file):
SHA-256 `ebedb63728349b2314443a76cb0f8f4279e6281851e1e6cb26f18a4f9804238c`.
Direct DEX instruction inspection of classes.dex, `Lw4;->onCharacteristicChanged`:
code-unit offsets 0a25–0a5f read System.currentTimeMillis, format local minutes,
subtract 60000 when the minute is even, then truncate to a whole minute.
Offsets 0a69–0aa5 compute the difference to the latest database entry / 120000
and request the corresponding count (bounded by the E7 count, with an extra
slot where applicable). `Lk5;->e(J,String,String)V` at 0064–0071 assigns
anchor - slotIndex * 120000. This is the app's reconstruction, not proof of
the physical firmware write phase or oscillator rate.

On December 12, all three OEM and Open-BM2 trip durations agreed; Open-BM2's
start/end labels were six minutes later. The previous database had one
generation and 2751 rows from six first-observation batches. Some timestamps
were later than first observation, which is not a valid historical estimate.

## Implementation (0.5.8)

- Capture accepted E7 receipt time before issuing E3; use the last odd local
  minute for new display estimates. Keep actual sync completion and first/last
  observation times separate.
- Database version 4 adds estimated_time_millis. The old primary key
  (device, generation, time_millis) is a stable logical slot key, not wall time.
  Raw sequence, relative slot gaps and reliable count guidance identify overlap.
  Only the new prefix is inserted; matching rows retain their raw identity and
  enrichment. A repeated unchanged dump never re-anchors existing points.
- With a nonempty new prefix, reconcile an impossible late join by moving
  the preceding acquisition batch backward toward the new overlap anchor;
  interpolate if needed to preserve order and older unaffected batches.
  Time spacing can differ slightly across corrected joins. Duration remains
  slot-count * 120 s. No assumed global fixed drift rate.
- Migration estimates prior batches using first_seen_at (old E7 receipt time
  was not stored), then reconciles joins. It is not guaranteed to reproduce
  the exact historical OEM timestamps. No measurement rows are deleted.
  CSV adds slot_key_ms so records can be identified across exports.
- E7 count is only trusted for a complete matching E3 slot count; otherwise
  the existing raw overlap policy is used. Parser compatibility is unchanged.
- Notify on fresh advertising and F5, without additional periodic GATT reads.
  Only Android-accepted notifications advance delivery suppression. One-time
  migration clears unreliable previous delivery markers, so an already
  delivered active alert may repeat once. Android posting is not proof that
  a user saw the notification. The one-shot insufficient-charging measurement
  check remains one-shot even if its message is blocked.
- Add settings diagnostics and test notification using the same channel.
  No new network permission, long-running foreground service, polling or
  Bluetooth connection for the test/report.

The timestamp migration tests replicate anonymized acquisition batch sizes and
timing offsets. Hardware verification, especially background notification
delivery under device-specific Android restrictions, remains necessary.

## Development build correction

A test of the unreleased 0.5.8-dev build showed all four trips on
2026-12-13 at 16:45, with the original durations unchanged.
The SQLite projection returned last_seen_at at index 15 and
estimated_time_millis at index 16. The decoder incorrectly used index 15
for both values. This was a read-side error, not evidence that the actual
E7 formula assigned identical times.

The decoder now resolves all fields by name. Both production queries use
the same projection and unit tests exercise the decoder using a Cursor
test double with distinct slot, estimate and observation times, including
reordered columns and null estimates. DB version 5 checks existing
development v4 estimates for impossible ordering or timestamps later than
first observation, because merges made while reading incorrect estimates
could have persisted an invalid join. Only invalid generations are
re-estimated from their first-observation batches; raw rows and keys are
preserved. The stable v3-to-current migration remains unchanged.

## Stable release scope

A real-device test confirmed that notifications worked in the development
build. The dedicated notification diagnostics panel, test notification and
additional delivery-attempt logging were development-only aids and have been
removed before merging. Permission/channel checks, fresh-reading evaluation,
retry semantics and the existing charging alarm logic remain. The ordinary
notification permission button and settings are retained. No additional BLE
connection or periodic polling is introduced.

## Removal of one-off legacy repairs (2026-12-14)

Before the stable 0.5.8 release, remove the first-observation batch migration
and the development-v4 invalid-estimate repair at the user's request. Keep
schema upgrades, name-based cursor decoding, E7 anchoring and ongoing
confirmed-overlap reconciliation. The earlier migration description and
results above document the development history, not current behavior.
Old estimates are not retroactively corrected. Export needed local-only
records before clearing app storage and re-downloading available device
history; do not reset the monitor itself. No guarantee that already
rotated-out slots or consumed E6 curves can be recovered.
