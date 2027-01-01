"""Check the JSON manifests offline, without building either app."""
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent


def load(name):
    with (ROOT / name).open(encoding="utf-8") as f:
        return json.load(f)


if __name__ == "__main__":
    package = load("package.json")
    if package.get("private") is not True or package.get("name") != "vibe-coding-buddy":
        raise SystemExit("package.json: expected a private vibe-coding-buddy package")
    scripts = package["scripts"]
    if not all(isinstance(scripts[key], str) and scripts[key].strip() for key in ("test", "typecheck")):
        raise SystemExit("package.json: expected test and typecheck commands")

    manifest = load("third_party/tinyasr/manifest.json")
    if not isinstance(manifest["upstream"], dict) or not isinstance(manifest["files"], list):
        raise SystemExit("manifest.json: expected an upstream object and a files array")
