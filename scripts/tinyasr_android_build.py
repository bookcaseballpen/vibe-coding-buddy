#!/usr/bin/env python3
"""Build TinyASR for Android (arm64-v8a) from its pinned source with a pinned Rust, never installed (stdlib only).

Nothing goes into the system: no rustup, no PATH change. Rust (rustc and cargo for the x86_64 Windows host, the
aarch64-linux-android standard library) and TinyASR's source are downloaded once from fixed URLs, each checked
against the SHA-256 below before it is used, into the git-ignored cache third_party/tinyasr/cache/android/. The build
itself runs with `cargo --offline`: after one `fetch` with network, `build` works with none.

TinyASR (dkaraush/tinyasr) has no Cargo dependencies at the pinned commit ([dependencies] is empty and its Cargo.toml
is pinned by hash), so there is nothing to vendor: --offline needs nothing beyond the source. The linker is the
Android NDK's clang (API 29, the app's minSdk), run by rustc; the JNI glue (android/app/src/main/cpp/tinyasr_jni.c)
is compiled with the same clang. Both libraries are linked for 16 KiB pages (they also load on 4 KiB devices).

  python -I scripts/tinyasr_android_build.py fetch     download and check Rust and the TinyASR source (network)
  python -I scripts/tinyasr_android_build.py build     offline: build libtinyasr.so and libtinyasr_jni.so
  python -I scripts/tinyasr_android_build.py verify    offline: check the cache against the pins, build nothing
  python -I scripts/tinyasr_android_build.py           fetch, then build

Options: --cache-dir PATH, --out-dir PATH (default android/app/src/main/jniLibs/arm64-v8a), --ndk PATH (default
$ANDROID_NDK_HOME, else $ANDROID_HOME/ndk/<NDK_VERSION>). Exit code 0 on success, 1 on any mismatch or failure.
"""
import argparse
import hashlib
import os
import re
import shutil
import struct
import subprocess
import sys
import tarfile
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DEFAULT_CACHE = ROOT / "third_party" / "tinyasr" / "cache" / "android"
DEFAULT_OUT = ROOT / "android" / "app" / "src" / "main" / "jniLibs" / "arm64-v8a"
JNI_SOURCE = ROOT / "android" / "app" / "src" / "main" / "cpp" / "tinyasr_jni.c"
CHUNK = 1 << 20
TIMEOUT_S = 300

# ---- pins ----------------------------------------------------------------------------------------------------------

TINYASR_REPO = "dkaraush/tinyasr"
TINYASR_COMMIT = "c2e03f26442ab2e4b9e14c3919a85eede2f86d84"
TINYASR_RAW = f"https://raw.githubusercontent.com/{TINYASR_REPO}/{TINYASR_COMMIT}"

# The library's source at the commit (what Cargo.toml's `include` packs, without the README), by SHA-256.
TINYASR_SOURCES = {
    "Cargo.toml": "5dab821465c3c5bdbdbc9ec7b6738b77385054771b2f769d0b907feeba013507",
    "LICENSE": "cfc7749b96f63bd31c3c42b5c471bf756814053e847c10f3eb003417bc523d30",
    "include/tinyasr.h": "56637eb7785bbe79e38f97dc445ff47773f4f24ae1aa18bf379d1aec177962d5",
    "include/tinylid.h": "ec9f63396528f6cdd334b81620dc48c1bb9c0f6d0d1329cf3667b066a64d719b",
    "src/compat.rs": "614383a0ce7af31c866327faba418dab9911cd3c3124088af0a0e08b625fc3f0",
    "src/context.rs": "0532367a667e7239d198368f196b5be100102c4835544988f201de58a89ab531",
    "src/fbank.rs": "890d44a9b95c8713578043099470f6eb9c85f06bf65629a12eaba48e6a86b1f0",
    "src/ffi.rs": "353a6fa6b764f3860819cd976e811615df386f329b087ba0197a2d97574912ed",
    "src/file.rs": "5eda0b1b404576e085e2c12d82214f4dd0b97373c0f0c1d6054ef760a1ecc4ad",
    "src/kernels.rs": "4d47ec9d2dccd5a5d1a97a9d86f155604392ae9f19b8d9da357fb84e36f6e08b",
    "src/lib.rs": "ca2a8fb8882f19071f30cc39184c22e3e5949ce3cd04a2841529a6a7dfaeab08",
    "src/model.rs": "ad99b47f7e30680a27dff64a12d36dddd22c01a65fab979826830461de5bac96",
    "src/no_std_runtime.rs": "33009222938f7172063f71c39ee6827112b08f41ca6ffc5d94676c7a70f597e7",
    "src/onnx.rs": "0317d82b2f81170f25415414efe17d28d341ffe9150f78d665255a1a03ee0245",
    "src/par.rs": "3549556d97823388fa3270cc1620687265a1fd7fafe4bd8b07ff99a20d21c05c",
    "src/pool.rs": "9d4519d57b8d08dfcca6f54c05cb25c200ad59b3e8a228733bffa9c4e9926e24",
    "src/session.rs": "1a5e2778bfc1f4bb550ed55d8299c759e45f5fadb90a6ef24c5b940d302b3285",
    "src/text.rs": "2e4042106043cf88d0353242b1ae67ea4922e1cbea4c97b443ce86d08013f3d2",
    "src/tinypar.rs": "0ecdbedf6b90130b2c075ea3daa425decc0f2a87e8d0f306e78a644c487ea694",
    "src/vad.rs": "edc328e0feb44cade8e3d4678bd666413e79c427328815f5d825bde184d2a819",
    "src/zapformer.rs": "45c60a80cbef8e01ff36adfeca3df5edd9d924c8a241f7d2cc0a51a2526ca984",
    "src/lid/ffi.rs": "868efbf536ffe2bff50483eb9671a2dc0aaf35f7629926f7d1f97ab9db9b897a",
    "src/lid/gemm.rs": "96caced11bfc060be46114b151ea1289dd1b60891a49ff1754cfcb9ff3d8ccfa",
    "src/lid/mod.rs": "be8a8d08ce817d1617fa7d07f7d119a3efdf839cd8177856f458269746d00934",
}

