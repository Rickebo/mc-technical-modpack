package dev.rickebo.inventorytools;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.blaze3d.platform.InputConstants;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import org.lwjgl.sdl.SDLMouse;
import org.slf4j.LoggerFactory;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.*;

/** Client controls; every inventory edit is issued through vanilla's server-authoritative menu packets. */
public final class InventoryTools implements ClientModInitializer {
    public static final InventoryTools INSTANCE = new InventoryTools();

    public InventoryConfig config;
    private Job job;
    private long tick;
    private List<InventoryPlanner.Stack> observed;
    private AbstractContainerMenu observedMenu;
    private long autoSortAt = -1;
    private long lastInteractionTick = -1000;
    private final InventoryReservations reservations = new InventoryReservations();

    @Override public void onInitializeClient() {
        INSTANCE.config = InventoryConfig.load();
        GuiSettings.readHotkeys();
        GuiSettings.initialize();
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents.CLIENT_STOPPING.register(
                client -> INSTANCE.config.save());
        ClientTickEvents.END_CLIENT_TICK.register(INSTANCE::tick);
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registry) -> dispatcher.register(
                literal("inventorytools")
                        .then(literal("gui").executes(ctx -> {
                            Minecraft.getInstance().schedule(GuiSettings::open);
                            return 1;
                        }))
                        .then(literal("sort").executes(ctx -> {
                            Minecraft.getInstance().schedule(() -> INSTANCE.requestManualSort("command"));
                            return 1;
                        }))
                        .then(literal("autosort").then(argument("enabled", IntegerArgumentType.integer(0, 1)).executes(ctx -> {
                            INSTANCE.config.autoSort = IntegerArgumentType.getInteger(ctx, "enabled") == 1;
                            GuiSettings.refresh();
                            INSTANCE.resetAutoSortObservation();
                            INSTANCE.config.save();
                            ctx.getSource().sendFeedback(Component.literal("Inventory autosort " + (INSTANCE.config.autoSort ? "enabled" : "disabled")));
                            return 1;
                        })))));
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registry) -> dispatcher.register(
                literal("it")
                        .executes(ctx -> { ctx.getSource().sendFeedback(Component.literal("/it select | sort | cancel | deposit | clear | status | recover")); return 1; })
                        .then(literal("select").executes(ctx -> { Minecraft.getInstance().schedule(() -> INSTANCE.selectChestUnderCrosshair()); return 1; }))
                        .then(literal("sort").executes(ctx -> { Minecraft.getInstance().schedule(() -> ChestAutomation.INSTANCE.startSort()); return 1; }))
                        .then(literal("cancel").executes(ctx -> { Minecraft.getInstance().schedule(() -> ChestAutomation.INSTANCE.cancel()); return 1; }))
                        .then(literal("deposit").executes(ctx -> { Minecraft.getInstance().schedule(() -> ChestAutomation.INSTANCE.beginDepositMarking()); return 1; }))
                        .then(literal("clear").executes(ctx -> { Minecraft.getInstance().schedule(() -> ChestAutomation.INSTANCE.clearSelection()); return 1; }))
                        .then(literal("status").executes(ctx -> { Minecraft.getInstance().schedule(() -> ChestAutomation.INSTANCE.reportStatus()); return 1; }))
                        .then(literal("recover").executes(ctx -> { Minecraft.getInstance().schedule(() -> ChestAutomation.INSTANCE.recover()); return 1; }))));
        FabricLoader.getInstance().getModContainer("inventory_tools").ifPresent(container ->
                LoggerFactory.getLogger("inventory-tools").info("Loaded Inventory Tools {}", container.getMetadata().getVersion()));
    }

    public void requestManualSort(String origin) {
        Minecraft mc = Minecraft.getInstance();
        if (ChestAutomation.INSTANCE.isBusy()) {
            tell("Chest workflow is active; cancel it before sorting another inventory.");
            return;
        }
        if (ChestAutomation.INSTANCE.hasPendingRecovery(mc)) {
            tell("Resolve the saved chest recovery with /it recover before sorting this inventory.");
            return;
        }
        if (job != null && job.automatic && job.cancelRequested) recoverOrFinish(mc);
        if (job != null) {
            tell("Inventory sort is already running.");
            return;
        }
        if (!canSort(mc)) {
            tell("Sort needs your inventory or a chest, with an empty cursor.");
            return;
        }
        startSort(mc, origin, false);
    }

    public void toggleAutoSort() {
        config.autoSort = !config.autoSort;
        GuiSettings.refresh();
        resetAutoSortObservation();
        config.save();
        tell("Inventory autosort " + (config.autoSort ? "enabled" : "disabled"));
    }

    /** Called by the inventory-screen button. */
    public void sortFromInventoryScreen() {
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.gui.screen() instanceof InventoryScreen) || !canSort(mc)) {
            tell("Sort is available in your player inventory only.");
            return;
        }
        requestManualSort("inventory button");
    }

    public void sortFromChestScreen() {
        if (Minecraft.getInstance().gui.screen() instanceof ContainerScreen)
            requestManualSort("chest button");
    }

    public boolean shouldBlockContainerInput() {
        return job != null && job.ownsCursor || ChestAutomation.INSTANCE.shouldBlockContainerInput();
    }

    /** Successful predicted clicks need no echo; any server correction stops the remaining plan. */
    public void onServerInventorySync() {
        if (job != null) job.cancelRequested = true;
        ChestAutomation.INSTANCE.onPartialInventorySync();
    }

    public void onServerInventoryContent(ClientboundContainerSetContentPacket packet) {
        if (job != null) job.cancelRequested = true;
        ChestAutomation.INSTANCE.onFullInventoryContent(packet);
    }

    /** Native screen input restarts the quiet period; our packet clicks do not call this. */
    public void onContainerInteraction() {
        lastInteractionTick = tick;
        if (job != null && job.automatic) job.cancelRequested = true;
        ChestAutomation.INSTANCE.onUserInteraction();
    }

    private boolean interactionBusy(Minecraft mc) {
        if (!(mc.gui.screen() instanceof AbstractContainerScreen<?>)) return false;
        int mouseButtons = SDLMouse.SDL_GetMouseState(null, null);
        return tick - lastInteractionTick < config.debounceTicks
                || (mouseButtons & SDLMouse.SDL_BUTTON_LMASK) != 0
                || (mouseButtons & SDLMouse.SDL_BUTTON_RMASK) != 0
                || InputConstants.isKeyDown(InputConstants.KEY_LSHIFT)
                || InputConstants.isKeyDown(InputConstants.KEY_RSHIFT)
                || ReservationModifier.parse(config.reservationModifier).isPhysicallyDown();
    }

    public void resetAutoSortObservation() {
        autoSortAt = config != null && config.autoSort ? tick + config.debounceTicks : -1;
        Minecraft mc = Minecraft.getInstance();
        observed = mc.player == null ? null : snapshot(mc.player.getInventory());
    }

    private void tick(Minecraft mc) {
        tick++;
        ChestAutomation.INSTANCE.tick(mc, tick);
        if (mc.player == null || mc.level == null) {
            if (job != null) job.cancelRequested = true;
            job = null;
            observed = null;
            observedMenu = null;
            autoSortAt = -1;
            return;
        }
        reservations.refreshContext(mc);
        if (ChestAutomation.INSTANCE.isBusy()) return;
        if (observedMenu != mc.player.containerMenu) {
            observedMenu = mc.player.containerMenu;
            if (config.autoSort) autoSortAt = tick + config.debounceTicks;
        }

        if (job != null) {
            tickJob(mc);
            return;
        }

        List<InventoryPlanner.Stack> current = snapshot(mc.player.getInventory());
        if (observed == null) {
            observed = current;
            if (config.autoSort) autoSortAt = tick + config.debounceTicks;
        } else if (!observed.equals(current)) {
            observed = current;
            if (config.autoSort) autoSortAt = tick + config.debounceTicks;
        }

        if (!config.autoSort || ChestAutomation.INSTANCE.isBusy() || ChestAutomation.INSTANCE.hasPendingRecovery(mc)
                || interactionBusy(mc) || !canSort(mc)) return;
        if (autoSortAt >= 0 && tick >= autoSortAt) {
            autoSortAt = -1;
            startSort(mc, "inventory autosort", true, false);
        }
    }

    private void tickJob(Minecraft mc) {
        if (job.cancelRequested || (job.automatic && (!config.autoSort || interactionBusy(mc)))
                || !isExpectedMenu(mc, job, false)) {
            recoverOrFinish(mc);
            return;
        }
        // Each planner operation is at most three clicks and ends with an empty
        // cursor. Keep those clicks together on the client thread, then yield
        // for input/network corrections before beginning another operation.
        int clicks = 0;
        while (job != null && job.nextStep < job.plan.steps().size()) {
            var step = job.plan.steps().get(job.nextStep);
            var now = snapshot(job.menu, job.firstSlot, job.slotCount);
            var carried = toPlanStack(mc.player.containerMenu.getCarried());
            if (!now.equals(step.before()) || !java.util.Objects.equals(carried, step.carriedBefore())) {
                recoverOrFinish(mc);
                return;
            }
            if (step.carriedBefore() == null) job.recoverySource = step.click().inventorySlot();
            job.ownsCursor = true;
            mc.gameMode.handleContainerInput(job.menu.containerId, step.click().inventorySlot(),
                    step.click().button(), ContainerInput.PICKUP, mc.player);
            var after = snapshot(job.menu, job.firstSlot, job.slotCount);
            var cursorAfter = toPlanStack(job.menu.getCarried());
            if (!after.equals(step.after()) || !java.util.Objects.equals(cursorAfter, step.carriedAfter())) {
                recoverOrFinish(mc);
                return;
            }
            job.nextStep++;
            job.ownsCursor = cursorAfter != null;
            if (!job.ownsCursor) break;
            if (++clicks >= 3) {
                recoverOrFinish(mc);
                return;
            }
        }
        if (job != null && job.nextStep >= job.plan.steps().size()) finish(mc, true);
    }

    private void startSort(Minecraft mc, String origin, boolean automatic) {
        startSort(mc, origin, automatic, mc.player.containerMenu instanceof ChestMenu);
    }

    private void startSort(Minecraft mc, String origin, boolean automatic, boolean chest) {
        var menu = mc.player.containerMenu;
        int firstSlot = chest ? 0 : playerStorageStart(mc);
        int slotCount = chest ? ((ChestMenu) menu).getRowCount() * 9 : InventoryPlanner.SLOT_COUNT;
        List<InventoryPlanner.Stack> start = snapshot(menu, firstSlot, slotCount);
        InventoryPlanner.Plan plan;
        try {
            var planReservations = new java.util.HashMap<Integer, InventoryPlanner.Stack>();
            if (!chest) reservations.plannerSnapshot(mc).forEach((inventorySlot, marker) ->
                    planReservations.put(firstSlot + inventorySlot - InventoryPlanner.FIRST_SLOT, marker));
            plan = InventoryPlanner.create(start, firstSlot,
                    planReservations);
        } catch (RuntimeException e) {
            LoggerFactory.getLogger("inventory-tools").warn("Could not plan a safe inventory sort: {}", e.getMessage());
            if (chest || !reservations.hasReservations(mc)) {
                if (!automatic) tell("Sort could not be planned safely; your inventory was left unchanged.");
            } else {
                tell("Reserved-slot conflict; sort stopped and your items were left unchanged.");
            }
            return;
        }
        if (plan.steps().isEmpty()) {
            if (!automatic) tell("Storage is already sorted and consolidated.");
            return;
        }
        job = new Job(menu, firstSlot, slotCount, chest, plan, origin, automatic);
        LoggerFactory.getLogger("inventory-tools").debug("Starting {} sort with {} clicks", origin, plan.steps().size());
        if (!automatic) tell(chest ? "Sorting chest…" : "Sorting your main inventory…");
    }

    private void recoverOrFinish(Minecraft mc) {
        if (job == null || mc.player == null) return;
        var menu = mc.player.containerMenu;
        if (menu != job.menu || !job.ownsCursor || menu.getCarried().isEmpty()) {
            finish(mc, false);
            return;
        }
        // Recover only into the same region, never across the chest/player boundary.
        var slots = new ArrayList<Integer>();
        if (job.recoverySource >= job.firstSlot && job.recoverySource < job.firstSlot + job.slotCount)
            slots.add(job.recoverySource);
        for (int slot = job.firstSlot; slot < job.firstSlot + job.slotCount; slot++)
            if (!slots.contains(slot)) slots.add(slot);
        for (int slot : slots) {
            var target = menu.slots.get(slot);
            var carried = menu.getCarried();
            var existing = target.getItem();
            if (!target.mayPlace(carried)) continue;
            int limit = Math.min(carried.getMaxStackSize(), target.getMaxStackSize(carried));
            if (!existing.isEmpty() && (!ItemStack.isSameItemSameComponents(existing, carried)
                    || existing.getCount() >= limit)) continue;
            int before = carried.getCount();
            mc.gameMode.handleContainerInput(menu.containerId, slot, 0, ContainerInput.PICKUP, mc.player);
            if (menu.getCarried().isEmpty()) {
                finish(mc, false);
                return;
            }
            if (menu.getCarried().getCount() >= before) break;
        }
        job.ownsCursor = false;
        finish(mc, false);
        tell("Sort stopped; place the remaining cursor stack manually.");
    }

    private boolean canSort(Minecraft mc) {
        if (ChestAutomation.INSTANCE.isBusy() || mc.player == null || mc.gameMode == null || mc.gameMode.isSpectator()
                || !mc.player.containerMenu.getCarried().isEmpty()) return false;
        return playerStorageStart(mc) >= 0 && isPlayerStorageScreen(mc);
    }

    /** Locate the real player slots rather than assuming a particular container layout. */
    private static int playerStorageStart(Minecraft mc) {
        var menu = mc.player.containerMenu;
        for (int first = 0; first + InventoryPlanner.SLOT_COUNT <= menu.slots.size(); first++) {
            Slot slot = menu.slots.get(first);
            if (slot.container != mc.player.getInventory() || slot.getContainerSlot() != InventoryPlanner.FIRST_SLOT) continue;
            for (int offset = 0; offset < InventoryPlanner.SLOT_COUNT; offset++) {
                Slot next = menu.slots.get(first + offset);
                if (next.container != mc.player.getInventory()
                        || next.getContainerSlot() != InventoryPlanner.FIRST_SLOT + offset) return -1;
            }
            return first;
        }
        return -1;
    }

    private static boolean isPlayerStorageScreen(Minecraft mc) {
        var screen = mc.gui.screen();
        return screen == null ? mc.player.containerMenu == mc.player.inventoryMenu
                : screen instanceof AbstractContainerScreen<?> container
                    && container.getMenu() == mc.player.containerMenu;
    }

    private boolean isExpectedMenu(Minecraft mc, Job current, boolean allowCursor) {
        if (mc.player == null || mc.gameMode == null || mc.gameMode.isSpectator()
                || mc.player.containerMenu != current.menu) return false;
        if (!isPlayerStorageScreen(mc) || (!current.chest && playerStorageStart(mc) != current.firstSlot)) return false;
        return allowCursor || current.menu.getCarried().isEmpty() || current.ownsCursor;
    }

    private void finish(Minecraft mc, boolean completed) {
        boolean automatic = job != null && job.automatic;
        boolean chest = job != null && job.chest;
        if (mc.player != null) {
            if (!chest) observed = snapshot(mc.player.getInventory());
        }
        if (!completed && automatic && config.autoSort) {
            autoSortAt = tick + config.debounceTicks;
        }
        job = null;
        if (completed && !automatic) tell(chest ? "Chest sorted and compatible stacks combined." : "Inventory sorted and compatible stacks combined.");
        else if (!automatic) tell("Sort cancelled; completed changes are kept.");
    }

    private static List<InventoryPlanner.Stack> snapshot(Inventory inventory) {
        var values = new ArrayList<InventoryPlanner.Stack>(InventoryPlanner.SLOT_COUNT);
        for (int slot = InventoryPlanner.FIRST_SLOT; slot <= InventoryPlanner.LAST_SLOT; slot++)
            values.add(toPlanStack(inventory.getItem(slot)));
        return values;
    }

    private static List<InventoryPlanner.Stack> snapshot(AbstractContainerMenu menu, int first, int count) {
        var values = new ArrayList<InventoryPlanner.Stack>(count);
        for (int slot = first; slot < first + count; slot++) values.add(toPlanStack(menu.slots.get(slot).getItem()));
        return values;
    }

    static InventoryPlanner.Stack toPlanStack(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        DataComponentMap components = DataComponentMap.builder().addAll(stack.getComponents()).build();
        return new InventoryPlanner.Stack(stack.getItem(), components, id, stack.getCount(), stack.getMaxStackSize());
    }

    /** Intercepts the configured modifier + left click on a player main-storage slot. */
    public boolean interceptReservationClick(AbstractContainerScreen<?> screen, MouseButtonEvent event) {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT
                || !ReservationModifier.parse(config.reservationModifier).isDown(event)) return false;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return false;
        var menu = screen.getMenu();
        if (menu != mc.player.containerMenu || playerStorageStart(mc) < 0) return false;

        int left = ((dev.rickebo.inventorytools.mixin.AbstractContainerScreenAccessor) screen).inventorytools$leftPos();
        int top = ((dev.rickebo.inventorytools.mixin.AbstractContainerScreenAccessor) screen).inventorytools$topPos();
        Slot clicked = null;
        for (Slot slot : menu.slots) {
            if (slot.container != mc.player.getInventory()) continue;
            int inventorySlot = slot.getContainerSlot();
            if (inventorySlot < InventoryPlanner.FIRST_SLOT || inventorySlot > InventoryPlanner.LAST_SLOT) continue;
            int x = left + slot.x;
            int y = top + slot.y;
            if (event.x() >= x && event.x() < x + 16 && event.y() >= y && event.y() < y + 16) {
                clicked = slot;
                break;
            }
        }
        if (clicked == null) return false;
        onContainerInteraction();
        if (job != null) job.cancelRequested = true;
        if (job != null && job.ownsCursor) {
            tell("Wait for the current sort click to finish before changing reservations.");
            return true;
        }
        if (!mc.player.containerMenu.getCarried().isEmpty()) {
            tell("Clear your cursor before changing a reserved slot.");
            return true;
        }
        int slotIndex = clicked.getContainerSlot();
        InventoryReservations.ToggleResult result = reservations.toggle(slotIndex, clicked.getItem(), mc);
        switch (result) {
            case ADDED -> tell("Reserved slot " + (slotIndex + 1) + " for " + clicked.getItem().getHoverName().getString() + ".");
            case REMOVED -> tell("Unreserved slot " + (slotIndex + 1) + ".");
            case EMPTY_SLOT -> tell("Place one item in this slot before reserving it.");
            case NO_WORLD -> tell("Reservations are available after joining a world.");
        }
        observed = snapshot(mc.player.getInventory());
        if (config.autoSort) autoSortAt = tick + config.debounceTicks;
        return true;
    }

    public boolean isDepositMarking() { return ChestAutomation.INSTANCE.isMarkingDeposit(); }

    public void selectChestUnderCrosshair() { ChestAutomation.INSTANCE.selectChestUnderCrosshair(); }

    public boolean isChestWorkflowActive() { return ChestAutomation.INSTANCE.isBusy(); }

    public boolean canCloseDuringWorkflow() { return ChestAutomation.INSTANCE.canCloseDuringWorkflow(); }

    public boolean isDepositMarked(Slot slot) { return ChestAutomation.INSTANCE.isDepositMarked(slot); }

    public boolean interceptDepositClick(AbstractContainerScreen<?> screen, MouseButtonEvent event) {
        return ChestAutomation.INSTANCE.interceptDepositClick(screen, event);
    }

    public boolean isDepositCancelButtonClick(AbstractContainerScreen<?> screen, MouseButtonEvent event) {
        return ChestAutomation.INSTANCE.isDepositCancelButtonClick(screen, event);
    }

    public void cancelDepositMarkingFromButton() { ChestAutomation.INSTANCE.cancelDepositMarkingFromButton(); }

    public void inventoryScreenRemoved() { ChestAutomation.INSTANCE.inventoryScreenRemoved(); }

    boolean hasInventoryJob() { return job != null; }

    java.util.Set<Integer> reservationsForChestTools(Minecraft mc) {
        var reserved = new java.util.HashSet<Integer>();
        for (int slot = InventoryPlanner.FIRST_SLOT; slot <= InventoryPlanner.LAST_SLOT; slot++)
            if (reservations.isReserved(slot, mc)) reserved.add(slot);
        return reserved;
    }

    /** Returns the remembered item for rendering a marker, or EMPTY for ordinary slots. */
    public ItemStack reservationMarker(AbstractContainerScreen<?> screen, Slot slot) {
        Minecraft mc = Minecraft.getInstance();
        if (!isPlayerStorageSlot(screen, slot, mc)) return ItemStack.EMPTY;
        return reservations.get(slot.getContainerSlot(), mc);
    }

    public boolean reservationConflict(AbstractContainerScreen<?> screen, Slot slot) {
        Minecraft mc = Minecraft.getInstance();
        if (!isPlayerStorageSlot(screen, slot, mc)) return false;
        ItemStack remembered = reservations.get(slot.getContainerSlot(), mc);
        ItemStack current = slot.getItem();
        return !remembered.isEmpty() && !current.isEmpty() && !ItemStack.isSameItemSameComponents(remembered, current);
    }

    private boolean isPlayerStorageSlot(AbstractContainerScreen<?> screen, Slot slot, Minecraft mc) {
        if (mc.player == null || mc.level == null || slot.container != mc.player.getInventory()) return false;
        int slotIndex = slot.getContainerSlot();
        return screen.getMenu() == mc.player.containerMenu && playerStorageStart(mc) >= 0
                && slotIndex >= InventoryPlanner.FIRST_SLOT
                && slotIndex <= InventoryPlanner.LAST_SLOT && reservations.isReserved(slotIndex, mc);
    }

    private static void tell(String message) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) mc.player.sendOverlayMessage(Component.literal(message));
    }

    private static final class Job {
        final AbstractContainerMenu menu;
        final int firstSlot;
        final int slotCount;
        final boolean chest;
        final InventoryPlanner.Plan plan;
        final String origin;
        final boolean automatic;
        int nextStep;
        int recoverySource = -1;
        boolean ownsCursor;
        boolean cancelRequested;

        Job(AbstractContainerMenu menu, int firstSlot, int slotCount, boolean chest, InventoryPlanner.Plan plan, String origin, boolean automatic) {
            this.menu = menu;
            this.firstSlot = firstSlot;
            this.slotCount = slotCount;
            this.chest = chest;
            this.plan = plan;
            this.origin = origin;
            this.automatic = automatic;
        }
    }
}
