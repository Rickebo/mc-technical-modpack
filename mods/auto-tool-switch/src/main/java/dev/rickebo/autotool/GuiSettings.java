package dev.rickebo.autotool;

import fi.dy.masa.malilib.config.ConfigManager;
import fi.dy.masa.malilib.config.ConfigUtils;
import fi.dy.masa.malilib.config.IConfigBase;
import fi.dy.masa.malilib.config.IConfigHandler;
import fi.dy.masa.malilib.config.options.BooleanHotkeyGuiWrapper;
import fi.dy.masa.malilib.config.options.ConfigBooleanHotkeyed;
import fi.dy.masa.malilib.config.options.ConfigHotkey;
import fi.dy.masa.malilib.config.options.ConfigInteger;
import fi.dy.masa.malilib.config.options.ConfigOptionList;
import fi.dy.masa.malilib.config.options.ConfigStringList;
import com.google.common.collect.ImmutableList;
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
import java.util.TreeSet;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.stream.IntStream;

/** Native MaLiLib controls bound to the existing runtime model and settings file. */
public final class GuiSettings {
    private static final String PREFIX = "auto_tool_switch.config";
    public static final ConfigBooleanHotkeyed ENABLED = toggle("enabled", true, "R");
    public static final ConfigBooleanHotkeyed AUTO_BOAT = toggle("autoBoat", true);
    public static final ConfigBooleanHotkeyed AUTO_COMBAT = toggle("autoCombat", true);
    public static final ConfigInteger RESERVE = new ConfigInteger("durabilityReserve", 2, 0, 10000).apply(PREFIX);
    public static final ConfigBooleanHotkeyed RESTORE = toggle("restoreOnRelease", true);
    public static final ConfigBooleanHotkeyed DEBUG = toggle("debug", false);
    public static final ConfigBooleanHotkeyed LEAF_FORTUNE = toggle("ignoreFortuneOnLeaves", true);
    public static final ConfigOptionList PREFERENCE = new ConfigOptionList("dropPreference", DropPreference.DYNAMIC).apply(PREFIX);
    public static final ConfigStringList FORTUNE_BLOCKS = new ConfigStringList("fortuneOverrides", ImmutableList.copyOf(ToolConfig.DEFAULT_FORTUNE_BLOCKS)).apply(PREFIX);
    public static final ConfigStringList SILK_BLOCKS = new ConfigStringList("silkOverrides", ImmutableList.of()).apply(PREFIX);
    public static final ConfigHotkey OPEN = new ConfigHotkey("openConfigGui", "V,C",
            KeybindSettings.create(KeybindSettings.Context.ANY, KeyAction.PRESS, false, true, false, true)).apply(PREFIX);
    public static final List<ConfigBooleanHotkeyed> LOCKS = IntStream.rangeClosed(1, 9)
            .mapToObj(slot -> toggle("lockSlot" + slot, false)).toList();
    private static boolean refreshing;
    private static boolean initialized;
    private static final List<ConfigBooleanHotkeyed> OVERRIDE_TOGGLES = new ArrayList<>();
    private static final java.util.Map<String, ConfigBooleanHotkeyed> OVERRIDE_OPTIONS = new java.util.HashMap<>();
    private static List<IConfigBase> overrideRows = List.of();

    private static ConfigBooleanHotkeyed toggle(String name, boolean value) {
        return toggle(name, value, "");
    }

    private static ConfigBooleanHotkeyed toggle(String name, boolean value, String defaultKey) {
        return new ConfigBooleanHotkeyed(name, value, defaultKey).apply(PREFIX);
    }

    public static List<IConfigBase> general() { return List.of(ENABLED, AUTO_BOAT, AUTO_COMBAT, PREFERENCE, RESERVE, RESTORE, DEBUG); }
    public static List<IConfigBase> overrides() { rebuildOverrideRows(); return overrideRows; }

    private static List<ConfigBooleanHotkeyed> toggles() {
        var options = new ArrayList<>(List.of(ENABLED, AUTO_BOAT, AUTO_COMBAT, RESTORE, DEBUG, LEAF_FORTUNE));
        options.addAll(LOCKS);
        return options;
    }

    public static List<IHotkey> hotkeys() {
        var keys = new ArrayList<IHotkey>();
        if (!HubNavigationActive()) keys.add(OPEN);
        keys.addAll(toggles());
        return keys;
    }

    private static List<IHotkey> storedHotkeys() {
        var keys = new ArrayList<IHotkey>();
        keys.add(OPEN);
        keys.addAll(toggles());
        return keys;
    }

