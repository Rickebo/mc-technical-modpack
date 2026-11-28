package dev.rickebo.inventorytools;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.entity.player.Inventory;
import org.slf4j.LoggerFactory;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.*;

/** Client controls; every inventory edit is issued through vanilla's server-authoritative menu packets. */
public final class InventoryTools implements ClientModInitializer {
    public static final InventoryTools INSTANCE = new InventoryTools();

    public InventoryConfig config;
    private Job job;
    private long tick;
    private List<InventoryPlanner.Stack> observed;
    private long autoSortAt = -1;

    @Override public void onInitializeClient() {
        INSTANCE.config = InventoryConfig.load();
        GuiSettings.initialize();
        GuiSettings.readHotkeys();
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
        FabricLoader.getInstance().getModContainer("inventory_tools").ifPresent(container ->
                LoggerFactory.getLogger("inventory-tools").info("Loaded Inventory Tools {}", container.getMetadata().getVersion()));
    }

    public void requestManualSort(String origin) {
        Minecraft mc = Minecraft.getInstance();
        if (job != null) {
            tell("Inventory sort is already running.");
            return;
        }
        if (!canSort(mc, false)) {
            tell("Sort needs the player inventory open or no screen, an empty cursor, and no container menu.");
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
        if (!(mc.gui.screen() instanceof InventoryScreen) || !canSort(mc, false)) {
            tell("Sort is available in your player inventory only.");
            return;
        }
        startSort(mc, "inventory button", false);
    }

    public boolean shouldBlockContainerInput() {
        return job != null && job.ownsCursor;
    }

    /** Successful predicted clicks need no echo; any server correction stops the remaining plan. */
    public void onServerInventorySync() {
        if (job != null) job.cancelRequested = true;
    }

    public void resetAutoSortObservation() {
        autoSortAt = -1;
        Minecraft mc = Minecraft.getInstance();
        observed = mc.player == null ? null : snapshot(mc.player.getInventory());
    }

    private void tick(Minecraft mc) {
        tick++;
        if (mc.player == null || mc.level == null) {
            if (job != null) job.cancelRequested = true;
            job = null;
            observed = null;
            autoSortAt = -1;
            return;
        }

        if (job != null) {
            tickJob(mc);
            return;
        }

        List<InventoryPlanner.Stack> current = snapshot(mc.player.getInventory());
        if (observed == null) observed = current;
        else if (!observed.equals(current)) {
            observed = current;
            if (config.autoSort) autoSortAt = tick + config.debounceTicks;
        }

        if (config.autoSort && autoSortAt >= 0 && tick >= autoSortAt) {
            if (canSort(mc, true)) {
                autoSortAt = -1;
                startSort(mc, "autosort", true);
            } else {
                // Keep the work pending while a container, screen, or cursor interaction has control.
                autoSortAt = tick + 5;
            }
        }
    }

    private void tickJob(Minecraft mc) {
        if (job.cancelRequested || !isExpectedMenu(mc, job, false)) {
            recoverOrFinish(mc);
            return;
        }
        // Each planner operation is at most three clicks and ends with an empty
        // cursor. Keep those clicks together on the client thread, then yield
        // for input/network corrections before beginning another operation.
        int clicks = 0;
        while (job != null && job.nextStep < job.plan.steps().size()) {
            var step = job.plan.steps().get(job.nextStep);
            var now = snapshot(mc.player.getInventory());
            var carried = toPlanStack(mc.player.containerMenu.getCarried());
            if (!now.equals(step.before()) || !java.util.Objects.equals(carried, step.carriedBefore())) {
                recoverOrFinish(mc);
                return;
            }
            if (step.carriedBefore() == null) job.recoverySource = step.click().inventorySlot();
            job.ownsCursor = true;
            mc.gameMode.handleContainerInput(job.menu.containerId, step.click().inventorySlot(),
                    step.click().button(), ContainerInput.PICKUP, mc.player);
            var after = snapshot(mc.player.getInventory());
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
        List<InventoryPlanner.Stack> start = snapshot(mc.player.getInventory());
        InventoryPlanner.Plan plan;
        try {
            plan = InventoryPlanner.create(start);
        } catch (RuntimeException e) {
            LoggerFactory.getLogger("inventory-tools").error("Could not plan a safe inventory sort", e);
            if (!automatic) tell("Sort could not be planned safely; your inventory was left unchanged.");
            return;
        }
        if (plan.steps().isEmpty()) {
            if (!automatic) tell("Your main inventory is already sorted and consolidated.");
            return;
        }
        job = new Job(mc.player.inventoryMenu, plan, origin, automatic);
        LoggerFactory.getLogger("inventory-tools").debug("Starting {} sort with {} clicks", origin, plan.steps().size());
        if (!automatic) tell("Sorting your main inventory…");
    }

    private void recoverOrFinish(Minecraft mc) {
        if (job == null || mc.player == null) return;
        AbstractContainerMenu menu = mc.player.containerMenu;
        InventoryPlanner.Stack carried = toPlanStack(menu.getCarried());
        if (carried == null || !job.ownsCursor) {
            finish(mc, false);
            return;
        }
        Inventory inv = mc.player.getInventory();
        var preferred = new ArrayList<Integer>();
        if (job.recoverySource >= InventoryPlanner.FIRST_SLOT && job.recoverySource <= InventoryPlanner.LAST_SLOT)
            preferred.add(job.recoverySource);
        for (int slot = InventoryPlanner.FIRST_SLOT; slot <= InventoryPlanner.LAST_SLOT; slot++)
            if (!preferred.contains(slot)) preferred.add(slot);
        for (int inventorySlot : preferred) {
            var found = menu.findSlot(inv, inventorySlot);
            if (found.isEmpty()) continue;
            int menuSlot = found.getAsInt();
            var target = menu.slots.get(menuSlot);
            ItemStack existing = target.getItem();
            if (!target.mayPlace(menu.getCarried())) continue;
            if (!existing.isEmpty() && (!ItemStack.isSameItemSameComponents(existing, menu.getCarried())
                    || existing.getCount() >= Math.min(existing.getMaxStackSize(), target.getMaxStackSize(menu.getCarried())))) continue;
            int slotLimit = Math.min(menu.getCarried().getMaxStackSize(), target.getMaxStackSize(menu.getCarried()));
            int moved = Math.min(carried.count(), slotLimit - existing.getCount());
            InventoryPlanner.Stack existingValue = toPlanStack(existing);
            InventoryPlanner.Stack expectedSlot = existingValue == null ? carried.withCount(moved)
                    : existingValue.withCount(existing.getCount() + moved);
            InventoryPlanner.Stack expectedCursor = moved == carried.count() ? null
                    : carried.withCount(carried.count() - moved);
            job.recovery = new Recovery(menu, inventorySlot, menuSlot, expectedSlot, expectedCursor, tick);
            job.ownsCursor = true;
            mc.gameMode.handleContainerInput(menu.containerId, menuSlot, 0, ContainerInput.PICKUP, mc.player);
            acknowledgeRecovery(mc);
            if (job != null && job.recovery != null) {
                // A modified click implementation did not match vanilla prediction.
                // Leave the authoritative cursor accessible rather than blocking input.
                job.ownsCursor = false;
                finish(mc, false);
            }
            return;
        }
        job.ownsCursor = false;
        finish(mc, false);
        tell("Sort stopped; place the remaining cursor stack manually.");
    }

    private void acknowledgeRecovery(Minecraft mc) {
        if (job == null || job.recovery == null || mc.player == null) return;
        Recovery recovery = job.recovery;
        if (mc.player.containerMenu != recovery.menu) {
            job.recovery = null;
            job.cancelRequested = true;
            recoverOrFinish(mc);
            return;
        }
        InventoryPlanner.Stack actualSlot = toPlanStack(mc.player.getInventory().getItem(recovery.inventorySlot));
        InventoryPlanner.Stack actualCursor = toPlanStack(recovery.menu.getCarried());
        if (java.util.Objects.equals(actualSlot, recovery.expectedSlot)
                && java.util.Objects.equals(actualCursor, recovery.expectedCursor)) {
            job.recoverySource = recovery.inventorySlot;
            job.recovery = null;
            job.ownsCursor = actualCursor != null;
            if (actualCursor == null) finish(mc, false);
            else recoverOrFinish(mc);
        }
    }

    private boolean canSort(Minecraft mc, boolean automatic) {
        if (mc.player == null || mc.gameMode == null || mc.gameMode.isSpectator()
                || mc.player.containerMenu != mc.player.inventoryMenu) return false;
        if (!mc.player.containerMenu.getCarried().isEmpty()) return false;
        var screen = mc.gui.screen();
        return automatic ? screen == null : screen == null || screen instanceof InventoryScreen;
    }

    private boolean isExpectedMenu(Minecraft mc, Job current, boolean allowCursor) {
        if (mc.player == null || mc.gameMode == null) return false;
        if (current.menu != mc.player.inventoryMenu || mc.player.containerMenu != current.menu) return false;
        var screen = mc.gui.screen();
        if (current.automatic ? screen != null : screen != null && !(screen instanceof InventoryScreen)) return false;
        return allowCursor || mc.player.containerMenu.getCarried().isEmpty()
                || current.ownsCursor;
    }

    private void finish(Minecraft mc, boolean completed) {
        boolean automatic = job != null && job.automatic;
        boolean hadActions = job != null && job.nextStep > 0;
        job = null;
        if (mc.player != null) observed = snapshot(mc.player.getInventory());
        if (automatic && hadActions && config.autoSort) autoSortAt = tick + config.debounceTicks;
        if (completed && !automatic) tell("Inventory sorted and compatible stacks combined.");
        else if (!automatic) tell("Inventory sort cancelled; completed changes are kept.");
    }

    private static List<InventoryPlanner.Stack> snapshot(Inventory inventory) {
        var values = new ArrayList<InventoryPlanner.Stack>(InventoryPlanner.SLOT_COUNT);
        for (int slot = InventoryPlanner.FIRST_SLOT; slot <= InventoryPlanner.LAST_SLOT; slot++)
            values.add(toPlanStack(inventory.getItem(slot)));
        return values;
    }

    private static InventoryPlanner.Stack toPlanStack(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        DataComponentMap components = DataComponentMap.builder().addAll(stack.getComponents()).build();
        return new InventoryPlanner.Stack(stack.getItem(), components, id, stack.getCount(), stack.getMaxStackSize());
    }

    private static void tell(String message) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) mc.player.sendOverlayMessage(Component.literal(message));
    }

    private record Recovery(AbstractContainerMenu menu, int inventorySlot, int menuSlot,
                            InventoryPlanner.Stack expectedSlot, InventoryPlanner.Stack expectedCursor,
                            long sentTick) { }

    private static final class Job {
        final AbstractContainerMenu menu;
        final InventoryPlanner.Plan plan;
        final String origin;
        final boolean automatic;
        int nextStep;
        int recoverySource = -1;
        Recovery recovery;
        boolean ownsCursor;
        boolean cancelRequested;

        Job(AbstractContainerMenu menu, InventoryPlanner.Plan plan, String origin, boolean automatic) {
            this.menu = menu;
            this.plan = plan;
            this.origin = origin;
            this.automatic = automatic;
        }
    }
}
