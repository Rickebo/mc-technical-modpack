package dev.rickebo.audioutils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.google.gson.JsonParser;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class BlockSoundAttributionTest {
    @BeforeAll static void bootstrapRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void sharedDispenserEventsUseTheBlockAtTheirExactPosition() {
        assertEquals("minecraft:dispenser", BlockSoundAttribution.specialBlockId(
                SoundEvents.DISPENSER_DISPENSE.location(), Blocks.DISPENSER.defaultBlockState()));
        assertEquals("minecraft:dropper", BlockSoundAttribution.specialBlockId(
                SoundEvents.DISPENSER_DISPENSE.location(), Blocks.DROPPER.defaultBlockState()));
        assertEquals("minecraft:dropper", BlockSoundAttribution.specialBlockId(
                SoundEvents.DISPENSER_FAIL.location(), Blocks.DROPPER.defaultBlockState()));
        assertNull(BlockSoundAttribution.specialBlockId(
                SoundEvents.DISPENSER_DISPENSE.location(), Blocks.STONE.defaultBlockState()));
    }

    @Test void specialSourcesAreResolvedOnlyForMatchingBlocks() {
        assertEquals("minecraft:lever", BlockSoundAttribution.specialBlockId(
                SoundEvents.LEVER_CLICK.location(), Blocks.LEVER.defaultBlockState()));
        assertEquals("minecraft:sticky_piston", BlockSoundAttribution.specialBlockId(
                SoundEvents.PISTON_EXTEND.location(), Blocks.STICKY_PISTON.defaultBlockState()));
        assertNull(BlockSoundAttribution.specialBlockId(
                SoundEvents.PISTON_EXTEND.location(), Blocks.PISTON_HEAD.defaultBlockState()));
    }

    @Test void blockVolumeOverridesAreClampedAndSparseAtDefault() {
        AudioConfig config = new AudioConfig();
        assertEquals(100, config.getBlockVolume("minecraft:dispenser"));
        config.setBlockVolume("minecraft:dispenser", 25);
        assertEquals(25, config.getBlockVolume("minecraft:dispenser"));
        config.setBlockVolume("minecraft:dropper", -10);
        assertEquals(0, config.getBlockVolume("minecraft:dropper"));
        config.setBlockVolume("minecraft:dispenser", 120);
        assertEquals(100, config.getBlockVolume("minecraft:dispenser"));
        assertEquals(1, config.blockVolumes.size());
    }

    @Test void malformedAndUnknownBlockOverridesAreDiscarded() {
        var parsed = AudioConfig.parseBlockVolumes(JsonParser.parseString("""
                {"minecraft:dispenser": -5, "minecraft:dropper": 130, "minecraft:stone": "loud",
                 "not a block id": 20, "minecraft:air": 100}
                """));
        assertEquals(java.util.Map.of("minecraft:dispenser", 0), parsed);
    }
}
