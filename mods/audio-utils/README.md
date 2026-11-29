# Audio Utils

Audio Utils is a client-side Fabric mod for muting sounds from selected entity
types. Open its MaLiLib screen with **V+A**, use `/audio gui`, or choose Audio
Utils in MaLiLib's screen switcher. The GUI has a master enable toggle and a
searchable list of entity types. Every mob sound toggle starts enabled; turn a
mob off to mute it. Muting a type also stops its currently playing sounds.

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
