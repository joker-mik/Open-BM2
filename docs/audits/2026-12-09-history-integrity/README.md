# History integrity: 2026-12-09 CSV analysis

The exported history contained one invalid framing word `FFFFFE00` decoded
as 40.95 V / event 0. Eight other raw samples in generation 18 were repeated
byte-for-byte in generation 19 with a 77.480 s shift in reconstructed time.
The raw BLE stream and E7 counts for these transfers are unavailable; the
specific reason the header entered the sample payload remains unconfirmed.

## Fix

- Reject nested start markers, misaligned sample payloads, and live E3
  transfers inconsistent with the requested slot count or documented six-byte
  footer length. Wait for the complete footer before parsing. Failed transfers
  do not update the SQLite history, success timestamp, or overlap anchor.
- Keep existing database rows intact. Exclude known header words from both
  presentation and matching. Suppress an older corrupt generation in the
  history view/export only when its entire contiguous valid sequence, including
  start and stop, has exactly one matching sequence in the next generation,
  within one slot in reconstructed and observation time, without losing
  enrichment. Never merge ordinary repeated voltage traces.
- Preserve the original CSV schema and secondary_raw/raw_hex. Export
  secondary_v and start_voltage_v only for nonzero start fields. A zero
  start field is not a verified measured start voltage or evidence of
  a weak start. No historical SOC or E6 rating is invented.
- E6 enrichment after history requires the latest incoming start voltage
  to match exactly and the history read to belong to the same GATT connection;
  attachment targets the newest generation. Standalone E6 reads stay separate.
- Automatic sync triggers and start/stop trip calculation stay unchanged.

The matching sequence in tests is anonymized and contains no device identifier
or actual timestamps. Hardware replay of the failed transfer is still needed.

## 0.5.7 compatibility hotfix

A user reported that History no longer synchronized after installing 0.5.6.
The strict E7 slot-count and footer-length conditions had not been validated
on that device. They are now local Logcat diagnostics, not acceptance gates.
The original three-byte end marker again permits completion, including
responses with nonstandard or missing footer lengths and trailing bytes.
The opaque 16-byte header is not searched for nested payload markers; a
byte-identical retransmission of the initial header can be skipped. An
unexplained embedded header in the sample region is still rejected.
Existing database integrity, CSV changes and automatic sync rules are unchanged.

CI now restores the hash-verified September V9 archive and replays its two
corrected plaintext E3 transfers in addition to synthetic compatibility cases.
This is not a replay of the December failing transfer: its exact bytes and
the user's exact error message have not yet been provided.
