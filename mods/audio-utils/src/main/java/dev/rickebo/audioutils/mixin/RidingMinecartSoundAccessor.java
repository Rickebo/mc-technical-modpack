package dev.rickebo.audioutils.mixin;

import net.minecraft.client.resources.sounds.RidingMinecartSoundInstance;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(RidingMinecartSoundInstance.class)
public interface RidingMinecartSoundAccessor {
    @Accessor("minecart") AbstractMinecart audioUtils$getMinecart();
}
