package dev.rickebo.autotool.mixin;

import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(MultiPlayerGameMode.class)
public interface GameModeAccess {
    @Accessor("isDestroying") boolean autotool$isDestroying();
    @Accessor("destroyBlockPos") BlockPos autotool$destroyBlockPos();
    @Invoker("sameDestroyTarget") boolean autotool$sameDestroyTarget(BlockPos pos);
    @Invoker("ensureHasSentCarriedItem") void autotool$syncSelectedSlot();
}
