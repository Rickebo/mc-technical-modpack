package dev.rickebo.inventorytools;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.LoggerFactory;

public final class InventoryConfig {
    public boolean autoSort;
    public int debounceTicks = 12;
    public String reservationModifier = "ALT";
    public JsonObject hotkeys = new JsonObject();

    private static Path path() {
        return FabricLoader.getInstance().getConfigDir().resolve("inventory-tools.json");
    }

    public static InventoryConfig load() {
        try {
            if (Files.exists(path())) {
                InventoryConfig config = new GsonBuilder().create().fromJson(Files.readString(path()), InventoryConfig.class);
                if (config == null) throw new IllegalArgumentException("Empty configuration");
                config.debounceTicks = Math.clamp(config.debounceTicks, 2, 100);
                if (config.reservationModifier == null) config.reservationModifier = "ALT";
                config.reservationModifier = ReservationModifier.parse(config.reservationModifier).getStringValue();
                if (config.hotkeys == null) config.hotkeys = new JsonObject();
                return config;
            }
        } catch (Exception e) {
            LoggerFactory.getLogger("inventory-tools").warn("Invalid configuration; using safe defaults", e);
        }
        return new InventoryConfig();
    }

    public void save() {
        try {
            GuiSettings.storeHotkeys(this);
            Files.createDirectories(path().getParent());
            Files.writeString(path(), new GsonBuilder().setPrettyPrinting().create().toJson(this) + "\n");
        } catch (java.io.IOException e) {
            LoggerFactory.getLogger("inventory-tools").warn("Cannot save configuration", e);
        }
    }
}
