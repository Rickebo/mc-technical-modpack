import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest
from unittest.mock import patch

from scripts.pack_version import (next_pack_version, pack_tag_for_source,
                                  superseding_pack_tag)


class PackVersionTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory(prefix="pack-version-")
        self.repo = Path(self.temp.name)
        self.convco = shutil.which("convco")
        if not self.convco:
            self.skipTest("convco is installed by CI before the unit suite")
        self.git("init", "-q")
        self.git("config", "user.name", "Pack Version Tests")
        self.git("config", "user.email", "pack-version-tests@example.invalid")
        self.file = self.repo / "tracked.txt"
        self.write_commit("chore: establish pack history")

    def tearDown(self):
        self.temp.cleanup()

    def git(self, *args):
        return subprocess.check_output(["git", *args], cwd=self.repo, text=True).strip()

    def write_commit(self, message):
        previous = self.file.read_text() if self.file.exists() else ""
        self.file.write_text(previous + message + "\n")
        self.git("add", "tracked.txt")
        self.git("commit", "-m", message)
        return self.git("rev-parse", "HEAD")

    def test_legacy_tags_migrate_to_semver_and_convco_bumps(self):
        old = self.git("rev-parse", "HEAD")
        self.git("tag", f"pack/v0.1.0-{old[:12]}")

        fix = self.write_commit("fix: repair pack installer")
        self.assertEqual(next_pack_version(self.repo, fix, convco=self.convco), "0.1.1")
        self.assertNotIn("pack/v0.1.0", self.git("tag", "--list", "pack/v0.1.0"))
        self.assertEqual(pack_tag_for_source(self.repo, old), f"pack/v0.1.0-{old[:12]}")
        self.git("tag", "pack/v0.1.1")

        feature = self.write_commit("feat: add a custom mod")
        self.assertEqual(next_pack_version(self.repo, feature, convco=self.convco), "0.2.0")
        breaking = self.write_commit("feat!: replace pack manifest schema")
        self.assertEqual(next_pack_version(self.repo, breaking, convco=self.convco), "1.0.0")

    def test_release_trigger_without_bump_convention_advances_patch(self):
        source = self.git("rev-parse", "HEAD")
        self.git("tag", f"pack/v0.1.0-{source[:12]}")
        docs = self.write_commit("docs: explain the release flow")
        self.assertEqual(next_pack_version(self.repo, docs, convco=self.convco), "0.1.1")

    def test_legacy_bootstrap_works_without_any_git_identity_config(self):
        source = self.git("rev-parse", "HEAD")
        self.git("tag", f"pack/v0.1.0-{source[:12]}")
        fix = self.write_commit("fix: change pack")
        self.git("config", "--unset", "user.name")
        self.git("config", "--unset", "user.email")
        env = {**os.environ, "GIT_CONFIG_GLOBAL": os.devnull, "GIT_CONFIG_NOSYSTEM": "1"}
        with patch.dict(os.environ, env, clear=True):
            self.assertEqual(next_pack_version(self.repo, fix, convco=self.convco), "0.1.1")
        self.assertNotIn("pack/v0.1.0", self.git("tag", "--list", "pack/v0.1.0"))

    def test_exact_source_and_superseding_semver_tag(self):
        original = self.git("rev-parse", "HEAD")
        legacy = f"pack/v0.1.0-{original[:12]}"
        self.git("tag", legacy)
        self.assertEqual(pack_tag_for_source(self.repo, original), legacy)

        later = self.write_commit("fix: advance the release")
        self.git("tag", "pack/v0.1.1")
        self.assertEqual(pack_tag_for_source(self.repo, later), "pack/v0.1.1")
        self.assertEqual(superseding_pack_tag(self.repo, original), "pack/v0.1.1")
        self.assertIsNone(superseding_pack_tag(self.repo, later))

    def test_wrong_local_legacy_bootstrap_target_fails_closed(self):
        legacy_commit = self.git("rev-parse", "HEAD")
        self.git("tag", f"pack/v0.1.0-{legacy_commit[:12]}")
        other = self.write_commit("chore: make a different baseline target")
        self.git("tag", "-a", "pack/v0.1.0", other, "-m", "Temporary local convco baseline (not published)")
        candidate = self.write_commit("fix: change pack")
        with self.assertRaisesRegex(RuntimeError, "wrong legacy commit"):
            next_pack_version(self.repo, candidate, convco=self.convco)


if __name__ == "__main__":
    unittest.main()
