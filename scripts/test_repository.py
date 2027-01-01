"""Offline checks for the public repository. Run with python -I scripts/test_repository.py."""
import re
import subprocess
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CACHE = "third_party/tinyasr/cache/"
MODEL_EXTENSIONS = (".tzf", ".onnx", ".tflite", ".safetensors", ".pt", ".pth", ".gguf")
LOCAL_PATH = re.compile(rb"[a-z]:[\\/]+(?:Users|Projects)[\\/]", re.I)


def git(*args):
    return subprocess.check_output(["git", *args], cwd=ROOT)


class RepositoryTest(unittest.TestCase):
    def test_apache_license(self):
        license_text = (ROOT / "LICENSE").read_text(encoding="utf-8")
        self.assertRegex(license_text, r"^\s*Apache License\s+Version 2\.0, January 2004\b")
        self.assertIn("http://www.apache.org/licenses/", license_text)
        self.assertIn("www.apache.org/licenses/LICENSE-2.0", license_text)

    def test_build_guide(self):
        readme = (ROOT / "README.md").read_text(encoding="utf-8")
        self.assertRegex(readme, r"\[[^\]]+\]\((?:\./)?docs/build\.md\)")
        self.assertTrue((ROOT / "docs/build.md").is_file())

    def test_gitignore(self):
        for path in (CACHE + "probe.bin", "probe.tzf", "probe.onnx"):
            rule = git("check-ignore", "--no-index", "-v", path)
            self.assertTrue(rule.startswith(b".gitignore:"), rule)
            self.assertFalse(rule.split(b":", 2)[2].startswith(b"!"), rule)

    def test_tracked_files(self):
        for name in git("ls-files", "-z").decode("utf-8").split("\0"):
            if not name:
                continue
            with self.subTest(path=name):
                lower = name.lower()
                model = lower.removesuffix(".gz")
                self.assertFalse(lower.startswith(CACHE), "tracked cache file")
                self.assertFalse(model.endswith(MODEL_EXTENSIONS) or Path(model).name == "tinylid.bin",
                                 "tracked model")
                data = (ROOT / name).read_bytes()
                if b"\0" not in data:
                    for number, line in enumerate(data.splitlines(), 1):
                        self.assertIsNone(LOCAL_PATH.search(line), f"local Windows path at {name}:{number}")


if __name__ == "__main__":
    unittest.main()
