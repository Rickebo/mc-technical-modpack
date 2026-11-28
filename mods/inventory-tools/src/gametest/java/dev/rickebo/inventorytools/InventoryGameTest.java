package dev.rickebo.inventorytools;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Drives real client click packets against a dedicated test server. */
public final class InventoryGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        try (TestDedicatedServerContext server = context.worldBuilder().createServer();
             TestDedicatedServerConnection connection = server.connect()) {
            connection.waitForChunksDownload();
            server.runCommand("gamemode survival @a");
            context.waitTicks(5);
            setupInitial(server, connection);
            connection.waitForClientboundPackets();
            context.waitTicks(3);

            context.runOnClient(mc -> mc.gui.setScreen(new InventoryScreen(mc.player)));
            context.waitForScreen(InventoryScreen.class);
            context.runOnClient(mc -> clickSortButton((InventoryScreen) mc.gui.screen()));
            context.waitFor(mc -> isConsolidated(mc.player.getInventory().getItem(9),
                    mc.player.getInventory().getItem(10), Items.COBBLESTONE, 70)
                    && isSorted(mc.player.getInventory())
                    && mc.player.containerMenu.getCarried().isEmpty(), 300);
            connection.waitForServerboundPackets();
            server.runOnServer(s -> assertServerInitial(connection));
            context.runOnClient(mc -> {
                if (mc.player.getInventory().getItem(0).getItem() != Items.NETHERITE_SWORD
                        || mc.player.getInventory().getItem(8).getItem() != Items.TORCH)
                    throw new AssertionError("Sorting changed the hotbar");
                assertSorted(mc.player.getInventory());
            });

            // Auto sort is debounced and defers unsupported screens, while the player region
            // remains sortable inside a chest menu. Changes below are server-side test fixtures.
            context.runOnClient(mc -> {
                InventoryTools.INSTANCE.config.autoSort = true;
                InventoryTools.INSTANCE.config.debounceTicks = 8;
                InventoryTools.INSTANCE.resetAutoSortObservation();
                mc.gui.setScreen(null);
            });
            server.runOnServer(s -> {
                var inventory = connection.getServerPlayer().getInventory();
                clearMain(inventory);
                inventory.setItem(20, new ItemStack(Items.DIRT, 4));
                inventory.setItem(21, new ItemStack(Items.DIRT, 5));
                connection.getServerPlayer().inventoryMenu.broadcastChanges();
            });
            connection.waitForClientboundPackets();
            context.waitTicks(3);
            context.runOnClient(mc -> {
                if (mc.player.getInventory().getItem(20).getCount() != 4
                        || mc.player.getInventory().getItem(21).getCount() != 5)
                    throw new AssertionError("Autosort acted before its debounce delay");
            });
            context.waitFor(mc -> isConsolidated(mc.player.getInventory().getItem(9),
                    mc.player.getInventory().getItem(10), Items.DIRT, 9)
                    && mc.player.containerMenu.getCarried().isEmpty(), 300);
            connection.waitForServerboundPackets();
            server.runOnServer(s -> assertSingleStack(connection, Items.DIRT, 9));

            SimpleContainer chest = new SimpleContainer(27);
            server.runOnServer(s -> {
                connection.getServerPlayer().openMenu(new SimpleMenuProvider(
                        (id, inventory, player) -> ChestMenu.threeRows(id, inventory, chest),
                        Component.literal("Inventory Tools test chest")));
            });
            connection.waitForClientboundPackets();
            context.waitForScreen(ContainerScreen.class);
            server.runOnServer(s -> {
                var inventory = connection.getServerPlayer().getInventory();
                clearMain(inventory);
                inventory.setItem(20, new ItemStack(Items.DIRT, 2));
                inventory.setItem(21, new ItemStack(Items.DIRT, 3));
                connection.getServerPlayer().containerMenu.broadcastChanges();
            });
            connection.waitForClientboundPackets();
            context.waitFor(mc -> isConsolidated(mc.player.getInventory().getItem(9),
                    mc.player.getInventory().getItem(10), Items.DIRT, 5)
                    && mc.player.containerMenu.getCarried().isEmpty(), 150);
            connection.waitForServerboundPackets();
            server.runOnServer(s -> {
                assertSingleStack(connection, Items.DIRT, 5);
                for (int slot = 0; slot < chest.getContainerSize(); slot++)
                    if (!chest.getItem(slot).isEmpty()) throw new AssertionError("Autosort transferred items into the chest");
                connection.getServerPlayer().closeContainer();
            });
            connection.waitForClientboundPackets();
            context.waitFor(mc -> mc.gui.screen() == null, 80);
            context.waitFor(mc -> isConsolidated(mc.player.getInventory().getItem(9),
                    mc.player.getInventory().getItem(10), Items.DIRT, 5)
                    && mc.player.containerMenu.getCarried().isEmpty(), 300);
            connection.waitForServerboundPackets();
            server.runOnServer(s -> assertSingleStack(connection, Items.DIRT, 5));

            // Closing the player screen mid-click cancels the plan and returns a carried stack to
            // main storage; total counts remain server authoritative.
            context.runOnClient(mc -> {
                InventoryTools.INSTANCE.config.autoSort = false;
                InventoryTools.INSTANCE.resetAutoSortObservation();
            });
            server.runOnServer(s -> {
                var inventory = connection.getServerPlayer().getInventory();
                clearMain(inventory);
                inventory.setItem(9, new ItemStack(Items.COBBLESTONE, 20));
                inventory.setItem(11, new ItemStack(Items.COBBLESTONE, 50));
                inventory.setItem(12, new ItemStack(Items.DIAMOND, 3));
                inventory.setItem(14, new ItemStack(Items.ANDESITE, 13));
                connection.getServerPlayer().inventoryMenu.broadcastChanges();
            });
            connection.waitForClientboundPackets();
            context.runOnClient(mc -> mc.gui.setScreen(new InventoryScreen(mc.player)));
            context.waitForScreen(InventoryScreen.class);
            context.runOnClient(mc -> clickSortButton((InventoryScreen) mc.gui.screen()));
            context.waitFor(mc -> mc.player.getInventory().getItem(9).is(Items.COBBLESTONE)
                    && mc.player.getInventory().getItem(9).getCount() == 64
                    && mc.player.getInventory().getItem(11).is(Items.COBBLESTONE)
                    && mc.player.getInventory().getItem(11).getCount() == 6
                    && mc.player.containerMenu.getCarried().isEmpty(), 100);
            context.runOnClient(mc -> mc.gui.setScreen(new ChatScreen("", true)));
            context.waitFor(mc -> mc.gui.screen() instanceof ChatScreen
                    && mc.player.containerMenu.getCarried().isEmpty(), 20);
            connection.waitForServerboundPackets();
            server.runOnServer(s -> {
                var inventory = connection.getServerPlayer().getInventory();
                if (sum(inventory, Items.COBBLESTONE) != 70 || sum(inventory, Items.DIAMOND) != 3
                        || sum(inventory, Items.ANDESITE) != 13)
                    throw new AssertionError("Cancellation lost or duplicated a player stack");
                if (!inventory.getItem(14).is(Items.ANDESITE) || inventory.getItem(14).getCount() != 13)
                    throw new AssertionError("Cancellation continued sorting after the screen changed");
                if (!connection.getServerPlayer().containerMenu.getCarried().isEmpty())
                    throw new AssertionError("Server cursor was not restored after cancellation");
            });
            context.runOnClient(mc -> {
                mc.gui.setScreen(null);
                GuiSettings.open();
            });
            context.waitForScreen(InventoryToolsConfigScreen.class);
            context.runOnClient(mc -> {
                if (!GuiSettings.AUTO_SORT.getTranslatedName().equals("Autosort main inventory"))
                    throw new AssertionError("Autosort GUI label did not explain the player-only scope");
                mc.gui.setScreen(null);
            });
        }
    }

    private static void setupInitial(TestDedicatedServerContext server, TestDedicatedServerConnection connection) {
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            var inventory = player.getInventory();
            inventory.clearContent();
            inventory.setItem(0, new ItemStack(Items.NETHERITE_SWORD));
            inventory.setItem(8, new ItemStack(Items.TORCH, 10));
            inventory.setItem(9, new ItemStack(Items.COBBLESTONE, 20));
            inventory.setItem(10, namedStone("blue", 12));
            inventory.setItem(11, new ItemStack(Items.COBBLESTONE, 50));
            inventory.setItem(12, namedStone("red", 10));
            inventory.setItem(13, new ItemStack(Items.IRON_INGOT, 5));
            player.inventoryMenu.broadcastChanges();
        });
    }

    private static ItemStack namedStone(String name, int count) {
        var stack = new ItemStack(Items.STONE, count);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(name));
        return stack;
    }

    private static void clickSortButton(InventoryScreen screen) {
        Button button = screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(candidate -> candidate.getMessage().getString().equals("Sort"))
                .findFirst().orElseThrow(() -> new AssertionError("Player inventory screen has no Sort button"));
        var event = new MouseButtonEvent(button.getX() + button.getWidth() / 2d,
                button.getY() + button.getHeight() / 2d, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));
        screen.mouseClicked(event, false);
        screen.mouseReleased(event);
    }

    private static void clearMain(net.minecraft.world.entity.player.Inventory inventory) {
        for (int slot = InventoryPlanner.FIRST_SLOT; slot <= InventoryPlanner.LAST_SLOT; slot++)
            inventory.setItem(slot, ItemStack.EMPTY);
    }

    private static boolean isConsolidated(ItemStack first, ItemStack second,
                                          net.minecraft.world.item.Item item, int total) {
        int max = new ItemStack(item).getMaxStackSize();
        int full = Math.min(total, max);
        int remainder = total - full;
        return (first.is(item) && first.getCount() == full
                && (remainder == 0 ? second.isEmpty() : second.is(item) && second.getCount() == remainder))
                || (second.is(item) && second.getCount() == full
                && (remainder == 0 ? first.isEmpty() : first.is(item) && first.getCount() == remainder));
    }

    private static void assertServerInitial(TestDedicatedServerConnection connection) {
        var inventory = connection.getServerPlayer().getInventory();
        if (sum(inventory, Items.COBBLESTONE) != 70 || !hasCount(inventory, Items.COBBLESTONE, 64)
                || !hasCount(inventory, Items.COBBLESTONE, 6))
            throw new AssertionError("Server did not consolidate cobblestone under its stack cap");
        if (!hasNamedStone(inventory, "blue") || !hasNamedStone(inventory, "red"))
            throw new AssertionError("Stacks with distinct components were conflated");
        if (sum(inventory, Items.IRON_INGOT) != 5) throw new AssertionError("Iron count changed");
        assertSorted(inventory);
    }

    private static void assertSingleStack(TestDedicatedServerConnection connection,
                                          net.minecraft.world.item.Item item, int count) {
        var inventory = connection.getServerPlayer().getInventory();
        if (sum(inventory, item) != count || !hasCount(inventory, item, count))
            throw new AssertionError("Expected one server stack of " + item + " x" + count);
    }

    private static int sum(net.minecraft.world.entity.player.Inventory inventory,
                           net.minecraft.world.item.Item item) {
        int count = 0;
        for (int slot = InventoryPlanner.FIRST_SLOT; slot <= InventoryPlanner.LAST_SLOT; slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (stack.is(item)) count += stack.getCount();
        }
        return count;
    }

    private static boolean hasCount(net.minecraft.world.entity.player.Inventory inventory,
                                    net.minecraft.world.item.Item item, int count) {
        for (int slot = InventoryPlanner.FIRST_SLOT; slot <= InventoryPlanner.LAST_SLOT; slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (stack.is(item) && stack.getCount() == count) return true;
        }
        return false;
    }

    private static boolean hasNamedStone(net.minecraft.world.entity.player.Inventory inventory, String name) {
        for (int slot = InventoryPlanner.FIRST_SLOT; slot <= InventoryPlanner.LAST_SLOT; slot++) {
            ItemStack stack = inventory.getItem(slot);
            Component customName = stack.get(DataComponents.CUSTOM_NAME);
            if (stack.is(Items.STONE) && customName != null && customName.getString().equals(name)) return true;
        }
        return false;
    }

    private static void assertSorted(net.minecraft.world.entity.player.Inventory inventory) {
        if (!isSorted(inventory)) throw new AssertionError("Server main storage is not sorted");
    }

    private static boolean isSorted(net.minecraft.world.entity.player.Inventory inventory) {
        String previousKey = null;
        String previousComponents = null;
        int previousCount = Integer.MAX_VALUE;
        boolean emptySeen = false;
        for (int slot = InventoryPlanner.FIRST_SLOT; slot <= InventoryPlanner.LAST_SLOT; slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (stack.isEmpty()) { emptySeen = true; continue; }
            if (emptySeen) return false;
            String key = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
            String components = stack.getComponents().toString();
            if (previousKey != null) {
                int order = previousKey.compareTo(key);
                if (order > 0 || (order == 0 && previousComponents.compareTo(components) > 0)
                        || (order == 0 && previousComponents.equals(components) && previousCount < stack.getCount()))
                    return false;
            }
            previousKey = key;
            previousComponents = components;
            previousCount = stack.getCount();
        }
        return true;
    }
}
