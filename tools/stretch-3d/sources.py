"""Paths, file digests and available disk space."""
import hashlib
import os
from pathlib import Path
import shutil

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
WORK = Path(os.environ.get("STRETCH_WORK", HERE/"work")).resolve()
OUTPUT = ROOT/"android/app/src/main/assets/stretch_3d"
PROOF = WORK/"proof"

def disk_guard():
    free = shutil.disk_usage("/").free // (1024**2)
    if free < 28611:
        raise RuntimeError(f"Free disk {free} MiB is below 28611 MiB")
    return free


def digest(path):
    with path.open("rb") as f:
        return hashlib.file_digest(f, "sha256").hexdigest()
