package dev.rickebo.inventorytools;

import com.google.gson.JsonObject;
import it.unimi.dsi.fastutil.ints.Int2ObjectMaps;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.HashedStack;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.core.Direction;

import static dev.rickebo.inventorytools.InventoryPlanner.Stack;

/** Tick-driven native menu workflow. It never writes containers directly or uses outside-drop clicks. */
final class ChestWorkflow {
    enum Mode { SORT, DEPOSIT, RECOVERY }
    private enum Stage { SCAN_NEXT, VERIFY_NEXT, WAIT_OPEN, OPEN_CONTENT, WAIT_CHECKPOINT, RECOVERY_START, DONE }
    private enum Purpose { SCAN, VERIFY, STASH, ROUTE, DEPOSIT, RECONCILE_INTENT, RECOVER_ANCHOR, RESTORE_LOAN }

    record MarkedStack(int slot, ItemStack stack) { MarkedStack { stack = stack.copy(); } }
    private record DepositMove(int sourceSlot, int chest, int slot, int count) { }

    private final Mode mode;
    private final List<ChestAutomation.ChestRef> chests;
    private final List<MarkedStack> marked;
    private final ChestRecoveryJournal.Entry recoveryEntry;
    private Stage stage;
    private Purpose purpose;
    private int scanIndex;
    private int stepIndex;
    private int depositIndex;
    private long now;
    private long requestTick;
    private long checkpointTick;
    private boolean barrierSent;
    private boolean cancelRequested;
    private boolean done;
    private boolean unresolvedOpen;
    private Object openRequestConnection;
    private boolean partialSync;
    private ChestAutomation.ChestRef pendingChest;
    private int pendingChestIndex = -1;
    private ChestMenu menu;
    private ClientboundContainerSetContentPacket pendingFullContent;
    private List<Stack> expectedMenu;
    private List<List<Stack>> scanned;
    private List<List<Stack>> affinityBeforeLoan;
    private List<List<Stack>> working;
    private List<Stack> playerBaseline;
    private List<Stack> playerExpected;
    private ChestRoutePlanner.Plan plan;
    private final Set<ChestRoutePlanner.Cell> pinned = new HashSet<>();
    private int scratchSlot = -1;
    private Stack cargo;
    private ChestRoutePlanner.Cell activeAnchor;
    private boolean loanActive;
    private int loanPlayerSlot = -1;
    private ChestRoutePlanner.Cell loanCell;
    private int loanChestIndex = -1;
    private ItemStack loanOriginal = ItemStack.EMPTY;
    private ItemStack loanBase = ItemStack.EMPTY;
    private List<DepositMove> depositMoves = List.of();
    private final List<Integer> undeposited = new ArrayList<>();
    private int lastCheckpointMenuId = -1;
    private String failure;
    private Stack pendingCargoAfter;
    private ChestRoutePlanner.Cell pendingAnchorAfter;
    private Stack pendingAnchorRestoreStack;
    private String intentKind;
    private ChestRoutePlanner.Cell intentCell;
    private int intentSourceSlot = -1;
    private Stack intentSlotBefore;
    private Stack intentSlotAfter;
    private Stack intentCargoBefore;
    private Stack intentCargoAfter;
    private Stack journalExpectedCargo;
    private boolean journalExpectedCargoKnown = true;

    static ChestWorkflow sort(List<ChestAutomation.ChestRef> selected, Minecraft mc) {
        return new ChestWorkflow(Mode.SORT, selected, List.of(), null, mc);
    }

    static ChestWorkflow deposit(List<ChestAutomation.ChestRef> selected, List<MarkedStack> marked, Minecraft mc) {
        return new ChestWorkflow(Mode.DEPOSIT, selected, marked, null, mc);
    }

    static ChestWorkflow recovery(ChestRecoveryJournal.Entry entry, Minecraft mc) {
        var selected = new ArrayList<ChestAutomation.ChestRef>();
        if (entry.anchor() != null) {
            var ref = ChestAutomation.reachableChestRef(mc, entry.anchor()); if (ref != null) selected.add(ref);
        }
        if (entry.loanChest() != null) {
            var ref = ChestAutomation.reachableChestRef(mc, entry.loanChest());
            if (ref != null && selected.stream().noneMatch(existing -> existing.canonical().equals(ref.canonical()))) selected.add(ref);
        }
        if (entry.intentChest() != null) {
            var ref = ChestAutomation.reachableChestRef(mc, entry.intentChest());
            if (ref != null && selected.stream().noneMatch(existing -> existing.canonical().equals(ref.canonical()))) selected.add(ref);
        }
        return new ChestWorkflow(Mode.RECOVERY, selected, List.of(), entry, mc);
    }

    private ChestWorkflow(Mode mode, List<ChestAutomation.ChestRef> selected, List<MarkedStack> marked,
                          ChestRecoveryJournal.Entry recoveryEntry, Minecraft mc) {
        this.mode = mode;
        this.chests = List.copyOf(selected);
        this.marked = List.copyOf(marked);
        this.recoveryEntry = recoveryEntry;
        this.stage = mode == Mode.RECOVERY ? Stage.RECOVERY_START : Stage.SCAN_NEXT;
        this.scanned = new ArrayList<>(Collections.nCopies(chests.size(), null));
        this.affinityBeforeLoan = new ArrayList<>(Collections.nCopies(chests.size(), null));
        this.working = new ArrayList<>(Collections.nCopies(chests.size(), null));
        this.playerBaseline = snapshotPlayer(mc);
        this.playerExpected = new ArrayList<>(playerBaseline);
        if (recoveryEntry != null) {
            this.scratchSlot = recoveryEntry.scratchSlot();
            this.intentKind = recoveryEntry.intentKind();
            this.intentSourceSlot = recoveryEntry.intentSourceSlot();
            this.journalExpectedCargoKnown = recoveryEntry.expectedCargoKnown();
            this.journalExpectedCargo = InventoryTools.toPlanStack(recoveryEntry.expectedCargo());
            this.intentSlotBefore = InventoryTools.toPlanStack(recoveryEntry.intentSlotBefore());
            this.intentSlotAfter = InventoryTools.toPlanStack(recoveryEntry.intentSlotAfter());
            this.intentCargoBefore = InventoryTools.toPlanStack(recoveryEntry.intentCargoBefore());
            this.intentCargoAfter = InventoryTools.toPlanStack(recoveryEntry.intentCargoAfter());
            if (recoveryEntry.intentChest() != null) {
                int chest = indexForPos(recoveryEntry.intentChest());
                if (chest >= 0) this.intentCell = new ChestRoutePlanner.Cell(chest, recoveryEntry.intentSlot());
            }
        }
    }

    boolean isDone() { return done; }
    boolean isWaitingForCheckpoint() { return stage == Stage.WAIT_CHECKPOINT; }
    boolean isWaitingForOpen() { return stage == Stage.WAIT_OPEN; }
    boolean shouldBlockInput() { return !done; }
    boolean canCloseScreen() { return stage != Stage.WAIT_OPEN && stage != Stage.WAIT_CHECKPOINT
            && (menu == null || menu.getCarried().isEmpty()); }
    String status() {
        return switch (stage) {
            case SCAN_NEXT -> "Scanning selected chest " + (scanIndex + 1) + "/" + chests.size() + ".";
            case VERIFY_NEXT -> "Rechecking selected chests before the first change.";
            case WAIT_OPEN -> "Waiting for native chest open/checkpoint " + (pendingChestIndex + 1) + "/" + chests.size() + ".";
            case OPEN_CONTENT -> "Reading authoritative chest contents.";
            case WAIT_CHECKPOINT -> "Waiting for the server to confirm the last native inventory group.";
            case RECOVERY_START -> "Reconciling a saved chest recovery.";
            case DONE -> "No chest workflow is active.";
        };
    }

    void requestCancel() { cancelRequested = true; }

    void onPartialSync() {
        if (stage == Stage.WAIT_CHECKPOINT || stage == Stage.WAIT_OPEN) partialSync = true;
    }

    void onFullContent(ClientboundContainerSetContentPacket packet) {
        if (done) return;
        if (stage == Stage.WAIT_CHECKPOINT && menu != null && packet.containerId() == menu.containerId) {
            pendingFullContent = packet;
        } else if (stage == Stage.WAIT_OPEN) {
            pendingFullContent = packet;
        }
    }

