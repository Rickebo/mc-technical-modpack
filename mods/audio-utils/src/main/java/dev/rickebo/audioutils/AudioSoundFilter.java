package dev.rickebo.audioutils;

import dev.rickebo.audioutils.mixin.BeeSoundAccessor;
import dev.rickebo.audioutils.mixin.AbstractTickableSoundAccessor;
import dev.rickebo.audioutils.mixin.EntityBoundSoundAccessor;
import dev.rickebo.audioutils.mixin.GuardianSoundAccessor;
import dev.rickebo.audioutils.mixin.MinecartSoundAccessor;
import dev.rickebo.audioutils.mixin.RidingEntitySoundAccessor;
import dev.rickebo.audioutils.mixin.RidingMinecartSoundAccessor;
import dev.rickebo.audioutils.mixin.SnifferSoundAccessor;
import dev.rickebo.audioutils.mixin.SoundEngineAccessor;
import dev.rickebo.audioutils.mixin.SoundManagerAccessor;
import java.util.ArrayList;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.BeeSoundInstance;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.EntityBoundSoundInstance;
import net.minecraft.client.resources.sounds.GuardianAttackSoundInstance;
import net.minecraft.client.resources.sounds.MinecartSoundInstance;
import net.minecraft.client.resources.sounds.RidingEntitySoundInstance;
import net.minecraft.client.resources.sounds.RidingMinecartSoundInstance;
import net.minecraft.client.resources.sounds.SnifferSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

/** Applies exact entity ownership first, then conservative positional sound-ID attribution. */
public final class AudioSoundFilter {
    private static volatile boolean testProbeEnabled;
    private static final AtomicInteger DISPATCHES_FOR_TESTS = new AtomicInteger();
    private static final AtomicInteger SUPPRESSED_FOR_TESTS = new AtomicInteger();
    private static final ConcurrentMap<DispatchKey, AtomicInteger> DISPATCHES_BY_EVENT_FOR_TESTS = new ConcurrentHashMap<>();
    private static volatile String lastDispatchForTests = "none";

    private record DispatchKey(Identifier identifier, SoundSource source, boolean suppressed) { }

    private AudioSoundFilter() { }

    public static boolean shouldMute(SoundInstance sound) {
        AudioConfig config = AudioUtilsClient.config;
        if (config == null || !config.enabled || config.mutedEntityTypes == null || config.mutedEntityTypes.isEmpty())
            return false;
        Entity entity = entityFor(sound);
        if (entity != null) return isEntityMuted(entity, config);
        return MobSoundAttribution.isMuted(sound, config);
    }

    static boolean isEntityMuted(Entity entity, AudioConfig config) {
        if (entity instanceof Player) return false;
        Identifier id = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
        return id != null && config.isMuted(id.toString());
    }

    static boolean isUnattributedMobEventMuted(Identifier soundId, SoundSource source, AudioConfig config) {
        return MobSoundAttribution.isMuted(soundId, source, config);
    }

    private static Entity entityFor(SoundInstance sound) {
        if (sound instanceof EntityBoundSoundInstance bound)
            return ((EntityBoundSoundAccessor) bound).audioUtils$getEntity();
        if (sound instanceof RidingEntitySoundInstance riding)
            return ((RidingEntitySoundAccessor) riding).audioUtils$getEntity();
        if (sound instanceof BeeSoundInstance bee)
            return ((BeeSoundAccessor) bee).audioUtils$getBee();
        if (sound instanceof GuardianAttackSoundInstance guardian)
            return ((GuardianSoundAccessor) guardian).audioUtils$getGuardian();
        if (sound instanceof SnifferSoundInstance sniffer)
            return ((SnifferSoundAccessor) sniffer).audioUtils$getSniffer();
        if (sound instanceof MinecartSoundInstance minecart)
            return ((MinecartSoundAccessor) minecart).audioUtils$getMinecart();
        if (sound instanceof RidingMinecartSoundInstance minecart)
            return ((RidingMinecartSoundAccessor) minecart).audioUtils$getMinecart();
        return null;
    }

    public static void recordDispatch(SoundInstance sound, boolean suppressed) {
        if (!testProbeEnabled) return;
        DISPATCHES_FOR_TESTS.incrementAndGet();
        if (suppressed) SUPPRESSED_FOR_TESTS.incrementAndGet();
        DISPATCHES_BY_EVENT_FOR_TESTS.computeIfAbsent(
                new DispatchKey(sound.getIdentifier(), sound.getSource(), suppressed), ignored -> new AtomicInteger())
                .incrementAndGet();
        lastDispatchForTests = sound.getIdentifier() + " source=" + sound.getSource() + " suppressed=" + suppressed
                + " position=" + sound.getX() + "," + sound.getY() + "," + sound.getZ();
    }
    static void enableTestProbe(boolean enabled) { testProbeEnabled = enabled; }
    static int dispatchCount() { return DISPATCHES_FOR_TESTS.get(); }
    static int suppressedCount() { return SUPPRESSED_FOR_TESTS.get(); }
    static int eventDispatchCount(Identifier identifier, SoundSource source, boolean suppressed) {
        AtomicInteger count = DISPATCHES_BY_EVENT_FOR_TESTS.get(new DispatchKey(identifier, source, suppressed));
        return count == null ? 0 : count.get();
    }
    static String lastDispatch() { return lastDispatchForTests; }
    static void resetTestProbe() {
        DISPATCHES_FOR_TESTS.set(0);
        SUPPRESSED_FOR_TESTS.set(0);
        DISPATCHES_BY_EVENT_FOR_TESTS.clear();
        lastDispatchForTests = "none";
    }

    /** Stops loops already playing for newly muted types using the same attribution predicate. */
    public static void stopMutedActiveSounds() {
        Minecraft client = Minecraft.getInstance();
        SoundManager manager = client.getSoundManager();
        SoundEngine engine = ((SoundManagerAccessor) manager).audioUtils$getSoundEngine();
        var instances = new ArrayList<>(((SoundEngineAccessor) engine).audioUtils$getActiveInstances().keySet());
        for (SoundInstance instance : instances) {
            if (shouldMute(instance)) {
                if (instance instanceof AbstractTickableSoundInstance tickable)
                    ((AbstractTickableSoundAccessor) tickable).audioUtils$stop();
                manager.stop(instance);
            }
        }
    }
}
