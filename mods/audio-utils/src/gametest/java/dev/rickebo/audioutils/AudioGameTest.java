package dev.rickebo.audioutils;

import java.lang.reflect.Field;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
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

            context.runOnClient(mc -> mc.level.playLocalSound(2.5, 80, 0.5, SoundEvents.ENDERMAN_STARE,
                    SoundSource.HOSTILE, 1.0F, 1.0F, false));
            context.waitTicks(2);
            if (AudioSoundFilter.suppressedCount() == 0)
                throw new AssertionError("direct ClientLevel.playLocalSound did not reach filter; last dispatch="
                        + AudioSoundFilter.lastDispatch() + " dispatches=" + AudioSoundFilter.dispatchCount());

            context.runOnClient(mc -> {
                Enderman local = (Enderman) mc.level.getEntity(endermanId.get());
                if (local == null) throw new AssertionError("client did not receive Enderman fixture id=" + endermanId.get());
                if (local.isSilent()) throw new AssertionError("Enderman fixture unexpectedly silent");
                setLastStareSound(local, local.tickCount - 401);
                local.playStareSound();
            });
            context.waitTicks(2);
            requireMoreSuppressed(0, "actual Enderman.playStareSound positional dispatch");

            // Server entity.playSound dispatches ambient, hurt, death and scream as entity-ID packets.
            int before = AudioSoundFilter.suppressedCount();
            server.runOnServer(s -> {
                Enderman enderman = (Enderman) connection.getServerLevel().getEntity(endermanId.get());
                for (SoundEvent sound : new SoundEvent[]{SoundEvents.ENDERMAN_AMBIENT, SoundEvents.ENDERMAN_HURT,
                        SoundEvents.ENDERMAN_DEATH, SoundEvents.ENDERMAN_SCREAM})
                    enderman.playSound(sound, 1.0F, 1.0F);
            });
            connection.waitForClientboundPackets();
            context.waitTicks(3);
            if (AudioSoundFilter.suppressedCount() <= before)
                throw new AssertionError("entity-bound Enderman sounds did not reach SoundEngine; last dispatch="
                        + AudioSoundFilter.lastDispatch());

            // Replay the actual stare path after resetting the probe.
            before = AudioSoundFilter.suppressedCount();
            context.runOnClient(mc -> {
                Enderman enderman = (Enderman) mc.level.getEntity(endermanId.get());
                if (enderman == null) throw new AssertionError("client did not receive Enderman fixture");
                setLastStareSound(enderman, enderman.tickCount - 401);
                enderman.playStareSound();
            });
            context.waitTicks(2);
            requireMoreSuppressed(before, "actual Enderman.playStareSound positional dispatch");

            // The vanilla teleport method emits at origin and destination, both owned by the Enderman.
            before = AudioSoundFilter.suppressedCount();
            server.runOnServer(s -> {
                Enderman enderman = (Enderman) connection.getServerLevel().getEntity(endermanId.get());
                if (!enderman.teleport(9.5, 80, 0.5)) throw new AssertionError("Enderman fixture could not teleport");
            });
            connection.waitForClientboundPackets();
            context.waitTicks(3);
            requireMoreSuppressed(before, "actual Enderman teleport origin/destination sounds");

            // Entity identity wins over the shared Enderman event ID: a cow's sound stays audible.
            int suppressedBeforeCow = AudioSoundFilter.suppressedCount();
            int dispatchBeforeCow = AudioSoundFilter.dispatchCount();
            server.runOnServer(s -> connection.getServerLevel().getEntity(cowId.get())
                    .playSound(SoundEvents.ENDERMAN_AMBIENT, 1.0F, 1.0F));
            connection.waitForClientboundPackets();
            context.waitTicks(2);
            if (AudioSoundFilter.suppressedCount() != suppressedBeforeCow
                    || AudioSoundFilter.dispatchCount() <= dispatchBeforeCow)
                throw new AssertionError("sound from a different entity with a shared event ID was not allowed: before="
                        + suppressedBeforeCow + "/" + dispatchBeforeCow + " after=" + AudioSoundFilter.suppressedCount()
                        + "/" + AudioSoundFilter.dispatchCount() + " last=" + AudioSoundFilter.lastDispatch());

            // Generic positional events identify ordinary mob types from the sound-event prefix.
            int beforeCommonMobs = AudioSoundFilter.suppressedCount();
            server.runOnServer(s -> {
                connection.getServerLevel().getEntity(zombieId.get()).playSound(SoundEvents.ZOMBIE_AMBIENT, 1.0F, 1.0F);
                connection.getServerLevel().getEntity(villagerId.get()).playSound(SoundEvents.VILLAGER_AMBIENT, 1.0F, 1.0F);
            });
            connection.waitForClientboundPackets();
            context.waitTicks(3);
            if (AudioSoundFilter.suppressedCount() < beforeCommonMobs + 2)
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
            int suppressedBeforePlayer = AudioSoundFilter.suppressedCount();
            int dispatchBeforePlayer = AudioSoundFilter.dispatchCount();
            AtomicReference<String> playerDispatch = new AtomicReference<>("none");
            context.runOnClient(mc -> {
                mc.level.playSeededSound(mc.player, mc.player,
                        Holder.direct(SoundEvents.ENDERMAN_TELEPORT), SoundSource.PLAYERS, 1.0F, 1.0F, 42L);
                playerDispatch.set(AudioSoundFilter.lastDispatch());
            });
            if (AudioSoundFilter.suppressedCount() != suppressedBeforePlayer
                    || AudioSoundFilter.dispatchCount() <= dispatchBeforePlayer
                    || !playerDispatch.get().contains("entity.enderman.teleport source=PLAYERS suppressed=false"))
                throw new AssertionError("player Ender Pearl teleport sound was suppressed: " + playerDispatch.get());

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

    private static void requireMoreSuppressed(int previous, String label) {
        int current = AudioSoundFilter.suppressedCount();
        if (current <= previous) throw new AssertionError(label + " did not reach SoundEngine filter: " + previous + " -> " + current);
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
            mc.level.playLocalSound(entity.getX(), entity.getY(), entity.getZ(), sound, source, 1.0F, 1.0F, false);
            dispatch.set(AudioSoundFilter.lastDispatch());
        });
        return dispatch.get();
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
