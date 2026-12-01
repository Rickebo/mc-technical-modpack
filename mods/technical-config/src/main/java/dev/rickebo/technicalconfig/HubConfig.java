package dev.rickebo.technicalconfig;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.LoggerFactory;

public final class HubConfig {
    public JsonObject hotkeys = new JsonObject();

    private static Path path() { return FabricLoader.getInstance().getConfigDir().resolve("technical-config.json"); }

    public static HubConfig load() {
        try {
            if (Files.exists(path())) {
                HubConfig config = new GsonBuilder().create().fromJson(Files.readString(path()), HubConfig.class);
                if (config != null) {
                    if (config.hotkeys == null) config.hotkeys = new JsonObject();
                    return config;
                }
            }
        } catch (Exception e) {
            LoggerFactory.getLogger("technical-config").warn("Invalid hub configuration; using defaults", e);
        }
        return new HubConfig();
    }

    public void save() {
        try {
            HubSettings.storeHotkeys(this);
            Files.createDirectories(path().getParent());
            Files.writeString(path(), new GsonBuilder().setPrettyPrinting().create().toJson(this) + "\n");
        } catch (java.io.IOException e) {
            LoggerFactory.getLogger("technical-config").warn("Could not save hub configuration", e);
        }
    }
}
