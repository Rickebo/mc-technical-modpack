# Inventory Tools

Client-side inventory sorting and stack consolidation for Minecraft 26.3.

Open your player inventory and use the small **Sort** button, press **Y**, or run
`/inventorytools sort`. Open the MaLiLib settings with **J, C** or
`/inventorytools gui`. **Auto sort inventory** can be toggled in the GUI or with
**R**; it waits for the configured number of stable ticks after a storage
change before acting. `/inventorytools autosort 1` enables it and `... 0`
disables it.

Sorting and consolidation operate only on player storage slots 9 through 35.
They sort stacks by item and components and combine compatible stacks up to
their actual stack limits. The hotbar order, armor, offhand, crafting grid,
crafting result, and all container slots remain untouched. Autosort pauses while
any screen/container is open or the cursor carries an item, then resumes after
the inventory is safe to use.

Each operation uses vanilla container-click prediction and server packets. The
mod completes each short click group with an empty cursor before yielding for
input and server corrections. If the server corrects the inventory, or the
screen/menu changes between groups, it cancels the remaining plan. A cursor
stack is not held across ticks. The hotbar is not used for automatic
consolidation.

Settings are saved in `config/inventory-tools.json`.

## Verification

```sh
./gradlew test build
xvfb-run -a ./gradlew runClientGameTest
```

The client game test uses a dedicated test server and checks actual vanilla
inventory click packets and authoritative server inventory, sorting, stack
limits, component distinctions, hotbar preservation, autosort debounce,
container deferral, cancellation between click groups, and the player
inventory button. It does not modify a user's Minecraft instance or world.
