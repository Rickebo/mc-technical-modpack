import json
from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "scripts"))
from generate_loot_profiles import simplify


class LootProfilesTests(unittest.TestCase):
    def test_silk_and_shears_equivalent_collection_branch(self):
        table = {"type": "minecraft:alternatives", "children": [
            {"type": "minecraft:item", "name": "leaves", "condition": {
                "type": "minecraft:any_of", "terms": ["minecraft:tool/can_silk_touch", "minecraft:tool/can_shear"]}},
            {"type": "minecraft:item", "name": "sapling", "modifier": {"enchantment": "minecraft:fortune"}}]}
        self.assertEqual(simplify(table, True, False, True), simplify(table, False, True, False))
        self.assertNotIn("minecraft:fortune", json.dumps(simplify(table, True, False, True)))
        self.assertIn("minecraft:fortune", json.dumps(simplify(table, False, False, True)))

    def test_unknown_tool_condition_fails_instead_of_guessing(self):
        with self.assertRaises(ValueError):
            simplify({"type": "minecraft:match_tool", "predicate": {"items": "unknown"}}, False, False, False)

    def test_generated_profiles_cover_pinned_vanilla_and_expected_outcomes(self):
        resource = Path(__file__).resolve().parents[1] / "mods/auto-tool-switch/src/main/resources/auto-tool-loot-profiles.json"
        data = json.loads(resource.read_text())
        self.assertEqual(data["minecraft"], "26.4.1")
        self.assertEqual(len(data["profiles"]), 1226)
        for rows in data["profiles"].values():
            self.assertEqual(len(rows), 8)
        leaves = data["profiles"]["minecraft:oak_leaves"]
        self.assertEqual(leaves[4], leaves[2])
        self.assertNotEqual(leaves[4], leaves[0])
        self.assertTrue(leaves[0]["fortune"])
        self.assertFalse(leaves[4]["fortune"])
        glass = data["profiles"]["minecraft:glass"]
        self.assertNotEqual(glass[4], glass[0])
        torch = data["profiles"]["minecraft:torch"]
        self.assertEqual(torch[0], torch[7])


if __name__ == "__main__":
    unittest.main()
