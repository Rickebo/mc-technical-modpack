#!/usr/bin/env python3
"""Live installer integration checks; run only in the dedicated workflow."""
import hashlib
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
import io
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import threading
import urllib.parse
import urllib.request
import zipfile

ROOT = Path(__file__).resolve().parents[2]
INSTALLER = ROOT / "scripts/install"
REPO = "Rickebo/mc-technical-modpack"


def github_json(url):
    headers = {"User-Agent": REPO, "Accept": "application/vnd.github+json"}
    request = urllib.request.Request(url, headers=headers)
    token = os.environ.get("GH_TOKEN") or os.environ.get("GITHUB_TOKEN")
    parsed = urllib.parse.urlsplit(url)
    if token and parsed.scheme == "https" and parsed.hostname == "api.github.com":
        request.add_unredirected_header("Authorization", f"Bearer {token}")
    with urllib.request.urlopen(request, timeout=60) as response:
        return json.load(response)


def release_pack():
    release = github_json(f"https://api.github.com/repos/{REPO}/releases/latest")
    assert release["tag_name"].startswith("pack/")
    assets = {asset["name"]: asset["browser_download_url"] for asset in release["assets"]}
    name = next(name for name in assets if name.endswith(".zip") and not name.endswith(".zip.sha512"))
    with urllib.request.urlopen(assets[name], timeout=120) as response:
        archive = response.read()
    with urllib.request.urlopen(assets[name + ".sha512"], timeout=60) as response:
        sidecar = response.read().decode("utf-8").strip().split()
    assert sidecar == [hashlib.sha512(archive).hexdigest(), name], "published SHA-512 sidecar is invalid"
    with zipfile.ZipFile(io.BytesIO(archive)) as pack:
        manifest = json.loads(pack.read("pack-manifest.json"))
        expected = {mod["filename"]: mod["sha512"] for mod in manifest["mods"]}
        for mod in manifest.get("custom_mods", []):
            expected.update(mod["sha512"])
        expected_ids = set()
        for filename, checksum in expected.items():
            data = pack.read(f"mods/{filename}")
            assert hashlib.sha512(data).hexdigest() == checksum
            with zipfile.ZipFile(io.BytesIO(data)) as jar:
                metadata = json.loads(jar.read("fabric.mod.json"))
            expected_ids.add(metadata["id"])
    return archive, name, manifest, expected, expected_ids


def fixture_pack(path, malicious=False):
    jar_buffer = io.BytesIO()
    with zipfile.ZipFile(jar_buffer, "w") as jar:
        jar.writestr("fabric.mod.json", json.dumps({"id": "fixture_mod", "version": "1.0.0"}))
    jar_bytes = jar_buffer.getvalue()
    jar_name = "fixture-mod.jar"
    manifest = {
        "pack_version": "0.0.1",
        "minecraft": "1.20.1",
        "fabric_loader": "0.16.9",
        "java": 17,
        "mods": [{"id": "fixture_mod", "name": "Fixture", "version": "1.0.0", "filename": jar_name,
                  "sha512": hashlib.sha512(jar_bytes).hexdigest()}],
        "custom_mods": [],
    }
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as archive:
        archive.writestr("pack-manifest.json", json.dumps(manifest))
        archive.writestr(f"mods/{jar_name}", jar_bytes)
        if malicious:
            archive.writestr("mods/../escape.txt", b"outside")
    return hashlib.sha512(path.read_bytes()).hexdigest()


class SilentHandler(SimpleHTTPRequestHandler):
    def log_message(self, *_args):
        pass


class Server:
    def __init__(self, directory):
        self.handler = lambda *args, **kwargs: SilentHandler(*args, directory=str(directory), **kwargs)
        self.httpd = ThreadingHTTPServer(("127.0.0.1", 0), self.handler)
        self.thread = threading.Thread(target=self.httpd.serve_forever, daemon=True)

    def __enter__(self):
        self.thread.start()
        return f"http://127.0.0.1:{self.httpd.server_port}"

    def __exit__(self, *_args):
        self.httpd.shutdown()
        self.thread.join()
        self.httpd.server_close()


