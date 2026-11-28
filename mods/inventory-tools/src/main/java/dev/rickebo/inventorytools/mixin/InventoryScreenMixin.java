package dev.rickebo.inventorytools.mixin;

import dev.rickebo.inventorytools.InventoryTools;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(InventoryScreen.class)
public abstract class InventoryScreenMixin {
    @Inject(method = "init", at = @At("TAIL"))
    private void inventorytools$addSortButton(CallbackInfo ci) {
        var button = Button.builder(Component.translatable("inventory_tools.button.sort"),
                clicked -> InventoryTools.INSTANCE.sortFromInventoryScreen())
                .bounds(((AbstractContainerScreenAccessor) this).inventorytools$leftPos()
                                + ((AbstractContainerScreenAccessor) this).inventorytools$imageWidth() - 39,
                        ((AbstractContainerScreenAccessor) this).inventorytools$topPos()
                                + ((AbstractContainerScreenAccessor) this).inventorytools$imageHeight() + 2,
                        34, 16)
                .build();
        ((ScreenAccessor) this).inventorytools$addRenderableWidget(button);
    }
}
