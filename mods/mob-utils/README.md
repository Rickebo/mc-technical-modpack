# Mob Utils

Mob Utils is a Fabric client and server mod for selecting villagers, assigning enchanted-book trades, and controlling creeper block damage. It currently supports Minecraft 26.3 and Fabric API 0.166.2.

## Install

Install the same `mob-utils` jar on the client and on the Fabric server. The client-only highlight does not change the villager entity or its glowing state on the server. Trade edits are applied and saved by the server, so they work in singleplayer and on multiplayer servers that have this mod installed.

Assigning a trade requires operator permission (Minecraft's gamemaster command permission). Selecting a villager is available to all players. The mod does not grant permissions or bypass server access controls.

## Commands

Use an adult villager that can already trade, such as a librarian with a lectern.
Aim at it within six blocks and run:

```text
/mobutils select
```

The selected villager gets a glowing outline visible only to you. To remove the selection, run `/mobutils clear`.

Assign a book trade to the selected villager with:

```text
/mobutils trade feather_falling 4
```

Use any registered enchantment ID and a level from 1 through that enchantment's maximum. IDs without a namespace use `minecraft:`. The new offer costs `2 + 3 × level` emeralds (capped at 64), sells one enchanted book, and has the usual 12 uses before restocking. Running the command again does not duplicate the same offer. If that exact book offer already exists, its uses and other offer state are preserved; if its emerald price needs correction, the offer is updated while keeping its use count, stock limit, XP, demand, price multiplier, and special price adjustment. Other trades are left alone.

If the selected villager is already open in a trading screen, the updated offers are sent to that screen immediately.

Mob Utils does not change a villager's profession, workstation, experience, or trade-lock state. Vanilla villager job-site and profession changes can still reroll the career offers of an untraded villager; lock the profession through normal gameplay if you need it to remain stable after assigning a trade.

## Verification

```sh
./gradlew test build
SDL_VIDEODRIVER=x11 xvfb-run -a ./gradlew runClientGameTest
python ../../scripts/test_mob_server.py --module .
```

The client game test connects to a test server and checks selection, a personal
outline, operator permission enforcement, Feather Falling IV stored book data,
and preservation of other offers and restock state. The server smoke test runs
a separate headless SERVER JVM and stops it after successful startup.

## Creeper block protection

The server owns all `/mobutils` commands, including `select` and `clear`, so
command validation and completion work normally. The client mod adds the
personal selection outline. Older clients using selection payloads remain supported.

Operators can protect blocks from normal and charged creepers with:

```text
/gamerule mobutils:creeper_block_damage false
```

The rule is saved with the world. It defaults to `true` (vanilla block damage);
set it back to `true` to restore normal behavior. Explosions still hurt players
and other entities. TNT and other explosions, and other mobs' block interactions,
keep their vanilla behavior.

The regression tests submit selection, clear and trade commands through the
client's normal command path. Explosion tests detonate actual normal and charged
creepers, separately checking block preservation and player damage, then verify
that enabling block damage and a TNT explosion still destroy blocks.
