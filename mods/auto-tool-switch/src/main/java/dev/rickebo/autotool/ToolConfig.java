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
    public static final List<String> DEFAULT_FORTUNE_BLOCKS = List.of(
            "minecraft:coal_ore", "minecraft:deepslate_coal_ore",
            "minecraft:copper_ore", "minecraft:deepslate_copper_ore",
            "minecraft:iron_ore", "minecraft:deepslate_iron_ore",
            "minecraft:gold_ore", "minecraft:deepslate_gold_ore",
            "minecraft:redstone_ore", "minecraft:deepslate_redstone_ore",
            "minecraft:lapis_ore", "minecraft:deepslate_lapis_ore",
            "minecraft:diamond_ore", "minecraft:deepslate_diamond_ore",
            "minecraft:emerald_ore", "minecraft:deepslate_emerald_ore",
            "minecraft:nether_gold_ore", "minecraft:nether_quartz_ore");
    public boolean enabled = true;
    public boolean autoBoat = true;
    public boolean autoCombat = true;
    public int durabilityReserve = 2;
    public boolean restoreOnRelease = true;
    public boolean debug = false;
    public boolean ignoreFortuneOnLeaves = true;
    public DropPreference dropPreference = DropPreference.DYNAMIC;
    public List<String> fortuneOverrides = new ArrayList<>(DEFAULT_FORTUNE_BLOCKS);
    public List<String> silkOverrides = new ArrayList<>();
    /** Disabled IDs remain in the override lists so their settings are preserved and reversible. */
    public List<String> disabledFortuneOverrides = new ArrayList<>();
    public List<String> disabledSilkOverrides = new ArrayList<>();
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
                if (config.dropPreference == null) config.dropPreference = DropPreference.DYNAMIC;
                if (config.fortuneOverrides == null) config.fortuneOverrides = new ArrayList<>(DEFAULT_FORTUNE_BLOCKS);
                if (config.silkOverrides == null) config.silkOverrides = new ArrayList<>();
                if (config.disabledFortuneOverrides == null) config.disabledFortuneOverrides = new ArrayList<>();
                if (config.disabledSilkOverrides == null) config.disabledSilkOverrides = new ArrayList<>();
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
