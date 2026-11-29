package dev.rickebo.audioutils.mixin;

import net.minecraft.client.resources.sounds.RidingEntitySoundInstance;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(RidingEntitySoundInstance.class)
public interface RidingEntitySoundAccessor {
    @Accessor("entity") Entity audioUtils$getEntity();
}
