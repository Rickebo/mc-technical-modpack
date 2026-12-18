package dev.rickebo.audioutils;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.bee.Bee;
import net.minecraft.world.entity.monster.Enderman;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.client.resources.sounds.EntityBoundSoundInstance;
import net.minecraft.client.resources.sounds.RidingEntitySoundInstance;
import net.minecraft.client.resources.sounds.BeeSoundInstance;
import net.minecraft.client.resources.sounds.GuardianAttackSoundInstance;
import net.minecraft.client.resources.sounds.SnifferSoundInstance;
import net.minecraft.client.resources.sounds.MinecartSoundInstance;
import net.minecraft.client.resources.sounds.RidingMinecartSoundInstance;
import net.minecraft.client.resources.sounds.BeeFlyingSoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.resources.Identifier;
import org.slf4j.LoggerFactory;

/** Real SoundEngine dispatch tests with a silent OpenAL device. */
public final class AudioGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        AudioConfig oldConfig = AudioUtilsClient.config;

        try (var server = context.worldBuilder().createServer(); var connection = server.connect()) {
            connection.waitForChunksDownload();
            server.runCommand("gamemode survival @a");
            server.runCommand("fill -8 79 -8 16 79 8 minecraft:stone");
            server.runCommand("tp @a 0.5 80 0.5");
            AtomicInteger endermanId = new AtomicInteger(-1);
            AtomicInteger cowId = new AtomicInteger(-1);
            AtomicInteger mooshroomId = new AtomicInteger(-1);
            AtomicInteger zombieId = new AtomicInteger(-1);
            AtomicInteger villagerId = new AtomicInteger(-1);
            AtomicInteger giantId = new AtomicInteger(-1);
            AtomicInteger beeId = new AtomicInteger(-1);
            server.runOnServer(s -> {
                var level = connection.getServerLevel();
                Enderman enderman = (Enderman) entityType("minecraft:enderman").create(level, EntitySpawnReason.COMMAND);
                enderman.setNoAi(true);
                enderman.setPos(2.5, 80, 0.5);
                level.addFreshEntity(enderman);
                endermanId.set(enderman.getId());

                Entity cow = entityType("minecraft:cow").create(level, EntitySpawnReason.COMMAND);
                ((Mob) cow).setNoAi(true);
                cow.setPos(4.5, 80, 0.5);
                level.addFreshEntity(cow);
                cowId.set(cow.getId());

                Entity mooshroom = entityType("minecraft:mooshroom").create(level, EntitySpawnReason.COMMAND);
                ((Mob) mooshroom).setNoAi(true);
                mooshroom.setPos(5.5, 80, 0.5);
                level.addFreshEntity(mooshroom);
                mooshroomId.set(mooshroom.getId());

                Entity zombie = entityType("minecraft:zombie").create(level, EntitySpawnReason.COMMAND);
                ((Mob) zombie).setNoAi(true);
                zombie.setPos(8.5, 80, 0.5);
                level.addFreshEntity(zombie);
                zombieId.set(zombie.getId());

                Entity villager = entityType("minecraft:villager").create(level, EntitySpawnReason.COMMAND);
                ((Mob) villager).setNoAi(true);
                villager.setPos(10.5, 80, 0.5);
                level.addFreshEntity(villager);
                villagerId.set(villager.getId());

                Entity giant = entityType("minecraft:giant").create(level, EntitySpawnReason.COMMAND);
                ((Mob) giant).setNoAi(true);
                giant.setPos(13.5, 80, 0.5);
                level.addFreshEntity(giant);
                giantId.set(giant.getId());

                Bee bee = (Bee) entityType("minecraft:bee").create(level, EntitySpawnReason.COMMAND);
                bee.setPos(6.5, 80, 0.5);
                level.addFreshEntity(bee);
                beeId.set(bee.getId());
            });
            connection.waitForClientboundPackets();
            context.waitTicks(3);

            // MaLiLib reloads its config on world join, so install fixture config after connecting.
            context.runOnClient(mc -> {
                AudioUtilsClient.config = new AudioConfig();
                AudioUtilsClient.config.enabled = true;
                AudioUtilsClient.config.mutedEntityTypes.add("minecraft:enderman");
                AudioUtilsClient.config.mutedEntityTypes.add("minecraft:zombie");
                AudioUtilsClient.config.mutedEntityTypes.add("minecraft:villager");
                AudioUtilsClient.config.mutedEntityTypes.add("minecraft:cow");
                AudioUtilsClient.config.mutedEntityTypes.add("minecraft:giant");
                if (!AudioSoundFilter.isUnattributedMobEventMuted(
                        Identifier.fromNamespaceAndPath("minecraft", "entity.enderman.stare"),
                        SoundSource.HOSTILE, AudioUtilsClient.config))
                    throw new AssertionError("Enderman positional test predicate was not configured: "
                            + AudioUtilsClient.config.mutedEntityTypes);
                AudioSoundFilter.resetTestProbe();
                AudioSoundFilter.enableTestProbe(true);
                verifyAccessorTargets();
            });

            verifyOtherSoundVolumeControls(context);

            String directStareDispatch = localSound(context, 2.5, 80, 0.5,
                    SoundEvents.ENDERMAN_STARE, SoundSource.HOSTILE);
            requireDispatch(directStareDispatch, "minecraft:entity.enderman.stare", SoundSource.HOSTILE, true,
                    "direct ClientLevel.playLocalSound");

            AtomicReference<String> actualStareDispatch = new AtomicReference<>("none");
            context.runOnClient(mc -> {
                Enderman local = (Enderman) mc.level.getEntity(endermanId.get());
                if (local == null) throw new AssertionError("client did not receive Enderman fixture id=" + endermanId.get());
                if (local.isSilent()) throw new AssertionError("Enderman fixture unexpectedly silent");
                setLastStareSound(local, local.tickCount - 401);
                local.playStareSound();
                actualStareDispatch.set(AudioSoundFilter.lastDispatch());
            });
            requireDispatch(actualStareDispatch.get(), "minecraft:entity.enderman.stare", SoundSource.HOSTILE, true,
                    "actual Enderman.playStareSound positional dispatch");

            // Vanilla sends these entity.playSound events as positional sound packets.
            SoundEvent[] endermanEvents = {SoundEvents.ENDERMAN_AMBIENT, SoundEvents.ENDERMAN_HURT,
                    SoundEvents.ENDERMAN_DEATH, SoundEvents.ENDERMAN_SCREAM};
            int[] beforeEndermanEvents = java.util.Arrays.stream(endermanEvents)
                    .mapToInt(event -> AudioSoundFilter.eventDispatchCount(
                            BuiltInRegistries.SOUND_EVENT.getKey(event), SoundSource.HOSTILE, true))
                    .toArray();
            server.runOnServer(s -> {
                Enderman enderman = (Enderman) connection.getServerLevel().getEntity(endermanId.get());
                for (SoundEvent sound : endermanEvents)
                    enderman.playSound(sound, 1.0F, 1.0F);
            });
            connection.waitForClientboundPackets();
            context.waitTicks(3);
            for (int index = 0; index < endermanEvents.length; index++) {
                int current = AudioSoundFilter.eventDispatchCount(
                        BuiltInRegistries.SOUND_EVENT.getKey(endermanEvents[index]), SoundSource.HOSTILE, true);
                if (current <= beforeEndermanEvents[index])
                    throw new AssertionError("server Enderman positional event was not suppressed: "
                            + BuiltInRegistries.SOUND_EVENT.getKey(endermanEvents[index]) + " last="
                            + AudioSoundFilter.lastDispatch());
            }

            // Replay the actual stare path after resetting the probe.
            actualStareDispatch.set("none");
            context.runOnClient(mc -> {
                Enderman enderman = (Enderman) mc.level.getEntity(endermanId.get());
                if (enderman == null) throw new AssertionError("client did not receive Enderman fixture");
                setLastStareSound(enderman, enderman.tickCount - 401);
                enderman.playStareSound();
                actualStareDispatch.set(AudioSoundFilter.lastDispatch());
            });
            requireDispatch(actualStareDispatch.get(), "minecraft:entity.enderman.stare", SoundSource.HOSTILE, true,
                    "replayed Enderman.playStareSound positional dispatch");

            // The vanilla teleport method emits at origin and destination, both owned by the Enderman.
            int beforeTeleport = AudioSoundFilter.eventDispatchCount(
                    Identifier.parse("minecraft:entity.enderman.teleport"), SoundSource.HOSTILE, true);
            server.runOnServer(s -> {
                Enderman enderman = (Enderman) connection.getServerLevel().getEntity(endermanId.get());
                if (!enderman.teleport(9.5, 80, 0.5)) throw new AssertionError("Enderman fixture could not teleport");
            });
            connection.waitForClientboundPackets();
            context.waitTicks(3);
            if (AudioSoundFilter.eventDispatchCount(Identifier.parse("minecraft:entity.enderman.teleport"),
                    SoundSource.HOSTILE, true) <= beforeTeleport)
                throw new AssertionError("actual Enderman teleport event was not suppressed: "
                        + AudioSoundFilter.lastDispatch());

            // Exact entity ownership takes precedence over a matching hostile Enderman event ID.
            AtomicReference<String> exactEntityDispatch = new AtomicReference<>("none");
            context.runOnClient(mc -> {
                Entity mooshroom = mc.level.getEntity(mooshroomId.get());
                if (mooshroom == null) throw new AssertionError("client did not receive Mooshroom fixture");
                var sound = new EntityBoundSoundInstance(SoundEvents.ENDERMAN_AMBIENT, SoundSource.HOSTILE,
                        1.0F, 1.0F, mooshroom, 42L);
                mc.getSoundManager().play(sound);
                exactEntityDispatch.set(AudioSoundFilter.lastDispatch());
                ((dev.rickebo.audioutils.mixin.AbstractTickableSoundAccessor) sound).audioUtils$stop();
                mc.getSoundManager().stop(sound);
            });
            requireDispatch(exactEntityDispatch.get(), "minecraft:entity.enderman.ambient", SoundSource.HOSTILE,
                    false, "Mooshroom-bound Enderman event");

            // Generic positional events identify ordinary mob types from the sound-event prefix.
            Identifier zombieAmbient = BuiltInRegistries.SOUND_EVENT.getKey(SoundEvents.ZOMBIE_AMBIENT);
            Identifier villagerAmbient = BuiltInRegistries.SOUND_EVENT.getKey(SoundEvents.VILLAGER_AMBIENT);
            int beforeZombie = AudioSoundFilter.eventDispatchCount(zombieAmbient, SoundSource.HOSTILE, true);
            int beforeVillager = AudioSoundFilter.eventDispatchCount(villagerAmbient, SoundSource.NEUTRAL, true);
            server.runOnServer(s -> {
                connection.getServerLevel().getEntity(zombieId.get()).playSound(SoundEvents.ZOMBIE_AMBIENT, 1.0F, 1.0F);
                connection.getServerLevel().getEntity(villagerId.get()).playSound(SoundEvents.VILLAGER_AMBIENT, 1.0F, 1.0F);
            });
            connection.waitForClientboundPackets();
            context.waitTicks(3);
            if (AudioSoundFilter.eventDispatchCount(zombieAmbient, SoundSource.HOSTILE, true) <= beforeZombie
                    || AudioSoundFilter.eventDispatchCount(villagerAmbient, SoundSource.NEUTRAL, true) <= beforeVillager)
                throw new AssertionError("ordinary Zombie and Villager position sounds were not attributed: "
                        + AudioSoundFilter.lastDispatch());

            // Giant's generic HOSTILE event is attributed only when nearby hostiles agree on mute state.
            AudioUtilsClient.config.mutedEntityTypes.remove("minecraft:zombie");
            server.runOnServer(s -> {
                Entity nearbyZombie = entityType("minecraft:zombie").create(connection.getServerLevel(), EntitySpawnReason.COMMAND);
                ((Mob) nearbyZombie).setNoAi(true);
                nearbyZombie.setPos(14.5, 80, 0.5);
                connection.getServerLevel().addFreshEntity(nearbyZombie);
            });
            connection.waitForClientboundPackets();
            context.waitTicks(2);
            String mixedHostileDispatch = localEntitySound(context, giantId.get(),
                    soundEvent("minecraft:entity.hostile.hurt"), SoundSource.HOSTILE);
            if (!mixedHostileDispatch.contains("suppressed=false"))
                throw new AssertionError("generic HOSTILE event was muted despite a nearby unmuted Zombie: "
                        + mixedHostileDispatch);

            context.runOnClient(mc -> AudioUtilsClient.config.mutedEntityTypes.add("minecraft:zombie"));
            String mutedHostileDispatch = localEntitySound(context, giantId.get(),
                    soundEvent("minecraft:entity.hostile.hurt"), SoundSource.HOSTILE);
            if (!mutedHostileDispatch.contains("suppressed=true"))
                throw new AssertionError("generic HOSTILE event was not muted when nearby mobs were all muted: "
                        + mutedHostileDispatch);

            // A shared Cow prefix with mixed family settings stays audible when both family members are nearby.
            context.runOnClient(mc -> mc.level.getEntity(mooshroomId.get()).setPos(20.5, 80, 0.5));
            String distantMooshroomCowDispatch = localEntitySound(context, cowId.get(),
                    soundEvent("minecraft:entity.cow.ambient"), SoundSource.NEUTRAL);
            if (!distantMooshroomCowDispatch.contains("suppressed=true"))
                throw new AssertionError("a distant unmuted Mooshroom affected the nearby muted Cow: "
                        + distantMooshroomCowDispatch);

            context.runOnClient(mc -> mc.level.getEntity(mooshroomId.get()).setPos(5.5, 80, 0.5));
            String ambiguousCowDispatch = localEntitySound(context, cowId.get(),
                    soundEvent("minecraft:entity.cow.ambient"), SoundSource.NEUTRAL);
            if (!ambiguousCowDispatch.contains("suppressed=false"))
                throw new AssertionError("shared Cow sound was muted despite a nearby unmuted Mooshroom; last="
                        + ambiguousCowDispatch + " family=" + describeFamily(context, cowId.get(), mooshroomId.get()));

            context.runOnClient(mc -> AudioUtilsClient.config.mutedEntityTypes.add("minecraft:mooshroom"));
            String mutedCowDispatch = localEntitySound(context, cowId.get(),
                    soundEvent("minecraft:entity.cow.ambient"), SoundSource.NEUTRAL);
            if (!mutedCowDispatch.contains("suppressed=true"))
                throw new AssertionError("shared Cow sound was not muted when all nearby family members were muted: "
                        + mutedCowDispatch);

            // Player-owned Enderman teleport audio must remain audible despite its matching ID.
            AtomicReference<String> playerDispatch = new AtomicReference<>("none");
            context.runOnClient(mc -> {
                mc.level.playSeededSound(mc.player, mc.player,
                        Holder.direct(SoundEvents.ENDERMAN_TELEPORT), SoundSource.PLAYERS, 1.0F, 1.0F, 42L);
                playerDispatch.set(AudioSoundFilter.lastDispatch());
            });
            requireDispatch(playerDispatch.get(), "minecraft:entity.enderman.teleport", SoundSource.PLAYERS,
                    false, "player Ender Pearl teleport sound");

            // Verify the entity-associated Bee loop can be stopped after its type is muted.
            AtomicReference<BeeFlyingSoundInstance> activeBeeLoop = new AtomicReference<>();
            context.runOnClient(mc -> {
                Bee bee = (Bee) mc.level.getEntity(beeId.get());
                if (bee == null) throw new AssertionError("client did not receive Bee fixture");
                var loop = new BeeFlyingSoundInstance(bee);
                SoundManager manager = mc.getSoundManager();
                manager.play(loop);
                if (!manager.isActive(loop)) throw new AssertionError("Bee loop did not start for active-sound test");
                AudioUtilsClient.config.mutedEntityTypes.add("minecraft:bee");
                if (!AudioSoundFilter.shouldMute(loop)) throw new AssertionError("Bee loop was not attributed to its Bee");
                AudioSoundFilter.stopMutedActiveSounds();
                if (!loop.isStopped()) throw new AssertionError("muting Bee did not stop its tickable sound instance");
                activeBeeLoop.set(loop);
            });
            context.waitFor(mc -> !mc.getSoundManager().isActive(activeBeeLoop.get()), 60);
            context.runOnClient(mc -> {
                if (mc.getSoundManager().isActive(activeBeeLoop.get()))
                    throw new AssertionError("muting Bee did not stop its active loop within SoundEngine's deletion window");
                AudioUtilsClient.config.mutedEntityTypes.remove("minecraft:bee");
                Bee bee = (Bee) mc.level.getEntity(beeId.get());
                var resumed = new BeeFlyingSoundInstance(bee);
                if (AudioSoundFilter.shouldMute(resumed)) throw new AssertionError("unmuted Bee still matches the filter");
                mc.getSoundManager().play(resumed);
                if (!mc.getSoundManager().isActive(resumed)) throw new AssertionError("Bee sound did not resume after unmuting");
                ((dev.rickebo.audioutils.mixin.AbstractTickableSoundAccessor) resumed).audioUtils$stop();
                mc.getSoundManager().stop(resumed);
            });
            LoggerFactory.getLogger("audio-utils-test").info(
                    "Entity-bound sounds, Enderman stare/teleport fallbacks, player isolation, and live-loop stop passed.");
        } catch (Exception error) {
            throw new AssertionError("Audio Utils native game test failed", error);
        } finally {
            context.runOnClient(mc -> {
                AudioSoundFilter.enableTestProbe(false);
                AudioUtilsClient.config = oldConfig;
                GuiSettings.refresh();
            });
        }
    }

    private static void requireDispatch(String actual, String event, SoundSource source,
            boolean suppressed, String label) {
        String expected = event + " source=" + source + " suppressed=" + suppressed;
        if (!actual.contains(expected))
            throw new AssertionError(label + " produced the wrong filter dispatch; expected " + expected + ", got " + actual);
    }

    private static void verifyOtherSoundVolumeControls(ClientGameTestContext context) {
        AudioConfig previous = AudioUtilsClient.config;
        BlockPos position = new BlockPos(0, 80, 0);
        String pickupId = OtherSound.EXPERIENCE_ORB_PICKUP.id().toString();
        String levelupId = OtherSound.PLAYER_LEVELUP.id().toString();
        String itemPickupId = OtherSound.ITEM_PICKUP.id().toString();

        try {
            context.runOnClient(mc -> {
                AudioUtilsClient.config = new AudioConfig();
                AudioUtilsClient.config.enabled = true;
            });

            float pickupNormal = playOtherSound(context, SoundEvents.EXPERIENCE_ORB_PICKUP, position);
            float levelupNormal = playOtherSound(context, SoundEvents.PLAYER_LEVELUP, position);
            float itemPickupNormal = playOtherSound(context, SoundEvents.ITEM_PICKUP, position);
            float unrelatedNormal = playOtherSound(context, SoundEvents.UI_BUTTON_CLICK.value(), position);
            requirePositive(pickupNormal, "XP pickup baseline");
            requirePositive(levelupNormal, "level-up baseline");
            requirePositive(itemPickupNormal, "item-pickup baseline");
            requirePositive(unrelatedNormal, "unrelated UI sound baseline");

            context.runOnClient(mc -> AudioUtilsClient.config.setSoundVolume(pickupId, 0));
            float mutedPickup = playOtherSound(context, SoundEvents.EXPERIENCE_ORB_PICKUP, position);
            if (Math.abs(mutedPickup) > 0.001F)
                throw new AssertionError("0% XP pickup volume was not silent: " + mutedPickup);
            assertSameVolume(levelupNormal, playOtherSound(context, SoundEvents.PLAYER_LEVELUP, position),
                    "XP pickup override changed level-up playback");
            assertSameVolume(itemPickupNormal, playOtherSound(context, SoundEvents.ITEM_PICKUP, position),
                    "XP pickup override changed item-pickup playback");

            context.runOnClient(mc -> AudioUtilsClient.config.setSoundVolume(pickupId, 25));
            assertVolumeRatio(pickupNormal, playOtherSound(context, SoundEvents.EXPERIENCE_ORB_PICKUP, position),
                    0.25F, "25% XP pickup playback");

            context.runOnClient(mc -> {
                AudioUtilsClient.config.setSoundVolume(levelupId, 40);
                AudioUtilsClient.config.setSoundVolume(itemPickupId, 0);
            });
            float levelupFortyPercent = playOtherSound(context, SoundEvents.PLAYER_LEVELUP, position);
            assertVolumeRatio(levelupNormal, levelupFortyPercent, 0.40F, "independent level-up override");
            if (Math.abs(playOtherSound(context, SoundEvents.ITEM_PICKUP, position)) > 0.001F)
                throw new AssertionError("0% item-pickup override was not silent");
            assertVolumeRatio(levelupNormal, playOtherSound(context, SoundEvents.PLAYER_LEVELUP, position),
                    0.40F, "item-pickup override changed level-up playback");
            assertSameVolume(unrelatedNormal, playOtherSound(context, SoundEvents.UI_BUTTON_CLICK.value(), position),
                    "Other-sound overrides changed an unrelated UI sound");

            context.runOnClient(mc -> AudioUtilsClient.config.enabled = false);
            assertSameVolume(pickupNormal, playOtherSound(context, SoundEvents.EXPERIENCE_ORB_PICKUP, position),
                    "Master disable did not bypass the XP pickup override");
            context.runOnClient(mc -> AudioUtilsClient.config.enabled = true);

            verifySoundVolumeConfigCompatibility();
            LoggerFactory.getLogger("audio-utils-test").info(
                    "Other sound playback passed: XP pickup 0/25%, independent level-up and item-pickup controls, master bypass, unrelated sound isolation, and config compatibility.");
        } finally {
            context.runOnClient(mc -> {
                AudioVolumeProbe.clear();
                AudioUtilsClient.config = previous;
                GuiSettings.refresh();
            });
        }
    }

    private static float playOtherSound(ClientGameTestContext context, SoundEvent event, BlockPos position) {
        context.runOnClient(mc -> {
            AudioVolumeProbe.watchAt(event.location(), position);
            mc.level.playLocalSound(position, event, SoundSource.PLAYERS, 1.0F, 1.0F, false);
        });
        context.waitTicks(2);
        AtomicReference<Float> volume = new AtomicReference<>();
        context.runOnClient(mc -> volume.set(AudioVolumeProbe.initialVolume()));
        if (volume.get() == null) throw new AssertionError("SoundEngine did not dispatch " + event);
        return volume.get();
    }

    private static void verifySoundVolumeConfigCompatibility() {
        Path configPath = FabricLoader.getInstance().getConfigDir().resolve("audio-utils.json");
        byte[] previousFile;
        try { previousFile = Files.exists(configPath) ? Files.readAllBytes(configPath) : null; }
        catch (java.io.IOException error) { throw new AssertionError("Could not preserve test config", error); }

        try {
            JsonObject sounds = new JsonObject();
            sounds.addProperty(OtherSound.EXPERIENCE_ORB_PICKUP.id().toString(), -10);
            sounds.addProperty(OtherSound.PLAYER_LEVELUP.id().toString(), 35);
            sounds.addProperty(OtherSound.ITEM_PICKUP.id().toString(), 100);
            sounds.addProperty(OtherSound.ITEM_BREAK.id().toString(), 140);
            sounds.addProperty(OtherSound.SHIELD_BLOCK.id().toString(), "25");
            sounds.addProperty(OtherSound.TOTEM_USE.id().toString(), true);
            sounds.addProperty(OtherSound.GENERIC_EAT.id().toString(), "invalid");
            sounds.addProperty("minecraft:ui.button.click", 60);
            sounds.addProperty("Minecraft:" + OtherSound.GENERIC_DRINK.id().getPath(), 50);

            JsonArray mutedEntities = new JsonArray();
            mutedEntities.add("minecraft:enderman");
            JsonObject blocks = new JsonObject();
            blocks.addProperty("minecraft:dispenser", 40);
            blocks.addProperty("minecraft:dropper", 100);
            JsonObject root = new JsonObject();
            root.addProperty("enabled", true);
            root.add("mutedEntityTypes", mutedEntities);
            root.add("blockVolumes", blocks);
            root.add("soundVolumes", sounds);
            Files.writeString(configPath, root.toString());

            AudioConfig loaded = AudioConfig.load();
            if (!loaded.enabled || !loaded.mutedEntityTypes.equals(java.util.List.of("minecraft:enderman")))
                throw new AssertionError("Sound volume parsing changed existing master or mob config fields");
            if (!loaded.blockVolumes.equals(java.util.Map.of("minecraft:dispenser", 40)))
                throw new AssertionError("Sound volume parsing changed existing block overrides: " + loaded.blockVolumes);
            java.util.Map<String, Integer> expected = java.util.Map.of(
                    OtherSound.EXPERIENCE_ORB_PICKUP.id().toString(), 0,
                    OtherSound.PLAYER_LEVELUP.id().toString(), 35);
            if (!loaded.soundVolumes.equals(expected))
                throw new AssertionError("Malformed, unknown, unclamped, or default sound overrides were not handled: "
                        + loaded.soundVolumes);
        } catch (java.io.IOException error) {
            throw new AssertionError("Could not write compatibility fixture", error);
        } finally {
            try {
                if (previousFile == null) Files.deleteIfExists(configPath);
                else Files.write(configPath, previousFile);
            } catch (java.io.IOException error) { throw new AssertionError("Could not restore test config", error); }
        }
    }

    private static void requirePositive(float volume, String label) {
        if (volume <= 0.0F) throw new AssertionError(label + " was not audible: " + volume);
    }

    private static void assertSameVolume(float expected, float actual, String label) {
        if (Math.abs(expected - actual) > Math.max(0.01F, expected * 0.03F))
            throw new AssertionError(label + ": expected " + expected + ", got " + actual);
    }

    private static void assertVolumeRatio(float baseline, float actual, float ratio, String label) {
        if (baseline <= 0.0F || Math.abs(actual / baseline - ratio) > 0.03F)
            throw new AssertionError(label + ": expected ratio " + ratio + ", baseline=" + baseline + ", got=" + actual);
    }

    private static EntityType<?> entityType(String id) {
        return BuiltInRegistries.ENTITY_TYPE.get(Identifier.parse(id))
                .orElseThrow(() -> new AssertionError("Missing entity type " + id)).value();
    }

    private static SoundEvent soundEvent(String id) {
        return BuiltInRegistries.SOUND_EVENT.get(Identifier.parse(id))
                .orElseThrow(() -> new AssertionError("Missing sound event " + id)).value();
    }

    private static String describeFamily(ClientGameTestContext context, int cowId, int mooshroomId) {
        AtomicReference<String> details = new AtomicReference<>("unavailable");
        context.runOnClient(mc -> {
            Entity cow = mc.level.getEntity(cowId);
            Entity mooshroom = mc.level.getEntity(mooshroomId);
            details.set("cow=" + (cow == null ? "missing" : cow.position()) + ", mooshroom="
                    + (mooshroom == null ? "missing" : mooshroom.position()));
        });
        return details.get();
    }

    private static String localEntitySound(ClientGameTestContext context, int entityId,
            SoundEvent sound, SoundSource source) {
        AtomicReference<String> dispatch = new AtomicReference<>("none");
        context.runOnClient(mc -> {
            Entity entity = mc.level.getEntity(entityId);
            if (entity == null) throw new AssertionError("missing sound source entity " + entityId);
            dispatch.set(localSoundOnClient(mc, entity.getX(), entity.getY(), entity.getZ(), sound, source));
        });
        return dispatch.get();
    }

    private static String localSound(ClientGameTestContext context, double x, double y, double z,
            SoundEvent sound, SoundSource source) {
        AtomicReference<String> dispatch = new AtomicReference<>("none");
        context.runOnClient(mc -> dispatch.set(localSoundOnClient(mc, x, y, z, sound, source)));
        return dispatch.get();
    }

    private static String localSoundOnClient(net.minecraft.client.Minecraft mc, double x, double y, double z,
            SoundEvent sound, SoundSource source) {
        mc.level.playLocalSound(x, y, z, sound, source, 1.0F, 1.0F, false);
        return AudioSoundFilter.lastDispatch();
    }

    private static void setLastStareSound(Enderman enderman, int value) {
        try {
            Field field = Enderman.class.getDeclaredField("lastStareSound");
            field.setAccessible(true);
            field.setInt(enderman, value);
        } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
    }

    private static void verifyAccessorTargets() {
        verifyAccessor(EntityBoundSoundInstance.class, dev.rickebo.audioutils.mixin.EntityBoundSoundAccessor.class);
        verifyAccessor(RidingEntitySoundInstance.class, dev.rickebo.audioutils.mixin.RidingEntitySoundAccessor.class);
        verifyAccessor(BeeSoundInstance.class, dev.rickebo.audioutils.mixin.BeeSoundAccessor.class);
        verifyAccessor(GuardianAttackSoundInstance.class, dev.rickebo.audioutils.mixin.GuardianSoundAccessor.class);
        verifyAccessor(SnifferSoundInstance.class, dev.rickebo.audioutils.mixin.SnifferSoundAccessor.class);
        verifyAccessor(MinecartSoundInstance.class, dev.rickebo.audioutils.mixin.MinecartSoundAccessor.class);
        verifyAccessor(RidingMinecartSoundInstance.class, dev.rickebo.audioutils.mixin.RidingMinecartSoundAccessor.class);
    }

    private static void verifyAccessor(Class<?> target, Class<?> accessor) {
        if (!accessor.isAssignableFrom(target))
            throw new AssertionError("Mixin accessor was not applied to " + target.getName());
    }
}
