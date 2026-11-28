# Auto Tool Switch: initial review

Review date: 2026-11-28. Target: Minecraft **26.3**, Fabric Loader **0.20.1**,
Fabric API **0.166.2+26.3**, Java **25**. This is a design and source review;
no production mod or gameplay changes are implemented by this review.

## Decisions from the user

- Search the **hotbar only**, including usable non-tools and actual empty slots.
- Preserve the player's Silk Touch/Fortune preference and optimize within it.
- Avoid tool durability consumption when it buys neither faster breaking nor a
  desired drop benefit. This is the user's concrete regression report.
- Weapon switching, inventory rearrangement, and right-click automation are out
  of scope for the first version.

Other defaults below are proposals, not additional user decisions.

## What “optimal” can mean

There is no universal best item independent of intent. A Silk Touch pickaxe and
a Fortune pickaxe deliberately produce different results. A faster tool can be
ineligible because it cannot harvest the block. A client cannot know private
server loot rules or predict the next random Unbreaking/Fortune result.

The implementable goal is **the best eligible hotbar choice for the observed
block state, player state, and explicit drop preference**. Measure the objective
in this order, rather than adding unrelated properties into one score:

1. Respect player control, game restrictions, allowed slots, and tool safety.
2. Preserve harvest eligibility and the intended drop behavior. A wrong-tier
   pickaxe does not become eligible merely because its raw speed is high.
3. Minimize predicted mining completion ticks, accounting for candidate-specific
   attributes and the current environment.
4. Among equivalent outcomes and completion times, minimize expected durability
   cost. Prefer a non-wearing item or empty slot over a wearing tool.
5. Prefer the already selected eligible choice, then a deterministic slot order.

Durability protection uses worst-case damage, not expected Unbreaking savings.
Expected durability is a tie-break, not permission to risk destroying a protected
tool. Mending does not imply that the next mined block will restore durability.

“Same outcome” includes relevant item form, counts/distribution, block-entity
contents, and consequential side effects. It is not just “both can break it.”
For known vanilla equivalents, a neutral item can be used even during a Silk
Touch session when Silk Touch has no effect on that particular block.

## Findings in the installed Tweakeroo