    void onWorldContextChanged(Minecraft mc) {
        if (done) return;
        fencePendingOpenIfConnectionIsCurrent(mc);
        persistIfNeeded(mc, "world or connection changed");
        done = true;
        if (mc.player != null && mc.player.containerMenu.getCarried().isEmpty() && mc.player.containerMenu != mc.player.inventoryMenu)
            mc.player.closeContainer();
    }

    void tick(Minecraft mc, long now) {
        if (done) return;
        this.now = now;
        if (mc.player == null || mc.level == null || mc.gameMode == null || mc.gameMode.isSpectator()) {
            fencePendingOpenIfConnectionIsCurrent(mc);
            persistIfNeeded(mc, "player/world unavailable"); done = true; return;
        }
        if (mc.player.isDeadOrDying()) {
            fencePendingOpenIfConnectionIsCurrent(mc);
            abortWithoutOpening(mc, "Player died; saved recovery is available with /it recover."); return;
        }
        if (stage == Stage.WAIT_OPEN) {
            if (pendingFullContent != null) { var packet = pendingFullContent; pendingFullContent = null; processOpenPacket(mc, packet); return; }
            if (!barrierSent && now - requestTick >= 6) {
                requestFullSync(mc, mc.player.containerMenu);
                barrierSent = true;
                requestTick = now;
            }
            if (now - requestTick > 160) unresolvedOpen(mc);
            return;
        }
        if (stage == Stage.WAIT_CHECKPOINT) {
            if (pendingFullContent != null) { var packet = pendingFullContent; pendingFullContent = null; processCheckpoint(mc, packet); return; }
            if (now - checkpointTick > 100) checkpointTimedOut(mc);
            return;
        }
        if (stage == Stage.OPEN_CONTENT) { processOpenedChest(mc); return; }
        if (stage == Stage.RECOVERY_START) { beginRecovery(mc); return; }
        if (cancelRequested) {
            if (menu != null && !menu.getCarried().isEmpty()) { recoverCursor(mc); return; }
            if (cargo != null) { beginAnchorRecovery(mc); return; }
            if (loanActive) { beginLoanRestore(mc); return; }
            if (mode == Mode.RECOVERY && recoveryEntry != null && recoveryEntry.loanCount() > 0) { beginLoanRestore(mc); return; }
            finish(mc, false, "Chest workflow cancelled. Completed transfers are kept; remaining items stay in your inventory."); return;
        }
        if (stage == Stage.SCAN_NEXT) {
            if (scanIndex >= chests.size()) { stage = Stage.VERIFY_NEXT; scanIndex = 0; return; }
            requestOpen(mc, scanIndex, Purpose.SCAN); return;
        }
        if (stage == Stage.VERIFY_NEXT) {
            if (scanIndex >= chests.size()) { prepareSortOrDeposit(mc); return; }
            requestOpen(mc, scanIndex, Purpose.VERIFY); return;
        }
    }

    private void requestOpen(Minecraft mc, int index, Purpose requestedPurpose) {
        var ref = chests.get(index);
        if (!ChestAutomation.isReachable(mc, ref)) {
            if (requestedPurpose == Purpose.RECOVER_ANCHOR || requestedPurpose == Purpose.RESTORE_LOAN) {
                saveJournal(mc);
                stopWithoutOpeningAnother(mc, "Recovery chest is out of reach or blocked. Items remain in safe inventory slots; journal kept.");
                return;
            }
            stopBeforeOrAfterChanges(mc, "Cannot safely reach selected chest at " + pos(ref.openPos()) + ". No further containers will be opened.");
            return;
        }
        if (mc.player.isSecondaryUseActive()
                && (!mc.player.getMainHandItem().isEmpty() || !mc.player.getOffhandItem().isEmpty())) {
            stopBeforeOrAfterChanges(mc, "Chest opening is paused while sneaking with an item in either hand; release sneak to avoid using or placing it.");
            return;
        }
        if (!mc.player.containerMenu.getCarried().isEmpty()) {
            stopBeforeOrAfterChanges(mc, "Cursor is not empty; workflow paused before opening another chest.");
            return;
        }
        if (mc.player.containerMenu != mc.player.inventoryMenu) {
            if (menu != null) closeMenu(mc);
            else {
                mc.player.closeContainer();
                if (mc.gui.screen() != null) mc.gui.setScreen(null);
            }
        }
        if (mc.gui.screen() != null && !(mc.gui.screen() instanceof AbstractContainerScreen<?>)) {
            stopBeforeOrAfterChanges(mc, "Another screen opened. No further containers will be opened.");
            return;
        }
        if (mc.gui.screen() != null) mc.gui.setScreen(null);
        // ChestBlock's native main-hand interaction falls through to useWithoutItem before the
        // held item is used, so the player's tool is neither swapped nor activated.
        InteractionHand hand = InteractionHand.MAIN_HAND;
        var state = mc.level.getBlockState(ref.openPos());
        String currentId = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        if (!currentId.equals(ref.blockId())) {
            stopBeforeOrAfterChanges(mc, "A selected chest changed block type. No further containers will be opened.");
            return;
        }
        this.pendingChest = ref;
        this.pendingChestIndex = index;
        this.purpose = requestedPurpose;
        this.stage = Stage.WAIT_OPEN;
        this.requestTick = now;
        this.barrierSent = false;
        this.partialSync = false;
        this.pendingFullContent = null;
        this.openRequestConnection = mc.getConnection() == null ? null : mc.getConnection().getConnection();
        Vec3 center = Vec3.atCenterOf(ref.openPos());
        var hit = new BlockHitResult(center, Direction.UP, ref.openPos(), false);
        mc.gameMode.useItemOn(mc.player, hand, hit);
    }

    private void processOpenPacket(Minecraft mc, ClientboundContainerSetContentPacket packet) {
        if (mc.player.containerMenu instanceof ChestMenu chestMenu
                && mc.gui.screen() instanceof ContainerScreen && packet.containerId() == chestMenu.containerId) {
            if (!validFullMenuPacket(packet, chestMenu)) {
                stopBeforeOrAfterChanges(mc, "The chest did not provide a complete authoritative inventory view.");
                return;
            }
            this.menu = chestMenu;
            this.stage = Stage.OPEN_CONTENT;
            this.openRequestConnection = null;
            this.pendingFullContent = packet;
            return;
        }
        if (barrierSent && packet.containerId() == mc.player.inventoryMenu.containerId
                && mc.player.containerMenu == mc.player.inventoryMenu) {
            this.openRequestConnection = null;
            persistIfNeeded(mc, "native chest open denied");
            stopWithoutOpeningAnother(mc, "Selected chest did not open. It may be protected, blocked, or out of reach.");
            return;
        }
        // A packet for a different menu cannot identify which world container produced it.
        // Keep this open request outstanding until it resolves or times out; never guess and open another.
        if (packet.containerId() != (mc.player.containerMenu == null ? -2 : mc.player.containerMenu.containerId)) return;
    }

