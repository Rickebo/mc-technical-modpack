package dev.rickebo.mobutils;

import java.util.UUID;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.npc.villager.Villager;

/** Server commands own selection and editing; the client only draws its personal outline. */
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
    }

    public static boolean isSelected(Entity entity) {
        return selectedVillager != null && entity instanceof Villager && selectedVillager.equals(entity.getUUID());
    }

    static UUID selectedVillagerForTest() {
        return selectedVillager;
    }

    private static void tick(Minecraft client) {
        if (selectedVillager != null && client.level != null && client.level.getEntity(selectedVillager) == null) {
            selectedVillager = null;
        }
    }
}
