package dev.rickebo.audioutils;

import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;

/** Test observation of the final SoundEngine volume passed to channel creation/refresh. */
public final class AudioVolumeProbe {
    private static volatile Identifier watchedEvent;
    private static volatile BlockPos watchedPosition;
    private static final AtomicReference<Float> initialVolume = new AtomicReference<>();
    private static final AtomicReference<Float> refreshedVolume = new AtomicReference<>();

    private AudioVolumeProbe() { }

    static void watchAt(Identifier event, BlockPos position) {
        watchedEvent = event;
        watchedPosition = position.immutable();
        initialVolume.set(null);
        refreshedVolume.set(null);
    }

    static void clear() { watchedEvent = null; watchedPosition = null; }
    static Float initialVolume() { return initialVolume.get(); }
    static Float refreshedVolume() { return refreshedVolume.get(); }

    public static void recordInitial(SoundInstance sound, float volume) {
        if (matches(sound)) initialVolume.set(volume);
    }

    public static void recordRefresh(SoundInstance sound, float volume) {
        if (matches(sound)) refreshedVolume.set(volume);
    }

    private static boolean matches(SoundInstance sound) {
        Identifier event = watchedEvent;
        BlockPos position = watchedPosition;
        return event != null && position != null && event.equals(sound.getIdentifier())
                && position.equals(BlockPos.containing(sound.getX(), sound.getY(), sound.getZ()));
    }
}