    private void processOpenedChest(Minecraft mc) {
        if (menu == null || pendingChest == null || !ChestAutomation.isReachable(mc, pendingChest)
                || mc.player.containerMenu != menu || !(mc.gui.screen() instanceof ContainerScreen)) {
            stopBeforeOrAfterChanges(mc, "Chest menu changed or is no longer reachable. No items were moved to another container.");
            return;
        }
        int capacity = menu.getRowCount() * 9;
        if (capacity < 9 || capacity > 54 || capacity > menu.slots.size()) {
            stopBeforeOrAfterChanges(mc, "Unsupported chest menu size; no items were moved."); return;
        }
        if (!menu.getCarried().isEmpty()) { stopBeforeOrAfterChanges(mc, "Chest opened with a nonempty cursor; no items were moved."); return; }
        List<Stack> chestState = snapshotMenuRange(menu, 0, capacity);
        List<Stack> menuImage = snapshotMenu(menu);
        if (pendingFullContent == null || !packetItemsEqual(pendingFullContent, menuImage)
                || !pendingFullContent.carriedItem().isEmpty()) {
            stopBeforeOrAfterChanges(mc, "Chest contents changed before they could be checked."); return;
        }
        List<Stack> playerImage = playerFromMenu(menu);
        if (playerBaseline != null && !playerBaseline.equals(playerImage)) {
            stopBeforeOrAfterChanges(mc, "Your player inventory changed during the scan. Nothing was sorted."); return;
        }
        switch (purpose) {
            case SCAN -> {
                scanned.set(pendingChestIndex, chestState);
                if (playerBaseline == null) playerBaseline = playerImage;
                closeMenu(mc);
                scanIndex++;
                stage = Stage.SCAN_NEXT;
            }
            case VERIFY -> {
                if (!scanned.get(pendingChestIndex).equals(chestState)) {
                    stopBeforeOrAfterChanges(mc, "A selected chest changed during preflight. No items were moved."); return;
                }
                closeMenu(mc);
                scanIndex++;
                stage = Stage.VERIFY_NEXT;
            }
            case STASH -> executeLoanStash(mc, chestState);
            case ROUTE -> executeRouteStep(mc, chestState);
            case DEPOSIT -> executeDepositMove(mc, chestState);
            case RECONCILE_INTENT -> reconcileJournalIntent(mc, chestState);
            case RECOVER_ANCHOR -> executeAnchorRecovery(mc, chestState);
            case RESTORE_LOAN -> executeLoanRestore(mc, chestState);
        }
    }

    private void prepareSortOrDeposit(Minecraft mc) {
        if (mode == Mode.SORT) prepareSort(mc);
        else if (mode == Mode.DEPOSIT) prepareDeposit(mc);
        else beginRecovery(mc);
    }

    private void prepareSort(Minecraft mc) {
        affinityBeforeLoan = copyRows(scanned);
        working = copyRows(scanned);
        chooseScratchAndLoan(mc);
        if (scratchSlot < 0) {
            if (loanActive) { persistIfNeeded(mc, "no safe scratch slot"); }
            finish(mc, false, "No safe main-inventory scratch slot or temporary chest space is available. Nothing was changed.");
            return;
        }
        if (loanActive) { requestOpen(mc, loanChestIndex, Purpose.STASH); return; }
        buildSortPlan(mc);
    }

    private void chooseScratchAndLoan(Minecraft mc) {
        var reservations = InventoryTools.INSTANCE.reservationsForChestTools(mc);
        for (int slot = 9; slot <= 35; slot++) {
            if (mc.player.getInventory().getItem(slot).isEmpty() && !reservations.contains(slot)) { scratchSlot = slot; return; }
        }
        for (int slot = 9; slot <= 35; slot++) if (mc.player.getInventory().getItem(slot).isEmpty()) { scratchSlot = slot; return; }

        var candidateSlots = new ArrayList<Integer>();
        for (int slot = 9; slot <= 35; slot++) if (!mc.player.getInventory().getItem(slot).isEmpty()
                && !isBundle(InventoryTools.toPlanStack(mc.player.getInventory().getItem(slot)))) candidateSlots.add(slot);
        candidateSlots.sort(java.util.Comparator.<Integer>comparingInt(slot -> reservations.contains(slot) ? 1 : 0)
                .thenComparingInt(slot -> mc.player.getInventory().getItem(slot).getCount()).thenComparingInt(slot -> slot));
        for (int playerSlot : candidateSlots) {
            ItemStack stack = mc.player.getInventory().getItem(playerSlot);
            Stack item = InventoryTools.toPlanStack(stack);
            for (boolean emptyPass : new boolean[] { true, false }) {
                for (int chest = 0; chest < scanned.size(); chest++) for (int slot = 0; slot < scanned.get(chest).size(); slot++) {
                    Stack present = scanned.get(chest).get(slot);
                    if (emptyPass ? present != null : present == null || !present.sameKind(item)
                            || present.maxCount() - present.count() < item.count() || isBundle(present)) continue;
                    scratchSlot = playerSlot;
                    loanPlayerSlot = playerSlot;
                    loanOriginal = stack.copy();
                    loanBase = present == null ? ItemStack.EMPTY : stackFromSnapshot(mc, present);
                    loanCell = new ChestRoutePlanner.Cell(chest, slot);
                    loanChestIndex = chest;
                    loanActive = true;
                    pinned.add(loanCell);
                    return;
                }
            }
        }
    }

    private void executeLoanStash(Minecraft mc, List<Stack> chestState) {
        if (loanCell == null || !scanned.get(loanChestIndex).equals(chestState)
                || !ItemStack.matches(mc.player.getInventory().getItem(loanPlayerSlot), loanOriginal)) {
            stopBeforeOrAfterChanges(mc, "Temporary storage changed after preflight; no items were moved."); return;
        }
        int sourceMenuSlot = menuSlotForInventory(menu, loanPlayerSlot);
        if (sourceMenuSlot < 0) { stopBeforeOrAfterChanges(mc, "Could not locate the player storage slot safely."); return; }
        Stack expected = loanBase.isEmpty() ? InventoryTools.toPlanStack(loanOriginal)
                : new Stack(InventoryTools.toPlanStack(loanBase).itemIdentity(),
                    InventoryTools.toPlanStack(loanBase).components(), InventoryTools.toPlanStack(loanBase).sortKey(),
                    loanBase.getCount() + loanOriginal.getCount(), loanBase.getMaxStackSize());
        setIntent("LOAN_STASH", loanCell, loanPlayerSlot, InventoryTools.toPlanStack(loanBase), expected,
                InventoryTools.toPlanStack(loanOriginal), null);
        if (!saveJournal(mc)) {
            clearIntent();
            stopBeforeOrAfterChanges(mc, "Recovery intent could not be saved. The temporary stack was not moved."); return;
        }
        nativeClick(mc, sourceMenuSlot, 0);
        nativeClick(mc, loanCell.slot(), 0);
        if (!menu.getCarried().isEmpty()) { recoverCursor(mc); return; }
        Stack actual = InventoryTools.toPlanStack(menu.slots.get(loanCell.slot()).getItem());
        if (!java.util.Objects.equals(actual, expected) || !mc.player.getInventory().getItem(loanPlayerSlot).isEmpty()) {
            stopBeforeOrAfterChanges(mc, "Temporary storage did not match the safe plan. Recovery was saved if needed."); return;
        }
        working.get(loanChestIndex).set(loanCell.slot(), expected);
        playerExpected.set(loanPlayerSlot, null);
        playerBaseline = new ArrayList<>(playerExpected);
        loanActive = true;
        sendCheckpoint(mc);
    }

    private void buildSortPlan(Minecraft mc) {
        pinned.clear();
        for (int c = 0; c < working.size(); c++) for (int s = 0; s < working.get(c).size(); s++) {
            Stack stack = working.get(c).get(s);
            if (isBundle(stack)) pinned.add(new ChestRoutePlanner.Cell(c, s));
        }
        if (loanActive) pinned.add(loanCell);
        try {
            plan = ChestRoutePlanner.plan(working, affinityBeforeLoan, ChestCategories::category, pinned);
        } catch (RuntimeException e) {
            ChestAutomation.tell("Chest sort preflight could not make a safe complete layout: " + e.getMessage());
            if (loanActive) beginLoanRestore(mc); else finish(mc, false, "Chest sort stopped before moving items.");
            return;
        }
        stepIndex = 0;
        cargo = null;
        activeAnchor = null;
        if (plan.steps().isEmpty()) {
            if (loanActive) beginLoanRestore(mc); else finish(mc, true, "Selected chests are already sorted by category.");
            return;
        }
        continueRoute(mc);
    }

    private void continueRoute(Minecraft mc) {
        if (cancelRequested && cargo == null) {
            if (loanActive) beginLoanRestore(mc); else finish(mc, false, "Chest sort cancelled at a safe point.");
            return;
        }
        if (stepIndex >= plan.steps().size()) {
            if (cargo != null) { saveJournal(mc); finish(mc, false, "Routing stopped with safe recovery information. Use /it recover."); return; }
            if (loanActive) beginLoanRestore(mc); else finish(mc, true, "Selected chests sorted by category.");
            return;
        }
        var step = plan.steps().get(stepIndex);
        if (cancelRequested && cargo != null && !java.util.Objects.equals(step.cycleAnchor(), activeAnchor)) {
            beginAnchorRecovery(mc); return;
        }
        if (menu != null && menu.getRowCount() * 9 > step.cell().slot()
                && pendingChestIndex == step.cell().chest() && mc.player.containerMenu == menu) {
            executeRouteStep(mc, working.get(step.cell().chest()));
            return;
        }
        requestOpen(mc, step.cell().chest(), Purpose.ROUTE);
    }

