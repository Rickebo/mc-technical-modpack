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
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.inventory.Slot;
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
        if (InventoryTools.INSTANCE.isDepositMarking()) {
            var screen = (AbstractContainerScreen<?>) (Object) this;
            if (!InventoryTools.INSTANCE.isDepositCancelButtonClick(screen, event)) {
                InventoryTools.INSTANCE.interceptDepositClick(screen, event);
                cir.setReturnValue(true);
            }
        }
        else if (InventoryTools.INSTANCE.isChestWorkflowActive()) {
            InventoryTools.INSTANCE.onContainerInteraction();
            cir.setReturnValue(true);
        }
        else if (InventoryTools.INSTANCE.shouldBlockContainerInput()) cir.setReturnValue(true);
        else if (InventoryTools.INSTANCE.interceptReservationClick((AbstractContainerScreen<?>) (Object) this, event))
            cir.setReturnValue(true);
        else InventoryTools.INSTANCE.onContainerInteraction();
    }

    @Inject(method = "extractSlots", at = @At("TAIL"))
    private void inventorytools$reservationMarker(GuiGraphicsExtractor graphics, CallbackInfo ci) {
        var screen = (AbstractContainerScreen<?>) (Object) this;
        var accessor = (AbstractContainerScreenAccessor) this;
        for (Slot slot : screen.getMenu().slots) {
            if (!slot.isActive()) continue;
            var remembered = InventoryTools.INSTANCE.reservationMarker(screen, slot);
            // SlotWidget renders at leftPos + slot.x and topPos + slot.y.
            int x = accessor.inventorytools$leftPos() + slot.x;
            int y = accessor.inventorytools$topPos() + slot.y;
            if (InventoryTools.INSTANCE.isDepositMarking()
                    && screen instanceof net.minecraft.client.gui.screens.inventory.InventoryScreen
                    && InventoryTools.INSTANCE.isDepositMarked(slot)) {
                graphics.fill(x + 1, y + 1, x + 8, y + 8, 0xFF2D8C59);
                graphics.text(net.minecraft.client.Minecraft.getInstance().font, "D", x + 2, y, 0xFFFFFFFF);
            }
            if (remembered.isEmpty()) continue;
            if (slot.getItem().isEmpty()) graphics.fakeItem(remembered, x, y);
            int color = InventoryTools.INSTANCE.reservationConflict(screen, slot) ? 0xFFD63F3F : 0xFF397750;
            graphics.fill(x + 9, y, x + 16, y + 8, color);
            graphics.text(net.minecraft.client.Minecraft.getInstance().font, "R", x + 10, y, 0xFFFFFFFF);
        }
    }

    @Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true)
    private void inventorytools$protectCursor(KeyEvent event, CallbackInfoReturnable<Boolean> cir) {
        if (InventoryTools.INSTANCE.isDepositMarking()) {
            if (event.key() != InputConstants.KEY_ESCAPE && event.key() != InputConstants.KEY_E) cir.setReturnValue(true);
            else InventoryTools.INSTANCE.onContainerInteraction();
        } else if (InventoryTools.INSTANCE.isChestWorkflowActive()) {
            InventoryTools.INSTANCE.onContainerInteraction();
            boolean closeKey = event.key() == InputConstants.KEY_ESCAPE || event.key() == InputConstants.KEY_E;
            boolean chatKey = event.key() == InputConstants.KEY_T || event.key() == InputConstants.KEY_SLASH;
            if (!InventoryTools.INSTANCE.canCloseDuringWorkflow() && closeKey) cir.setReturnValue(true);
            else if (!closeKey && !chatKey) cir.setReturnValue(true);
        }
        else if (InventoryTools.INSTANCE.shouldBlockContainerInput() && event.key() != InputConstants.KEY_ESCAPE)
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

    @Inject(method = "removed", at = @At("TAIL"))
    private void inventorytools$inventoryClosed(CallbackInfo ci) {
        if ((Object) this instanceof net.minecraft.client.gui.screens.inventory.InventoryScreen)
            InventoryTools.INSTANCE.inventoryScreenRemoved();
    }

}
