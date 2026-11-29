import hashlib
import io
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch
import zipfile

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "scripts"))
import common
import build_pack
from build_mod import build_module
from jars import safe_filename, verify
from release_mods import pack_changed
from prepare_pack_tests import prepare


def jar_bytes(version="0.1.0-abc"):
    data = io.BytesIO()
    with zipfile.ZipFile(data, "w") as archive:
        archive.writestr("fabric.mod.json", json.dumps({"id": "fixture", "version": version}))
    return data.getvalue()


class PipelineTests(unittest.TestCase):
    def test_pack_runtime_excludes_only_development_dependencies(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            pack = root / "pack.zip"
            ids = ("fabric-api", "malilib", "auto_tool_switch", "inventory_tools", "mob_utils", "fixture")
            with zipfile.ZipFile(pack, "w") as archive:
                for mod_id in ids:
                    jar = io.BytesIO()
                    with zipfile.ZipFile(jar, "w") as contents:
                        contents.writestr("fabric.mod.json", json.dumps({"id": mod_id}))
                    archive.writestr(f"mods/{mod_id}.jar", jar.getvalue())
            for own, other in (("auto_tool_switch", "inventory_tools"), ("inventory_tools", "auto_tool_switch")):
                output = root / "runtime"
                prepare(pack, output, own)
                self.assertEqual({p.name for p in output.glob("*.jar")}, {f"{other}.jar", "mob_utils.jar", "fixture.jar"})
            prepare(pack, output, "mob_utils", provided_mod_ids=("fabric-api",))
            self.assertEqual({p.name for p in output.glob("*.jar")},
                             {"auto_tool_switch.jar", "inventory_tools.jar", "malilib.jar", "fixture.jar"})

    def test_rejects_tampered_or_invalid_jars(self):
        data = jar_bytes()
        self.assertEqual(verify(data, hashlib.sha512(data).hexdigest()), data)
        with self.assertRaisesRegex(ValueError, "SHA-512"):
            verify(data + b"tampered", hashlib.sha512(data).hexdigest())
        with self.assertRaises(zipfile.BadZipFile):
            verify(b"not a jar", hashlib.sha512(b"not a jar").hexdigest())

    def test_rejects_path_traversal(self):
        for name in ("../bad.jar", "/bad.jar", "mods/bad.jar", "..\\bad.jar", "bad.zip"):
            with self.subTest(name=name), self.assertRaises(ValueError):
                safe_filename(name)

    def test_zip_is_deterministic(self):
        with tempfile.TemporaryDirectory() as directory:
            first, second = (Path(directory) / name for name in ("a.zip", "b.zip"))
            build_pack.write_zip(first, {"mods/z.jar": b"z", "mods/a.jar": b"a"})
            build_pack.write_zip(second, {"mods/a.jar": b"a", "mods/z.jar": b"z"})
            self.assertEqual(first.read_bytes(), second.read_bytes())

    def test_source_identity_changes_only_for_that_mod(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            subprocess.run(["git", "init", "-q", str(root)], check=True)
            subprocess.run(["git", "-C", str(root), "config", "user.name", "Test"], check=True)
            subprocess.run(["git", "-C", str(root), "config", "user.email", "test@example.com"], check=True)
            mod = root / "mods/fixture"
            mod.mkdir(parents=True)
            (mod / "mod.json").write_text('{"version":"0.1.0"}')
            def commit():
                subprocess.run(["git", "-C", str(root), "add", "."], check=True)
                subprocess.run(["git", "-C", str(root), "commit", "-qm", "test"], check=True)
            commit()
            with patch.object(common, "ROOT", root):
                first = common.modules()[0]["tag"]
                (root / "README.md").write_text("unrelated")
                commit()
                self.assertEqual(common.modules()[0]["tag"], first)
                (mod / "source.java").write_text("changed")
                commit()
                self.assertNotEqual(common.modules()[0]["tag"], first)

    def test_version_and_mod_changes_trigger_pack(self):
        for path in ("versions.json", "pack/overrides/config/test.json", "mods/fixture/src/Mod.java"):
            with patch("release_mods.run", return_value=path):
                self.assertTrue(pack_changed("abc"))
        with patch("release_mods.run", return_value="README.md"):
            self.assertFalse(pack_changed("abc"))

    def test_custom_build_validates_version_and_artifact_count(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            builder = root / "build.py"
            builder.write_text("import sys, zipfile, json\nwith zipfile.ZipFile('fixture.jar','w') as z:\n z.writestr('fabric.mod.json',json.dumps({'version':sys.argv[1]}))\n")
            mod = {"id": "fixture", "path": root, "release_version": "0.1.0-abc",
                   "build": [sys.executable, "build.py", "{version}"], "artifact": "*.jar"}
            jar, checksum = build_module(mod)
            self.assertEqual(checksum, hashlib.sha512(jar.read_bytes()).hexdigest())
            mod["build"][-1] = "wrong"
            with self.assertRaisesRegex(ValueError, "jar version"):
                build_module(mod)
            (root / "extra.jar").write_bytes(jar.read_bytes())
            with self.assertRaisesRegex(ValueError, "exactly one"):
                build_module(mod)

    def test_pack_resolves_custom_release_and_keeps_overrides(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root / "versions.json").write_text(json.dumps({"pack_version": "0.1.0", "minecraft": "26.3",
                "fabric_loader": "0.20.1", "java": 25, "mods": []}))
            override = root / "pack/overrides/config"
            override.mkdir(parents=True)
            (override / "example.json").write_text('{}')
            data = jar_bytes()
            checksum = hashlib.sha512(data).hexdigest()
            def fake_run(*args):
                if args[0] == "gh":
                    destination = Path(args[args.index("--dir") + 1])
                    (destination / "fixture.jar").write_bytes(data)
                    (destination / "checksums.json").write_text(json.dumps({"fixture.jar": checksum}))
                    self.assertIn("mod/fixture/v0.1.0-abc", args)
                    return ""
                return "commit123"
            mod = {"id": "fixture", "tag": "mod/fixture/v0.1.0-abc"}
            with patch.object(build_pack, "ROOT", root), patch.object(build_pack, "modules", return_value=[mod]), patch.object(build_pack, "run", side_effect=fake_run):
                output = root / "dist/pack.zip"
                build_pack.build(output, root / "cache", pack_version="0.4.2")
            with zipfile.ZipFile(output) as archive:
                self.assertEqual(archive.read("mods/fixture.jar"), data)
                self.assertEqual(archive.read("config/example.json"), b"{}")
                manifest = json.loads(archive.read("pack-manifest.json"))
                self.assertEqual(manifest["pack_version"], "0.4.2")
                self.assertEqual(manifest["custom_mods"][0]["sha512"]["fixture.jar"], checksum)

    def test_test_pack_mod_exclusions_are_explicit_and_leave_other_mods(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            pack = root / "pack.zip"
            ids = ("distanthorizons", "entityculling")
            with zipfile.ZipFile(pack, "w") as archive:
                for mod_id in ids:
                    jar = io.BytesIO()
                    with zipfile.ZipFile(jar, "w") as contents:
                        contents.writestr("fabric.mod.json", json.dumps({"id": mod_id}))
                    archive.writestr(f"mods/{mod_id}.jar", jar.getvalue())
            output = root / "runtime"
            prepare(pack, output, own_mod_id="fixture", provided_mod_ids=())
            self.assertEqual({path.name for path in output.glob("*.jar")},
                             {"distanthorizons.jar", "entityculling.jar"})
            prepare(pack, output, own_mod_id="fixture", provided_mod_ids=(),
                    excluded_mod_ids=("distanthorizons",))
            self.assertEqual({path.name for path in output.glob("*.jar")}, {"entityculling.jar"})

    def test_interrupted_draft_can_resume(self):
        with patch.object(common, "release_info", return_value={"draft": True}), patch.object(common, "run") as run:
            common.publish("mod/test/v1", [Path("test.jar")], "Test", "Notes")
            self.assertEqual(run.call_args_list[0].args[:3], ("gh", "release", "upload"))
            self.assertIn("--clobber", run.call_args_list[0].args)
            self.assertIn("--draft=false", run.call_args_list[1].args)


if __name__ == "__main__":
    unittest.main()
