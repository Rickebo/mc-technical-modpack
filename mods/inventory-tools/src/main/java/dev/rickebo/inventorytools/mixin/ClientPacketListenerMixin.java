package dev.rickebo.inventorytools.mixin;

import dev.rickebo.inventorytools.InventoryTools;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundSetCursorItemPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPacketListener.class)
public abstract class ClientPacketListenerMixin {
    @Inject(method = "handleContainerSetSlot", at = @At("TAIL"))
    private void inventorytools$slotUpdated(ClientboundContainerSetSlotPacket packet, CallbackInfo ci) {
        InventoryTools.INSTANCE.onServerInventorySync();
    }

    @Inject(method = "handleContainerContent", at = @At("TAIL"))
    private void inventorytools$contentUpdated(ClientboundContainerSetContentPacket packet, CallbackInfo ci) {
        InventoryTools.INSTANCE.onServerInventoryContent(packet);
    }

    @Inject(method = "handleSetCursorItem", at = @At("TAIL"))
    private void inventorytools$cursorUpdated(ClientboundSetCursorItemPacket packet, CallbackInfo ci) {
        InventoryTools.INSTANCE.onServerInventorySync();
    }
}
