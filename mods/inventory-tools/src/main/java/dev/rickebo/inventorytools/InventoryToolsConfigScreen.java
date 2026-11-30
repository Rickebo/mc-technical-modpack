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
        super(10, 50, "inventory_tools", Minecraft.getInstance().gui.screen(), "inventory_tools.gui.title",
                FabricLoader.getInstance().getModContainer("inventory_tools").orElseThrow()
                        .getMetadata().getVersion().getFriendlyString());
        GuiSettings.refresh();
    }

    @Override public void initGui() {
        super.initGui();
        clearOptions();
        int x = 10;
        for (Tab next : Tab.values()) {
            var button = new ButtonGeneric(x, 26, -1, 20,
                    next == Tab.GENERAL ? "General" : "Hotkeys");
            button.setEnabled(tab != next);
            addButton(button, (clicked, mouse) -> {
                getListWidget().applyPendingModifications();
                onSettingsChanged();
                tab = next;
                reCreateListWidget();
                initGui();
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
        if (getListWidget() != null) getListWidget().applyPendingModifications();
        InventoryTools.INSTANCE.config.save();
        InputEventHandler.getKeybindManager().updateUsedKeys();
        super.removed();
    }

    @Override protected void onSettingsChanged() {
        super.onSettingsChanged();
        InventoryTools.INSTANCE.config.save();
        InputEventHandler.getKeybindManager().updateUsedKeys();
    }
}
