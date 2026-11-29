package dev.rickebo.audioutils;

import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Resolves positional entity sound IDs conservatively when vanilla omits the emitting entity. */
final class MobSoundAttribution {
    private static final Map<String, List<String>> PREFIX_FAMILIES = Map.ofEntries(
            Map.entry("cow", ids("cow", "mooshroom")),
            Map.entry("llama", ids("llama", "trader_llama")),
            Map.entry("horse", ids("camel", "camel_husk", "donkey", "horse", "llama", "mule",
                    "skeleton_horse", "trader_llama", "zombie_horse")),
            Map.entry("skeleton", ids("bogged", "parched", "skeleton", "stray", "wither_skeleton")),
            Map.entry("zombie", ids("drowned", "husk", "zombie", "zombie_villager", "zombified_piglin")),
            Map.entry("guardian", ids("elder_guardian", "guardian")),
            Map.entry("spider", ids("cave_spider", "spider")),
            Map.entry("squid", ids("glow_squid", "squid")),
            Map.entry("piglin", ids("piglin", "piglin_brute")),
            Map.entry("camel", ids("camel", "camel_husk")),
            Map.entry("nautilus", ids("nautilus", "zombie_nautilus")),
            Map.entry("villager", ids("villager", "wandering_trader")),
            Map.entry("fish", ids("cod", "pufferfish", "salmon", "tadpole", "tropical_fish")));

    private static final Map<String, String> OWNER_ALIASES = Map.ofEntries(
            Map.entry("puffer_fish", "pufferfish"),
            Map.entry("wolf_angry", "wolf"), Map.entry("wolf_big", "wolf"),
            Map.entry("wolf_cute", "wolf"), Map.entry("wolf_grumpy", "wolf"),
            Map.entry("wolf_puglin", "wolf"), Map.entry("wolf_sad", "wolf"), Map.entry("baby_wolf", "wolf"),
            Map.entry("baby_cat", "cat"), Map.entry("cat_royal", "cat"),
            Map.entry("baby_chicken", "chicken"), Map.entry("chicken_picky", "chicken"),
            Map.entry("baby_pig", "pig"), Map.entry("pig_big", "pig"), Map.entry("pig_mini", "pig"),
            Map.entry("cow_moody", "cow"),
            Map.entry("copper_golem_oxidized", "copper_golem"),
            Map.entry("copper_golem_weathered", "copper_golem"),
            Map.entry("baby_horse", "horse"), Map.entry("baby_nautilus", "nautilus"),
            Map.entry("ghastling", "happy_ghast"), Map.entry("small_sulfur_cube", "sulfur_cube"));

    private MobSoundAttribution() { }

    static boolean isMuted(SoundInstance sound, AudioConfig config) {
        Identifier eventId = sound.getIdentifier();
        String path = eventId.getPath();
        if (!path.startsWith("entity.")) return false;
        int ownerEnd = path.indexOf('.', "entity.".length());
        if (ownerEnd < 0) return false;
        String owner = path.substring("entity.".length(), ownerEnd);
        String namespace = eventId.getNamespace();
        List<String> candidates = candidatesFor(namespace, owner);
        if (candidates.isEmpty() || !sourceMatches(owner, sound.getSource())) return false;

        int mutedCount = 0;
        for (String candidate : candidates) if (config.isMuted(candidate)) mutedCount++;
        if (mutedCount == 0) return false;
        if (mutedCount == candidates.size()) return true;

        // A shared prefix with mixed settings is attributable only when nearby compatible mobs agree.
        if (Minecraft.getInstance().level == null) return false;
        double x = sound.getX(), y = sound.getY(), z = sound.getZ();
        double radiusSquared = 4.0 * 4.0;
        Boolean nearbyMuted = null;
        var nearby = Minecraft.getInstance().level.getEntities((Entity) null,
                AABB.ofSize(new Vec3(x, y, z), 8.0, 8.0, 8.0), entity -> {
                    String id = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();
                    return candidates.contains(id);
                });
        for (Entity entity : nearby) {
            String id = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();
            if (entity.distanceToSqr(x, y, z) > radiusSquared) continue;
            boolean entityMuted = config.isMuted(id);
            if (nearbyMuted != null && nearbyMuted != entityMuted) return false;
            nearbyMuted = entityMuted;
        }
        return Boolean.TRUE.equals(nearbyMuted);
    }

    static List<String> candidatesFor(String namespace, String owner) {
        String canonical = "minecraft".equals(namespace) ? OWNER_ALIASES.getOrDefault(owner, owner) : owner;
        if ("minecraft".equals(namespace) && "hostile".equals(owner)) return MobTypeCatalog.hostileIds();
        List<String> family = "minecraft".equals(namespace) ? PREFIX_FAMILIES.get(canonical) : null;
        if (family != null) return family.stream().map(id -> "minecraft:" + id)
                .filter(MobTypeCatalog::isSelectable).toList();
        String id = namespace + ":" + canonical;
        return MobTypeCatalog.isSelectable(id) ? List.of(id) : List.of();
    }

    static boolean isMuted(Identifier eventId, SoundSource source, AudioConfig config) {
        if (eventId == null || !config.enabled || !eventId.getPath().startsWith("entity.")) return false;
        int ownerEnd = eventId.getPath().indexOf('.', "entity.".length());
        if (ownerEnd < 0) return false;
        String owner = eventId.getPath().substring("entity.".length(), ownerEnd);
        List<String> candidates = candidatesFor(eventId.getNamespace(), owner);
        if (candidates.isEmpty() || !sourceMatches(owner, source)) return false;
        return candidates.stream().allMatch(config::isMuted);
    }

    private static boolean sourceMatches(String owner, SoundSource source) {
        if ("enderman".equals(owner)) return source == SoundSource.HOSTILE;
        if ("hostile".equals(owner)) return source == SoundSource.HOSTILE;
        // Parrot shoulder imitation can legitimately use PLAYERS despite still being uniquely attributable.
        if ("parrot".equals(owner) && source == SoundSource.PLAYERS) return true;
        // Mob spawn categories do not always match their sound source in 26.3 (for example Camel Husks).
        // Keep the source allowlist narrow enough to protect blocks, music, UI, and player sounds.
        return source == SoundSource.HOSTILE || source == SoundSource.NEUTRAL || source == SoundSource.AMBIENT;
    }

    private static List<String> ids(String... ids) { return List.of(ids); }
}
