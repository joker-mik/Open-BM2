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
