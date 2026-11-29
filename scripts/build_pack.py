"""Build a deterministic zip of actual jars, verified before packaging."""
import argparse
from concurrent.futures import ThreadPoolExecutor
import hashlib
import json
from pathlib import Path
import tempfile
import urllib.request
import zipfile

from common import ROOT, REPO, modules, run
from jars import safe_filename, verify
from build_mod import build_module


def download(mod, cache):
    name = safe_filename(mod["filename"])
    path = cache / mod["sha512"]
    if path.exists():
        return name, verify(path.read_bytes(), mod["sha512"])
    if not mod["url"].startswith("https://cdn.modrinth.com/data/"):
        raise ValueError("Third-party downloads must use the Modrinth CDN")
    request = urllib.request.Request(mod["url"], headers={"User-Agent": REPO})
    with urllib.request.urlopen(request, timeout=120) as response:
        data = verify(response.read(), mod["sha512"])
    path.write_bytes(data)
    return name, data


def write_zip(output, entries):
    output.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(output, "w", zipfile.ZIP_DEFLATED, compresslevel=6) as archive:
        for name, data in sorted(entries.items()):
            info = zipfile.ZipInfo(name, date_time=(1980, 1, 1, 0, 0, 0))
            info.compress_type = zipfile.ZIP_DEFLATED
            info.external_attr = 0o100644 << 16
            archive.writestr(info, data)


def build(output, cache, build_custom=False, pack_version=None):
    config = json.loads((ROOT / "versions.json").read_text())
    if pack_version is not None:
        config["pack_version"] = pack_version
    cache.mkdir(parents=True, exist_ok=True)
    with ThreadPoolExecutor(max_workers=6) as pool:
        jars = list(pool.map(lambda mod: download(mod, cache), config["mods"]))
    custom = []
    for mod in modules():
        if not mod.get("include_in_pack", True):
            continue
        if build_custom:
            jar, checksum = build_module(mod)
            jars.append((safe_filename(jar.name), jar.read_bytes()))
            custom.append({"id": mod["id"], "tag": mod["tag"], "sha512": {jar.name: checksum}})
            continue
        with tempfile.TemporaryDirectory() as directory:
            run("gh", "release", "download", mod["tag"], "--repo", REPO,
                "--dir", directory, "--pattern", "*.jar", "--pattern", "checksums.json")
            checksums = json.loads((Path(directory) / "checksums.json").read_text())
            if len(checksums) != 1:
                raise ValueError("A mod release must contain exactly one runtime jar")
            for name, checksum in checksums.items():
                jars.append((safe_filename(name), verify((Path(directory) / name).read_bytes(), checksum)))
            custom.append({"id": mod["id"], "tag": mod["tag"], "sha512": checksums})
    entries = {}
    for name, data in jars:
        key = f"mods/{name}"
        if key in entries:
            raise ValueError(f"Duplicate jar: {name}")
        entries[key] = data
    for path in sorted((ROOT / "pack/overrides").rglob("*")):
        if not path.is_file() or path.name == ".gitkeep":
            continue
        key = path.relative_to(ROOT / "pack/overrides").as_posix()
        if path.is_symlink() or key.startswith("mods/") or key in entries:
            raise ValueError(f"Invalid override: {key}")
        entries[key] = path.read_bytes()
    config["custom_mods"] = custom
    config["source_commit"] = run("git", "rev-parse", "HEAD")
    entries["pack-manifest.json"] = (json.dumps(config, indent=2) + "\n").encode()
    entries["INSTALL.txt"] = (
        f"MC Technical Modpack\nMinecraft {config['minecraft']} / Fabric Loader {config['fabric_loader']} / Java {config['java']}+\n\n"
        "Create a matching Fabric instance, then extract this zip into its Minecraft directory.\n"
        "Use a fresh mods directory when upgrading. This is a client pack; it includes client-only mods.\n"
        "The loader and Minecraft are installed separately.\n\n"
        "Mod credits and exact versions: pack-manifest.json.\n"
        "Third-party mods retain their own licenses; see their project pages and jar contents.\n"
        + "\n".join(f"{m['name']}: https://modrinth.com/mod/{m['project_id']}" for m in config["mods"])
        + "\n").encode()
    write_zip(output, entries)
    digest = hashlib.sha512(output.read_bytes()).hexdigest()
    output.with_suffix(output.suffix + ".sha512").write_text(f"{digest}  {output.name}\n")
    print(f"Built {output}: {len(jars)} verified jars")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", type=Path, default=ROOT / "dist/mc-technical-modpack.zip")
    parser.add_argument("--cache", type=Path, default=ROOT / ".cache/jars")
    parser.add_argument("--build-custom", action="store_true", help="Build custom mods locally for PR previews")
    args = parser.parse_args()
    build(args.output, args.cache, args.build_custom)
