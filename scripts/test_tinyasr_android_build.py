"""Tests for tinyasr_android_build.py. Offline: downloads come from a fake getter, archives and ELF files are made here.

Run from the repo root:  python -I scripts/test_tinyasr_android_build.py
"""
import hashlib
import importlib.util
import io
import json
import re
import struct
import subprocess
import tarfile
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from io import StringIO
from pathlib import Path
from unittest import mock

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
spec = importlib.util.spec_from_file_location("tinyasr_android_build", HERE / "tinyasr_android_build.py")
b = importlib.util.module_from_spec(spec)
spec.loader.exec_module(b)


def sha(data):
    return hashlib.sha256(data).hexdigest()


def tar_xz(entries):
    """A .tar.xz in memory: entries are (name, bytes) for files, (name, None) for folders, (name, "->x") for links."""
    buf = io.BytesIO()
    with tarfile.open(fileobj=buf, mode="w:xz") as tar:
        for name, data in entries:
            info = tarfile.TarInfo(name)
            if data is None:
                info.type = tarfile.DIRTYPE
                tar.addfile(info)
            elif isinstance(data, str):
                info.type = tarfile.SYMTYPE
                info.linkname = data[2:]
                tar.addfile(info)
            else:
                info.size = len(data)
                tar.addfile(info, io.BytesIO(data))
    return buf.getvalue()


def elf(aligns, machine=183):
    """A 64-bit little-endian ELF header plus one PT_LOAD program header per alignment."""
    phoff, phentsize = 64, 56
    header = bytearray(64)
    header[0:4] = b"\x7fELF"
    header[4], header[5] = 2, 1
    struct.pack_into("<H", header, 18, machine)
    struct.pack_into("<Q", header, 32, phoff)
    struct.pack_into("<HH", header, 54, phentsize, len(aligns))
    phs = bytearray()
    for a in aligns:
        ph = bytearray(phentsize)
        struct.pack_into("<I", ph, 0, 1)
        struct.pack_into("<Q", ph, 48, a)
        phs += ph
    return bytes(header + phs)


class PinsTest(unittest.TestCase):
    def test_commit_matches_the_model_manifest(self):
        manifest = json.loads((ROOT / "third_party/tinyasr/manifest.json").read_text(encoding="utf-8"))
        self.assertEqual(b.TINYASR_COMMIT, manifest["upstream"]["commit"])
        self.assertRegex(b.TINYASR_COMMIT, r"^[0-9a-f]{40}$")

    def test_every_download_is_https_with_a_sha256(self):
        items = b.downloads()
        self.assertEqual(len(items), len(b.RUST_COMPONENTS) + len(b.TINYASR_SOURCES))
        for url, digest in items:
            self.assertTrue(url.startswith("https://"), url)
            self.assertRegex(digest, r"^[0-9a-f]{64}$")
        self.assertRegex(b.LIB_SHA256, r"^[0-9a-f]{64}$")
        self.assertIn(f"https://static.rust-lang.org/dist/{b.RUST_DATE}/rust-std-{b.RUST_VERSION}-aarch64-linux-android.tar.xz",
                      [u for u, _ in items])

    def test_cargo_runs_offline_for_android_with_the_c_api(self):
        cmd = b.cargo_command("cargo")
        for arg in ("--offline", "--release", "c-api", "cdylib", "aarch64-linux-android"):
            self.assertIn(arg, cmd)
        flags = b.rustflags(Path("src"))
        self.assertIn("-Clink-arg=--target=aarch64-linux-android29", flags)
        self.assertIn("-Clink-arg=-Wl,-z,max-page-size=16384", flags)

    def test_clean_env_drops_a_developers_rust_settings(self):
        env = {"PATH": "x", "RUSTFLAGS": "-Cbad", "CARGO_HOME": "h", "RUSTUP_TOOLCHAIN": "nightly", "RUSTC_WRAPPER": "w"}
        with mock.patch.dict(b.os.environ, env, clear=True):
            self.assertEqual(b.clean_env(), {"PATH": "x"})

    def test_jni_functions_match_the_kotlin_externals(self):
        c = (ROOT / "android/app/src/main/cpp/tinyasr_jni.c").read_text(encoding="utf-8")
        kt = (ROOT / "android/app/src/main/kotlin/io/github/bookcaseballpen/vibecodingbuddy/asr/TinyAsrNative.kt").read_text(encoding="utf-8")
        self.assertEqual(sorted(re.findall(r"JNICALL FN\((\w+)\)", c)), sorted(re.findall(r"external fun (\w+)\(", kt)))
        self.assertIn("Java_io_github_bookcaseballpen_vibecodingbuddy_asr_TinyAsrNative_", c)

    def test_outputs_and_cache_are_git_ignored(self):
        for path in ("android/app/src/main/jniLibs/arm64-v8a/libtinyasr.so", "third_party/tinyasr/cache/android/x",
                     "android/app/src/main/jniLibs/arm64-v8a/libtinyasr_jni.so"):
            p = subprocess.run(["git", "check-ignore", "--no-index", "-q", path], cwd=ROOT)
            self.assertEqual(p.returncode, 0, path)


