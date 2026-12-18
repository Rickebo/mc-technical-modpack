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
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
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
import net.minecraft.world.inventory.Slot;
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

            // Reserve an item through Alt+left-click and verify that manual sorting keeps the
            // selected player-inventory slot pinned while the server applies vanilla clicks.
            server.runOnServer(s -> {
                var inventory = connection.getServerPlayer().getInventory();
                clearMain(inventory);
                inventory.setItem(20, new ItemStack(Items.DIRT, 4));
                inventory.setItem(21, new ItemStack(Items.DIRT, 1));
                inventory.setItem(22, new ItemStack(Items.DIRT, 4));
                connection.getServerPlayer().inventoryMenu.broadcastChanges();
            });
            connection.waitForClientboundPackets();
            context.runOnClient(mc -> {
                InventoryScreen screen = (InventoryScreen) mc.gui.screen();
                clickReservation(screen, 20);
                ItemStack marker = InventoryTools.INSTANCE.reservationMarker(screen, playerSlot(screen, 20));
                if (!marker.is(Items.DIRT)) throw new AssertionError("Reservation marker did not remember the selected item");
                if (!new InventoryReservations().get(20, mc).is(Items.DIRT))
                    throw new AssertionError("Saved reservation could not be reloaded for the same server/player");
                clickReservation(screen, 21);
                clickSortButton(screen);
            });
            context.waitFor(mc -> isSingleAt(mc.player.getInventory().getItem(20), Items.DIRT, 8)
                    && isSingleAt(mc.player.getInventory().getItem(21), Items.DIRT, 1)
                    && mc.player.containerMenu.getCarried().isEmpty(), 300);
            connection.waitForServerboundPackets();
            server.runOnServer(s -> {
                var inventory = connection.getServerPlayer().getInventory();
                if (sum(inventory, Items.DIRT) != 9 || !isSingleAt(inventory.getItem(20), Items.DIRT, 8)
                        || !isSingleAt(inventory.getItem(21), Items.DIRT, 1))
                    throw new AssertionError("Manual sort did not preserve and fill both reserved stacks");
            });
            context.runOnClient(mc -> {
                if (mc.player.getInventory().getItem(0).getItem() != Items.NETHERITE_SWORD
                        || mc.player.getInventory().getItem(8).getItem() != Items.TORCH)
                    throw new AssertionError("Reservation-aware sorting changed the hotbar");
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
                inventory.setItem(22, new ItemStack(Items.DIRT, 4));
                inventory.setItem(23, new ItemStack(Items.DIRT, 5));
                connection.getServerPlayer().inventoryMenu.broadcastChanges();
            });
            connection.waitForClientboundPackets();
            context.waitTicks(3);
            context.runOnClient(mc -> {
                if (mc.player.getInventory().getItem(22).getCount() != 4
                        || mc.player.getInventory().getItem(23).getCount() != 5)
                    throw new AssertionError("Autosort acted before its debounce delay");
            });
            context.waitFor(mc -> isSingleAt(mc.player.getInventory().getItem(20), Items.DIRT, 8)
                    && isSingleAt(mc.player.getInventory().getItem(21), Items.DIRT, 1)
                    && mc.player.containerMenu.getCarried().isEmpty(), 300);
            connection.waitForServerboundPackets();
            server.runOnServer(s -> {
                if (sum(connection.getServerPlayer().getInventory(), Items.DIRT) != 9
                        || !isSingleAt(connection.getServerPlayer().getInventory().getItem(20), Items.DIRT, 8)
                        || !isSingleAt(connection.getServerPlayer().getInventory().getItem(21), Items.DIRT, 1))
                    throw new AssertionError("Autosort moved items out of their reserved slot");
            });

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
                inventory.setItem(22, new ItemStack(Items.DIRT, 2));
                inventory.setItem(23, new ItemStack(Items.DIRT, 3));
                inventory.setItem(24, new ItemStack(Items.STONE, 4));
                connection.getServerPlayer().containerMenu.broadcastChanges();
            });
            connection.waitForClientboundPackets();
            context.runOnClient(mc -> {
                ContainerScreen screen = (ContainerScreen) mc.gui.screen();
                clickReservation(screen, 24);
                ItemStack marker = InventoryTools.INSTANCE.reservationMarker(screen, playerSlot(screen, 24));
                if (!marker.is(Items.STONE)) throw new AssertionError("Chest-screen reservation used the wrong inventory slot");
            });
            context.waitFor(mc -> isSingleAt(mc.player.getInventory().getItem(20), Items.DIRT, 4)
                    && isSingleAt(mc.player.getInventory().getItem(21), Items.DIRT, 1)
                    && isSingleAt(mc.player.getInventory().getItem(24), Items.STONE, 4)
                    && mc.player.containerMenu.getCarried().isEmpty(), 300);
            connection.waitForServerboundPackets();
            server.runOnServer(s -> {
                var inventory = connection.getServerPlayer().getInventory();
                if (sum(inventory, Items.DIRT) != 5 || sum(inventory, Items.STONE) != 4
                        || !isSingleAt(inventory.getItem(20), Items.DIRT, 4)
                        || !isSingleAt(inventory.getItem(21), Items.DIRT, 1)
                        || !isSingleAt(inventory.getItem(24), Items.STONE, 4))
                    throw new AssertionError("Chest-open autosort ignored player-slot reservations");
                for (int slot = 0; slot < chest.getContainerSize(); slot++)
                    if (!chest.getItem(slot).isEmpty()) throw new AssertionError("Autosort transferred items into the chest");
                connection.getServerPlayer().closeContainer();
            });
            connection.waitForClientboundPackets();
            context.waitFor(mc -> mc.gui.screen() == null, 80);

            // The same player storage must stay sorted under non-chest container screens.
            for (int containerSize : new int[] {0, 27, 5}) {
                SimpleContainer shulker = new SimpleContainer(Math.max(1, containerSize));
                server.runOnServer(s -> {
                    shulker.setItem(0, new ItemStack(Items.DIAMOND, 7));
                    var player = connection.getServerPlayer();
                    clearMain(player.getInventory());
                    player.getInventory().setItem(22, new ItemStack(Items.DIRT, 2));
                    player.getInventory().setItem(23, new ItemStack(Items.DIRT, 3));
                    player.getInventory().setItem(24, new ItemStack(Items.STONE, 4));
                    if (containerSize == 0) player.inventoryMenu.broadcastChanges();
                    else player.openMenu(new SimpleMenuProvider(
                            (id, inventory, owner) -> containerSize == 27
                                    ? new net.minecraft.world.inventory.ShulkerBoxMenu(id, inventory, shulker)
                                    : new net.minecraft.world.inventory.HopperMenu(id, inventory, shulker),
                            Component.literal("Inventory Tools test shulker")));
                });
                connection.waitForClientboundPackets();
                if (containerSize == 0) context.runOnClient(mc -> mc.gui.setScreen(new InventoryScreen(mc.player)));
                context.waitFor(mc -> mc.gui.screen() instanceof AbstractContainerScreen<?> screen
                        && screen.getMenu() == mc.player.containerMenu
                        && (containerSize == 0 || mc.player.containerMenu != mc.player.inventoryMenu), 80);
                context.waitFor(mc -> isSingleAt(mc.player.getInventory().getItem(20), Items.DIRT, 4)
                        && isSingleAt(mc.player.getInventory().getItem(21), Items.DIRT, 1)
                        && isSingleAt(mc.player.getInventory().getItem(24), Items.STONE, 4)
                        && mc.player.containerMenu.getCarried().isEmpty(), 100);
                connection.waitForServerboundPackets();
                server.runOnServer(s -> {
                    var inventory = connection.getServerPlayer().getInventory();
                    if (!isSingleAt(inventory.getItem(20), Items.DIRT, 4)
                            || !isSingleAt(inventory.getItem(21), Items.DIRT, 1)
                            || !isSingleAt(inventory.getItem(24), Items.STONE, 4)
                            || sum(inventory, Items.DIRT) != 5 || sum(inventory, Items.STONE) != 4)
                        throw new AssertionError("Container-open autosort did not persist on the server");
                    if (!isSingleAt(shulker.getItem(0), Items.DIAMOND, 7))
                        throw new AssertionError("Player autosort modified container contents");
                    for (int i = 1; i < shulker.getContainerSize(); i++)
                        if (!shulker.getItem(i).isEmpty()) throw new AssertionError("Player autosort filled a container slot");
                    connection.getServerPlayer().closeContainer();
                });
                connection.waitForClientboundPackets();
                context.waitFor(mc -> mc.gui.screen() == null, 80);
            }

            server.runOnServer(s -> {
                clearMain(connection.getServerPlayer().getInventory());
                connection.getServerPlayer().inventoryMenu.broadcastChanges();
            });
            connection.waitForClientboundPackets();

            // Empty reserved slots retain a faded remembered item and can be unreserved by
            // clicking the ghost with the modifier. No actual inventory click is sent.
            context.runOnClient(mc -> {
                InventoryTools.INSTANCE.config.autoSort = false;
                InventoryTools.INSTANCE.resetAutoSortObservation();
                mc.gui.setScreen(new InventoryScreen(mc.player));
            });
            context.waitForScreen(InventoryScreen.class);
            context.runOnClient(mc -> {
                InventoryScreen screen = (InventoryScreen) mc.gui.screen();
                if (!mc.player.getInventory().getItem(20).isEmpty() || !mc.player.getInventory().getItem(21).isEmpty()
                        || !mc.player.getInventory().getItem(24).isEmpty())
                    throw new AssertionError("Expected reserved slots to be empty for ghost-marker test");
                if (!InventoryTools.INSTANCE.reservationMarker(screen, playerSlot(screen, 20)).is(Items.DIRT)
                        || !InventoryTools.INSTANCE.reservationMarker(screen, playerSlot(screen, 21)).is(Items.DIRT)
                        || !InventoryTools.INSTANCE.reservationMarker(screen, playerSlot(screen, 24)).is(Items.STONE))
                    throw new AssertionError("Empty reserved slot lost its remembered item");
                if (!new InventoryReservations().get(20, mc).is(Items.DIRT)
                        || !new InventoryReservations().get(21, mc).is(Items.DIRT)
                        || !new InventoryReservations().get(24, mc).is(Items.STONE))
                    throw new AssertionError("Empty reservations did not persist their remembered item types");
                clickReservation(screen, 20);
                clickReservation(screen, 21);
                clickReservation(screen, 24);
                if (!InventoryTools.INSTANCE.reservationMarker(screen, playerSlot(screen, 20)).isEmpty()
                        || !InventoryTools.INSTANCE.reservationMarker(screen, playerSlot(screen, 21)).isEmpty()
                        || !InventoryTools.INSTANCE.reservationMarker(screen, playerSlot(screen, 24)).isEmpty())
                    throw new AssertionError("Alt-click did not unreserve empty ghost slots");
                mc.gui.setScreen(null);
            });

            // An empty remembered slot consumes capacity. When every other slot is occupied by
            // a distinct stack, planning must report the conflict before sending any click.
            server.runOnServer(s -> {
                var inventory = connection.getServerPlayer().getInventory();
                clearMain(inventory);
                inventory.setItem(9, new ItemStack(Items.BEACON));
                connection.getServerPlayer().inventoryMenu.broadcastChanges();
            });
            connection.waitForClientboundPackets();
            context.runOnClient(mc -> {
                mc.gui.setScreen(new InventoryScreen(mc.player));
            });
            context.waitForScreen(InventoryScreen.class);
            context.runOnClient(mc -> {
                InventoryScreen screen = (InventoryScreen) mc.gui.screen();
                clickReservation(screen, 9);
                if (!InventoryTools.INSTANCE.reservationMarker(screen, playerSlot(screen, 9)).is(Items.BEACON))
                    throw new AssertionError("Could not create the full-inventory conflict reservation");
            });
            net.minecraft.world.item.Item[] fullTypes = {
                    Items.ACACIA_LOG, Items.BAMBOO, Items.BLAZE_ROD, Items.BONE, Items.BOOK,
                    Items.BRICK, Items.CARROT, Items.CHARCOAL, Items.CLAY_BALL, Items.COBBLESTONE,
                    Items.COPPER_INGOT, Items.DIAMOND, Items.DRIED_KELP, Items.EMERALD, Items.FEATHER,
                    Items.FLINT, Items.GOLD_INGOT, Items.GRANITE, Items.IRON_INGOT, Items.LEATHER,
                    Items.MAGMA_CREAM, Items.NETHERRACK, Items.OBSIDIAN, Items.PAPER, Items.QUARTZ,
                    Items.REDSTONE, Items.SAND
            };
            server.runOnServer(s -> {
                var inventory = connection.getServerPlayer().getInventory();
                clearMain(inventory);
                for (int i = 0; i < fullTypes.length; i++)
                    inventory.setItem(InventoryPlanner.FIRST_SLOT + i, new ItemStack(fullTypes[i]));
                connection.getServerPlayer().inventoryMenu.broadcastChanges();
            });
            connection.waitForClientboundPackets();
            context.runOnClient(mc -> {
                InventoryScreen screen = (InventoryScreen) mc.gui.screen();
                if (!InventoryTools.INSTANCE.reservationConflict(screen, playerSlot(screen, 9)))
                    throw new AssertionError("Full occupied reservation was not marked as a conflict");
                if (!mc.player.getInventory().getItem(9).is(fullTypes[0]))
                    throw new AssertionError("Reserved ghost hid the real item occupying its slot");
                clickSortButton(screen);
            });
            context.waitTicks(8);
            server.runOnServer(s -> {
                var inventory = connection.getServerPlayer().getInventory();
                for (int i = 0; i < fullTypes.length; i++) {
                    ItemStack actual = inventory.getItem(InventoryPlanner.FIRST_SLOT + i);
                    if (!actual.is(fullTypes[i]) || actual.getCount() != 1)
                        throw new AssertionError("Infeasible reservation changed server slot " + (InventoryPlanner.FIRST_SLOT + i));
                }
                if (!connection.getServerPlayer().containerMenu.getCarried().isEmpty())
                    throw new AssertionError("Infeasible reservation changed the server cursor");
            });
            server.runOnServer(s -> {
                clearMain(connection.getServerPlayer().getInventory());
                connection.getServerPlayer().inventoryMenu.broadcastChanges();
            });
            connection.waitForClientboundPackets();
            context.runOnClient(mc -> {
                InventoryScreen screen = (InventoryScreen) mc.gui.screen();
                if (!mc.player.getInventory().getItem(9).isEmpty())
                    throw new AssertionError("Expected the remembered conflict slot to be empty");
                clickReservation(screen, 9);
                if (!InventoryTools.INSTANCE.reservationMarker(screen, playerSlot(screen, 9)).isEmpty())
                    throw new AssertionError("Could not clear the empty conflict reservation");
                mc.gui.setScreen(null);
            });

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
        dispatchMouseClick(screen, event);
    }

    private static Slot playerSlot(AbstractContainerScreen<?> screen, int inventorySlot) {
        var playerInventory = Minecraft.getInstance().player.getInventory();
        return screen.getMenu().slots.stream()
                .filter(slot -> slot.container == playerInventory && slot.getContainerSlot() == inventorySlot)
                .findFirst().orElseThrow(() -> new AssertionError("Could not find player inventory slot " + inventorySlot));
    }

    private static void clickReservation(AbstractContainerScreen<?> screen, int inventorySlot) {
        Slot slot = playerSlot(screen, inventorySlot);
        var accessor = (dev.rickebo.inventorytools.mixin.AbstractContainerScreenAccessor) screen;
        var event = new MouseButtonEvent(accessor.inventorytools$leftPos() + slot.x + 8,
                accessor.inventorytools$topPos() + slot.y + 8,
                new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0x300)); // GLFW_MOD_ALT
        boolean reservedBefore = !InventoryTools.INSTANCE.reservationMarker(screen, slot).isEmpty();
        dispatchMouseClick(screen, event);
        if (reservedBefore == !InventoryTools.INSTANCE.reservationMarker(screen, slot).isEmpty())
            throw new AssertionError("Alt-click reservation was not intercepted");
    }

    private static void dispatchMouseClick(net.minecraft.client.gui.screens.Screen screen, MouseButtonEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.gui.screen() != screen) throw new AssertionError("Mouse click target is not the active screen");
        var window = mc.getWindow();
        double x = event.x() * window.getScreenWidth() / window.getGuiScaledWidth();
        double y = event.y() * window.getScreenHeight() / window.getGuiScaledHeight();
        // A real click updates MouseHandler's pointer before AbstractContainerScreen resolves the hovered slot.
        mc.mouseHandler.onMove(window.handle(), x, y, 0, 0);
        mc.mouseHandler.onButton(window.handle(), event.buttonInfo(), 1);
        mc.mouseHandler.onButton(window.handle(), event.buttonInfo(), 0);
    }

    private static boolean isSingleAt(ItemStack stack, net.minecraft.world.item.Item item, int count) {
        return stack.is(item) && stack.getCount() == count;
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
