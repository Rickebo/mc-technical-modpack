package dev.rickebo.autotool;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.LoggerFactory;

public final class ToolConfig {
    public boolean enabled = true;
    public int durabilityReserve = 2;
    public boolean restoreOnRelease = true;
    public boolean debug = false;
    /** User-facing hotbar numbers, 1 through 9. */
    public List<Integer> lockedSlots = new ArrayList<>();
    /** MaLiLib key combinations/settings; legacy flat settings remain compatible. */
    public JsonObject hotkeys = new JsonObject();
    private static Path path() { return FabricLoader.getInstance().getConfigDir().resolve("auto-tool-switch.json"); }

    public static ToolConfig load() {
        try {
            if (Files.exists(path())) {
                var config = new GsonBuilder().create().fromJson(Files.readString(path()), ToolConfig.class);
                if (config == null) throw new IllegalArgumentException("Empty configuration");
                config.durabilityReserve = Math.clamp(config.durabilityReserve, 0, 10000);
                if (config.lockedSlots == null) config.lockedSlots = new ArrayList<>();
                if (config.hotkeys == null) config.hotkeys = new JsonObject();
                config.lockedSlots.removeIf(slot -> slot == null || slot < 1 || slot > 9);
                return config;
            }
        } catch (Exception e) {
            LoggerFactory.getLogger("auto-tool-switch").warn("Invalid configuration; using safe defaults", e);
        }
        return new ToolConfig();
    }

    public void save() {
        try {
            GuiSettings.storeHotkeys(this);
            Files.createDirectories(path().getParent());
            Files.writeString(path(), new GsonBuilder().setPrettyPrinting().create().toJson(this) + "\n");
        } catch (java.io.IOException e) {
            LoggerFactory.getLogger("auto-tool-switch").warn("Cannot save configuration", e);
        }
    }
}
