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
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.stream.IntStream;

/** Native MaLiLib controls bound to the existing runtime model and settings file. */
public final class GuiSettings {
    private static final String PREFIX = "auto_tool_switch.config";
    public static final ConfigBooleanHotkeyed ENABLED = toggle("enabled", true);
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

    private static ConfigBooleanHotkeyed toggle(String name, boolean value) {
        return new ConfigBooleanHotkeyed(name, value, "").apply(PREFIX);
    }

    public static List<IConfigBase> general() { return List.of(ENABLED, PREFERENCE, RESERVE, RESTORE, DEBUG); }
    public static List<IConfigBase> overrides() { return List.of(LEAF_FORTUNE, FORTUNE_BLOCKS, SILK_BLOCKS); }

    private static List<ConfigBooleanHotkeyed> toggles() {
        var options = new ArrayList<>(List.of(ENABLED, RESTORE, DEBUG, LEAF_FORTUNE));
        options.addAll(LOCKS);
        return options;
    }

    public static List<IHotkey> hotkeys() {
        var keys = new ArrayList<IHotkey>();
        keys.add(OPEN);
        keys.addAll(toggles());
        return keys;
    }

    public static List<IConfigBase> hotkeyRows() {
        var rows = new ArrayList<IConfigBase>();
        rows.add(OPEN);
        toggles().forEach(option -> rows.add(new BooleanHotkeyGuiWrapper(option.getName(), option, option.getKeybind()).apply(PREFIX)));
        return rows;
    }

    public static void initialize() {
        bind(ENABLED, () -> config().enabled, value -> {
            AutoToolSwitch.INSTANCE.reset(true);
            config().enabled = value;
        });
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
            if (!refreshing) { config().fortuneOverrides = new ArrayList<>(option.getStrings()); config().save(); }
        });
        SILK_BLOCKS.setValueChangeCallback(option -> {
            if (!refreshing) { config().silkOverrides = new ArrayList<>(option.getStrings()); config().save(); }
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
            open();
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
            RESERVE.setIntegerValue(config().durabilityReserve);
            RESTORE.setBooleanValue(config().restoreOnRelease);
            DEBUG.setBooleanValue(config().debug);
            LEAF_FORTUNE.setBooleanValue(config().ignoreFortuneOnLeaves);
            PREFERENCE.setOptionListValue(config().dropPreference);
            FORTUNE_BLOCKS.setStrings(config().fortuneOverrides);
            SILK_BLOCKS.setStrings(config().silkOverrides);
            for (int i = 0; i < LOCKS.size(); i++) LOCKS.get(i).setBooleanValue(config().lockedSlots.contains(i + 1));
        } finally { refreshing = false; }
    }

    public static void readHotkeys() {
        ConfigUtils.readHotkeys(config().hotkeys, "Bindings", hotkeys());
        InputEventHandler.getKeybindManager().updateUsedKeys();
    }

    public static void storeHotkeys(ToolConfig config) {
        if (initialized) ConfigUtils.writeHotkeys(config.hotkeys, "Bindings", hotkeys());
    }

    public static void open() {
        if (net.minecraft.client.Minecraft.getInstance().gui.screen() instanceof ToolConfigScreen) return;
        refresh();
        GuiBase.openGui(new ToolConfigScreen());
    }

    private static ToolConfig config() { return AutoToolSwitch.INSTANCE.config; }
}
