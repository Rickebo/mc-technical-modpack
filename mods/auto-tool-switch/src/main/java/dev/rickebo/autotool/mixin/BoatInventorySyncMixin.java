package dev.rickebo.autotool.mixin;

import dev.rickebo.autotool.AutoBoatController;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Uses normal server slot updates to confirm the temporary SWAP before sending a boat-use packet. */
@Mixin(ClientPacketListener.class)
public abstract class BoatInventorySyncMixin {
    @Inject(method = "handleContainerContent", at = @At("TAIL"))
    private void autotool$boatMenuSync(ClientboundContainerSetContentPacket packet, CallbackInfo ci) {
        AutoBoatController.INSTANCE.onServerMenuSync(packet.containerId(), packet.items().size());
    }
}
