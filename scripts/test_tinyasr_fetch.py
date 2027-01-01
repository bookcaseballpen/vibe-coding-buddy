"""Tests for tinyasr_fetch.py. Offline: downloads come from file:// URLs of tiny fake files.

Run from the repo root:  python -I scripts/test_tinyasr_fetch.py
"""
import gzip
import hashlib
import importlib.util
import json
import re
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from io import StringIO
from pathlib import Path

HERE = Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location("tinyasr_fetch", HERE / "tinyasr_fetch.py")
fetch = importlib.util.module_from_spec(spec)
spec.loader.exec_module(fetch)

PAYLOADS = {"a.bin": b"alpha" * 1000, "b.onnx": b"bravo" * 500}


def sha(data):
    return hashlib.sha256(data).hexdigest()


class FetchTest(unittest.TestCase):
    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.tmp = Path(self._tmp.name)
        self.cache = self.tmp / "cache"
        served = self.tmp / "served"
        served.mkdir()
        files = []
        for name, data in PAYLOADS.items():
            gz = gzip.compress(data, mtime=0)
            (served / (name + ".gz")).write_bytes(gz)
            files.append({
                "name": name,
                "url": (served / (name + ".gz")).as_uri(),
                "gzBytes": len(gz),
                "gzSha256": sha(gz),
                "bytes": len(data),
                "sha256": sha(data),
            })
        self.served = served
        self.manifest = self.tmp / "manifest.json"
        self.manifest.write_text(json.dumps({"files": files}), encoding="utf-8")

    def tearDown(self):
        self._tmp.cleanup()

    def main(self, *args):
        out, err = StringIO(), StringIO()
        with redirect_stdout(out), redirect_stderr(err):
            code = fetch.main(["--manifest", str(self.manifest), "--cache-dir", str(self.cache), *args])
        return code, out.getvalue(), err.getvalue()

    def test_fetch_then_verify_offline(self):
        self.assertEqual(self.main()[0], 0)
        for name, data in PAYLOADS.items():
            self.assertEqual((self.cache / name).read_bytes(), data)
        # a second, offline run over the same cache passes and downloads nothing
        for f in self.served.iterdir():
            f.unlink()
        self.assertEqual(self.main("--verify")[0], 0)

    def test_tampered_unpacked_file_fails(self):
        self.main()
        target = self.cache / "a.bin"
        data = bytearray(target.read_bytes())
        data[0] ^= 0xFF  # same size, one byte changed
        target.write_bytes(bytes(data))
        code, _, err = self.main("--verify")
        self.assertEqual(code, 1)
        self.assertIn("a.bin", err)
        # a normal run does not quietly replace it either
        self.assertEqual(self.main()[0], 1)
        self.assertEqual(bytes(data), target.read_bytes())

    def test_truncated_file_fails(self):
        self.main()
        target = self.cache / "b.onnx"
        target.write_bytes(target.read_bytes()[:-1])
        self.assertEqual(self.main("--verify")[0], 1)

    def test_tampered_gzip_in_cache_fails(self):
        self.main()
        gz = self.cache / "a.bin.gz"
        gz.write_bytes(gz.read_bytes() + b"x")
        self.assertEqual(self.main("--verify")[0], 1)

    def test_missing_file_fails_in_verify_mode(self):
        self.assertEqual(self.main("--verify")[0], 1)

    def test_tampered_download_is_rejected_and_not_kept(self):
        bad = gzip.compress(b"evil" * 1000, mtime=0)
        (self.served / "a.bin.gz").write_bytes(bad)
        code, _, err = self.main()
        self.assertEqual(code, 1)
        self.assertIn("a.bin", err)
        self.assertFalse((self.cache / "a.bin").exists())
        self.assertFalse((self.cache / "a.bin.gz").exists())
        self.assertFalse(list(self.cache.glob("*.part")))
        # the good file is still fetched
        self.assertTrue((self.cache / "b.onnx").exists())

    def test_gzip_that_unpacks_to_other_bytes_is_rejected(self):
        # gzip hash right (so the manifest is satisfied there) but the unpacked hash is wrong
        data = json.loads(self.manifest.read_text(encoding="utf-8"))
        data["files"][0]["sha256"] = sha(b"something else")
        self.manifest.write_text(json.dumps(data), encoding="utf-8")
        code, _, err = self.main()
        self.assertEqual(code, 1)
        self.assertIn("unpacked", err)
        self.assertFalse((self.cache / "a.bin").exists())


class RealManifestTest(unittest.TestCase):
    """The shipped manifest is well-formed and pinned; no network."""

    def setUp(self):
        self.m = json.loads(fetch.DEFAULT_MANIFEST.read_text(encoding="utf-8"))

    def test_pinned_commit_and_files(self):
        commit = self.m["upstream"]["commit"]
        self.assertRegex(commit, r"^[0-9a-f]{40}$")
        self.assertEqual(
            [f["name"] for f in self.m["files"]],
            ["zh.tzf", "en-ru-uk.tzf", "tinylid.bin", "silero_vad.onnx"],
        )
        for f in self.m["files"]:
            self.assertTrue(f["url"].startswith("https://github.com/dkaraush/tinyasr/raw/" + commit + "/models/"), f["url"])
            self.assertTrue(f["url"].endswith(f["name"] + ".gz"))
            self.assertRegex(f["sha256"], r"^[0-9a-f]{64}$")
            self.assertRegex(f["gzSha256"], r"^[0-9a-f]{64}$")
            self.assertGreater(f["bytes"], f["gzBytes"] // 2)
            self.assertGreater(f["gzBytes"], 0)

    def test_cache_dir_is_git_ignored(self):
        ignore = (HERE.parent / ".gitignore").read_text(encoding="utf-8")
        rel = fetch.DEFAULT_CACHE.relative_to(HERE.parent).as_posix()
        self.assertTrue(re.search(r"^/?" + re.escape(rel) + r"/?$", ignore, re.M), rel)


if __name__ == "__main__":
    unittest.main()
