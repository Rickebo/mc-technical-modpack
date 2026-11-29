package dev.rickebo.audioutils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.Gson;
import java.util.List;
import net.minecraft.server.Bootstrap;
import net.minecraft.SharedConstants;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class AudioSoundFilterTest {
    @BeforeAll static void bootstrapRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void endermanUniquePositionalEventsRequireTheHostileSource() {
        AudioConfig config = new AudioConfig();
        config.mutedEntityTypes.add("minecraft:enderman");
        var stare = Identifier.fromNamespaceAndPath("minecraft", "entity.enderman.stare");
        var teleport = Identifier.fromNamespaceAndPath("minecraft", "entity.enderman.teleport");
        assertTrue(AudioSoundFilter.isUnattributedMobEventMuted(stare, SoundSource.HOSTILE, config));
        assertTrue(AudioSoundFilter.isUnattributedMobEventMuted(teleport, SoundSource.HOSTILE, config));
        assertFalse(AudioSoundFilter.isUnattributedMobEventMuted(teleport, SoundSource.PLAYERS, config));
        assertFalse(AudioSoundFilter.isUnattributedMobEventMuted(teleport, SoundSource.NEUTRAL, config));
    }

    @Test void ordinaryMobPrefixesAndVerifiedAliasesResolveToMobTypes() {
        AudioConfig config = new AudioConfig();
        config.mutedEntityTypes = List.of("minecraft:blaze", "minecraft:ender_dragon", "minecraft:parrot",
                "minecraft:zombie", "minecraft:villager", "minecraft:parched", "minecraft:cow",
                "minecraft:pufferfish", "minecraft:wolf", "minecraft:horse");
        assertTrue(unattributed("entity.blaze.burn", SoundSource.HOSTILE, config));
        assertTrue(unattributed("entity.ender_dragon.flap", SoundSource.HOSTILE, config));
        assertTrue(unattributed("entity.parrot.imitate.blaze", SoundSource.PLAYERS, config));
        assertTrue(unattributed("entity.husk.ambient", SoundSource.HOSTILE,
                withMuted("minecraft:husk")));
        assertTrue(unattributed("entity.villager.ambient", SoundSource.NEUTRAL,
                withMuted("minecraft:villager", "minecraft:wandering_trader")));
        assertTrue(unattributed("entity.parched.ambient", SoundSource.HOSTILE, config));
        assertTrue(unattributed("entity.puffer_fish.flop", SoundSource.NEUTRAL, config));
        assertTrue(unattributed("entity.wolf_angry.growl", SoundSource.NEUTRAL, config));
        assertTrue(unattributed("entity.baby_horse.ambient", SoundSource.NEUTRAL,
                withMuted("minecraft:camel", "minecraft:camel_husk", "minecraft:donkey", "minecraft:horse",
                        "minecraft:llama", "minecraft:mule", "minecraft:skeleton_horse", "minecraft:trader_llama",
                        "minecraft:zombie_horse")));
        assertTrue(unattributed("entity.ghastling.ambient", SoundSource.NEUTRAL, withMuted("minecraft:happy_ghast")));
        assertTrue(unattributed("entity.small_sulfur_cube.hurt", SoundSource.NEUTRAL, withMuted("minecraft:sulfur_cube")));
        assertTrue(unattributed("entity.cow_moody.ambient", SoundSource.NEUTRAL,
                withMuted("minecraft:cow", "minecraft:mooshroom")));
        assertFalse(unattributed("entity.zombie.ambient", SoundSource.HOSTILE, config));
        assertFalse(unattributed("entity.blaze.burn", SoundSource.PLAYERS, config));
        assertFalse(unattributed("entity.husk.ambient", SoundSource.NEUTRAL, config));
        assertFalse(unattributed("entity.zombie.ambient", SoundSource.BLOCKS, config));
        assertFalse(unattributed("othermod:entity.blaze.burn", SoundSource.HOSTILE, config));
    }

    @Test void aliasesAndFamiliesDoNotExpandUniqueVariantPrefixes() {
        AudioConfig config = withMuted("minecraft:zombie", "minecraft:drowned");
        assertFalse(unattributed("entity.husk.ambient", SoundSource.HOSTILE, config));
        assertFalse(unattributed("entity.zombie.ambient", SoundSource.HOSTILE, config));
        config.mutedEntityTypes.addAll(List.of("minecraft:husk", "minecraft:zombie_villager", "minecraft:zombified_piglin"));
        assertTrue(unattributed("entity.zombie.ambient", SoundSource.HOSTILE, config));
    }

    @Test void ambiguousFamilyFailsOpenUnlessEveryMemberIsMuted() {
        AudioConfig config = withMuted("minecraft:cow");
        assertFalse(unattributed("entity.cow.ambient", SoundSource.NEUTRAL, config));
        config.mutedEntityTypes.add("minecraft:mooshroom");
        assertTrue(unattributed("entity.cow.ambient", SoundSource.NEUTRAL, config));
    }

    @Test void genericHostileOwnerUsesOnlyTheNearbyHostileMobCatalog() {
        assertTrue(MobSoundAttribution.candidatesFor("minecraft", "hostile").contains("minecraft:giant"));
        assertFalse(unattributed("entity.hostile.hurt", SoundSource.NEUTRAL, withAllHostilesMuted()));
        assertTrue(unattributed("entity.hostile.hurt", SoundSource.HOSTILE, withAllHostilesMuted()));
    }

    @Test void disabledMasterKeepsAllEventsAudibleAndSettingsPersistAsIds() {
        AudioConfig config = new AudioConfig();
        config.enabled = false;
        config.mutedEntityTypes = List.of("minecraft:enderman", "minecraft:villager");
        assertFalse(unattributed("entity.enderman.stare", SoundSource.HOSTILE, config));

        AudioConfig loaded = new Gson().fromJson(new Gson().toJson(config), AudioConfig.class);
        assertFalse(loaded.enabled);
        assertEquals(List.of("minecraft:enderman", "minecraft:villager"), loaded.mutedEntityTypes);
    }

    private static boolean unattributed(String path, SoundSource source, AudioConfig config) {
        String[] parts = path.split(":", 2);
        Identifier sound = parts.length == 2
                ? Identifier.fromNamespaceAndPath(parts[0], parts[1])
                : Identifier.fromNamespaceAndPath("minecraft", path);
        return AudioSoundFilter.isUnattributedMobEventMuted(sound, source, config);
    }

    private static AudioConfig withMuted(String... ids) {
        AudioConfig config = new AudioConfig();
        config.mutedEntityTypes = new java.util.ArrayList<>(List.of(ids));
        return config;
    }

    private static AudioConfig withAllHostilesMuted() {
        return withMuted(MobTypeCatalog.hostileIds().toArray(String[]::new));
    }
}
