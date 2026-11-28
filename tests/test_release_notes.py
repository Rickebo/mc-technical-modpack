import json
from pathlib import Path
import sys
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "scripts"))
from release_notes import notes, previous_release, render


CONFIG = {"minecraft": "26.3", "fabric_loader": "0.20.1", "java": 25,
          "mods": [{"name": "Sodium", "version": "0.9.3"}, {"name": "Fabric API", "version": "0.166.2"}]}


class ReleaseNotesTests(unittest.TestCase):
    def test_inventory_targets_then_changelog(self):
        text = render(CONFIG, [{"id": "auto-tool-switch", "tag": "mod/auto-tool-switch/v0.1.0-abc"}],
                      "- Improve tool selection", "pack/v0.1.0-previous")
        self.assertTrue(text.startswith("## Modlist\n"))
        for value in ("26.3", "0.20.1", "| Sodium | 0.9.3 |", "| Fabric API | 0.166.2 |",
                      "| auto-tool-switch | 0.1.0-abc |"):
            self.assertIn(value, text.split("## Changelog")[0])
        self.assertIn("- Improve tool selection", text.split("## Changelog")[1])

    def test_previous_release_uses_same_stream_and_ancestry(self):
        releases = [{"tagName": tag, "isDraft": draft} for tag, draft in
                    [("pack/current", False), ("pack/old", False), ("pack/unrelated", False),
                     ("pack/draft", True), ("mod/test/v1", False)]]
        def fake_run(*args):
            if args[0] == "gh":
                return json.dumps(releases)
            if args[1] == "rev-list":
                return "current\nold\ninitial"
            return {"pack/current^{commit}": "current", "pack/old^{commit}": "old",
                    "pack/unrelated^{commit}": "other"}[args[2]]
        with patch("release_notes.run", side_effect=fake_run):
            self.assertEqual(previous_release("pack/"), "pack/old")

    def test_custom_mod_changelog_is_scoped(self):
        with patch("release_notes.previous_release", return_value="mod/test/v1"), patch("release_notes.run", return_value="- Fix tool selection") as run:
            text = notes(CONFIG, [], "mod/test/", path="mods/test")
            self.assertEqual(run.call_args.args[-2:], ("--", "mods/test"))
            self.assertIn("mod/test/v1..HEAD", run.call_args.args)
            self.assertIn("- Fix tool selection", text)

    def test_initial_release(self):
        self.assertIn("Initial release.", render(CONFIG, [], "- Add pack"))


if __name__ == "__main__":
    unittest.main()