# Rust 1.101.0 stable, from https://static.rust-lang.org/dist/2026-12-24/channel-rust-stable.toml (that manifest's
# own sha256 is b750ac42a1da37e4f7cb272b27926dccfd7832a5c502ec5706a4bb9c6e1f441f); the values are its xz_hash.
# The gnullvm host needs no MSVC, and TinyASR has no build script or proc macro, so nothing is linked for the host.
RUST_VERSION = "1.101.0"
RUST_DATE = "2026-12-24"
RUST_HOST = "x86_64-pc-windows-gnullvm"
ANDROID_TARGET = "aarch64-linux-android"
RUST_COMPONENTS = [
    # (package, triple, folder inside the tarball, xz sha256)
    ("rustc", RUST_HOST, "rustc", "d559b91431082b8a85b37962b3d21c65cc61ae06408ada69f8d1bd9ca75efc7f"),
    ("cargo", RUST_HOST, "cargo", "68b1137b0fb4af8e3f59e3b04c70a2a399cba65d22f3876b5b0af47c59e10c86"),
    ("rust-std", ANDROID_TARGET, f"rust-std-{ANDROID_TARGET}", "6ab270a5352bf2eeeda50cb0071251e311f9c53f44614b13e85c91e1b55bef71"),
]

NDK_VERSION = "28.2.13676358"
ANDROID_API = 29
PAGE_SIZE = 16384
LIB = "libtinyasr.so"
JNI_LIB = "libtinyasr_jni.so"
# What the pins above build libtinyasr.so into, byte for byte: two builds from different folders gave this. A build
# with other bytes refuses. Change it only with one of the pins, after two matching builds. (The JNI glue is this
# repository's own source and changes with it: its hash is printed, not pinned.)
LIB_SHA256 = "2f97de5e2f829ba29beaa99a1edb4feabccfb73033e5d3bb23e15438b0ce8c72"


def rust_tarball(package, triple):
    return f"{package}-{RUST_VERSION}-{triple}"


def rust_url(package, triple):
    return f"https://static.rust-lang.org/dist/{RUST_DATE}/{rust_tarball(package, triple)}.tar.xz"


def downloads():
    """Every URL the fetch step reads, with its SHA-256 (the benchmark doc and the README list these)."""
    items = [(rust_url(p, t), sha) for p, t, _, sha in RUST_COMPONENTS]
    items += [(f"{TINYASR_RAW}/{f}", sha) for f, sha in TINYASR_SOURCES.items()]
    return items


# ---- helpers -------------------------------------------------------------------------------------------------------

class BuildError(Exception):
    pass


def sha256_bytes(data):
    return hashlib.sha256(data).hexdigest()


def sha256_file(path):
    digest = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(CHUNK), b""):
            digest.update(chunk)
    return digest.hexdigest()