    public static List<IConfigBase> hotkeyRows() {
        var rows = new ArrayList<IConfigBase>();
        if (!HubNavigationActive()) rows.add(OPEN);
        toggles().forEach(option -> rows.add(new BooleanHotkeyGuiWrapper(option.getName(), option, option.getKeybind()).apply(PREFIX)));
        return rows;
    }

    public static void initialize() {
        bind(ENABLED, () -> config().enabled, AutoToolSwitch.INSTANCE::setEnabled);
        bind(AUTO_BOAT, () -> config().autoBoat, value -> {
            config().autoBoat = value;
            if (!value) AutoBoatController.INSTANCE.cancel(true);
        });
        bind(AUTO_COMBAT, () -> config().autoCombat, value -> config().autoCombat = value);
        bind(RESTORE, () -> config().restoreOnRelease, value -> config().restoreOnRelease = value);
        bind(DEBUG, () -> config().debug, value -> config().debug = value);
        bind(LEAF_FORTUNE, () -> config().ignoreFortuneOnLeaves, value -> config().ignoreFortuneOnLeaves = value);
        RESERVE.setValueChangeCallback(option -> {
            if (!refreshing) {
                config().durabilityReserve = option.getIntegerValue();
                config().save();
            }
        });
        PREFERENCE.setValueChangeCallback(option -> {
            if (!refreshing) {
                config().dropPreference = (DropPreference) option.getOptionListValue();
                config().save();
            }
        });
        FORTUNE_BLOCKS.setValueChangeCallback(option -> {
            if (!refreshing) {
                config().fortuneOverrides = new ArrayList<>(option.getStrings());
                rebuildOverrideRows();
                config().save();
            }
        });
        SILK_BLOCKS.setValueChangeCallback(option -> {
            if (!refreshing) {
                config().silkOverrides = new ArrayList<>(option.getStrings());
                rebuildOverrideRows();
                config().save();
            }
        });
        for (int i = 0; i < LOCKS.size(); i++) {
            int slot = i + 1;
            bind(LOCKS.get(i), () -> config().lockedSlots.contains(slot), value -> {
                config().lockedSlots.removeIf(number -> number == slot);
                if (value) config().lockedSlots.add(slot);
            });
        }
        OPEN.getKeybind().setCallback((action, key) -> {
            if (net.minecraft.client.Minecraft.getInstance().gui.screen() instanceof ToolConfigScreen) return false;
            if (action == KeyAction.RELEASE && key.getSettings().getActivateOn() == KeyAction.BOTH) return false;
            if (!TechnicalConfigIntegration.openHub()) open();
            return true;
        });
        readHotkeys();
        initialized = true;
        ConfigManager.getInstance().registerConfigHandler("auto_tool_switch", new IConfigHandler() {
            @Override public void load() {
                AutoToolSwitch.INSTANCE.config = ToolConfig.load();
                readHotkeys();
                refresh();
            }
            @Override public void save() { config().save(); }
        });
        Registry.CONFIG_SCREEN.registerConfigScreenFactory(new ModInfo(
                "auto_tool_switch", "Auto Tool Switch", ToolConfigScreen::new));
        InputEventHandler.getKeybindManager().registerKeybindProvider(new IKeybindProvider() {
            @Override public void addKeysToMap(IKeybindManager manager) {
                hotkeys().forEach(key -> manager.addKeybindToMap(key.getKeybind()));
            }
            @Override public void addHotkeys(IKeybindManager manager) {
                manager.addHotkeysForCategory("Auto Tool Switch", "auto_tool_switch.hotkeys.category", hotkeys());
            }
        });
        InputEventHandler.getKeybindManager().updateUsedKeys();
        refresh();
    }

    private static void bind(ConfigBooleanHotkeyed option, BooleanSupplier read, Consumer<Boolean> write) {
        option.setValueChangeCallback(changed -> {
            if (!refreshing) {
                write.accept(changed.getBooleanValue());
                config().save();
            }
        });
        option.getKeybind().setCallback((action, key) -> {
            if (action == KeyAction.RELEASE && key.getSettings().getActivateOn() == KeyAction.BOTH) return false;
            write.accept(!read.getAsBoolean());
            refresh();
            config().save();
            return true;
        });
    }

