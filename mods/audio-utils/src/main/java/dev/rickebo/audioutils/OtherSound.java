package dev.rickebo.audioutils;

import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;

/** Common non-block sounds that can have their volume adjusted individually. */
public enum OtherSound {
    EXPERIENCE_ORB_PICKUP(SoundEvents.EXPERIENCE_ORB_PICKUP.location(), "audio_utils.config.sound.experience_orb_pickup"),
    PLAYER_LEVELUP(SoundEvents.PLAYER_LEVELUP.location(), "audio_utils.config.sound.player_levelup"),
    ITEM_PICKUP(SoundEvents.ITEM_PICKUP.location(), "audio_utils.config.sound.item_pickup"),
    ITEM_BREAK(SoundEvents.ITEM_BREAK.value().location(), "audio_utils.config.sound.item_break"),
    SHIELD_BLOCK(SoundEvents.SHIELD_BLOCK.value().location(), "audio_utils.config.sound.shield_block"),
    TOTEM_USE(SoundEvents.TOTEM_USE.location(), "audio_utils.config.sound.totem_use"),
    GENERIC_EAT(SoundEvents.GENERIC_EAT.value().location(), "audio_utils.config.sound.generic_eat"),
    GENERIC_DRINK(SoundEvents.GENERIC_DRINK.value().location(), "audio_utils.config.sound.generic_drink");

    private static final OtherSound[] LOOKUP_VALUES = values();

    private final Identifier id;
    private final String translationKey;

    OtherSound(Identifier id, String translationKey) {
        this.id = id;
        this.translationKey = translationKey;
    }

    public Identifier id() {
        return id;
    }

    public String translationKey() {
        return translationKey;
    }

    public static OtherSound fromId(Identifier id) {
        if (id == null) return null;
        for (OtherSound sound : LOOKUP_VALUES) {
            if (sound.id.equals(id)) return sound;
        }
        return null;
    }

    public static float volumeMultiplier(SoundInstance sound) {
        AudioConfig config = AudioUtilsClient.config;
        if (config == null || !config.enabled || config.soundVolumes == null || config.soundVolumes.isEmpty())
            return 1.0F;
        OtherSound otherSound = fromId(sound.getIdentifier());
        return otherSound == null ? 1.0F : config.getSoundVolume(otherSound.id.toString()) / 100.0F;
    }
}