def fetch_url(url):
    with urllib.request.urlopen(url, timeout=TIMEOUT_S) as resp:
        return resp.read()


def fetch_checked(url, sha256, get=fetch_url):
    """The bytes of `url`, only when they match `sha256`."""
    print(f"downloading {url}")
    data = get(url)
    actual = sha256_bytes(data)
    if actual != sha256:
        raise BuildError(f"{url}: sha256 {actual}, expected {sha256}. Not using it.")
    return data


def fresh(path):
    shutil.rmtree(path, ignore_errors=True)
    path.mkdir(parents=True)
    return path


def unpack_component(archive, prefix, dest):
    """
    Unpacks the files under `prefix/` of a Rust component tarball into `dest`, merging (what its install.sh does).
    Only plain files and folders with relative names; anything else (a link, `..`, an absolute name) refuses.
    """
    count = 0
    with tarfile.open(archive, "r:xz") as tar:
        for m in tar:
            parts = m.name.split("/")
            if m.name.startswith("/") or ".." in parts or ":" in m.name or not (m.isfile() or m.isdir()):
                raise BuildError(f"{archive.name}: unexpected entry {m.name!r}")
            if parts[:len(prefix)] != prefix or len(parts) == len(prefix):
                continue
            target = dest.joinpath(*parts[len(prefix):])
            if m.isdir():
                target.mkdir(parents=True, exist_ok=True)
                continue
            target.parent.mkdir(parents=True, exist_ok=True)
            with tar.extractfile(m) as src, open(target, "wb") as out:
                shutil.copyfileobj(src, out, CHUNK)
            count += 1
    if count == 0:
        raise BuildError(f"{archive.name}: nothing under {'/'.join(prefix)}/")


def long_path(path):
    """On Windows, the extended-length form of a folder: rustc's tarball has paths past the 260-character limit."""
    path = Path(os.path.abspath(path))
    return Path("\\\\?\\" + str(path)) if os.name == "nt" and not str(path).startswith("\\\\") else path


def rust_dir(cache):
    return cache / f"rust-{RUST_VERSION}"


def download_dir(cache):
    return cache / "downloads"


def source_dir(cache):
    return cache / f"tinyasr-src-{TINYASR_COMMIT[:12]}"


def rust_ok(cache):
    d = rust_dir(cache)
    stamp = d / "components.sha256"
    want = "".join(f"{sha}  {rust_tarball(p, t)}.tar.xz\n" for p, t, _, sha in RUST_COMPONENTS)
    return stamp.is_file() and stamp.read_text(encoding="utf-8") == want and (d / "bin" / "rustc.exe").is_file()


def source_problems(cache):
    d = source_dir(cache)
    problems = []
    for name, sha in TINYASR_SOURCES.items():
        path = d / name
        if not path.is_file():
            problems.append(f"tinyasr {name}: missing")
        elif sha256_file(path) != sha:
            problems.append(f"tinyasr {name}: sha256 {sha256_file(path)}, expected {sha}")
    return problems


# ---- fetch ---------------------------------------------------------------------------------------------------------

def fetch_rust(cache, get=fetch_url):
    if rust_ok(cache):
        print(f"ok  Rust {RUST_VERSION} ({RUST_HOST} + {ANDROID_TARGET} std)")
        return
    final = long_path(rust_dir(cache))
    partial = fresh(final.with_name(final.name + ".partial"))
    downloads_dir = download_dir(cache)
    downloads_dir.mkdir(parents=True, exist_ok=True)
    try:
        for package, triple, folder, sha in RUST_COMPONENTS:
            # A checked archive is kept, so a failed unpack doesn't download it again; it is checked again on use.
            archive = downloads_dir / f"{rust_tarball(package, triple)}.tar.xz"
            if not archive.is_file() or sha256_file(archive) != sha:
                data = fetch_checked(rust_url(package, triple), sha, get)
                archive.write_bytes(data)
            unpack_component(archive, [rust_tarball(package, triple), folder], partial)
        if not (partial / "bin" / "rustc.exe").is_file():
            raise BuildError(f"rustc.exe is missing from Rust {RUST_VERSION}.")
        (partial / "components.sha256").write_text(
            "".join(f"{sha}  {rust_tarball(p, t)}.tar.xz\n" for p, t, _, sha in RUST_COMPONENTS), encoding="utf-8")
        shutil.rmtree(final, ignore_errors=True)
        partial.rename(final)
    finally:
        shutil.rmtree(partial, ignore_errors=True)
    print(f"ok  Rust {RUST_VERSION} -> {final}")


