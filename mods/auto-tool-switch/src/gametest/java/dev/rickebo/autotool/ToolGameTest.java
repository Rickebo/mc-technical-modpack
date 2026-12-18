package dev.rickebo.autotool;

import java.util.ArrayList;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerConnection;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;

/** Runs a real client against an independent dedicated test server. No server mod entrypoint. */
public final class ToolGameTest implements FabricClientGameTest {
    private static final BlockPos TARGET = new BlockPos(0, 82, -2);

    @Override public void runTest(ClientGameTestContext context) {
        try (var server = context.worldBuilder().createServer(); var connection = server.connect()) {
            connection.waitForChunksDownload();
            server.runCommand("gamemode survival @a");
            server.runCommand("fill -4 80 -4 4 80 4 minecraft:bedrock");
            server.runCommand("tp @a 0.5 81 0.5");
            context.waitTicks(10);

            server.runOnServer(s -> {
                var p = connection.getServerPlayer();
                var level = connection.getServerLevel();
                var silk = new ItemStack(Items.DIAMOND_PICKAXE);
                silk.enchant(s.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.SILK_TOUCH), 1);
                if (!Block.getDrops(Blocks.GLASS.defaultBlockState(), level, TARGET, null, p, ItemStack.EMPTY).isEmpty())
                    throw new AssertionError("plain glass unexpectedly drops an item");
                var glass = Block.getDrops(Blocks.GLASS.defaultBlockState(), level, TARGET, null, p, silk);
                if (glass.size() != 1 || !glass.getFirst().is(Items.GLASS)) throw new AssertionError("Silk glass drop mismatch");
                for (var block : new Block[]{Blocks.OAK_LEAVES, Blocks.COBWEB}) {
                    var silkDrops = Block.getDrops(block.defaultBlockState(), level, TARGET, null, p, silk);
                    var shearsDrops = Block.getDrops(block.defaultBlockState(), level, TARGET, null, p, new ItemStack(Items.SHEARS));
                    if (silkDrops.size() != 1 || shearsDrops.size() != 1 ||
                            !ItemStack.isSameItemSameComponents(silkDrops.getFirst(), shearsDrops.getFirst()) ||
                            silkDrops.getFirst().getCount() != shearsDrops.getFirst().getCount())
                        throw new AssertionError("Silk/shears equivalence disagrees with actual loot for " + block);
                }
            });

            verifyToolTypePreferences(context, server, connection);
            verifyDropOverrides(context, server, connection);

            setup(context, server, connection, Blocks.DIRT.defaultBlockState(),
                    new ItemStack(Items.DIAMOND_PICKAXE), new ItemStack(Items.DIAMOND_AXE));
            assertChoice(context, 2, "ineffective tools must lose to an actual empty slot");

            setup(context, server, connection, Blocks.STONE.defaultBlockState(),
                    new ItemStack(Items.NETHERITE_PICKAXE), new ItemStack(Items.GOLDEN_PICKAXE));
            assertChoice(context, 1, "gold wins on harvest-compatible stone");

            setup(context, server, connection, Blocks.DIAMOND_ORE.defaultBlockState(),
                    new ItemStack(Items.IRON_PICKAXE), new ItemStack(Items.GOLDEN_PICKAXE));
            assertChoice(context, 0, "fast gold cannot sacrifice diamond ore drops");

            setup(context, server, connection, Blocks.STONE.defaultBlockState(),
                    new ItemStack(Items.DIAMOND_PICKAXE), new ItemStack(Items.NETHERITE_PICKAXE));
            server.runOnServer(s -> {
                var p = connection.getServerPlayer();
                for (int slot = 0; slot < 2; slot++) p.getInventory().getItem(slot).enchant(
                        s.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.EFFICIENCY), 5);
                p.inventoryMenu.broadcastChanges();
            });
            connection.waitForClientboundPackets();
            context.waitTicks(5);
            assertChoice(context, 0, "equal break ticks keep selected tool");

