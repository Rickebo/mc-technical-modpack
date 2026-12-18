package dev.rickebo.audioutils;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DispenserBlock;
import net.minecraft.world.level.block.sounds.BlockSoundSet;
import net.minecraft.world.level.block.state.BlockState;

/** Resolves block sounds only when the current client blockstate makes the source unambiguous. */
public final class BlockSoundAttribution {
    private BlockSoundAttribution() { }

    public static float volumeMultiplier(SoundInstance sound) {
        AudioConfig config = AudioUtilsClient.config;
        if (config == null || !config.enabled || config.blockVolumes == null || config.blockVolumes.isEmpty()
                || sound.getSource() != SoundSource.BLOCKS) return 1.0F;
        Minecraft client = Minecraft.getInstance();
        if (client.level == null) return 1.0F;

        BlockPos pos = BlockPos.containing(sound.getX(), sound.getY(), sound.getZ());
        BlockState state = client.level.getBlockState(pos);
        Identifier event = sound.getIdentifier();
        boolean dispenserLaunch = is(event, SoundEvents.DISPENSER_LAUNCH.value());
        if (state.isAir() && !dispenserLaunch) return 1.0F;

        // Level events 1000/1001 use the same sound for dispensers and droppers. Their
        // exact event position lets the current state distinguish the two safely.
        String blockId = specialBlockId(event, state);
        if (blockId == null && dispenserLaunch) blockId = dispenserLaunchSource(client.level, pos);
        if (blockId == null && !state.isAir() && matchesCurrentSounds(event, state.getSounds(client.level)))
            blockId = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        return blockId == null ? 1.0F : config.getBlockVolume(blockId) / 100.0F;
    }

    /** Finds the dispenser when its native launch sound is emitted just beyond its facing face. */
    private static String dispenserLaunchSource(ClientLevel level, BlockPos soundPos) {
        for (Direction direction : Direction.values()) {
            BlockPos dispenserPos = soundPos.relative(direction.getOpposite());
            BlockState dispenser = level.getBlockState(dispenserPos);
            if (dispenser.is(Blocks.DISPENSER) && dispenser.getValue(DispenserBlock.FACING) == direction)
                return "minecraft:dispenser";
        }
        return null;
    }

    static String specialBlockId(Identifier event, BlockState state) {
        if (is(event, SoundEvents.DISPENSER_DISPENSE) || is(event, SoundEvents.DISPENSER_FAIL)) {
            if (state.is(Blocks.DISPENSER) || state.is(Blocks.DROPPER))
                return BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        }
        if (is(event, SoundEvents.DISPENSER_LAUNCH.value()) && state.is(Blocks.DISPENSER))
            return "minecraft:dispenser";
        if (is(event, SoundEvents.LEVER_CLICK) && state.is(Blocks.LEVER))
            return "minecraft:lever";
        if ((is(event, SoundEvents.PISTON_EXTEND) || is(event, SoundEvents.PISTON_CONTRACT))
                && (state.is(Blocks.PISTON) || state.is(Blocks.STICKY_PISTON)))
            return BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        return null;
    }

    private static boolean matchesCurrentSounds(Identifier event, BlockSoundSet sounds) {
        return sounds.stepSound().filter(sound -> is(event, sound.value())).isPresent()
                || sounds.breakSound().filter(sound -> is(event, sound.value())).isPresent()
                || sounds.placeSound().filter(sound -> is(event, sound.value())).isPresent()
                || sounds.hitSound().filter(sound -> is(event, sound.value())).isPresent()
                || sounds.fallSound().filter(sound -> is(event, sound.value())).isPresent();
    }

    private static boolean is(Identifier id, SoundEvent event) {
        return id.equals(event.location());
    }
}
