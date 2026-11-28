"""Release notes: complete versioned inventory, then changes since this stream's last release."""
import json

from common import REPO, run


def previous_release(prefix, revision="HEAD"):
    releases = json.loads(run("gh", "release", "list", "--repo", REPO, "--limit", "1000",
                              "--json", "tagName,isDraft"))
    commits = run("git", "rev-list", "--first-parent", revision).splitlines()
    order = {sha: index for index, sha in enumerate(commits)}
    candidates = []
    for release in releases:
        tag = release["tagName"]
        if release["isDraft"] or not tag.startswith(prefix):
            continue
        sha = run("git", "rev-parse", f"{tag}^{{commit}}")
        # Exclude this release itself when backfilling or retrying.
        if sha in order and order[sha] > 0:
            candidates.append((order[sha], tag))
    return min(candidates)[1] if candidates else None


def render(config, custom_mods, changes, previous=None):
    rows = [(mod["name"], mod["version"]) for mod in config["mods"]]
    rows.extend((mod["id"], mod["tag"].rsplit("/v", 1)[1]) for mod in custom_mods)
    def cell(value):
        return str(value).replace("|", "\\|").replace("\n", " ")
    lines = ["## Modlist", "",
             f"**Minecraft:** {config['minecraft']}  ",
             f"**Fabric Loader:** {config['fabric_loader']}  ",
             f"**Java:** {config['java']}+", "",
             "| Mod | Version |", "| --- | --- |"]
    lines.extend(f"| {cell(name)} | {cell(version)} |" for name, version in sorted(rows, key=lambda row: row[0].lower()))
    lines.extend(["", "## Changelog", ""])
    if previous:
        lines.extend([f"Changes since `{previous}`:", ""])
    else:
        lines.extend(["Initial release.", ""])
    lines.append(changes or "- No source changes since the previous release.")
    lines.extend(["", "Extract pack zips into a matching Fabric instance. Standalone mod jars go in `mods/`.", ""])
    return "\n".join(lines)


def notes(config, custom_mods, prefix, revision="HEAD", path=None):
    previous = previous_release(prefix, revision)
    commit_range = f"{previous}..{revision}" if previous else revision
    args = ["git", "log", "--reverse", "--format=- %s (%h)", commit_range]
    if path:
        args.extend(["--", path])
    return render(config, custom_mods, run(*args), previous)
