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

@Mixin(AbstractContainerScreen.class)
public abstract class InventoryScreenMixin {
    @Inject(method = "init", at = @At("TAIL"))
    private void inventorytools$addSortButton(CallbackInfo ci) {
        if (!((Object) this instanceof InventoryScreen)) return;
        var button = Button.builder(Component.translatable("inventory_tools.button.sort"),
                clicked -> InventoryTools.INSTANCE.sortFromInventoryScreen())
                .bounds(((AbstractContainerScreenAccessor) this).inventorytools$leftPos()
                                + ((AbstractContainerScreenAccessor) this).inventorytools$imageWidth() - 39,
                        ((AbstractContainerScreenAccessor) this).inventorytools$topPos()
                                + ((AbstractContainerScreenAccessor) this).inventorytools$imageHeight() + 2,
                        34, 16)
                .build();
        ((ScreenAccessor) this).inventorytools$addRenderableWidget(button);
        if (InventoryTools.INSTANCE.isDepositMarking()) {
            int left = ((AbstractContainerScreenAccessor) this).inventorytools$leftPos();
            int top = ((AbstractContainerScreenAccessor) this).inventorytools$topPos();
            int width = ((AbstractContainerScreenAccessor) this).inventorytools$imageWidth();
            int height = ((AbstractContainerScreenAccessor) this).inventorytools$imageHeight();
            var cancel = Button.builder(Component.translatable("inventory_tools.button.cancelDeposit"),
                    clicked -> InventoryTools.INSTANCE.cancelDepositMarkingFromButton())
                    .bounds(left + width - 91, top + height + 2, 50, 16)
                    .build();
            ((ScreenAccessor) this).inventorytools$addRenderableWidget(cancel);
        }
    }
}
