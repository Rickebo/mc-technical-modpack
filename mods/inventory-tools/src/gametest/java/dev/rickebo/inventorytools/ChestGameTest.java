package dev.rickebo.inventorytools;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerContext;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.inventory.ChestMenu;
import dev.rickebo.inventorytools.mixin.AbstractContainerScreenAccessor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Real menu packets and authoritative server assertions for isolated chest regions. */
public final class ChestGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        var original = InventoryTools.INSTANCE.config;
        try (TestDedicatedServerContext server = context.worldBuilder().createServer();
             TestDedicatedServerConnection connection = server.connect()) {
            connection.waitForChunksDownload();
            server.runCommand("gamemode survival @a");
            context.runOnClient(mc -> {
                InventoryTools.INSTANCE.config = new InventoryConfig();
                InventoryTools.INSTANCE.resetAutoSortObservation();
            });
            for (int rows : new int[]{3, 6}) {
                Fixture fixture = open(context, server, connection, rows);
                if (rows == 3) verifyNonemptyCursor(context, server, connection, fixture);
                context.runOnClient(mc -> clickSort((ContainerScreen) mc.gui.screen()));
                context.waitFor(mc -> sorted(((ChestMenu) mc.player.containerMenu).getContainer())
                        && mc.player.containerMenu.getCarried().isEmpty(), 300);
                connection.waitForServerboundPackets();
                server.runOnServer(s -> {
                    assertConserved(fixture, connection);
                    if (!sorted(fixture.chest)) throw new AssertionError("Server chest is not sorted");
                    if (fixture.chest.getItem(0).getCount() != 64 || fixture.chest.getItem(1).getCount() != 6)
                        throw new AssertionError("Chest stacks were not consolidated under their limit");
                });
                context.runOnClient(mc -> mc.gui.toastManager().clear());
                context.waitTicks(2);
                context.takeScreenshot("sorted-chest-" + rows + "-rows");
                close(context, connection);
            }
            Fixture interrupted = open(context, server, connection, 6);
            context.runOnClient(mc -> clickSort((ContainerScreen) mc.gui.screen()));
            context.waitFor(mc -> {
                var chest = ((ChestMenu) mc.player.containerMenu).getContainer();
                return chest.getItem(0).is(Items.COBBLESTONE) && chest.getItem(53).is(Items.COBBLESTONE)
                        && chest.getItem(0).getCount() != 20 && mc.player.containerMenu.getCarried().isEmpty();
            }, 100);
            close(context, connection);
            context.waitTicks(5);
            server.runOnServer(s -> {
                assertConserved(interrupted, connection);
                if (sorted(interrupted.chest)) throw new AssertionError("Closing the chest did not interrupt the remaining sort");
            });
            Fixture shared = open(context, server, connection, 3);
            context.runOnClient(mc -> clickSort((ContainerScreen) mc.gui.screen()));
            context.waitFor(mc -> {
                var chest = ((ChestMenu) mc.player.containerMenu).getContainer();
                return chest.getItem(0).is(Items.COBBLESTONE) && chest.getItem(26).is(Items.COBBLESTONE)
                        && chest.getItem(0).getCount() != 20 && mc.player.containerMenu.getCarried().isEmpty();
            }, 100);
            var changed = new AtomicReference<Fixture>();
            server.runOnServer(s -> {
                // Simulate another viewer or hopper changing the open chest between groups.
                shared.chest.setItem(12, new ItemStack(Items.EMERALD, 7));
                changed.set(new Fixture(shared.chest, totals(shared.chest), shared.player));
                connection.getServerPlayer().containerMenu.broadcastChanges();
            });
            connection.waitForClientboundPackets();
            context.waitTicks(10);
            connection.waitForServerboundPackets();
            server.runOnServer(s -> {
                assertConserved(changed.get(), connection);
                if (sorted(shared.chest)) throw new AssertionError("Server chest correction did not cancel remaining work");
            });
            close(context, connection);
            verifyAutosortTransfers(context, server, connection, 3);
            verifyAutosortTransfers(context, server, connection, 6);
        } finally {
            context.runOnClient(mc -> {
                InventoryTools.INSTANCE.config = original;
                InventoryTools.INSTANCE.resetAutoSortObservation();
            });
        }
    }

    private static void verifyAutosortTransfers(ClientGameTestContext context, TestDedicatedServerContext server,
                                                TestDedicatedServerConnection connection, int rows) {
        context.runOnClient(mc -> {
            InventoryTools.INSTANCE.config.autoSort = false;
            InventoryTools.INSTANCE.config.debounceTicks = 8;
            InventoryTools.INSTANCE.resetAutoSortObservation();
        });
        Fixture fixture = open(context, server, connection, rows);
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            // A full hotbar forces vanilla quick-moves into main storage.
            for (int slot = 1; slot < 8; slot++) player.getInventory().setItem(slot, new ItemStack(Items.STICK, 64));
            player.containerMenu.broadcastChanges();
        });
        connection.waitForClientboundPackets();
        context.runOnClient(mc -> clickSort((ContainerScreen) mc.gui.screen()));
        context.waitFor(mc -> sorted(((ChestMenu) mc.player.containerMenu).getContainer()), 300);
        context.runOnClient(mc -> {
            InventoryTools.INSTANCE.config.autoSort = true;
            InventoryTools.INSTANCE.resetAutoSortObservation();
        });
        context.waitFor(mc -> ordered(mc.player.getInventory(), 9, 27), 300);
        connection.waitForServerboundPackets();
        var expected = new AtomicReference<Map<String, Integer>>();
        var hotbar = new AtomicReference<List<ItemStack>>();
        server.runOnServer(s -> {
            expected.set(combinedTotals(fixture.chest, connection.getServerPlayer().getInventory()));
            var before = new ArrayList<ItemStack>();
            for (int i = 0; i < 9; i++) before.add(connection.getServerPlayer().getInventory().getItem(i).copy());
            hotbar.set(before);
        });
        context.runOnClient(mc -> {
            clickSlot((ContainerScreen) mc.gui.screen(), 0, InputConstants.MOD_SHIFT);
            clickSlot((ContainerScreen) mc.gui.screen(), 1, InputConstants.MOD_SHIFT);
        });
        context.waitTicks(3);
        connection.waitForServerboundPackets();
        server.runOnServer(s -> {
            if (!fixture.chest.getItem(0).isEmpty() || !fixture.chest.getItem(1).isEmpty()
                    || !connection.getServerPlayer().getInventory().getItem(9).is(Items.DIAMOND))
                throw new AssertionError("Autosort rearranged slots during a shift-click burst");
        });
        context.runOnClient(mc -> clickSlot((ContainerScreen) mc.gui.screen(), rows * 9 + 2, 0));
        context.waitTicks(6);
        server.runOnServer(s -> {
            if (!connection.getServerPlayer().getInventory().getItem(9).is(Items.DIAMOND))
                throw new AssertionError("A new click without item changes did not restart the quiet period");
        });
        context.waitFor(mc -> ordered(mc.player.getInventory(), 9, 27)
                && mc.player.getInventory().getItem(9).is(Items.COBBLESTONE)
                && mc.player.getInventory().getItem(9).getCount() == 64
                && mc.player.getInventory().getItem(10).getCount() == 6, 300);
        connection.waitForServerboundPackets();
        server.runOnServer(s -> {
            if (!fixture.chest.getItem(0).isEmpty() || !fixture.chest.getItem(1).isEmpty())
                throw new AssertionError("Main-inventory autosort rearranged the chest");
        });
        // Shift-click both stacks back; main storage should compact after each removal.
        for (int count : new int[]{64, 6}) {
            context.runOnClient(mc -> clickSlot((ContainerScreen) mc.gui.screen(), rows * 9, InputConstants.MOD_SHIFT));
            context.waitFor(mc -> ordered(mc.player.getInventory(), 9, 27)
                    && (count == 64 ? mc.player.getInventory().getItem(9).getCount() == 6
                                    : mc.player.getInventory().getItem(9).is(Items.DIAMOND)), 300);
        }
        // Picking up from main storage leaves a deliberate hole until the cursor is placed.
        context.runOnClient(mc -> clickSlot((ContainerScreen) mc.gui.screen(), rows * 9, 0));
        context.waitFor(mc -> !mc.player.containerMenu.getCarried().isEmpty());
        context.waitTicks(20);
        connection.waitForServerboundPackets();
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            if (!player.getInventory().getItem(9).isEmpty() || !player.getInventory().getItem(10).is(Items.DIRT)
                    || player.containerMenu.getCarried().getCount() != 3)
                throw new AssertionError("Autosort interfered with an occupied cursor");
        });
        context.runOnClient(mc -> clickSlot((ContainerScreen) mc.gui.screen(), rows * 9 + 2, 0));
        context.waitFor(mc -> ordered(mc.player.getInventory(), 9, 27)
                && mc.player.getInventory().getItem(9).is(Items.DIAMOND)
                && mc.player.containerMenu.getCarried().isEmpty(), 300);
        connection.waitForServerboundPackets();
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            if (!expected.get().equals(combinedTotals(fixture.chest, player.getInventory())))
                throw new AssertionError("Transfer autosort lost or duplicated items");
            for (int i = 0; i < 9; i++)
                if (!ItemStack.matches(hotbar.get().get(i), player.getInventory().getItem(i)))
                    throw new AssertionError("Transfer autosort changed hotbar slot " + i);
            if (!sorted(fixture.chest) || !ordered(player.getInventory(), 9, 27))
                throw new AssertionError("Main storage did not retain sort or user transfers changed the expected chest layout");
        });
        context.runOnClient(mc -> InventoryTools.INSTANCE.config.autoSort = false);
        close(context, connection);
    }

    private static Map<String, Integer> combinedTotals(Container chest, Container player) {
        var result = totals(chest);
        totals(player).forEach((key, count) -> result.merge(key, count, Integer::sum));
        return result;
    }

    private static void clickSlot(ContainerScreen screen, int index, int modifiers) {
        var position = (AbstractContainerScreenAccessor) screen;
        var slot = screen.getMenu().slots.get(index);
        var event = new MouseButtonEvent(position.inventorytools$leftPos() + slot.x + 8d,
                position.inventorytools$topPos() + slot.y + 8d,
                new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, modifiers));
        dispatchMouseClick(screen, event);
    }

    private static Fixture open(ClientGameTestContext context, TestDedicatedServerContext server,
                                TestDedicatedServerConnection connection, int rows) {
        var holder = new AtomicReference<Fixture>();
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            var inventory = player.getInventory();
            inventory.clearContent();
            inventory.setItem(0, new ItemStack(Items.NETHERITE_SWORD));
            inventory.setItem(8, new ItemStack(Items.TORCH, 10));
            inventory.setItem(9, new ItemStack(Items.DIRT, 11));
            inventory.setItem(20, new ItemStack(Items.DIAMOND, 3));
            inventory.setItem(40, new ItemStack(Items.SHIELD));
            var before = new ArrayList<ItemStack>();
            for (int i = 0; i < inventory.getContainerSize(); i++) before.add(inventory.getItem(i).copy());
            var chest = new SimpleContainer(rows * 9);
            // Fill every slot: sorting must work without an empty chest slot or borrowing player storage.
            for (int i = 0; i < chest.getContainerSize(); i++) {
                var paper = new ItemStack(Items.PAPER);
                paper.set(DataComponents.CUSTOM_NAME, Component.literal(String.format("Paper %02d", rows * 9 - i)));
                chest.setItem(i, paper);
            }
            chest.setItem(0, new ItemStack(Items.COBBLESTONE, 20));
            chest.setItem(rows * 9 - 1, new ItemStack(Items.COBBLESTONE, 50));
            holder.set(new Fixture(chest, totals(chest), before));
            player.openMenu(new SimpleMenuProvider((id, inv, owner) -> rows == 3
                    ? ChestMenu.threeRows(id, inv, chest) : ChestMenu.sixRows(id, inv, chest),
                    Component.literal(rows == 3 ? "Chest" : "Large Chest")));
        });
        connection.waitForClientboundPackets();
        context.waitForScreen(ContainerScreen.class);
        return holder.get();
    }

    private static void verifyNonemptyCursor(ClientGameTestContext context, TestDedicatedServerContext server,
                                            TestDedicatedServerConnection connection, Fixture fixture) {
        server.runOnServer(s -> {
            var menu = connection.getServerPlayer().containerMenu;
            menu.setCarried(new ItemStack(Items.DIAMOND, 2));
            menu.broadcastChanges();
        });
        connection.waitForClientboundPackets();
        context.waitFor(mc -> mc.player.containerMenu.getCarried().getCount() == 2);
        context.runOnClient(mc -> clickSort((ContainerScreen) mc.gui.screen()));
        context.waitTicks(5);
        connection.waitForServerboundPackets();
        server.runOnServer(s -> {
            assertConserved(fixture, connection, false);
            if (fixture.chest.getItem(0).getCount() != 20)
                throw new AssertionError("Sorting started with a nonempty cursor");
            var menu = connection.getServerPlayer().containerMenu;
            if (!menu.getCarried().is(Items.DIAMOND) || menu.getCarried().getCount() != 2)
                throw new AssertionError("Sorting changed the user's cursor stack");
            menu.setCarried(ItemStack.EMPTY);
            menu.broadcastChanges();
        });
        connection.waitForClientboundPackets();
        context.waitFor(mc -> mc.player.containerMenu.getCarried().isEmpty());
    }

    private static void close(ClientGameTestContext context, TestDedicatedServerConnection connection) {
        context.getInput().pressKey(InputConstants.KEY_ESCAPE);
        context.waitFor(mc -> mc.gui.screen() == null && mc.player.containerMenu == mc.player.inventoryMenu);
        connection.waitForServerboundPackets();
    }

    private static void clickSort(ContainerScreen screen) {
        Button button = screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(candidate -> candidate.getMessage().getString().equals("Sort"))
                .findFirst().orElseThrow(() -> new AssertionError("Chest has no Sort button"));
        var event = new MouseButtonEvent(button.getX() + button.getWidth() / 2d,
                button.getY() + button.getHeight() / 2d, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));
        dispatchMouseClick(screen, event);
    }

    private static void dispatchMouseClick(ContainerScreen screen, MouseButtonEvent event) {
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

    private static void assertConserved(Fixture fixture, TestDedicatedServerConnection connection) {
        assertConserved(fixture, connection, true);
    }

    private static void assertConserved(Fixture fixture, TestDedicatedServerConnection connection, boolean emptyCursor) {
        if (!fixture.totals.equals(totals(fixture.chest))) throw new AssertionError("Chest counts/components changed");
        var player = connection.getServerPlayer();
        for (int i = 0; i < fixture.player.size(); i++)
            if (!ItemStack.matches(fixture.player.get(i), player.getInventory().getItem(i)))
                throw new AssertionError("Chest sorting changed player slot " + i);
        if (emptyCursor && !player.containerMenu.getCarried().isEmpty())
            throw new AssertionError("Chest sorting left an item on the cursor");
    }

    private static Map<String, Integer> totals(Container container) {
        var result = new HashMap<String, Integer>();
        for (int i = 0; i < container.getContainerSize(); i++) {
            var stack = container.getItem(i);
            if (!stack.isEmpty()) result.merge(BuiltInRegistries.ITEM.getKey(stack.getItem()) + "/" + stack.getComponents(), stack.getCount(), Integer::sum);
        }
        return result;
    }

    private static boolean sorted(Container container) {
        return ordered(container, 0, container.getContainerSize());
    }

    private static boolean ordered(Container container, int first, int count) {
        String previous = null;
        int previousCount = Integer.MAX_VALUE;
        boolean emptySeen = false;
        for (int i = first; i < first + count; i++) {
            var stack = container.getItem(i);
            if (stack.isEmpty()) { emptySeen = true; continue; }
            if (emptySeen) return false;
            String key = BuiltInRegistries.ITEM.getKey(stack.getItem()) + "/" + stack.getComponents();
            if (previous != null && (previous.compareTo(key) > 0 || (previous.equals(key) && previousCount < stack.getCount()))) return false;
            previous = key;
            previousCount = stack.getCount();
        }
        return true;
    }

    private record Fixture(SimpleContainer chest, Map<String, Integer> totals, List<ItemStack> player) { }
}
