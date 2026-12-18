package dev.rickebo.inventorytools;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerContext;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.Container;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import dev.rickebo.inventorytools.mixin.AbstractContainerScreenAccessor;

/** Exercises selected real chests, native open/click packets, full-sync checkpoints and deposit marking. */
public final class ChestWorkflowGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        var original = InventoryTools.INSTANCE.config;
        try (TestDedicatedServerContext server = context.worldBuilder().createServer();
             TestDedicatedServerConnection connection = server.connect()) {
            connection.waitForChunksDownload();
            server.runCommand("gamemode survival @a");
            var fixtureRef = new AtomicReference<Fixture>();
            server.runOnServer(s -> {
                var player = connection.getServerPlayer();
                var level = player.level();
                var origin = player.blockPosition();
                var redstoneChestPos = origin.offset(2, 0, 0);
                var woodChestPos = origin.offset(0, 0, 2);
                level.setBlock(redstoneChestPos, Blocks.CHEST.defaultBlockState(), 3);
                level.setBlock(woodChestPos, Blocks.CHEST.defaultBlockState(), 3);
                Container redstone = (Container) level.getBlockEntity(redstoneChestPos);
                Container wood = (Container) level.getBlockEntity(woodChestPos);
                redstone.setItem(0, new ItemStack(Items.REDSTONE, 32));
                redstone.setItem(1, new ItemStack(Items.OAK_PLANKS, 2));
                wood.setItem(0, new ItemStack(Items.OAK_PLANKS, 12));
                wood.setItem(1, new ItemStack(Items.REDSTONE, 4));
                player.getInventory().setItem(0, new ItemStack(Items.OAK_PLANKS, 6));
                if (!player.getMainHandItem().is(Items.OAK_PLANKS))
                    throw new AssertionError("Test fixture did not place a usable block item in the main hand");
                level.setBlock(redstoneChestPos.above(), Blocks.AIR.defaultBlockState(), 3);
                redstone.setChanged(); wood.setChanged();
                var playerBefore = new ArrayList<ItemStack>();
                for (int i = 0; i < 36; i++) playerBefore.add(player.getInventory().getItem(i).copy());
                fixtureRef.set(new Fixture(redstoneChestPos, woodChestPos, playerBefore,
                        combinedTotals(redstone, wood, player.getInventory())));
            });
            connection.waitForClientboundPackets();
            context.waitTicks(3);
            var fixture = fixtureRef.get();
            context.runOnClient(mc -> {
                InventoryTools.INSTANCE.config = new InventoryConfig();
                ChestAutomation.INSTANCE.clearSelection();
                ChestAutomation.INSTANCE.selectBlock(fixture.redstoneChest);
                ChestAutomation.INSTANCE.selectBlock(fixture.woodChest);
                if (ChestAutomation.INSTANCE.selectedCount() != 2)
                    throw new AssertionError("Distinct reachable chests were not selected");
            });
            context.waitTicks(2);
            context.takeScreenshot("selected-chest-outlines");
            context.runOnClient(mc -> ChestAutomation.INSTANCE.startSort());
            context.waitFor(mc -> !ChestAutomation.INSTANCE.isBusy(), 900);
            connection.waitForServerboundPackets();
            server.runOnServer(s -> {
                var player = connection.getServerPlayer();
                var level = player.level();
                Container redstone = (Container) level.getBlockEntity(fixture.redstoneChest);
                Container wood = (Container) level.getBlockEntity(fixture.woodChest);
                if (!fixture.combinedTotals.equals(combinedTotals(redstone, wood, player.getInventory())))
                    throw new AssertionError("Native category sort changed total items/components");
                if (countCategory(redstone, "redstone") != 36 || countCategory(redstone, "wood") != 0)
                    throw new AssertionError("Redstone category was not routed to its highest-affinity chest; "
                            + "redstoneChest=" + contents(redstone) + " woodChest=" + contents(wood)
                            + " workflow=" + ChestAutomation.lastMessage());
                if (countCategory(wood, "wood") != 14 || countCategory(wood, "redstone") != 0)
                    throw new AssertionError("Wood category was not routed to its highest-affinity chest; "
                            + "redstoneChest=" + contents(redstone) + " woodChest=" + contents(wood)
                            + " workflow=" + ChestAutomation.lastMessage());
                if (!sameInventory(fixture.playerBefore, player.getInventory())
                        || !level.getBlockState(fixture.redstoneChest.above()).isAir())
                    throw new AssertionError("Chest sorting altered the player inventory or scratch slot");
                var area = new AABB(fixture.redstoneChest).minmax(new AABB(fixture.woodChest)).inflate(5);
                if (!level.getEntitiesOfClass(ItemEntity.class, area).isEmpty())
                    throw new AssertionError("Chest workflow dropped an item entity");
            });

            verifyDoubleChestSelection(context, server, connection, fixture);
            verifyFullInventoryLoan(context, server, connection, fixture);
            verifyInterruptedRouteRecovery(context, server, connection);
            verifyInterruptedLoanRecovery(context, server, connection);
            verifyLoanAndCargoRecovery(context, server, connection, fixture);
            verifyNoScratchSpace(context, server, connection);
            verifyInterruptedDepositRecovery(context, server, connection, fixture);
            verifyDepositAndCancelButton(context, server, connection, fixture);
            verifyJournalWriteFailure(context, server, connection, fixture);
            verifySneakAndOpenFence(context, server, connection, fixture);
            context.runOnClient(mc -> {
                ChestAutomation.INSTANCE.clearSelection();
                mc.gui.setScreen(null);
                InventoryTools.INSTANCE.config = original;
                InventoryTools.INSTANCE.resetAutoSortObservation();
            });
        }
    }

    private static void verifyDoubleChestSelection(ClientGameTestContext context, TestDedicatedServerContext server,
                                                   TestDedicatedServerConnection connection, Fixture fixture) {
        var pair = new AtomicReference<BlockPos[]>();
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            var origin = player.blockPosition();
            var a = origin.offset(2, 0, -2); var b = origin.offset(3, 0, -2);
            var facing = Blocks.CHEST.defaultBlockState().setValue(net.minecraft.world.level.block.ChestBlock.FACING, Direction.NORTH);
            player.level().setBlock(a, facing.setValue(net.minecraft.world.level.block.ChestBlock.TYPE,
                    net.minecraft.world.level.block.state.properties.ChestType.LEFT), 3);
            player.level().setBlock(b, facing.setValue(net.minecraft.world.level.block.ChestBlock.TYPE,
                    net.minecraft.world.level.block.state.properties.ChestType.RIGHT), 3);
            var combined = (Container) player.level().getBlockEntity(a);
            combined.setItem(0, new ItemStack(Items.COPPER_INGOT, 7));
            combined.setChanged();
            pair.set(new BlockPos[]{a, b});
        });
        connection.waitForClientboundPackets();
        context.waitTicks(2);
        context.runOnClient(mc -> {
            ChestAutomation.INSTANCE.clearSelection();
            ChestAutomation.INSTANCE.selectBlock(pair.get()[0]);
            if (ChestAutomation.INSTANCE.selectedCount() != 1)
                throw new AssertionError("First half of a reachable double chest was not selected: " + ChestAutomation.lastMessage());
            ChestAutomation.INSTANCE.selectBlock(pair.get()[1]);
            if (ChestAutomation.INSTANCE.selectedCount() != 0)
                throw new AssertionError("Selecting the second half did not toggle the same logical chest; states="
                        + mc.level.getBlockState(pair.get()[0]) + "; " + mc.level.getBlockState(pair.get()[1])
                        + "; message=" + ChestAutomation.lastMessage());
            if (mc.level.getBlockState(pair.get()[0]).getValue(net.minecraft.world.level.block.ChestBlock.TYPE)
                    == net.minecraft.world.level.block.state.properties.ChestType.SINGLE
                    || mc.level.getBlockState(pair.get()[1]).getValue(net.minecraft.world.level.block.ChestBlock.TYPE)
                    == net.minecraft.world.level.block.state.properties.ChestType.SINGLE)
                throw new AssertionError("Test pair did not become a double chest");
            ChestAutomation.INSTANCE.selectBlock(pair.get()[0]);
            if (ChestAutomation.INSTANCE.selectedCount() != 1)
                throw new AssertionError("Second half could not select the logical double chest");
            ChestAutomation.INSTANCE.startSort();
        });
        context.waitFor(mc -> mc.player.containerMenu instanceof net.minecraft.world.inventory.ChestMenu menu
                && menu.slots.size() == 90, 100);
        context.waitFor(mc -> !ChestAutomation.INSTANCE.isBusy(), 500);
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            Container left = (Container) player.level().getBlockEntity(pair.get()[0]);
            Container right = (Container) player.level().getBlockEntity(pair.get()[1]);
            if (sum(left, Items.COPPER_INGOT) + sum(right, Items.COPPER_INGOT) != 7)
                throw new AssertionError("Native double chest scan changed its contents");
        });
        context.runOnClient(mc -> ChestAutomation.INSTANCE.clearSelection());
        verifyOtherChestTypes(context, server, connection);
    }

    private static void verifyOtherChestTypes(ClientGameTestContext context, TestDedicatedServerContext server,
                                              TestDedicatedServerConnection connection) {
        var positions = new AtomicReference<BlockPos[]>();
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            var origin = player.blockPosition();
            var barrelPos = origin.offset(2, 0, 3);
            var trappedPos = origin.offset(-2, 0, 3);
            player.level().setBlock(barrelPos, Blocks.BARREL.defaultBlockState(), 3);
            player.level().setBlock(trappedPos, Blocks.TRAPPED_CHEST.defaultBlockState(), 3);
            Container barrel = (Container) player.level().getBlockEntity(barrelPos);
            Container trapped = (Container) player.level().getBlockEntity(trappedPos);
            barrel.setItem(0, new ItemStack(Items.IRON_INGOT, 8));
            trapped.setItem(0, new ItemStack(Items.BIRCH_LOG, 5));
            barrel.setChanged(); trapped.setChanged();
            positions.set(new BlockPos[]{barrelPos, trappedPos});
        });
        connection.waitForClientboundPackets();
        context.runOnClient(mc -> {
            ChestAutomation.INSTANCE.clearSelection();
            ChestAutomation.INSTANCE.selectBlock(positions.get()[0]);
            ChestAutomation.INSTANCE.selectBlock(positions.get()[1]);
            if (ChestAutomation.INSTANCE.selectedCount() != 2)
                throw new AssertionError("Reachable barrel and trapped chest were not both selectable: " + ChestAutomation.lastMessage());
            ChestAutomation.INSTANCE.startSort();
        });
        context.waitFor(mc -> !ChestAutomation.INSTANCE.isBusy(), 500);
        connection.waitForServerboundPackets();
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            Container barrel = (Container) player.level().getBlockEntity(positions.get()[0]);
            Container trapped = (Container) player.level().getBlockEntity(positions.get()[1]);
            if (!barrel.getItem(0).is(Items.IRON_INGOT) || barrel.getItem(0).getCount() != 8
                    || !trapped.getItem(0).is(Items.BIRCH_LOG) || trapped.getItem(0).getCount() != 5)
                throw new AssertionError("Barrel/trapped chest native open scan changed contents");
        });
        context.runOnClient(mc -> ChestAutomation.INSTANCE.clearSelection());
    }

    private static void verifyFullInventoryLoan(ClientGameTestContext context, TestDedicatedServerContext server,
                                                TestDedicatedServerConnection connection, Fixture fixture) {
        var beforeRef = new AtomicReference<List<ItemStack>>();
        var chestBeforeRef = new AtomicReference<Map<String, Integer>>();
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            for (int i = 9; i < 36; i++) player.getInventory().setItem(i,
                    new ItemStack(i == 9 ? Items.COBBLESTONE : Items.OAK_LOG, i == 9 ? 1 : 3));
            beforeRef.set(copyInventory(player.getInventory()));
            chestBeforeRef.set(totals((Container) player.level().getBlockEntity(fixture.redstoneChest)));
            player.inventoryMenu.broadcastChanges();
        });
        connection.waitForClientboundPackets();
        context.runOnClient(mc -> {
            ChestAutomation.INSTANCE.selectBlock(fixture.redstoneChest);
            ChestAutomation.INSTANCE.startSort();
        });
        context.waitFor(mc -> !ChestAutomation.INSTANCE.isBusy(), 700);
        connection.waitForServerboundPackets();
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            Container chest = (Container) player.level().getBlockEntity(fixture.redstoneChest);
            if (!sameInventory(beforeRef.get(), player.getInventory()))
                throw new AssertionError("Full-inventory scratch loan was not restored to exact player slots");
            if (!chestBeforeRef.get().equals(totals(chest)))
                throw new AssertionError("Temporary full-inventory loan changed chest contents");
            if (!player.getInventory().getItem(0).is(Items.OAK_PLANKS)
                    || player.getInventory().getItem(0).getCount() != 6)
                throw new AssertionError("Native chest opening used or placed the occupied main-hand block");
        });
        context.runOnClient(mc -> ChestAutomation.INSTANCE.clearSelection());
    }

    private static void verifyNoScratchSpace(ClientGameTestContext context, TestDedicatedServerContext server,
                                             TestDedicatedServerConnection connection) {
        var posRef = new AtomicReference<BlockPos>();
        var playerBeforeRef = new AtomicReference<List<ItemStack>>();
        var chestBeforeRef = new AtomicReference<Map<String, Integer>>();
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            var pos = player.blockPosition().offset(-2, 0, -3);
            player.level().setBlock(pos, Blocks.CHEST.defaultBlockState(), 3);
            Container chest = (Container) player.level().getBlockEntity(pos);
            for (int i = 0; i < chest.getContainerSize(); i++) chest.setItem(i, new ItemStack(Items.EMERALD, 64));
            chest.setChanged();
            for (int i = 9; i < 36; i++) player.getInventory().setItem(i, new ItemStack(Items.COBBLESTONE, 64));
            playerBeforeRef.set(copyInventory(player.getInventory()));
            chestBeforeRef.set(totals(chest));
            player.inventoryMenu.broadcastChanges();
            posRef.set(pos);
        });
        connection.waitForClientboundPackets();
        context.runOnClient(mc -> {
            ChestAutomation.INSTANCE.selectBlock(posRef.get());
            ChestAutomation.INSTANCE.startSort();
        });
        context.waitFor(mc -> !ChestAutomation.INSTANCE.isBusy(), 100);
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            Container chest = (Container) player.level().getBlockEntity(posRef.get());
            if (!sameInventory(playerBeforeRef.get(), player.getInventory())
                    || !chestBeforeRef.get().equals(totals(chest)))
                throw new AssertionError("Full chest with a full player inventory changed despite no safe loan slot");
        });
        context.runOnClient(mc -> ChestAutomation.INSTANCE.clearSelection());
    }

    private static void verifyInterruptedLoanRecovery(ClientGameTestContext context, TestDedicatedServerContext server,
                                                      TestDedicatedServerConnection connection) {
        var posRef = new AtomicReference<BlockPos>();
        var inventoryBefore = new AtomicReference<List<ItemStack>>();
        var spareRef = new AtomicReference<Integer>();
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            var pos = player.blockPosition().offset(-3, 0, 0);
            player.level().setBlock(pos, Blocks.CHEST.defaultBlockState(), 3);
            Container chest = (Container) player.level().getBlockEntity(pos);
            chest.setItem(0, new ItemStack(Items.REDSTONE, 32));
            chest.setItem(1, new ItemStack(Items.OAK_LOG, 4));
            chest.setChanged();
            for (int i = 9; i < 36; i++) player.getInventory().setItem(i,
                    new ItemStack(i == 9 ? Items.COBBLESTONE : Items.OAK_LOG, i == 9 ? 1 : 3));
            inventoryBefore.set(copyInventory(player.getInventory()));
            player.inventoryMenu.broadcastChanges();
            posRef.set(pos);
        });
        connection.waitForClientboundPackets();
        context.runOnClient(mc -> {
            ChestAutomation.INSTANCE.clearSelection();
            ChestAutomation.INSTANCE.selectBlock(posRef.get());
            ChestAutomation.INSTANCE.startSort();
        });
        context.waitFor(mc -> mc.player.getInventory().getItem(9).isEmpty()
                && ChestAutomation.INSTANCE.isWaitingForCheckpoint(), 300);
        context.runOnClient(mc -> {
            ChestAutomation.INSTANCE.onWorldContextChanged(mc); // Simulate a disconnect immediately after a confirmed stash click.
            mc.gui.setScreen(null);
            if (!ChestRecoveryJournal.exists(mc)) throw new AssertionError("Interrupted loan did not persist a world-scoped recovery journal");
        });
        connection.waitForServerboundPackets();

        server.runOnServer(s -> connection.getServerPlayer().getInventory().setItem(9, new ItemStack(Items.EMERALD, 1)));
        context.runOnClient(mc -> ChestAutomation.INSTANCE.recover());
        context.waitFor(mc -> !ChestAutomation.INSTANCE.isBusy(), 300);
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            Container chest = (Container) player.level().getBlockEntity(posRef.get());
            if (!player.getInventory().getItem(9).is(Items.EMERALD)
                    || findStackSlot(chest, Items.COBBLESTONE) < 0)
                throw new AssertionError("Recovery moved a personal replacement stack or lost the journaled loan");
        });
        context.runOnClient(mc -> {
            if (!ChestRecoveryJournal.exists(mc)) throw new AssertionError("Changed scratch slot discarded the loan journal");
        });
        server.runOnServer(s -> connection.getServerPlayer().getInventory().setItem(9, ItemStack.EMPTY));

        var cellRef = new AtomicReference<Integer>();
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            Container chest = (Container) player.level().getBlockEntity(posRef.get());
            int cell = findStackSlot(chest, Items.COBBLESTONE);
            if (cell < 0 || !player.getInventory().getItem(9).isEmpty())
                throw new AssertionError("Interrupted loan was not present in temporary chest storage");
            int spare = chest.getContainerSize() - 1;
            if (!chest.getItem(spare).isEmpty()) throw new AssertionError("Expected a free cell to test recovery mismatch safely");
            chest.setItem(spare, chest.getItem(cell).copy());
            chest.setItem(cell, new ItemStack(Items.EMERALD, 1));
            chest.setChanged();
            cellRef.set(cell);
            spareRef.set(spare);
        });
        context.runOnClient(mc -> ChestAutomation.INSTANCE.recover());
        context.waitFor(mc -> !ChestAutomation.INSTANCE.isBusy(), 300);
        connection.waitForServerboundPackets();
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            Container chest = (Container) player.level().getBlockEntity(posRef.get());
            if (!player.getInventory().getItem(9).isEmpty() || !chest.getItem(cellRef.get()).is(Items.EMERALD)
                    || findStackSlot(chest, Items.COBBLESTONE) == cellRef.get())
                throw new AssertionError("Recovery moved items from a chest cell that did not match its journal");
        });
        context.runOnClient(mc -> {
            if (!ChestRecoveryJournal.exists(mc)) throw new AssertionError("Mismatch recovery discarded its journal");
        });

        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            Container chest = (Container) player.level().getBlockEntity(posRef.get());
            int actual = findStackSlot(chest, Items.COBBLESTONE);
            int cell = cellRef.get();
            if (actual < 0) throw new AssertionError("Loan item disappeared during mismatch reconciliation setup");
            ItemStack wrong = chest.getItem(cell).copy();
            chest.setItem(cell, chest.getItem(actual).copy());
            chest.setItem(actual, wrong);
            chest.setChanged();
        });
        context.runOnClient(mc -> ChestAutomation.INSTANCE.recover());
        context.waitFor(mc -> !ChestAutomation.INSTANCE.isBusy(), 400);
        connection.waitForServerboundPackets();
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            Container chest = (Container) player.level().getBlockEntity(posRef.get());
            if (!ItemStack.matches(inventoryBefore.get().get(9), player.getInventory().getItem(9)))
                throw new AssertionError("Explicit recovery did not restore the borrowed stack to its original player slot");
            if (!chest.getItem(cellRef.get()).isEmpty() || !chest.getItem(spareRef.get()).is(Items.EMERALD)
                    || sum(chest, Items.COBBLESTONE) != 0)
                throw new AssertionError("Explicit recovery changed the unrelated chest stack or left the loan behind");
            if (!sameInventory(inventoryBefore.get(), player.getInventory()))
                throw new AssertionError("Recovery changed unrelated player inventory slots");
        });
        context.runOnClient(mc -> {
            if (ChestRecoveryJournal.exists(mc)) throw new AssertionError("Resolved recovery journal was not cleared");
            ChestAutomation.INSTANCE.clearSelection();
        });
    }

    private static void verifyLoanAndCargoRecovery(ClientGameTestContext context, TestDedicatedServerContext server,
                                                   TestDedicatedServerConnection connection, Fixture fixture) {
        var totalsBefore = new AtomicReference<Map<String, Integer>>();
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            var chest = (Container) player.level().getBlockEntity(fixture.redstoneChest);
            for (int i = 0; i < chest.getContainerSize(); i++) chest.setItem(i, ItemStack.EMPTY);
            chest.setItem(0, new ItemStack(Items.COBBLESTONE, 1));
            chest.setChanged();
            for (int i = 9; i < 36; i++) player.getInventory().setItem(i, ItemStack.EMPTY);
            player.getInventory().setItem(10, new ItemStack(Items.BIRCH_LOG, 1));
            totalsBefore.set(combinedTotals(chest, (Container) player.getInventory()));
            player.inventoryMenu.broadcastChanges();
        });
        connection.waitForClientboundPackets();
        context.runOnClient(mc -> {
            String fingerprint = ChestRecoveryJournal.fingerprint(mc);
            var entry = new ChestRecoveryJournal.Entry(fingerprint, mc.level.dimension().identifier().toString(),
                    10, fixture.redstoneChest, 26, fixture.redstoneChest, 0, 9, 1,
                    new ItemStack(Items.COBBLESTONE, 1), ItemStack.EMPTY,
                    null, null, -1, -1, ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY,
                    new ItemStack(Items.BIRCH_LOG, 1), true);
            if (!ChestRecoveryJournal.save(mc, entry)) throw new AssertionError("Could not seed checkpointed loan/cargo recovery state");
            ChestAutomation.INSTANCE.recover();
        });
        context.waitFor(mc -> !ChestAutomation.INSTANCE.isBusy(), 500);
        connection.waitForServerboundPackets();
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            var chest = (Container) player.level().getBlockEntity(fixture.redstoneChest);
            if (!chest.getItem(26).is(Items.BIRCH_LOG) || chest.getItem(26).getCount() != 1
                    || !chest.getItem(0).isEmpty()
                    || !player.getInventory().getItem(9).is(Items.COBBLESTONE)
                    || !player.getInventory().getItem(10).isEmpty()
                    || !totalsBefore.get().equals(combinedTotals(chest, (Container) player.getInventory())))
                throw new AssertionError("Recovery did not return scratch cargo before restoring a combined temporary loan");
        });
        context.runOnClient(mc -> {
            if (ChestRecoveryJournal.exists(mc)) throw new AssertionError("Combined loan/cargo recovery journal was not cleared");
            ChestAutomation.INSTANCE.clearSelection();
        });
    }

    private static void verifyInterruptedRouteRecovery(ClientGameTestContext context, TestDedicatedServerContext server,
                                                       TestDedicatedServerConnection connection) {
        var posRef = new AtomicReference<BlockPos>();
        var inventoryBefore = new AtomicReference<List<ItemStack>>();
        var recoveryMessage = new AtomicReference<String>();
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            var pos = player.blockPosition().offset(-3, 0, 2);
            player.level().setBlock(pos, Blocks.CHEST.defaultBlockState(), 3);
            Container chest = (Container) player.level().getBlockEntity(pos);
            chest.setItem(26, new ItemStack(Items.BIRCH_LOG, 1));
            chest.setChanged();
            player.getInventory().setItem(9, ItemStack.EMPTY);
            inventoryBefore.set(copyInventory(player.getInventory()));
            player.inventoryMenu.broadcastChanges();
            posRef.set(pos);
        });
        connection.waitForClientboundPackets();
        context.runOnClient(mc -> {
            ChestAutomation.INSTANCE.clearSelection();
            ChestAutomation.INSTANCE.selectBlock(posRef.get());
            ChestAutomation.INSTANCE.startSort();
        });
        context.waitFor(mc -> mc.player.getInventory().getItem(9).is(Items.BIRCH_LOG)
                && ChestAutomation.INSTANCE.isWaitingForCheckpoint(), 350);
        context.runOnClient(mc -> {
            ChestAutomation.INSTANCE.onWorldContextChanged(mc);
            mc.gui.setScreen(null);
            var journal = ChestRecoveryJournal.load(mc);
            if (journal == null || !"ROUTE".equals(journal.intentKind()) || !journal.expectedCargoKnown()
                    || !journal.expectedCargo().is(Items.BIRCH_LOG) || journal.expectedCargo().getCount() != 1
                    || !journal.intentCargoAfter().is(Items.BIRCH_LOG)
                    || journal.intentCargoAfter().getCount() != 1)
                throw new AssertionError("First route pickup did not persist exact cargo identity/count and pre/post intent before checkpoint");
        });
        connection.waitForServerboundPackets();
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            Container chest = (Container) player.level().getBlockEntity(posRef.get());
            if (!chest.getItem(26).isEmpty() || !player.getInventory().getItem(9).is(Items.BIRCH_LOG))
                throw new AssertionError("Test did not interrupt after the first route pickup");
            player.getInventory().setItem(8, player.getInventory().getItem(9).copy());
            player.getInventory().setItem(9, new ItemStack(Items.EMERALD, 1));
            player.inventoryMenu.broadcastChanges();
        });
        connection.waitForClientboundPackets();
        context.runOnClient(mc -> ChestAutomation.INSTANCE.recover());
        context.waitFor(mc -> !ChestAutomation.INSTANCE.isBusy(), 300);
        connection.waitForServerboundPackets();
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            Container chest = (Container) player.level().getBlockEntity(posRef.get());
            if (!player.getInventory().getItem(8).is(Items.BIRCH_LOG)
                    || !player.getInventory().getItem(9).is(Items.EMERALD) || !chest.getItem(26).isEmpty())
                throw new AssertionError("Recovery moved a replacement scratch stack or altered the interrupted source");
        });
        context.runOnClient(mc -> {
            if (!ChestRecoveryJournal.exists(mc)) throw new AssertionError("Scratch mismatch did not retain its recovery journal");
        });

        context.runOnClient(mc -> {
            if (mc.player.containerMenu != mc.player.inventoryMenu) {
                mc.player.closeContainer();
                mc.gui.setScreen(null);
            }
        });
        connection.waitForServerboundPackets();
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            player.getInventory().setItem(7, player.getInventory().getItem(9).copy());
            player.getInventory().setItem(9, ItemStack.EMPTY);
            player.inventoryMenu.broadcastChanges();
        });
        connection.waitForClientboundPackets();
        context.runOnClient(mc -> ChestAutomation.INSTANCE.recover());
        context.waitFor(mc -> !ChestAutomation.INSTANCE.isBusy(), 300);
        connection.waitForServerboundPackets();
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            Container chest = (Container) player.level().getBlockEntity(posRef.get());
            if (!player.getInventory().getItem(9).isEmpty() || !player.getInventory().getItem(8).is(Items.BIRCH_LOG)
                    || !player.getInventory().getItem(7).is(Items.EMERALD) || !chest.getItem(26).isEmpty())
                throw new AssertionError("Recovery moved items after the journaled scratch slot became unexpectedly empty");
        });
        context.runOnClient(mc -> {
            if (!ChestRecoveryJournal.exists(mc)) throw new AssertionError("Unexpectedly empty scratch cleared the journal");
        });

        context.runOnClient(mc -> {
            if (mc.player.containerMenu != mc.player.inventoryMenu) {
                mc.player.closeContainer();
                mc.gui.setScreen(null);
            }
        });
        connection.waitForServerboundPackets();
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            player.getInventory().setItem(9, player.getInventory().getItem(8).copy());
            player.getInventory().setItem(8, ItemStack.EMPTY);
            player.getInventory().setItem(7, ItemStack.EMPTY);
            player.inventoryMenu.broadcastChanges();
        });
        connection.waitForClientboundPackets();
        context.runOnClient(mc -> ChestAutomation.INSTANCE.recover());
        context.waitFor(mc -> !ChestAutomation.INSTANCE.isBusy(), 400);
        context.runOnClient(mc -> recoveryMessage.set(ChestAutomation.lastMessage()));
        connection.waitForServerboundPackets();
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            Container chest = (Container) player.level().getBlockEntity(posRef.get());
            if (!chest.getItem(26).is(Items.BIRCH_LOG) || chest.getItem(26).getCount() != 1
                    || !sameInventory(inventoryBefore.get(), player.getInventory()))
                throw new AssertionError("Explicit recovery did not return the exact route item to its original vacancy: "
                        + "chest=" + contents(chest) + ", slots8/9=" + player.getInventory().getItem(8) + "/"
                        + player.getInventory().getItem(9) + ", cursor=" + player.containerMenu.getCarried()
                        + ", inventoryMatches=" + sameInventory(inventoryBefore.get(), player.getInventory())
                        + ", workflowMessage=" + recoveryMessage.get());
        });
        context.runOnClient(mc -> {
            if (ChestRecoveryJournal.exists(mc)) throw new AssertionError("Resolved route recovery journal was not cleared");
            ChestAutomation.INSTANCE.clearSelection();
        });
    }

    private static void verifyDepositAndCancelButton(ClientGameTestContext context, TestDedicatedServerContext server,
                                                     TestDedicatedServerConnection connection, Fixture fixture) {
        var totalsBefore = new AtomicReference<Map<String, Integer>>();
        var inventoryBefore = new AtomicReference<List<ItemStack>>();
        var emptyChestPos = new AtomicReference<BlockPos>();
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            var redstone = (Container) player.level().getBlockEntity(fixture.redstoneChest);
            var wood = (Container) player.level().getBlockEntity(fixture.woodChest);
            var emptyPos = player.blockPosition().offset(0, 0, -3);
            player.level().setBlock(emptyPos, Blocks.CHEST.defaultBlockState(), 3);
            var empty = (Container) player.level().getBlockEntity(emptyPos);
            for (int i = 0; i < redstone.getContainerSize(); i++) redstone.setItem(i, ItemStack.EMPTY);
            for (int i = 0; i < wood.getContainerSize(); i++) wood.setItem(i, ItemStack.EMPTY);
            for (int i = 0; i < empty.getContainerSize(); i++) empty.setItem(i, ItemStack.EMPTY);
            redstone.setItem(0, new ItemStack(Items.REDSTONE, 36));
            wood.setItem(0, new ItemStack(Items.OAK_PLANKS, 14));
            redstone.setItem(5, new ItemStack(Items.OAK_LOG, 30));
            redstone.setChanged();
            player.getInventory().setItem(9, new ItemStack(Items.OAK_PLANKS, 10));
            player.getInventory().setItem(10, new ItemStack(Items.REDSTONE, 5));
            player.getInventory().setItem(11, new ItemStack(Items.BIRCH_LOG, 5));
            player.getInventory().setItem(12, new ItemStack(Items.BUCKET, 1));
            player.getInventory().setItem(0, new ItemStack(Items.TORCH, 8));
            totalsBefore.set(combinedTotals(redstone, wood, empty, player.getInventory()));
            inventoryBefore.set(copyInventory(player.getInventory()));
            player.inventoryMenu.broadcastChanges();
            emptyChestPos.set(emptyPos);
        });
        connection.waitForClientboundPackets();
        context.runOnClient(mc -> {
            ChestAutomation.INSTANCE.clearSelection();
            ChestAutomation.INSTANCE.selectBlock(fixture.redstoneChest);
            ChestAutomation.INSTANCE.selectBlock(fixture.woodChest);
            ChestAutomation.INSTANCE.selectBlock(emptyChestPos.get());
            ChestAutomation.INSTANCE.beginDepositMarking();
            if (!(mc.gui.screen() instanceof InventoryScreen screen)) throw new AssertionError("Deposit did not open player inventory");
            clickPlayerSlot(screen, 9);
            clickPlayerSlot(screen, 11);
            clickPlayerSlot(screen, 12);
            if (!ChestAutomation.INSTANCE.isDepositMarked(screen.getMenu().slots.stream()
                    .filter(slot -> slot.container == mc.player.getInventory() && slot.getContainerSlot() == 9)
                    .findFirst().orElseThrow())) throw new AssertionError("Marked stack was not highlighted in inventory");
        });
        context.waitTicks(2);
        context.takeScreenshot("deposit-marking-ui");
        context.getInput().pressKey(InputConstants.KEY_E);
        context.getInput().releaseKey(InputConstants.KEY_E);
        context.waitFor(mc -> !ChestAutomation.INSTANCE.isBusy(), 900);
        connection.waitForServerboundPackets();
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            var redstone = (Container) player.level().getBlockEntity(fixture.redstoneChest);
            var wood = (Container) player.level().getBlockEntity(fixture.woodChest);
            var empty = (Container) player.level().getBlockEntity(emptyChestPos.get());
            if (!player.getInventory().getItem(9).isEmpty()) throw new AssertionError("Marked stack was not deposited");
            if (!player.getInventory().getItem(10).is(Items.REDSTONE) || player.getInventory().getItem(10).getCount() != 5)
                throw new AssertionError("Unmarked stack was deposited");
            if (!player.getInventory().getItem(11).isEmpty()) throw new AssertionError("Second marked stack was not deposited");
            if (!player.getInventory().getItem(12).isEmpty() || sum(empty, Items.BUCKET) != 1)
                throw new AssertionError("Deposit did not use an empty selected chest as the final fallback");
            if (!player.getInventory().getItem(0).is(Items.TORCH) || player.getInventory().getItem(0).getCount() != 8)
                throw new AssertionError("Hotbar was changed by deposit");
            if (sum(wood, Items.OAK_PLANKS) != 24 || sum(wood, Items.BIRCH_LOG) != 0
                    || sum(redstone, Items.BIRCH_LOG) != 5 || sum(redstone, Items.OAK_LOG) != 30)
                throw new AssertionError("Deposit did not prefer exact-match chest then strongest category affinity");
            if (!totalsBefore.get().equals(combinedTotals(redstone, wood, empty, player.getInventory())))
                throw new AssertionError("Deposit changed total item/component counts");
            for (int i = 0; i < 36; i++) if (i != 9 && i != 11 && i != 12
                    && !ItemStack.matches(inventoryBefore.get().get(i), player.getInventory().getItem(i)))
                throw new AssertionError("Deposit changed unmarked player inventory slot " + i);
        });

        context.runOnClient(mc -> {
            ChestAutomation.INSTANCE.beginDepositMarking();
            if (!(mc.gui.screen() instanceof InventoryScreen screen)) throw new AssertionError("Second marking session did not open");
            clickPlayerSlot(screen, 10);
            Button cancel = screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                    .filter(button -> button.getMessage().getString().equals("Cancel")).findFirst()
                    .orElseThrow(() -> new AssertionError("Deposit screen did not provide a visible Cancel button"));
            var event = new MouseButtonEvent(cancel.getX() + cancel.getWidth() / 2d, cancel.getY() + cancel.getHeight() / 2d,
                    new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));
            dispatchMouseClick(screen, event);
            if (ChestAutomation.INSTANCE.isBusy()) throw new AssertionError("Cancel button left marking active");
        });
        context.waitTicks(2);
        connection.waitForServerboundPackets();
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            if (!player.getInventory().getItem(10).is(Items.REDSTONE) || player.getInventory().getItem(10).getCount() != 5)
                throw new AssertionError("Cancel button moved a marked item");
        });
    }

    private static void verifyInterruptedDepositRecovery(ClientGameTestContext context, TestDedicatedServerContext server,
                                                         TestDedicatedServerConnection connection, Fixture fixture) {
        var totalsBefore = new AtomicReference<Map<String, Integer>>();
        var inventoryBefore = new AtomicReference<List<ItemStack>>();
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            var chest = (Container) player.level().getBlockEntity(fixture.woodChest);
            for (int i = 0; i < chest.getContainerSize(); i++) chest.setItem(i, ItemStack.EMPTY);
            chest.setItem(0, new ItemStack(Items.OAK_PLANKS, 10));
            player.getInventory().setItem(9, new ItemStack(Items.OAK_PLANKS, 5));
            totalsBefore.set(combinedTotals(chest, (Container) player.getInventory()));
            inventoryBefore.set(copyInventory(player.getInventory()));
            chest.setChanged();
            player.inventoryMenu.broadcastChanges();
        });
        connection.waitForClientboundPackets();

        context.runOnClient(mc -> {
            String fingerprint = ChestRecoveryJournal.fingerprint(mc);
            var entry = new ChestRecoveryJournal.Entry(fingerprint, mc.level.dimension().identifier().toString(),
                    -1, null, -1, null, -1, -1, 0, ItemStack.EMPTY, ItemStack.EMPTY,
                    "DEPOSIT", fixture.woodChest, 0, 9,
                    new ItemStack(Items.OAK_PLANKS, 10), new ItemStack(Items.OAK_PLANKS, 15),
                    new ItemStack(Items.OAK_PLANKS, 5), ItemStack.EMPTY,
                    new ItemStack(Items.OAK_PLANKS, 5), true);
            if (!ChestRecoveryJournal.save(mc, entry)) throw new AssertionError("Could not seed pre-click deposit intent");
            ChestAutomation.INSTANCE.recover();
        });
        context.waitFor(mc -> !ChestAutomation.INSTANCE.isBusy(), 350);
        connection.waitForServerboundPackets();
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            var chest = (Container) player.level().getBlockEntity(fixture.woodChest);
            if (chest.getItem(0).getCount() != 10 || player.getInventory().getItem(9).getCount() != 5
                    || !totalsBefore.get().equals(combinedTotals(chest, (Container) player.getInventory())))
                throw new AssertionError("Before-state deposit reconciliation changed chest or player items");
        });
        context.runOnClient(mc -> {
            if (ChestRecoveryJournal.exists(mc)) throw new AssertionError("Reconciled pre-click deposit journal was not cleared");
            ChestAutomation.INSTANCE.clearSelection();
            ChestAutomation.INSTANCE.selectBlock(fixture.woodChest);
        });

        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            player.getInventory().setItem(10, new ItemStack(Items.OAK_PLANKS, 5));
            var chest = (Container) player.level().getBlockEntity(fixture.woodChest);
            totalsBefore.set(combinedTotals(chest, (Container) player.getInventory()));
            inventoryBefore.set(copyInventory(player.getInventory()));
            player.inventoryMenu.broadcastChanges();
        });
        connection.waitForClientboundPackets();
        context.runOnClient(mc -> {
            ChestAutomation.INSTANCE.beginDepositMarking();
            if (!(mc.gui.screen() instanceof InventoryScreen screen)) throw new AssertionError("Deposit marking screen did not open");
            clickPlayerSlot(screen, 10);
        });
        context.getInput().pressKey(InputConstants.KEY_E);
        context.getInput().releaseKey(InputConstants.KEY_E);
        context.waitFor(mc -> ChestAutomation.INSTANCE.isWaitingForCheckpoint()
                && mc.player.getInventory().getItem(10).isEmpty(), 350);
        connection.waitForServerboundPackets();
        context.runOnClient(mc -> {
            var entry = ChestRecoveryJournal.load(mc);
            if (entry == null || !"DEPOSIT".equals(entry.intentKind()) || entry.scratchSlot() != -1
                    || !entry.intentCargoBefore().is(Items.OAK_PLANKS)
                    || entry.intentCargoBefore().getCount() != 5)
                throw new AssertionError("Interrupted deposit did not persist its source intent without a scratch slot");
            ChestAutomation.INSTANCE.onWorldContextChanged(mc);
        });
        connection.waitForServerboundPackets();
        context.runOnClient(mc -> ChestAutomation.INSTANCE.recover());
        context.waitFor(mc -> !ChestAutomation.INSTANCE.isBusy(), 350);
        connection.waitForServerboundPackets();
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            var chest = (Container) player.level().getBlockEntity(fixture.woodChest);
            if (sum(chest, Items.OAK_PLANKS) != 15 || !player.getInventory().getItem(10).isEmpty()
                    || !totalsBefore.get().equals(combinedTotals(chest, (Container) player.getInventory())))
                throw new AssertionError("After-state deposit reconciliation did not preserve exact chest/player totals");
            for (int i = 0; i < 36; i++) if (i != 10
                    && !ItemStack.matches(inventoryBefore.get().get(i), player.getInventory().getItem(i)))
                throw new AssertionError("Interrupted deposit changed unmarked inventory slot " + i);
        });
        context.runOnClient(mc -> {
            if (ChestRecoveryJournal.exists(mc)) throw new AssertionError("Reconciled after-click deposit journal was not cleared");
            ChestAutomation.INSTANCE.clearSelection();
        });
    }

    private static void verifyJournalWriteFailure(ClientGameTestContext context, TestDedicatedServerContext server,
                                                  TestDedicatedServerConnection connection, Fixture fixture) {
        var inventoryBefore = new AtomicReference<List<ItemStack>>();
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            var chest = (Container) player.level().getBlockEntity(fixture.redstoneChest);
            for (int i = 0; i < chest.getContainerSize(); i++) chest.setItem(i, ItemStack.EMPTY);
            chest.setItem(26, new ItemStack(Items.GOLD_INGOT, 4));
            chest.setChanged();
            inventoryBefore.set(copyInventory(player.getInventory()));
            player.inventoryMenu.broadcastChanges();
        });
        connection.waitForClientboundPackets();
        context.runOnClient(mc -> {
            try {
                Path journal = ChestRecoveryJournal.journalPath(mc);
                if (journal == null) throw new AssertionError("Test world did not produce a journal path");
                Files.deleteIfExists(journal);
                Files.createDirectories(journal); // A directory at the file path forces the atomic save to fail.
            } catch (Exception e) { throw new AssertionError("Could not prepare journal-write failure fixture", e); }
            ChestAutomation.INSTANCE.clearSelection();
            ChestAutomation.INSTANCE.selectBlock(fixture.redstoneChest);
            ChestAutomation.INSTANCE.startSort();
        });
        context.waitFor(mc -> !ChestAutomation.INSTANCE.isBusy(), 500);
        connection.waitForServerboundPackets();
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            var chest = (Container) player.level().getBlockEntity(fixture.redstoneChest);
            if (!chest.getItem(26).is(Items.GOLD_INGOT) || chest.getItem(26).getCount() != 4
                    || !sameInventory(inventoryBefore.get(), player.getInventory()))
                throw new AssertionError("A failed intent-journal write did not stop before the first native click");
        });
        context.runOnClient(mc -> {
            try {
                Path journal = ChestRecoveryJournal.journalPath(mc);
                if (Files.exists(journal.resolveSibling(journal.getFileName() + ".tmp")))
                    throw new AssertionError("Failed journal save left a stale temporary file");
                Files.deleteIfExists(journal.resolveSibling(journal.getFileName() + ".tmp"));
                Files.deleteIfExists(journal);
            } catch (Exception e) { throw new AssertionError("Could not remove journal-write failure fixture", e); }
            ChestAutomation.INSTANCE.clearSelection();
        });
    }

    private static void verifySneakAndOpenFence(ClientGameTestContext context, TestDedicatedServerContext server,
                                                TestDedicatedServerConnection connection, Fixture fixture) {
        var remotePos = new AtomicReference<BlockPos>();
        var playerInventoryBefore = new AtomicReference<List<ItemStack>>();
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            var level = player.level();
            var remote = player.blockPosition().offset(6, 0, 0);
            level.setBlock(remote, Blocks.CHEST.defaultBlockState(), 3);
            player.getInventory().setItem(0, new ItemStack(Items.OAK_PLANKS, 3));
            player.getInventory().setSelectedSlot(0);
            playerInventoryBefore.set(copyInventory(player.getInventory()));
            player.inventoryMenu.broadcastChanges();
            remotePos.set(remote);
        });
        connection.waitForClientboundPackets();
        context.runOnClient(mc -> {
            ChestAutomation.INSTANCE.clearSelection();
            ChestAutomation.INSTANCE.selectBlock(remotePos.get());
            if (ChestAutomation.INSTANCE.selectedCount() != 0)
                throw new AssertionError("Selection accepted a chest outside vanilla reach");
            ChestAutomation.INSTANCE.selectBlock(fixture.redstoneChest);
            if (ChestAutomation.INSTANCE.selectedCount() != 1)
                throw new AssertionError("Reachable chest fixture could not be selected for sneak test");
        });
        context.getInput().holdKey(InputConstants.KEY_LSHIFT);
        context.waitTicks(2);
        context.runOnClient(mc -> {
            if (!mc.player.isSecondaryUseActive()) throw new AssertionError("Game test did not activate sneak/secondary-use");
            ChestAutomation.INSTANCE.startSort();
        });
        context.waitFor(mc -> !ChestAutomation.INSTANCE.isBusy(), 30);
        context.getInput().releaseKey(InputConstants.KEY_LSHIFT);
        context.waitTicks(2);
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            if (!player.getMainHandItem().is(Items.OAK_PLANKS) || player.getMainHandItem().getCount() != 3
                    || !player.level().getBlockState(fixture.redstoneChest.above()).isAir())
                throw new AssertionError("Sneaking chest open consumed or placed the held block item");
        });

        context.runOnClient(mc -> {
            if (mc.player.isSecondaryUseActive()) throw new AssertionError("Sneak key release was not processed before open-fence test");
            ChestAutomation.INSTANCE.clearSelection();
            ChestAutomation.INSTANCE.selectBlock(fixture.redstoneChest);
            var ref = ChestAutomation.chestRef(mc, fixture.redstoneChest);
            var abandoned = ChestWorkflow.sort(List.of(ref), mc);
            abandoned.tick(mc, 1); // Sends a native chest open and leaves it unresolved in WAIT_OPEN.
            if (!abandoned.isWaitingForOpen()) throw new AssertionError("Test did not create a pending chest-open request: "
                    + ChestAutomation.lastMessage());
            abandoned.onWorldContextChanged(mc); // Same connection, but the workflow is abandoned.
            if (!ChestAutomation.INSTANCE.hasUnresolvedOpenFence(mc))
                throw new AssertionError("Abandoning a pending open did not fence this connection");
            ChestAutomation.INSTANCE.startSort();
            ChestAutomation.INSTANCE.recover();
            ChestAutomation.INSTANCE.beginDepositMarking();
            if (!ChestAutomation.INSTANCE.hasUnresolvedOpenFence(mc) || ChestAutomation.INSTANCE.isBusy())
                throw new AssertionError("Timed-out open fence allowed a same-connection retry");
        });
        connection.waitForClientboundPackets();
        context.runOnClient(mc -> {
            ChestAutomation.INSTANCE.onFullInventoryContent(null); // A late packet can't identify or clear the old request.
            if (!ChestAutomation.INSTANCE.hasUnresolvedOpenFence(mc))
                throw new AssertionError("Late menu content cleared the same-connection open fence");
            if (mc.player.containerMenu != mc.player.inventoryMenu) {
                mc.player.closeContainer();
                mc.gui.setScreen(null);
            }
        });
        connection.waitForServerboundPackets();
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            if (!sameInventory(playerInventoryBefore.get(), player.getInventory()))
                throw new AssertionError("Reach/sneak/fence checks altered the player inventory");
        });
        context.runOnClient(mc -> ChestAutomation.INSTANCE.clearSelection());
    }

    private static void clickPlayerSlot(InventoryScreen screen, int playerSlot) {
        var accessor = (AbstractContainerScreenAccessor) screen;
        var slot = screen.getMenu().slots.stream().filter(candidate -> candidate.getContainerSlot() == playerSlot)
                .filter(candidate -> candidate.container instanceof net.minecraft.world.entity.player.Inventory).findFirst().orElseThrow();
        var event = new MouseButtonEvent(accessor.inventorytools$leftPos() + slot.x + 8d,
                accessor.inventorytools$topPos() + slot.y + 8d, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));
        dispatchMouseClick(screen, event);
    }

    private static void dispatchMouseClick(net.minecraft.client.gui.screens.Screen screen, MouseButtonEvent event) {
        var mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.gui.screen() != screen) throw new AssertionError("Mouse click target is not the active screen");
        var window = mc.getWindow();
        double x = event.x() * window.getScreenWidth() / window.getGuiScaledWidth();
        double y = event.y() * window.getScreenHeight() / window.getGuiScaledHeight();
        // Container slot hit-testing reads MouseHandler's pointer separately from the event coordinates.
        mc.mouseHandler.onMove(window.handle(), x, y, 0, 0);
        mc.mouseHandler.onButton(window.handle(), event.buttonInfo(), 1);
        mc.mouseHandler.onButton(window.handle(), event.buttonInfo(), 0);
    }

    private static Map<String, Integer> combinedTotals(Container a, Container b, Container player) {
        var totals = totals(a); totals(b).forEach((key, value) -> totals.merge(key, value, Integer::sum));
        totals(player).forEach((key, value) -> totals.merge(key, value, Integer::sum)); return totals;
    }

    private static Map<String, Integer> combinedTotals(Container chest, Container player) {
        var totals = totals(chest);
        totals(player).forEach((key, value) -> totals.merge(key, value, Integer::sum));
        return totals;
    }

    private static Map<String, Integer> combinedTotals(Container a, Container b, Container c, Container player) {
        var totals = totalContainers(a, b, c);
        totals(player).forEach((key, value) -> totals.merge(key, value, Integer::sum)); return totals;
    }

    private static Map<String, Integer> totalContainers(Container a, Container b, Container c) {
        var totals = totals(a); totals(b).forEach((key, value) -> totals.merge(key, value, Integer::sum));
        totals(c).forEach((key, value) -> totals.merge(key, value, Integer::sum)); return totals;
    }

    private static List<ItemStack> copyInventory(net.minecraft.world.entity.player.Inventory inventory) {
        var result = new ArrayList<ItemStack>();
        for (int i = 0; i < 36; i++) result.add(inventory.getItem(i).copy());
        return result;
    }

    private static boolean sameInventory(List<ItemStack> expected, net.minecraft.world.entity.player.Inventory actual) {
        if (expected == null || expected.size() != 36) return false;
        for (int i = 0; i < 36; i++) if (!ItemStack.matches(expected.get(i), actual.getItem(i))) return false;
        return true;
    }

    private static Map<String, Integer> totals(Container container) {
        var totals = new HashMap<String, Integer>();
        for (int i = 0; i < container.getContainerSize(); i++) {
            ItemStack stack = container.getItem(i);
            if (!stack.isEmpty()) totals.merge(BuiltInRegistries.ITEM.getKey(stack.getItem()) + "/" + stack.getComponents(), stack.getCount(), Integer::sum);
        }
        return totals;
    }

    private static int countCategory(Container container, String category) {
        int total = 0;
        for (int i = 0; i < container.getContainerSize(); i++) {
            var stack = InventoryTools.toPlanStack(container.getItem(i));
            if (stack != null && ChestCategories.category(stack).equals(category)) total += stack.count();
        }
        return total;
    }

    private static int sum(Container container, net.minecraft.world.item.Item item) {
        int total = 0;
        for (int i = 0; i < container.getContainerSize(); i++) if (container.getItem(i).is(item)) total += container.getItem(i).getCount();
        return total;
    }

    private static int findStackSlot(Container container, net.minecraft.world.item.Item item) {
        for (int i = 0; i < container.getContainerSize(); i++) if (container.getItem(i).is(item)) return i;
        return -1;
    }

    private static List<String> contents(Container container) {
        var result = new ArrayList<String>();
        for (int i = 0; i < container.getContainerSize(); i++) if (!container.getItem(i).isEmpty())
            result.add(i + "=" + BuiltInRegistries.ITEM.getKey(container.getItem(i).getItem()) + "x" + container.getItem(i).getCount());
        return result;
    }

    private record Fixture(BlockPos redstoneChest, BlockPos woodChest, List<ItemStack> playerBefore,
                           Map<String, Integer> combinedTotals) { }
}
