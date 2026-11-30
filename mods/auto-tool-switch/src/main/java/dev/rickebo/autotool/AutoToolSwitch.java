package dev.rickebo.autotool;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import java.util.ArrayList;
import java.util.EnumMap;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.EntityTypeTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.state.BlockState;
import dev.rickebo.autotool.mixin.GameModeAccess;
import org.slf4j.LoggerFactory;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.*;

public final class AutoToolSwitch implements ClientModInitializer {
    public static final AutoToolSwitch INSTANCE = new AutoToolSwitch();
    public ToolConfig config;
    private DropProfiles.Intent intent;
    private ItemStack anchor = ItemStack.EMPTY;
    private int anchorSlot = -1;
    private int expectedSlot = -1;
    private boolean selecting;
    private BlockPos target;
    private BlockPos manualTarget;
    private int manualSlot = -1;
    private final EnumMap<ToolKind, DropProfiles.Intent> toolPreferences = new EnumMap<>(ToolKind.class);
    private boolean conflictNotified;
    private Object world;
    private Player contextPlayer;

    @Override public void onInitializeClient() {
        INSTANCE.config = ToolConfig.load();
        GuiSettings.initialize();
        AutoBoatController.INSTANCE.initialize();
        AttackBlockCallback.EVENT.register((player, level, hand, pos, face) -> {
            if (level.isClientSide()) INSTANCE.prepare(player, pos);
            return InteractionResult.PASS;
        });
        AttackEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
            if (level.isClientSide() && player == Minecraft.getInstance().player && !isHostileTarget(entity))
                INSTANCE.reset(true);
            return InteractionResult.PASS;
        });
        ClientTickEvents.END_CLIENT_TICK.register(INSTANCE::tick);
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registry) -> dispatcher.register(
                literal("autotool")
                .executes(ctx -> {
                    ctx.getSource().sendFeedback(Component.literal(INSTANCE.status()));
                    return 1;
                })
                .then(literal("gui").executes(ctx -> {
                    // Open after the chat screen finishes closing.
                    Minecraft.getInstance().schedule(() -> GuiSettings.open());
                    return 1;
                }))
                .then(literal("toggle").executes(ctx -> {
                    INSTANCE.setEnabled(!INSTANCE.config.enabled);
                    ctx.getSource().sendFeedback(Component.literal(INSTANCE.status()));
                    return 1;
                }))
                .then(literal("reserve").then(argument("remaining", IntegerArgumentType.integer(0, 10000)).executes(ctx -> {
                    INSTANCE.config.durabilityReserve = IntegerArgumentType.getInteger(ctx, "remaining");
                    INSTANCE.config.save();
                    ctx.getSource().sendFeedback(Component.literal(INSTANCE.status()));
                    return 1;
                })))
                .then(literal("lock").then(argument("slot", IntegerArgumentType.integer(1, 9)).executes(ctx -> {
                    int slot = IntegerArgumentType.getInteger(ctx, "slot");
                    if (!INSTANCE.config.lockedSlots.remove(Integer.valueOf(slot))) INSTANCE.config.lockedSlots.add(slot);
                    INSTANCE.config.save();
                    ctx.getSource().sendFeedback(Component.literal(INSTANCE.status()));
                    return 1;
                })))));
    }

    private String status() {
        return "Auto Tool Switch: " + (config.enabled ? "enabled" : "disabled") +
                "; reserve=" + config.durabilityReserve + "; locked slots=" + config.lockedSlots;
    }

    public void setEnabled(boolean enabled) {
        if (config == null || config.enabled == enabled) return;
        reset(true);
        config.enabled = enabled;
        config.save();
        var player = Minecraft.getInstance().player;
        if (player != null) player.sendOverlayMessage(Component.literal("Auto Tool Switch " + (enabled ? "enabled" : "disabled")));
    }

    /** Called at the head of the actual client attack path, before its attack packet is sent. */
    public void beforeAttack(Player player, net.minecraft.world.entity.Entity target) {
        var mc = Minecraft.getInstance();
        if (config == null || !config.enabled || !config.autoCombat || player != mc.player || mc.level == null ||
                mc.gameMode == null || mc.gui.screen() != null || !isHostileTarget(target) ||
                (mc.gameMode.getPlayerMode() != GameType.SURVIVAL && mc.gameMode.getPlayerMode() != GameType.ADVENTURE)) return;
        ensureContext(mc);
        if (conflict()) return;

        int selected = player.getInventory().getSelectedSlot();
        var candidates = new ArrayList<CombatSelection.Candidate>();
        for (int slot = 0; slot < 9; slot++) {
            var stack = player.getInventory().getItem(slot);
            boolean sword = !stack.isEmpty() && stack.is(ItemTags.SWORDS);
            boolean safe = sword && (!stack.isDamageableItem() || stack.getMaxDamage() - stack.getDamageValue() > config.durabilityReserve);
            boolean locked = config.lockedSlots.contains(slot + 1);
            candidates.add(new CombatSelection.Candidate(slot, safe ? swordDamage(player, (LivingEntity) target, stack) : 0,
                    safe, locked));
        }
        int chosen = CombatSelection.choose(candidates, selected);
        if (chosen < 0) return;
        if (anchorSlot < 0 && chosen != selected) {
            anchor = player.getMainHandItem().copy();
            anchorSlot = selected;
        }
        if (anchorSlot >= 0) {
            if (chosen != selected) select(chosen);
            expectedSlot = chosen;
        }
    }

    private static double swordDamage(Player player, LivingEntity target, ItemStack stack) {
        var modifiers = stack.get(net.minecraft.core.component.DataComponents.ATTRIBUTE_MODIFIERS);
        double base = player.getAttributeBaseValue(Attributes.ATTACK_DAMAGE);
        double damage = modifiers == null ? base : modifiers.compute(Attributes.ATTACK_DAMAGE, base, EquipmentSlot.MAINHAND);
        int sharpness = DropProfiles.level(player, stack, Enchantments.SHARPNESS);
        int smite = target.typeHolder().is(EntityTypeTags.SENSITIVE_TO_SMITE) ? DropProfiles.level(player, stack, Enchantments.SMITE) : 0;
        int bane = target.typeHolder().is(EntityTypeTags.SENSITIVE_TO_BANE_OF_ARTHROPODS)
                ? DropProfiles.level(player, stack, Enchantments.BANE_OF_ARTHROPODS) : 0;
        return damage + CombatSelection.enchantmentBonus(sharpness, smite, bane);
    }

    public static boolean isHostileTarget(net.minecraft.world.entity.Entity target) {
        return target instanceof LivingEntity living && living.isAlive() && target instanceof Enemy;
    }

    public void manualSelection(Player owner, int slot) {
        var mc = Minecraft.getInstance();
        if (selecting || owner != mc.player || mc.level == null || slot < 0 || slot >= 9) return;
        ensureContext(mc);
        manualSlot = slot;
        var stack = owner.getInventory().getItem(slot);
        var chosenIntent = DropProfiles.Intent.from(owner, stack);
        remember(stack, chosenIntent);
        if (intent != null) {
            anchor = stack.copy();
            anchorSlot = expectedSlot = slot;
            intent = chosenIntent;
            // Respect the current block, then resume automation at the next target.
            manualTarget = target;
        } else if (anchorSlot >= 0) {
            // A manual slot change cancels restoration to the item held before combat.
            anchor = stack.copy();
            anchorSlot = expectedSlot = slot;
        }
    }

    private void ensureContext(Minecraft mc) {
        if (mc.level != world || mc.player != contextPlayer) {
            reset(false);
            world = mc.level;
            contextPlayer = mc.player;
            toolPreferences.clear();
            manualSlot = mc.player == null ? -1 : mc.player.getInventory().getSelectedSlot();
        }
    }

    private void remember(ItemStack stack, DropProfiles.Intent preference) {
        var kind = ToolKind.of(stack);
        if (kind != ToolKind.OTHER) toolPreferences.put(kind, preference);
    }

    void tick(Minecraft mc) {
        ensureContext(mc);
        if (mc.player == null) return;
        if (mc.gui.screen() != null || mc.player.isUsingItem()) {
            reset(false);
        } else if (!mc.options.keyAttack.isDown()) {
            reset(true);
        }
    }

    public void prepare(Player player, BlockPos pos) {
        var mc = Minecraft.getInstance();
        if (config == null || !config.enabled || player != mc.player || mc.level == null || mc.gameMode == null ||
                mc.gameMode.getPlayerMode() != GameType.SURVIVAL || mc.gui.screen() != null || player.isUsingItem()) return;
        ensureContext(mc);
        if (conflict()) {
            reset(false);
            if (!conflictNotified) mc.player.sendOverlayMessage(Component.literal(
                    "Auto Tool Switch paused: disable Tweakeroo tool/weapon switching, repair mode, or almost-broken swapping."));
            conflictNotified = true;
            return;
        }
        conflictNotified = false;
        int selected = player.getInventory().getSelectedSlot();
        if (!net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(player.getMainHandItem().getItem())
                .getNamespace().equals("minecraft")) return;
        if (expectedSlot >= 0 && selected != expectedSlot) manualSelection(player, selected);
        if (manualTarget != null) {
            if (pos.equals(manualTarget)) return;
            manualTarget = null;
        }
        if (config.lockedSlots.contains(selected + 1)) return;
        var access = (GameModeAccess) mc.gameMode;
        // Instant breaks can leave the previous position cached while we hold another tool.
        // Only keep an ongoing break when vanilla also recognizes the held item as unchanged.
        if (access.autotool$isDestroying() && access.autotool$sameDestroyTarget(pos)) return;
        var state = mc.level.getBlockState(pos);
        if (state.isAir() || state.getDestroySpeed(mc.level, pos) < 0) return;
        if (intent == null) {
            anchor = player.getMainHandItem().copy();
            anchorSlot = selected;
            intent = DropProfiles.Intent.from(player, anchor);
            var kind = ToolKind.of(anchor);
            if (selected == manualSlot || !toolPreferences.containsKey(kind)) remember(anchor, intent);
        }
        target = pos.immutable();
        var targetIntent = intentForBlock(player, pos, state, selected);
        var candidates = new ArrayList<Selection.Candidate>();
        for (int slot = 0; slot < 9; slot++) {
            if (!config.lockedSlots.contains(slot + 1))
                candidates.add(Mining.evaluate(player, pos, state, targetIntent, slot, config.durabilityReserve));
        }
        int chosen = Selection.choose(candidates, selected);
        if (config.debug) LoggerFactory.getLogger("auto-tool-switch").info("Target {} preference {} candidates {} choice {}", state, targetIntent, candidates, chosen);
        if (chosen >= 0) {
            select(chosen);
            expectedSlot = chosen;
        } else {
            expectedSlot = selected;
        }
    }

    private DropProfiles.Intent intentForBlock(Player player, BlockPos pos, BlockState state, int selected) {
        var dynamic = dynamicIntentForBlock(player, pos, state, selected);
        var mode = DropPreference.forBlock(config, state);
        if (mode == DropPreference.DYNAMIC) {
            if (config.ignoreFortuneOnLeaves && state.is(net.minecraft.tags.BlockTags.LEAVES))
                return new DropProfiles.Intent(dynamic.silk(), -1, dynamic.shears(), dynamic.breaksPots());
            return dynamic;
        }
        if (mode == DropPreference.SILK_TOUCH) {
            var desired = new DropProfiles.Intent(true, dynamic.fortune(), false, dynamic.breaksPots());
            for (int slot = 0; slot < 9; slot++) {
                if (!config.lockedSlots.contains(slot + 1) &&
                        Mining.evaluate(player, pos, state, desired, slot, config.durabilityReserve).eligible()) return desired;
            }
            return dynamic;
        }
        DropProfiles.Intent best = null;
        for (int slot = 0; slot < 9; slot++) {
            if (config.lockedSlots.contains(slot + 1)) continue;
            int fortune = DropProfiles.level(player, player.getInventory().getItem(slot),
                    net.minecraft.world.item.enchantment.Enchantments.FORTUNE);
            var desired = new DropProfiles.Intent(false, fortune, false, dynamic.breaksPots());
            if ((best == null || fortune > best.fortune()) &&
                    Mining.evaluate(player, pos, state, desired, slot, config.durabilityReserve).eligible()) best = desired;
        }
        return best != null ? best : dynamic;
    }

    private DropProfiles.Intent dynamicIntentForBlock(Player player, BlockPos pos, BlockState state, int selected) {
        var kind = ToolKind.forBlock(state);
        if (kind == ToolKind.OTHER || (ToolKind.of(anchor) != kind && anchor.getDestroySpeed(state) > 1)) return intent;
        var remembered = toolPreferences.get(kind);
        var appropriate = new ArrayList<Selection.Candidate>();
        for (int slot = 0; slot < 9; slot++) {
            var stack = player.getInventory().getItem(slot);
            if (config.lockedSlots.contains(slot + 1) || ToolKind.of(stack) != kind || stack.getDestroySpeed(state) <= 1) continue;
            appropriate.add(Mining.evaluate(player, pos, state,
                    remembered != null ? remembered : DropProfiles.Intent.from(player, stack), slot, config.durabilityReserve));
        }
        int best = Selection.choose(appropriate, selected);
        if (best < 0) return intent;
        return remembered != null ? remembered : DropProfiles.Intent.from(player, player.getInventory().getItem(best));
    }

    void select(int slot) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.gameMode == null) return;
        selecting = true;
        try {
            mc.player.getInventory().setSelectedSlot(slot);
            // Required even for a nested startDestroyBlock after continueDestroyBlock's earlier sync.
            ((GameModeAccess) mc.gameMode).autotool$syncSelectedSlot();
        } finally { selecting = false; }
    }

    public void reset(boolean restore) {
        var mc = Minecraft.getInstance();
        if (restore && config != null && config.restoreOnRelease && anchorSlot >= 0 &&
                mc.player != null && mc.level == world && mc.player.getInventory().getSelectedSlot() == expectedSlot) {
            var current = mc.player.getInventory().getItem(anchorSlot);
            if (((current.isEmpty() && anchor.isEmpty()) || current.is(anchor.getItem())) &&
                    java.util.Objects.equals(current.get(DataComponents.ENCHANTMENTS), anchor.get(DataComponents.ENCHANTMENTS)))
                select(anchorSlot);
        }
        intent = null;
        anchor = ItemStack.EMPTY;
        anchorSlot = expectedSlot = -1;
        target = manualTarget = null;
    }

    private static boolean conflict() {
        if (!FabricLoader.getInstance().isModLoaded("tweakeroo")) return false;
        try {
            Class<?> type = Class.forName("fi.dy.masa.tweakeroo.config.FeatureToggle");
            for (String name : new String[]{"TWEAK_TOOL_SWITCH", "TWEAK_WEAPON_SWITCH", "TWEAK_REPAIR_MODE", "TWEAK_SWAP_ALMOST_BROKEN_TOOLS"}) {
                Object option = type.getField(name).get(null);
                if ((boolean) type.getMethod("getBooleanValue").invoke(option)) return true;
            }
            return false;
        } catch (ReflectiveOperationException | LinkageError e) {
            return true;
        }
    }
}
