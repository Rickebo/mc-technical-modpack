package dev.rickebo.inventorytools.mixin;

import net.minecraft.client.gui.components.inventory.SlotGroup;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.List;

@Mixin(AbstractContainerScreen.class)
public interface AbstractContainerScreenAccessor {
    @Accessor("leftPos") int inventorytools$leftPos();
    @Accessor("topPos") int inventorytools$topPos();
    @Accessor("imageWidth") int inventorytools$imageWidth();
    @Accessor("imageHeight") int inventorytools$imageHeight();
    @Accessor("slotGroups") List<SlotGroup> inventorytools$slotGroups();
}