    private void executeRouteStep(Minecraft mc, List<Stack> chestState) {
        var step = plan.steps().get(stepIndex);
        int chest = step.cell().chest(), slot = step.cell().slot();
        if (!working.get(chest).equals(chestState) || !java.util.Objects.equals(working.get(chest).get(slot), step.beforeSlot())
                || !java.util.Objects.equals(cargo, step.beforeCargo())) {
            stopBeforeOrAfterChanges(mc, "Chest or scratch contents changed during routing. No unverified moves will continue."); return;
        }
        if (step.beforeCargo() == null) activeAnchor = step.cycleAnchor();
        if (!java.util.Objects.equals(activeAnchor, step.cycleAnchor()) && step.afterCargo() != null) {
            stopBeforeOrAfterChanges(mc, "Routing cycle changed unexpectedly; stopping safely."); return;
        }
        int scratchMenuSlot = menuSlotForInventory(menu, scratchSlot);
        if (scratchMenuSlot < 0 || !java.util.Objects.equals(InventoryTools.toPlanStack(mc.player.getInventory().getItem(scratchSlot)), step.beforeCargo())) {
            stopBeforeOrAfterChanges(mc, "Scratch slot no longer matches the route plan."); return;
        }
        setIntent("ROUTE", step.cell(), -1, step.beforeSlot(), step.afterSlot(), step.beforeCargo(), step.afterCargo());
        if (!saveJournal(mc)) {
            clearIntent();
            stopBeforeOrAfterChanges(mc, "Recovery intent could not be saved. No chest items were moved."); return;
        }
        if (step.beforeCargo() == null) {
            nativeClick(mc, slot, 0);
            nativeClick(mc, scratchMenuSlot, 0);
        } else {
            nativeClick(mc, scratchMenuSlot, 0);
            nativeClick(mc, slot, 0);
            if (!menu.getCarried().isEmpty()) nativeClick(mc, scratchMenuSlot, 0);
        }
        if (!menu.getCarried().isEmpty()) { recoverCursor(mc); return; }
        Stack afterSlot = InventoryTools.toPlanStack(menu.slots.get(slot).getItem());
        Stack afterCargo = InventoryTools.toPlanStack(mc.player.getInventory().getItem(scratchSlot));
        if (!java.util.Objects.equals(afterSlot, step.afterSlot()) || !java.util.Objects.equals(afterCargo, step.afterCargo())) {
            stopBeforeOrAfterChanges(mc, "Native chest click did not match the exact route prediction."); return;
        }
        pendingCargoAfter = afterCargo;
        pendingAnchorAfter = afterCargo == null ? null : step.cycleAnchor();
        sendCheckpoint(mc);
    }

    private void prepareDeposit(Minecraft mc) {
        working = copyRows(scanned);
        affinityBeforeLoan = copyRows(scanned);
        var moves = new ArrayList<DepositMove>();
        var virtual = copyRows(working);
        for (MarkedStack selection : marked) {
            Stack wanted = InventoryTools.toPlanStack(selection.stack());
            if (wanted == null) continue;
            if (isBundle(wanted)) { undeposited.add(selection.slot()); continue; }
            var localOps = new ArrayList<DepositMove>();
            if (!planDepositStack(selection.slot(), wanted, virtual, localOps)) {
                undeposited.add(selection.slot());
                continue;
            }
            moves.addAll(localOps);
        }
        depositMoves = List.copyOf(moves);
        depositIndex = 0;
        if (depositMoves.isEmpty()) {
            finish(mc, true, depositSummary("No marked items fit the selected chests; marked items remain in your inventory."));
            return;
        }
        // Store the exact preflight result; execution updates this row by row after server confirmation.
        continueDeposit(mc);
    }

    private boolean planDepositStack(int sourceSlot, Stack wanted, List<List<Stack>> virtual, List<DepositMove> ops) {
        var exact = new ArrayList<Integer>();
        var sameCategory = new ArrayList<Integer>();
        var empty = new ArrayList<Integer>();
        String category = ChestCategories.category(wanted);
        for (int c = 0; c < virtual.size(); c++) {
            boolean hasExact = false, hasCategory = false, isEmpty = true;
            long exactCount = 0, categoryCount = 0;
            for (Stack stack : virtual.get(c)) if (stack != null) {
                isEmpty = false;
                if (stack.sameKind(wanted)) { hasExact = true; exactCount += stack.count(); }
                if (ChestCategories.category(stack).equals(category)) { hasCategory = true; categoryCount += stack.count(); }
            }
            if (hasExact) exact.add(c);
            else if (hasCategory) sameCategory.add(c);
            else if (isEmpty && scanned.get(c).stream().allMatch(java.util.Objects::isNull)) empty.add(c);
        }
        exact.sort(java.util.Comparator.<Integer>comparingLong(c -> countKind(virtual.get(c), wanted)).reversed().thenComparingInt(c -> c));
        sameCategory.sort(java.util.Comparator.<Integer>comparingLong(c -> countCategory(virtual.get(c), category)).reversed().thenComparingInt(c -> c));
        var destinations = new ArrayList<Integer>(); destinations.addAll(exact); destinations.addAll(sameCategory); destinations.addAll(empty);
        var remaining = new int[] { wanted.count() };
        var staged = new ArrayList<DepositMove>();
        var backup = copyRows(virtual);
        for (int chest : destinations) {
            for (int slot = 0; slot < virtual.get(chest).size() && remaining[0] > 0; slot++) {
                Stack present = virtual.get(chest).get(slot);
                if (present != null && !present.sameKind(wanted)) continue;
                int capacity = present == null ? wanted.maxCount() : present.maxCount() - present.count();
                int moved = Math.min(capacity, remaining[0]);
                if (moved <= 0) continue;
                int nextCount = (present == null ? 0 : present.count()) + moved;
                virtual.get(chest).set(slot, wanted.withCount(nextCount));
                staged.add(new DepositMove(sourceSlot, chest, slot, moved));
                remaining[0] -= moved;
            }
        }
        if (remaining[0] != 0) { copyInto(backup, virtual); return false; }
        ops.addAll(staged);
        return true;
    }

    private void continueDeposit(Minecraft mc) {
        if (cancelRequested || depositIndex >= depositMoves.size()) {
            finish(mc, !cancelRequested, depositSummary(cancelRequested
                    ? "Deposit cancelled at a safe point; all remaining marked items stay in your inventory."
                    : "Deposit finished."));
            return;
        }
        DepositMove move = depositMoves.get(depositIndex);
        if (menu != null && pendingChestIndex == move.chest() && mc.player.containerMenu == menu) {
            executeDepositMove(mc, working.get(move.chest()));
            return;
        }
        requestOpen(mc, move.chest(), Purpose.DEPOSIT);
    }

