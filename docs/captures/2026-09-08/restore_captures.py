#!/usr/bin/env python3
from pathlib import Path
import hashlib

ROOT = Path(__file__).resolve().parent
OUT = ROOT / "restored"
OUT.mkdir(exist_ok=True)

for hex_path in sorted(ROOT.glob("*.bin.hex")):
    raw = bytes.fromhex(hex_path.read_text(encoding="ascii"))
    target = OUT / hex_path.name.removesuffix(".hex")
    target.write_bytes(raw)

csv = ROOT / "starttest_2026-09-08_115706.csv"
if csv.exists():
    (OUT / csv.name).write_bytes(csv.read_bytes())

expected = {}
for line in (ROOT / "SHA256SUMS.original.txt").read_text(encoding="ascii").splitlines():
    if not line.strip():
        continue
    digest, name = line.split(None, 1)
    expected[name.strip()] = digest

failed = False
for name, digest in expected.items():
    p = OUT / name
    # The full phone-wide btsnoop is represented in git by BM2-specific HCI traces,
    # so it is expected not to be restored here.
    if name == "btsnoop_hci.log":
        continue
    if not p.exists():
        print(f"MISSING  {name}")
        failed = True
        continue
    actual = hashlib.sha256(p.read_bytes()).hexdigest()
    ok = actual == digest
    print(f"{'OK' if ok else 'FAIL'}  {actual}  {name}")
    failed |= not ok

raise SystemExit(1 if failed else 0)
