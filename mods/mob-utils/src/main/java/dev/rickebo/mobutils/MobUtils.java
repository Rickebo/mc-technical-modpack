package dev.rickebo.mobutils;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.gamerule.v1.GameRuleBuilder;
import net.minecraft.world.level.gamerules.GameRule;
import net.minecraft.world.level.gamerules.GameRuleCategory;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

public final class MobUtils implements ModInitializer {
    public static final GameRule<Boolean> CREEPER_BLOCK_DAMAGE = GameRuleBuilder.forBoolean(true)
            .category(GameRuleCategory.MOBS)
            .buildAndRegister(Identifier.fromNamespaceAndPath("mobutils", "creeper_block_damage"));
    public static final Identifier SELECT_ID = Identifier.fromNamespaceAndPath("mob_utils", "select_villager");
    public static final Identifier SELECTED_ID = Identifier.fromNamespaceAndPath("mob_utils", "selected_villager");
    public static final CustomPacketPayload.Type<SelectVillagerPayload> SELECT_TYPE = new CustomPacketPayload.Type<>(SELECT_ID);
    public static final CustomPacketPayload.Type<SelectionResultPayload> RESULT_TYPE = new CustomPacketPayload.Type<>(SELECTED_ID);
    public static final StreamCodec<RegistryFriendlyByteBuf, SelectVillagerPayload> SELECT_CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, SelectVillagerPayload::entityId, SelectVillagerPayload::new);
    public static final StreamCodec<RegistryFriendlyByteBuf, SelectionResultPayload> RESULT_CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, SelectionResultPayload::entityId, SelectionResultPayload::new);

    @Override
    public void onInitialize() {
        PayloadTypeRegistry.serverboundPlay().register(SELECT_TYPE, SELECT_CODEC);
        PayloadTypeRegistry.clientboundPlay().register(RESULT_TYPE, RESULT_CODEC);
        VillagerSelection.registerNetworking();
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> VillagerSelection.clear(handler.player.getUUID()));
        ServerTickEvents.END_SERVER_TICK.register(VillagerSelection::cleanUp);
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> VillagerTrades.register(dispatcher));
    }

    public record SelectVillagerPayload(int entityId) implements CustomPacketPayload {
        @Override public Type<? extends CustomPacketPayload> type() { return SELECT_TYPE; }
    }

    public record SelectionResultPayload(int entityId) implements CustomPacketPayload {
        @Override public Type<? extends CustomPacketPayload> type() { return RESULT_TYPE; }
    }

    static void respond(ServerPlayer player, int selectedEntityId) {
        if (ServerPlayNetworking.canSend(player, RESULT_TYPE)) {
            ServerPlayNetworking.send(player, new SelectionResultPayload(selectedEntityId));
        }
    }
}