    private void executeDepositMove(Minecraft mc, List<Stack> chestState) {
        DepositMove move = depositMoves.get(depositIndex);
        if (!working.get(move.chest()).equals(chestState)) {
            stopBeforeOrAfterChanges(mc, "A selected chest changed during deposit. Remaining items stay with you."); return;
        }
        Stack source = playerExpected.get(move.sourceSlot());
        Stack destination = working.get(move.chest()).get(move.slot());
        if (source == null || isBundle(source) || move.count() > source.count()
                || destination != null && !destination.sameKind(source)) {
            stopBeforeOrAfterChanges(mc, "A marked stack changed after deposit preflight. Remaining items stay with you."); return;
        }
        int destMenuSlot = move.slot();
        int playerMenuSlot = menuSlotForInventory(menu, move.sourceSlot());
        if (playerMenuSlot < 0) { stopBeforeOrAfterChanges(mc, "Could not locate the marked player slot in the chest menu."); return; }
        int remaining = source.count() - move.count();
        Stack expectedDestination = source.withCount((destination == null ? 0 : destination.count()) + move.count());
        Stack expectedSource = source.withCount(remaining);
        setIntent("DEPOSIT", new ChestRoutePlanner.Cell(move.chest(), move.slot()), move.sourceSlot(),
                destination, expectedDestination, source, expectedSource);
        if (!saveJournal(mc)) {
            clearIntent();
            stopBeforeOrAfterChanges(mc, "Recovery intent could not be saved. The marked items were not moved."); return;
        }
        nativeClick(mc, playerMenuSlot, 0);
        if (remaining == 0 && (destination == null || destination.count() + move.count() <= destination.maxCount())) {
            nativeClick(mc, destMenuSlot, 0);
        } else {
            for (int i = 0; i < move.count(); i++) nativeClick(mc, destMenuSlot, 1);
            if (!menu.getCarried().isEmpty()) nativeClick(mc, playerMenuSlot, 0);
        }
        if (!menu.getCarried().isEmpty()) { recoverCursor(mc); return; }
        if (!java.util.Objects.equals(InventoryTools.toPlanStack(menu.slots.get(destMenuSlot).getItem()), expectedDestination)
                || !java.util.Objects.equals(InventoryTools.toPlanStack(mc.player.getInventory().getItem(move.sourceSlot())), expectedSource)) {
            stopBeforeOrAfterChanges(mc, "Native deposit click did not match the exact preflighted transfer."); return;
        }
        working.get(move.chest()).set(move.slot(), expectedDestination);
        playerExpected.set(move.sourceSlot(), expectedSource);
        playerBaseline = new ArrayList<>(playerExpected);
        sendCheckpoint(mc);
    }

    private void processCheckpoint(Minecraft mc, ClientboundContainerSetContentPacket packet) {
        if (menu == null || packet.containerId() != menu.containerId || !validFullMenuPacket(packet, menu)) return;
        if (!packetItemsEqual(packet, expectedMenu) || !packet.carriedItem().isEmpty()) {
            if (mode == Mode.SORT) saveJournal(mc);
            stopWithoutOpeningAnother(mc, "Server inventory correction differed from the predicted operation. No more chests will be opened.");
            return;
        }
        partialSync = false;
        stage = Stage.OPEN_CONTENT; // Reuse the operation dispatcher at the acknowledged boundary.
        switch (purpose) {
            case STASH -> { buildSortPlan(mc); }
            case ROUTE -> {
                var step = plan.steps().get(stepIndex);
                working.get(step.cell().chest()).set(step.cell().slot(), step.afterSlot());
                cargo = pendingCargoAfter;
                activeAnchor = pendingAnchorAfter;
                journalExpectedCargo = cargo;
                playerExpected.set(scratchSlot, cargo);
                playerBaseline = new ArrayList<>(playerExpected);
                pendingCargoAfter = null;
                pendingAnchorAfter = null;
                clearIntent();
                if (cargo != null || loanActive) saveJournal(mc);
                stepIndex++;
                continueRoute(mc);
            }
            case DEPOSIT -> {
                clearIntent();
                journalExpectedCargo = null;
                ChestRecoveryJournal.clear(mc, ChestRecoveryJournal.fingerprint(mc));
                depositIndex++;
                continueDeposit(mc);
            }
            case RECOVER_ANCHOR -> {
                if (mode != Mode.RECOVERY && pendingAnchorRestoreStack != null)
                    working.get(activeAnchor.chest()).set(activeAnchor.slot(), pendingAnchorRestoreStack);
                cargo = null;
                activeAnchor = null;
                pendingAnchorRestoreStack = null;
                clearIntent();
                journalExpectedCargo = null;
                if (scratchSlot >= 0) { playerExpected.set(scratchSlot, null); playerBaseline = new ArrayList<>(playerExpected); }
                if (mode == Mode.RECOVERY && recoveryEntry != null && recoveryEntry.loanCount() > 0) {
                    saveJournal(mc);
                    beginLoanRestore(mc);
                } else if (loanActive) { saveJournal(mc); beginLoanRestore(mc); }
                else { ChestRecoveryJournal.clear(mc, mode == Mode.RECOVERY ? recoveryEntry.fingerprint() : ChestRecoveryJournal.fingerprint(mc)); finish(mc, false, "Scratch item returned to the original chest vacancy."); }
            }
            case RESTORE_LOAN -> {
                loanActive = false;
                if (mode == Mode.RECOVERY) ChestRecoveryJournal.clear(mc, recoveryEntry.fingerprint());
                else ChestRecoveryJournal.clear(mc, ChestRecoveryJournal.fingerprint(mc));
                finish(mc, !cancelRequested, cancelRequested ? "Cancelled safely; borrowed storage was restored." : "Chest workflow completed; borrowed storage was restored.");
            }
            default -> { }
        }
    }

    private void sendCheckpoint(Minecraft mc) {
        if (menu == null || !menu.getCarried().isEmpty()) {
            stopBeforeOrAfterChanges(mc, "A native click group did not finish with an empty cursor."); return;
        }
        expectedMenu = snapshotMenu(menu);
        checkpointTick = now;
        stage = Stage.WAIT_CHECKPOINT;
        pendingFullContent = null;
        partialSync = false;
        lastCheckpointMenuId = menu.containerId;
        requestFullSync(mc, menu);
    }

    private void requestFullSync(Minecraft mc, net.minecraft.world.inventory.AbstractContainerMenu targetMenu) {
        if (mc.getConnection() == null || targetMenu == null) return;
        var packet = new ServerboundContainerClickPacket(targetMenu.containerId, -1, (short) -1, (byte) 0,
                ContainerInput.PICKUP, Int2ObjectMaps.emptyMap(), HashedStack.EMPTY);
        mc.getConnection().getConnection().send(packet);
    }

    private void checkpointTimedOut(Minecraft mc) {
        if (mode == Mode.SORT) saveJournal(mc);
        stopWithoutOpeningAnother(mc, "The server did not send the required full inventory checkpoint. No further chest was opened.");
    }

    private void unresolvedOpen(Minecraft mc) {
        unresolvedOpen = true;
        ChestAutomation.INSTANCE.fenceUnresolvedOpen(mc);
        if (mode == Mode.SORT) saveJournal(mc);
        stopWithoutOpeningAnother(mc, "Chest open could not be confirmed. No other chest was opened; use /it status or /it recover if needed.");
    }

    private void closeMenu(Minecraft mc) {
        if (menu != null && !menu.getCarried().isEmpty()) { stopBeforeOrAfterChanges(mc, "Refusing to close a chest while an item is on the cursor."); return; }
        if (mc.player.containerMenu != mc.player.inventoryMenu) mc.player.closeContainer();
        if (mc.gui.screen() != null) mc.gui.setScreen(null);
        menu = null;
        pendingChest = null;
    }

    private void executeAnchorRecovery(Minecraft mc, List<Stack> chestState) {
        ChestRoutePlanner.Cell anchor = activeAnchor;
        boolean expectedEmpty = anchor != null && anchor.slot() >= 0 && anchor.slot() < chestState.size()
                && chestState.get(anchor.slot()) == null;
        boolean snapshotMatches = mode == Mode.RECOVERY || anchor != null && anchor.chest() < working.size()
                && working.get(anchor.chest()).equals(chestState);
        if (anchor == null || anchor.chest() >= chests.size() || !snapshotMatches || !expectedEmpty || cargo == null) {
            saveJournal(mc);
            stopWithoutOpeningAnother(mc, "The scratch item could not be returned safely. It remains in your inventory; /it recover can retry.");
            return;
        }
        int scratchMenuSlot = menuSlotForInventory(menu, scratchSlot);
        if (scratchMenuSlot < 0) { saveJournal(mc); stopWithoutOpeningAnother(mc, "Could not access the scratch slot for recovery."); return; }
        setIntent("ANCHOR_RETURN", anchor, -1, null, cargo, cargo, null);
        if (!saveJournal(mc)) {
            clearIntent();
            stopWithoutOpeningAnother(mc, "Recovery intent could not be saved. The scratch item remains in your inventory."); return;
        }
        nativeClick(mc, scratchMenuSlot, 0);
        nativeClick(mc, anchor.slot(), 0);
        if (!menu.getCarried().isEmpty()) { recoverCursor(mc); return; }
        Stack placed = InventoryTools.toPlanStack(menu.slots.get(anchor.slot()).getItem());
        if (!java.util.Objects.equals(placed, cargo) || !mc.player.getInventory().getItem(scratchSlot).isEmpty()) {
            saveJournal(mc); stopWithoutOpeningAnother(mc, "Scratch recovery did not match the current authoritative state."); return;
        }
        pendingAnchorRestoreStack = placed;
        sendCheckpoint(mc);
        purpose = Purpose.RECOVER_ANCHOR;
    }