def fetch_source(cache, get=fetch_url):
    if not source_problems(cache):
        print(f"ok  TinyASR source {TINYASR_COMMIT[:12]} ({len(TINYASR_SOURCES)} files)")
        return
    final = source_dir(cache)
    partial = fresh(final.with_name(final.name + ".partial"))
    try:
        for name, sha in TINYASR_SOURCES.items():
            data = fetch_checked(f"{TINYASR_RAW}/{name}", sha, get)
            (partial / name).parent.mkdir(parents=True, exist_ok=True)
            (partial / name).write_bytes(data)
        shutil.rmtree(final, ignore_errors=True)
        partial.rename(final)
    finally:
        shutil.rmtree(partial, ignore_errors=True)
    print(f"ok  TinyASR source {TINYASR_COMMIT[:12]} -> {final}")


# ---- build ---------------------------------------------------------------------------------------------------------

def find_ndk(explicit=None):
    candidates = [explicit] if explicit else [
        os.environ.get("ANDROID_NDK_HOME"),
        os.path.join(os.environ["ANDROID_HOME"], "ndk", NDK_VERSION) if os.environ.get("ANDROID_HOME") else None,
        os.path.join(os.environ["ANDROID_SDK_ROOT"], "ndk", NDK_VERSION) if os.environ.get("ANDROID_SDK_ROOT") else None,
    ]
    for c in candidates:
        if not c:
            continue
        props = Path(c) / "source.properties"
        if props.is_file():
            m = re.search(r"^Pkg\.Revision\s*=\s*(\S+)", props.read_text(encoding="utf-8"), re.M)
            if not m or m.group(1) != NDK_VERSION:
                raise BuildError(f"NDK at {c} is {m.group(1) if m else 'unknown'}, expected {NDK_VERSION}.")
            return Path(c)
    raise BuildError(f"Android NDK {NDK_VERSION} not found: set ANDROID_HOME (with ndk/{NDK_VERSION}) or pass --ndk.")


def ndk_clang(ndk):
    host = "windows-x86_64" if os.name == "nt" else ("darwin-x86_64" if sys.platform == "darwin" else "linux-x86_64")
    exe = ndk / "toolchains" / "llvm" / "prebuilt" / host / "bin" / ("clang.exe" if os.name == "nt" else "clang")
    if not exe.is_file():
        raise BuildError(f"clang is missing from the NDK: {exe}")
    return exe


def clean_env():
    """The build's environment without anything a developer's own Rust setup would add (rustup's toolchain, flags)."""
    return {k: v for k, v in os.environ.items() if not re.match(r"^(RUSTUP_|RUSTC|RUSTFLAGS|CARGO_|RUSTDOC)", k, re.I)}


def rustflags(src):
    """Linker and path flags: API 29 clang target, 16 KiB pages, a fixed soname and no build-folder paths in the .so."""
    return [
        f"-Clink-arg=--target={ANDROID_TARGET}{ANDROID_API}",
        f"-Clink-arg=-Wl,-z,max-page-size={PAGE_SIZE}",
        f"-Clink-arg=-Wl,-soname,{LIB}",
        "-Clink-arg=-Wl,--build-id=sha1",
        f"--remap-path-prefix={src}=tinyasr",
    ]


def cargo_command(cargo):
    """The C API as a shared library, release profile (Cargo.toml's: opt-level 3, thin LTO, panic = abort), no network."""
    return [str(cargo), "rustc", "--offline", "--release", "--features", "c-api", "--crate-type", "cdylib",
            "--target", ANDROID_TARGET]


def clang_jni_command(clang, include, lib_dir, out):
    return [str(clang), f"--target={ANDROID_TARGET}{ANDROID_API}", "-shared", "-fPIC", "-O2", "-Wall", "-Wextra",
            "-Werror", "-std=c11", "-I", str(include), str(JNI_SOURCE), "-o", str(out), "-L", str(lib_dir),
            "-ltinyasr", f"-Wl,-z,max-page-size={PAGE_SIZE}", f"-Wl,-soname,{JNI_LIB}", "-Wl,--build-id=sha1",
            "-s", f"-ffile-prefix-map={JNI_SOURCE.parent}=jni"]


