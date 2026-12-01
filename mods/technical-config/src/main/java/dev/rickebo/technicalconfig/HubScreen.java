package dev.rickebo.technicalconfig;

import fi.dy.masa.malilib.event.InputEventHandler;
import fi.dy.masa.malilib.gui.GuiConfigsBase;
import fi.dy.masa.malilib.gui.button.ButtonGeneric;
import fi.dy.masa.malilib.render.GuiContext;
import java.util.List;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.ChatComponent.ChatMethod;

public final class HubScreen extends GuiConfigsBase {
    private HubNavigation.Section section = HubNavigation.Section.OVERVIEW;

    HubScreen(net.minecraft.client.gui.screens.Screen parent) {
        super(10, 74, "technical_config", parent, "technical_config.gui.title",
                FabricLoader.getInstance().getModContainer("technical_config").orElseThrow()
                        .getMetadata().getVersion().getFriendlyString());
        setParent(parent);
        HubNavigation.registerRoot(this);
    }

    HubNavigation.Section section() { return section; }

    void show(HubNavigation.Section next, boolean refresh) {
        section = next;
        if (refresh && Minecraft.getInstance().gui.screen() == this) refreshPage();
    }

    void refreshPage() {
        reCreateListWidget();
        initGui();
    }

    @Override public void initGui() {
        super.initGui();
        clearOptions();
        HubNavigation.attachToHub(this, this::flushPending);
        if (section == HubNavigation.Section.OVERVIEW) {
            // Overview copy is drawn after the config list, which otherwise covers WidgetLabels.
        } else if (section == HubNavigation.Section.MOBS) {
            addButton(new ButtonGeneric(10, 132, 190, 20, "Prefill /mobutils select"), (button, mouse) ->
                    Minecraft.getInstance().gui.openChatAndAddText(ChatMethod.MESSAGE, "/mobutils select"));
            addButton(new ButtonGeneric(206, 132, 194, 20, "Prefill Feather Falling IV"), (button, mouse) ->
                    Minecraft.getInstance().gui.openChatAndAddText(ChatMethod.MESSAGE,
                            "/mobutils trade minecraft:feather_falling 4"));
            addButton(new ButtonGeneric(10, 160, 176, 20, "Prefill /mobutils clear"), (button, mouse) ->
                    Minecraft.getInstance().gui.openChatAndAddText(ChatMethod.MESSAGE, "/mobutils clear"));
        }
    }

    @Override public void drawContents(GuiContext context, int mouseX, int mouseY, float partialTicks) {
        if (section == HubNavigation.Section.HOTKEYS) super.drawContents(context, mouseX, mouseY, partialTicks);
        if (section == HubNavigation.Section.OVERVIEW) {
            drawStringWithShadow(context, "Client settings for Rickebo's technical mods.", 10, 82, 0xFFFFFFFF);
            drawStringWithShadow(context, "Choose Tools, Inventory, Audio, or combined Hotkeys above.", 10, 104, 0xFFFFFFFF);
        } else if (section == HubNavigation.Section.MOBS) {
            drawStringWithShadow(context, "Mob Utils is server-side; trade editing requires operator rights.", 10, 82, 0xFFFFFFFF);
            drawStringWithShadow(context, "Buttons only prefill chat; they do not send commands.", 10, 104, 0xFFFFFFFF);
            drawStringWithShadow(context, "Creeper block damage uses a server game rule.", 10, 190, 0xFFFFFFFF);
        }
    }

    @Override public List<ConfigOptionWrapper> getConfigs() {
        return section == HubNavigation.Section.HOTKEYS
                ? ConfigOptionWrapper.createFor(HubSettings.hotkeyRows()) : List.of();
    }

    @Override protected int getConfigWidth() { return 180; }

    @Override protected void onSettingsChanged() {
        super.onSettingsChanged();
        HubSettings.saveAll();
    }

    @Override public void removed() {
        flushPending();
        super.removed();
    }

    void flushPending() {
        setActiveKeybindButton(null);
        if (getListWidget() != null) getListWidget().applyPendingModifications();
        HubSettings.saveAll();
        InputEventHandler.getKeybindManager().updateUsedKeys();
    }
}