            setup(context, server, connection, Blocks.GLASS.defaultBlockState(),
                    new ItemStack(Items.DIAMOND_PICKAXE), new ItemStack(Items.NETHERITE_PICKAXE));
            server.runOnServer(s -> {
                var p = connection.getServerPlayer();
                p.getInventory().getItem(0).enchant(s.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.SILK_TOUCH), 1);
                p.inventoryMenu.broadcastChanges();
            });
            connection.waitForClientboundPackets();
            context.waitTicks(3);
            assertChoice(context, 0, "Silk Touch glass drops are preserved");
            context.runOnClient(mc -> {
                var intent = DropProfiles.Intent.from(mc.player, mc.player.getMainHandItem());
                if (DropProfiles.compatible(mc.player, Blocks.SPAWNER.defaultBlockState(), intent, mc.player.getInventory().getItem(1)))
                    throw new AssertionError("spawner experience intent was discarded");
                if (DropProfiles.compatible(mc.player, Blocks.SUSPICIOUS_SAND.defaultBlockState(), intent, mc.player.getMainHandItem()))
                    throw new AssertionError("archaeology block should retain manual control");
            });

            setup(context, server, connection, Blocks.DIAMOND_ORE.defaultBlockState(),
                    new ItemStack(Items.DIAMOND_PICKAXE), new ItemStack(Items.NETHERITE_PICKAXE));
            server.runOnServer(s -> {
                var p = connection.getServerPlayer();
                var fortune = s.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.FORTUNE);
                p.getInventory().getItem(0).enchant(fortune, 3);
                p.getInventory().getItem(1).enchant(fortune, 2);
                p.inventoryMenu.broadcastChanges();
            });
            connection.waitForClientboundPackets();
            context.waitTicks(3);
            assertChoice(context, 0, "Fortune III must not silently downgrade to II");

            setup(context, server, connection, Blocks.DIRT.defaultBlockState(),
                    new ItemStack(Items.DIAMOND_SHOVEL), new ItemStack(Items.STONE_SHOVEL));
            server.runOnServer(s -> {
                var p = connection.getServerPlayer();
                var tool = p.getInventory().getItem(0);
                tool.setDamageValue(tool.getMaxDamage() - 2);
                p.inventoryMenu.broadcastChanges();
            });
            connection.waitForClientboundPackets();
            context.waitTicks(3);
            assertChoice(context, 1, "near-broken fastest tool must be protected");

            var full = new ItemStack[9];
            for (int i = 0; i < 9; i++) full[i] = new ItemStack(Items.DIAMOND_PICKAXE);
            setup(context, server, connection, Blocks.DIRT.defaultBlockState(), full);
            server.runOnServer(s -> {
                connection.getServerPlayer().getInventory().setItem(9, new ItemStack(Items.NETHERITE_SHOVEL));
                connection.getServerPlayer().inventoryMenu.broadcastChanges();
            });
            connection.waitForClientboundPackets();
            assertChoice(context, 0, "no virtual empty slot or main-inventory tool");

            // A full hotbar can still contain a non-wearing hand-equivalent item.
            full[8] = new ItemStack(Items.COBBLESTONE, 64);
            setup(context, server, connection, Blocks.DIRT.defaultBlockState(), full);
            assertChoice(context, 8, "full hotbar should use a non-durable stack as the hand");

            // Latch Silk intent even while temporarily selecting an empty slot for dirt.
            setup(context, server, connection, Blocks.DIRT.defaultBlockState(), new ItemStack(Items.DIAMOND_PICKAXE));
            server.runOnServer(s -> {
                var p = connection.getServerPlayer();
                p.getInventory().getItem(0).enchant(s.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.SILK_TOUCH), 1);
                p.inventoryMenu.broadcastChanges();
                connection.getServerLevel().setBlock(TARGET.above(), Blocks.GLASS.defaultBlockState(), 3);
            });
            connection.waitForClientboundPackets();
            context.waitTicks(3);
            context.runOnClient(mc -> {
                AutoToolSwitch.INSTANCE.reset(false);
                AutoToolSwitch.INSTANCE.prepare(mc.player, TARGET);
                if (mc.player.getInventory().getSelectedSlot() != 1) throw new AssertionError("dirt should choose empty slot");
                AutoToolSwitch.INSTANCE.prepare(mc.player, TARGET.above());
                if (mc.player.getInventory().getSelectedSlot() != 0) throw new AssertionError("automatic empty selection erased Silk intent");
                AutoToolSwitch.INSTANCE.reset(false);
            });

            // Shears consume durability on a torch although hand breaks it just as quickly.
            setup(context, server, connection, Blocks.TORCH.defaultBlockState(), new ItemStack(Items.SHEARS));
            assertChoice(context, 1, "instant mining still accounts for shears wear");
            context.runOnClient(mc -> {
                AutoToolSwitch.INSTANCE.config = new ToolConfig();
                AutoToolSwitch.INSTANCE.reset(false);
                if (FabricLoader.getInstance().isModLoaded("distanthorizons")) {
                    // The harness runs a server in the client JVM. DH's client-only event
                    // listener casts its server world to ClientLevel. Test our real mining
                    // packet path in the standalone run; pack mode checks selection only.
                    AutoToolSwitch.INSTANCE.prepare(mc.player, TARGET);
                } else {
                    mc.gameMode.startDestroyBlock(TARGET, Direction.UP);
                }
                if (mc.player.getInventory().getSelectedSlot() != 1) throw new AssertionError("first click did not select empty slot");
            });
            connection.waitForServerboundPackets();
            if (!FabricLoader.getInstance().isModLoaded("distanthorizons")) {
                server.waitFor(s -> connection.getServerLevel().getBlockState(TARGET).isAir(), 200);
                server.runOnServer(s -> {
                    var p = connection.getServerPlayer();
                    if (p.getInventory().getItem(0).getDamageValue() != 0) throw new AssertionError("server used wrong tool and damaged shears");
                });
            }

            setup(context, server, connection, Blocks.DIRT.defaultBlockState(), new ItemStack(Items.DIAMOND_PICKAXE));
            // Deliberate selection wins during a real automatic-selection session.
            context.runOnClient(mc -> {
                AutoToolSwitch.INSTANCE.reset(false);
                AutoToolSwitch.INSTANCE.prepare(mc.player, TARGET);
                if (mc.player.getInventory().getSelectedSlot() != 1) throw new AssertionError("automatic session not established");
                mc.player.getInventory().setSelectedSlot(2);
                AutoToolSwitch.INSTANCE.prepare(mc.player, TARGET);
                AutoToolSwitch.INSTANCE.reset(true);
                if (mc.player.getInventory().getSelectedSlot() != 2) throw new AssertionError("manual selection was overridden");
                mc.player.getInventory().setSelectedSlot(0);
                AutoToolSwitch.INSTANCE.prepare(mc.player, TARGET);
                net.fabricmc.fabric.api.event.player.AttackEntityCallback.EVENT.invoker().interact(
                        mc.player, mc.level, net.minecraft.world.InteractionHand.MAIN_HAND, mc.player, null);
                if (mc.player.getInventory().getSelectedSlot() != 0) throw new AssertionError("combat did not restore manual selection");
                AutoToolSwitch.INSTANCE.prepare(mc.player, TARGET);
                AutoToolSwitch.INSTANCE.reset(true);
                if (mc.player.getInventory().getSelectedSlot() != 0) throw new AssertionError("original slot was not restored");

                AutoToolSwitch.INSTANCE.config.lockedSlots.add(1);
                AutoToolSwitch.INSTANCE.prepare(mc.player, TARGET);
                if (mc.player.getInventory().getSelectedSlot() != 0) throw new AssertionError("locked selection was replaced");
                AutoToolSwitch.INSTANCE.config.lockedSlots.clear();

                if (FabricLoader.getInstance().isModLoaded("tweakeroo")) {
                    try {
                    AutoToolSwitch.INSTANCE.reset(false);
                    Class<?> toggles = Class.forName("fi.dy.masa.tweakeroo.config.FeatureToggle");
                    Object toggle = toggles.getField("TWEAK_TOOL_SWITCH").get(null);
                    boolean old = (boolean) toggles.getMethod("getBooleanValue").invoke(toggle);
                    try {
                        toggles.getMethod("setBooleanValue", boolean.class).invoke(toggle, true);
                        AutoToolSwitch.INSTANCE.prepare(mc.player, TARGET);
                        if (mc.player.getInventory().getSelectedSlot() != 0) throw new AssertionError("Tweakeroo conflict was ignored");
                    } finally {
                        toggles.getMethod("setBooleanValue", boolean.class).invoke(toggle, old);
                    }
                    } catch (ReflectiveOperationException e) {
                        throw new AssertionError("Cannot exercise Tweakeroo compatibility", e);
                    }
                }
            });
            verifyFortuneLeaves(context, server, connection);
            if (!FabricLoader.getInstance().isModLoaded("distanthorizons"))
                verifyInstantDirtTransition(context, server, connection);
            verifyHeldMiningSelection(context, server, connection);
            org.slf4j.LoggerFactory.getLogger("auto-tool-switch-test").info(
                    FabricLoader.getInstance().isModLoaded("distanthorizons")
                    ? "Pack selection and Tweakeroo compatibility checks passed; mining packets covered by standalone run."
                    : "Standalone selection, actual loot, manual control, and server mining packet checks passed.");
        }
    }

    private static void verifyFortuneLeaves(ClientGameTestContext context,
                                            TestServerContext server, TestServerConnection connection) {
        setup(context, server, connection, persistentLeaves(Blocks.OAK_LEAVES),
                new ItemStack(Items.DIAMOND_PICKAXE), new ItemStack(Items.DIAMOND_SWORD), new ItemStack(Items.SHEARS));
        server.runOnServer(s -> {
            connection.getServerPlayer().getInventory().getItem(0).enchant(s.registryAccess()
                    .lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.FORTUNE), 3);
            connection.getServerPlayer().inventoryMenu.broadcastChanges();
        });
        connection.waitForClientboundPackets();
        context.waitTicks(3);
        context.runOnClient(mc -> {
            var controller = AutoToolSwitch.INSTANCE;
            controller.config = new ToolConfig();
            controller.reset(false);
            mc.player.getInventory().setSelectedSlot(0);
            controller.prepare(mc.player, TARGET);
            expectSlot(mc.player.getInventory().getSelectedSlot(), 1,
                    "default leaf behavior must choose the faster sword despite the held Fortune pick");
            if (!new com.google.gson.Gson().fromJson("{}", ToolConfig.class).ignoreFortuneOnLeaves)
                throw new AssertionError("Existing configs missing the leaf option must receive its enabled default");
            if (!GuiSettings.overrides().contains(GuiSettings.LEAF_FORTUNE))
                throw new AssertionError("Leaf behavior must be configurable in the Overrides GUI");
            GuiSettings.refresh();
            GuiSettings.LEAF_FORTUNE.setBooleanValue(false);
            if (controller.config.ignoreFortuneOnLeaves || ToolConfig.load().ignoreFortuneOnLeaves)
                throw new AssertionError("Leaf GUI opt-out did not apply and persist");
            controller.reset(false);
            mc.player.getInventory().setSelectedSlot(0);
            controller.prepare(mc.player, TARGET);
            expectSlot(mc.player.getInventory().getSelectedSlot(), 0, "leaf opt-out must preserve Fortune");
            GuiSettings.LEAF_FORTUNE.setBooleanValue(true);
            controller.config.fortuneOverrides.add("minecraft:oak_leaves");
            controller.reset(false);
            mc.player.getInventory().setSelectedSlot(0);
            controller.prepare(mc.player, TARGET);
            expectSlot(mc.player.getInventory().getSelectedSlot(), 0, "explicit leaf Fortune override must win");
            controller.config.fortuneOverrides.remove("minecraft:oak_leaves");
            controller.config.dropPreference = DropPreference.FORTUNE;
            controller.reset(false);
            mc.player.getInventory().setSelectedSlot(0);
            controller.prepare(mc.player, TARGET);
            expectSlot(mc.player.getInventory().getSelectedSlot(), 0, "global Fortune preference must remain deliberate");
            controller.config.dropPreference = DropPreference.DYNAMIC;
            controller.reset(false);
            mc.player.getInventory().setSelectedSlot(2);
            controller.prepare(mc.player, TARGET);
            expectSlot(mc.player.getInventory().getSelectedSlot(), 2, "held shears must retain leaf-block drops");
        });
        server.runOnServer(s -> {
            var pick = new ItemStack(Items.DIAMOND_PICKAXE);
            pick.enchant(s.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.SILK_TOUCH), 1);
            connection.getServerPlayer().getInventory().setItem(0, pick);
            connection.getServerPlayer().getInventory().setItem(2, ItemStack.EMPTY);
            connection.getServerPlayer().inventoryMenu.broadcastChanges();
        });
        connection.waitForClientboundPackets();
        context.runOnClient(mc -> {
            var controller = AutoToolSwitch.INSTANCE;
            controller.reset(false);
            mc.player.getInventory().setSelectedSlot(0);
            controller.prepare(mc.player, TARGET);
            expectSlot(mc.player.getInventory().getSelectedSlot(), 0, "Silk Touch leaf-block intent must survive the exception");
        });
        for (var leaves : new net.minecraft.world.level.block.Block[] {
                Blocks.PALE_OAK_LEAVES, Blocks.SPRUCE_LEAVES, Blocks.FLOWERING_AZALEA_LEAVES}) {
            server.runOnServer(s -> {
                var pick = new ItemStack(Items.DIAMOND_PICKAXE);
                pick.enchant(s.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.FORTUNE), 3);
                connection.getServerPlayer().getInventory().setItem(0, pick);
                connection.getServerPlayer().inventoryMenu.broadcastChanges();
                connection.getServerLevel().setBlock(TARGET, persistentLeaves(leaves), 3);
            });
            connection.waitForClientboundPackets();
            context.waitFor(mc -> mc.level.getBlockState(TARGET).is(leaves));
            context.runOnClient(mc -> {
                AutoToolSwitch.INSTANCE.reset(false);
                mc.player.getInventory().setSelectedSlot(0);
                AutoToolSwitch.INSTANCE.prepare(mc.player, TARGET);
                expectSlot(mc.player.getInventory().getSelectedSlot(), 1, "leaf exception must cover different leaf types");
            });
        }
        server.runOnServer(s -> {
            connection.getServerPlayer().getInventory().setItem(3, new ItemStack(Items.DIAMOND_HOE));
            connection.getServerPlayer().inventoryMenu.broadcastChanges();
        });
        connection.waitForClientboundPackets();
        context.runOnClient(mc -> {
            AutoToolSwitch.INSTANCE.reset(false);
            mc.player.getInventory().setSelectedSlot(0);
            AutoToolSwitch.INSTANCE.prepare(mc.player, TARGET);
            expectSlot(mc.player.getInventory().getSelectedSlot(), 3, "a faster hoe must outrank the sword for leaves");
            AutoToolSwitch.INSTANCE.reset(false);
        });
    }

    private static void verifyInstantDirtTransition(ClientGameTestContext context,
                                                    TestServerContext server,
                                                    TestServerConnection connection) {
        setup(context, server, connection, Blocks.STONE.defaultBlockState(),
                new ItemStack(Items.DIAMOND_PICKAXE), new ItemStack(Items.DIAMOND_SHOVEL));
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            player.getInventory().getItem(1).enchant(s.registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
                    .getOrThrow(Enchantments.EFFICIENCY), 5);
            player.getInventory().getItem(0).enchant(s.registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
                    .getOrThrow(Enchantments.EFFICIENCY), 5);
            connection.getServerLevel().setBlock(TARGET.above(), Blocks.DIRT.defaultBlockState(), 3);
            player.inventoryMenu.broadcastChanges();
        });
        connection.waitForClientboundPackets();
        context.waitFor(mc -> mc.level.getBlockState(TARGET.above()).is(Blocks.DIRT));
        context.waitTicks(3);
        context.runOnClient(mc -> {
            AutoToolSwitch.INSTANCE.reset(false);
            AutoToolSwitch.INSTANCE.config = new ToolConfig();
            mc.options.keyAttack.setDown(true);
            mc.player.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES,
                    net.minecraft.world.phys.Vec3.atCenterOf(TARGET));
            mc.gameMode.startDestroyBlock(TARGET, Direction.UP);
            var access = (dev.rickebo.autotool.mixin.GameModeAccess) mc.gameMode;
            if (!access.autotool$isDestroying()) throw new AssertionError("Stone should need continued mining");
            mc.gameMode.continueDestroyBlock(TARGET.above(), Direction.UP);
            expectSlot(mc.player.getInventory().getSelectedSlot(), 1, "instant dirt must choose the shovel");
            if (!mc.level.getBlockState(TARGET.above()).isAir())
                throw new AssertionError("Efficiency shovel should instantly break dirt; grounded=" + mc.player.onGround()
                        + " progress=" + mc.level.getBlockState(TARGET.above()).getDestroyProgress(mc.player, mc.level, TARGET.above()));
            if (!access.autotool$isDestroying() || !access.autotool$destroyBlockPos().equals(TARGET))
                throw new AssertionError("Fixture did not reproduce vanilla's cached stone target");
            mc.gameMode.continueDestroyBlock(TARGET, Direction.UP);
            expectSlot(mc.player.getInventory().getSelectedSlot(), 0,
                    "returning to cached stone after instant dirt must switch back to the pickaxe");
        });
        connection.waitForServerboundPackets();
        server.runOnServer(s -> {
            if (connection.getServerPlayer().getInventory().getSelectedSlot() != 0)
                throw new AssertionError("Server did not receive the pickaxe selection");
        });
        context.waitFor(mc -> mc.level.getBlockState(TARGET).isAir(), 100);
        connection.waitForServerboundPackets();
        server.waitFor(s -> connection.getServerLevel().getBlockState(TARGET).isAir(), 100);
        server.runOnServer(s -> {
            var inventory = connection.getServerPlayer().getInventory();
            if (inventory.getItem(0).getDamageValue() != 1 || inventory.getItem(1).getDamageValue() != 1)
                throw new AssertionError("Server must mine stone with the pickaxe and dirt with the shovel");
        });
        context.runOnClient(mc -> {
            mc.options.keyAttack.setDown(false);
            mc.gameMode.stopDestroyBlock();
            AutoToolSwitch.INSTANCE.reset(false);
        });
    }

    private static void verifyHeldMiningSelection(ClientGameTestContext context,
                                                   TestServerContext server,
                                                   TestServerConnection connection) {
        server.runOnServer(s -> {
            var player = connection.getServerPlayer();
            player.getInventory().clearContent();
            player.getInventory().setItem(0, new ItemStack(Items.APPLE));
            player.getInventory().setItem(1, new ItemStack(Items.DIAMOND_PICKAXE));
            player.getInventory().setItem(2, new ItemStack(Items.DIAMOND_SHOVEL));
            player.getInventory().setItem(3, new ItemStack(Items.TORCH));
            player.getInventory().setSelectedSlot(0);
            connection.getServerLevel().setBlock(TARGET, Blocks.STONE.defaultBlockState(), 3);
            connection.getServerLevel().setBlock(TARGET.above(), Blocks.GRAVEL.defaultBlockState(), 3);
            player.inventoryMenu.broadcastChanges();
        });
        connection.waitForClientboundPackets();
        context.waitTicks(2);
        context.runOnClient(mc -> {
            var controller = AutoToolSwitch.INSTANCE;
            controller.reset(false);
            controller.config = new ToolConfig();
            mc.player.getInventory().setSelectedSlot(0);
            mc.options.keyAttack.setDown(true);
            mc.hitResult = null;

            controller.prepare(mc.player, TARGET);
            expectSlot(mc.player.getInventory().getSelectedSlot(), 1, "mining should select the pick");

            // Vanilla can report a miss for a frame after one block breaks and before the next is hit.
            controller.tick(mc);
            expectSlot(mc.player.getInventory().getSelectedSlot(), 1,
                    "a held mining button and temporary miss must keep the current tool selected");

            controller.prepare(mc.player, TARGET.above());
            expectSlot(mc.player.getInventory().getSelectedSlot(), 2,
                    "held mining should choose a shovel for the next gravel block");

            mc.hitResult = null;
            controller.tick(mc);
            expectSlot(mc.player.getInventory().getSelectedSlot(), 2,
                    "the shovel must remain selected through the next temporary miss");
            mc.options.keyAttack.setDown(false);
            controller.tick(mc);
            expectSlot(mc.player.getInventory().getSelectedSlot(), 0,
                    "releasing left click should restore the original selection");

            // A deliberate user selection becomes the new restoration anchor during the hold.
            controller.prepare(mc.player, TARGET);
            expectSlot(mc.player.getInventory().getSelectedSlot(), 1, "a new held session should select the pick");
            mc.player.getInventory().setSelectedSlot(3);
            mc.options.keyAttack.setDown(true);
            controller.tick(mc);
            expectSlot(mc.player.getInventory().getSelectedSlot(), 3,
                    "manual hotbar selection during mining must be preserved");
            mc.options.keyAttack.setDown(false);
            controller.tick(mc);
            expectSlot(mc.player.getInventory().getSelectedSlot(), 3,
                    "release must not undo a deliberate hotbar change");
        });
    }

    private static void verifyDropOverrides(ClientGameTestContext context, TestServerContext server,
                                             TestServerConnection connection) {
        setup(context, server, connection, Blocks.DIAMOND_ORE.defaultBlockState(),
                new ItemStack(Items.DIAMOND_PICKAXE), new ItemStack(Items.DIAMOND_PICKAXE));
        server.runOnServer(s -> {
            var p = connection.getServerPlayer();
            var registry = s.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
            p.getInventory().getItem(0).enchant(registry.getOrThrow(Enchantments.FORTUNE), 3);
            p.getInventory().getItem(1).enchant(registry.getOrThrow(Enchantments.SILK_TOUCH), 1);
            connection.getServerLevel().setBlock(TARGET.above(), Blocks.STONE.defaultBlockState(), 3);
            p.inventoryMenu.broadcastChanges();
        });
        connection.waitForClientboundPackets();
        context.waitTicks(3);
        context.runOnClient(mc -> {
            var controller = AutoToolSwitch.INSTANCE;
            var previous = controller.config;
            controller.config = new ToolConfig();
            var config = controller.config;
            try {
                controller.reset(false);
                mc.player.getInventory().setSelectedSlot(1);
                controller.prepare(mc.player, TARGET);
                expectSlot(mc.player.getInventory().getSelectedSlot(), 0, "default ore override must Fortune diamond ore");
                controller.prepare(mc.player, TARGET.above());
                expectSlot(mc.player.getInventory().getSelectedSlot(), 1, "ore override must not replace remembered Silk on stone");
                config.silkOverrides.add("minecraft:diamond_ore");
                controller.reset(false);
                mc.player.getInventory().setSelectedSlot(0);
                controller.prepare(mc.player, TARGET);
                expectSlot(mc.player.getInventory().getSelectedSlot(), 1, "Silk exception must win over default Fortune ore entry");
                config.silkOverrides.clear();
                config.fortuneOverrides.clear();
                config.dropPreference = DropPreference.SILK_TOUCH;
                controller.reset(false);
                controller.prepare(mc.player, TARGET.above());
                expectSlot(mc.player.getInventory().getSelectedSlot(), 1, "global Silk mode must prefer Silk");
                config.dropPreference = DropPreference.FORTUNE;
                controller.reset(false);
                controller.prepare(mc.player, TARGET);
                expectSlot(mc.player.getInventory().getSelectedSlot(), 0, "global Fortune must prefer Fortune");
                config.dropPreference = DropPreference.DYNAMIC;
                controller.reset(false);
                mc.player.getInventory().setSelectedSlot(1);
                controller.prepare(mc.player, TARGET);
                expectSlot(mc.player.getInventory().getSelectedSlot(), 1, "Dynamic must preserve manual Silk without overrides");
                config.fortuneOverrides.add("minecraft:diamond_ore");
                config.lockedSlots.add(1);
                controller.reset(false);
                controller.prepare(mc.player, TARGET);
                expectSlot(mc.player.getInventory().getSelectedSlot(), 1, "unavailable Fortune must fall back to Dynamic");
            } finally {
                controller.reset(false);
                controller.config = previous;
            }
        });
    }

    private static void verifyToolTypePreferences(ClientGameTestContext context, TestServerContext server,
                                                   TestServerConnection connection) {
        setup(context, server, connection, Blocks.STONE.defaultBlockState(),
                new ItemStack(Items.DIAMOND_PICKAXE), new ItemStack(Items.DIAMOND_PICKAXE),
                new ItemStack(Items.DIAMOND_SHOVEL), new ItemStack(Items.DIAMOND_SHOVEL));
        server.runOnServer(s -> {
            var p = connection.getServerPlayer();
            var registry = s.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
            for (int i = 0; i < 4; i++) {
                p.getInventory().getItem(i).enchant(registry.getOrThrow(Enchantments.EFFICIENCY), 5);
                p.getInventory().getItem(i).enchant(registry.getOrThrow(Enchantments.UNBREAKING), 3);
            }
            p.getInventory().getItem(0).enchant(registry.getOrThrow(Enchantments.FORTUNE), 3);
            p.getInventory().getItem(1).enchant(registry.getOrThrow(Enchantments.SILK_TOUCH), 1);
            p.getInventory().getItem(3).enchant(registry.getOrThrow(Enchantments.SILK_TOUCH), 1);
            var outside = new ItemStack(Items.NETHERITE_PICKAXE);
            outside.enchant(registry.getOrThrow(Enchantments.EFFICIENCY), 5);
            outside.enchant(registry.getOrThrow(Enchantments.SILK_TOUCH), 1);
            p.getInventory().setItem(9, outside);
            connection.getServerLevel().setBlock(TARGET.above(), Blocks.GRAVEL.defaultBlockState(), 3);
            p.inventoryMenu.broadcastChanges();
        });
        connection.waitForClientboundPackets();
        context.waitTicks(3);
        context.runOnClient(mc -> {
            var controller = AutoToolSwitch.INSTANCE;
            controller.reset(false);
            mc.player.getInventory().setSelectedSlot(0);
            controller.prepare(mc.player, TARGET);
            expectSlot(mc.player.getInventory().getSelectedSlot(), 0, "equal-speed Silk must not override Fortune");
            controller.prepare(mc.player, TARGET.above());
            expectSlot(mc.player.getInventory().getSelectedSlot(), 2, "gravel must use the shovel's own drop preference");
            controller.prepare(mc.player, TARGET);
            expectSlot(mc.player.getInventory().getSelectedSlot(), 0, "returning to stone must remember Fortune pick preference");

            mc.player.getInventory().setSelectedSlot(1);
            controller.prepare(mc.player, TARGET);
            expectSlot(mc.player.getInventory().getSelectedSlot(), 1, "manual Silk choice must win on the current block");
            mc.player.getInventory().setSelectedSlot(0);
            controller.prepare(mc.player, TARGET);
            expectSlot(mc.player.getInventory().getSelectedSlot(), 0, "manual Fortune choice must not switch back");
            controller.prepare(mc.player, TARGET.above());
            expectSlot(mc.player.getInventory().getSelectedSlot(), 2, "manual choice must not disable later shovel switching");

            mc.player.getInventory().setSelectedSlot(3);
            controller.prepare(mc.player, TARGET.above());
            expectSlot(mc.player.getInventory().getSelectedSlot(), 3, "manual Silk shovel choice must win");
            controller.prepare(mc.player, TARGET);
            expectSlot(mc.player.getInventory().getSelectedSlot(), 0, "Silk shovel must not replace Fortune pick intent");
            controller.prepare(mc.player, TARGET.above());
            expectSlot(mc.player.getInventory().getSelectedSlot(), 3, "shovels must remember their own Silk preference");

            mc.player.getInventory().setSelectedSlot(2);
            controller.prepare(mc.player, TARGET);
            expectSlot(mc.player.getInventory().getSelectedSlot(), 0, "plain shovel must not erase Fortune pick intent");
            controller.prepare(mc.player, TARGET.above());
            expectSlot(mc.player.getInventory().getSelectedSlot(), 2, "plain shovel preference must replace prior Silk shovel preference");
            if (!mc.player.getInventory().getItem(9).is(Items.NETHERITE_PICKAXE))
                throw new AssertionError("main inventory tool was moved");
            controller.reset(true);
        });
    }

    private static void expectSlot(int actual, int expected, String message) {
        if (actual != expected) throw new AssertionError(message + ": expected " + expected + " got " + actual);
    }

    private static BlockState persistentLeaves(Block leaves) {
        return leaves.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true);
    }

    private static void setup(ClientGameTestContext context, TestServerContext server,
                              TestServerConnection connection, BlockState state, ItemStack... tools) {
        context.runOnClient(mc -> AutoToolSwitch.INSTANCE.reset(false));
        server.runOnServer(s -> {
            var p = connection.getServerPlayer();
            p.setGameMode(GameType.SURVIVAL);
            p.getInventory().clearContent();
            p.getInventory().setSelectedSlot(0);
            for (int slot = 0; slot < tools.length; slot++) p.getInventory().setItem(slot, tools[slot]);
            p.inventoryMenu.broadcastChanges();
            connection.getServerLevel().setBlock(TARGET, state, 3);
        });
        connection.waitForClientboundPackets();
        context.waitFor(mc -> mc.level != null && mc.level.getBlockState(TARGET).is(state.getBlock()));
        context.runOnClient(mc -> mc.player.getInventory().setSelectedSlot(0));
        context.waitTicks(3);
    }

    private static void assertChoice(ClientGameTestContext context, int expected, String label) {
        context.runOnClient(mc -> {
            var choices = new ArrayList<Selection.Candidate>();
            var state = mc.level.getBlockState(TARGET);
            var intent = DropProfiles.Intent.from(mc.player, mc.player.getMainHandItem());
            for (int slot = 0; slot < 9; slot++) choices.add(Mining.evaluate(mc.player, TARGET, state, intent, slot, 2));
            int actual = Selection.choose(choices, 0);
            if (actual != expected) throw new AssertionError(label + ": expected " + expected + " got " + actual + " " + choices);
        });
    }
}
