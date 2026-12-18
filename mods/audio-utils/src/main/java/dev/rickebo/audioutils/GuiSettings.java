package dev.rickebo.audioutils;

import com.google.gson.JsonObject;
import fi.dy.masa.malilib.config.ConfigManager;
import fi.dy.masa.malilib.config.IConfigBase;
import fi.dy.masa.malilib.config.IConfigHandler;
import fi.dy.masa.malilib.config.options.ConfigBoolean;
import fi.dy.masa.malilib.config.options.ConfigBooleanHotkeyed;
import fi.dy.masa.malilib.config.options.ConfigHotkey;
import fi.dy.masa.malilib.config.options.ConfigInteger;
import fi.dy.masa.malilib.event.InputEventHandler;
import fi.dy.masa.malilib.gui.GuiBase;
import fi.dy.masa.malilib.hotkeys.IHotkey;
import fi.dy.masa.malilib.hotkeys.IKeybindManager;
import fi.dy.masa.malilib.hotkeys.IKeybindProvider;
import fi.dy.masa.malilib.hotkeys.KeyAction;
import fi.dy.masa.malilib.hotkeys.KeybindSettings;
import fi.dy.masa.malilib.registry.Registry;
import fi.dy.masa.malilib.util.data.ModInfo;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundSource;

/** MaLiLib settings and searchable per-entity/per-block controls. */
public final class GuiSettings {
    private static final String PREFIX = "audio_utils.config";
    public static final ConfigBooleanHotkeyed ENABLED = new ConfigBooleanHotkeyed("enabled", true, "NONE", "").apply(PREFIX);
    public static final ConfigHotkey OPEN = new ConfigHotkey("openConfigGui", "V,A",
            KeybindSettings.create(KeybindSettings.Context.ANY, KeyAction.PRESS, false, true, false, true)).apply(PREFIX);
    private static final Map<String, ConfigBoolean> ENTITY_OPTIONS = new TreeMap<>();
    private static final Map<String, ConfigInteger> BLOCK_OPTIONS = new TreeMap<>();
    private static final Map<String, ConfigInteger> OTHER_SOUND_OPTIONS = new TreeMap<>();
    private static List<IConfigBase> entityRows = List.of();
    private static List<IConfigBase> blockRows = List.of();
    private static List<IConfigBase> otherSoundRows = List.of();
    private static boolean refreshing;
    private static boolean initialized;

    private GuiSettings() { }

    public static List<IConfigBase> general() { return List.of(ENABLED); }

    public static List<IConfigBase> entities() {
        rebuildEntityRows();
        return entityRows;
    }

    public static List<IConfigBase> blockSounds() {
        rebuildBlockRows();
        return blockRows;
    }

    public static List<IConfigBase> otherSounds() {
        rebuildOtherSoundRows();
        return otherSoundRows;
    }

    static boolean hasEntityToggle(String id) {
        rebuildEntityRows();
        return ENTITY_OPTIONS.containsKey(id);
    }

    static String entityToggleName(String id) {
        rebuildEntityRows();
        ConfigBoolean option = ENTITY_OPTIONS.get(id);
        if (option == null) throw new IllegalArgumentException("No entity sound row for " + id);
        return option.getName();
    }

    static boolean entitySoundEnabled(String id) {
        rebuildEntityRows();
        ConfigBoolean option = ENTITY_OPTIONS.get(id);
        if (option == null) throw new IllegalArgumentException("No entity sound row for " + id);
        return option.getBooleanValue();
    }

    static boolean hasBlockVolumeControl(String id) {
        rebuildBlockRows();
        return BLOCK_OPTIONS.containsKey(id);
    }

    static String blockVolumeControlName(String id) {
        rebuildBlockRows();
        ConfigInteger option = BLOCK_OPTIONS.get(id);
        if (option == null) throw new IllegalArgumentException("No block sound row for " + id);
        return option.getName();
    }

    static int blockVolumeControlValue(String id) {
        rebuildBlockRows();
        ConfigInteger option = BLOCK_OPTIONS.get(id);
        if (option == null) throw new IllegalArgumentException("No block sound row for " + id);
        return option.getIntegerValue();
    }