def elf_load_alignments(path):
    """The p_align of every PT_LOAD segment of a 64-bit little-endian ELF (the 16 KiB page check)."""
    data = Path(path).read_bytes()
    if data[:4] != b"\x7fELF" or data[4] != 2 or data[5] != 1:
        raise BuildError(f"{path} is not a 64-bit little-endian ELF.")
    machine = struct.unpack_from("<H", data, 18)[0]
    if machine != 183:  # EM_AARCH64
        raise BuildError(f"{path} is for ELF machine {machine}, not aarch64.")
    phoff = struct.unpack_from("<Q", data, 32)[0]
    phentsize, phnum = struct.unpack_from("<HH", data, 54)
    aligns = []
    for i in range(phnum):
        off = phoff + i * phentsize
        p_type = struct.unpack_from("<I", data, off)[0]
        if p_type == 1:  # PT_LOAD
            aligns.append(struct.unpack_from("<Q", data, off + 48)[0])
    return aligns


def check_elf(path):
    aligns = elf_load_alignments(path)
    if not aligns or any(a < PAGE_SIZE for a in aligns):
        raise BuildError(f"{path}: LOAD segments aligned {aligns}, need at least {PAGE_SIZE} (16 KiB pages).")


def run(cmd, cwd, env):
    print("+ " + " ".join(cmd))
    p = subprocess.run(cmd, cwd=cwd, env=env)
    if p.returncode != 0:
        raise BuildError(f"{Path(cmd[0]).name} failed (exit {p.returncode}).")


def build(cache, out, ndk, lib_sha256=LIB_SHA256):
    problems = source_problems(cache)
    if not rust_ok(cache):
        problems.append(f"Rust {RUST_VERSION} is not in the cache")
    if problems:
        raise BuildError("run `fetch` first (with network): " + "; ".join(problems))
    clang = ndk_clang(ndk)
    rust = rust_dir(cache)
    work = fresh(cache / "work")
    # cargo writes Cargo.lock and target/ next to the source: a copy keeps the cached source as fetched.
    src = work / "src"
    shutil.copytree(source_dir(cache), src)
    env = clean_env()
    env.update({
        "CARGO_HOME": str(cache / "cargo-home"),
        "CARGO_TARGET_DIR": str(work / "target"),
        "RUSTC": str(rust / "bin" / "rustc.exe"),
        "CARGO_INCREMENTAL": "0",
        "CARGO_PROFILE_RELEASE_STRIP": "symbols",
        f"CARGO_TARGET_{ANDROID_TARGET.upper().replace('-', '_')}_LINKER": str(clang),
        "CARGO_ENCODED_RUSTFLAGS": "\x1f".join(rustflags(src)),
    })
    print(f"building {LIB} ({TINYASR_COMMIT[:12]}) with Rust {RUST_VERSION}, NDK {NDK_VERSION} clang, API {ANDROID_API}")
    run(cargo_command(rust / "bin" / "cargo.exe"), src, env)
    built = work / "target" / ANDROID_TARGET / "release" / LIB
    if not built.is_file():
        raise BuildError(f"cargo didn't produce {built}")
    check_elf(built)
    if sha256_file(built) != lib_sha256:
        raise BuildError(f"the built {LIB} has sha256 {sha256_file(built)}, not the pinned build {lib_sha256}. Not using it.")
    jni = work / JNI_LIB
    run(clang_jni_command(clang, src / "include", built.parent, jni), work, env)
    check_elf(jni)
    out.mkdir(parents=True, exist_ok=True)
    for f in (built, jni):
        shutil.copy2(f, out / f.name)
        print(f"ok  {f.name}  {f.stat().st_size} bytes  sha256 {sha256_file(f)}")
    shutil.rmtree(work, ignore_errors=True)
    print(f"-> {out}")


# ---- main ----------------------------------------------------------------------------------------------------------

def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("step", nargs="?", choices=["fetch", "build", "verify", "all"], default="all")
    ap.add_argument("--cache-dir", type=Path, default=DEFAULT_CACHE)
    ap.add_argument("--out-dir", type=Path, default=DEFAULT_OUT)
    ap.add_argument("--ndk", default=None)
    args = ap.parse_args(argv)
    try:
        args.cache_dir.mkdir(parents=True, exist_ok=True)
        if args.step == "verify":
            problems = source_problems(args.cache_dir)
            if not rust_ok(args.cache_dir):
                problems.append(f"Rust {RUST_VERSION}: missing or not the pinned components")
            if problems:
                raise BuildError("; ".join(problems))
            print("cache matches the pins")
            return 0
        if args.step in ("fetch", "all"):
            fetch_rust(args.cache_dir)
            fetch_source(args.cache_dir)
        if args.step in ("build", "all"):
            build(args.cache_dir, args.out_dir, find_ndk(args.ndk))
        return 0
    except BuildError as e:
        print(f"FAILED: {e}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
