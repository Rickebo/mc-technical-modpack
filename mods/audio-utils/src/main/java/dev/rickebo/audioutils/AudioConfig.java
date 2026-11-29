package dev.rickebo.audioutils;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.LoggerFactory;

public final class AudioConfig {
    public boolean enabled = true;
    public List<String> mutedEntityTypes = new ArrayList<>();
    public JsonObject hotkeys = new JsonObject();

    private static Path path() {
        return FabricLoader.getInstance().getConfigDir().resolve("audio-utils.json");
    }

    public static AudioConfig load() {
        try {
            if (Files.exists(path())) {
                AudioConfig config = new GsonBuilder().create().fromJson(Files.readString(path()), AudioConfig.class);
                if (config == null) throw new IllegalArgumentException("Empty configuration");
                if (config.mutedEntityTypes == null) config.mutedEntityTypes = new ArrayList<>();
                if (config.hotkeys == null) config.hotkeys = new JsonObject();
                config.mutedEntityTypes = new ArrayList<>(new LinkedHashSet<>(
                        config.mutedEntityTypes.stream().filter(id -> id != null && !id.isBlank()).toList()));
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
}
