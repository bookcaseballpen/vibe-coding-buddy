import { expect, test } from "bun:test";
import { spawnSync } from "node:child_process";
import { join } from "node:path";

const python = [["python"], ["py", "-3"], ["python3"]].find(([command, ...args]) => {
  if (!Bun.which(command)) return false;
  const probe = spawnSync(command, [...args, "-I", "-c", "import sys; sys.exit(sys.version_info.major != 3)"]);
  return probe.status === 0;
});

if (python) {
  test("TinyASR Android build script: pins, checks and unpacking work offline", () => {
    const [command, ...args] = python;
    const result = spawnSync(command, [...args, "-I", "scripts/test_tinyasr_android_build.py"], {
      cwd: join(import.meta.dir, ".."),
      stdio: "inherit",
    });
    if (result.error) throw result.error;
    expect(result.status).toBe(0);
  });
} else {
  const reason = "TinyASR Android build tests skipped: no Python 3 found (tried python, py -3, python3)";
  console.warn(reason);
  test.skip(reason, () => {});
}
