#!/usr/bin/env python3
"""Install a released modpack into a selected Prism Launcher instance."""
from __future__ import annotations

import hashlib
import io
import json
import os
from pathlib import Path, PurePosixPath
import re
import shutil
import stat
import sys
import tempfile
import urllib.error
import urllib.request
from urllib.parse import urlsplit
import uuid
import zipfile

REPO = "Rickebo/mc-technical-modpack"
RELEASE_API = f"https://api.github.com/repos/{REPO}/releases/latest"
MAX_DOWNLOAD = 1024 * 1024 * 1024
MAX_ENTRIES = 10_000
ID_PATTERN = re.compile(r"^[a-z0-9_.-]+$")


def request(url: str, limit: int) -> bytes:
    headers = {"User-Agent": REPO, "Accept": "application/vnd.github+json"}
    token = os.environ.get("GH_TOKEN") or os.environ.get("GITHUB_TOKEN")
    if token and urlsplit(url).hostname == "api.github.com":
        headers["Authorization"] = f"Bearer {token}"
    with urllib.request.urlopen(urllib.request.Request(url, headers=headers), timeout=120) as response:
        data = response.read(limit + 1)
    if len(data) > limit:
        raise ValueError(f"Download is larger than the {limit} byte safety limit")
    return data


def fetch_pack() -> tuple[bytes, str]:
    pack_url = os.environ.get("MC_PACK_URL")
    checksum_url = os.environ.get("MC_PACK_CHECKSUM_URL")
    if not pack_url or not checksum_url:
        release = json.loads(request(os.environ.get("MC_PACK_RELEASE_API_URL", RELEASE_API), 5_000_000))
        if not release.get("tag_name", "").startswith("pack/"):
            raise ValueError("The latest GitHub release is not a modpack release")
        assets = {asset["name"]: asset["browser_download_url"] for asset in release.get("assets", [])}
        pack_asset = next((name for name in assets if name.endswith(".zip") and not name.endswith(".zip.sha512")), None)
        if not pack_asset or pack_asset + ".sha512" not in assets:
            raise ValueError("The latest pack release is missing its zip or SHA-512 asset")
        pack_url, checksum_url = assets[pack_asset], assets[pack_asset + ".sha512"]
    data = request(pack_url, MAX_DOWNLOAD)
    sidecar = request(checksum_url, 4096).decode("utf-8-sig").strip().split()
    if len(sidecar) != 2 or not re.fullmatch(r"[0-9a-fA-F]{128}", sidecar[0]):
        raise ValueError("The SHA-512 sidecar has an invalid format")
    if sidecar[1] != Path(pack_url.split("?", 1)[0]).name:
        raise ValueError("The SHA-512 sidecar names a different archive")
    if hashlib.sha512(data).hexdigest().lower() != sidecar[0].lower():
        raise ValueError("The modpack SHA-512 does not match its release sidecar")
    print(f"Downloaded and verified {sidecar[1]}")
    return data, sidecar[1]


def safe_archive_name(name: str) -> str:
    if not name or "\\" in name or name.startswith("/") or re.match(r"^[A-Za-z]:", name):
        raise ValueError(f"Unsafe path in modpack archive: {name!r}")
    path = PurePosixPath(name)
    if any(part in ("", ".", "..") for part in path.parts):
        raise ValueError(f"Unsafe path in modpack archive: {name!r}")
    return path.as_posix()


def jar_metadata(data: bytes, filename: str) -> tuple[str, str]:
    try:
        with zipfile.ZipFile(io.BytesIO(data)) as jar:
            if jar.testzip() is not None:
                raise ValueError(f"Corrupt jar in modpack: {filename}")
            metadata = json.loads(jar.read("fabric.mod.json"))
    except (KeyError, json.JSONDecodeError, zipfile.BadZipFile) as exc:
        raise ValueError(f"Invalid Fabric jar in modpack: {filename}") from exc
    mod_id = metadata.get("id")
    version = metadata.get("version")
    if not isinstance(mod_id, str) or not ID_PATTERN.fullmatch(mod_id):
        raise ValueError(f"Invalid Fabric mod id in {filename}")
    if not isinstance(version, str) or not version:
        raise ValueError(f"Invalid Fabric mod version in {filename}")
    return mod_id, version