class FetchTest(unittest.TestCase):
    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.cache = Path(self._tmp.name) / "cache"
        self.cache.mkdir()

    def tearDown(self):
        self._tmp.cleanup()

    def quiet(self, fn, *args):
        with redirect_stdout(StringIO()), redirect_stderr(StringIO()):
            return fn(*args)

    def test_a_download_with_other_bytes_is_refused(self):
        with self.assertRaises(b.BuildError):
            self.quiet(b.fetch_checked, "https://example.invalid/x", sha(b"good"), lambda url: b"evil")
        self.assertEqual(self.quiet(b.fetch_checked, "https://example.invalid/x", sha(b"good"), lambda url: b"good"), b"good")

    def test_source_is_fetched_checked_and_a_tampered_file_is_found(self):
        files = {"Cargo.toml": b"[package]\n", "src/lib.rs": b"// lib\n"}
        with mock.patch.object(b, "TINYASR_SOURCES", {k: sha(v) for k, v in files.items()}):
            got = []

            def get(url):
                got.append(url)
                return files[url.split(b.TINYASR_COMMIT + "/", 1)[1]]

            self.quiet(b.fetch_source, self.cache, get)
            self.assertEqual(b.source_problems(self.cache), [])
            self.assertEqual(len(got), 2)
            self.quiet(b.fetch_source, self.cache, get)  # already there: nothing downloaded again
            self.assertEqual(len(got), 2)
            (b.source_dir(self.cache) / "src/lib.rs").write_bytes(b"// changed\n")
            self.assertEqual(len(b.source_problems(self.cache)), 1)
            with self.assertRaises(b.BuildError):  # a fetch with the wrong bytes leaves nothing half-made
                self.quiet(b.fetch_source, self.cache, lambda url: b"evil")
            self.assertFalse(b.source_dir(self.cache).with_name(b.source_dir(self.cache).name + ".partial").exists())

    def test_rust_components_are_checked_and_merged(self):
        host = tar_xz([("rustc-1.101.0-x86_64-pc-windows-gnullvm/rustc/bin/rustc.exe", b"rustc"),
                       ("rustc-1.101.0-x86_64-pc-windows-gnullvm/install.sh", b"#!")])
        cargo = tar_xz([("cargo-1.101.0-x86_64-pc-windows-gnullvm/cargo/bin/cargo.exe", b"cargo")])
        std = tar_xz([("rust-std-1.101.0-aarch64-linux-android/rust-std-aarch64-linux-android/lib/rustlib/x", None),
                      ("rust-std-1.101.0-aarch64-linux-android/rust-std-aarch64-linux-android/lib/rustlib/x/std.rlib", b"std")])
        served = {"rustc": host, "cargo": cargo, "rust-std": std}
        comps = [(p, t, f, sha(served[p])) for p, t, f, _ in b.RUST_COMPONENTS]
        with mock.patch.object(b, "RUST_COMPONENTS", comps):
            self.quiet(b.fetch_rust, self.cache, lambda url: served[url.rsplit("/", 1)[1].split("-1.101.0")[0]])
            d = b.rust_dir(self.cache)
            self.assertEqual((d / "bin" / "rustc.exe").read_bytes(), b"rustc")
            self.assertEqual((d / "bin" / "cargo.exe").read_bytes(), b"cargo")
            self.assertEqual((d / "lib/rustlib/x/std.rlib").read_bytes(), b"std")
            self.assertFalse((d / "install.sh").exists())
            self.assertTrue(b.rust_ok(self.cache))
        self.assertFalse(b.rust_ok(self.cache))  # the real pins aren't what this cache holds

    def test_unpack_refuses_links_and_parent_paths(self):
        for bad in ([("p/c/../../evil", b"x")], [("p/c/link", "->/etc/passwd")], [("/abs/c/x", b"x")]):
            archive = Path(self._tmp.name) / "bad.tar.xz"
            archive.write_bytes(tar_xz(bad))
            with self.assertRaises(b.BuildError):
                b.unpack_component(archive, ["p", "c"], Path(self._tmp.name) / "out")

    def test_build_without_a_fetched_cache_says_to_fetch(self):
        with self.assertRaises(b.BuildError) as e:
            b.build(self.cache, self.cache / "out", Path("no-ndk"))
        self.assertIn("fetch", str(e.exception))


class ElfAndNdkTest(unittest.TestCase):
    def test_load_segments_need_16k_alignment(self):
        with tempfile.TemporaryDirectory() as tmp:
            f = Path(tmp) / "lib.so"
            f.write_bytes(elf([16384, 16384]))
            b.check_elf(f)
            self.assertEqual(b.elf_load_alignments(f), [16384, 16384])
            f.write_bytes(elf([16384, 4096]))
            with self.assertRaises(b.BuildError):
                b.check_elf(f)
            f.write_bytes(elf([16384], machine=62))  # x86-64
            with self.assertRaises(b.BuildError):
                b.check_elf(f)

    def test_ndk_must_be_the_pinned_version(self):
        with tempfile.TemporaryDirectory() as tmp:
            (Path(tmp) / "source.properties").write_text("Pkg.Revision = 27.0.1\n", encoding="utf-8")
            with self.assertRaises(b.BuildError):
                b.find_ndk(tmp)
            (Path(tmp) / "source.properties").write_text(f"Pkg.Desc = Android NDK\nPkg.Revision = {b.NDK_VERSION}\n", encoding="utf-8")
            self.assertEqual(b.find_ndk(tmp), Path(tmp))


if __name__ == "__main__":
    unittest.main()
