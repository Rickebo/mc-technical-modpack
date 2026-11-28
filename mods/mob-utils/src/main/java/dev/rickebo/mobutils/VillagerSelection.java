package dev.rickebo.mobutils;

import java.util.Map;
import java.util.UUID;
import java.util.HashMap;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;

final class VillagerSelection {
    static final double MAX_DISTANCE = 6.0;
    private static final Map<UUID, UUID> SELECTED = new HashMap<>();
    private static int cleanupTicks;

    private VillagerSelection() {}

    static void registerNetworking() {
        // Keep the original payload for compatibility with previously released clients.
        ServerPlayNetworking.registerGlobalReceiver(MobUtils.SELECT_TYPE, (payload, context) ->
                context.server().execute(() -> select(context.player(), payload.entityId())));
    }

    static int selectAimed(ServerPlayer player) {
        HitResult aimed = ProjectileUtil.getHitResultOnViewVector(player, Entity::isPickable, MAX_DISTANCE);
        return select(player, aimed instanceof EntityHitResult hit ? hit.getEntity().getId() : -2);
    }

    static int select(ServerPlayer player, int entityId) {
        if (entityId == -1) {
            clear(player.getUUID());
            MobUtils.respond(player, -1);
            player.sendSystemMessage(Component.literal("Villager selection cleared."));
            return 1;
        }
        Entity target = player.level().getEntity(entityId);
        HitResult aimed = ProjectileUtil.getHitResultOnViewVector(player, Entity::isPickable, MAX_DISTANCE);
        if (!(target instanceof Villager villager)
                || villager.isRemoved()
                || villager.distanceToSqr(player) > MAX_DISTANCE * MAX_DISTANCE
                || !(aimed instanceof EntityHitResult hit)
                || hit.getEntity() != villager) {
            clear(player.getUUID());
            MobUtils.respond(player, -1);
            player.sendSystemMessage(Component.literal("Aim at a villager within 6 blocks, then run /mobutils select."));
            return 0;
        }
        SELECTED.put(player.getUUID(), villager.getUUID());
        MobUtils.respond(player, villager.getId());
        player.sendSystemMessage(Component.literal("Selected villager " + villager.getName().getString() + "."));
        return 1;
    }

    static UUID get(UUID player) {
        return SELECTED.get(player);
    }

    static void cleanUp(net.minecraft.server.MinecraftServer server) {
        if (++cleanupTicks < 20) return;
        cleanupTicks = 0;
        SELECTED.entrySet().removeIf(entry -> {
            ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
            return player == null || !(player.level().getEntity(entry.getValue()) instanceof Villager villager)
                    || villager.isRemoved();
        });
    }

    static void clear(UUID player) {
        SELECTED.remove(player);
    }
}
