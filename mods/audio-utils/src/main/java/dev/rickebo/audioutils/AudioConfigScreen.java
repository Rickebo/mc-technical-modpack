package dev.rickebo.audioutils;

import fi.dy.masa.malilib.event.InputEventHandler;
import fi.dy.masa.malilib.gui.GuiConfigsBase;
import fi.dy.masa.malilib.gui.button.ButtonGeneric;
import java.util.List;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;

public final class AudioConfigScreen extends GuiConfigsBase {
    private enum Tab { GENERAL, ENTITIES, BLOCKS, OTHER, HOTKEYS }
    private static Tab tab = Tab.GENERAL;

    public AudioConfigScreen() {
        super(10, configTop(), "audio_utils",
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
        int y = HubPresent() ? 50 : 26;
        for (Tab next : Tab.values()) {
            if (HubPresent() && next == Tab.HOTKEYS) continue;
            String label = tabLabel(next);
            int buttonWidth = Minecraft.getInstance().font.width(label) + 10;
            if (x + buttonWidth > width - 10) {
                x = 10;
                y += 22;
            }
            var button = new ButtonGeneric(x, y, -1, 20, label);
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
        return ConfigOptionWrapper.createFor(switch (tab) {
            case GENERAL -> GuiSettings.general();
            case ENTITIES -> GuiSettings.entities();
            case BLOCKS -> GuiSettings.blockSounds();
            case OTHER -> GuiSettings.otherSounds();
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

    private static int configTop() {
        int rows = tabRowCount();
        return (HubPresent() ? 74 : 50) + (rows > 1 ? 22 : 0);
    }

    private static int tabRowCount() {
        int scaledWidth = Minecraft.getInstance().getWindow().getGuiScaledWidth();
        int x = 10;
        int rows = 1;
        for (Tab next : Tab.values()) {
            if (HubPresent() && next == Tab.HOTKEYS) continue;
            int buttonWidth = Minecraft.getInstance().font.width(tabLabel(next)) + 10;
            if (x + buttonWidth > scaledWidth - 10) {
                x = 10;
                rows++;
            }
            x += buttonWidth + 3;
        }
        return rows;
    }

    private static String tabLabel(Tab next) {
        return switch (next) {
            case GENERAL -> "General";
            case ENTITIES -> "Entity Sounds";
            case BLOCKS -> "Block Sounds";
            case OTHER -> useShortOtherLabel() ? "Other" : "Other Sounds";
            case HOTKEYS -> "Hotkeys";
        };
    }

    private static boolean useShortOtherLabel() {
        int scaledWidth = Minecraft.getInstance().getWindow().getGuiScaledWidth();
        int fullWidth = 20;
        for (Tab next : Tab.values()) {
            if (HubPresent() && next == Tab.HOTKEYS) continue;
            String label = switch (next) {
                case GENERAL -> "General";
                case ENTITIES -> "Entity Sounds";
                case BLOCKS -> "Block Sounds";
                case OTHER -> "Other Sounds";
                case HOTKEYS -> "Hotkeys";
            };
            fullWidth += Minecraft.getInstance().font.width(label) + 10 + 3;
        }
        return fullWidth - 3 > scaledWidth;
    }
}
