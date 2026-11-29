package dev.rickebo.autotool;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.lang.reflect.Method;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.HashedStack;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.BoatItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.tags.FluidTags;
import it.unimi.dsi.fastutil.ints.Int2ObjectMaps;

/** Places one native boat from the player's inventory, mounts it, and safely restores a temporary swap. */
public final class AutoBoatController {
    public static final AutoBoatController INSTANCE = new AutoBoatController();
    private static final int TRANSACTION_TIMEOUT_TICKS = 100;
    private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger("auto-tool-switch");

    private enum Phase { IDLE, WAIT_SWAP_SYNC, PLACE, WAIT_USE_SYNC, WAIT_BOAT, WAIT_MOUNT, WAIT_RESTORE_SYNC, RESTORE_ONLY }

    private Phase phase = Phase.IDLE;
    private LocalPlayer player;
    private ClientLevel level;
    private int originalHotbarSlot = -1;
    private int boatHotbarSlot = -1;
    private int sourceInventorySlot = -1;
    private int sourceMenuSlot = -1;
    private ItemStack originalHeld = ItemStack.EMPTY;
    private ItemStack sourceBoat = ItemStack.EMPTY;
    private BlockPos waterBlock;
    private Vec3 waterPoint;
    private Set<UUID> boatsBefore = Set.of();
    private AbstractBoat targetBoat;
    private boolean swapConfirmed;
    private boolean useConsumed;
    private boolean restoreRequested;
    private boolean restorationSyncConfirmed;
    private int syncRetries;
    private boolean issuingNativeUse;
    private boolean issuingNativeMount;
    private boolean handledThisPress;
    private int age;
    private long callbackCount;

    private AutoBoatController() { }

