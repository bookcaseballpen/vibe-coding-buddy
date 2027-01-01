import { expect, test } from "bun:test";
import { execFileSync } from "node:child_process";
import { existsSync, readFileSync, statSync } from "node:fs";
import { basename, join } from "node:path";

const root = join(import.meta.dir, "..");
const cache = "third_party/tinyasr/cache/";
const modelExtension = /\.(?:tzf|onnx|tflite|safetensors|pt|pth|gguf)$/;
// Match drive letters at a word boundary so URL schemes aren't mistaken for paths.
const localPath = /\b[a-z]:[\\/]+(?:Users|Projects|Work)[\\/]/i;

function git(...args: string[]) {
  return execFileSync("git", args, { cwd: root, encoding: "utf8" });
}

test("LICENSE contains Apache 2.0", () => {
  const license = readFileSync(join(root, "LICENSE"), "utf8");
  expect(license).toMatch(/^\s*Apache License\s+Version 2\.0, January 2004\b/);
  expect(license).toContain("http://www.apache.org/licenses/");
  expect(license).toContain("www.apache.org/licenses/LICENSE-2.0");
});

test("README links to the build guide", () => {
  const readme = readFileSync(join(root, "README.md"), "utf8");
  expect(readme).toMatch(/\[[^\]]+\]\((?:\.\/)?docs\/build\.md\)/);
  expect(statSync(join(root, "docs/build.md")).isFile()).toBe(true);
});

test("root .gitignore excludes the cache and model files", () => {
  for (const path of [cache + "probe.bin", "probe.tzf", "probe.onnx"]) {
    const rule = git("check-ignore", "--no-index", "-v", path);
    expect(rule).toMatch(/^\.gitignore:\d+:[^!]/);
  }
});

function isIgnored(path: string) {
  try {
    git("check-ignore", "--no-index", "-q", path);
    return true;
  } catch {
    return false; // exit status 1: not ignored
  }
}

test(".gitignore keeps native libraries and bench output out, but only where they are built", () => {
  for (const path of [
    "android/app/src/main/jniLibs/arm64-v8a/libtinyasr.so",
    "android/app/build/intermediates/libtinyasr_jni.so",
    "android/app/probe.a",
    "android/app/bench/out/run.jsonl",
    cache + "android/work/target/libtinyasr.so",
    cache + "android/work/target/libtinyasr.a",
  ]) {
    expect([path, isIgnored(path)]).toEqual([path, true]);
  }
  // A .so, .a or .jsonl elsewhere (test data, fixtures) is no longer hidden from git.
  for (const path of ["probe.so", "windows/probe.so", "tests/fixtures/probe.jsonl", "protocol/vectors.jsonl", "docs/probe.a"]) {
    expect([path, isIgnored(path)]).toEqual([path, false]);
  }
});

test("tracked files contain no models or local Windows paths", () => {
  for (const name of git("ls-files", "-z").split("\0")) {
    if (!name) continue;
    const lower = name.toLowerCase();
    const model = lower.replace(/\.gz$/, "");
    if (lower.startsWith(cache) || modelExtension.test(model) || basename(model) === "tinylid.bin") {
      throw new Error("Tracked model or cache file: " + name);
    }

    // Git still lists files deleted from the working tree before staging.
    const path = join(root, name);
    if (!existsSync(path)) continue;
    const data = readFileSync(path);
    if (data.includes(0)) continue;
    const lines = data.toString("utf8").split(/\r\n?|\n/);
    for (const [index, line] of lines.entries()) {
      if (localPath.test(line)) {
        throw new Error("Local Windows path at " + name + ":" + (index + 1));
      }
    }
  }
});

test("merge checks can discover Bun tests without a root package.json", () => {
  expect(existsSync(join(root, "package.json"))).toBe(false);
});

test("TinyASR manifest has an upstream object and a files array", () => {
  const manifest = JSON.parse(readFileSync(join(root, "third_party/tinyasr/manifest.json"), "utf8"));
  expect(manifest.upstream).toBeObject();
  expect(Array.isArray(manifest.upstream)).toBe(false);
  expect(Array.isArray(manifest.files)).toBe(true);
});
