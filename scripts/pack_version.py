"""Semantic pack versions from Conventional Commits via convco."""
from __future__ import annotations

import re
import shutil
import subprocess
from pathlib import Path


PACK_TAG = re.compile(r"^pack/v(\d+\.\d+\.\d+)$")
LEGACY_PACK_TAG = re.compile(r"^pack/v(\d+\.\d+\.\d+)-([0-9a-f]{12})$")
LOCAL_BASELINE_MESSAGE = "Temporary local convco baseline (not published)"


def _git(repo: Path, *args: str) -> str:
    return subprocess.check_output(["git", *args], cwd=repo, text=True).strip()


def is_ancestor(repo: Path, ancestor: str, descendant: str) -> bool:
    return subprocess.run(["git", "merge-base", "--is-ancestor", ancestor, descendant],
                          cwd=repo, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL).returncode == 0


def pack_tag_version(tag: str) -> str | None:
    """Return the semantic version in either a new stable or legacy tag."""
    match = PACK_TAG.fullmatch(tag) or LEGACY_PACK_TAG.fullmatch(tag)
    return match.group(1) if match else None


def _is_local_baseline(repo: Path, tag: str) -> bool:
    return _git(repo, "tag", "--format=%(contents)", "-l", tag) == LOCAL_BASELINE_MESSAGE


def pack_tag_for_source(repo: Path, revision: str) -> str | None:
    """Find a pack tag naming this exact commit, preferring a stable tag."""
    commit = _git(repo, "rev-parse", f"{revision}^{{commit}}")
    stable: list[str] = []
    legacy: list[str] = []
    for tag in _git(repo, "tag", "--list", "pack/v*").splitlines():
        if pack_tag_version(tag) is None:
            continue
        if _is_local_baseline(repo, tag):
            continue
        if _git(repo, "rev-parse", f"{tag}^{{commit}}") != commit:
            continue
        (stable if PACK_TAG.fullmatch(tag) else legacy).append(tag)
    return sorted(stable)[-1] if stable else (sorted(legacy)[-1] if legacy else None)


def superseding_pack_tag(repo: Path, revision: str) -> str | None:
    """Find a later stable pack release whose history includes this revision."""
    commit = _git(repo, "rev-parse", f"{revision}^{{commit}}")
    descendants = []
    for tag in _git(repo, "tag", "--list", "pack/v*").splitlines():
        match = PACK_TAG.fullmatch(tag)
        if not match or _is_local_baseline(repo, tag):
            continue
        target = _git(repo, "rev-parse", f"{tag}^{{commit}}")
        if target != commit and is_ancestor(repo, commit, target):
            descendants.append((tuple(map(int, match.group(1).split("."))), tag))
    return max(descendants)[1] if descendants else None


def stable_versions(repo: Path) -> list[tuple[tuple[int, int, int], str, str]]:
    result = []
    for tag in _git(repo, "tag", "--list", "pack/v*").splitlines():
        match = PACK_TAG.fullmatch(tag)
        if match and not _is_local_baseline(repo, tag):
            version = tuple(map(int, match.group(1).split(".")))
            result.append((version, tag, _git(repo, "rev-parse", f"{tag}^{{commit}}")))
    return result


def bootstrap_legacy_baseline(repo: Path, revision: str) -> str | None:
    """Temporarily expose the latest fixed-version release as a convco baseline."""
    commit = _git(repo, "rev-parse", f"{revision}^{{commit}}")
    first_parent = _git(repo, "rev-list", "--first-parent", revision).splitlines()
    order = {sha: index for index, sha in enumerate(first_parent)}
    legacy = []
    for tag in _git(repo, "tag", "--list", "pack/v*").splitlines():
        match = LEGACY_PACK_TAG.fullmatch(tag)
        if not match:
            continue
        tagged = _git(repo, "rev-parse", f"{tag}^{{commit}}")
        if tagged in order:
            legacy.append((order[tagged], match.group(1), tagged))
    if legacy:
        _, version, baseline = min(legacy)
        local_tag = f"pack/v{version}"
        existing_tags = _git(repo, "tag", "--list", "pack/v*").splitlines()
        if local_tag in existing_tags:
            target = _git(repo, "rev-parse", f"{local_tag}^{{commit}}")
            contents = _git(repo, "tag", "--format=%(contents)", "-l", local_tag)
            if contents == LOCAL_BASELINE_MESSAGE:
                if target != baseline:
                    raise RuntimeError(f"Local convco baseline {local_tag} points to the wrong legacy commit")
                return local_tag
            if is_ancestor(repo, target, commit):
                return None  # An actual stable release already supplies the convco baseline.
            raise RuntimeError(f"Cannot migrate legacy baseline: {local_tag} exists on another history")
        if any(v > tuple(map(int, version.split("."))) and is_ancestor(repo, tagged, commit)
               for v, _, tagged in stable_versions(repo)):
            return None  # A later semantic release is already in this revision's history.
        subprocess.check_call(["git", "-c", "user.name=Modpack Release", "-c",
                               "user.email=modpack-release@users.noreply.github.com",
                               "tag", "-a", local_tag, baseline, "-m", LOCAL_BASELINE_MESSAGE], cwd=repo)
        return local_tag
    elif any(is_ancestor(repo, tagged, commit) for _, _, tagged in stable_versions(repo)):
        return None
    return None


def next_pack_version(repo: Path, revision: str = "HEAD", initial_version: str = "0.1.0",
                      convco: str | None = None) -> str:
    """Bump with convco; use a patch for release-triggering commits without a bump type."""
    executable = convco or shutil.which("convco")
    if not executable:
        raise RuntimeError("convco is required to calculate modpack versions")
    temporary_tag = bootstrap_legacy_baseline(repo, revision)
    common = [executable, "version", "--prefix", "pack/v", "--initial-bump-version", initial_version,
              "--treat-major-zero-as-stable", revision]
    try:
        label = subprocess.check_output(common[:-1] + ["--bump", "--label", revision],
                                         cwd=repo, text=True).strip()
        bump = ["--bump"] if label != "release" else ["--bump", "--patch"]
        return subprocess.check_output(common[:-1] + bump + [revision], cwd=repo, text=True).strip()
    finally:
        if temporary_tag:
            subprocess.check_call(["git", "tag", "-d", temporary_tag], cwd=repo,
                                  stdout=subprocess.DEVNULL)