    private void beginAnchorRecovery(Minecraft mc) {
        if (activeAnchor == null || cargo == null) {
            if (loanActive) beginLoanRestore(mc); else finish(mc, false, "Cancelled at a safe point.");
            return;
        }
        int chest = activeAnchor.chest();
        if (menu != null && pendingChestIndex == chest && mc.player.containerMenu == menu) {
            executeAnchorRecovery(mc, working.get(chest));
        } else requestOpen(mc, chest, Purpose.RECOVER_ANCHOR);
    }

    private void beginLoanRestore(Minecraft mc) {
        if (mode == Mode.RECOVERY && recoveryEntry != null && recoveryEntry.loanCount() > 0) {
            ChestAutomation.ChestRef ref = ChestAutomation.chestRef(mc, recoveryEntry.loanChest());
            if (ref == null) { saveJournal(mc); finish(mc, false, "Borrowed stack chest is unavailable; recovery journal was kept."); return; }
            int index = indexOf(ref);
            if (index < 0) { saveJournal(mc); finish(mc, false, "Borrowed stack chest is not selected/reachable; journal was kept."); return; }
            requestOpen(mc, index, Purpose.RESTORE_LOAN); return;
        }
        if (!loanActive) { finish(mc, !cancelRequested, "No temporary storage needs restoration."); return; }
        requestOpen(mc, loanChestIndex, Purpose.RESTORE_LOAN);
    }

    private void reconcileJournalIntent(Minecraft mc, List<Stack> chestState) {
        if (intentCell == null || intentCell.chest() != pendingChestIndex || intentCell.slot() < 0
                || intentCell.slot() >= chestState.size()) {
            stopWithoutOpeningAnother(mc, "Recovery intent does not match this chest. No items were moved and the journal was kept.");
            return;
        }
        Stack observedSlot = chestState.get(intentCell.slot());
        if ("DEPOSIT".equals(intentKind)) {
            if (intentSourceSlot < 0 || intentSourceSlot > 35) {
                stopWithoutOpeningAnother(mc, "Deposit journal has an invalid source slot. No items were moved."); return;
            }
            Stack observedSource = InventoryTools.toPlanStack(mc.player.getInventory().getItem(intentSourceSlot));
            boolean before = java.util.Objects.equals(observedSlot, intentSlotBefore)
                    && java.util.Objects.equals(observedSource, intentCargoBefore);
            boolean after = java.util.Objects.equals(observedSlot, intentSlotAfter)
                    && java.util.Objects.equals(observedSource, intentCargoAfter);
            if (!before && !after) {
                saveJournal(mc);
                stopWithoutOpeningAnother(mc, "Marked deposit no longer matches either saved state. It was left untouched; journal kept.");
                return;
            }
            ChestRecoveryJournal.clear(mc, recoveryEntry.fingerprint());
            finish(mc, true, before ? "Interrupted deposit was not applied; the journal was reconciled safely."
                    : "Interrupted deposit was already applied; the journal was reconciled safely.");
            return;
        }
        if (!"ROUTE".equals(intentKind) && !"ANCHOR_RETURN".equals(intentKind)) {
            stopWithoutOpeningAnother(mc, "Unknown saved inventory intent. It was left untouched for manual reconciliation.");
            return;
        }
        Stack observedCargo = InventoryTools.toPlanStack(mc.player.getInventory().getItem(scratchSlot));
        boolean before = java.util.Objects.equals(observedSlot, intentSlotBefore)
                && java.util.Objects.equals(observedCargo, intentCargoBefore);
        boolean after = java.util.Objects.equals(observedSlot, intentSlotAfter)
                && java.util.Objects.equals(observedCargo, intentCargoAfter);
        if (!before && !after) {
            saveJournal(mc);
            stopWithoutOpeningAnother(mc, "Scratch and chest no longer match either saved operation state. Nothing was moved; journal kept.");
            return;
        }
        clearIntent();
        if (observedCargo == null) {
            journalExpectedCargo = null;
            if (recoveryEntry.loanCount() > 0) { saveJournal(mc); beginLoanRestore(mc); }
            else {
                ChestRecoveryJournal.clear(mc, recoveryEntry.fingerprint());
                finish(mc, true, "Interrupted chest operation is already at a safe cursor-empty state.");
            }
            return;
        }
        if (recoveryEntry.anchor() == null || recoveryEntry.anchorSlot() < 0) {
            stopWithoutOpeningAnother(mc, "Journaled scratch item has no valid return vacancy. It remains in your inventory."); return;
        }
        int anchorChest = indexForPos(recoveryEntry.anchor());
        if (anchorChest < 0) {
            stopWithoutOpeningAnother(mc, "Journaled return chest is unavailable. Scratch item remains in your inventory; journal kept."); return;
        }
        cargo = observedCargo;
        journalExpectedCargo = cargo;
        activeAnchor = new ChestRoutePlanner.Cell(anchorChest, recoveryEntry.anchorSlot());
        if (anchorChest == pendingChestIndex) executeAnchorRecovery(mc, chestState);
        else requestOpen(mc, anchorChest, Purpose.RECOVER_ANCHOR);
    }

    private void executeLoanRestore(Minecraft mc, List<Stack> chestState) {
        int chest = mode == Mode.RECOVERY ? indexForPos(recoveryEntry.loanChest()) : loanChestIndex;
        int cell = mode == Mode.RECOVERY ? recoveryEntry.loanSlot() : loanCell.slot();
        int sourceSlot = mode == Mode.RECOVERY ? recoveryEntry.loanPlayerSlot() : loanPlayerSlot;
        ItemStack original = mode == Mode.RECOVERY ? recoveryEntry.loanOriginal() : loanOriginal;
        ItemStack base = mode == Mode.RECOVERY ? recoveryEntry.loanBase() : loanBase;
        int loanCount = mode == Mode.RECOVERY ? recoveryEntry.loanCount() : loanOriginal.getCount();
        if (chest < 0 || cell < 0 || cell >= chestState.size() || sourceSlot < 0 || sourceSlot > 35) {
            saveJournal(mc); stopWithoutOpeningAnother(mc, "Original player slot is occupied. Borrowed items remain safely in the chest."); return;
        }
        Stack observed = chestState.get(cell);
        Stack expected;
        if (original.isEmpty() || loanCount <= 0) { ChestRecoveryJournal.clear(mc, ChestRecoveryJournal.fingerprint(mc)); finish(mc, true, "Recovery already has no borrowed stack."); return; }
        Stack originalPlan = InventoryTools.toPlanStack(original);
        Stack basePlan = InventoryTools.toPlanStack(base);
        if (base.isEmpty()) expected = originalPlan;
        else expected = basePlan.withCount(base.getCount() + loanCount);
        ItemStack sourceItem = mc.player.getInventory().getItem(sourceSlot);
        if (!sourceItem.isEmpty()) {
            if (ItemStack.matches(sourceItem, original) && java.util.Objects.equals(observed, basePlan)) {
                loanActive = false;
                ChestRecoveryJournal.clear(mc, mode == Mode.RECOVERY ? recoveryEntry.fingerprint() : ChestRecoveryJournal.fingerprint(mc));
                finish(mc, true, "Borrowed stack was never moved; recovery journal cleared.");
                return;
            }
            saveJournal(mc); stopWithoutOpeningAnother(mc, "Original player slot is occupied. Borrowed items remain safely in the chest."); return;
        }
        if (!java.util.Objects.equals(observed, expected)) {
            saveJournal(mc); stopWithoutOpeningAnother(mc, "Borrowed stack cell no longer matches the journal; it was left untouched."); return;
        }
        int playerMenuSlot = menuSlotForInventory(menu, sourceSlot);
        if (playerMenuSlot < 0) { saveJournal(mc); stopWithoutOpeningAnother(mc, "Could not access the original player slot."); return; }
        setIntent("LOAN_RESTORE", new ChestRoutePlanner.Cell(chest, cell), sourceSlot,
                expected, basePlan, null, originalPlan);
        if (!saveJournal(mc)) {
            clearIntent();
            stopWithoutOpeningAnother(mc, "Recovery intent could not be saved. The borrowed stack remains in the chest."); return;
        }
        nativeClick(mc, cell, 0);
        for (int i = 0; i < base.getCount(); i++) nativeClick(mc, cell, 1);
        if (!menu.getCarried().isEmpty()) nativeClick(mc, playerMenuSlot, 0);
        if (!menu.getCarried().isEmpty() || !ItemStack.matches(mc.player.getInventory().getItem(sourceSlot), original)
                || !java.util.Objects.equals(InventoryTools.toPlanStack(menu.slots.get(cell).getItem()), InventoryTools.toPlanStack(base))) {
            saveJournal(mc); stopWithoutOpeningAnother(mc, "Borrowed stack could not be restored exactly; journal was kept."); return;
        }
        playerExpected.set(sourceSlot, originalPlan);
        playerBaseline = new ArrayList<>(playerExpected);
        sendCheckpoint(mc);
        purpose = Purpose.RESTORE_LOAN;
    }

