package dev.rickebo.technicalconfig;

import fi.dy.masa.malilib.config.ConfigManager;
import fi.dy.masa.malilib.config.ConfigUtils;
import fi.dy.masa.malilib.config.IConfigBase;
import fi.dy.masa.malilib.config.IConfigHandler;
import fi.dy.masa.malilib.config.options.ConfigHotkey;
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
import java.util.function.Supplier;

public final class HubSettings {
    private static final String PREFIX = "technical_config.config";
    public static final ConfigHotkey OPEN = new ConfigHotkey("openConfigGui", "V,C",
            KeybindSettings.create(KeybindSettings.Context.ANY, KeyAction.PRESS, false, true, false, true)).apply(PREFIX);
    private static boolean initialized;

    private HubSettings() { }

    public static void initialize() {
        OPEN.getKeybind().setCallback((action, key) -> {
            if (action == KeyAction.RELEASE && key.getSettings().getActivateOn() == KeyAction.BOTH) return false;
            HubNavigation.open();
            return true;
        });
        readHotkeys();
        ConfigManager.getInstance().registerConfigHandler("technical_config", new IConfigHandler() {
            @Override public void load() { TechnicalConfig.config = HubConfig.load(); readHotkeys(); }
            @Override public void save() { saveAll(); }
        });
        Registry.CONFIG_SCREEN.registerConfigScreenFactory(new ModInfo(
                "technical_config", "Technical Mods", HubNavigation::registryScreen));
        InputEventHandler.getKeybindManager().registerKeybindProvider(new IKeybindProvider() {
            @Override public void addKeysToMap(IKeybindManager manager) { manager.addKeybindToMap(OPEN.getKeybind()); }
            @Override public void addHotkeys(IKeybindManager manager) {
                manager.addHotkeysForCategory("Technical Mods", "technical_config.hotkeys.category", List.of(OPEN));
            }
        });
        initialized = true;
        InputEventHandler.getKeybindManager().updateUsedKeys();
    }

    public static List<IConfigBase> hotkeyRows() {
        var rows = new ArrayList<IConfigBase>();
        rows.add(OPEN);
        for (Supplier<?> provider : FabricLoaderAccess.hotkeyProviders()) {
            Object supplied = provider.get();
            if (supplied instanceof List<?> list) {
                for (Object row : list) if (row instanceof IConfigBase option) rows.add(option);
            }
        }
        return rows;
    }

    public static void saveAll() {
        if (TechnicalConfig.config == null) return;
        TechnicalConfig.config.save();
        for (Runnable saver : FabricLoaderAccess.saveProviders()) saver.run();
        InputEventHandler.getKeybindManager().updateUsedKeys();
    }

    public static void readHotkeys() {
        ConfigUtils.readHotkeys(TechnicalConfig.config.hotkeys, "Bindings", List.of(OPEN));
    }

    static void storeHotkeys(HubConfig config) {
        if (initialized) ConfigUtils.writeHotkeys(config.hotkeys, "Bindings", List.of(OPEN));
    }

    public static void open() { HubNavigation.open(); }
}
