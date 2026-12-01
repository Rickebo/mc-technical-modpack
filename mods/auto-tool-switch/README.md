# Auto Tool Switch

Client-only Fabric mod for **Minecraft 26.3**, **Fabric Loader 0.20.1+**, and
**Java 25+**. Requires Fabric API and **MaLiLib 0.30.2+** (already in this pack).
Install the standalone release jar in your
client's `mods/` directory, or use this repository's pack. Nothing is installed
on a multiplayer server.

When Technical Config is installed, **V+C** opens the shared Technical Mods
hub. Use its Tools and Hotkeys sections to reach this mod and edit its feature
keybinds alongside the other client mods. Without the hub, this screen remains
available from MaLiLib's screen switcher or the standalone **V+C** keybind.

## Behavior

Selects from the nine hotbar slots when an actual survival block-mining action
starts. The default **Dynamic** drop mode remembers your manually chosen Silk
Touch/Fortune preference separately for pickaxes, shovels, axes, and hoes. A
Fortune pick does not prevent switching to a plain shovel for gravel. Within the
chosen drop behavior, selection minimizes completion ticks, then expected wear.
Tool material and total enchantment levels are not ranking shortcuts.

**General → Drop preference** also offers **Prefer Silk Touch** and **Prefer
Fortune**. Fortune selects the highest safe available Fortune level when it
changes drops. **Overrides** contains editable lists of exact block IDs for each
preference. The Fortune list initially contains the 16 normal/deepslate overworld
ore variants plus Nether gold and quartz ores (18 entries total); the Silk list
starts empty. **Overrides → Ignore Fortune for leaves** is enabled by default:
in Dynamic mode, leaves may use a faster sword or hoe instead of preserving a
held pickaxe’s Fortune level. Silk Touch and shears drop behavior remain
respected. Disable this setting to preserve Fortune-dependent leaf drops; an
explicit leaf override or global Silk/Fortune preference also takes precedence.
Block overrides take priority over the global mode; Silk wins if a
block appears in both lists. If the requested drop behavior has no safe eligible
hotbar choice, selection falls back to Dynamic.

Empty slots and ordinary items are genuine candidates. When a tool provides no
tick or drop benefit, prefer an available non-wearing option. An actual empty
slot is required to select bare hands; the mod never moves inventory items.
Silk Touch and shears can substitute when the reviewed loot branch is identical.
The anchored drop preference survives automatic changes to other tool types or
an empty slot while holding attack.

The selected mining tool stays active while attack is held, including the brief
miss between blocks; it can choose a different tool for each new block. Releasing
attack restores the latest manually chosen slot if its item and enchantments
remain valid. An entity attack restores that slot before combat. Scrolling,
number-key selection, pick-block, or an authoritative slot correction wins for
the current block and updates that tool type’s preference.
Locked selected slots, active item use, screens, creative/adventure/spectator,
air, and unbreakable blocks do not trigger switching. A valid ongoing break is
not repeatedly reselected. The ongoing-break check includes the held item, so
instantly breaking dirt and returning to a partially mined stone block still
selects the pickaxe correctly. Selected-slot updates are sent before mining starts;
the mod leaves vanilla mining progress and server permission checks intact.

**Auto Boat** is a separate General setting, enabled by default. Right-click
water with any main-hand item to use a native boat or chest boat from the hotbar;
if none is there, it can temporarily swap one from the main inventory. It uses
normal reach and server interaction packets, boards only the boat created by
that click, then restores the original held item and borrowed slot when the
server confirms boarding. It pauses while sneaking, a menu or cursor is active,
or an inventory chest workflow is running. It never creates or drops items.
Auto Boat runs in Survival and Adventure; Creative mode keeps vanilla boat behavior.

## Controls

- Press **V+C** to open the native MaLiLib settings screen, including from the
  title screen. You can also choose **Auto Tool Switch** from MaLiLib's screen
  switcher in MiniHUD/Tweakeroo, or use `/autotool gui` while in a world.
- **General** contains enable/disable, Auto Boat, Auto Combat, drop preference,
  durability reserve, restoration, and debug settings. **Overrides** edits the
  Fortune/Silk block lists. **Hotbar** contains the nine slot locks. **Hotkeys** lets you
  change the menu shortcut and assign toggle/slot-lock shortcuts.
