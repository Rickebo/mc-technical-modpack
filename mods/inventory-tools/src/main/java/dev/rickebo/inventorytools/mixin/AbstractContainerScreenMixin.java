package dev.rickebo.inventorytools.mixin;

import dev.rickebo.inventorytools.InventoryTools;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

@Mixin(AbstractContainerScreen.class)
public abstract class AbstractContainerScreenMixin {
    @Inject(method = "init", at = @At("TAIL"))
    private void inventorytools$chestSortButton(CallbackInfo ci) {
        if (!((Object) this instanceof ContainerScreen)) return;
        var screen = (AbstractContainerScreenAccessor) this;
        var button = Button.builder(Component.translatable("inventory_tools.button.sort"),
                clicked -> InventoryTools.INSTANCE.sortFromChestScreen())
                .bounds(screen.inventorytools$leftPos() + screen.inventorytools$imageWidth() - 39,
                        screen.inventorytools$topPos() + 4, 34, 12)
                .tooltip(Tooltip.create(Component.translatable("inventory_tools.button.sortChest")))
                .build();
        ((ScreenAccessor) this).inventorytools$addRenderableWidget(button);
    }

    @Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true)
    private void inventorytools$protectCursor(MouseButtonEvent event, boolean doubleClick,
                                               CallbackInfoReturnable<Boolean> cir) {
        if (InventoryTools.INSTANCE.shouldBlockContainerInput()) cir.setReturnValue(true);
        else InventoryTools.INSTANCE.onContainerInteraction();
    }

    @Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true)
    private void inventorytools$protectCursor(KeyEvent event, CallbackInfoReturnable<Boolean> cir) {
        if (InventoryTools.INSTANCE.shouldBlockContainerInput() && event.key() != InputConstants.KEY_ESCAPE)
            cir.setReturnValue(true);
        else InventoryTools.INSTANCE.onContainerInteraction();
    }
    @Inject(method = "mouseReleased", at = @At("HEAD"))
    private void inventorytools$releaseActivity(MouseButtonEvent event, CallbackInfoReturnable<Boolean> cir) {
        InventoryTools.INSTANCE.onContainerInteraction();
    }

    @Inject(method = "mouseDragged", at = @At("HEAD"))
    private void inventorytools$dragActivity(MouseButtonEvent event, double dx, double dy,
                                            CallbackInfoReturnable<Boolean> cir) {
        InventoryTools.INSTANCE.onContainerInteraction();
    }

}
