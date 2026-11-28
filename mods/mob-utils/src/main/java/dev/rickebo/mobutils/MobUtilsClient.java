package dev.rickebo.mobutils;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import java.util.UUID;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.phys.EntityHitResult;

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
                        .then(argument("enchantment", StringArgumentType.word())
                                .then(argument("level", IntegerArgumentType.integer(1, 255)).executes(context -> {
                                    Minecraft mc = Minecraft.getInstance();
                                    if (mc.player == null || !ClientPlayNetworking.canSend(MobUtils.SELECT_TYPE)) {
                                        tell("The server must have Mob Utils installed to edit villager trades.");
                                        return 0;
                                    }
                                    String enchantment = StringArgumentType.getString(context, "enchantment");
                                    int level = IntegerArgumentType.getInteger(context, "level");
                                    mc.player.connection.sendCommand("mobutils trade " + enchantment + " " + level);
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
        if (!(mc.hitResult instanceof EntityHitResult hit) || !(hit.getEntity() instanceof Villager)) {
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
