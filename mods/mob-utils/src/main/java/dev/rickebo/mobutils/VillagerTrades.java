package dev.rickebo.mobutils;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.EnchantmentInstance;
import net.minecraft.world.item.trading.ItemCost;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

final class VillagerTrades {
    private VillagerTrades() {}

    static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(literal("mobutils")
                .then(literal("select")
                        .executes(context -> VillagerSelection.selectAimed(context.getSource().getPlayerOrException())))
                .then(literal("clear")
                        .executes(context -> VillagerSelection.select(context.getSource().getPlayerOrException(), -1)))
                .then(literal("trade")
                .then(argument("enchantment", identifierArgument())
                        .then(argument("level", integerArgument(1, 255))
                                        .executes(context -> assign(context.getSource(),
                                                context.getArgument("enchantment", Identifier.class).toString(),
                                                integerValue(context, "level")))))));
    }

    @SuppressWarnings("unchecked")
    private static ArgumentType<Identifier> identifierArgument() {
        try {
            return (ArgumentType<Identifier>) Class.forName("net.minecraft.commands.arguments.IdentifierArgument")
                    .getMethod("id").invoke(null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Minecraft's identifier command argument is unavailable", e);
        }
    }

    @SuppressWarnings("unchecked")
    private static ArgumentType<Integer> integerArgument(int min, int max) {
        try {
            Class<?> argument = Class.forName("net.minecraft.commands.arguments.IntegerArgument");
            return (ArgumentType<Integer>) argument.getMethod("integer", int.class, int.class).invoke(null, min, max);
        } catch (ClassNotFoundException e) {
            return IntegerArgumentType.integer(min, max);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Minecraft's integer command argument is unavailable", e);
        }
    }

    private static int integerValue(CommandContext<?> context, String name) {
        try {
            Class<?> argument = Class.forName("net.minecraft.commands.arguments.IntegerArgument");
            return (int) argument.getMethod("getInteger", CommandContext.class, String.class)
                    .invoke(null, context, name);
        } catch (ClassNotFoundException e) {
            return IntegerArgumentType.getInteger(context, name);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Minecraft's integer command argument is unavailable", e);
        }
    }

    private static int assign(CommandSourceStack source, String enchantmentName, int level) {
        ServerPlayer player = source.getPlayer();
        if (player == null) return 0;
        if (!source.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER)) {
            source.sendFailure(Component.literal("Assigning villager trades requires operator permission."));
            return 0;
        }
        var selectedId = VillagerSelection.get(player.getUUID());
        if (selectedId == null) {
            source.sendFailure(Component.literal("Select a villager first with /mobutils select."));
            return 0;
        }
        var target = player.level().getEntity(selectedId);
        if (!(target instanceof Villager villager) || villager.isRemoved()
                || villager.distanceToSqr(player) > VillagerSelection.MAX_DISTANCE * VillagerSelection.MAX_DISTANCE) {
            VillagerSelection.clear(player.getUUID());
            MobUtils.respond(player, -1);
            source.sendFailure(Component.literal("The selected villager is no longer available nearby."));
            return 0;
        }

        Identifier enchantmentId = Identifier.tryParse(enchantmentName.indexOf(':') >= 0
                ? enchantmentName : "minecraft:" + enchantmentName);
        if (enchantmentId == null) {
            source.sendFailure(Component.literal("Invalid enchantment id."));
            return 0;
        }
        Holder<Enchantment> enchantment = player.registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
                .get(enchantmentId).orElse(null);
        if (enchantment == null || level > enchantment.value().getMaxLevel()) {
            source.sendFailure(Component.literal("Unknown enchantment or level exceeds its maximum."));
            return 0;
        }

        int emeraldCost = emeraldCost(level);
        MerchantOffers offers = villager.getOffers();
        String action = "Added";
        boolean changed = false;
        for (int index = 0; index < offers.size(); index++) {
            MerchantOffer offer = offers.get(index);
            ItemStack result = offer.getResult();
            var enchantments = EnchantmentHelper.getEnchantmentsForCrafting(result);
            if (result.is(Items.ENCHANTED_BOOK) && enchantments.size() == 1
                    && enchantments.getLevel(enchantment) == level) {
                action = "Updated";
                if (!hasDesiredCost(offer, emeraldCost)) {
                    offers.set(index, replaceTradeKeepingState(offer, enchantment, level, emeraldCost));
                    changed = true;
                }
                break;
            }
        }
        if (action.equals("Added")) {
            offers.add(createOffer(enchantment, level, emeraldCost));
            changed = true;
        }
        villager.setOffers(offers);
        villager.level().getChunkAt(villager.blockPosition()).markUnsaved();
        refreshOpenTrade(villager, offers);
        String result = changed ? action : "Already has";
        source.sendSuccess(() -> Component.literal(result + " villager trade: "
                + enchantmentId + " " + level + " for " + emeraldCost + " emeralds."), false);
        return 1;
    }

    private static boolean hasDesiredCost(MerchantOffer offer, int emeraldCost) {
        return offer.getBaseCostA().is(Items.EMERALD)
                && offer.getBaseCostA().getCount() == emeraldCost
                && offer.getCostB().isEmpty();
    }

    private static MerchantOffer replaceTradeKeepingState(MerchantOffer old, Holder<Enchantment> enchantment,
                                                           int level, int emeraldCost) {
        MerchantOffer replacement = new MerchantOffer(new ItemCost(Items.EMERALD, emeraldCost),
                java.util.Optional.empty(), EnchantmentHelper.createBook(new EnchantmentInstance(enchantment, level)),
                old.getUses(), old.getMaxUses(), old.getXp(), old.getPriceMultiplier(), old.getDemand());
        replacement.setSpecialPriceDiff(old.getSpecialPriceDiff());
        return replacement;
    }

    private static void refreshOpenTrade(Villager villager, MerchantOffers offers) {
        if (!(villager.getTradingPlayer() instanceof ServerPlayer player)
                || !(player.containerMenu instanceof MerchantMenu menu)) return;
        menu.setOffers(offers);
        player.sendMerchantOffers(menu.containerId, offers, villager.getVillagerData().level(), villager.getVillagerXp(),
                villager.showProgressBar(), villager.canRestock());
    }

    private static MerchantOffer createOffer(Holder<Enchantment> enchantment, int level, int emeraldCost) {
        ItemStack book = EnchantmentHelper.createBook(new EnchantmentInstance(enchantment, level));
        return new MerchantOffer(new ItemCost(Items.EMERALD, emeraldCost), book, 12, 1, 0.2f);
    }

    static int emeraldCost(int level) {
        return Math.min(64, 2 + 3 * level);
    }
}
