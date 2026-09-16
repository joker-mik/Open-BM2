# BM2 capture set - 2026-09-08 vehicle test

This directory preserves the BM2-specific captures used for the V9 protocol analysis and the later history/event-slot cross-check.

## Archived dump bundle

The actual capture bytes are stored in `bundle/` as six Base64 parts of one deterministic `tar.xz` archive:

```text
bm2-captures-2026-09-08.tar.xz
size    44,832 byte
SHA256  d8e8c484da0e449fbb8010c389dff0c8353d278e97354b166231f363dc1588a6
```

The archive contains:

- `vortest.bin` - 2912-byte Open-BM2 history export before the controlled start/charge test.
- `nachtest.bin` - 2912-byte Open-BM2 history export after the controlled test.
- `vortest_recovered.bin` - corrected plaintext history transfer reconstructed from the pre-test export after fixing the per-16-byte AES-block handling.
- `nachtest_recovered.bin` - corrected plaintext post-test history transfer.
- `starttest_2026-09-08_115706.csv` - 356 decoded E6 curve points at 10 ms spacing from the captured start event.
- `btsnoop_bm2_only.log` - valid btsnoop file containing the complete BM2-specific HCI subset used for this analysis: all ACL packets for all 15 BM2 connections plus BM2 address/advertising and connection/disconnect boundary records.
- `SHA256SUMS.txt` - hashes of every file inside the archive.

`restore_captures.py` concatenates the Base64 parts, verifies the archive hash, extracts it and verifies all internal files.

## Important history provenance note

`vortest.bin` and `nachtest.bin` are the history files as exported by the then-current Battery Monitor build. They are not raw encrypted ATT ciphertext. That build decrypted a multi-block notification as one CBC chain; therefore only the first 16-byte block of each notification was correct and later blocks were distorted. The `_recovered` files are the corrected plaintext transfers obtained by reconstructing the ciphertext and decrypting each 16-byte block independently with the BM2 key and a zero IV.

The corrected post-test transfer begins with:

```text
index 0  50e11113  -> 12.94 V, K=1, YYY=0x111, E=3 (stop slot)
index 1  5a111111  -> 14.41 V, K=1, YYY=0x111, E=1 (normal)
index 2  5a613802  -> 14.46 V, K=1, YYY=0x380, E=2 (start slot), 8.96 V start value
index 3  4ef11111  -> 12.63 V, K=1, YYY=0x111, E=1 (normal)
```

This sequence is key evidence that the primary `VVV` value is the regular 2-minute slot voltage, not necessarily the voltage at the exact instant of the event. The event nibble qualifies the slot; for `E=2`, `YYY` carries the start-specific value. For normal/stop slots, `YYY=0x111` is a fixed filler in the audited V8 writer.

The complete interpretation and the F5 timestamp cross-check are documented in [`../../audits/2026-09-12-history-event-slot/README.md`](../../audits/2026-09-12-history-event-slot/README.md).

## HCI archive scope

The complete phone-wide source `btsnoop_hci.log` is 11,410,957 bytes, SHA-256:

```text
96d88697df502703a8977edc7ace509519c0c4072b6860753892a4c56306b31d
```

That file contains unrelated Bluetooth traffic and phone/device metadata, so it is intentionally **not** copied wholesale into Git. Instead the archive contains `btsnoop_bm2_only.log`, a valid btsnoop file with every BM2-specific record needed for the reverse engineering:

```text
size    155,757 byte
SHA256  9bd824961040bf100e5b6ac29141caff9c9d9390e098d6920c66058db712bda4
```

The extraction includes every LE connection-complete record for the BM2 target, every ACL packet on the corresponding connection handle until disconnect, disconnect boundary records, and every HCI record containing the BM2 address, including advertising/name records. `hci/MANIFEST.tsv` lists the 15 connection intervals and record counts.

This preserves the complete BM2 protocol evidence without publishing unrelated phone-wide Bluetooth traffic. The Android bugreport itself is also intentionally excluded for the same privacy reason.

## Restore and verify

Run from this directory:

```bash
python3 restore_captures.py
```

The script creates:

```text
restored/bm2-captures-2026-09-08.tar.xz
restored/data/...
```

and checks both the outer archive SHA-256 and all hashes in the archive's `SHA256SUMS.txt`.

## Hash manifests

- `SHA256SUMS.original.txt` records the original history/CSV files, the BM2-only btsnoop, the archive, and the full phone-wide source btsnoop hash for provenance.
- `hci/MANIFEST.tsv` records the 15 real BM2 connection intervals extracted from the source snoop.
- `hci/SHA256SUMS.tsv.txt` records the BM2-only snoop and source-snoop provenance hashes.

## Privacy

The BM2-only HCI dump still contains a real Bluetooth device identifier from the test setup. Keep this directory private unless identifiers are deliberately sanitized first. The repository is currently private; do not make this capture directory public without reviewing it first.