- Changes save automatically. Existing settings files are preserved; keybinds
  are stored alongside the existing options. The master toggle defaults to **R**;
  other toggle hotkeys start unbound and work in-game. The menu shortcut works
  in menus too. Toggling the master setting through R, the GUI, or the command
  shows a short enabled/disabled actionbar message.
- `/autotool` reports enabled state, durability reserve, and locked slots.
- `/autotool toggle` enables/disables selection, saves the setting, and shows
  the status in the actionbar.
- `/autotool reserve 2` reserves at least two durability after a worst-case hit.
  The last durability is protected even with reserve zero.
- `/autotool lock 1` toggles protection of hotbar slot 1; numbers are **1–9**.

With **Auto Combat** enabled, an attack on a hostile `Enemy` mob selects the
highest-damage safe sword from the hotbar before the client sends the attack.
The score uses the sword's mainhand attack-damage attributes plus Sharpness and
the target-matching Smite or Bane of Arthropods bonus. An equally effective
held sword remains selected; locked slots and swords at or below the durability
reserve are not automatically chosen. The original slot is restored when the
attack button is released, subject to the same manual-change and session rules
as mining. Passive mobs and player targets are unchanged. Neutral mobs that
aren't marked as hostile by Minecraft's `Enemy` type are intentionally left to
manual control.

Configuration: `config/auto-tool-switch.json`. `restoreOnRelease` defaults to
true; `debug` enables selection reasons in the log. When Tweakeroo tool/weapon
switching, repair mode, or almost-broken
swapping is enabled, this mod pauses and shows an actionbar notice. Other mods'
settings are never rewritten.

## Supported semantics and limits

Drop-equivalence fingerprints cover all 1,201 shipped vanilla 26.3 block loot
tables, with additional guards for pot cracking, infested blocks, and spawner
Silk/experience behavior. Suspicious sand/gravel retain manual control.
Fortune and shear/Silk branches are compared independently from harvest tier.
Full-yield amethyst harvesting requires a matching harvesting tool. Standard
candidate mainhand attributes replace the current hotbar contribution in a
copied calculation; candidate evaluation never equips speculative tools or
mutates the player's real attributes.

These are **vanilla rules**. Server-private datapacks/plugins can change loot
without telling the client. Unknown block IDs and non-vanilla item IDs retain
manual control, and this release does not attempt arbitrary mod-specific mining
or durability hooks. Pathological mining predictions taking over one million
progress updates are excluded to bound evaluation time. Slow normal fatigue,
water, and airborne cases remain covered. Actual mining timing follows vanilla,
including any delay while the server synchronizes newly held item attributes.

When no eligible safe hotbar choice exists, the mod leaves manual control. It
does not cancel mining or guarantee the tool you are already holding cannot be
broken manually. Mending is not treated as guaranteed repair.

## Verification

```sh
./gradlew test build
xvfb-run -a ./gradlew runClientGameTest
```

The GUI test exercises actual MaLiLib widgets, numeric edits across tab changes,
hotkey capture/rebinding, file reloads, and legacy settings. The input adapter
supplies MaLiLib's SDL pressed-state prelude because Fabric's test input enters
later at `KeyboardHandler`. CI retains screenshots alongside the test logs.

The test client connects to a dedicated test server and checks real game
components, speed/tier selection, Silk/Fortune preservation, wear, near-break
protection, manual overrides, restoration, and instant-break packet ordering.
The full-hotbar regression verifies that a stack of ordinary non-durable blocks
is selected as the hand substitute when no empty slot exists and the tools have
no speed or drop advantage.
CI also loads the pack's pinned third-party jars and checks selection and the
Tweakeroo conflict guard. That second run skips the server mining packet action:
Distant Horizons 3.3.4 has a client callback that casts a server world to
`ClientLevel` in the test harness's shared JVM. The isolated run exercises the
actual mining packets. Headless rendering is not a graphics-mod compatibility
certification, and this is not a claim that all 89 review cases have gameplay
coverage. See the [initial review](../../docs/auto-tool-switch/initial-review.md).

Regenerate drop profiles only when deliberately changing the pinned game:

```sh
python ../../scripts/generate_loot_profiles.py /path/to/client.jar src/main/resources/auto-tool-loot-profiles.json
```

Merging module changes into `main` builds the standalone jar, publishes its
source-tree version and checksum, then builds the pack from that exact release.
