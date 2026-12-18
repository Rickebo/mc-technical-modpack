package dev.rickebo.inventorytools;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Selection, commands, markers and the lifecycle gate for native chest workflows. */
public final class ChestAutomation {
    public static final ChestAutomation INSTANCE = new ChestAutomation();

    private final LinkedHashSet<ChestRef> selected = new LinkedHashSet<>();
    private final LinkedHashSet<Integer> markedForDeposit = new LinkedHashSet<>();
    private ChestWorkflow workflow;
    private boolean markingDeposit;
    private Object lastLevel;
    private Object lastConnection;
    private Object unresolvedOpenConnection;
    private boolean openFenced;
    private String lastDimension;
    private long tick;
    private static String lastMessage = "";

    private ChestAutomation() { }

    public void tick(Minecraft mc, long now) {
        tick = now;
        String dimension = mc.level == null ? null : mc.level.dimension().identifier().toString();
        Object connection = mc.getConnection() == null ? null : mc.getConnection().getConnection();
        if (openFenced && unresolvedOpenConnection != connection) {
            openFenced = false;
            unresolvedOpenConnection = null;
        }
        if (lastLevel != mc.level || lastConnection != connection || !java.util.Objects.equals(lastDimension, dimension)) {
            onWorldContextChanged(mc);
            lastLevel = mc.level;
            lastConnection = connection;
            lastDimension = dimension;
        }
        if (mc.level == null || mc.player == null) return;
        if (!selected.isEmpty()) {
            try (var collection = mc.collectPerTickGizmos()) {
                for (ChestRef ref : selected) {
                    if (!ref.dimension.equals(dimension)) continue;
                    int color = isReachable(mc, ref) ? 0xFF24D7D0 : 0xFFFF9C37;
                    Gizmos.cuboid(ref.canonical, GizmoStyle.stroke(color, 2.0f)).setAlwaysOnTop();
                    if (mc.level.getBlockState(ref.openPos).getBlock() instanceof ChestBlock) {
                        BlockState state = mc.level.getBlockState(ref.openPos);
                        BlockPos other = ChestBlock.getConnectedBlockPos(ref.openPos, state);
                        if (!other.equals(ref.openPos))
                            Gizmos.cuboid(other, GizmoStyle.stroke(color, 2.0f)).setAlwaysOnTop();
                    }
                }
            }
        }
        if (workflow != null) {
            workflow.tick(mc, now);
            if (workflow.isDone()) workflow = null;
        }
    }

    void onWorldContextChanged(Minecraft mc) {
        if (workflow != null) workflow.onWorldContextChanged(mc);
        workflow = null;
        markingDeposit = false;
        markedForDeposit.clear();
        selected.clear();
    }

