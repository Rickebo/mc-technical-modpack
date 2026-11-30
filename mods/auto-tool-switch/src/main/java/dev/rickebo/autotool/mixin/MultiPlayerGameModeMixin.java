package dev.rickebo.autotool.mixin;

import dev.rickebo.autotool.AutoToolSwitch;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MultiPlayerGameMode.class)
public abstract class MultiPlayerGameModeMixin {
    @Inject(method = "attack", at = @At("HEAD"))
    private void autotool$chooseCombatSword(Player player, Entity target, CallbackInfo ci) {
        AutoToolSwitch.INSTANCE.beforeAttack(player, target);
    }
}
