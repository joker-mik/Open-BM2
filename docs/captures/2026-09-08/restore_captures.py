#!/usr/bin/env python3
from pathlib import Path
import base64
import hashlib
import tarfile

ROOT = Path(__file__).resolve().parent
BUNDLE = ROOT / "bundle"
OUT = ROOT / "restored"
DATA = OUT / "data"
ARCHIVE_NAME = "bm2-captures-2026-09-08.tar.xz"
ARCHIVE_SHA256 = "d8e8c484da0e449fbb8010c389dff0c8353d278e97354b166231f363dc1588a6"

OUT.mkdir(exist_ok=True)
DATA.mkdir(exist_ok=True)

parts = sorted(BUNDLE.glob(f"{ARCHIVE_NAME}.b64.part*"))
if not parts:
    raise SystemExit("No bundle parts found")

encoded = "".join(p.read_text(encoding="ascii").strip() for p in parts)
archive_bytes = base64.b64decode(encoded, validate=True)
actual_archive_sha = hashlib.sha256(archive_bytes).hexdigest()
if actual_archive_sha != ARCHIVE_SHA256:
    raise SystemExit(
        f"Archive SHA256 mismatch: expected {ARCHIVE_SHA256}, got {actual_archive_sha}"
    )

archive_path = OUT / ARCHIVE_NAME
archive_path.write_bytes(archive_bytes)
print(f"OK  {actual_archive_sha}  {ARCHIVE_NAME}")

# Avoid path traversal even though this archive is repository-controlled.
with tarfile.open(archive_path, mode="r:xz") as tf:
    for member in tf.getmembers():
        target = (DATA / member.name).resolve()
        if DATA.resolve() not in target.parents and target != DATA.resolve():
            raise SystemExit(f"Unsafe archive member: {member.name}")
    tf.extractall(DATA)

sumfile = DATA / "SHA256SUMS.txt"
if not sumfile.exists():
    raise SystemExit("Missing SHA256SUMS.txt inside archive")

failed = False
for line in sumfile.read_text(encoding="ascii").splitlines():
    if not line.strip():
        continue
    digest, name = line.split(None, 1)
    name = name.strip()
    p = DATA / name
    if not p.exists():
        print(f"MISSING  {name}")
        failed = True
        continue
    actual = hashlib.sha256(p.read_bytes()).hexdigest()
    ok = actual == digest
    print(f"{'OK' if ok else 'FAIL'}  {actual}  {name}")
    failed |= not ok

raise SystemExit(1 if failed else 0)
