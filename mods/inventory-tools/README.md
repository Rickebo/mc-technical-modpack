# Inventory Tools

Client-side inventory sorting and stack consolidation for Minecraft 26.3,
Fabric Loader 0.20.1, and Fabric API 0.166.2+26.3.

When Technical Config is installed, **V+C** opens the shared Technical Mods
hub. Its Inventory section opens these settings, and its Hotkeys section
combines Inventory Tools bindings with the other client mods. Without the hub,
the standalone **J+C** shortcut and MaLiLib screen switcher remain available.

Open your player inventory and use the small **Sort** button or run
`/inventorytools sort`. Open the MaLiLib settings with **J, C** or
`/inventorytools gui`. **Autosort main inventory** can be toggled in the GUI or with
an assigned hotkey; it waits for the configured number of stable ticks after a storage
change and your last container interaction before acting.
`/inventorytools autosort 1` enables it and `... 0` disables it.

Sorting and autosort hotkeys are unbound by default to avoid conflicts with
Xaero's minimap and Auto Tool Switch. Assign them in **J,C → Hotkeys**. Existing
custom bindings are preserved. Key edits are saved when the settings screen
closes and again when Minecraft exits.

To reserve a slot for a particular item, hold the configurable **Reserve slot
modifier** (Alt by default) and left-click that item in your main inventory.
The slot shows an `R` marker. A reserved empty slot shows a faded remembered
item; click it again with the modifier to clear the reservation. Reservations
remember exact item components and persist per player and server (or local
save), including across dimensions. Autosort pauses while the modifier is held.
Sorting fills reserved stacks first and keeps at least one item in each matching
reserved slot when enough items are available. If the requested layout cannot
fit safely, the sort stops without changing inventory.

### Selecting and sorting chests

Look at a reachable chest, trapped chest, or barrel and run **`/it select`** (or
use its configurable hotkey). Selected storage is outlined in-world; selecting
it again removes it. Double-chest halves are one selection. The selection,
sort, and deposit hotkeys can be changed in the MaLiLib GUI. Use **`/it sort`**
to scan every selected chest and redistribute contents by category, placing
each category in the selected chest with the strongest existing affinity. The
defaults keep redstone mechanisms and rails together, wood/building materials,
earth, minerals, plants, food, mob drops, equipment, and other items in separate
groups. A small Sort button still sorts the currently open supported chest.

Chest work uses ordinary reachable block interaction and vanilla container
clicks. It does not walk to chests or bypass protection. The mod scans and
rechecks all selected storage before changing anything, and waits for a full
server inventory snapshot after each native click group and before opening the
next chest. It does not sort ender chests or
other shared/personal menus.

Use **`/it deposit`** to open a marking screen. Click your own stacks to mark
them, then close the inventory with E or Escape to start depositing. A visible
Cancel button exits marking without transferring anything. Deposits prefer a
chest containing the exact item, then a chest with items in the same category,
then an empty selected chest. If those chests have no room, the remainder stays
in your inventory. Bundles are left in place. Hotbar stacks are considered only
when you mark them explicitly.

Use **`/it cancel`** to stop at the next safe point, **`/it status`** to check
progress, **`/it clear`** to remove the selection, and **`/it recover`** to
reconcile an interrupted temporary storage operation. Recovery is saved per
player and world, follows the player across dimensions, and requires you to
return to the original dimension and explicitly invoke recovery. If a chest
open cannot be resolved before timeout, reconnect before starting another chest
operation. Recovery compares saved item states and leaves unmatched chest or
player contents untouched. Autosort
pauses while a chest workflow or deposit marking is active.

Before upgrading from 26.3, resolve any interrupted chest operations. A
multiplayer recovery journal created by 26.3 can only be recovered with the
26.3 client.

Player-inventory sorting and consolidation operate only on storage slots 9 through 35.
They sort stacks by item and components and combine compatible stacks up to
their actual stack limits. The hotbar order, armor, offhand, crafting grid,
and crafting result remain untouched. Autosort runs while playing or with a
standard chest-style window open, including
after shift-clicking items in either direction. It waits for an empty cursor,
released Shift/mouse buttons, and the configured quiet period after clicks or
drags. Screens without a complete, recognized main-inventory region defer sorting until they close. Hotbar placement
from your own vanilla transfers is respected; sorting never reorders the hotbar.

Each operation uses vanilla container-click prediction and server packets. The
mod completes each short click group with an empty cursor before yielding for
input and server corrections. If the server corrects the inventory, or the
screen/menu changes between groups, it cancels the remaining plan. A cursor
stack is not held across ticks. The hotbar is not used for automatic
consolidation.

Settings are saved in `config/inventory-tools.json`. Slot reservations are
stored under `config/inventory-tools/reservations/` in separate files for each
player and server or local save. Reserved main-storage slots are honored by
manual player-inventory sorting and autosort. While a chest is open, the same
modifier works on the player's visible main-inventory slots; the chest Sort
button still sorts only the chest.

## Verification

```sh
./gradlew test build
scripts/test-client.sh inventory-tools
```

The client game tests use a dedicated test server and check actual vanilla
inventory click packets and authoritative server inventory, sorting, stack
limits, component distinctions, reservations and empty markers, hotbar preservation, autosort debounce,
container deferral, cancellation between click groups, and the inventory button.
Chest-workflow tests use native server menus for mixed-category sorting, double
chest deduplication, barrels, trapped chests, a full player inventory loan,
deposit marking and its Cancel button, interrupted route/loan/deposit recovery,
wrong-scratch refusal, failed journal writes, reach and sneak guards, and the
timed-out-open retry fence. They verify server-side item totals, component
identity, exact player inventory restoration, and no dropped item entities.
Screenshots cover the selected-chest outline and deposit-marking UI. All
background client tests use Xvfb and the silent OpenAL backend.
Tests do not modify a user's Minecraft instance or world.
