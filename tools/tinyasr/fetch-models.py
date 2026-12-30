#!/usr/bin/env python3
"""Download, SHA-256 verify, decompress, and stage TinyASR en-fa model assets for bundling into SyncMe."""
from __future__ import annotations

import gzip
import hashlib
import json
import os
import shutil
import sys
import urllib.request
from pathlib import Path


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        while chunk := f.read(1024 * 1024):
            h.update(chunk)
    return h.hexdigest()


def verify_file(path: Path, expected_size: int, expected_sha256: str) -> bool:
    if not path.is_file():
        return False
    if path.stat().st_size != expected_size:
        return False
    return sha256_file(path) == expected_sha256


def download_verified(url: str, dest: Path, expected_size: int, expected_sha256: str) -> None:
    tmp = dest.with_suffix(dest.suffix + ".tmp")
    dest.parent.mkdir(parents=True, exist_ok=True)
    req = urllib.request.Request(url, headers={"User-Agent": "SyncMe-Build/1.0"})
    try:
        with urllib.request.urlopen(req, timeout=180) as resp, tmp.open("wb") as out:
            shutil.copyfileobj(resp, out, length=1024 * 1024)
        actual_size = tmp.stat().st_size
        actual_sha = sha256_file(tmp)
        if actual_size != expected_size:
            raise RuntimeError(f"{dest.name}: size mismatch (got {actual_size}, expected {expected_size})")
        if actual_sha != expected_sha256:
            raise RuntimeError(f"{dest.name}: SHA-256 mismatch (got {actual_sha}, expected {expected_sha256})")
        os.replace(tmp, dest)
    except Exception:
        if tmp.exists():
            tmp.unlink()
        raise


def decompress_atomic(src_gz: Path, dest: Path) -> tuple[int, str]:
    tmp = dest.with_suffix(dest.suffix + ".tmp")
    try:
        h = hashlib.sha256()
        total = 0
        with gzip.open(src_gz, "rb") as inp, tmp.open("wb") as out:
            while chunk := inp.read(1024 * 1024):
                out.write(chunk)
                h.update(chunk)
                total += len(chunk)
        os.replace(tmp, dest)
        return total, h.hexdigest()
    except Exception:
        if tmp.exists():
            tmp.unlink()
        raise


def main() -> int:
    if len(sys.argv) != 3:
        print(f"Usage: {sys.argv[0]} MANIFEST_JSON OUTPUT_ASSETS_DIR", file=sys.stderr)
        return 64

    manifest_path = Path(sys.argv[1]).resolve()
    out_root = Path(sys.argv[2]).resolve()
    assets_dir = out_root / "tinyasr"
    assets_dir.mkdir(parents=True, exist_ok=True)

    # Remove any stale .gz files left over from earlier builds so aapt2 never double-processes them.
    for stale_gz in assets_dir.glob("*.gz"):
        stale_gz.unlink()

    cache_dir = Path(os.environ.get("SYNCME_TINYASR_MODEL_CACHE", str(Path.home() / ".cache" / "syncme-tinyasr-models")))
    cache_dir.mkdir(parents=True, exist_ok=True)

    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    staged_entries: list[dict[str, object]] = []
    for entry in manifest["files"]:
        name = entry["name"]
        extracted_name = entry["extractedName"]
        url = entry["url"]
        expected_size = int(entry["size"])
        expected_sha256 = entry["sha256"].lower()

        cached = cache_dir / name
        if not verify_file(cached, expected_size, expected_sha256):
            print(f"Fetching verified TinyASR asset: {name} ({expected_size} bytes)")
            download_verified(url, cached, expected_size, expected_sha256)
        else:
            print(f"Using cached TinyASR asset: {name}")

        target = assets_dir / extracted_name
        extracted_size, extracted_sha = decompress_atomic(cached, target)
        print(f"Staged {extracted_name} ({extracted_size} bytes, sha256={extracted_sha[:12]}...)")
        staged_entries.append({
            **entry,
            "extractedSize": extracted_size,
            "extractedSha256": extracted_sha,
        })

    manifest_out = assets_dir / "manifest.json"
    staged_manifest = {
        **manifest,
        "files": staged_entries,
    }
    manifest_out.write_text(json.dumps(staged_manifest, indent=2) + "\n", encoding="utf-8")
    print(f"Staged {len(staged_entries)} verified uncompressed TinyASR model assets into {assets_dir}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