def validate_pack(data: bytes) -> tuple[dict, dict[str, bytes]]:
    files: dict[str, bytes] = {}
    names: set[str] = set()
    total = 0
    try:
        archive = zipfile.ZipFile(io.BytesIO(data))
    except zipfile.BadZipFile as exc:
        raise ValueError("The downloaded modpack is not a valid zip archive") from exc
    with archive:
        entries = archive.infolist()
        if len(entries) > MAX_ENTRIES:
            raise ValueError("The modpack contains too many files")
        for entry in entries:
            name = safe_archive_name(entry.filename.rstrip("/")) if entry.filename.rstrip("/") else ""
            if not name:
                continue
            folded = name.casefold()
            if folded in names:
                raise ValueError(f"Duplicate path in modpack archive: {name}")
            names.add(folded)
            mode = entry.external_attr >> 16
            if stat.S_ISLNK(mode):
                raise ValueError(f"Symlinks are not allowed in modpack archives: {name}")
            if entry.is_dir():
                continue
            total += entry.file_size
            if total > MAX_DOWNLOAD:
                raise ValueError("The unpacked modpack exceeds the 1 GiB safety limit")
            files[name] = archive.read(entry)
    if "pack-manifest.json" not in files:
        raise ValueError("The modpack is missing pack-manifest.json")
    try:
        manifest = json.loads(files["pack-manifest.json"])
    except json.JSONDecodeError as exc:
        raise ValueError("The modpack manifest is invalid JSON") from exc
    for key in ("minecraft", "fabric_loader", "pack_version"):
        if not isinstance(manifest.get(key), str) or not re.fullmatch(r"[A-Za-z0-9.+_-]+", manifest[key]):
            raise ValueError(f"The modpack manifest has an invalid {key}")
    expected: dict[str, str] = {}
    for mod in manifest.get("mods", []):
        if not isinstance(mod, dict):
            raise ValueError("The modpack manifest contains an invalid mod record")
        expected["mods/" + safe_jar_filename(mod.get("filename"))] = mod.get("sha512", "")
    for mod in manifest.get("custom_mods", []):
        if not isinstance(mod, dict) or not isinstance(mod.get("sha512"), dict):
            raise ValueError("The modpack manifest contains an invalid custom mod record")
        for filename, checksum in mod["sha512"].items():
            expected["mods/" + safe_jar_filename(filename)] = checksum
    actual = {name for name in files if name.startswith("mods/") and not name.endswith("/")}
    if not expected or set(expected) != actual:
        raise ValueError("The modpack jar list does not match pack-manifest.json")
    ids: set[str] = set()
    for path, expected_hash in expected.items():
        jar_data = files[path]
        if not isinstance(expected_hash, str) or not re.fullmatch(r"[0-9a-fA-F]{128}", expected_hash):
            raise ValueError(f"The manifest has an invalid SHA-512 for {Path(path).name}")
        if hashlib.sha512(jar_data).hexdigest().lower() != expected_hash.lower():
            raise ValueError(f"The manifest SHA-512 does not match {Path(path).name}")
        mod_id, _ = jar_metadata(jar_data, Path(path).name)
        if mod_id in ids:
            raise ValueError(f"The modpack has more than one top-level jar for mod id {mod_id}")
        ids.add(mod_id)
    return manifest, {path.removeprefix("mods/"): files[path] for path in expected}


def safe_jar_filename(filename: object) -> str:
    if not isinstance(filename, str) or not filename.endswith(".jar") or Path(filename).name != filename or "\\" in filename:
        raise ValueError(f"Invalid jar filename in pack manifest: {filename!r}")
    return filename


