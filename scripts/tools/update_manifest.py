#!/usr/bin/env python3
"""Recompute the sha256 of every script listed in scripts/manifest.json. Run after editing a .js file."""
import hashlib, json, pathlib

root = pathlib.Path(__file__).resolve().parent.parent
path = root / "manifest.json"
manifest = json.loads(path.read_text())
for h in manifest["handlers"]:
    digest = hashlib.sha256((root / h["file"]).read_bytes()).hexdigest()
    if h.get("sha256") != digest:
        h["sha256"] = digest
        h["version"] = int(h.get("version", 0)) + 1
        print(f"updated {h['id']} -> v{h['version']}")
path.write_text(json.dumps(manifest, indent=2) + "\n")
