package dev.rickebo.autotool;

import fi.dy.masa.malilib.event.InputEventHandler;
import fi.dy.masa.malilib.gui.GuiConfigsBase;
import fi.dy.masa.malilib.gui.button.ButtonGeneric;
import java.util.List;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;

public final class ToolConfigScreen extends GuiConfigsBase {
    private enum Tab { GENERAL, HOTBAR, HOTKEYS, OVERRIDES }
    private static Tab tab = Tab.GENERAL;

    public ToolConfigScreen() {
        super(10, HubNavigationActive() ? 74 : 50, "auto_tool_switch",
                Minecraft.getInstance().gui.screen(), "auto_tool_switch.gui.title",
                FabricLoader.getInstance().getModContainer("auto_tool_switch").orElseThrow().getMetadata().getVersion().getFriendlyString());
        setParent(TechnicalConfigIntegration.parent(Minecraft.getInstance().gui.screen()));
        GuiSettings.refresh();
    }

    @Override public void initGui() {
        super.initGui();
        clearOptions();
        TechnicalConfigIntegration.addNavigation(this, this::flushPending);
        int x = 10;
        for (Tab next : Tab.values()) {
            if (HubNavigationActive() && next == Tab.HOTKEYS) continue;
            String label = switch (next) { case GENERAL -> "General"; case HOTBAR -> "Hotbar"; case HOTKEYS -> "Hotkeys"; case OVERRIDES -> "Overrides"; };
            var button = new ButtonGeneric(x, HubNavigationActive() ? 50 : 26, -1, 20, label);
            button.setEnabled(tab != next);
            addButton(button, (clicked, mouse) -> {
                // Commit text fields/keybind edits before replacing their row widgets.
                getListWidget().applyPendingModifications();
                onSettingsChanged();
                tab = next;
                reCreateListWidget();
                initGui();
                return true;
            });
            x += button.getWidth() + 3;
        }
    }

    @Override public List<ConfigOptionWrapper> getConfigs() {
        return ConfigOptionWrapper.createFor(switch (tab) {
            case GENERAL -> GuiSettings.general();
            case HOTBAR -> GuiSettings.LOCKS;
            case HOTKEYS -> GuiSettings.hotkeyRows();
            case OVERRIDES -> GuiSettings.overrides();
        });
    }

    @Override protected int getConfigWidth() { return 220; }

    @Override protected void onSettingsChanged() {
        super.onSettingsChanged();
        AutoToolSwitch.INSTANCE.config.save();
        InputEventHandler.getKeybindManager().updateUsedKeys();
    }

    @Override public void removed() {
        setActiveKeybindButton(null);
        flushPending();
        super.removed();
    }

    private void flushPending() {
        if (getListWidget() != null) getListWidget().applyPendingModifications();
        onSettingsChanged();
    }

    private static boolean HubNavigationActive() {
        return FabricLoader.getInstance().isModLoaded("technical_config");
    }
}