    public static List<IHotkey> hotkeys() {
        return FabricLoader.getInstance().isModLoaded("technical_config") ? List.of(ENABLED) : storedHotkeys();
    }

    private static List<IHotkey> storedHotkeys() { return List.of(OPEN, ENABLED); }

    public static List<IConfigBase> hotkeyRows() { return hotkeys().stream().map(key -> (IConfigBase) key).toList(); }

    public static void initialize() {
        if (initialized) return;
        ENABLED.setValueChangeCallback(option -> {
            if (refreshing) return;
            AudioUtilsClient.config.enabled = option.getBooleanValue();
            AudioUtilsClient.config.save();
            refreshEffectSoundVolumes();
            if (option.getBooleanValue()) AudioSoundFilter.stopMutedActiveSounds();
        });
        ENABLED.getKeybind().setCallback((action, key) -> {
            if (Minecraft.getInstance().gui.screen() instanceof AudioConfigScreen) return false;
            if (action == KeyAction.RELEASE && key.getSettings().getActivateOn() == KeyAction.BOTH) return false;
            AudioUtilsClient.config.enabled = !AudioUtilsClient.config.enabled;
            refresh();
            AudioUtilsClient.config.save();
            refreshEffectSoundVolumes();
            if (AudioUtilsClient.config.enabled) AudioSoundFilter.stopMutedActiveSounds();
            return true;
        });
        OPEN.getKeybind().setCallback((action, key) -> {
            if (Minecraft.getInstance().gui.screen() instanceof AudioConfigScreen) return false;
            if (action == KeyAction.RELEASE && key.getSettings().getActivateOn() == KeyAction.BOTH) return false;
            if (!TechnicalConfigIntegration.openHub()) open();
            return true;
        });
        ConfigManager.getInstance().registerConfigHandler("audio_utils", new IConfigHandler() {
            @Override public void load() {
                AudioUtilsClient.config = AudioConfig.load();
                readHotkeys();
                refresh();
            }
            @Override public void save() { AudioUtilsClient.config.save(); }
        });
        Registry.CONFIG_SCREEN.registerConfigScreenFactory(new ModInfo(
                "audio_utils", "Audio Utils", AudioConfigScreen::new));
        InputEventHandler.getKeybindManager().registerKeybindProvider(new IKeybindProvider() {
            @Override public void addKeysToMap(IKeybindManager manager) {
                hotkeys().forEach(key -> manager.addKeybindToMap(key.getKeybind()));
            }
            @Override public void addHotkeys(IKeybindManager manager) {
                manager.addHotkeysForCategory("Audio Utils", "audio_utils.hotkeys.category", hotkeys());
            }
        });
        readHotkeys();
        InputEventHandler.getKeybindManager().updateUsedKeys();
        refresh();
        initialized = true;
    }

    public static void refresh() {
        if (!initialized && AudioUtilsClient.config == null) return;
        refreshing = true;
        try {
            ENABLED.setBooleanValue(AudioUtilsClient.config.enabled);
            for (var entry : ENTITY_OPTIONS.entrySet())
                entry.getValue().setBooleanValue(!AudioUtilsClient.config.isMuted(entry.getKey()));
            for (var entry : BLOCK_OPTIONS.entrySet())
                entry.getValue().setIntegerValue(AudioUtilsClient.config.getBlockVolume(entry.getKey()));
            for (var entry : OTHER_SOUND_OPTIONS.entrySet())
                entry.getValue().setIntegerValue(AudioUtilsClient.config.getSoundVolume(entry.getKey()));
        } finally {
            refreshing = false;
        }
    }

    public static void open() {
        if (TechnicalConfigIntegration.openHub()) return;
        GuiBase.openGui(new AudioConfigScreen());
    }

    static void storeHotkeys(AudioConfig config) {
        if (config.hotkeys == null) config.hotkeys = new JsonObject();
        config.hotkeys.addProperty("openConfigGui", OPEN.getKeybind().getStringValue());
        config.hotkeys.addProperty("enabled", ENABLED.getKeybind().getStringValue());
    }

    static void readHotkeys() {
        JsonObject stored = AudioUtilsClient.config.hotkeys;
        setKey(OPEN, stored, "openConfigGui", "V,A");
        setKey(ENABLED, stored, "enabled", "NONE");
    }