def prism_root() -> Path:
    explicit = os.environ.get("MC_PACK_PRISM_ROOT")
    if explicit:
        return Path(explicit).expanduser().resolve()
    home = Path.home()
    data = Path(os.environ.get("XDG_DATA_HOME", home / ".local" / "share"))
    candidates = [
        data / "PrismLauncher",
        home / ".var/app/org.prismlauncher.PrismLauncher/data/PrismLauncher",
    ]
    existing = list(dict.fromkeys(path for path in candidates if (path / "instances").is_dir()))
    if len(existing) == 1:
        return existing[0]
    if len(existing) > 1:
        print("Choose the Prism Launcher data folder:")
        for index, path in enumerate(existing, 1):
            print(f"  {index}. {path}")
        return existing[read_choice(f"Select 1-{len(existing)}: ", len(existing)) - 1]
    return candidates[0]


def prompt(text: str) -> str:
    if os.environ.get("MC_PACK_INSTALL_TEST") == "1":
        line = sys.stdin.readline()
        if not line:
            raise ValueError("The installer did not receive a profile selection")
        return line.strip()
    try:
        with open("/dev/tty", "r", encoding="utf-8") as terminal:
            print(text, end="", file=sys.stderr, flush=True)
            return terminal.readline().strip()
    except OSError as exc:
        raise ValueError("No interactive terminal is available; run this installer from a terminal") from exc


def read_choice(text: str, maximum: int) -> int:
    while True:
        answer = prompt(text)
        try:
            choice = int(answer)
        except ValueError:
            continue
        if 1 <= choice <= maximum:
            return choice


def profile_components(instance: Path) -> tuple[str | None, str | None]:
    try:
        config = json.loads((instance / "mmc-pack.json").read_text(encoding="utf-8"))
        components = {item.get("uid"): item.get("version") for item in config.get("components", [])}
        return components.get("net.minecraft"), components.get("net.fabricmc.fabric-loader")
    except (OSError, json.JSONDecodeError, AttributeError, TypeError):
        return None, None


def prism_instances(root: Path, manifest: dict) -> list[tuple[Path, str]]:
    instances = root / "instances"
    compatible = []
    if instances.is_dir():
        for instance in sorted(instances.iterdir()):
            if not instance.is_dir() or instance.is_symlink():
                continue
            game, loader = profile_components(instance)
            if game == manifest["minecraft"] and loader == manifest["fabric_loader"]:
                name = instance.name
                try:
                    for line in (instance / "instance.cfg").read_text(encoding="utf-8").splitlines():
                        if line.startswith("name="):
                            name = line[5:]
                            break
                except OSError:
                    pass
                compatible.append((instance, name))
    return compatible


def select_prism_instance(root: Path, manifest: dict) -> tuple[Path, bool]:
    compatible = prism_instances(root, manifest)
    for index, (_, name) in enumerate(compatible, 1):
        print(f"  {index}. {name}")
    create_option = len(compatible) + 1
    print(f"  {create_option}. Create a new Prism instance")
    override = os.environ.get("MC_PACK_INSTALL_SELECTION")
    if override == "new":
        selected = create_option
    elif override:
        selected = int(override)
    else:
        selected = read_choice("Choose an instance: ", create_option)
    if not 1 <= selected <= create_option:
        raise ValueError("The selected Prism instance does not exist")
    if selected < create_option:
        return compatible[selected - 1][0], False
    instances = root / "instances"
    instances.mkdir(parents=True, exist_ok=True)
    slug = "mc-technical-modpack"
    suffix = 2
    while (instances / slug).exists():
        slug = f"mc-technical-modpack-{suffix}"
        suffix += 1
    target = instances / slug
    return target, True


def mod_id_from_file(path: Path) -> str | None:
    try:
        with zipfile.ZipFile(path) as jar:
            metadata = json.loads(jar.read("fabric.mod.json"))
        mod_id = metadata.get("id")
        return mod_id if isinstance(mod_id, str) else None
    except (OSError, KeyError, json.JSONDecodeError, zipfile.BadZipFile):
        return None


def copy_missing_overrides(files: dict[str, bytes], game_dir: Path) -> None:
    for name, data in files.items():
        relative = PurePosixPath(name)
        target = game_dir.joinpath(*relative.parts)
        if target.is_symlink():
            raise ValueError(f"Refusing to write through a symlink: {target}")
        if target.exists():
            continue
        parent = target.parent
        while parent != game_dir and game_dir in parent.parents:
            if parent.is_symlink():
                raise ValueError(f"Refusing to write through a symlink: {parent}")
            parent = parent.parent
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes(data)