def run_installer(environment, expected_success):
    env = os.environ.copy()
    env.update(environment)
    env["MC_PACK_INSTALL_TEST"] = "1"
    if os.name == "nt":
        script = str(INSTALLER / "install.ps1").replace("'", "''")
        command = ["powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-Command",
                   "& { Get-Content -Raw -Encoding UTF8 -ErrorAction Stop -LiteralPath '" + script + "' | Invoke-Expression -ErrorAction Stop }"]
        result = subprocess.run(command, input="\n", text=True, capture_output=True, env=env, timeout=300)
    else:
        # Same stdin execution as curl|bash, with candidate bootstrap code served locally.
        with Server(INSTALLER) as bootstrap:
            env["MC_PACK_INSTALLER_URL"] = bootstrap + "/install.py"
            command = ["bash"]
            result = subprocess.run(command, input=(INSTALLER / "install.sh").read_text(),
                                    text=True, capture_output=True, env=env, timeout=300)
    if expected_success and result.returncode != 0:
        raise AssertionError(f"Installer failed ({result.returncode}):\n{result.stdout}\n{result.stderr}")
    if not expected_success and result.returncode == 0:
        raise AssertionError("Installer unexpectedly accepted an invalid download")
    return result


def find_game_dir(temp, os_name, profile_file="launcher_profiles.json"):
    if os_name == "nt":
        root = temp / "minecraft"
        profiles = json.loads((root / profile_file).read_text(encoding="utf-8"))["profiles"]
        profile = next(profile for profile in profiles.values() if profile["name"] == "MC Technical Modpack")
        return Path(profile["gameDir"]), root
    return temp / "prism" / "instances" / "mc-technical-modpack" / "minecraft", temp / "prism"