    private void beginRecovery(Minecraft mc) {
        if (mode != Mode.RECOVERY || recoveryEntry == null) { finish(mc, false, "No recovery journal is available."); return; }
        if ("DEPOSIT".equals(intentKind)) {
            int intentChestIndex = intentCell == null ? -1 : intentCell.chest();
            if (intentChestIndex < 0) { stopWithoutOpeningAnother(mc, "Deposit recovery has no matching chest; the journal was kept."); return; }
            requestOpen(mc, intentChestIndex, Purpose.RECONCILE_INTENT);
            return;
        }
        int scratch = recoveryEntry.scratchSlot();
        if (scratch < 0 || scratch > 35) { finish(mc, false, "Recovery journal has an invalid scratch slot; it was left untouched."); return; }
        if (intentKind != null && intentKind.startsWith("LOAN_")) {
            beginLoanRestore(mc);
            return;
        }
        if (intentKind != null) {
            int intentChestIndex = intentCell == null ? -1 : intentCell.chest();
            if (intentChestIndex < 0) { stopWithoutOpeningAnother(mc, "Recovery intent has no matching chest; the journal was kept."); return; }
            requestOpen(mc, intentChestIndex, Purpose.RECONCILE_INTENT);
            return;
        }
        if (recoveryEntry.anchor() != null && !recoveryEntry.expectedCargoKnown()) {
            stopWithoutOpeningAnother(mc, "This older recovery journal does not identify its scratch item. It was left untouched for manual reconciliation."); return;
        }
        ItemStack held = mc.player.getInventory().getItem(scratch);
        if (held.isEmpty() && recoveryEntry.anchor() != null && recoveryEntry.expectedCargoKnown()
                && !recoveryEntry.expectedCargo().isEmpty()) {
            stopWithoutOpeningAnother(mc, "Scratch slot is empty but the journal expects an item. It was left untouched and the journal was kept."); return;
        }
        if (recoveryEntry.loanCount() > 0 && intentKind == null
                && held.isEmpty() && (recoveryEntry.anchor() == null || recoveryEntry.expectedCargo().isEmpty())) {
            beginLoanRestore(mc);
            return;
        }
        if (!held.isEmpty() && recoveryEntry.anchor() != null) {
            if (!java.util.Objects.equals(InventoryTools.toPlanStack(held), InventoryTools.toPlanStack(recoveryEntry.expectedCargo()))) {
                stopWithoutOpeningAnother(mc, "Scratch slot no longer contains the journaled item. It was left untouched and the journal was kept."); return;
            }
            int anchorChestIndex = indexForPos(recoveryEntry.anchor());
            if (anchorChestIndex < 0) { saveJournal(mc); finish(mc, false, "Scratch item is safe in your inventory, but its chest is unavailable. Journal kept."); return; }
            scratchSlot = scratch;
            cargo = InventoryTools.toPlanStack(held);
            activeAnchor = new ChestRoutePlanner.Cell(anchorChestIndex, recoveryEntry.anchorSlot());
            requestOpen(mc, anchorChestIndex, Purpose.RECOVER_ANCHOR);
            return;
        }
        if (!held.isEmpty()) {
            stopWithoutOpeningAnother(mc, "Scratch slot contains an item but the journal has no recovery destination. It was left untouched."); return;
        }
        if (recoveryEntry.loanCount() > 0) { beginLoanRestore(mc); return; }
        ChestRecoveryJournal.clear(mc, recoveryEntry.fingerprint());
        finish(mc, true, "No scratch or borrowed item remains; recovery journal cleared.");
    }

    private void beginDepositRecovery(Minecraft mc) { }

    private void recoverCursor(Minecraft mc) {
        saveJournal(mc);
        stopWithoutOpeningAnother(mc, menu != null && !menu.getCarried().isEmpty()
                ? "A click group left an item on the cursor. It was left untouched; keep this menu open and place it manually before closing. The recovery journal was kept."
                : "The cursor could not be reconciled. The recovery journal was kept; inspect the open menu before continuing.");
    }

    private void stopBeforeOrAfterChanges(Minecraft mc, String message) {
        failure = message;
        if (menu != null && !menu.getCarried().isEmpty()) { recoverCursor(mc); return; }
        if (cargo != null) { beginAnchorRecovery(mc); return; }
        if (loanActive) { beginLoanRestore(mc); return; }
        if (stage == Stage.WAIT_OPEN) {
            if (!barrierSent) return; // keep the one open request outstanding until its ordered barrier resolves
        }
        finish(mc, false, message);
    }

    private void stopWithoutOpeningAnother(Minecraft mc, String message) {
        failure = message;
        persistIfNeeded(mc, message);
        // Do not send another open request after an unresolved generic menu packet. Cursor is empty at boundaries.
        done = true;
        ChestAutomation.tell(message);
    }

    private void abortWithoutOpening(Minecraft mc, String message) {
        fencePendingOpenIfConnectionIsCurrent(mc);
        persistIfNeeded(mc, message);
        done = true;
        ChestAutomation.tell(message);
    }

    private void fencePendingOpenIfConnectionIsCurrent(Minecraft mc) {
        Object current = mc.getConnection() == null ? null : mc.getConnection().getConnection();
        if (stage == Stage.WAIT_OPEN && openRequestConnection != null && openRequestConnection == current)
            ChestAutomation.INSTANCE.fenceUnresolvedOpen(mc);
    }

    private void finish(Minecraft mc, boolean success, String message) {
        if (menu != null && menu.getCarried().isEmpty() && mc.player != null && mc.player.containerMenu == menu)
            closeMenu(mc);
        if (success && mode == Mode.RECOVERY && recoveryEntry != null)
            ChestRecoveryJournal.clear(mc, recoveryEntry.fingerprint());
        if (success && !loanActive && cargo == null && mode != Mode.RECOVERY)
            ChestRecoveryJournal.clear(mc, ChestRecoveryJournal.fingerprint(mc));
        done = true;
        ChestAutomation.tell(message);
    }

    private void persistIfNeeded(Minecraft mc, String reason) {
        if (cargo == null && !loanActive && intentKind == null
                && (mode != Mode.RECOVERY || recoveryEntry == null
                    || recoveryEntry.loanCount() <= 0 && recoveryEntry.anchor() == null && recoveryEntry.intentKind() == null)) return;
        if (!saveJournal(mc)) ChestAutomation.tell("Could not save the recovery journal; leave inventory items where they are and do not move them.");
        if (reason != null) org.slf4j.LoggerFactory.getLogger("inventory-tools").warn("Chest workflow persisted recovery: {}", reason);
    }

