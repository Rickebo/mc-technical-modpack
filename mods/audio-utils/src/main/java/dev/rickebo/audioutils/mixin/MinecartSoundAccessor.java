package dev.rickebo.audioutils.mixin;

import net.minecraft.client.resources.sounds.MinecartSoundInstance;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(MinecartSoundInstance.class)
public interface MinecartSoundAccessor {
    @Accessor("minecart") AbstractMinecart audioUtils$getMinecart();
}
