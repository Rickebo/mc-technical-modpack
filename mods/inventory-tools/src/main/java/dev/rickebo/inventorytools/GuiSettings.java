package dev.rickebo.inventorytools;

import fi.dy.masa.malilib.config.ConfigManager;
import fi.dy.masa.malilib.config.ConfigUtils;
import fi.dy.masa.malilib.config.IConfigBase;
import fi.dy.masa.malilib.config.IConfigHandler;
import fi.dy.masa.malilib.config.options.BooleanHotkeyGuiWrapper;
import fi.dy.masa.malilib.config.options.ConfigBooleanHotkeyed;
import fi.dy.masa.malilib.config.options.ConfigHotkey;
import fi.dy.masa.malilib.config.options.ConfigInteger;
import fi.dy.masa.malilib.config.options.ConfigOptionList;
import fi.dy.masa.malilib.event.InputEventHandler;
import fi.dy.masa.malilib.gui.GuiBase;
import fi.dy.masa.malilib.hotkeys.IHotkey;
import fi.dy.masa.malilib.hotkeys.IKeybindManager;
import fi.dy.masa.malilib.hotkeys.IKeybindProvider;
import fi.dy.masa.malilib.hotkeys.KeyAction;
import fi.dy.masa.malilib.hotkeys.KeybindSettings;
import fi.dy.masa.malilib.registry.Registry;
import fi.dy.masa.malilib.util.data.ModInfo;
import net.fabricmc.loader.api.FabricLoader;
import java.util.List;

public final class GuiSettings {
    private static final String PREFIX = "inventory_tools.config";
    public static final ConfigBooleanHotkeyed AUTO_SORT =
            new ConfigBooleanHotkeyed("autoSort", false, "NONE").apply(PREFIX);
    public static final ConfigInteger DEBOUNCE = new ConfigInteger("debounceTicks", 12, 2, 100).apply(PREFIX);
    public static final ConfigOptionList RESERVATION_MODIFIER = new ConfigOptionList(
            "reservationModifier", ReservationModifier.ALT).apply(PREFIX);
    public static final ConfigHotkey SORT = new ConfigHotkey("sortNow", "NONE", KeybindSettings.DEFAULT).apply(PREFIX);
    public static final ConfigHotkey SELECT_CHEST = new ConfigHotkey("selectChest", "NONE", KeybindSettings.DEFAULT).apply(PREFIX);
    public static final ConfigHotkey SORT_CHESTS = new ConfigHotkey("sortSelectedChests", "NONE", KeybindSettings.DEFAULT).apply(PREFIX);
    public static final ConfigHotkey DEPOSIT = new ConfigHotkey("markForDeposit", "NONE", KeybindSettings.DEFAULT).apply(PREFIX);
    public static final ConfigHotkey OPEN = new ConfigHotkey("openConfigGui", "J,C",
            KeybindSettings.create(KeybindSettings.Context.ANY, KeyAction.PRESS, false, true, false, true)).apply(PREFIX);
    private static boolean refreshing;
    private static boolean initialized;

    private GuiSettings() { }

