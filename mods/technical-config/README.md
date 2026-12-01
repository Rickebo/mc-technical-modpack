# Technical Mods Config Hub

Client-only Fabric mod for **Minecraft 26.3**, **Fabric Loader 0.20.1+**, and
**Java 25+**. Requires Fabric API and MaLiLib 0.30.2+. Install it alongside
Auto Tool Switch, Inventory Tools, and Audio Utils for the full shared menu.
Each feature mod still works on its own when the hub is absent.

Press **V+C** or run `/technicalconfig` to open the hub. Its navigation links
to the existing Tools, Inventory, and Audio screens, plus an Overview, Mobs,
and combined Hotkeys page. Feature screens keep their existing controls and
separate config files. Navigation saves pending text, slider, toggle, and
keybind edits before switching pages.

The Hotkeys page lists this hub's shortcut and the feature bindings from the
other installed mods. It hides their duplicate per-mod Hotkeys tabs while the
hub is active. The old standalone GUI shortcuts remain stored and become active
again if the hub is removed; with the hub present, use only V+C to open the
shared GUI. Actions such as tool switching and sorting remain available.

The Mobs page can prefill Mob Utils chat commands for selecting a villager,
setting its trade to Feather Falling IV, or clearing the selection. It never
sends a command automatically. Mob Utils must be installed on the server, and
trade editing requires operator permission. Creeper block damage is controlled
by a server game rule and is not changed by this client-only page.

## Build and tests

```sh
./gradlew build
scripts/test-client.sh technical-config
```

The native GUI test covers the shared shortcut, navigation and back behavior,
pending edits, combined hotkeys, legacy shortcut suppression, Mob Utils command
prefill, and `/technicalconfig` recovery. CI also runs it with the other pack
mods present.