Examined the installed **Tweakeroo 0.30.1** and **MaLiLib 0.30.2** classes,
and compared the relevant methods with the upstream 0.30.1 version-bump
[source snapshot](https://github.com/sakura-ryoko/tweakeroo/blob/9eb7d6b4747ebbe288cf84e6a2184e40841fa58b/src/main/java/fi/dy/masa/tweakeroo/util/InventoryUtils.java).
These are source-confirmed failure mechanisms; the user's historical examples
were not reproduced in a running game.

| Finding | Consequence | Required replacement |
| --- | --- | --- |
| `isBetterTool` evaluates `betterEnchantments`, then `betterMaterial`, then `fasterTool`. Earlier rules return immediately. | A slower tool can win before speed is compared. | Filter eligibility, then compare actual completion time. |
| Material is ranked using registry-name substrings: netherite > diamond > iron > copper > stone > gold > wood. | Gold's higher base mining speed can lose; names also misrepresent custom items. | Read item components and block rules; do not infer behavior from names or material prestige. |
| The tool-enchantment comparison sums level differences for Mending, Unbreaking, Efficiency, and Fortune. | Irrelevant Fortune or Mending levels can outweigh a useful Efficiency difference. | Treat drop preference, speed, wear, and repair behavior independently. |
| `findSlotWithBestItemMatch` starts with `ItemStack.EMPTY`, not the held stack. MaLiLib's mining-speed helper returns **-1** for empty/non-tool stacks; vanilla returns **1** for an ordinary non-tool. | The empty stack is a sentinel, not a faithful hand baseline. A tool can beat the sentinel without improving the player's actual outcome. | Evaluate real hotbar choices, including the selected item, using vanilla-equivalent values. |
| A block-tag guard rejects every candidate for some blocks. | It prevents some unnecessary switches, but also does not select a non-wearing fallback when a wearing tool is already held. | Compare against a neutral baseline when the block is understood; preserve the current item when context is unknown. |
| The speed helper approximates Efficiency and the incorrect-harvest penalty; it does not calculate contextual completion ticks. | It misses tick ties and context such as Haste, fatigue, water, airborne penalties, and candidate attributes. | Evaluate the actual 26.3 mining calculation for each candidate. |
| Durability filtering is conditional on the separate almost-broken-tools toggle. | Tool selection alone does not establish independent durability protection. | Define safety explicitly in this mod. |
| Global Silk Touch/Fortune and special-tool preferences run before normal ranking. | Defaults can replace the player's intent and can favor shears or swords without a complete outcome/cost comparison. | Latch manual intent and resolve block-specific outcomes before optimizing. |

The installed configuration currently has the tool-switch toggle off, hotbar
switchable slots `1-9`, and the separate almost-broken-tools toggle off. This is
only an on-disk snapshot; it does not establish what was enabled during the
reported bad selections. No local configuration was changed during this review.

## Mining and damage mechanics verified for 26.3

Primary evidence is the installed Mojang client jar, verified against its launcher
metadata: SHA-1 `e877b6a07acd633fb3bb475002175cec036e7b87`
([official artifact](https://piston-data.mojang.com/v1/objects/e877b6a07acd633fb3bb475002175cec036e7b87/client.jar)).
The jar includes the relevant client/server classes and vanilla data resources.
Decompiled code was inspected locally; it is not redistributed in this repository.

The methods inspected include `Player.getDestroySpeed`,
`Player.hasCorrectToolForDrops`, `BlockBehaviour.getDestroyProgress`,
`Item.getDestroySpeed`, `Item.mineBlock`, `ShearsItem.mineBlock`,
`ItemStack.forEachModifier`, `EnchantmentHelper.forEachModifier`,
`MultiPlayerGameMode.startDestroyBlock/continueDestroyBlock/sameDestroyTarget`,
and `ServerPlayerGameMode.handleBlockBreakAction/destroyBlock`.

For ordinary vanilla mining, with candidate attributes evaluated correctly:

```text
speed = candidate.getDestroySpeed(blockState)
if speed > 1: speed += candidateEffectiveMiningEfficiency
apply Haste/Conduit dig-speed multiplier
apply Mining Fatigue multiplier (26.3: 0.3^(amplifier + 1))
apply candidate-effective block_break_speed attribute
if eyes are in water: apply candidate-effective submerged_mining_speed
if not on ground: divide by 5

if hardness == -1: progress = 0
otherwise: progress = speed / hardness / (canHarvest ? 30 : 100)
```

Important details:

- `canHarvest` is `!requiresCorrectToolForDrops || candidate.isCorrectToolForDrops`.
  It is different from “this is the nominal tool type.”
- `DataComponents.TOOL` rules determine speed and drop correctness separately,
  with rule ordering. Modern behavior cannot be represented by a tool-tier enum.
- Efficiency is an attribute effect. The ordinary vanilla effect is level² + 1,
  applied only when base item speed exceeds 1. Candidate item modifiers and
  enchantment modifiers must replace the held item's contribution in a copied
  attribute calculation; reading only current player attributes is incorrect.
- Ordinary `Item.mineBlock` damages tools for nonzero-hardness blocks according
  to `Tool.damagePerBlock`, even if that tool was ineffective. Swords' tool
  component uses a different damage cost from ordinary mining tools.
- `ShearsItem.mineBlock` has a distinct rule: it can consume durability on
  zero-hardness non-fire blocks. “Instant break means no durability cost” is false.
- A raw speed improvement can produce no whole-tick improvement. Compare actual
  float progression, including instant-break handling; do not invent a broad
  epsilon or use only `ceil(1 / progress)` without boundary tests.
- For a non-instant target the client accumulates progress during continuation.
  Normal completion sets a five-tick destroy delay; instant mining follows a
  different path. Throughput tests must cover both, not only a speed number.
- The server has its own elapsed-tick progress checks, including a completion
  acceptance threshold and delayed completion. Model the client honestly; do not
  exploit that server tolerance or send accelerated mining packets.

An isolated Java float-arithmetic probe, [MiningProbe.java](MiningProbe.java),
passed **11 assertions**. Its values below are mining-progress update counts,
excluding initial non-instant attack latency and inter-block delays. These are
arithmetic fixtures, not measurements of game runtime or network performance.

| Fixture | Result | Design implication |
| --- | --- | --- |
| Harvest-compatible speed 12 vs speed 9, hardness 1.5 | 4 vs 5 updates | Gold can beat netherite when gold is harvest-eligible. |
| Efficiency V diamond vs netherite, hardness 1.5 | 2 vs 2 | Higher raw speed does not justify extra switching/wear. |
| Hand-equivalent vs ineffective tool, hardness 0.5 | 15 vs 15 | Prefer the non-wearing eligible choice. |
| Diamond Efficiency IV vs diamond Efficiency I + Unbreaking III + Mending | 2 vs 5 | Tweakeroo's larger enchantment-level total can pick the slower tool. |
| Efficiency V diamond plus Haste II, hardness 1.5 | Instant-break threshold reached | Effects can change throughput class. |
| Hardness 0 / hardness -1 | Instant / no progress | Handle special values before ordinary division/ranking. |

## Drop intent and session behavior

Proposed interpretation of the user's preference:

1. Capture the **last manual hotbar selection** as the intent anchor when a mining
   session begins. Record Silk Touch, Fortune presence/level, and any explicit
   override. An automatic switch must never redefine this anchor.
2. Continue that intent while holding attack across multiple blocks. Switching
   automatically to an axe, hoe, ordinary item, or empty slot must not erase it.
3. For a block where the enchantment affects drops, preserve the intended branch.
   Do not silently downgrade Fortune level or substitute Silk Touch for Fortune.
4. For a block where that enchantment provably has no effect, allow an equivalent
   faster or non-wearing option. Absence of an enchantment must not be confused
   with a deliberately chosen opposite preference.
5. Manual scrolling, a number key, or another intentional selection takes priority
   and updates the anchor. Do not immediately switch the player back. The exact
   resume gesture needs the client interaction spike below.

Open policy details are listed at the end. In particular, a held non-tool has no
Silk/Fortune intent to preserve. A proposed neutral default avoids switching to
Silk Touch when it would change the form of the drop; higher Fortune is not
automatically treated as outcome-equivalent when matching exact preference.

Loot evidence: scanned all **1,201** block loot-table JSON files in the target
jar. Direct textual references include Silk Touch predicates in **147** tables,
Fortune in **51**, shears predicates in **35**, block-entity references in **71**,
and a dynamic entry in **1** (decorated pot). Counts overlap. These are static
reference counts, not a proof of complete loot equivalence or transitive coverage.
Reproduce with [scan_loot.py](scan_loot.py).

The relevant shipped predicates include `minecraft:tool/can_silk_touch` and
`minecraft:tool/can_shear`. Do not generate loot in the real world to test a
candidate, advance the world's RNG, or require server-only loot evaluation on
the client. Start with a reviewed vanilla behavior table/tags and conservative
fallbacks; arbitrary datapack equivalence is not inferable from block names.

## Edge-case matrix

All rows below are **required/planned verification**, not claims of passing
gameplay tests. Unit tests exercise ranking and state transitions. Game tests
must verify actual drops, damage, attributes, and interactions. Multiplayer tests
must verify packet ordering and server-visible selections.

### Baseline selection, ties, and wear

| ID | Situation | Expected behavior |
| --- | --- | --- |
| A01 | Tool and hand-equivalent option have equal ticks and equal drops | Prefer zero expected wear; reproduce the user's reported failure. |
| A02 | Currently holding the ineffective wearing tool | Switch away when an actual eligible non-wearing hotbar choice exists. |
| A03 | Empty hotbar slot | Treat it as a real bare-hand choice with vanilla speed 1. |
| A04 | No empty slot, but ordinary non-tool stack available | Use it only when its outcome and mining behavior are equivalent. |
| A05 | Every hotbar slot holds a tool | Never pretend a virtual empty slot can be selected; do not move inventory items. |
| A06 | Equal raw speed but different harvest eligibility | Preserve drops before considering speed/wear. |
| A07 | Different raw speeds, same completion ticks | Prefer lower wear, then avoid a switch. |
| A08 | Same ticks, faster tool has a genuine intended drop benefit | Preserve that benefit; hand is not equivalent. |
| A09 | All candidates truly tied | Keep selected slot; otherwise use stable slot ordering. |
| A10 | Low remaining durability but high percentage, or the reverse | Use explicit remaining-durability protection; do not mix units. |
| A11 | Unbreaking / unbreakable component / zero damage cost | Distinguish expected wear, worst-case cost, and actual non-wearing behavior. |
| A12 | Mending tool vs non-Mending tool | Do not trade mining ticks for speculative future repair. |
| A13 | Locked/ignored slot or explicitly protected named tool | Exclude it under the configured policy, even if fastest. |

### Mining calculation and player context

| ID | Situation | Expected behavior |
| --- | --- | --- |
| B01 | Gold vs higher material on harvest-compatible block | Select by completion time, not material rank. |
| B02 | Gold/wood/stone cannot harvest required tier | Reject as a drop-preserving replacement. |
| B03 | Efficiency levels 0 through V | Evaluate each candidate's actual modifiers and the speed > 1 gate. |
| B04 | Custom over-level or modified enchantments | Use synced effects where supported; do not assume vanilla max levels. |
| B05 | Haste I/II and Conduit dig-speed effect | Apply correct amplifier and precedence; test instant-break thresholds. |
| B06 | Mining Fatigue I through IV and unusual amplifiers | Match the 26.3 calculation, not an older wiki table. |
| B07 | Eyes in water, feet in water only, Aqua Affinity/submerged attributes | Use eye-fluid condition and effective attributes; avoid double-applying modifiers. |
| B08 | Airborne, swimming, flying, ladders, scaffolding, vehicles | Follow actual on-ground/effect state; do not guess from movement mode. |
| B09 | Equipment or custom attributes modify block-break speed | Replace only the mainhand contribution in a copied calculation. |
| B10 | Effect expires, equipment changes, or block state changes while mining | Invalidate measurements; avoid repeatedly resetting a valid ongoing break. |
| B11 | Hardness -1, 0, very large; zero/invalid/nonfinite speed | Handle unbreakable/instant/nonprogress values explicitly and safely. |
| B12 | Float rounding near whole-tick or instant thresholds | Match client float accumulation; test neighboring values without arbitrary tie epsilons. |
| B13 | Creative/spectator and adventure restrictions | Bypass automation by default; do not bypass vanilla permissions. |
| B14 | Low server TPS or lag | Do not infer a different optimal material from wall-clock latency or spam packets. |

### Loot semantics and block-specific outcomes

| ID | Situation | Expected behavior |
| --- | --- | --- |
| C01 | Silk Touch stone vs plain/Fortune stone | Preserve stone vs cobblestone intent. |
| C02 | Diamond/redstone/lapis/coal/emerald and deepslate ores | Preserve Silk/Fortune branch and sufficient harvest tier. |
| C03 | Iron/copper/gold ores and ancient debris | Apply each block's real loot behavior; do not assume all ores share Fortune behavior. |
| C04 | Nether gold, quartz, gilded blackstone, amethyst clusters | Test special counts, tool requirements, and conditional bonus rules. |
| C05 | Glass/panes and ice variants | Preserve Silk-only drops and differences between ice types; hand is not equivalent in a Silk session. |
| C06 | Leaves: Silk tool, shears, Fortune hoe, plain hoe | Preserve leaves vs sapling/apple/stick outcomes; equal collection outcomes can have different wear. |
| C07 | Cobweb: sword vs shears vs Silk tool | Distinguish string vs cobweb drops and per-block damage costs. |
| C08 | Wool, carpet, vines, lichen, seagrass, dead bushes | Validate shears speed and shears-only drop branches separately. |
| C09 | Snow layers 1–8 vs snow block | Evaluate block state, drop counts, Silk behavior, and shovel eligibility separately. |
| C10 | Grass block, podzol, mycelium, path/farmland | Do not infer Silk behavior from a shared shovel tag. |
| C11 | Bookshelves, mushroom blocks/stems, coral blocks/fans | Preserve exact drop branch; do not generalize from tool correctness. |
| C12 | Melons, pumpkins, crops at different ages | Respect whole-block vs slices, crop age, and Fortune-sensitive yields. |
| C13 | Gravel and clay | Distinguish flint/gravel and clay/block intent; Fortune can change what is collected. |
| C14 | Bee nest vs beehive, occupied vs empty | Preserve drop and bee-related side effects; do not assume axe speed is sufficient justification. |
| C15 | Decorated pot | Tool choice can alter cracked state and sherd vs intact-pot outcomes. |
| C16 | Shulker boxes, containers, banners, heads, block entities | Preserve contents/components and block-entity behavior; Silk is not universally required. |
| C17 | Double slabs, beds, doors, tall plants, multiblock removal | Consider target state and secondary removals; do not charge/rank every removed part as a separate mined block. |
| C18 | Infested blocks, spawners, budding amethyst, suspicious sand/gravel | Explicit handling: side effects, intentionally unobtainable blocks, and archaeology cannot be “fixed” by switching. |
| C19 | Loot randomness and Unbreaking | Preserve distributions/constraints; never promise a particular random drop or zero damage on a particular break. |
| C20 | XP vs block form | Silk may remove the normal XP-producing drop path; do not optimize XP over stated intent. |
| C21 | Server plugins/datapacks change loot or restrictions | Declare unknown semantics and retain conservative behavior; do not claim universal optimality. |

### Tool components and durability

| ID | Situation | Expected behavior |
| --- | --- | --- |
| D01 | Pickaxe/axe/shovel/hoe on intended and unintended blocks | Read effective rules and costs, not item classes alone. |
| D02 | Sword on bamboo/cobweb vs ordinary blocks | Use actual component speed rules and two-damage mining cost where applicable. |
| D03 | Shears on zero-hardness non-fire blocks | Count potential wear despite instant breaking. |
| D04 | Fire, air, fluids, replaceable plants, unreachable target | Do not switch solely from a crosshair hit that cannot become a valid mining action. |
| D05 | Brush, fishing rod, flint and steel, trident, mace, utility items | Do not categorize every damageable item as a useful mining tool or assume arbitrary modded utility items are neutral. |
| D06 | Custom item with TOOL/attribute components | Support standard synced components even when its name has no material substring. |
| D07 | Conflicting ordered tool rules | Preserve first-applicable speed/correctness semantics, including explicit drop denial. |
| D08 | Broken/near-broken selected tool | Never auto-select a protected unsafe replacement; apply the separately chosen no-safe-option policy. |
| D09 | More than one damage point per block or custom damage behavior | Reserve worst-case cost where known; unknown cost is not zero. |
| D10 | Data components remove durability or add unbreakability | Read the stack instance; item identity alone is insufficient. |
| D11 | Durability changes after prediction but before completion | Revalidate actual selected stack without oscillating or assuming Unbreaking will save it. |
| D12 | Full inventory, duplicate stacks, item replaced/destroyed | Identify slots and current components; never retain stale stack references across updates. |

### Input, session state, and network behavior

| ID | Situation | Expected behavior |
| --- | --- | --- |
| E01 | First click, including an instantly broken block | Select and synchronize before the first relevant mining packet/prediction. |
| E02 | Hold attack while moving through different block types | Re-evaluate each new target; keep the original drop-intent anchor. |
| E03 | Same block still being mined | Keep a valid selection; avoid progress resets and switch oscillation. |
| E04 | Look at a different block without attacking | Do not switch merely from hovering. |
| E05 | Target becomes air/replaced by another state | End or restart the correct target session; never mine a stale position. |
| E06 | Release attack / change target / mine cancellation | Clean session state consistently; proposed restoration must not override newer manual choices. |
| E07 | Mouse wheel, number key, pick-block, offhand-swap key | Detect deliberate user changes and yield; distinguish them from this mod's own selection. |
| E08 | Attack entity or swing at empty space | Do not run block-tool selection or weapon switching. |
| E09 | Using/eating/drawing/blocking with either hand | Avoid interrupting active item use or replacing a deliberate combat item. |
| E10 | Open inventory/container, cursor-held stack, paused screen | No inventory manipulation or background selection. |
| E11 | Death, respawn, teleport/dimension change, disconnect/reconnect | Clear world/player/session references and intent at the correct boundary. |
| E12 | Server corrects slot/inventory or rejects break | Accept authoritative state; do not fight corrections. |
| E13 | Two equivalent items in different slots | Avoid redundant packet spam and resets; selected-slot state still must match the server. |
| E14 | Restriction, protection plugin, border/reach failure | Do not bypass protection or repeatedly retry rejected actions. |
| E15 | High latency, packet batching, rapid targets, instant-break chains | Verify carried-slot update arrives before START and remains correct through completion. |
| E16 | Held attributes update on a different tick than slot selection | Candidate prediction must not use stale held-item attributes; verify first-click correctness in both client and server. |

### Compatibility, unknowns, and cost

| ID | Situation | Expected behavior |
| --- | --- | --- |
| F01 | Tweakeroo tool switching enabled simultaneously | Detect conflict, suspend our switching, and explain how to choose one owner. Do not silently rewrite its settings. |
| F02 | Tweakeroo almost-broken swap, repair mode, hand restock, weapon switch | Verify cooperation or report conflict; these can change the same slot after ranking. |
| F03 | Tweakeroo fast-left-click/hold-attack or freecam | Verify action-level hooks and input restrictions; no dependence on a single mouse-click hook. |
| F04 | Litematica tool item, easy-place, pick-block, schematic interaction | Do not seize a deliberate utility selection; honor actual action/restriction results. |
| F05 | Carpet creative/no-delay/custom game rules or modified mining | Match supported visible rules; fall back when the client cannot establish the server's behavior. |
| F06 | Sodium/Lithium/other performance mods | Verify normal mixin application and mining behavior in the actual pack, not just an isolated dev client. |
| F07 | Unknown modded blocks/items or server-only loot | Preserve current choice unless equivalence is established; expose an opt-in rule override later. |
| F08 | Resource/datapack/registry reload or tag changes | Invalidate cached rules; never keep rules from another world/server. |
| F09 | Dedicated server loads the standalone jar | Client-only metadata/entrypoints; no client classes initialized on a server. |
| F10 | Config version changes or malformed config | Safe defaults and useful diagnostics; no silent reset of explicit user intent. |
| F11 | Normal hotbar evaluation | At most nine real choices; no world mutation, loot rolls, inventory-click transactions, or speculative hotbar packet spam. |
| F12 | Cached decisions | Include target state, relevant player context, stack components, slot/intent policy, and reload generation in invalidation. |
| F13 | Diagnostic output | Optional reason trace explaining eligibility/ticks/cost/tie-break; avoid per-frame chat spam or private server data. |

## Minimal implementation shape

Use a standalone client-only Fabric module in `mods/auto-tool-switch`, independent
of MaLiLib/Tweakeroo at runtime. Depend on the existing Minecraft/Loader/API
versions; follow the official [26.3 migration/build guidance](https://fabricmc.net/2026/09/15/263.html)
and verify build-plugin/Gradle versions when scaffolding the implementation.

Keep four responsibilities, not an extensible rule engine:

1. **Context snapshot:** target state/position, player effects/attributes, hotbar
   stacks, selected slot, restrictions, and manual intent.
2. **Candidate evaluator:** candidate-effective mining calculation, known drop
   compatibility, durability safety/cost, and prediction confidence. Pure inputs;
   no writes to real inventory or player attributes to probe candidates.
3. **Selector:** an explicit ordered comparison producing a slot or no-change
   plus a reason. Support a real eligible non-tool/empty slot; never a fabricated
   tenth candidate. No material or total-enchantment score.
4. **Action/session adapter:** select only on an actual mining action/new target,
   synchronize once, latch manual intent, handle cancellation/manual override,
   and guard integration conflicts.

Prefer the existing Fabric `AttackBlockCallback` if the interaction spike proves
its coverage and packet order. The installed interaction module is
`fabric-events-interaction-v0` **5.3.10+b9b88df45d**. Its callback runs in
`startDestroyBlock` and the creative continuation path; a noncreative new target
re-enters `startDestroyBlock`. Returning PASS preserves vanilla behavior.
The callback does **not** independently solve selected-slot synchronization:
`continueDestroyBlock` normally synchronizes before invoking a nested start,
while the inspected `startDestroyBlock` path does not itself call
`ensureHasSentCarriedItem`. Selection during that nested callback therefore
requires a deliberate pre-START synchronization design.

Do not assume one callback is enough for manual-intent tracking, cancellation,
or component changes. Add a narrowly targeted mixin/accessor only where the
actual client tests show the callback cannot supply the required lifecycle or
ordering. Avoid arbitrary mixin priorities and ordinal injection dependencies.

Never use repeated live-slot changes to measure candidates. Evaluating item
modifiers on copied attribute data is possible using `ItemStack.forEachModifier`
and its enchantment integration. Verify identical-identifier replacement and
vanilla attribute operation order; arbitrary mod hooks remain an explicit
compatibility boundary.

## Verification and delivery plan

1. **Interaction spike:** one dev-client trace covering first-click instant
   breaking, held attack/new target, manual scroll, cancellation, and a real
   dedicated server. Establish client/server slot order and when candidate
   attributes become active before building a large selector.
2. **Pure selector:** deterministic ranking and input snapshots. Turn A/B/D
   cases into table-driven tests; verify permutation independence except the
   documented final slot tie-break. Include the user's equal-speed wear case.
3. **Vanilla semantics:** implement the reviewed drop-equivalence table and
   candidate attribute calculation. Test actual vanilla blocks/states and
   components; unknown is an explicit outcome, not a guessed positive match.
4. **Gameplay integration:** run C/E/F cases with the current full pack and a
   standalone installation, in singleplayer and on a dedicated vanilla/Fabric
   server. Assert drops, item damage, selected slot, actual break progress, and
   absence of unwanted switches. Use Fabric's [automated testing support](https://docs.fabricmc.net/develop/automatic-testing)
   where it exposes the required client/server behavior; add manual multiplayer
   checks for behavior it cannot represent.
5. **Release integration:** add `mod.json` only after the module is real and
   tests pass. Use the existing `{version}` injection/runtime-jar release flow.
   Verify standalone jar, pack inclusion, and versioned modlist/changelog. Do not
   change selection policy or dependency versions merely to make a release pass.

Release acceptance: the eligible choice must match a separately specified
expected result for the matrix, retain manual intent across automatic changes,
avoid durability-for-no-gain choices, and preserve packet/permission behavior.
An actual game failure must become a regression fixture before being declared
fixed. The arithmetic probe and static scans do not satisfy gameplay acceptance.

## Policy details to resolve before freezing behavior

The initial review recommends these defaults; none requires implementing the
mod before deciding:

- **No safe/drop-compatible option:** do not auto-equip a wrong or protected tool;
  leave manual control and give a restrained reason. Whether to block breaking
  to guarantee preservation is a separate, explicit opt-in decision. “No switch”
  alone cannot guarantee the already-held tool will not break.
- **Fortune level:** preserve at least the anchored level; treat a higher level
  as a separate yield choice where it changes the result (especially gravel).
  Confirm whether automatic upgrades should be allowed rather than assuming
  “more Fortune is always better.”
- **Neutral/non-tool anchor:** do not silently choose Silk where it changes
  drops. Decide whether to retain the last explicit mining preference across
  sessions or expose a small explicit Silk/Fortune mode toggle.
- **Restoration:** proposed default is restore the manual anchor when attack
  ends, only if no manual selection or authoritative inventory change occurred.
  Validate that this does not cause undesirable flicker or disrupt rapid mining.
- **Near-break reserve:** choose a remaining-durability threshold explicitly.
  It must be independent of Tweakeroo and respect worst-case cost.
- **Slot locks/manual bypass:** reserve deliberate utility selections and offer
  an intentional bypass. Do not infer locked state from an item's display name.
- **Irrelevant drop effects:** keep the supported vanilla equivalence table
  narrow and tested. A blanket exact-enchantment filter would preserve intent
  but unnecessarily reject faster equivalent axes/hoes/non-tools.

## Evidence and limits

Completed: exact installed-jar inspection, upstream 0.30.1 source comparison,
official client-artifact hash verification, vanilla mining/item/attribute and
interaction/server-code inspection, a static scan of 1,201 block loot tables,
and 11 Java float-arithmetic assertions. Inspected Fabric's official 26.3 and
testing documentation. No game process, server, local config, or world was
modified for this review.

Not completed: gameplay reproduction of Tweakeroo's historic mistakes,
candidate attribute parity in a real client, loot-equivalence implementation,
packet traces, server/plugin compatibility tests, or an auto-tool-switch mod.
The matrix is a scoped review of known failure classes, not a claim that every
possible datapack, server plugin, future game mechanic, or random outcome can
be statically enumerated.
