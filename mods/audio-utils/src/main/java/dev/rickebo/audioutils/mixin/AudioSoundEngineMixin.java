package dev.rickebo.audioutils.mixin;

import dev.rickebo.audioutils.AudioSoundFilter;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(SoundEngine.class)
abstract class AudioSoundEngineMixin {
    @Inject(method = "play", at = @At("HEAD"), cancellable = true)
    private void audioUtils$muteSelectedEntitySounds(SoundInstance sound,
            CallbackInfoReturnable<SoundEngine.PlayResult> callback) {
        boolean muted = AudioSoundFilter.shouldMute(sound);
        AudioSoundFilter.recordDispatch(sound, muted);
        if (muted) {
            callback.setReturnValue(SoundEngine.PlayResult.NOT_STARTED);
        }
    }
}
