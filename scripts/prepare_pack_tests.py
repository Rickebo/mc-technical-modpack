"""Use the verified pack's other compatible runtime jars in client integration tests."""
import argparse
import io
import json
from pathlib import Path
import zipfile

from jars import safe_filename


def prepare(pack, output, own_mod_id="auto_tool_switch", provided_mod_ids=("fabric-api", "malilib"),
            excluded_mod_ids=()):
    output.mkdir(parents=True, exist_ok=True)
    for old in output.glob("*.jar"):
        old.unlink()
    excluded = {own_mod_id, *provided_mod_ids, *excluded_mod_ids}
    count = 0
    with zipfile.ZipFile(pack) as archive:
        for name in archive.namelist():
            if not name.startswith("mods/") or not name.endswith(".jar"):
                continue
            filename = safe_filename(name.removeprefix("mods/"))
            data = archive.read(name)
            with zipfile.ZipFile(io.BytesIO(data)) as jar:
                mod_id = json.loads(jar.read("fabric.mod.json"))["id"]
            # These are already present in the test development classpath.
            if mod_id in excluded:
                continue
            (output / filename).write_bytes(data)
            count += 1
    print(f"Prepared {count} pack mods for client integration tests")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--pack", type=Path, default=Path("dist/mc-technical-modpack.zip"))
    parser.add_argument("--output", type=Path, default=Path(".cache/pack-test-mods"))
    parser.add_argument("--own-mod-id", default="auto_tool_switch", help="Mod supplied by the test development classpath")
    parser.add_argument("--provided-mod-id", action="append", help="Dependency already on the development classpath; repeat for each dependency")
    parser.add_argument("--exclude-mod-id", action="append", default=[],
                        help="Exclude a client mod incompatible with the in-process test server; repeat as needed")
    args = parser.parse_args()
    provided = args.provided_mod_id if args.provided_mod_id is not None else ("fabric-api", "malilib")
    prepare(args.pack, args.output, args.own_mod_id, provided, args.exclude_mod_id)
