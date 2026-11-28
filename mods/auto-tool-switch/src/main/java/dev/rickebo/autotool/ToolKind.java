package dev.rickebo.autotool;

import java.util.EnumSet;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;

/** Intent categories only; mining performance still comes from actual components. */
public enum ToolKind {
    PICKAXE, SHOVEL, AXE, HOE, OTHER;

    public static ToolKind of(ItemStack stack) {
        var kinds = EnumSet.noneOf(ToolKind.class);
        if (stack.is(ItemTags.PICKAXES)) kinds.add(PICKAXE);
        if (stack.is(ItemTags.SHOVELS)) kinds.add(SHOVEL);
        if (stack.is(ItemTags.AXES)) kinds.add(AXE);
        if (stack.is(ItemTags.HOES)) kinds.add(HOE);
        return kinds.size() == 1 ? kinds.iterator().next() : OTHER;
    }

    public static ToolKind forBlock(BlockState state) {
        var kinds = EnumSet.noneOf(ToolKind.class);
        if (state.is(BlockTags.MINEABLE_WITH_PICKAXE)) kinds.add(PICKAXE);
        if (state.is(BlockTags.MINEABLE_WITH_SHOVEL)) kinds.add(SHOVEL);
        if (state.is(BlockTags.MINEABLE_WITH_AXE)) kinds.add(AXE);
        if (state.is(BlockTags.MINEABLE_WITH_HOE)) kinds.add(HOE);
        return kinds.size() == 1 ? kinds.iterator().next() : OTHER;
    }
}