    public void selectChestUnderCrosshair() {
        Minecraft mc = Minecraft.getInstance();
        if (workflow != null || markingDeposit) {
            tell("Wait for the active inventory workflow to finish or cancel it first.");
            return;
        }
        if (!(mc.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) {
            tell("Look directly at a chest or barrel first.");
            return;
        }
        ChestRef ref = chestRef(mc, hit.getBlockPos());
        if (ref == null) {
            tell("Select a reachable chest, trapped chest, or barrel. Ender chests are not supported.");
            return;
        }
        toggleSelection(mc, ref);
    }

    /** Package-visible for deterministic client game tests. */
    void selectBlock(BlockPos pos) {
        Minecraft mc = Minecraft.getInstance();
        ChestRef ref = chestRef(mc, pos);
        if (ref == null) { tell("That block is not a supported chest or barrel."); return; }
        toggleSelection(mc, ref);
    }

    private void toggleSelection(Minecraft mc, ChestRef ref) {
        ChestRef existing = selected.stream().filter(other -> other.canonical.equals(ref.canonical)
                && other.dimension.equals(ref.dimension)).findFirst().orElse(null);
        if (existing != null) {
            selected.remove(existing);
            tell("Removed chest at " + positionText(ref.canonical) + ". " + selected.size() + " selected.");
        } else {
            if (!isReachable(mc, ref)) {
                tell("That chest is out of reach or blocked. Move closer and keep a clear line of sight.");
                return;
            }
            selected.add(ref);
            tell("Selected chest at " + positionText(ref.canonical) + ". " + selected.size() + " selected.");
        }
    }

    public void startSort() {
        Minecraft mc = Minecraft.getInstance();
        if (hasUnresolvedOpenFence(mc)) { tell("A chest open timed out. Reconnect before starting another chest operation."); return; }
        if (isBusy()) { tell("An inventory workflow is already active."); return; }
        if (selected.isEmpty()) { tell("Select one or more reachable chests with /it select first."); return; }
        if (mc.player == null || mc.level == null || mc.gameMode == null || mc.gameMode.isSpectator()) {
            tell("Chest sorting is only available while alive in a world."); return;
        }
        if (ChestRecoveryJournal.exists(mc)) { tell("A recovery is pending. Use /it recover before starting another inventory operation."); return; }
        if (!mc.player.containerMenu.getCarried().isEmpty()) { tell("Clear your cursor before sorting chests."); return; }
        if (InventoryTools.INSTANCE.hasInventoryJob()) { tell("Cancel the active inventory sort before starting chest sorting."); return; }
        if (!closeAnyScreenSafely(mc)) return;
        workflow = ChestWorkflow.sort(List.copyOf(selected), mc);
        tell("Scanning " + selected.size() + " selected chests before sorting…");
    }

    public void beginDepositMarking() {
        Minecraft mc = Minecraft.getInstance();
        if (hasUnresolvedOpenFence(mc)) { tell("A chest open timed out. Reconnect before starting another chest operation."); return; }
        if (isBusy()) { tell("An inventory workflow is already active."); return; }
        if (selected.isEmpty()) { tell("Select one or more reachable chests with /it select first."); return; }
        if (mc.player == null || mc.level == null || mc.gameMode == null || mc.gameMode.isSpectator()) {
            tell("Deposit marking is only available while alive in a world."); return;
        }
        if (ChestRecoveryJournal.exists(mc)) { tell("A recovery is pending. Use /it recover before starting another inventory operation."); return; }
        if (!mc.player.containerMenu.getCarried().isEmpty()) { tell("Clear your cursor before marking stacks."); return; }
        if (InventoryTools.INSTANCE.hasInventoryJob()) { tell("Cancel the active inventory sort before marking deposits."); return; }
        if (!closeAnyScreenSafely(mc)) return;
        markingDeposit = true;
        markedForDeposit.clear();
        mc.gui.setScreen(new InventoryScreen(mc.player));
        tell("Deposit marking: click your own inventory stacks to toggle them; press E or Escape to start.");
    }

    public boolean interceptDepositClick(AbstractContainerScreen<?> screen, net.minecraft.client.input.MouseButtonEvent event) {
        if (!markingDeposit) return false;
        if (!(screen instanceof InventoryScreen) || event.button() != InputConstants.MOUSE_BUTTON_LEFT) return true;
        Minecraft mc = Minecraft.getInstance();
        var accessor = (dev.rickebo.inventorytools.mixin.AbstractContainerScreenAccessor) screen;
        Slot slot = null;
        for (var group : accessor.inventorytools$slotGroups()) {
            for (var widget : group.children()) {
                if (!widget.isMouseOver(event.x(), event.y())) continue;
                slot = widget.slot();
                break;
            }
            if (slot != null) break;
        }
        if (slot == null || mc.player == null || slot.container != mc.player.getInventory()) return true;
        int inventorySlot = slot.getContainerSlot();
        if (inventorySlot < 0 || inventorySlot > 35 || slot.getItem().isEmpty()) return true;
        if (!markedForDeposit.add(inventorySlot)) markedForDeposit.remove(inventorySlot);
        tell(markedForDeposit.contains(inventorySlot)
                ? "Marked " + slot.getItem().getHoverName().getString() + " × " + slot.getItem().getCount() + "."
                : "Unmarked inventory slot " + (inventorySlot + 1) + ".");
        return true;
    }

    boolean isDepositCancelButtonClick(AbstractContainerScreen<?> screen, net.minecraft.client.input.MouseButtonEvent event) {
        if (!(screen instanceof InventoryScreen)) return false;
        var accessor = (dev.rickebo.inventorytools.mixin.AbstractContainerScreenAccessor) screen;
        int x = accessor.inventorytools$leftPos() + accessor.inventorytools$imageWidth() - 91;
        int y = accessor.inventorytools$topPos() + accessor.inventorytools$imageHeight() + 2;
        return event.button() == InputConstants.MOUSE_BUTTON_LEFT && event.x() >= x && event.x() < x + 50
                && event.y() >= y && event.y() < y + 16;
    }

    public void cancelDepositMarkingFromButton() {
        if (!markingDeposit) return;
        markingDeposit = false;
        markedForDeposit.clear();
        tell("Deposit marking cancelled; no items were moved.");
        Minecraft.getInstance().gui.setScreen(null);
    }

    public boolean isDepositMarked(Slot slot) {
        Minecraft mc = Minecraft.getInstance();
        return markingDeposit && mc.player != null && slot.container == mc.player.getInventory()
                && markedForDeposit.contains(slot.getContainerSlot());
    }

    public void inventoryScreenRemoved() {
        if (!markingDeposit) return;
        markingDeposit = false;
        Minecraft mc = Minecraft.getInstance();
        if (markedForDeposit.isEmpty()) {
            tell("No stacks were marked for deposit.");
            return;
        }
        if (mc.player == null || mc.level == null || mc.player.containerMenu != mc.player.inventoryMenu) {
            tell("Deposit marking ended, but your player inventory is unavailable. No items were moved.");
            markedForDeposit.clear();
            return;
        }
        var selections = new ArrayList<ChestWorkflow.MarkedStack>();
        for (int slot : markedForDeposit) {
            var stack = mc.player.getInventory().getItem(slot);
            if (!stack.isEmpty()) selections.add(new ChestWorkflow.MarkedStack(slot, stack.copy()));
        }
        markedForDeposit.clear();
        if (selections.isEmpty()) { tell("Marked stacks are no longer in those slots. No items were moved."); return; }
        workflow = ChestWorkflow.deposit(List.copyOf(selected), selections, mc);
        tell("Scanning selected chests before depositing marked stacks…");
    }

    public void cancel() {
        if (markingDeposit) {
            markingDeposit = false;
            markedForDeposit.clear();
            tell("Deposit marking cancelled; no items were moved.");
            return;
        }
        if (workflow == null) { tell("No chest workflow is active."); return; }
        workflow.requestCancel();
        tell("Cancellation requested. Inventory items will be returned to a safe slot before stopping.");
    }

    public void clearSelection() {
        if (workflow != null) { workflow.requestCancel(); tell("Cancelling the active workflow before clearing selection."); return; }
        if (markingDeposit) { cancel(); }
        int count = selected.size();
        selected.clear();
        tell("Cleared " + count + " selected chests.");
    }

    public void reportStatus() {
        if (markingDeposit) { tell("Deposit marking active: " + markedForDeposit.size() + " stacks marked. Close inventory to continue or /it cancel."); return; }
        if (workflow != null) { tell(workflow.status()); return; }
        tell(selected.size() + " chests selected. Use /it sort or /it deposit; /it clear removes the selection.");
    }

    String workflowStatus() { return workflow == null ? "" : workflow.status(); }
    boolean isWaitingForCheckpoint() { return workflow != null && workflow.isWaitingForCheckpoint(); }

    boolean hasUnresolvedOpenFence(Minecraft mc) {
        Object connection = mc.getConnection() == null ? null : mc.getConnection().getConnection();
        if (openFenced && unresolvedOpenConnection != connection) {
            openFenced = false;
            unresolvedOpenConnection = null;
        }
        return openFenced;
    }

    void fenceUnresolvedOpen(Minecraft mc) {
        openFenced = true;
        unresolvedOpenConnection = mc.getConnection() == null ? null : mc.getConnection().getConnection();
    }

    public void recover() {
        Minecraft mc = Minecraft.getInstance();
        if (hasUnresolvedOpenFence(mc)) { tell("A chest open timed out. Reconnect before attempting recovery."); return; }
        if (isBusy()) { tell("Cancel the active workflow before recovery."); return; }
        if (mc.player == null || mc.level == null || mc.gameMode == null || mc.gameMode.isSpectator()) {
            tell("Recovery is available after joining the original world."); return;
        }
        ChestRecoveryJournal.Entry entry = ChestRecoveryJournal.load(mc);
        if (entry == null) { tell("No saved chest recovery is available for this world and player."); return; }
        if (!entry.dimension().equals(mc.level.dimension().identifier().toString())) {
            tell("Recovery is saved for another dimension in this world. Return there before /it recover."); return;
        }
        if (!closeAnyScreenSafely(mc)) return;
        workflow = ChestWorkflow.recovery(entry, mc);
        tell("Reconciling the saved inventory recovery against the chest and your player inventory…");
    }

    public boolean isBusy() { return workflow != null || markingDeposit; }
    public boolean hasPendingRecovery(Minecraft mc) { return ChestRecoveryJournal.exists(mc); }
    public boolean isMarkingDeposit() { return markingDeposit; }
    int selectedCount() { return selected.size(); }
    public boolean shouldBlockContainerInput() { return workflow != null && workflow.shouldBlockInput(); }
    public boolean canCloseDuringWorkflow() { return workflow == null || workflow.canCloseScreen(); }
    public void onPartialInventorySync() { if (workflow != null) workflow.onPartialSync(); }
    public void onFullInventoryContent(ClientboundContainerSetContentPacket packet) { if (workflow != null) workflow.onFullContent(packet); }
    public void onUserInteraction() { if (workflow != null) workflow.requestCancel(); }

    private boolean closeAnyScreenSafely(Minecraft mc) {
        var screen = mc.gui.screen();
        if (screen != null && !(screen instanceof InventoryScreen) && !(screen instanceof ContainerScreen)) {
            tell("Close the current screen before starting a chest workflow.");
            return false;
        }
        if (mc.player != null && mc.player.containerMenu != mc.player.inventoryMenu) {
            if (!mc.player.containerMenu.getCarried().isEmpty()) { tell("Return the cursor stack before closing the open container."); return false; }
            mc.player.closeContainer();
        }
        if (screen != null) mc.gui.setScreen(null);
        return true;
    }

    static ChestRef chestRef(Minecraft mc, BlockPos clicked) {
        if (mc.level == null || clicked == null || !mc.level.hasChunkAt(clicked)) return null;
        BlockState state = mc.level.getBlockState(clicked);
        BlockPos canonical = clicked.immutable();
        if (state.getBlock() instanceof ChestBlock) {
            BlockPos other = ChestBlock.getConnectedBlockPos(clicked, state);
            if (!other.equals(clicked) && mc.level.hasChunkAt(other)
                    && mc.level.getBlockState(other).getBlock() == state.getBlock() && other.compareTo(canonical) < 0)
                canonical = other.immutable();
        } else if (!(state.getBlock() instanceof BarrelBlock)) return null;
        return new ChestRef(canonical, clicked.immutable(), mc.level.dimension().identifier().toString(),
                BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString());
    }

    static ChestRef reachableChestRef(Minecraft mc, BlockPos clicked) {
        ChestRef initial = chestRef(mc, clicked);
        if (initial == null || isReachable(mc, initial)) return initial;
        if (mc.level.getBlockState(clicked).getBlock() instanceof ChestBlock) {
            BlockPos other = ChestBlock.getConnectedBlockPos(clicked, mc.level.getBlockState(clicked));
            if (!other.equals(clicked)) {
                ChestRef alternate = chestRef(mc, other);
                if (alternate != null && alternate.canonical.equals(initial.canonical) && isReachable(mc, alternate))
                    return alternate;
            }
        }
        return initial;
    }

    static boolean isSupported(Minecraft mc, ChestRef ref) {
        if (mc.level == null || ref == null || !ref.dimension.equals(mc.level.dimension().identifier().toString())
                || !mc.level.hasChunkAt(ref.openPos)) return false;
        var state = mc.level.getBlockState(ref.openPos);
        return state.getBlock() instanceof ChestBlock || state.getBlock() instanceof BarrelBlock;
    }

    static boolean isReachable(Minecraft mc, ChestRef ref) {
        if (mc.player == null || mc.level == null || !isSupported(mc, ref)
                || !mc.player.isWithinBlockInteractionRange(ref.openPos, 0.0)) return false;
        Vec3 end = Vec3.atCenterOf(ref.openPos);
        var hit = mc.level.clip(new ClipContext(mc.player.getEyePosition(), end,
                ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, mc.player));
        return hit instanceof BlockHitResult block && block.getBlockPos().equals(ref.openPos);
    }

    private static String positionText(BlockPos pos) { return pos.getX() + ", " + pos.getY() + ", " + pos.getZ(); }
    static void tell(String message) {
        lastMessage = message;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) mc.player.sendOverlayMessage(Component.literal(message));
    }
    static String lastMessage() { return lastMessage; }

    record ChestRef(BlockPos canonical, BlockPos openPos, String dimension, String blockId) {
        ChestRef { canonical = canonical.immutable(); openPos = openPos.immutable(); }
    }
}
