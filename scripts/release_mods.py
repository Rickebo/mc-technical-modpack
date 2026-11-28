"""Publish changed modules; emit a handoff for the pack workflow."""
import json
import os

from common import ROOT, modules, release_exists, run, publish
from build_mod import build_module
from release_notes import notes


def pack_changed(before):
    if not before or set(before) == {"0"}:
        return True
    paths = run("git", "diff", "--name-only", before, "HEAD").splitlines()
    return any(p == "versions.json" or p.startswith(("pack/", "mods/", "scripts/", ".github/workflows/"))
               for p in paths)


def release():
    released = []
    registered = modules()
    config = json.loads((ROOT / "versions.json").read_text())
    for mod in registered:
        if release_exists(mod["tag"]):
            continue
        jar, checksum = build_module(mod)
        directory = ROOT / ".release" / mod["id"]
        directory.mkdir(parents=True, exist_ok=True)
        checksums = directory / "checksums.json"
        checksums.write_text(json.dumps({jar.name: checksum}, indent=2) + "\n")
        publish(mod["tag"], [jar, checksums], f"{mod['id']} {mod['release_version']}",
                notes(config, [m for m in registered if m.get("include_in_pack", True) or m["id"] == mod["id"]],
                      f"mod/{mod['id']}/", path=f"mods/{mod['id']}"))
        released.append(mod["tag"])
    handoff = {"sha": run("git", "rev-parse", "HEAD"), "released": released,
               "pack_needed": bool(released) or pack_changed(os.environ.get("BEFORE_SHA"))}
    (ROOT / ".release").mkdir(exist_ok=True)
    (ROOT / ".release/handoff.json").write_text(json.dumps(handoff, indent=2) + "\n")
    print(json.dumps(handoff))


if __name__ == "__main__":
    release()
