"""Reproduce review counts from an installed 26.3 client jar; no game data is copied."""
import argparse
from collections import defaultdict
import hashlib
import json
from pathlib import Path
import zipfile

EXPECTED_SHA1 = "e877b6a07acd633fb3bb475002175cec036e7b87"
NEEDLES = {
    "silk_touch": "minecraft:tool/can_silk_touch",
    "fortune": "minecraft:fortune",
    "shears": "minecraft:tool/can_shear",
    "block_entity": "block_entity",
    "dynamic": "minecraft:dynamic",
}


def scan(jar):
    checksum = hashlib.sha1(jar.read_bytes()).hexdigest()
    if checksum != EXPECTED_SHA1:
        raise ValueError("The jar differs from the Minecraft 26.3 artifact reviewed here")
    groups = defaultdict(list)
    with zipfile.ZipFile(jar) as archive:
        paths = [name for name in archive.namelist()
                 if name.startswith("data/minecraft/loot_table/blocks/") and name.endswith(".json")]
        for name in sorted(paths):
            text = archive.read(name).decode()
            json.loads(text)
            for group, needle in NEEDLES.items():
                if needle in text:
                    groups[group].append(Path(name).stem)
    return {"sha1": checksum, "block_loot_tables": len(paths),
            "direct_reference_counts": {key: len(groups[key]) for key in NEEDLES},
            "blocks": dict(groups)}


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("client_jar", type=Path)
    args = parser.parse_args()
    print(json.dumps(scan(args.client_jar), indent=2))