    private boolean saveJournal(Minecraft mc) {
        boolean recoveringLoan = mode == Mode.RECOVERY && recoveryEntry != null && recoveryEntry.loanCount() > 0;
        if (mc.level == null || mc.player == null) return false;
        if (cargo == null && !loanActive && !recoveringLoan && intentKind == null) return true;
        String fingerprint = mode == Mode.RECOVERY && recoveryEntry != null
                ? recoveryEntry.fingerprint() : ChestRecoveryJournal.fingerprint(mc);
        if (fingerprint == null) return false;
        BlockPos anchorPos = activeAnchor != null && activeAnchor.chest() < chests.size()
                ? chests.get(activeAnchor.chest()).canonical()
                : recoveryEntry == null ? null : recoveryEntry.anchor();
        int anchorSlot = activeAnchor != null ? activeAnchor.slot() : recoveryEntry == null ? -1 : recoveryEntry.anchorSlot();
        BlockPos loanPos = loanActive && loanChestIndex >= 0 ? chests.get(loanChestIndex).canonical()
                : recoveringLoan ? recoveryEntry.loanChest() : null;
        int loanSlot = loanActive && loanCell != null ? loanCell.slot()
                : recoveringLoan ? recoveryEntry.loanSlot() : -1;
        int loanPlayer = loanActive ? loanPlayerSlot : recoveringLoan ? recoveryEntry.loanPlayerSlot() : -1;
        int loanCount = loanActive ? loanOriginal.getCount() : recoveringLoan ? recoveryEntry.loanCount() : 0;
        ItemStack loanOriginalStack = loanActive ? loanOriginal : recoveringLoan ? recoveryEntry.loanOriginal() : ItemStack.EMPTY;
        ItemStack loanBaseStack = loanActive ? loanBase : recoveringLoan ? recoveryEntry.loanBase() : ItemStack.EMPTY;
        BlockPos intentChestPos = intentCell != null && intentCell.chest() < chests.size()
                ? chests.get(intentCell.chest()).canonical() : null;
        var entry = new ChestRecoveryJournal.Entry(fingerprint, mc.level.dimension().identifier().toString(),
                scratchSlot >= 0 ? scratchSlot : recoveryEntry == null ? -1 : recoveryEntry.scratchSlot(),
                anchorPos, anchorSlot, loanPos, loanSlot, loanPlayer, loanCount, loanOriginalStack, loanBaseStack,
                intentKind, intentChestPos, intentCell == null ? -1 : intentCell.slot(), intentSourceSlot,
                stackFromSnapshot(mc, intentSlotBefore), stackFromSnapshot(mc, intentSlotAfter),
                stackFromSnapshot(mc, intentCargoBefore), stackFromSnapshot(mc, intentCargoAfter),
                stackFromSnapshot(mc, journalExpectedCargo), journalExpectedCargoKnown);
        return ChestRecoveryJournal.save(mc, entry);
    }

    private void setIntent(String kind, ChestRoutePlanner.Cell cell, int sourceSlot,
                           Stack slotBefore, Stack slotAfter, Stack cargoBefore, Stack cargoAfter) {
        intentKind = kind;
        intentCell = cell;
        intentSourceSlot = sourceSlot;
        intentSlotBefore = slotBefore;
        intentSlotAfter = slotAfter;
        intentCargoBefore = cargoBefore;
        intentCargoAfter = cargoAfter;
        journalExpectedCargo = cargoAfter != null ? cargoAfter : cargoBefore;
        journalExpectedCargoKnown = true;
    }

    private void clearIntent() {
        intentKind = null;
        intentCell = null;
        intentSourceSlot = -1;
        intentSlotBefore = intentSlotAfter = intentCargoBefore = intentCargoAfter = null;
    }

    private void sendCheckpointNoOp(Minecraft mc) { requestFullSync(mc, menu); }

    private boolean validFullMenuPacket(ClientboundContainerSetContentPacket packet, ChestMenu target) {
        return packet.containerId() == target.containerId && packet.items().size() == target.slots.size();
    }

    private static boolean packetItemsEqual(ClientboundContainerSetContentPacket packet, List<Stack> expected) {
        if (packet.items().size() != expected.size()) return false;
        for (int i = 0; i < expected.size(); i++)
            if (!java.util.Objects.equals(InventoryTools.toPlanStack(packet.items().get(i)), expected.get(i))) return false;
        return true;
    }

    private void nativeClick(Minecraft mc, int menuSlot, int button) {
        mc.gameMode.handleContainerInput(menu.containerId, menuSlot, button, ContainerInput.PICKUP, mc.player);
    }

    private static List<Stack> snapshotPlayer(Minecraft mc) {
        if (mc.player == null) return null;
        var result = new ArrayList<Stack>(36);
        for (int i = 0; i < 36; i++) result.add(InventoryTools.toPlanStack(mc.player.getInventory().getItem(i)));
        return result;
    }

    private static List<Stack> playerFromMenu(ChestMenu menu) {
        var result = new ArrayList<Stack>(Collections.nCopies(36, null));
        for (Slot slot : menu.slots) if (slot.container instanceof net.minecraft.world.entity.player.Inventory) {
            int physical = slot.getContainerSlot();
            if (physical >= 0 && physical < 36) result.set(physical, InventoryTools.toPlanStack(slot.getItem()));
        }
        return result;
    }

    private static List<Stack> snapshotMenu(ChestMenu menu) {
        var result = new ArrayList<Stack>(menu.slots.size());
        for (Slot slot : menu.slots) result.add(InventoryTools.toPlanStack(slot.getItem()));
        return result;
    }

    private static List<Stack> snapshotMenuRange(ChestMenu menu, int first, int count) {
        var result = new ArrayList<Stack>(count);
        for (int i = first; i < first + count; i++) result.add(InventoryTools.toPlanStack(menu.slots.get(i).getItem()));
        return result;
    }

    private static int menuSlotForInventory(ChestMenu menu, int physical) {
        for (int index = 0; index < menu.slots.size(); index++) {
            Slot slot = menu.slots.get(index);
            if (slot.container instanceof net.minecraft.world.entity.player.Inventory && slot.getContainerSlot() == physical) return index;
        }
        return -1;
    }

    private static boolean isBundle(Stack stack) { return stack != null && stack.sortKey().contains("bundle"); }

    private static ItemStack stackFromSnapshot(Minecraft mc, Stack stack) {
        if (stack == null) return ItemStack.EMPTY;
        var result = new ItemStack((net.minecraft.world.item.Item) stack.itemIdentity(), stack.count());
        if (stack.components() instanceof net.minecraft.core.component.DataComponentMap components)
            result.applyComponents(components);
        return result;
    }

    private int indexOf(ChestAutomation.ChestRef ref) {
        for (int i = 0; i < chests.size(); i++) if (chests.get(i).canonical().equals(ref.canonical())) return i;
        return -1;
    }

    private int indexForPos(BlockPos pos) {
        if (pos == null) return -1;
        for (int i = 0; i < chests.size(); i++) if (chests.get(i).canonical().equals(pos)
                || chests.get(i).openPos().equals(pos)) return i;
        return -1;
    }

    private int scannedCapacity(int chest) { return chest < 0 || chest >= scanned.size() || scanned.get(chest) == null ? -1 : scanned.get(chest).size(); }

    private static long countKind(List<Stack> row, Stack kind) {
        return row.stream().filter(item -> item != null && item.sameKind(kind)).mapToLong(Stack::count).sum();
    }
    private static long countCategory(List<Stack> row, String category) {
        return row.stream().filter(item -> item != null && ChestCategories.category(item).equals(category)).mapToLong(Stack::count).sum();
    }

    private static List<List<Stack>> copyRows(List<List<Stack>> rows) {
        var result = new ArrayList<List<Stack>>(rows.size());
        for (var row : rows) result.add(row == null ? null : new ArrayList<>(row));
        return result;
    }
    private static void copyInto(List<List<Stack>> from, List<List<Stack>> to) {
        for (int i = 0; i < from.size(); i++) to.set(i, new ArrayList<>(from.get(i)));
    }

    private String depositSummary(String prefix) {
        if (undeposited.isEmpty()) return prefix;
        return prefix + " " + undeposited.size() + " marked stack(s) had no exact, category, or empty-chest capacity and remain in your inventory.";
    }

    private static String pos(BlockPos pos) { return pos.getX() + "," + pos.getY() + "," + pos.getZ(); }
}
