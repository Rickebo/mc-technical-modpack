package dev.rickebo.audioutils.mixin;

import net.minecraft.client.resources.sounds.BeeSoundInstance;
import net.minecraft.world.entity.animal.bee.Bee;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(BeeSoundInstance.class)
public interface BeeSoundAccessor {
    @Accessor("bee") Bee audioUtils$getBee();
}