    public static void refresh() {
        refreshing = true;
        try {
            ENABLED.setBooleanValue(config().enabled);
            AUTO_BOAT.setBooleanValue(config().autoBoat);
            AUTO_COMBAT.setBooleanValue(config().autoCombat);
            RESERVE.setIntegerValue(config().durabilityReserve);
            RESTORE.setBooleanValue(config().restoreOnRelease);
            DEBUG.setBooleanValue(config().debug);
            LEAF_FORTUNE.setBooleanValue(config().ignoreFortuneOnLeaves);
            PREFERENCE.setOptionListValue(config().dropPreference);
            FORTUNE_BLOCKS.setStrings(config().fortuneOverrides);
            SILK_BLOCKS.setStrings(config().silkOverrides);
            for (int i = 0; i < LOCKS.size(); i++) LOCKS.get(i).setBooleanValue(config().lockedSlots.contains(i + 1));
            for (var option : OVERRIDE_TOGGLES) {
                String id = optionId(option);
                boolean fortune = option.getName().startsWith("fortuneOverride");
                option.setBooleanValue(fortune
                        ? config().fortuneOverrides.contains(id) && !config().disabledFortuneOverrides.contains(id)
                        : config().silkOverrides.contains(id) && !config().disabledSilkOverrides.contains(id));
            }
        } finally { refreshing = false; }
    }

    private static final java.util.Map<ConfigBooleanHotkeyed, String> OVERRIDE_IDS = new java.util.IdentityHashMap<>();

    private static String optionId(ConfigBooleanHotkeyed option) { return OVERRIDE_IDS.getOrDefault(option, ""); }

    private static void rebuildOverrideRows() {
        OVERRIDE_TOGGLES.clear();
        OVERRIDE_OPTIONS.clear();
        OVERRIDE_IDS.clear();
        var ids = new TreeSet<String>();
        ids.addAll(ToolConfig.DEFAULT_FORTUNE_BLOCKS);
        ids.addAll(config().fortuneOverrides);
        ids.addAll(config().silkOverrides);
        var rows = new ArrayList<IConfigBase>();
        rows.add(LEAF_FORTUNE);
        rows.add(FORTUNE_BLOCKS);
        rows.add(SILK_BLOCKS);
        int row = 0;
        for (String id : ids) {
            addOverrideToggle(rows, "fortuneOverride" + row, id, true);
            addOverrideToggle(rows, "silkOverride" + row, id, false);
            row++;
        }
        overrideRows = List.copyOf(rows);
    }

    private static void addOverrideToggle(List<IConfigBase> rows, String name, String id, boolean fortune) {
        var configured = fortune ? config().fortuneOverrides : config().silkOverrides;
        var disabled = fortune ? config().disabledFortuneOverrides : config().disabledSilkOverrides;
        String labelId = id.startsWith("minecraft:") ? id.substring("minecraft:".length()) : id;
        var option = toggle(name, configured.contains(id) && !disabled.contains(id))
                .translatedName((fortune ? "Fortune: " : "Silk Touch: ") + labelId);
        OVERRIDE_TOGGLES.add(option);
        OVERRIDE_IDS.put(option, id);
        OVERRIDE_OPTIONS.put((fortune ? "fortune:" : "silk:") + id, option);
        option.setValueChangeCallback(changed -> {
            if (refreshing) return;
            var active = fortune ? config().fortuneOverrides : config().silkOverrides;
            var inactive = fortune ? config().disabledFortuneOverrides : config().disabledSilkOverrides;
            if (changed.getBooleanValue()) {
                if (!active.contains(id)) active.add(id);
                inactive.removeIf(value -> id.equals(value));
            } else if (active.contains(id) && !inactive.contains(id)) {
                inactive.add(id);
            }
            config().save();
        });
        rows.add(option);
    }

    static String overrideToggleName(String id, boolean fortune) {
        var option = OVERRIDE_OPTIONS.get((fortune ? "fortune:" : "silk:") + id);
        if (option == null) throw new IllegalArgumentException("No configured override row for " + id);
        return option.getName();
    }

    public static void readHotkeys() {
        ConfigUtils.readHotkeys(config().hotkeys, "Bindings", storedHotkeys());
        InputEventHandler.getKeybindManager().updateUsedKeys();
    }

    public static void storeHotkeys(ToolConfig config) {
        if (initialized) ConfigUtils.writeHotkeys(config.hotkeys, "Bindings", storedHotkeys());
    }

    public static void open() {
        if (TechnicalConfigIntegration.openHub()) return;
        if (net.minecraft.client.Minecraft.getInstance().gui.screen() instanceof ToolConfigScreen) return;
        refresh();
        GuiBase.openGui(new ToolConfigScreen());
    }

    private static boolean HubNavigationActive() {
        return net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("technical_config");
    }

    private static ToolConfig config() { return AutoToolSwitch.INSTANCE.config; }
}
