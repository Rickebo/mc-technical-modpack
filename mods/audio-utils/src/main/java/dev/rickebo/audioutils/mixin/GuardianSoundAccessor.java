package dev.rickebo.audioutils.mixin;

import net.minecraft.client.resources.sounds.GuardianAttackSoundInstance;
import net.minecraft.world.entity.monster.Guardian;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(GuardianAttackSoundInstance.class)
public interface GuardianSoundAccessor {
    @Accessor("guardian") Guardian audioUtils$getGuardian();
}