    private static void setKey(ConfigHotkey option, JsonObject stored, String name, String fallback) {
        option.getKeybind().setValueFromString(stored != null && stored.has(name)
                ? stored.get(name).getAsString() : fallback);
    }

    private static void setKey(ConfigBooleanHotkeyed option, JsonObject stored, String name, String fallback) {
        option.getKeybind().setValueFromString(stored != null && stored.has(name)
                ? stored.get(name).getAsString() : fallback);
    }

    private static void refreshEffectSoundVolumes() {
        Minecraft.getInstance().getSoundManager().refreshCategoryVolume(SoundSource.BLOCKS);
        for (SoundSource source : SoundSource.values()) {
            if (source != SoundSource.MASTER && source != SoundSource.BLOCKS)
                Minecraft.getInstance().getSoundManager().refreshCategoryVolume(source);
        }
    }

    private static void rebuildEntityRows() {
        ENTITY_OPTIONS.clear();
        var rows = new ArrayList<IConfigBase>();
        for (var type : MobTypeCatalog.all()) {
            String id = BuiltInRegistries.ENTITY_TYPE.getKey(type).toString();
            String name = Component.translatable(type.getDescriptionId()).getString();
            ConfigBoolean option = new ConfigBoolean("sound_" + id.replace(':', '_').replace('.', '_'),
                    !AudioUtilsClient.config.isMuted(id), "").apply(PREFIX)
                    .translatedName(name + " (" + id + ")");
            option.setValueChangeCallback(changed -> {
                if (refreshing) return;
                if (changed.getBooleanValue()) {
                    AudioUtilsClient.config.mutedEntityTypes.removeIf(id::equals);
                } else {
                    if (!AudioUtilsClient.config.mutedEntityTypes.contains(id))
                        AudioUtilsClient.config.mutedEntityTypes.add(id);
                }
                AudioUtilsClient.config.save();
                if (!changed.getBooleanValue()) AudioSoundFilter.stopMutedActiveSounds();
            });
            ENTITY_OPTIONS.put(id, option);
            rows.add(option);
        }
        entityRows = List.copyOf(rows);
    }

    private static void rebuildBlockRows() {
        if (!BLOCK_OPTIONS.isEmpty()) return;
        var rows = new ArrayList<IConfigBase>();
        for (var block : BuiltInRegistries.BLOCK) {
            String id = BuiltInRegistries.BLOCK.getKey(block).toString();
            String optionKey = "block_" + id.replace(':', '_').replace('.', '_');
            String name = Component.translatable(block.getDescriptionId()).getString();
            ConfigInteger option = new ConfigInteger(optionKey,
                    AudioUtilsClient.config == null ? 100 : AudioUtilsClient.config.getBlockVolume(id),
                    0, 100, true).apply(PREFIX).translatedName(name);
            option.setComment(id);
            option.setValueChangeCallback(changed -> {
                if (refreshing || AudioUtilsClient.config == null) return;
                AudioUtilsClient.config.setBlockVolume(id, changed.getIntegerValue());
                AudioUtilsClient.config.save();
                Minecraft.getInstance().getSoundManager().refreshCategoryVolume(SoundSource.BLOCKS);
            });
            BLOCK_OPTIONS.put(id, option);
            rows.add(option);
        }
        blockRows = List.copyOf(rows);
    }

    private static void rebuildOtherSoundRows() {
        if (!OTHER_SOUND_OPTIONS.isEmpty()) return;
        var rows = new ArrayList<IConfigBase>();
        for (OtherSound sound : OtherSound.values()) {
            String id = sound.id().toString();
            ConfigInteger option = new ConfigInteger("sound_" + id, 100, 0, 100, true)
                    .apply(PREFIX).translatedName(Component.translatable(sound.translationKey()).getString());
            option.setComment(id);
            option.setValueChangeCallback(changed -> {
                if (refreshing || AudioUtilsClient.config == null) return;
                AudioUtilsClient.config.setSoundVolume(id, changed.getIntegerValue());
                AudioUtilsClient.config.save();
                refreshEffectSoundVolumes();
            });
            OTHER_SOUND_OPTIONS.put(id, option);
            rows.add(option);
        }
        otherSoundRows = List.copyOf(rows);
        refresh();
    }
}