def check_platform(os_name, archive, asset_name, manifest, expected_hashes, managed_ids, profile_file="launcher_profiles.json"):
    with tempfile.TemporaryDirectory(prefix="mc-pack-installer-") as tmp:
        temp = Path(tmp)
        if os_name == "nt":
            root = temp / "minecraft"
            root.mkdir()
            loader_id = f"fabric-loader-{manifest['fabric_loader']}-{manifest['minecraft']}"
            (root / profile_file).write_text(json.dumps({"profiles": {"unrelated-profile": {"name": "Unrelated Åäö", "lastVersionId": "1.0"}},
                                                      "settings": {"unicode": "世界 Åäö"}}, ensure_ascii=False), encoding="utf-8")
            env_root = ("MC_PACK_MINECRAFT_ROOT", root)
        else:
            root = temp / "prism"
            root.mkdir()
            env_root = ("MC_PACK_PRISM_ROOT", root)
        env = {env_root[0]: str(env_root[1]), "MC_PACK_INSTALL_SELECTION": "new"}
        if os_name == "nt":
            env["MC_PACK_LAUNCHER_PROFILES_FILE"] = profile_file
        run_installer(env, True)
        game_dir, launcher_root = find_game_dir(temp, os_name, profile_file)
        if os_name == "nt":
            profiles = json.loads((launcher_root / profile_file).read_text(encoding="utf-8"))["profiles"]
            profile = next(profile for profile in profiles.values() if profile["name"] == "MC Technical Modpack")
            assert profiles["unrelated-profile"]["name"] == "Unrelated Åäö", "unrelated profile text was corrupted"
            assert json.loads((launcher_root / profile_file).read_text(encoding="utf-8"))["settings"]["unicode"] == "世界 Åäö"
            assert profile["lastVersionId"] == loader_id
            version_file = launcher_root / "versions" / loader_id / f"{loader_id}.json"
            loader_json = json.loads(version_file.read_text(encoding="utf-8"))
            assert loader_json["inheritsFrom"] == manifest["minecraft"]
        else:
            prism_instance = launcher_root / "instances" / "mc-technical-modpack"
            components = {item["uid"]: item["version"] for item in json.loads((prism_instance / "mmc-pack.json").read_text())["components"]}
            assert components == {"net.minecraft": manifest["minecraft"], "net.fabricmc.fabric-loader": manifest["fabric_loader"]}
        mods_dir = game_dir / "mods"
        assert {item.name for item in mods_dir.glob("*.jar")} == set(expected_hashes)
        for name, digest in expected_hashes.items():
            assert hashlib.sha512((mods_dir / name).read_bytes()).hexdigest() == digest

        old_name = "old-managed-version.jar"
        old_jar = io.BytesIO()
        collision_path = mods_dir / sorted(expected_hashes)[0]
        original_jar = collision_path.read_bytes()
        conflicting = io.BytesIO()
        with zipfile.ZipFile(conflicting, "w") as jar:
            jar.writestr("fabric.mod.json", json.dumps({"id": "unrelated_collision", "version": "1.0.0"}))
        collision_path.write_bytes(conflicting.getvalue())
        before_collision = {p.name: hashlib.sha512(p.read_bytes()).hexdigest() for p in mods_dir.glob("*.jar")}
        env["MC_PACK_INSTALL_SELECTION"] = "1"
        failure = run_installer(env, False)
        assert "conflict" in (failure.stdout + failure.stderr).lower(), failure.stdout + failure.stderr
        assert before_collision == {p.name: hashlib.sha512(p.read_bytes()).hexdigest() for p in mods_dir.glob("*.jar")}
        collision_path.write_bytes(original_jar)

        old_id = sorted(managed_ids)[0]
        with zipfile.ZipFile(old_jar, "w") as jar:
            jar.writestr("fabric.mod.json", json.dumps({"id": old_id, "version": "0.0.1"}))
        (mods_dir / old_name).write_bytes(old_jar.getvalue())
        unrelated = io.BytesIO()
        with zipfile.ZipFile(unrelated, "w") as jar:
            jar.writestr("fabric.mod.json", json.dumps({"id": "user_added_mod", "version": "1.0.0"}))
        (mods_dir / "user-added.jar").write_bytes(unrelated.getvalue())
        (mods_dir / "keep.txt").write_text("keep", encoding="utf-8")
        config = game_dir / "config" / "user-settings.json"
        config.parent.mkdir(parents=True, exist_ok=True)
        config.write_text('{"keep":true}', encoding="utf-8")
        world = game_dir / "saves" / "Existing World" / "level.dat"
        world.parent.mkdir(parents=True, exist_ok=True)
        world.write_bytes(b"world data")

        env["MC_PACK_INSTALL_SELECTION"] = "1"
        run_installer(env, True)
        assert not (mods_dir / old_name).exists(), "old managed mod version was not replaced"
        assert (mods_dir / "user-added.jar").read_bytes() == unrelated.getvalue(), "unrelated mod was changed"
        assert (mods_dir / "keep.txt").read_text(encoding="utf-8") == "keep"
        assert config.read_text(encoding="utf-8") == '{"keep":true}'
        assert world.read_bytes() == b"world data"
        for name, digest in expected_hashes.items():
            assert hashlib.sha512((mods_dir / name).read_bytes()).hexdigest() == digest

        bad_dir = temp / "bad-downloads"
        bad_dir.mkdir()
        checksum = fixture_pack(bad_dir / "traversal.zip", malicious=True)
        (bad_dir / "traversal.zip.sha512").write_text(f"{checksum}  traversal.zip\n", encoding="utf-8")
        fixture_pack(bad_dir / "bad-checksum.zip")
        (bad_dir / "bad-checksum.zip.sha512").write_text(f"{'0' * 128}  bad-checksum.zip\n", encoding="utf-8")
        before = {item.name: hashlib.sha512(item.read_bytes()).hexdigest() for item in mods_dir.glob("*.jar")}
        with Server(bad_dir) as url:
            for name in ("bad-checksum", "traversal"):
                failure_env = dict(env)
                failure_env.update({"MC_PACK_URL": f"{url}/{name}.zip", "MC_PACK_CHECKSUM_URL": f"{url}/{name}.zip.sha512"})
                result = run_installer(failure_env, False)
                if name == "bad-checksum":
                    failure = (result.stdout + result.stderr).lower()
                    assert "checksum" in failure or "sha-512" in failure, result.stdout + result.stderr
                after = {item.name: hashlib.sha512(item.read_bytes()).hexdigest() for item in mods_dir.glob("*.jar")}
                assert after == before, f"{name} failure modified installed mods"
        print(f"{os_name}: latest release create/update/preservation/checksum/path checks passed ({len(expected_hashes)} jars, {asset_name})")


