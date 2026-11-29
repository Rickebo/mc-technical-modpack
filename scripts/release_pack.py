"""Idempotent publication of the pack for the checked-out source commit."""
import json
import zipfile
from common import ROOT, modules, release_exists, run, publish
from build_pack import build
from release_notes import notes
from pack_version import (is_ancestor, next_pack_version, pack_tag_for_source,
                          stable_versions, superseding_pack_tag)


def release():
    config = json.loads((ROOT / "versions.json").read_text())
    # A workflow_run can queue behind another release; refresh tags before choosing a version.
    run("git", "fetch", "--tags", "origin")
    sha = run("git", "rev-parse", "HEAD")
    source_tag = pack_tag_for_source(ROOT, sha)
    if source_tag:
        version = source_tag.removeprefix("pack/v").split("-", 1)[0]
        tag = source_tag
        if release_exists(tag):
            print(f"Already published: {tag}")
            return
        if "-" in source_tag:
            raise ValueError(f"Legacy pack tag exists without a published release: {source_tag}")
        # Resume an interrupted semantic release with the tag already pushed.
    else:
        superseding = superseding_pack_tag(ROOT, sha)
        if superseding:
            print(f"Skipping superseded source {sha[:12]}; {superseding} already includes it.")
            return
        version = next_pack_version(ROOT, sha, config["pack_version"])
        version_tuple = tuple(map(int, version.split(".")))
        tag = f"pack/v{version}"
        existing = {tag_name: tag_sha for _, tag_name, tag_sha in stable_versions(ROOT)}
        if tag in existing:
            if is_ancestor(ROOT, sha, existing[tag]):
                print(f"Skipping superseded source {sha[:12]}; {tag} already includes it.")
                return
            raise ValueError(f"Pack version {version} is already assigned to another source commit")
        published = stable_versions(ROOT)
        if published and version_tuple <= max(item[0] for item in published):
            raise ValueError(f"Calculated pack version {version} does not advance the latest published version")
    # No floating latest-mod selection: every custom jar is tied to this Git tree.
    for mod in modules():
        if mod.get("include_in_pack", True) and not release_exists(mod["tag"]):
            raise ValueError(f"Required mod release is not published: {mod['tag']}")
    output = ROOT / "dist" / f"mc-technical-modpack-{version}-{sha[:12]}.zip"
    build(output, ROOT / ".cache/jars", pack_version=version)
    with zipfile.ZipFile(output) as archive:
        manifest = json.loads(archive.read("pack-manifest.json"))
    publish(tag, [output, output.with_suffix(".zip.sha512")],
            f"Modpack {version} ({sha[:12]})",
            notes(config, manifest["custom_mods"], "pack/"),
            latest=True)


if __name__ == "__main__":
    release()