    public void initialize() {
        UseBlockCallback.EVENT.register(this::onUseBlock);
        UseEntityCallback.EVENT.register(this::onUseEntity);
        UseItemCallback.EVENT.register(this::onUseItem);
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> abandon());
    }

    private InteractionResult onUseBlock(net.minecraft.world.entity.player.Player usedBy,
                                         Level usedIn, InteractionHand hand,
                                         BlockHitResult hit) {
        Minecraft mc = Minecraft.getInstance();
        if (!usedIn.isClientSide() || mc.player == null || mc.level == null
                || usedBy != mc.player || hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        callbackCount++;
        trace("UseBlock event hit=" + hit.getBlockPos() + " phase=" + phase + " held=" + mc.player.getMainHandItem());
        if (phase != Phase.IDLE) return InteractionResult.FAIL;
        if (issuingNativeUse) return InteractionResult.PASS;
        BlockHitResult water = waterHit(mc.player, mc.level);
        trace("UseBlock fluid ray=" + (water == null ? "miss" : water.getBlockPos()));
        if (water != null && handledThisPress && mc.options.keyUse.isDown()) {
            trace("Suppressing repeated water block use until release");
            return InteractionResult.FAIL;
        }
        if (!eligible(mc)) { trace("UseBlock not eligible"); return InteractionResult.PASS; }
        if (water == null) return InteractionResult.PASS;
        return begin(mc, water) ? InteractionResult.FAIL : InteractionResult.PASS;
    }

    private InteractionResult onUseItem(net.minecraft.world.entity.player.Player usedBy,
                                        Level usedIn, InteractionHand hand) {
        Minecraft mc = Minecraft.getInstance();
        if (!usedIn.isClientSide() || mc.player == null || mc.level == null
                || usedBy != mc.player || hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        callbackCount++;
        trace("UseItem event phase=" + phase + " held=" + mc.player.getMainHandItem());
        if (issuingNativeUse) return InteractionResult.PASS;
        if (phase != Phase.IDLE) return InteractionResult.FAIL;
        BlockHitResult water = waterHit(mc.player, mc.level);
        trace("UseItem fluid ray=" + (water == null ? "miss" : water.getBlockPos()));
        if (water != null && handledThisPress && mc.options.keyUse.isDown()) {
            trace("Suppressing repeated water item use until release");
            return InteractionResult.FAIL;
        }
        if (!eligible(mc)) { trace("UseItem not eligible"); return InteractionResult.PASS; }
        if (water == null) return InteractionResult.PASS;
        return begin(mc, water) ? InteractionResult.FAIL : InteractionResult.PASS;
    }

    private InteractionResult onUseEntity(net.minecraft.world.entity.player.Player usedBy,
                                          Level usedIn, InteractionHand hand,
                                          net.minecraft.world.entity.Entity target,
                                          EntityHitResult hit) {
        Minecraft mc = Minecraft.getInstance();
        if (!usedIn.isClientSide() || mc.player == null || mc.level == null
                || usedBy != mc.player || hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        if (issuingNativeMount) return InteractionResult.PASS;
        if (phase != Phase.IDLE || (handledThisPress && mc.options.keyUse.isDown())) {
            trace("Suppressing entity use during Auto Boat transaction: " + target);
            return InteractionResult.FAIL;
        }
        return InteractionResult.PASS;
    }

    private boolean eligible(Minecraft mc) {
        boolean result = AutoToolSwitch.INSTANCE.config != null && AutoToolSwitch.INSTANCE.config.autoBoat
                && !handledThisPress && mc.player != null && mc.level != null && mc.gameMode != null
                && mc.gui.screen() == null && mc.player.containerMenu == mc.player.inventoryMenu
                && mc.player.containerMenu.getCarried().isEmpty() && !mc.player.isCrouching()
                && !mc.player.isUsingItem() && mc.player.getVehicle() == null
                && !InventoryToolsBridge.chestWorkflowActive()
                && mc.gameMode.getPlayerMode() != net.minecraft.world.level.GameType.CREATIVE
                && mc.gameMode.getPlayerMode() != net.minecraft.world.level.GameType.SPECTATOR;
        trace("Eligibility=" + result + " config=" + AutoToolSwitch.INSTANCE.config
                + " master=" + (AutoToolSwitch.INSTANCE.config != null && AutoToolSwitch.INSTANCE.config.enabled)
                + " autoBoat=" + (AutoToolSwitch.INSTANCE.config != null && AutoToolSwitch.INSTANCE.config.autoBoat)
                + " screen=" + (mc.gui.screen() != null) + " menu=" + (mc.player == null ? null : mc.player.containerMenu)
                + " cursorEmpty=" + (mc.player != null && mc.player.containerMenu.getCarried().isEmpty())
                + " sneaking=" + (mc.player != null && mc.player.isCrouching())
                + " using=" + (mc.player != null && mc.player.isUsingItem())
                + " vehicle=" + (mc.player == null ? null : mc.player.getVehicle())
                + " heldUntilRelease=" + handledThisPress);
        return result;
    }

    /** Use the same outline/fluid/reach ray as BoatItem, so solid blocks still occlude water. */
    static BlockHitResult waterHit(LocalPlayer player, Level level) {
        Vec3 eye = player.getEyePosition();
        Vec3 end = eye.add(player.getViewVector(1.0F).scale(player.blockInteractionRange()));
        BlockHitResult hit = level.clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE,
                ClipContext.Fluid.ANY, player));
        if (hit.getType() != net.minecraft.world.phys.HitResult.Type.BLOCK
                || !level.getFluidState(hit.getBlockPos()).is(FluidTags.WATER)) {
            trace("Fluid ray rejected raw=" + hit.getType() + " pos=" + hit.getBlockPos()
                    + " fluid=" + level.getFluidState(hit.getBlockPos()) + " eye=" + eye + " end=" + end);
            return null;
        }

        Minecraft mc = Minecraft.getInstance();
        if (mc.hitResult instanceof EntityHitResult entityHit && entityHit.getEntity() != player
                && entityHit.getLocation().distanceToSqr(eye) <= hit.getLocation().distanceToSqr(eye)) {
            trace("Fluid ray blocked by entity=" + entityHit.getEntity() + " entityHit=" + entityHit.getLocation()
                    + " fluidHit=" + hit.getLocation());
            return null;
        }
        return hit;
    }

    private boolean begin(Minecraft mc, BlockHitResult hit) {
        LocalPlayer local = mc.player;
        InventoryMenu menu = local.inventoryMenu;
        int selected = local.getInventory().getSelectedSlot();
        int boatSlot = -1;
        for (int offset = 0; offset < 9; offset++) {
            int slot = (selected + offset) % 9;
            if (isBoat(local.getInventory().getItem(slot))) { boatSlot = slot; break; }
        }
        int sourceSlot = -1;
        if (boatSlot < 0) {
            if (local.isCreative()) return false;
            for (int slot = 9; slot < 36; slot++) {
                if (isBoat(local.getInventory().getItem(slot))) { sourceSlot = slot; break; }
            }
            if (sourceSlot < 0) { trace("No boat in hotbar or main inventory"); return false; }
            sourceMenuSlot = menuSlotForInventorySlot(menu, local, sourceSlot);
            if (sourceMenuSlot < 0) { trace("Could not map inventory slot " + sourceSlot + " to inventory menu"); return false; }
        }

        ItemStack boatStack = local.getInventory().getItem(boatSlot >= 0 ? boatSlot : sourceSlot);
        if (!isBoat(boatStack)) return false;
        player = local;
        level = mc.level;
        originalHotbarSlot = selected;
        boatHotbarSlot = boatSlot >= 0 ? boatSlot : selected;
        sourceInventorySlot = sourceSlot;
        originalHeld = local.getInventory().getItem(selected).copy();
        sourceBoat = boatStack.copy();
        waterBlock = hit.getBlockPos().immutable();
        waterPoint = hit.getLocation();
        boatsBefore = new HashSet<>();
        AABB search = around(waterPoint, 5.0);
        for (AbstractBoat boat : level.getEntitiesOfClass(AbstractBoat.class, search, AbstractBoat::isAlive))
            boatsBefore.add(boat.getUUID());
        targetBoat = null;
        age = 0;
        handledThisPress = true;

        if (sourceSlot >= 0) {
            trace("Borrowing boat source=" + sourceSlot + " menu=" + sourceMenuSlot + " hotbar=" + originalHotbarSlot);
            phase = Phase.WAIT_SWAP_SYNC;
            syncRetries = 0;
            mc.gameMode.handleContainerInput(menu.containerId, sourceMenuSlot,
                    originalHotbarSlot, ContainerInput.SWAP, local);
            requestFullSync(mc, menu);
        } else {
            trace("Using hotbar boat slot=" + boatHotbarSlot);
            phase = Phase.PLACE;
            AutoToolSwitch.INSTANCE.select(boatHotbarSlot);
        }
        InventoryToolsBridge.pauseAutosort(mc);
        return true;
    }

    private static int menuSlotForInventorySlot(InventoryMenu menu, LocalPlayer player, int inventorySlot) {
        for (int menuSlot = 0; menuSlot < menu.slots.size(); menuSlot++) {
            var slot = menu.getSlot(menuSlot);
            if (slot.container == player.getInventory() && slot.getContainerSlot() == inventorySlot) return menuSlot;
        }
        return -1;
    }

    private static boolean isBoat(ItemStack stack) { return !stack.isEmpty() && stack.getItem() instanceof BoatItem; }

    /** Full menu content is authoritative for both sides of the swap. */
    public void onServerMenuSync(int containerId, int slotCount) {
        trace("Inventory content sync container=" + containerId + " slots=" + slotCount + " phase=" + phase);
        if (player == null || containerId != player.inventoryMenu.containerId) return;
        if (slotCount != player.inventoryMenu.slots.size()) return;
        if (phase == Phase.WAIT_SWAP_SYNC) evaluateSwapSync();
        else if (phase == Phase.WAIT_USE_SYNC) evaluateUseSync();
        else if (phase == Phase.WAIT_RESTORE_SYNC) {
            restorationSyncConfirmed = true;
            phase = Phase.RESTORE_ONLY;
        }
    }

    private static void requestFullSync(Minecraft mc, InventoryMenu menu) {
        if (mc.getConnection() == null) return;
        var packet = new ServerboundContainerClickPacket(menu.containerId, -1, (short) -1, (byte) 0,
                ContainerInput.PICKUP, Int2ObjectMaps.emptyMap(), HashedStack.EMPTY);
        mc.getConnection().getConnection().send(packet);
    }

    private void evaluateSwapSync() {
        var inv = player.getInventory();
        ItemStack hotbar = inv.getItem(originalHotbarSlot);
        ItemStack source = inv.getItem(sourceInventorySlot);
        trace("Swap sync held=" + hotbar + " source=" + source + " expectedHeld=" + originalHeld + " expectedBoat=" + sourceBoat);
        if (ItemStack.matches(hotbar, sourceBoat) && ItemStack.matches(source, originalHeld)) {
            swapConfirmed = true;
            phase = restoreRequested ? Phase.RESTORE_ONLY : Phase.PLACE;
        } else if (ItemStack.matches(hotbar, originalHeld) && ItemStack.matches(source, sourceBoat)) {
            // The server rejected/corrected the click; nothing was swapped, so do not issue a use packet.
            clear();
        } else {
            // An unrelated inventory mutation made the layout ambiguous. Avoid any speculative clicks.
            clear();
        }
    }

    /** Do not identify a newly visible boat until the server confirms it consumed our item. */
    private void evaluateUseSync() {
        var inventory = player.getInventory();
        ItemStack usedSlot = inventory.getItem(boatHotbarSlot);
        ItemStack source = sourceInventorySlot >= 0 ? inventory.getItem(sourceInventorySlot) : ItemStack.EMPTY;
        trace("Use sync held=" + usedSlot + " source=" + source + " expectedHeld=" + originalHeld
                + " expectedBoat=" + sourceBoat);
        if (usedSlot.isEmpty() && (sourceInventorySlot < 0 || ItemStack.matches(source, originalHeld))) {
            useConsumed = true;
            phase = restoreRequested ? Phase.RESTORE_ONLY : Phase.WAIT_BOAT;
            restorationSyncConfirmed = restoreRequested;
            age = 0;
            trace("Server confirmed one boat was consumed; waiting for its new entity");
            return;
        }
        boolean borrowedLayoutIntact = sourceInventorySlot >= 0
                && ItemStack.matches(usedSlot, sourceBoat) && ItemStack.matches(source, originalHeld);
        boolean hotbarBoatIntact = sourceInventorySlot < 0 && ItemStack.matches(usedSlot, sourceBoat);
        if (borrowedLayoutIntact || hotbarBoatIntact) {
            restorationSyncConfirmed = true;
            phase = Phase.RESTORE_ONLY;
            trace("Server did not consume the boat; restoring only the confirmed inventory layout");
        } else {
            stopSafely(Minecraft.getInstance(), "auto_tool_switch.auto_boat.inventory_changed");
        }
    }

    private void tick(Minecraft mc) {
        if (!mc.options.keyUse.isDown() && handledThisPress) {
            trace("Right-click released; clearing debounce");
            handledThisPress = false;
        }
        if (phase == Phase.IDLE) {
            if (handledThisPress) InventoryToolsBridge.pauseAutosort(mc);
            return;
        }
        if (InventoryToolsBridge.chestWorkflowActive()) requestRestore();
        else InventoryToolsBridge.pauseAutosort(mc);
        age++;
        if (mc.player != player || mc.getConnection() == null) {
            abandon();
            return;
        }
        if (mc.gui.screen() != null || player.containerMenu != player.inventoryMenu
                || !player.inventoryMenu.getCarried().isEmpty()) {
            requestRestore();
        }
        if (mc.level != level) {
            requestRestore();
            level = mc.level;
        }
        if (age > TRANSACTION_TIMEOUT_TICKS) {
            if (phase == Phase.WAIT_SWAP_SYNC || phase == Phase.WAIT_USE_SYNC || phase == Phase.WAIT_RESTORE_SYNC) {
                if (mc.gui.screen() == null && player.containerMenu == player.inventoryMenu && syncRetries < 3) {
                    syncRetries++;
                    requestFullSync(mc, player.inventoryMenu);
                    age = 0;
                } else {
                    stopAfterSyncTimeout(mc);
                }
            } else if (phase != Phase.RESTORE_ONLY) requestSafeRestore(mc);
            return;
        }

        switch (phase) {
            case WAIT_SWAP_SYNC, WAIT_USE_SYNC, WAIT_RESTORE_SYNC, IDLE -> { }
            case PLACE -> place(mc);
            case WAIT_BOAT -> findAndMount(mc);
            case WAIT_MOUNT -> {
                if (targetBoat != null && player.getVehicle() == targetBoat) requestSafeRestore(mc);
                else if (targetBoat == null || !targetBoat.isAlive()) requestSafeRestore(mc);
            }
            case RESTORE_ONLY -> requestSafeRestore(mc);
        }
    }

    private void place(Minecraft mc) {
        if (player.getInventory().getSelectedSlot() != boatHotbarSlot
                || mc.gui.screen() != null || player.containerMenu != player.inventoryMenu
                || !player.inventoryMenu.getCarried().isEmpty() || player.getVehicle() != null
                || !player.getInventory().getItem(boatHotbarSlot).getItem().equals(sourceBoat.getItem())) {
            trace("Cancelling before native use: selection/menu/cursor/vehicle/item changed");
            requestSafeRestore(mc);
            return;
        }
        trace("Using boat on water=" + waterBlock + " slot=" + boatHotbarSlot);
        BlockHitResult currentWater = waterHit(player, level);
        if (currentWater == null) {
            trace("Cancelling before native use: water target changed to " + currentWater);
            requestSafeRestore(mc);
            return;
        }
        // Revalidate the current in-reach water target after the inventory round trip. Small
        // movement/bobbing can move the ray to an adjacent water block during that packet delay.
        waterBlock = currentWater.getBlockPos().immutable();
        waterPoint = currentWater.getLocation();
        boatsBefore = new HashSet<>();
        for (AbstractBoat boat : level.getEntitiesOfClass(AbstractBoat.class,
                around(waterPoint, 5.0), AbstractBoat::isAlive)) boatsBefore.add(boat.getUUID());
        trace("Revalidated placement water=" + waterBlock + " before native use");
        issuingNativeUse = true;
        InteractionResult result;
        try {
            result = mc.gameMode.useItem(player, InteractionHand.MAIN_HAND);
        } finally {
            issuingNativeUse = false;
        }
        trace("Native gameMode.useItem result=" + result + " target=" + currentWater.getBlockPos());
        if (result instanceof InteractionResult.Fail) {
            requestSafeRestore(mc);
            return;
        }
        phase = Phase.WAIT_USE_SYNC;
        syncRetries = 0;
        age = 0;
        requestFullSync(mc, player.inventoryMenu);
    }

    private void findAndMount(Minecraft mc) {
        if (!useConsumed) {
            requestSafeRestore(mc);
            return;
        }
        AABB search = around(waterPoint, 5.0);
        var candidates = level.getEntitiesOfClass(AbstractBoat.class, search, AbstractBoat::isAlive).stream()
                .filter(boat -> !boatsBefore.contains(boat.getUUID()))
                .filter(boat -> boat.getPickResult().is(sourceBoat.getItem()))
                .filter(boat -> boat.position().distanceToSqr(waterPoint) <= 4.0)
                .toList();
        if (candidates.isEmpty()) return; // Entity spawn can arrive after its inventory content packet.
        if (candidates.size() != 1) {
            trace("Ambiguous new boat candidates near our placement: " + candidates.size());
            requestSafeRestore(mc);
            return;
        }
        targetBoat = candidates.getFirst();
        if (!player.isWithinEntityInteractionRange(targetBoat, 0.0)) {
            requestSafeRestore(mc);
            return;
        }
        var hit = new EntityHitResult(targetBoat, targetBoat.getBoundingBox().getCenter());
        issuingNativeMount = true;
        try {
            mc.gameMode.interact(player, targetBoat, hit, InteractionHand.MAIN_HAND);
        } finally {
            issuingNativeMount = false;
        }
        phase = Phase.WAIT_MOUNT;
    }

    private void requestSafeRestore(Minecraft mc) {
        if (sourceInventorySlot >= 0 && swapConfirmed && !restorationSyncConfirmed) {
            if (mc.gui.screen() != null || player == null || player.containerMenu != player.inventoryMenu
                    || !player.inventoryMenu.getCarried().isEmpty()) {
                phase = Phase.RESTORE_ONLY;
                return;
            }
            phase = Phase.WAIT_RESTORE_SYNC;
            syncRetries = 0;
            requestFullSync(mc, player.inventoryMenu);
            return;
        }
        restoreAndClear(mc);
    }

    private void restoreAndClear(Minecraft mc) {
        if (player == null || mc.player != player || mc.getConnection() == null) {
            abandon();
            return;
        }
        if (sourceInventorySlot >= 0) {
            if (mc.gui.screen() != null || player.containerMenu != player.inventoryMenu
                    || !player.inventoryMenu.getCarried().isEmpty()) {
                phase = Phase.RESTORE_ONLY;
                return;
            }
            restoreTemporarySwap(mc);
        }
        else if (player.getInventory().getSelectedSlot() == boatHotbarSlot)
            AutoToolSwitch.INSTANCE.select(originalHotbarSlot);
        InventoryToolsBridge.pauseAutosort(mc);
        clear();
    }

    private void restoreTemporarySwap(Minecraft mc) {
        if (!swapConfirmed || !restorationSyncConfirmed) return;
        if (mc.gui.screen() != null || player.containerMenu != player.inventoryMenu
                || !player.inventoryMenu.getCarried().isEmpty()) return;
        var inventory = player.getInventory();
        ItemStack hotbar = inventory.getItem(originalHotbarSlot);
        ItemStack source = inventory.getItem(sourceInventorySlot);
        boolean stillSwapped = ItemStack.matches(source, originalHeld)
                && (ItemStack.matches(hotbar, sourceBoat) || hotbar.isEmpty());
        if (!stillSwapped) return;
        int slotId = menuSlotForInventorySlot(player.inventoryMenu, player, sourceInventorySlot);
        if (slotId < 0) return;
        mc.gameMode.handleContainerInput(player.inventoryMenu.containerId, slotId,
                originalHotbarSlot, ContainerInput.SWAP, player);
    }

    private static AABB around(Vec3 point, double radius) {
        return new AABB(point.x - radius, point.y - radius, point.z - radius,
                point.x + radius, point.y + radius, point.z + radius);
    }

    public void cancel(boolean attemptSafeRestore) {
        if (phase == Phase.IDLE) return;
        if (attemptSafeRestore) requestRestore();
        else clear();
    }

    private void requestRestore() {
        restoreRequested = true;
        if (phase != Phase.WAIT_SWAP_SYNC && phase != Phase.WAIT_USE_SYNC) phase = Phase.RESTORE_ONLY;
    }

    /** Ends a stalled authoritative-sync wait without guessing whether the server applied a swap. */
    private void stopAfterSyncTimeout(Minecraft mc) {
        trace("Stopping after inventory confirmation timeout; no inverse swap will be sent");
        stopSafely(mc, "auto_tool_switch.auto_boat.inventory_timeout");
    }

    private void stopSafely(Minecraft mc, String messageKey) {
        if (player != null && mc.player == player)
            player.sendSystemMessage(Component.translatable(messageKey));
        clear();
    }

    private void abandon() { clear(); }

    private void clear() {
        trace("Clearing transaction phase=" + phase);
        phase = Phase.IDLE;
        player = null;
        level = null;
        originalHotbarSlot = boatHotbarSlot = sourceInventorySlot = sourceMenuSlot = -1;
        originalHeld = sourceBoat = ItemStack.EMPTY;
        waterBlock = null;
        waterPoint = null;
        boatsBefore = Set.of();
        targetBoat = null;
        swapConfirmed = useConsumed = restoreRequested = restorationSyncConfirmed = false;
        syncRetries = 0;
        age = 0;
    }

    private static void trace(String message) {
        ToolConfig config = AutoToolSwitch.INSTANCE.config;
        if (config != null && config.debug) LOGGER.info("Auto Boat: {}", message);
    }

    /** Keeps optional inventory autosort from moving the borrowed held item during this action. */
    static final class InventoryToolsBridge {
        private static final String CLASS = "dev.rickebo.inventorytools.InventoryTools";
        private static final boolean PRESENT = FabricLoader.getInstance().isModLoaded("inventory_tools");
        private static Object instance;
        private static Method pauseMethod;
        private static Method busyMethod;
        private static boolean unavailableLogged;

        static boolean chestWorkflowActive() {
            if (!PRESENT) return false;
            try {
                initialize();
                return (boolean) busyMethod.invoke(instance);
            } catch (ReflectiveOperationException | LinkageError e) {
                logUnavailable(e);
                return true;
            }
        }

        static void pauseAutosort(Minecraft mc) {
            if (!PRESENT || mc.player == null || mc.level == null) return;
            try {
                initialize();
                if ((boolean) busyMethod.invoke(instance)) return;
                instance.getClass().getMethod("onContainerInteraction").invoke(instance);
                pauseMethod.invoke(instance);
            } catch (ReflectiveOperationException | LinkageError e) {
                logUnavailable(e);
            }
        }

        private static void initialize() throws ReflectiveOperationException {
            if (instance != null && pauseMethod != null && busyMethod != null) return;
            InventoryToolsAccess.Access access = InventoryToolsAccess.resolve(Class.forName(CLASS));
            instance = access.instance();
            pauseMethod = access.pauseMethod();
            busyMethod = access.busyMethod();
        }

        private static void logUnavailable(Throwable error) {
            if (unavailableLogged) return;
            unavailableLogged = true;
            org.slf4j.LoggerFactory.getLogger("auto-tool-switch")
                    .warn("Inventory Tools coordination is unavailable; Auto Boat will avoid its workflows", error);
        }
    }
}
