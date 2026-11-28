package dev.rickebo.autotool;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import java.util.ArrayList;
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
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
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
    private boolean yielded;
    private boolean conflictNotified;
    private Object world;

    @Override public void onInitializeClient() {
        INSTANCE.config = ToolConfig.load();
        GuiSettings.initialize();
        AttackBlockCallback.EVENT.register((player, level, hand, pos, face) -> {
            if (level.isClientSide()) INSTANCE.prepare(player, pos);
            return InteractionResult.PASS;
        });
        AttackEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
            if (level.isClientSide() && player == Minecraft.getInstance().player) INSTANCE.reset(true);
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
                    INSTANCE.reset(true);
                    INSTANCE.config.enabled = !INSTANCE.config.enabled;
                    INSTANCE.config.save();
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

    public void manualSelection(Player owner) {
        var mc = Minecraft.getInstance();
        if (!selecting && intent != null && owner == mc.player) yielded = true;
    }

    private void tick(Minecraft mc) {
        if (mc.player == null || mc.level != world) {
            reset(false);
            world = mc.level;
        }
        if (mc.player == null) return;
        if (mc.gui.screen() != null || mc.player.isUsingItem()) {
            reset(false);
        } else if (!mc.options.keyAttack.isDown() || mc.hitResult == null ||
                mc.hitResult.getType() != net.minecraft.world.phys.HitResult.Type.BLOCK) {
            reset(true);
        }
    }

    public void prepare(Player player, BlockPos pos) {
        var mc = Minecraft.getInstance();
        if (config == null || !config.enabled || player != mc.player || mc.level == null || mc.gameMode == null ||
                mc.gameMode.getPlayerMode() != GameType.SURVIVAL || mc.gui.screen() != null || player.isUsingItem()) return;
        if (world != mc.level) { reset(false); world = mc.level; }
        if (conflict()) {
            reset(false);
            if (!conflictNotified) mc.player.sendOverlayMessage(Component.literal(
                    "Auto Tool Switch paused: disable Tweakeroo tool/weapon switching, repair mode, or almost-broken swapping."));
            conflictNotified = true;
            return;
        }
        conflictNotified = false;
        if (yielded) return;
        int selected = player.getInventory().getSelectedSlot();
        if (!net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(player.getMainHandItem().getItem())
                .getNamespace().equals("minecraft")) return;
        if (expectedSlot >= 0 && selected != expectedSlot) { yielded = true; return; }
        if (config.lockedSlots.contains(selected + 1)) return;
        var access = (GameModeAccess) mc.gameMode;
        if (access.autotool$isDestroying() && pos.equals(access.autotool$destroyBlockPos())) return;
        var state = mc.level.getBlockState(pos);
        if (state.isAir() || state.getDestroySpeed(mc.level, pos) < 0) return;
        if (intent == null) {
            anchor = player.getMainHandItem().copy();
            anchorSlot = selected;
            intent = DropProfiles.Intent.from(player, anchor);
        }
        var candidates = new ArrayList<Selection.Candidate>();
        for (int slot = 0; slot < 9; slot++) {
            if (!config.lockedSlots.contains(slot + 1))
                candidates.add(Mining.evaluate(player, pos, state, intent, slot, config.durabilityReserve));
        }
        int chosen = Selection.choose(candidates, selected);
        if (config.debug) LoggerFactory.getLogger("auto-tool-switch").info("Target {} candidates {} choice {}", state, candidates, chosen);
        if (chosen >= 0) {
            select(chosen);
            expectedSlot = chosen;
        } else {
            expectedSlot = selected;
        }
    }

    private void select(int slot) {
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
        if (restore && config != null && config.restoreOnRelease && !yielded && anchorSlot >= 0 &&
                mc.player != null && mc.level == world && mc.player.getInventory().getSelectedSlot() == expectedSlot) {
            var current = mc.player.getInventory().getItem(anchorSlot);
            if (((current.isEmpty() && anchor.isEmpty()) || current.is(anchor.getItem())) &&
                    java.util.Objects.equals(current.get(DataComponents.ENCHANTMENTS), anchor.get(DataComponents.ENCHANTMENTS)))
                select(anchorSlot);
        }
        intent = null;
        anchor = ItemStack.EMPTY;
        anchorSlot = expectedSlot = -1;
        yielded = false;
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
