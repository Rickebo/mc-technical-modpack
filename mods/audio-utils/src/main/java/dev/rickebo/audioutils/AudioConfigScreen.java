package dev.rickebo.audioutils;

import fi.dy.masa.malilib.event.InputEventHandler;
import fi.dy.masa.malilib.gui.GuiConfigsBase;
import fi.dy.masa.malilib.gui.button.ButtonGeneric;
import java.util.List;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;

public final class AudioConfigScreen extends GuiConfigsBase {
    private enum Tab { GENERAL, ENTITIES, BLOCKS, HOTKEYS }
    private static Tab tab = Tab.GENERAL;

    public AudioConfigScreen() {
        super(10, HubPresent() ? 74 : 50, "audio_utils",
                Minecraft.getInstance().gui.screen(), "audio_utils.gui.title",
                FabricLoader.getInstance().getModContainer("audio_utils").orElseThrow()
                        .getMetadata().getVersion().getFriendlyString());
        setParent(TechnicalConfigIntegration.parent(Minecraft.getInstance().gui.screen()));
    }

    @Override public void initGui() {
        super.initGui();
        clearOptions();
        TechnicalConfigIntegration.addNavigation(this, this::flushPending);
        int x = 10;
        for (Tab next : Tab.values()) {
            if (HubPresent() && next == Tab.HOTKEYS) continue;
            String label = switch (next) {
                case GENERAL -> "General";
                case ENTITIES -> "Entity Sounds";
                case BLOCKS -> "Block Sounds";
                case HOTKEYS -> "Hotkeys";
            };
            var button = new ButtonGeneric(x, HubPresent() ? 50 : 26, -1, 20, label);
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
        return ConfigOptionWrapper.createFor(switch (tab) {
            case GENERAL -> GuiSettings.general();
            case ENTITIES -> GuiSettings.entities();
            case BLOCKS -> GuiSettings.blockSounds();
            case HOTKEYS -> GuiSettings.hotkeyRows();
        });
    }

    @Override protected int getConfigWidth() { return 250; }

    @Override protected void onSettingsChanged() {
        super.onSettingsChanged();
        AudioUtilsClient.config.save();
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

    private static boolean HubPresent() {
        return FabricLoader.getInstance().isModLoaded("technical_config");
    }
}
