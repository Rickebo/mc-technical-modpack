package dev.rickebo.mobutils;

import java.io.IOException;
import java.net.ServerSocket;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerContext;
import net.minecraft.commands.ParseContext;
import net.minecraft.commands.SuggestionBox;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.EnchantmentInstance;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.trading.ItemCost;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.client.gui.screens.inventory.MerchantScreen;
import net.minecraft.network.chat.Component;

/** End-to-end client selection and permission-checked offers against a dedicated test server. */
public final class VillagerTradeGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestDedicatedServerContext server = context.worldBuilder().createServer(dedicatedServerProperties());
             TestDedicatedServerConnection connection = server.connect()) {
            connection.waitForChunksDownload();
            server.runCommand("gamemode survival @a");

            AtomicInteger entityId = new AtomicInteger();
            AtomicReference<java.util.UUID> entityUuid = new AtomicReference<>();
            AtomicReference<MerchantOffer> unrelatedOffer = new AtomicReference<>();
            server.runOnServer(game -> {
                ServerPlayer player = connection.getServerPlayer();
                player.setPos(0.5, player.getY(), 0.5);
                player.setYRot(0);
                player.setXRot(0);

                Villager villager = (Villager) BuiltInRegistries.ENTITY_TYPE
                        .get(Identifier.fromNamespaceAndPath("minecraft", "villager"))
                        .orElseThrow().value()
                        .create(player.level(), EntitySpawnReason.COMMAND);
                if (villager == null) throw new AssertionError("Could not create test villager");
                villager.setNoAi(true);
                villager.setNoGravity(true);
                villager.setPos(player.getX(), player.getY(), player.getZ() + 5);

                Holder<Enchantment> featherFalling = player.registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
                        .getOrThrow(Enchantments.FEATHER_FALLING);
                MerchantOffer unrelated = new MerchantOffer(new ItemCost(Items.WHEAT, 2),
                        new ItemStack(Items.BREAD), 5, 3, 0.1f);
                MerchantOffer mismatchedTarget = new MerchantOffer(new ItemCost(Items.DIAMOND), Optional.empty(),
                        EnchantmentHelper.createBook(new EnchantmentInstance(featherFalling, 4)),
                        1, 7, 9, 0.4f, 5);
                mismatchedTarget.setSpecialPriceDiff(-2);
                MerchantOffers offers = new MerchantOffers();
                offers.add(unrelated);
                offers.add(mismatchedTarget);
                villager.setOffers(offers);
                player.level().addFreshEntity(villager);

                entityId.set(villager.getId());
                entityUuid.set(villager.getUUID());
                unrelatedOffer.set(unrelated);
            });
            connection.waitForClientboundPackets();
            context.waitFor(mc -> mc.level.getEntity(entityId.get()) instanceof Villager, 300);

            context.runOnClient(mc -> {
                var target = mc.level.getEntity(entityId.get());
                mc.player.setPos(target.getX(), target.getY(), target.getZ() - 5);
                mc.player.setYRot(0);
                mc.player.setXRot(0);
                mc.hitResult = null; // Selection must use the documented six-block ray, not vanilla reach.
                var packetListener = mc.player.connection;
                var suggestions = packetListener.getSuggestionsProvider();
                var commands = packetListener.commandSuggestions();
                if (commands.verifyCommand("mobutils select", suggestions, suggestions)
                                != SuggestionBox.CommandCheckResult.NO_ISSUES
                        || commands.verifyCommand("mobutils clear", suggestions, suggestions)
                                != SuggestionBox.CommandCheckResult.NO_ISSUES)
                    throw new AssertionError("Server command tree omits selection commands");
                mc.player.connection.sendCommand("mobutils select");
            });
            connection.waitForServerboundPackets();
            context.waitFor(mc -> entityUuid.get().equals(MobUtilsClient.selectedVillagerForTest()), 300);
            context.runOnClient(mc -> {
                var selected = mc.level.getEntity(entityId.get());
                if (!MobUtilsClient.isSelected(selected) || !selected.isCurrentlyGlowing() || selected.hasGlowingTag())
                    throw new AssertionError("Selected villager did not receive a local-only glowing outline");
            });

            context.runOnClient(mc -> mc.gui.toastManager().clear());
            context.waitTicks(2);
            context.takeScreenshot("mob-utils-selected-villager");
            AtomicBoolean consoleTradeCompleted = new AtomicBoolean();
            AtomicInteger consoleTradeResult = new AtomicInteger(-1);
            server.runOnServer(game -> {
                var villager = (Villager) connection.getServerPlayer().level().getEntity(entityId.get());
                MerchantOffers offersBefore = villager.getOffers();
                MerchantOffer firstOffer = offersBefore.get(0);
                MerchantOffer secondOffer = offersBefore.get(1);
                var commands = game.getCommands();
                var source = game.createCommandSourceStack().withPermission(PermissionSet.ALL_PERMISSIONS);
                for (String command : new String[] {"mobutils select", "mobutils clear",
                        "mobutils trade minecraft:feather_falling 4"}) {
                    if (commands.parseBox().parse(command, ParseContext.of(source)).isEmpty())
                        throw new AssertionError("Non-player source could not discover command: " + command);
                }
                var tradeSource = game.createCommandSourceStack().withPermission(PermissionSet.ALL_PERMISSIONS)
                        .withCallback((success, result) -> {
                            consoleTradeCompleted.set(true);
                            consoleTradeResult.set(result);
                        });
                commands.performPrefixedCommand(source, "mobutils select");
                commands.performPrefixedCommand(source, "mobutils clear");
                commands.performPrefixedCommand(tradeSource, "mobutils trade minecraft:feather_falling 4");
                if (!consoleTradeCompleted.get() || consoleTradeResult.get() != 0
                        || villager.getOffers().size() != 2 || villager.getOffers().get(0) != firstOffer
                        || villager.getOffers().get(1) != secondOffer)
                    throw new AssertionError("A non-player source changed villager offers or executed trade assignment");
            });
            AtomicBoolean deniedCommandCompleted = new AtomicBoolean();
            AtomicInteger deniedResult = new AtomicInteger(-1);
            server.runOnServer(game -> {
                Villager villager = (Villager) connection.getServerPlayer().level().getEntity(entityId.get());
                MerchantOffer firstOffer = villager.getOffers().get(0);
                MerchantOffer secondOffer = villager.getOffers().get(1);
                var source = connection.getServerPlayer().createCommandSourceStack()
                        .withPermission(PermissionSet.NO_PERMISSIONS)
                        .withCallback((success, result) -> {
                            deniedCommandCompleted.set(true);
                            deniedResult.set(result);
                        });
                game.getCommands().performPrefixedCommand(source, "mobutils trade minecraft:feather_falling 4");
                if (!deniedCommandCompleted.get() || deniedResult.get() != 0 || villager.getOffers().size() != 2)
                    throw new AssertionError("A non-operator changed villager offers");
                if (villager.getOffers().get(0) != firstOffer || villager.getOffers().get(1) != secondOffer)
                    throw new AssertionError("A non-operator changed existing villager offer objects");
            });

            server.runOnServer(game -> {
                var player = connection.getServerPlayer();
                var villager = (Villager) player.level().getEntity(entityId.get());
                villager.setVillagerData(villager.getVillagerData().withLevel(3));
                villager.setVillagerXp(137);
                villager.setTradingPlayer(player);
                villager.openTradingScreen(player, Component.literal("Selected villager"), 3);
            });
            connection.waitForClientboundPackets();
            context.waitForScreen(MerchantScreen.class);
            AtomicReference<MerchantOffer> assignedOffer = new AtomicReference<>();
            server.runCommand("op @a");
            connection.waitForClientboundPackets();
            // Exercise normal chat dispatch, including Fabric's client-command hook.
            context.runOnClient(mc -> mc.player.connection.sendCommand("mobutils trade feather_falling 4"));
            connection.waitForServerboundPackets();
            server.runOnServer(game -> {
                Villager villager = (Villager) connection.getServerPlayer().level().getEntity(entityId.get());
                MerchantOffers offers = villager.getOffers();
                if (villager.getVillagerData().level() != 3 || villager.getVillagerXp() != 137)
                    throw new AssertionError("Assignment changed villager level/XP");
                if (offers.size() != 2 || offers.get(0) != unrelatedOffer.get())
                    throw new AssertionError("The unrelated offer was changed or duplicated");
                MerchantOffer assigned = offers.get(1);
                ItemStack book = assigned.getResult();
                int level = EnchantmentHelper.getEnchantmentsForCrafting(book)
                        .getLevel(connection.getServerPlayer().registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
                                .getOrThrow(Enchantments.FEATHER_FALLING));
                if (!book.is(Items.ENCHANTED_BOOK) || level != 4 || assigned.getBaseCostA().getCount() != 14
                        || !assigned.getBaseCostA().is(Items.EMERALD) || assigned.getUses() != 1
                        || assigned.getMaxUses() != 7 || assigned.getXp() != 9 || assigned.getDemand() != 5
                        || assigned.getSpecialPriceDiff() != -2 || assigned.getPriceMultiplier() != 0.4f)
                    throw new AssertionError("Feather Falling IV trade did not preserve the target offer state");
                assignedOffer.set(assigned);
            });
            connection.waitForClientboundPackets();
            context.runOnClient(mc -> {
                var menu = (MerchantMenu) mc.player.containerMenu;
                if (menu.getTraderLevel() != 3 || menu.getTraderXp() != 137)
                    throw new AssertionError("Trade refresh changed displayed level/XP: " + menu.getTraderLevel() + "/" + menu.getTraderXp());
            });
            context.runOnClient(mc -> mc.gui.toastManager().clear());
            context.waitTicks(2);
            context.takeScreenshot("mob-utils-assigned-trade");
            AtomicBoolean repeatedTradeCompleted = new AtomicBoolean();
            server.runOnServer(game -> {
                MerchantOffer previous = assignedOffer.get();
                previous.increaseUses();
                var source = connection.getServerPlayer().createCommandSourceStack()
                        .withPermission(PermissionSet.ALL_PERMISSIONS)
                        .withCallback((success, result) -> repeatedTradeCompleted.set(success));
                game.getCommands().performPrefixedCommand(source, "mobutils trade minecraft:feather_falling 4");
                Villager villager = (Villager) connection.getServerPlayer().level().getEntity(entityId.get());
                if (!repeatedTradeCompleted.get() || villager.getOffers().size() != 2 || villager.getOffers().get(1) != previous
                        || previous.getUses() != 2 || previous.getMaxUses() != 7)
                    throw new AssertionError("Repeating assignment duplicated or reset the trade");
            });
            context.runOnClient(mc -> mc.player.connection.sendCommand("mobutils clear"));
            connection.waitForServerboundPackets();
            context.waitFor(mc -> MobUtilsClient.selectedVillagerForTest() == null, 300);
        }
    }

    private static Properties dedicatedServerProperties() {
        try (ServerSocket socket = new ServerSocket(0)) {
            Properties properties = new Properties();
            properties.setProperty("server-port", Integer.toString(socket.getLocalPort()));
            return properties;
        } catch (IOException exception) {
            throw new AssertionError("Could not reserve a port for the dedicated game test server", exception);
        }
    }
}
