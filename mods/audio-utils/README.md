# Audio Utils

Audio Utils is a client-side Fabric mod for muting mob sounds and adjusting
individual block sounds. Open its MaLiLib screen with **V+A**, use `/audio gui`,
or choose Audio Utils in MaLiLib's screen switcher. The GUI has a master enable
toggle, a searchable list of entity types, and searchable **Block Sounds** and
**Other Sounds** tabs. Every mob sound starts enabled; turn a mob off to mute
it. Mob rows also stop their currently playing sounds when muted.

When Technical Config is installed, **V+C** opens the shared Technical Mods
hub. Its Audio section opens these settings, and its Hotkeys section combines
Audio Utils bindings with the other client mods. Without the hub, the standalone
**V+A** shortcut and MaLiLib screen switcher remain available.

The **Other Sounds** tab has separate 0–100% sliders for XP pickup, level-up,
item pickup and break, shield block, totem use, and generic eating and drinking.
Overrides are saved by sound event ID in `config/audio-utils.json`; 100% values
are omitted, and the master enable toggle bypasses these overrides.

Each block row has a volume slider from **0%** (mute) to **100%** (normal). The
overrides are saved by block registry ID in `config/audio-utils.json`; values at
100% are omitted from the saved map. They multiply the block sound's normal
volume and preserve Minecraft's normal sound category and master-volume
settings. Changing a slider also updates matching sounds that are already
playing when Minecraft can refresh them.

Dispenser and dropper dispense/fail sounds share native Minecraft sound events.
Audio Utils uses the sound's exact position and current client blockstate to
apply the setting for the matching dispenser or dropper. Dispenser launch,
lever click, and piston movement events use similarly specific block checks.
For other block sounds, the event is adjusted only when the block at that
position still exists and its `SoundType` lists that event. If Minecraft removes
the block before a break sound reaches the client, or the source block cannot
be identified safely, the sound stays at its normal volume. This keeps ambiguous
effects audible rather than changing a neighboring block's sound by mistake.
Player, mob, music, and UI sounds are not affected by block volume rows.

Sounds that include their source entity are matched to that entity type. For
position-only sounds, Audio Utils reads the mob owner from the event ID, such
as `entity.zombie.*` or `entity.villager.*`, and supports verified vanilla
aliases for variant sounds. Enderman's unique positional events are matched
only in the hostile category, so a player's Ender Pearl teleport remains
audible.

Some event prefixes are shared by related mobs. When every mob in that prefix
family is muted, the event is muted. With mixed settings, Audio Utils checks
for compatible family members near the sound position and mutes only when the
nearby members all have the same preference. It leaves a sound audible when
the source is missing or nearby family members have mixed settings. This
avoids silencing an enabled variant when Minecraft does not identify which
one made a shared sound. Block, item, player, music, UI, and other non-mob
events are not included in positional fallback.

The generic `entity.hostile.*` owner is resolved against nearby hostile mob
types. Its sound is muted only when the nearby candidates all have the same
mute setting; if no compatible mob is nearby or the candidates disagree, it
stays audible.

Changing a mob toggle also stops its currently active tickable sounds. A sound
can start again after it is unmuted when Minecraft emits a new instance.
