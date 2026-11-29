package dev.rickebo.audioutils.mixin;

import net.minecraft.client.resources.sounds.SnifferSoundInstance;
import net.minecraft.world.entity.animal.sniffer.Sniffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(SnifferSoundInstance.class)
public interface SnifferSoundAccessor {
    @Accessor("sniffer") Sniffer audioUtils$getSniffer();
}