def install_mods(mods: dict[str, bytes], overrides: dict[str, bytes], game_dir: Path) -> None:
    game_dir.mkdir(parents=True, exist_ok=True)
    mods_dir = game_dir / "mods"
    if mods_dir.is_symlink():
        raise ValueError(f"Refusing to install through a symlink: {mods_dir}")
    managed = {jar_metadata(data, name)[0] for name, data in mods.items()}
    stage = game_dir / f".mc-technical-modpack-mods-{uuid.uuid4().hex}"
    backup = game_dir / f".mc-technical-modpack-backup-{uuid.uuid4().hex}"
    try:
        if mods_dir.exists():
            for item in mods_dir.rglob("*"):
                if item.is_symlink():
                    raise ValueError(f"Refusing to copy a mods directory containing a symlink: {item}")
            shutil.copytree(mods_dir, stage, copy_function=shutil.copy2)
        else:
            stage.mkdir()
        for item in list(stage.iterdir()):
            if item.is_file() and item.suffix.lower() == ".jar" and mod_id_from_file(item) in managed:
                item.unlink()
        for name, data in mods.items():
            if (stage / name).exists():
                raise ValueError(f"Pack jar filename conflicts with an unrelated file: {name}")
            (stage / name).write_bytes(data)
        if mods_dir.exists():
            mods_dir.rename(backup)
        try:
            stage.rename(mods_dir)
        except Exception:
            if backup.exists() and not mods_dir.exists():
                backup.rename(mods_dir)
            raise
        if backup.exists():
            shutil.rmtree(backup)
    finally:
        if stage.exists():
            shutil.rmtree(stage)
        if backup.exists() and mods_dir.exists():
            shutil.rmtree(backup)
    copy_missing_overrides(overrides, game_dir)


def main() -> int:
    try:
        archive, _ = fetch_pack()
        manifest, mods = validate_pack(archive)
        overrides = {}
        with zipfile.ZipFile(io.BytesIO(archive)) as source:
            for item in source.infolist():
                name = item.filename.rstrip("/")
                if not item.is_dir() and name not in ("pack-manifest.json", "INSTALL.txt"):
                    if not name.startswith("mods/"):
                        overrides[name] = source.read(item)
        root = prism_root()
        print(f"Minecraft {manifest['minecraft']} / Fabric Loader {manifest['fabric_loader']} / pack {manifest['pack_version']}")
        target, is_new = select_prism_instance(root, manifest)
        install_target = target
        if is_new:
            install_target = target.with_name(f".{target.name}.install-{uuid.uuid4().hex}")
            install_target.mkdir(parents=True, exist_ok=False)
        game_dir = install_target / "minecraft"
        if is_new:
            (install_target / "instance.cfg").write_text(
                f"[General]\nname=MC Technical Modpack\nInstanceType=OneSix\niconKey=default\n",
                encoding="utf-8",
            )
            profile = {
                "formatVersion": 1,
                "components": [
                    {"uid": "net.minecraft", "version": manifest["minecraft"], "important": True},
                    {"uid": "net.fabricmc.fabric-loader", "version": manifest["fabric_loader"]},
                ],
            }
            (install_target / "mmc-pack.json").write_text(json.dumps(profile, indent=2) + "\n", encoding="utf-8")
        install_mods(mods, overrides, game_dir)
        if is_new:
            install_target.rename(target)
        print(f"Installed {len(mods)} mods to {target}")
        if is_new:
            print("Restart Prism Launcher to see the new instance.")
        return 0
    except (OSError, ValueError, urllib.error.URLError, json.JSONDecodeError, zipfile.BadZipFile) as exc:
        if "install_target" in locals() and "target" in locals() and install_target != target and install_target.exists():
            shutil.rmtree(install_target, ignore_errors=True)
        print(f"Install failed: {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
