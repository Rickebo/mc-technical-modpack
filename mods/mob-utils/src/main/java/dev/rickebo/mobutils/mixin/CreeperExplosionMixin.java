package dev.rickebo.mobutils.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.rickebo.mobutils.MobUtils;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Creeper.class)
public abstract class CreeperExplosionMixin {
    @ModifyExpressionValue(method = "explodeCreeper", at = @At(value = "FIELD",
            target = "Lnet/minecraft/world/level/Level$ExplosionInteraction;MOB:Lnet/minecraft/world/level/Level$ExplosionInteraction;"))
    private Level.ExplosionInteraction mobutils$blockDamage(Level.ExplosionInteraction original) {
        Creeper creeper = (Creeper) (Object) this;
        if (creeper.level() instanceof ServerLevel level && !level.getGameRules().get(MobUtils.CREEPER_BLOCK_DAMAGE)) {
            // NONE selects KEEP for blocks; vanilla still handles entity damage and knockback.
            return Level.ExplosionInteraction.NONE;
        }
        return original;
    }
}
