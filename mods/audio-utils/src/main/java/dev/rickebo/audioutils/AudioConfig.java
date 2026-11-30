package dev.rickebo.audioutils;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.LoggerFactory;

public final class AudioConfig {
    public boolean enabled = true;
    public List<String> mutedEntityTypes = new ArrayList<>();
    /** Sparse overrides; absent block IDs use the normal 100% volume. */
    public Map<String, Integer> blockVolumes = new TreeMap<>();
    public JsonObject hotkeys = new JsonObject();

    private static Path path() {
        return FabricLoader.getInstance().getConfigDir().resolve("audio-utils.json");
    }

    public static AudioConfig load() {
        try {
            if (Files.exists(path())) {
                JsonElement parsed = JsonParser.parseString(Files.readString(path()));
                if (!parsed.isJsonObject()) throw new IllegalArgumentException("Configuration must be an object");
                JsonObject json = parsed.getAsJsonObject();
                AudioConfig config = new AudioConfig();
                if (json.has("enabled") && json.get("enabled").isJsonPrimitive()
                        && json.getAsJsonPrimitive("enabled").isBoolean())
                    config.enabled = json.get("enabled").getAsBoolean();
                if (json.has("mutedEntityTypes") && json.get("mutedEntityTypes").isJsonArray()) {
                    for (JsonElement element : json.getAsJsonArray("mutedEntityTypes")) {
                        if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()) {
                            String id = element.getAsString();
                            if (!id.isBlank() && !config.mutedEntityTypes.contains(id)) config.mutedEntityTypes.add(id);
                        }
                    }
                }
                if (json.has("hotkeys") && json.get("hotkeys").isJsonObject())
                    config.hotkeys = json.getAsJsonObject("hotkeys");
                config.blockVolumes = parseBlockVolumes(json.get("blockVolumes"));
                return config;
            }
        } catch (Exception error) {
            LoggerFactory.getLogger("audio-utils").warn("Invalid configuration; using defaults", error);
        }
        return new AudioConfig();
    }

    public void save() {
        try {
            GuiSettings.storeHotkeys(this);
            Files.createDirectories(path().getParent());
            Files.writeString(path(), new GsonBuilder().setPrettyPrinting().create().toJson(this) + "\n");
        } catch (java.io.IOException error) {
            LoggerFactory.getLogger("audio-utils").warn("Cannot save configuration", error);
        }
    }

    public boolean isMuted(String entityTypeId) {
        return mutedEntityTypes.contains(entityTypeId);
    }

    public int getBlockVolume(String blockId) {
        return blockVolumes.getOrDefault(blockId, 100);
    }

    public void setBlockVolume(String blockId, int volume) {
        if (blockVolumes == null) blockVolumes = new TreeMap<>();
        int clamped = Math.max(0, Math.min(100, volume));
        if (clamped == 100) blockVolumes.remove(blockId);
        else blockVolumes.put(blockId, clamped);
    }

    static Map<String, Integer> parseBlockVolumes(JsonElement serialized) {
        Map<String, Integer> volumes = new TreeMap<>();
        if (serialized == null || !serialized.isJsonObject()) return volumes;
        for (var entry : serialized.getAsJsonObject().entrySet()) {
            Identifier id = Identifier.tryParse(entry.getKey());
            JsonElement element = entry.getValue();
            if (id == null || !BuiltInRegistries.BLOCK.containsKey(id) || !element.isJsonPrimitive()
                    || !element.getAsJsonPrimitive().isNumber()) continue;
            int value;
            try { value = element.getAsInt(); }
            catch (NumberFormatException ignored) { continue; }
            value = Math.max(0, Math.min(100, value));
            if (value != 100) volumes.put(id.toString(), value);
        }
        return volumes;
    }
}
