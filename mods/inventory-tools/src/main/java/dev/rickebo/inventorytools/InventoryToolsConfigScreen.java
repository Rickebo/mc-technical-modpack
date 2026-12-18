package dev.rickebo.inventorytools;

import fi.dy.masa.malilib.event.InputEventHandler;
import fi.dy.masa.malilib.gui.GuiConfigsBase;
import fi.dy.masa.malilib.gui.button.ButtonGeneric;
import java.util.List;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;

public final class InventoryToolsConfigScreen extends GuiConfigsBase {
    private enum Tab { GENERAL, HOTKEYS }
    private static Tab tab = Tab.GENERAL;

    public InventoryToolsConfigScreen() {
        super(10, HubPresent() ? 74 : 50, "inventory_tools",
                Minecraft.getInstance().gui.screen(), "inventory_tools.gui.title",
                FabricLoader.getInstance().getModContainer("inventory_tools").orElseThrow()
                        .getMetadata().getVersion().getFriendlyString());
        setParent(TechnicalConfigIntegration.parent(Minecraft.getInstance().gui.screen()));
        GuiSettings.refresh();
    }

    @Override public void initGui() {
        super.initGui();
        clearOptions();
        TechnicalConfigIntegration.addNavigation(this, this::flushPending);
        int x = 10;
        for (Tab next : Tab.values()) {
            if (HubPresent() && next == Tab.HOTKEYS) continue;
            var button = new ButtonGeneric(x, HubPresent() ? 50 : 26, -1, 20,
                    next == Tab.GENERAL ? "General" : "Hotkeys");
            button.setEnabled(tab != next);
            addButton(button, (clicked, mouse) -> {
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
        return ConfigOptionWrapper.createFor(tab == Tab.GENERAL ? GuiSettings.general() : GuiSettings.hotkeyRows());
    }

    @Override protected int getConfigWidth() { return 220; }

    @Override public void removed() {
        // Key capture can change independently of the list's modified flag.
        setActiveKeybindButton(null);
        flushPending();
        super.removed();
    }

    @Override protected void onSettingsChanged() {
        super.onSettingsChanged();
        InventoryTools.INSTANCE.config.save();
        InputEventHandler.getKeybindManager().updateUsedKeys();
    }

    private void flushPending() {
        if (getListWidget() != null) getListWidget().applyPendingModifications();
        onSettingsChanged();
    }

    private static boolean HubPresent() {
        return FabricLoader.getInstance().isModLoaded("technical_config");
    }
}
