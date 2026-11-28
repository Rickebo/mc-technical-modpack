# Install the modpack

The installer downloads the latest released pack, checks the archive SHA-512
and every mod jar, then asks which compatible launcher profile to use. Choose an
existing profile or create one for the pack's Minecraft and Fabric versions.

## Linux with Prism Launcher

Paste this command into a terminal:

```sh
curl -fsSL https://raw.githubusercontent.com/Rickebo/mc-technical-modpack/main/scripts/install/install.sh | bash
```

The installer looks for the normal Prism Launcher data folder, including the
Flatpak location. It needs `curl`, `bash`, and Python 3. If Prism uses a custom
data folder, set `MC_PACK_PRISM_ROOT` to that folder before running the command.
The new instance appears after Prism is restarted.

## Windows with the Minecraft Launcher

Paste this command into Windows PowerShell:

```powershell
& { Invoke-RestMethod -ErrorAction Stop https://raw.githubusercontent.com/Rickebo/mc-technical-modpack/main/scripts/install/install.ps1 | Invoke-Expression -ErrorAction Stop }
```

Open the Minecraft Launcher once before installing so it has created
`%APPDATA%\.minecraft\launcher_profiles.json` or
`%APPDATA%\.minecraft\launcher_profiles_microsoft_store.json`. The installer creates a launcher
profile and installs the official Minecraft and Fabric version metadata; the
launcher downloads the game files and Java runtime when the profile is launched.
If both launcher profile files exist, choose the one to update. Close the launcher
while installing so it cannot overwrite the new profile.
To use a different game directory, set `MC_PACK_MINECRAFT_ROOT` before running
the command.

## Updates and preserved files

The installer replaces prior versions of mod jars by their Fabric mod IDs. It
keeps other jars in the selected profile's `mods` folder and does not replace
existing configuration files, worlds, keybinds, or launcher settings. New
shareable config files from a pack are copied only when the destination does not
already exist. The mod folder swap is staged so a failed download or validation
does not change the installed mods.

The pack targets the Minecraft and Fabric Loader versions listed in each
release's `pack-manifest.json`. Installer integration checks run against the
latest published release on Linux and Windows using temporary launcher data.
