package dev.rickebo.mobutils.mixin;

import dev.rickebo.mobutils.MobUtilsClient;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Entity.class)
abstract class EntityGlowMixin {
    @Inject(method = "isCurrentlyGlowing", at = @At("HEAD"), cancellable = true)
    private void mobUtils$highlightSelectedVillager(CallbackInfoReturnable<Boolean> callback) {
        if (MobUtilsClient.isSelected((Entity) (Object) this)) callback.setReturnValue(true);
    }
}