def check_store_registry(archive, asset_name, manifest, expected_hashes, managed_ids):
    with tempfile.TemporaryDirectory(prefix="mc-pack-store-installer-") as tmp:
        temp = Path(tmp)
        root = temp / "minecraft"
        root.mkdir()
        profile_file = "launcher_profiles_microsoft_store.json"
        (root / profile_file).write_text(json.dumps({"profiles": {"unrelated-profile": {"name": "Unrelated Åäö", "lastVersionId": "1.0"}},
                                                      "settings": {"unicode": "世界 Åäö"}}, ensure_ascii=False), encoding="utf-8")
        pack_file = temp / asset_name
        pack_file.write_bytes(archive)
        sidecar = temp / (asset_name + ".sha512")
        sidecar.write_text(f"{hashlib.sha512(archive).hexdigest()}  {asset_name}\n", encoding="utf-8")
        env = {
            "MC_PACK_MINECRAFT_ROOT": str(root),
            "MC_PACK_LAUNCHER_PROFILES_FILE": profile_file,
            "MC_PACK_INSTALL_SELECTION": "new",
            "MC_PACK_URL": "http://127.0.0.1:1/unused.zip",
            "MC_PACK_CHECKSUM_URL": "http://127.0.0.1:1/unused.zip.sha512",
        }
        with Server(temp) as url:
            env["MC_PACK_URL"] = f"{url}/{asset_name}"
            env["MC_PACK_CHECKSUM_URL"] = f"{url}/{asset_name}.sha512"
            run_installer(env, True)
            game_dir, _ = find_game_dir(temp, "nt", profile_file)
            profiles = json.loads((root / profile_file).read_text(encoding="utf-8"))["profiles"]
            assert profiles["unrelated-profile"]["name"] == "Unrelated Åäö", "Store profile text was corrupted"
            assert json.loads((root / profile_file).read_text(encoding="utf-8"))["settings"]["unicode"] == "世界 Åäö"
            profile = next(profile for profile in profiles.values() if profile["name"] == "MC Technical Modpack")
            assert profile["lastVersionId"] == f"fabric-loader-{manifest['fabric_loader']}-{manifest['minecraft']}"
            mods_dir = game_dir / "mods"
            assert {item.name for item in mods_dir.glob("*.jar")} == set(expected_hashes)
            old_jar = io.BytesIO()
            with zipfile.ZipFile(old_jar, "w") as jar:
                jar.writestr("fabric.mod.json", json.dumps({"id": sorted(managed_ids)[0], "version": "0.0.1"}))
            (mods_dir / "old-managed-version.jar").write_bytes(old_jar.getvalue())
            env["MC_PACK_INSTALL_SELECTION"] = "1"
            run_installer(env, True)
            assert not (mods_dir / "old-managed-version.jar").exists()
            for name, digest in expected_hashes.items():
                assert hashlib.sha512((mods_dir / name).read_bytes()).hexdigest() == digest
        print(f"nt: Microsoft Store launcher profile file create/update passed ({len(expected_hashes)} jars)")


def main():
    if os.name not in ("nt", "posix"):
        raise RuntimeError(f"Unsupported runner OS: {os.name}")
    archive, asset, manifest, expected, ids = release_pack()
    check_platform(os.name, archive, asset, manifest, expected, ids)
    if os.name == "nt":
        check_store_registry(archive, asset, manifest, expected, ids)


if __name__ == "__main__":
    main()
