# MC Technical Modpack

A client pack for **Minecraft 26.4.1**, **Fabric Loader 0.20.1**, and **Java 25+**.
Releases contain a plain zip with actual jars in `mods/`, optional overrides,
installation instructions, and a manifest of exact versions and checksums.

## Install or update

Close Minecraft and its launcher, then paste the command for your platform.
The installer offers an existing compatible profile or a new profile and replaces
older pack-managed mods while preserving unrelated mods, configs, and worlds.

**Linux — Prism Launcher**

```bash
curl -fsSL https://raw.githubusercontent.com/Rickebo/mc-technical-modpack/main/scripts/install/install.sh | bash
```

**Windows — vanilla Minecraft Launcher (PowerShell)**

```powershell
& { Invoke-RestMethod -ErrorAction Stop https://raw.githubusercontent.com/Rickebo/mc-technical-modpack/main/scripts/install/install.ps1 | Invoke-Expression -ErrorAction Stop }
```

See [installer options and behavior](docs/install.md) for custom launcher paths,
updates, and troubleshooting.

Download the latest **Modpack** release from [Releases](https://github.com/Rickebo/mc-technical-modpack/releases).
Create a matching Fabric instance and extract the zip into its Minecraft directory.
Use a fresh `mods/` directory when upgrading. Minecraft and Fabric Loader are installed separately.

## Installed mods

Fabric API, Sodium, Lithium, FerriteCore, ImmediatelyFast, EntityCulling,
Tweakeroo, Carpet, MiniHUD, MaLiLib, Xaero's Minimap, Xaero's World Map,
Litematica, Item Scroller, and four mods built in this repository:
[Auto Tool Switch](mods/auto-tool-switch/README.md),
[Inventory Tools](mods/inventory-tools/README.md), [Mob Utils](mods/mob-utils/README.md), and
[Audio Utils](mods/audio-utils/README.md). Auto Tool Switch, Inventory Tools, and Audio Utils run
on the client. Mob Utils also provides a Fabric server component for permitted
villager-trade edits; install its standalone jar and Fabric API on that server.
See the module READMEs for controls and commands.

**26.4.1 preview:** Distant Horizons is temporarily omitted because the current
official `3.4.1-26.4` artifact metadata requires exactly Minecraft `26.4`.
Production must retain Distant Horizons once an upstream artifact compatible
with `26.4.1` exists. This preview is blocked on upstream compatibility and is
not ready to merge or release.

`versions.json` pins the initial installed versions to exact Modrinth version IDs,
CDN URLs, filenames, and SHA-512 hashes. Jars are downloaded and verified during
the build. Third-party mods retain their own licenses and attribution in their
jars; release installation instructions link every project.

## Release flow

Merge a PR into `main`:

1. **Release mods** discovers `mods/*/mod.json`. Each module gets a source-tree
   identity, so only modules with unpublished source are built and released.
   Runtime jars and `checksums.json` are published under `mod/<id>/v<version>-<tree>`.
2. **Release modpack** consumes the successful mod workflow's handoff. A new mod
   release, changes to `versions.json`, pack overrides, or build/release scripts
   cause a new zip release under `pack/v<major>.<minor>.<patch>`.
3. The pack downloads custom jars from those exact mod releases. Every pack
   records its source commit and the complete resolved inventory.

The mod workflow runs as a lightweight coordinator on every main merge so a
mixed mod/version update waits for all custom jars before packaging. Documentation
changes alone do not build a pack. Changes inside a registered module produce
a new source identity, even when its base version is unchanged.

The pack workflow also listens directly for `mod/**` tag pushes. GitHub suppresses
workflow events from tag pushes authenticated with its built-in `GITHUB_TOKEN`;
the `workflow_run` handoff makes the automatic flow work with no extra secrets,
after all jars have finished uploading. Tags pushed with an external credential
also trigger the pack workflow. Published releases are immutable to these scripts;
duplicate triggers skip an existing release, and interrupted draft uploads can be retried.

Pack versions follow Conventional Commits through the pinned `convco` tool:
`fix:` advances the patch, `feat:` advances the minor, and a breaking change
advances the major. Those rules apply while the major version is zero, so a
feature moves `0.1.x` to `0.2.0`. If a pack-triggering commit has no versioned
type (such as `docs:` or `chore:`), it receives a patch bump so each actual pack
release has a new version. Semantic pack tags are stable; the zip filename and
manifest retain the source commit for provenance. Existing `pack/v0.1.0-<sha>`
releases remain the migration baseline. Retries of an already released commit
are idempotent, and a delayed workflow for a commit included in a newer release
is skipped.

Both release workflows can be run manually from Actions. Re-run **Release mods**
to recover a failed mod publication and hand off to the pack again. Pack releases
are marked latest; separate mod releases are not. Use PRs for changes; CI runs tests
and downloads the pinned jars to build a preview zip.

## Change a dependency

Edit that mod's entry in `versions.json` with its exact version, Modrinth version
ID, URL, filename, and SHA-512. Merge to `main` to release the updated pack.
`pack_version` in `versions.json` is the bootstrap version used if no pack tag
exists yet; future release versions come from conventional commits.
Place shareable configuration in `pack/overrides/config/`. Do not add personal
worlds, accounts, server lists, or machine-specific launcher configuration.

## Add a custom mod

`mods/auto-tool-switch/`, `mods/inventory-tools/`, `mods/mob-utils/`, and
`mods/audio-utils/` are independent custom mods. Mob Utils uses one jar on both
client and server.
The [initial tool-switch review](docs/auto-tool-switch/initial-review.md) records
the selection policy, source findings, edge cases, and implementation test plan.

Add a self-contained Gradle project under `mods/<module>/` (including an executable
wrapper) and a `mod.json`:

```json
{
  "version": "0.1.0",
  "include_in_pack": true,
  "build": ["./gradlew", "build", "-Pmod_version={version}"],
  "artifact": "build/libs/auto-tool-switch-*.jar"
}
```

Use the supplied `mod_version` project property for Gradle's version and expand
it into `fabric.mod.json`. `{version}` resolves to `0.1.0-<source-tree-hash>`.
The artifact glob must match exactly one runtime jar; narrow it or move sources
and development jars to another directory. A mismatch or missing jar fails the
release. Set `include_in_pack` to false for a standalone-only mod. The same layout
supports additional independent mods. Custom mod source is not copied into pack zips.

PR previews build custom modules locally; production packs consume published jars.
Java 25 is available in the mod release job. Add other toolchains there if a future
module needs them. Choose and include a license when implementing each custom mod.

## Local checks

Build from source with Python 3.12+, Git, and a Java 25 JDK (`JAVA_HOME` or PATH):

```sh
python3 -m unittest discover -s tests -v
python3 scripts/build_pack.py --build-custom
```

The result is `dist/mc-technical-modpack.zip` plus a SHA-512 sidecar. No Python
dependencies are required. Production packaging without `--build-custom`
requires authenticated `gh` access to this repository's mod release assets.

Run client tests on Linux through the silent background-test wrapper:

```sh
scripts/test-client.sh inventory-tools
scripts/test-client.sh auto-tool-switch
scripts/test-client.sh mob-utils
```

Extra Gradle arguments can be appended, such as `-PpackTestMods=/path/to/jars`.
The wrapper keeps Minecraft on a virtual X11 display, including on Wayland
desktops, and routes test audio to OpenAL's null backend. Your normal Minecraft
audio settings are unaffected.
The in-process dedicated-server tests omit Distant Horizons because its current
client callback casts the test server's `ServerLevel` to `ClientLevel`; published
packs still include it.
