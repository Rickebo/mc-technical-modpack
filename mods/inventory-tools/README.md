# Inventory Tools

Client-side inventory sorting and stack consolidation for Minecraft 26.3.

Open your player inventory and use the small **Sort** button, press **Y**, or run
`/inventorytools sort`. Open the MaLiLib settings with **J, C** or
`/inventorytools gui`. **Autosort main inventory** can be toggled in the GUI or with
**R**; it waits for the configured number of stable ticks after a storage
change and your last container interaction before acting.
`/inventorytools autosort 1` enables it and `... 0` disables it.

To reserve a slot for a particular item, hold the configurable **Reserve slot
modifier** (Alt by default) and left-click that item in your main inventory.
The slot shows an `R` marker. A reserved empty slot shows a faded remembered
item; click it again with the modifier to clear the reservation. Reservations
remember exact item components and persist per player and server (or local
save), including across dimensions. Autosort pauses while the modifier is held.
Sorting fills reserved stacks first and keeps at least one item in each matching
reserved slot when enough items are available. If the requested layout cannot
fit safely, the sort stops without changing inventory.

Open a single or double chest and click the small **Sort** button at the top
right of its window to sort and combine the chest's contents. Chest sorting is
manual. Autosort affects only your main inventory, including while this chest
window is open. It also works while your inventory, shulker boxes, hoppers,
or other standard container screens are open. It never rearranges the container. Sorting never transfers items
between the two regions. The button also works with the standard chest-style menus used by ender chests and barrels.
Closing the chest or receiving a server correction cancels remaining work.
Specialized menus such as furnaces and shulker boxes do not get a chest-sort
button.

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
env -u WAYLAND_DISPLAY SDL_VIDEODRIVER=x11 xvfb-run -a ./gradlew runClientGameTest
```

The client game test uses a dedicated test server and checks actual vanilla
inventory click packets and authoritative server inventory, sorting, stack
limits, component distinctions, reservations and empty markers, hotbar preservation, autosort debounce,
container deferral, cancellation between click groups, and the player
inventory button. Chest tests use real single/double chest menus against a
dedicated server, including completely full chests, component-safe consolidation,
an occupied cursor, closing mid-sort, and automatic maintenance of main storage
after real shift-clicks in both directions, preserving the chest layout. They verify exact server-side item
totals and an unchanged player inventory. Tests do not modify a user's Minecraft
instance or world.
