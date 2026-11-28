package dev.rickebo.inventorytools.mixin;

import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(AbstractContainerScreen.class)
public interface AbstractContainerScreenAccessor {
    @Accessor("leftPos") int inventorytools$leftPos();
    @Accessor("topPos") int inventorytools$topPos();
    @Accessor("imageWidth") int inventorytools$imageWidth();
    @Accessor("imageHeight") int inventorytools$imageHeight();
}
