package dev.rickebo.audioutils.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.rickebo.audioutils.AudioSoundFilter;
import dev.rickebo.audioutils.AudioVolumeProbe;
import dev.rickebo.audioutils.BlockSoundAttribution;
import dev.rickebo.audioutils.OtherSound;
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

    @ModifyExpressionValue(method = "play", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/sounds/SoundEngine;calculateVolume(FLnet/minecraft/sounds/SoundSource;)F"))
    private float audioUtils$scaleNewSound(float volume, @Local(argsOnly = true) SoundInstance sound) {
        float adjusted = volume * BlockSoundAttribution.volumeMultiplier(sound) * OtherSound.volumeMultiplier(sound);
        AudioVolumeProbe.recordInitial(sound, adjusted);
        return adjusted;
    }

    @ModifyReturnValue(method = "calculateVolume(Lnet/minecraft/client/resources/sounds/SoundInstance;)F", at = @At("RETURN"))
    private float audioUtils$scaleUpdatedSound(float volume, @Local(argsOnly = true) SoundInstance sound) {
        float adjusted = volume * BlockSoundAttribution.volumeMultiplier(sound) * OtherSound.volumeMultiplier(sound);
        AudioVolumeProbe.recordRefresh(sound, adjusted);
        return adjusted;
    }
}
