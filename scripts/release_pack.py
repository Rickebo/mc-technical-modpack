"""Idempotent publication of the pack for the checked-out source commit."""
import json
from common import ROOT, modules, release_exists, run, publish
from build_pack import build


def release():
    config = json.loads((ROOT / "versions.json").read_text())
    sha = run("git", "rev-parse", "HEAD")
    tag = f"pack/v{config['pack_version']}-{sha[:12]}"
    if release_exists(tag):
        print(f"Already published: {tag}")
        return
    # No floating latest-mod selection: every custom jar is tied to this Git tree.
    for mod in modules():
        if mod.get("include_in_pack", True) and not release_exists(mod["tag"]):
            raise ValueError(f"Required mod release is not published: {mod['tag']}")
    output = ROOT / "dist" / f"mc-technical-modpack-{config['pack_version']}-{sha[:12]}.zip"
    build(output, ROOT / ".cache/jars")
    publish(tag, [output, output.with_suffix(".zip.sha512")],
            f"Modpack {config['pack_version']} ({sha[:12]})",
            f"Minecraft {config['minecraft']}; Fabric Loader {config['fabric_loader']}; Java {config['java']}+.\n\nExtract the zip into a matching Fabric instance. Exact versions and source commit are in pack-manifest.json.",
            latest=True)


if __name__ == "__main__":
    release()
