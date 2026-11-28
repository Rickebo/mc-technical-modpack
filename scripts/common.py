"""Shared release identities: custom artifacts are pinned by their Git tree."""
import json
from pathlib import Path
import re
import subprocess

ROOT = Path(__file__).resolve().parents[1]
REPO = "Rickebo/mc-technical-modpack"


def run(*args, **kwargs):
    return subprocess.check_output(args, text=True, cwd=ROOT, **kwargs).strip()


def modules():
    result = []
    for path in sorted((ROOT / "mods").glob("*/mod.json")):
        name = path.parent.name
        if not re.fullmatch(r"[a-z0-9][a-z0-9-]*", name):
            raise ValueError(f"Invalid module name: {name}")
        spec = json.loads(path.read_text())
        if not re.fullmatch(r"\d+\.\d+\.\d+", spec["version"]):
            raise ValueError(f"Invalid module version: {name}")
        tree = run("git", "rev-parse", f"HEAD:mods/{name}")
        version = f"{spec['version']}-{tree[:12]}"
        result.append(dict(spec, id=name, path=path.parent,
                           release_version=version, tag=f"mod/{name}/v{version}"))
    return result


def release_info(tag):
    # A network/auth error must fail the run, not masquerade as a missing release.
    import urllib.error
    import urllib.request
    import os
    from urllib.parse import quote
    request = urllib.request.Request(
        f"https://api.github.com/repos/{REPO}/releases/tags/{quote(tag, safe='')}",
        headers={"Authorization": f"Bearer {os.environ['GH_TOKEN']}",
                 "Accept": "application/vnd.github+json", "User-Agent": REPO})
    try:
        with urllib.request.urlopen(request, timeout=60) as response:
            return json.load(response)
    except urllib.error.HTTPError as error:
        if error.code == 404:
            return None
        raise


def release_exists(tag):
    info = release_info(tag)
    return info is not None and not info["draft"]


def publish(tag, files, title, notes, latest=False):
    """Recover an interrupted draft upload without changing published artifacts."""
    info = release_info(tag)
    if info is not None and not info["draft"]:
        return
    if info is None:
        # Use an actual tag push. GITHUB_TOKEN suppresses its push workflow;
        # workflow_run is the credential-free handoff after assets publish.
        remote = run("git", "ls-remote", "--tags", "origin", f"refs/tags/{tag}")
        if not remote:
            run("git", "tag", tag)
            run("git", "push", "origin", f"refs/tags/{tag}")
        run("gh", "release", "create", tag, "--repo", REPO, "--verify-tag",
            "--title", title, "--notes", notes, "--draft")
    run("gh", "release", "upload", tag, *map(str, files), "--repo", REPO, "--clobber")
    run("gh", "release", "edit", tag, "--repo", REPO, "--draft=false",
        "--latest" if latest else "--latest=false")
