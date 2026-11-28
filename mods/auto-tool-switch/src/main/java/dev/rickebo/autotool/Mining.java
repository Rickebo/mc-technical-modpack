package dev.rickebo.autotool;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.effect.MobEffectUtil;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.state.BlockState;

public final class Mining {
    public static Selection.Candidate evaluate(Player player, BlockPos pos, BlockState state,
            DropProfiles.Intent intent, int slot, int reserve) {
        ItemStack stack = player.getInventory().getItem(slot);
        boolean known = BuiltInRegistries.ITEM.getKey(stack.getItem()).getNamespace().equals("minecraft");
        if (!known) return new Selection.Candidate(slot, false, Integer.MAX_VALUE, Double.POSITIVE_INFINITY);
        float hardness = state.getDestroySpeed(player.level(), pos);
        int cost = damageCost(stack, state, hardness);
        boolean safe = cost == 0 || !stack.isDamageableItem() || stack.has(DataComponents.UNBREAKABLE) ||
                (stack.getMaxDamage() - stack.getDamageValue() > cost &&
                 stack.getMaxDamage() - stack.getDamageValue() - cost >= reserve);
        boolean harvest = !state.requiresCorrectToolForDrops() || stack.isCorrectToolForDrops(state);
        boolean eligible = known && safe && harvest && DropProfiles.compatible(player, state, intent, stack);
        float progress = hardness < 0 ? 0 : speed(player, state, stack) / hardness / (harvest ? 30f : 100f);
        double wear = !stack.isDamageableItem() || stack.has(DataComponents.UNBREAKABLE) ? 0 :
                (double) cost / (DropProfiles.level(player, stack, Enchantments.UNBREAKING) + 1);
        return new Selection.Candidate(slot, eligible, Selection.ticks(progress), wear);
    }

    static int damageCost(ItemStack stack, BlockState state, float hardness) {
        var tool = stack.get(DataComponents.TOOL);
        if (tool == null || (stack.is(Items.SHEARS) ? state.is(BlockTags.FIRE) : hardness == 0)) return 0;
        return tool.damagePerBlock();
    }

    public static float speed(Player player, BlockState state, ItemStack stack) {
        float speed = stack.getDestroySpeed(state);
        if (speed > 1) speed += (float) attribute(player, stack, Attributes.MINING_EFFICIENCY);
        if (MobEffectUtil.hasDigSpeed(player)) speed *= 1f + (MobEffectUtil.getDigSpeedAmplification(player) + 1) * .2f;
        if (player.hasEffect(MobEffects.MINING_FATIGUE))
            speed *= (float) Math.pow(.3, player.getEffect(MobEffects.MINING_FATIGUE).getAmplifier() + 1);
        speed *= (float) attribute(player, stack, Attributes.BLOCK_BREAK_SPEED);
        if (player.isEyeInFluid(FluidTags.WATER)) speed *= (float) attribute(player, stack, Attributes.SUBMERGED_MINING_SPEED);
        if (!player.onGround()) speed /= 5f;
        return speed;
    }

    /** Copy vanilla's attribute calculation; never equip candidates or mutate live attributes. */
    static double attribute(Player player, ItemStack candidate, Holder<Attribute> attribute) {
        var original = player.getAttribute(attribute);
        if (original == null) return attribute.value().getDefaultValue();
        var copy = new AttributeInstance(attribute, ignored -> {});
        copy.replaceFrom(original);
        // Also removes a previous hotbar item's contribution during an attribute-sync delay.
        for (int slot = 0; slot < 9; slot++) {
            player.getInventory().getItem(slot).forEachModifier(EquipmentSlot.MAINHAND, (type, modifier) -> {
                if (type.equals(attribute)) copy.removeModifier(modifier.id());
            });
        }
        candidate.forEachModifier(EquipmentSlot.MAINHAND, (type, modifier) -> {
            if (type.equals(attribute)) {
                copy.removeModifier(modifier.id());
                copy.addTransientModifier(modifier);
            }
        });
        return copy.getValue();
    }
}
