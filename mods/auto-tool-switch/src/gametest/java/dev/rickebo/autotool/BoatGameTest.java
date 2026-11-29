package dev.rickebo.autotool;

import com.mojang.blaze3d.platform.InputConstants;
import java.lang.reflect.Field;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicBoolean;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerContext;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BoatItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;

/** Exercises real mouse input and ordinary client/server boat placement and mounting. */
public final class BoatGameTest implements FabricClientGameTest {
    private static final BlockPos WATER = new BlockPos(0, 80, -2);
    private static final BlockPos WATER_SECOND = new BlockPos(10, 80, -2);
    private static final AtomicBoolean DENY_SERVER_BOAT_USE = new AtomicBoolean();
    private static final AtomicBoolean SERVER_DENIED_BOAT_USE = new AtomicBoolean();

    @Override public void runTest(ClientGameTestContext context) {
        ToolConfig oldConfig = AutoToolSwitch.INSTANCE.config;
        AutoSortState autoSort = AutoSortState.enableIfPresent(context);
        UseItemCallback.EVENT.register((usedBy, usedIn, hand) -> {
            if (!usedIn.isClientSide() && DENY_SERVER_BOAT_USE.get()
                    && usedBy.getItemInHand(hand).getItem() instanceof BoatItem) {
                SERVER_DENIED_BOAT_USE.set(true);
                var type = BuiltInRegistries.ENTITY_TYPE
                        .get(Identifier.fromNamespaceAndPath("minecraft", "oak_boat")).orElseThrow().value();
                AbstractBoat unrelated = (AbstractBoat) type.create(usedIn, EntitySpawnReason.COMMAND);
                if (unrelated != null) {
                    unrelated.setPos(0.5, 80.8, -1.8);
                    usedIn.addFreshEntity(unrelated);
                }
                return InteractionResult.FAIL;
            }
            return InteractionResult.PASS;
        });
        try (TestDedicatedServerContext server = context.worldBuilder().createServer();
             TestDedicatedServerConnection connection = server.connect()) {
            connection.waitForChunksDownload();
            server.runCommand("gamemode survival @a");
            server.runCommand("fill -4 79 -5 14 79 5 minecraft:bedrock");
            server.runCommand("tp @a 0.5 80 0.5");
            setupMainInventoryBoat(server, connection);
            context.runOnClient(mc -> {
                AutoToolSwitch.INSTANCE.config = new ToolConfig();
                AutoToolSwitch.INSTANCE.config.enabled = true;
                AutoToolSwitch.INSTANCE.config.autoBoat = true;
                AutoToolSwitch.INSTANCE.config.debug = true;
                AutoToolSwitch.INSTANCE.reset(false);
            });
            context.waitTicks(3);
            connection.waitForClientboundPackets();

            // A nearby old boat is deliberately present; the controller must board only its new boat.
            AtomicReference<UUID> existingBoatId = new AtomicReference<>();
            server.runOnServer(s -> {
                var level = connection.getServerLevel();
                for (int x = -1; x <= 4; x++) for (int z = -5; z <= -1; z++)
                    level.setBlock(new BlockPos(x, 80, z), Blocks.WATER.defaultBlockState(), 3);
                var type = BuiltInRegistries.ENTITY_TYPE
                        .get(Identifier.fromNamespaceAndPath("minecraft", "oak_boat")).orElseThrow().value();
                AbstractBoat boat = (AbstractBoat) type.create(level, EntitySpawnReason.COMMAND);
                if (boat == null) throw new AssertionError("Could not create the pre-existing boat fixture");
                boat.setPos(4.0, 80.0, -2.5);
                level.addFreshEntity(boat);
                existingBoatId.set(boat.getUUID());
            });
            connection.waitForClientboundPackets();

            // Hold right click long enough for vanilla repeat input. Exactly one new chest boat must appear.
            lookAt(context, WATER);
            context.runOnClient(mc -> {
                if (!mc.player.onGround() || Math.abs(mc.player.getY() - 80.0) > 0.1)
                    throw new AssertionError("boat fixture player is not standing on its platform: y="
                            + mc.player.getY() + " onGround=" + mc.player.onGround());
                BlockHitResult ray = AutoBoatController.waterHit(mc.player, mc.level);
                if (ray == null || !mc.level.getFluidState(ray.getBlockPos()).is(net.minecraft.tags.FluidTags.WATER))
                    throw new AssertionError("preflight ray did not hit water: "
                            + (ray == null ? "miss" : ray.getBlockPos() + " " + mc.level.getFluidState(ray.getBlockPos())));
            });
            context.getInput().holdMouse(InputConstants.MOUSE_BUTTON_RIGHT);
            context.waitTicks(20);
            AtomicReference<String> clientSnapshot = new AtomicReference<>();
            context.runOnClient(mc -> {
                if (!(mc.player.getVehicle() instanceof AbstractBoat)) {
                    try {
                        Field phase = AutoBoatController.class.getDeclaredField("phase");
                        phase.setAccessible(true);
                        Field callbacks = AutoBoatController.class.getDeclaredField("callbackCount");
                        callbacks.setAccessible(true);
                        clientSnapshot.set("phase=" + phase.get(AutoBoatController.INSTANCE)
                                + ", callbacks=" + callbacks.get(AutoBoatController.INSTANCE)
                                + ", selected=" + mc.player.getInventory().getSelectedSlot()
                                + ", held=" + mc.player.getMainHandItem()
                                + ", source=" + mc.player.getInventory().getItem(9)
                                + ", target=" + AutoBoatController.waterHit(mc.player, mc.level));
                    } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
                }
            });
            if (clientSnapshot.get() != null) {
                AtomicReference<String> serverSnapshot = new AtomicReference<>();
                server.runOnServer(s -> {
                    var player = connection.getServerPlayer();
                    serverSnapshot.set("selected=" + player.getInventory().getSelectedSlot()
                            + ", held=" + player.getMainHandItem() + ", source=" + player.getInventory().getItem(9)
                            + ", boats=" + connection.getServerLevel().getEntitiesOfClass(AbstractBoat.class,
                            new AABB(-20, 70, -20, 30, 90, 20), AbstractBoat::isAlive).size()
                            + ", vehicle=" + player.getVehicle());
                });
                throw new AssertionError("no boat after 20 ticks: client{" + clientSnapshot.get()
                        + "}, server{" + serverSnapshot.get() + "}");
            }
            context.waitFor(mc -> mc.player != null && mc.player.getVehicle() instanceof AbstractBoat, 100);
            context.waitFor(mc -> mc.player.getInventory().getItem(0).is(Items.SPRUCE_PLANKS)
                    && mc.player.getInventory().getItem(0).getCount() == 7
                    && mc.player.getInventory().getItem(9).isEmpty(), 100);
            connection.waitForServerboundPackets();
            server.runOnServer(s -> {
                var player = connection.getServerPlayer();
                if (!(player.getVehicle() instanceof AbstractBoat boat)) throw new AssertionError("server did not mount the player");
                if (boat.getUUID().equals(existingBoatId.get())) throw new AssertionError("Auto Boat selected an existing boat");
                if (!boat.getPickResult().is(Items.OAK_CHEST_BOAT)) throw new AssertionError("main-inventory chest boat variant was lost");
                if (!player.getInventory().getItem(0).is(Items.SPRUCE_PLANKS)
                        || player.getInventory().getItem(0).getCount() != 7
                        || !Component.literal("keep this held stack").equals(player.getInventory().getItem(0).getCustomName()))
                    throw new AssertionError("held item or its components were not restored");
                if (!player.getInventory().getItem(9).isEmpty()) throw new AssertionError("used boat slot was not restored");
                if (!player.getInventory().getItem(10).is(Items.DIAMOND_PICKAXE)
                        || !player.getInventory().getItem(11).is(Items.APPLE))
                    throw new AssertionError("other main-inventory items moved during the borrowed swap");
                long nearby = connection.getServerLevel().getEntitiesOfClass(AbstractBoat.class,
                        new AABB(-2, 78, -7, 7, 84, 2), AbstractBoat::isAlive).size();
                if (nearby != 2) throw new AssertionError("held right click placed more than one boat: " + nearby);
            });
            context.getInput().releaseMouse(InputConstants.MOUSE_BUTTON_RIGHT);
            context.waitTicks(3);
            context.runOnClient(mc -> {
                try {
                    Field handled = AutoBoatController.class.getDeclaredField("handledThisPress");
                    handled.setAccessible(true);
                    if (mc.options.keyUse.isDown() || handled.getBoolean(AutoBoatController.INSTANCE))
                        throw new AssertionError("held-click debounce did not reset after button release");
                } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
            });

            // A hotbar boat is preferred over another boat in the main inventory.
            server.runOnServer(s -> {
                var player = connection.getServerPlayer();
                player.stopRiding();
                player.getInventory().clearContent();
                var held = new ItemStack(Items.DIAMOND_PICKAXE);
                held.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, Component.literal("hotbar holder"));
                player.getInventory().setItem(0, held);
                player.getInventory().setItem(2, new ItemStack(Items.OAK_BOAT));
                player.getInventory().setItem(9, new ItemStack(Items.BAMBOO_CHEST_RAFT));
                player.getInventory().setSelectedSlot(0);
                connection.getServerLevel().setBlock(WATER_SECOND, Blocks.WATER.defaultBlockState(), 3);
                player.inventoryMenu.broadcastChanges();
            });
            server.runCommand("tp @a 10.5 80 0.5");
            connection.waitForClientboundPackets();
            context.waitTicks(2);
            lookAt(context, WATER_SECOND);
            context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
            context.waitFor(mc -> mc.player != null && mc.player.getVehicle() instanceof AbstractBoat boat
                    && boat.getPickResult().is(Items.OAK_BOAT), 100);
            context.waitFor(mc -> mc.player.getInventory().getSelectedSlot() == 0, 100);
            connection.waitForServerboundPackets();
            server.runOnServer(s -> {
                var player = connection.getServerPlayer();
                if (!(player.getVehicle() instanceof AbstractBoat boat) || !boat.getPickResult().is(Items.OAK_BOAT))
                    throw new AssertionError("hotbar boat was not placed and boarded");
                if (player.getInventory().getSelectedSlot() != 0
                        || !player.getInventory().getItem(0).is(Items.DIAMOND_PICKAXE))
                    throw new AssertionError("original hotbar selection was not restored");
                if (!player.getInventory().getItem(9).is(Items.BAMBOO_CHEST_RAFT))
                    throw new AssertionError("main-inventory boat was used despite a hotbar boat");
            });
            context.getInput().releaseMouse(InputConstants.MOUSE_BUTTON_RIGHT);

            testNoBoatAndObstruction(context, server, connection);
            testDeniedPlacementDoesNotHijack(context, server, connection);
            testCreativeModeDoesNotIntercept(context, server, connection);
            testMissingInventorySyncReleasesController(context);
        } catch (Exception e) {
            throw new AssertionError("Auto Boat game test failed", e);
        } finally {
            autoSort.restore(context);
            context.runOnClient(mc -> {
                AutoBoatController.INSTANCE.cancel(false);
                AutoToolSwitch.INSTANCE.config = oldConfig;
                GuiSettings.refresh();
            });
        }
    }

    private static void testDeniedPlacementDoesNotHijack(ClientGameTestContext context,
                                                           TestDedicatedServerContext server,
                                                           TestDedicatedServerConnection connection) {
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            player.stopRiding();
            player.getInventory().clearContent();
            player.getInventory().setItem(0, new ItemStack(Items.DIAMOND_PICKAXE));
            player.getInventory().setItem(2, new ItemStack(Items.OAK_BOAT));
            player.getInventory().setSelectedSlot(0);
            var level = connection.getServerLevel();
            for (int x = -1; x <= 14; x++) for (int z = -5; z <= -1; z++)
                level.setBlock(new BlockPos(x, 80, z), Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(WATER, Blocks.WATER.defaultBlockState(), 3);
            player.inventoryMenu.broadcastChanges();
        });
        server.runCommand("tp @a 0.5 80 0.5");
        connection.waitForClientboundPackets();
        context.waitTicks(2);
        lookAt(context, WATER);
        SERVER_DENIED_BOAT_USE.set(false);
        DENY_SERVER_BOAT_USE.set(true);
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
        context.waitFor(mc -> SERVER_DENIED_BOAT_USE.get(), 100);
        connection.waitForClientboundPackets();
        context.waitFor(mc -> mc.player != null && mc.player.getVehicle() == null
                && "IDLE".equals(getControllerField("phase").toString()), 100);
        context.getInput().releaseMouse(InputConstants.MOUSE_BUTTON_RIGHT);
        DENY_SERVER_BOAT_USE.set(false);
        connection.waitForServerboundPackets();
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            if (player.getVehicle() != null) throw new AssertionError("denied placement boarded an unrelated boat");
            if (!player.getInventory().getItem(0).is(Items.DIAMOND_PICKAXE)
                    || !player.getInventory().getItem(2).is(Items.OAK_BOAT))
                throw new AssertionError("denied placement changed the inventory");
            long nearby = connection.getServerLevel().getEntitiesOfClass(AbstractBoat.class,
                    new AABB(-2, 78, -7, 3, 84, 2), boat -> boat.isAlive() && boat.getPickResult().is(Items.OAK_BOAT)).size();
            if (nearby != 1) throw new AssertionError("the unrelated fixture boat was changed or duplicated: " + nearby);
        });
    }

    private static void setupMainInventoryBoat(TestDedicatedServerContext server, TestDedicatedServerConnection connection) {
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            var held = new ItemStack(Items.SPRUCE_PLANKS, 7);
            held.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, Component.literal("keep this held stack"));
            player.getInventory().clearContent();
            player.getInventory().setItem(0, held);
            var chestBoat = new ItemStack(Items.OAK_CHEST_BOAT);
            chestBoat.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, Component.literal("borrowed variant"));
            player.getInventory().setItem(9, chestBoat);
            player.getInventory().setItem(10, new ItemStack(Items.DIAMOND_PICKAXE));
            player.getInventory().setItem(11, new ItemStack(Items.APPLE));
            player.getInventory().setSelectedSlot(0);
            player.inventoryMenu.broadcastChanges();
        });
    }

    private static void testNoBoatAndObstruction(ClientGameTestContext context,
                                                  TestDedicatedServerContext server,
                                                  TestDedicatedServerConnection connection) {
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            player.stopRiding();
            player.getInventory().clearContent();
            player.getInventory().setItem(0, new ItemStack(Items.DIAMOND_PICKAXE));
            player.getInventory().setItem(2, new ItemStack(Items.OAK_BOAT));
            player.getInventory().setSelectedSlot(0);
            for (int x = -1; x <= 14; x++) for (int z = -5; z <= -1; z++)
                connection.getServerLevel().setBlock(new BlockPos(x, 80, z), Blocks.AIR.defaultBlockState(), 3);
            connection.getServerLevel().setBlock(WATER, Blocks.WATER.defaultBlockState(), 3);
            connection.getServerLevel().setBlock(WATER.offset(0, 0, 1), Blocks.STONE.defaultBlockState(), 3);
            player.inventoryMenu.broadcastChanges();
        });
        server.runCommand("tp @a 0.5 80 0.5");
        connection.waitForClientboundPackets();
        context.waitTicks(2);
        long boatsBefore = serverBoatCount(server, connection);
        lookAt(context, WATER);
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
        context.waitTicks(2);
        context.getInput().releaseMouse(InputConstants.MOUSE_BUTTON_RIGHT);
        connection.waitForServerboundPackets();
        if (serverBoatCount(server, connection) != boatsBefore)
            throw new AssertionError("solid block obstruction still triggered Auto Boat");
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            if (!player.getInventory().getItem(2).is(Items.OAK_BOAT)
                    || !player.getInventory().getItem(0).is(Items.DIAMOND_PICKAXE))
                throw new AssertionError("blocked placement changed the inventory");
            player.getInventory().clearContent();
            player.getInventory().setItem(0, new ItemStack(Items.APPLE, 4));
            player.getInventory().setSelectedSlot(0);
            connection.getServerLevel().setBlock(WATER.offset(0, 0, 1), Blocks.AIR.defaultBlockState(), 3);
            player.inventoryMenu.broadcastChanges();
        });
        connection.waitForClientboundPackets();
        context.waitTicks(2);
        boatsBefore = serverBoatCount(server, connection);
        lookAt(context, WATER);
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
        context.waitTicks(2);
        context.getInput().releaseMouse(InputConstants.MOUSE_BUTTON_RIGHT);
        connection.waitForServerboundPackets();
        if (serverBoatCount(server, connection) != boatsBefore)
            throw new AssertionError("Auto Boat fabricated a boat when none was available");
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            if (!player.getInventory().getItem(0).is(Items.APPLE)
                    || player.getInventory().getItem(0).getCount() != 4)
                throw new AssertionError("no-boat click changed the held item");
        });
    }

    private static long serverBoatCount(TestDedicatedServerContext server, TestDedicatedServerConnection connection) {
        var count = new long[1];
        server.runOnServer(s -> count[0] = connection.getServerLevel().getEntitiesOfClass(AbstractBoat.class,
                new AABB(-20, 70, -20, 30, 90, 20), AbstractBoat::isAlive).size());
        return count[0];
    }

    private static void testMissingInventorySyncReleasesController(ClientGameTestContext context) {
        for (String waitingPhase : new String[]{"WAIT_SWAP_SYNC", "WAIT_RESTORE_SYNC", "WAIT_USE_SYNC"}) {
            context.runOnClient(mc -> {
                setControllerField("player", mc.player);
                setControllerField("level", mc.level);
                setControllerField("phase", Enum.valueOf((Class) fieldType("phase"), waitingPhase));
                setControllerField("age", 100);
                setControllerField("syncRetries", 3);
            });
            context.waitTicks(1);
            context.runOnClient(mc -> {
                Object phase = getControllerField("phase");
                if (!"IDLE".equals(phase.toString()))
                    throw new AssertionError("no-sync timeout left Auto Boat stuck in " + phase);
            });
        }
    }

    private static void testCreativeModeDoesNotIntercept(ClientGameTestContext context,
                                                            TestDedicatedServerContext server,
                                                            TestDedicatedServerConnection connection) {
        server.runCommand("gamemode creative @a");
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            player.getInventory().clearContent();
            player.getInventory().setItem(0, new ItemStack(Items.DIAMOND_PICKAXE));
            player.getInventory().setItem(2, new ItemStack(Items.OAK_BOAT));
            player.getInventory().setSelectedSlot(0);
            connection.getServerLevel().setBlock(WATER, Blocks.WATER.defaultBlockState(), 3);
            player.inventoryMenu.broadcastChanges();
        });
        server.runCommand("tp @a 0.5 80 0.5");
        connection.waitForClientboundPackets();
        context.waitTicks(2);
        long boatsBefore = serverBoatCount(server, connection);
        lookAt(context, WATER);
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
        context.waitTicks(3);
        context.getInput().releaseMouse(InputConstants.MOUSE_BUTTON_RIGHT);
        connection.waitForServerboundPackets();
        if (serverBoatCount(server, connection) != boatsBefore)
            throw new AssertionError("Auto Boat intercepted creative-mode use");
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            if (player.getInventory().getSelectedSlot() != 0
                    || !player.getInventory().getItem(0).is(Items.DIAMOND_PICKAXE)
                    || !player.getInventory().getItem(2).is(Items.OAK_BOAT))
                throw new AssertionError("creative-mode click changed the inventory");
        });
        server.runCommand("gamemode survival @a");
    }

    private static Class<?> fieldType(String name) {
        try { return AutoBoatController.class.getDeclaredField(name).getType(); }
        catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    private static void setControllerField(String name, Object value) {
        try {
            Field field = AutoBoatController.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(AutoBoatController.INSTANCE, value);
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    private static Object getControllerField(String name) {
        try {
            Field field = AutoBoatController.class.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(AutoBoatController.INSTANCE);
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    private static void lookAt(ClientGameTestContext context, BlockPos pos) {
        context.runOnClient(mc -> mc.player.lookAt(
                net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES,
                net.minecraft.world.phys.Vec3.atCenterOf(pos)));
    }

    private static final class AutoSortState {
        private final Object config;
        private final boolean oldEnabled;
        private final int oldDebounce;
        private AutoSortState(Object config, boolean oldEnabled, int oldDebounce) {
            this.config = config;
            this.oldEnabled = oldEnabled;
            this.oldDebounce = oldDebounce;
        }
        static AutoSortState enableIfPresent(ClientGameTestContext context) {
            if (!FabricLoader.getInstance().isModLoaded("inventory_tools")) return new AutoSortState(null, false, 0);
            AtomicReference<AutoSortState> state = new AtomicReference<>();
            context.runOnClient(mc -> {
                try {
                    Class<?> type = Class.forName("dev.rickebo.inventorytools.InventoryTools");
                    Object instance = type.getField("INSTANCE").get(null);
                    Field configField = type.getField("config");
                    Object config = configField.get(instance);
                    Field enabled = config.getClass().getField("autoSort");
                    Field debounce = config.getClass().getField("debounceTicks");
                    state.set(new AutoSortState(config, enabled.getBoolean(config), debounce.getInt(config)));
                    enabled.setBoolean(config, true);
                    debounce.setInt(config, 1);
                    type.getMethod("resetAutoSortObservation").invoke(instance);
                } catch (ReflectiveOperationException e) {
                    throw new AssertionError("Unable to enable Inventory Tools autosort for the interop test", e);
                }
            });
            return state.get();
        }
        void restore(ClientGameTestContext context) {
            if (config == null) return;
            context.runOnClient(mc -> {
                try {
                    config.getClass().getField("autoSort").setBoolean(config, oldEnabled);
                    config.getClass().getField("debounceTicks").setInt(config, oldDebounce);
                    Class<?> type = Class.forName("dev.rickebo.inventorytools.InventoryTools");
                    type.getMethod("resetAutoSortObservation").invoke(type.getField("INSTANCE").get(null));
                } catch (ReflectiveOperationException e) {
                    throw new AssertionError("Unable to restore Inventory Tools autosort test setting", e);
                }
            });
        }
    }
}
