"""Generate conservative vanilla drop-equivalence fingerprints from the pinned client jar."""
import argparse
import hashlib
import itertools
import json
from pathlib import Path
import zipfile

SHA1 = "c51ee711a01fe08367403248f57ab6be85b372ac"


def simplify(value, silk, shears, cluster):
    if value == "minecraft:tool/can_silk_touch":
        return silk
    if value == "minecraft:tool/can_shear":
        return shears
    if isinstance(value, list):
        return [r for v in value if (r := simplify(v, silk, shears, cluster)) is not None]
    if not isinstance(value, dict):
        return value
    kind = value.get("type")
    if kind == "minecraft:match_tool":
        if value.get("predicate") == {"items": "#minecraft:cluster_max_harvestables"}:
            return cluster
        raise ValueError("Unsupported tool-dependent loot condition")
    result = {k: simplify(v, silk, shears, cluster) for k, v in value.items()}
    if kind in ("minecraft:any_of", "minecraft:all_of"):
        terms = result["terms"]
        if kind == "minecraft:any_of":
            if True in terms:
                return True
            terms = [t for t in terms if t is not False]
            if not terms:
                return False
        else:
            if False in terms:
                return False
            terms = [t for t in terms if t is not True]
            if not terms:
                return True
        result["terms"] = terms
    if kind == "minecraft:inverted" and isinstance(result.get("term"), bool):
        return not result["term"]
    if result.get("condition") is False:
        return None
    if result.get("condition") is True:
        del result["condition"]
    if kind == "minecraft:alternatives":
        children = []
        for child in result["children"]:
            children.append(child)
            if "condition" not in child and child.get("type") != "minecraft:alternatives":
                break
        result["children"] = children
    return result


def generate(jar):
    if hashlib.sha1(jar.read_bytes()).hexdigest() != SHA1:
        raise ValueError("Expected the reviewed Minecraft 26.4.1 client artifact")
    profiles = {}
    with zipfile.ZipFile(jar) as archive:
        for name in sorted(archive.namelist()):
            if not name.startswith("data/minecraft/loot_table/blocks/") or not name.endswith(".json"):
                continue
            source = json.loads(archive.read(name))
            entries = []
            for silk, shears, cluster in itertools.product((False, True), repeat=3):
                reduced = simplify(source, silk, shears, cluster)
                text = json.dumps(reduced, sort_keys=True, separators=(",", ":"))
                entries.append({"signature": hashlib.sha256(text.encode()).hexdigest(),
                                "fortune": "minecraft:fortune" in text})
            profiles["minecraft:" + Path(name).stem] = entries
    return {"minecraft": "26.4.1", "client_sha1": SHA1, "profiles": profiles}


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("client_jar", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(generate(args.client_jar), separators=(",", ":")) + "\n")