    public static void initialize() {
        if (initialized) return;
        AUTO_SORT.setValueChangeCallback(changed -> {
            if (!refreshing) {
                config().autoSort = changed.getBooleanValue();
                InventoryTools.INSTANCE.resetAutoSortObservation();
                config().save();
            }
        });
        DEBOUNCE.setValueChangeCallback(changed -> {
            if (!refreshing) {
                config().debounceTicks = Math.clamp(changed.getIntegerValue(), 2, 100);
                config().save();
            }
        });
        RESERVATION_MODIFIER.setValueChangeCallback(changed -> {
            if (!refreshing) {
                config().reservationModifier = changed.getOptionListValue().getStringValue();
                config().save();
            }
        });
        AUTO_SORT.getKeybind().setCallback((action, key) -> {
            if (action == KeyAction.RELEASE && key.getSettings().getActivateOn() == KeyAction.BOTH) return false;
            config().autoSort = !config().autoSort;
            refresh();
            InventoryTools.INSTANCE.resetAutoSortObservation();
            config().save();
            return true;
        });
        SORT.getKeybind().setCallback((action, key) -> {
            if (action == KeyAction.RELEASE && key.getSettings().getActivateOn() == KeyAction.BOTH) return false;
            InventoryTools.INSTANCE.requestManualSort("hotkey");
            return true;
        });
        SELECT_CHEST.getKeybind().setCallback((action, key) -> {
            if (action == KeyAction.RELEASE) return false;
            InventoryTools.INSTANCE.selectChestUnderCrosshair();
            return true;
        });
        SORT_CHESTS.getKeybind().setCallback((action, key) -> {
            if (action == KeyAction.RELEASE) return false;
            ChestAutomation.INSTANCE.startSort();
            return true;
        });
        DEPOSIT.getKeybind().setCallback((action, key) -> {
            if (action == KeyAction.RELEASE) return false;
            ChestAutomation.INSTANCE.beginDepositMarking();
            return true;
        });
        OPEN.getKeybind().setCallback((action, key) -> {
            if (action == KeyAction.RELEASE) return false;
            if (!TechnicalConfigIntegration.openHub()) open();
            return true;
        });
        initialized = true;
        ConfigManager.getInstance().registerConfigHandler("inventory_tools", new IConfigHandler() {
            @Override public void load() {
                InventoryTools.INSTANCE.config = InventoryConfig.load();
                readHotkeys();
                refresh();
            }
            @Override public void save() { config().save(); }
        });
        Registry.CONFIG_SCREEN.registerConfigScreenFactory(new ModInfo(
                "inventory_tools", "Inventory Tools", InventoryToolsConfigScreen::new));
        InputEventHandler.getKeybindManager().registerKeybindProvider(new IKeybindProvider() {
            @Override public void addKeysToMap(IKeybindManager manager) {
                hotkeys().forEach(hotkey -> manager.addKeybindToMap(hotkey.getKeybind()));
            }
            @Override public void addHotkeys(IKeybindManager manager) {
                manager.addHotkeysForCategory("Inventory Tools", "inventory_tools.hotkeys.category", hotkeys());
            }
        });
        InputEventHandler.getKeybindManager().updateUsedKeys();
        refresh();
    }

    public static List<IConfigBase> general() { return List.of(AUTO_SORT, DEBOUNCE, RESERVATION_MODIFIER, SORT); }
    public static List<IHotkey> hotkeys() {
        return FabricLoader.getInstance().isModLoaded("technical_config")
                ? List.of(AUTO_SORT, SORT, SELECT_CHEST, SORT_CHESTS, DEPOSIT)
                : storedHotkeys();
    }
    private static List<IHotkey> storedHotkeys() { return List.of(OPEN, AUTO_SORT, SORT, SELECT_CHEST, SORT_CHESTS, DEPOSIT); }
    public static List<IConfigBase> hotkeyRows() {
        var rows = new java.util.ArrayList<IConfigBase>();
        if (!FabricLoader.getInstance().isModLoaded("technical_config")) rows.add(OPEN);
        rows.add(new BooleanHotkeyGuiWrapper(AUTO_SORT.getName(), AUTO_SORT, AUTO_SORT.getKeybind()).apply(PREFIX));
        rows.addAll(List.of(SORT, SELECT_CHEST, SORT_CHESTS, DEPOSIT));
        return rows;
    }

    public static void refresh() {
        refreshing = true;
        try {
            AUTO_SORT.setBooleanValue(config().autoSort);
            DEBOUNCE.setIntegerValue(config().debounceTicks);
            RESERVATION_MODIFIER.setOptionListValue(ReservationModifier.parse(config().reservationModifier));
        } finally { refreshing = false; }
    }

    public static void readHotkeys() {
        ConfigUtils.readHotkeys(config().hotkeys, "Bindings", storedHotkeys());
        InputEventHandler.getKeybindManager().updateUsedKeys();
    }

    public static void storeHotkeys(InventoryConfig config) {
        if (initialized) ConfigUtils.writeHotkeys(config.hotkeys, "Bindings", storedHotkeys());
    }

    public static void open() {
        if (TechnicalConfigIntegration.openHub()) return;
        if (net.minecraft.client.Minecraft.getInstance().gui.screen() instanceof InventoryToolsConfigScreen) return;
        refresh();
        GuiBase.openGui(new InventoryToolsConfigScreen());
    }

    private static InventoryConfig config() { return InventoryTools.INSTANCE.config; }
}
