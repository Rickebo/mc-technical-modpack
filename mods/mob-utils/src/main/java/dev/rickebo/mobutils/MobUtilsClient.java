package dev.rickebo.mobutils;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.minecraft.commands.arguments.IdentifierArgument;
import net.minecraft.resources.Identifier;
import java.util.UUID;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundChatCommandPacket;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.entity.projectile.ProjectileUtil;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;

public final class MobUtilsClient implements ClientModInitializer {
    private static UUID selectedVillager;

    @Override
    public void onInitializeClient() {
        ClientPlayNetworking.registerGlobalReceiver(MobUtils.RESULT_TYPE, (payload, context) ->
                context.client().execute(() -> {
                    Entity selected = payload.entityId() < 0 || context.client().level == null
                            ? null : context.client().level.getEntity(payload.entityId());
                    selectedVillager = selected instanceof Villager ? selected.getUUID() : null;
                }));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> selectedVillager = null);
        ClientTickEvents.END_CLIENT_TICK.register(MobUtilsClient::tick);
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(literal("mobutils")
                .then(literal("select").executes(context -> selectFromCrosshair()))
                .then(literal("clear").executes(context -> clear()))
                .then(literal("trade")
                        .then(argument("enchantment", IdentifierArgument.id())
                                .then(argument("level", IntegerArgumentType.integer(1, 255)).executes(context -> {
                                    Minecraft mc = Minecraft.getInstance();
                                    if (mc.player == null || !ClientPlayNetworking.canSend(MobUtils.SELECT_TYPE)) {
                                        tell("The server must have Mob Utils installed to edit villager trades.");
                                        return 0;
                                    }
                                    String enchantment = context.getArgument("enchantment", Identifier.class).toString();
                                    int level = IntegerArgumentType.getInteger(context, "level");
                                    // These arguments need no chat signatures. Bypass sendCommand: Fabric
                                    // intercepts it and would execute this client command recursively.
                                    mc.player.connection.send(new ServerboundChatCommandPacket(
                                            "mobutils trade " + enchantment + " " + level));
                                    return 1;
                                }))))));
    }

    public static boolean isSelected(Entity entity) {
        return selectedVillager != null && entity instanceof Villager && selectedVillager.equals(entity.getUUID());
    }

    static UUID selectedVillagerForTest() {
        return selectedVillager;
    }

    static int selectFromCrosshair() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return 0;
        var aimed = ProjectileUtil.getHitResultOnViewVector(mc.player, Entity::isPickable, VillagerSelection.MAX_DISTANCE);
        if (!(aimed instanceof EntityHitResult hit) || !(hit.getEntity() instanceof Villager)) {
            tell("Aim at a villager within 6 blocks, then run /mobutils select.");
            return 0;
        }
        if (!ClientPlayNetworking.canSend(MobUtils.SELECT_TYPE)) {
            tell("The server must have Mob Utils installed to select a villager.");
            return 0;
        }
        ClientPlayNetworking.send(new MobUtils.SelectVillagerPayload(hit.getEntity().getId()));
        return 1;
    }

    private static int clear() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            selectedVillager = null;
            return 0;
        }
        if (!ClientPlayNetworking.canSend(MobUtils.SELECT_TYPE)) {
            selectedVillager = null;
            tell("Local villager highlight cleared.");
            return 1;
        }
        selectedVillager = null;
        ClientPlayNetworking.send(new MobUtils.SelectVillagerPayload(-1));
        return 1;
    }

    private static void tick(Minecraft client) {
        if (selectedVillager != null && client.level != null && client.level.getEntity(selectedVillager) == null) {
            selectedVillager = null;
        }
    }

    private static void tell(String message) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) mc.player.sendSystemMessage(Component.literal(message));
    }
}
