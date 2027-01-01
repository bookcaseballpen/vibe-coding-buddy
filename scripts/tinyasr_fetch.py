#!/usr/bin/env python3
"""Fetch and verify the pinned TinyASR model files (Python 3 standard library only).

The files are listed in third_party/tinyasr/manifest.json: a download URL at one
pinned upstream commit, plus the gzip and unpacked size and SHA-256 of each file.
Nothing is trusted until both hashes match. Model files never go into git; they
live in a cache folder that .gitignore covers.

  python -I scripts/tinyasr_fetch.py              download what is missing, then verify all
  python -I scripts/tinyasr_fetch.py --verify     offline: verify the cache, download nothing
  python -I scripts/tinyasr_fetch.py --measure    download to a temp folder and print manifest entries
                                                  (for whoever moves the pin; review the result)

Options: --manifest PATH, --cache-dir PATH. Exit code 0 when every file matches,
1 on any mismatch, missing file or download error.
"""
import argparse
import gzip
import hashlib
import json
import shutil
import sys
import tempfile
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DEFAULT_MANIFEST = ROOT / "third_party" / "tinyasr" / "manifest.json"
DEFAULT_CACHE = ROOT / "third_party" / "tinyasr" / "cache"
CHUNK = 1 << 20
TIMEOUT_S = 120


def sha256_of(path):
    digest = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(CHUNK), b""):
            digest.update(chunk)
    return digest.hexdigest()


def check(path, size, sha256):
    """None when the file matches, else a short reason."""
    if not path.is_file():
        return "missing"
    actual_size = path.stat().st_size
    if actual_size != size:
        return f"size {actual_size}, expected {size}"
    actual = sha256_of(path)
    if actual != sha256:
        return f"sha256 {actual}, expected {sha256}"
    return None


def download(url, dest):
    with urllib.request.urlopen(url, timeout=TIMEOUT_S) as resp, open(dest, "wb") as out:
        shutil.copyfileobj(resp, out, CHUNK)


def unpack(gz_path, dest):
    with gzip.open(gz_path, "rb") as src, open(dest, "wb") as out:
        shutil.copyfileobj(src, out, CHUNK)


def load_manifest(path):
    with open(path, encoding="utf-8") as f:
        return json.load(f)


def verify_file(entry, cache):
    """Verify the unpacked file (and the .gz, when it is still there). Returns problems."""
    problems = []
    reason = check(cache / entry["name"], entry["bytes"], entry["sha256"])
    if reason:
        problems.append(f"{entry['name']}: {reason}")
    gz = cache / (entry["name"] + ".gz")
    if gz.exists():
        reason = check(gz, entry["gzBytes"], entry["gzSha256"])
        if reason:
            problems.append(f"{entry['name']}.gz: {reason}")
    return problems


def fetch_file(entry, cache):
    """Download and unpack one file into the cache; nothing lands there unless both hashes match."""
    name = entry["name"]
    gz = cache / (name + ".gz")
    out = cache / name
    part_gz = cache / (name + ".gz.part")
    part_out = cache / (name + ".part")
    try:
        print(f"downloading {name} <- {entry['url']}")
        download(entry["url"], part_gz)
        reason = check(part_gz, entry["gzBytes"], entry["gzSha256"])
        if reason:
            raise ValueError(f"downloaded gzip does not match the manifest: {reason}")
        unpack(part_gz, part_out)
        reason = check(part_out, entry["bytes"], entry["sha256"])
        if reason:
            raise ValueError(f"unpacked file does not match the manifest: {reason}")
        part_gz.replace(gz)
        part_out.replace(out)
    finally:
        part_gz.unlink(missing_ok=True)
        part_out.unlink(missing_ok=True)


def run(manifest_path, cache, verify_only):
    manifest = load_manifest(manifest_path)
    cache.mkdir(parents=True, exist_ok=True)
    failed = []
    for entry in manifest["files"]:
        name = entry["name"]
        present = (cache / name).exists()
        if not present and not verify_only:
            try:
                fetch_file(entry, cache)
            except Exception as e:  # network, gzip or hash failure: report and go on
                failed.append(f"{name}: {e}")
                continue
        problems = verify_file(entry, cache)
        if problems:
            failed.extend(problems)
        else:
            print(f"ok  {name}  {entry['sha256']}")
    if failed:
        print("\nFAILED:", file=sys.stderr)
        for line in failed:
            print("  " + line, file=sys.stderr)
        print("A cached file that does not match was left alone; delete it to fetch it again.", file=sys.stderr)
        return 1
    print(f"all {len(manifest['files'])} files match {manifest_path.name}")
    return 0


def measure(manifest_path):
    """Download every listed URL into a temp folder and print the size/hash fields."""
    manifest = load_manifest(manifest_path)
    result = []
    with tempfile.TemporaryDirectory() as tmp:
        tmp = Path(tmp)
        for entry in manifest["files"]:
            gz = tmp / (entry["name"] + ".gz")
            raw = tmp / entry["name"]
            download(entry["url"], gz)
            unpack(gz, raw)
            result.append({
                "name": entry["name"],
                "url": entry["url"],
                "gzBytes": gz.stat().st_size,
                "gzSha256": sha256_of(gz),
                "bytes": raw.stat().st_size,
                "sha256": sha256_of(raw),
            })
    print(json.dumps(result, indent=2))
    return 0


def main(argv=None):
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--manifest", type=Path, default=DEFAULT_MANIFEST)
    p.add_argument("--cache-dir", type=Path, default=DEFAULT_CACHE)
    mode = p.add_mutually_exclusive_group()
    mode.add_argument("--verify", action="store_true", help="only verify the cache; download nothing")
    mode.add_argument("--measure", action="store_true", help="download to a temp folder and print manifest entries")
    args = p.parse_args(argv)
    if args.measure:
        return measure(args.manifest)
    return run(args.manifest, args.cache_dir, args.verify)


if __name__ == "__main__":
    sys.exit(main())
