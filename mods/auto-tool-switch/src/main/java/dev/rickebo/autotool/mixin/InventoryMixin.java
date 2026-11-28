package dev.rickebo.autotool.mixin;

import dev.rickebo.autotool.AutoToolSwitch;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Inventory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Inventory.class)
public abstract class InventoryMixin {
    @Inject(method = "setSelectedSlot", at = @At("HEAD"))
    private void autotool$manualSelection(int slot, CallbackInfo ci) {
        var mc = Minecraft.getInstance();
        if (mc.player != null && mc.player.getInventory() == (Object) this)
            AutoToolSwitch.INSTANCE.manualSelection(mc.player, slot);
    }
}
