# BM2 capture set - 2026-09-08 vehicle test

This directory preserves the BM2-specific captures used for the V9 protocol analysis and the later history/event-slot cross-check.

## Files

- `vortest.bin.hex` - exact hex encoding of the 2912-byte Open-BM2 history export before the controlled start/charge test.
- `nachtest.bin.hex` - exact hex encoding of the 2912-byte Open-BM2 history export after the controlled test.
- `vortest_recovered.bin.hex` - corrected plaintext history transfer reconstructed from the pre-test export after fixing the per-16-byte AES-block handling.
- `nachtest_recovered.bin.hex` - corrected plaintext history transfer reconstructed from the post-test export.
- `starttest_2026-09-08_115706.csv` - 356 decoded E6 curve points at 10 ms spacing from the captured start event.
- `hci/` - all BM2-target ACL records for all 15 real connections plus every HCI record containing the BM2 address from the full Android snoop. Packets are stored as exact hex with original btsnoop record number, timestamp and flags.
- `SHA256SUMS.original.txt` - hashes of the original/reconstructed history files, CSV and the complete extracted Android `btsnoop_hci.log` used as source.
- `restore_captures.py` - restores the four binary history files from their exact hex representation and verifies the available restored files.

## Important provenance note

`vortest.bin` and `nachtest.bin` are the history files as exported by the then-current Open BM2 build. They are not raw encrypted ATT ciphertext. That build decrypted a multi-block notification as one CBC chain; therefore only the first 16-byte block of each notification was correct and later blocks were distorted. The `_recovered` files are the corrected plaintext transfers obtained by reconstructing the ciphertext and decrypting each 16-byte block independently with the BM2 key and a zero IV.

The corrected post-test transfer contains the sequence:

```text
index 0  50e11113  -> 12.94 V, K=1, YYY=0x111, E=3 (stop slot)
index 1  5a111111  -> 14.41 V, K=1, YYY=0x111, E=1 (normal)
index 2  5a613802  -> 14.46 V, K=1, YYY=0x380, E=2 (start slot), 8.96 V start value
index 3  4ef11111  -> 12.63 V, K=1, YYY=0x111, E=1 (normal)
```

This sequence is the key evidence that the primary `VVV` value is the regular 2-minute slot voltage, not necessarily the voltage at the exact instant of the event. The event nibble qualifies the slot; for `E=2`, `YYY` carries the start-specific value. For normal/stop slots, `YYY=0x111` is a fixed filler in the audited V8 writer.

## HCI archive scope

The source `btsnoop_hci.log` is 11,410,957 bytes, SHA-256 `96d88697df502703a8977edc7ace509519c0c4072b6860753892a4c56306b31d`.

The full phone-level HCI file also contains unrelated Bluetooth traffic and device metadata. Instead of copying unrelated phone traffic into the repository, `hci/` contains the complete BM2-specific extraction used for the analysis:

- every LE connection-complete record for the BM2 target,
- every ACL packet on the corresponding connection handle until disconnect,
- the disconnect boundary record,
- every HCI record containing the BM2 address (including advertising/name records).

This preserves all BM2 protocol bytes used for the reverse engineering while avoiding unrelated Bluetooth traffic. `hci/MANIFEST.tsv` lists all 15 connection intervals and record counts. `hci/SHA256SUMS.tsv.txt` hashes every extracted text trace.

## Restore

Run:

```bash
python3 restore_captures.py
```

The script writes the four restored `.bin` history files into `restored/` and verifies their SHA-256 values. The CSV is already stored byte-for-byte as text. The HCI files are intentionally analysis-friendly packet hex rather than a reconstructed phone-wide btsnoop file.

## Privacy

The HCI extraction still contains a real Bluetooth device identifier from the test setup. Keep this directory private unless identifiers are deliberately sanitized first. The full Android bugreport is intentionally not archived because it contains large amounts of unrelated phone/system data.
