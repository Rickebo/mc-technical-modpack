package dev.rickebo.technicalconfig;

import fi.dy.masa.malilib.gui.GuiBase;
import fi.dy.masa.malilib.gui.GuiConfigsBase;
import fi.dy.masa.malilib.gui.button.ButtonGeneric;
import fi.dy.masa.malilib.registry.Registry;
import fi.dy.masa.malilib.util.data.ModInfo;
import java.util.List;
import java.util.function.BiConsumer;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

public final class HubNavigation {
    public enum Section {
        OVERVIEW("Overview", null), TOOLS("Tools", "auto_tool_switch"),
        INVENTORY("Inventory", "inventory_tools"), AUDIO("Audio", "audio_utils"),
        MOBS("Mobs", null), HOTKEYS("Hotkeys", null);

        final String label;
        final String modId;
        Section(String label, String modId) { this.label = label; this.modId = modId; }
    }

    private static HubScreen root;
    private HubNavigation() { }

    static void registerRoot(HubScreen screen) { root = screen; }

    static void registerLifecycle() {
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> HubSettings.saveAll());
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            if (root != null) root.setParent(null);
            root = null;
        });
    }

    static Screen parentForModule(Screen current) {
        if (!FabricLoader.getInstance().isModLoaded("technical_config")) return current;
        HubScreen activeRoot = activeRootFor(current);
        if (activeRoot != null) {
            root = activeRoot;
            return activeRoot;
        }
        // A module opened from outside our active screen flow starts a new session,
        // even if a stale root has not yet been cleared by the next client tick.
        root = new HubScreen(parentOutsideOurScreens(current));
        return root;
    }

    static GuiBase registryScreen() {
        Screen current = Minecraft.getInstance().gui.screen();
        HubScreen activeRoot = activeRootFor(current);
        if (activeRoot != null) {
            root = activeRoot;
            return activeRoot;
        }
        root = new HubScreen(parentOutsideOurScreens(current));
        return root;
    }

    public static void open() {
        Screen current = Minecraft.getInstance().gui.screen();
        HubScreen activeRoot = activeRootFor(current);
        if (activeRoot != null) root = activeRoot;
        else root = new HubScreen(parentOutsideOurScreens(current));
        if (current == root) root.flushPending();
        root.show(Section.OVERVIEW, false);
        if (Minecraft.getInstance().gui.screen() != root) GuiBase.openGui(root);
        else root.refreshPage();
    }

    static void tick(Minecraft client) {
        if (root != null && activeRootFor(client.gui.screen()) == null) root = null;
    }

    static void attachToModule(GuiConfigsBase screen, Runnable flush) {
        addNavigationButtons(screen, flush);
    }

    static void attachToHub(HubScreen screen, Runnable flush) {
        addNavigationButtons(screen, flush);
    }

    private static void addNavigationButtons(GuiConfigsBase screen, Runnable flush) {
        int x = 10;
        for (Section section : Section.values()) {
            var button = new ButtonGeneric(x, 26, -1, 20, section.label);
            button.setEnabled(!isSelected(screen, section) &&
                    (section.modId == null || FabricLoader.getInstance().isModLoaded(section.modId)));
            screen.addButton(button, (clicked, mouse) -> {
                if (flush != null) flush.run();
                navigate(screen, section);
                return true;
            });
            x += button.getWidth() + 3;
        }
    }

    private static boolean isSelected(GuiConfigsBase screen, Section section) {
        if (screen instanceof HubScreen hub) return hub.section() == section;
        return section.modId != null && section.modId.equals(screen.getModId());
    }

    private static void navigate(GuiConfigsBase current, Section section) {
        HubScreen activeRoot = activeRootFor(current);
        if (activeRoot != null) root = activeRoot;
        else root = new HubScreen(parentOutsideOurScreens(current));
        if (section == Section.OVERVIEW || section == Section.MOBS || section == Section.HOTKEYS) {
            boolean alreadyAtRoot = Minecraft.getInstance().gui.screen() == root;
            root.show(section, false);
            if (alreadyAtRoot) root.refreshPage();
            else GuiBase.openGui(root);
            return;
        }

        // Every feature screen is a leaf whose parent is this one Overview root.
        root.show(Section.OVERVIEW, false);
        if (Minecraft.getInstance().gui.screen() != root) GuiBase.openGui(root);
        openRegisteredModule(section.modId);
    }

    private static void openRegisteredModule(String modId) {
        ModInfo info = Registry.CONFIG_SCREEN.getAllModsWithConfigScreens().stream()
                .filter(candidate -> candidate.modId().equals(modId)).findFirst().orElse(null);
        if (info == null) {
            Minecraft.getInstance().gui.setScreen(root);
            return;
        }
        var factory = Registry.CONFIG_SCREEN.getConfigScreenFactoryFor(info);
        if (factory != null) {
            GuiBase screen = factory.get();
            if (screen != null) GuiBase.openGui(screen);
        }
    }

    private static Screen parentOutsideOurScreens(Screen current) {
        Screen parent = current;
        while (parent instanceof GuiConfigsBase gui && isOurs(gui)) parent = gui.getParent();
        return parent;
    }

    private static HubScreen activeRootFor(Screen screen) {
        if (screen instanceof HubScreen hub) return hub;
        if (screen instanceof GuiConfigsBase configs && isOurs(configs) &&
                configs.getParent() instanceof HubScreen hub) return hub;
        return null;
    }

    private static boolean isHubPage(Screen screen) {
        if (screen instanceof HubScreen) return true;
        if (!(screen instanceof GuiConfigsBase configs)) return false;
        String id = configs.getModId();
        return id.equals("technical_config") || id.equals("auto_tool_switch") ||
                id.equals("inventory_tools") || id.equals("audio_utils");
    }

    private static boolean isOurs(GuiConfigsBase screen) {
        String id = screen.getModId();
        return id.equals("technical_config") || id.equals("auto_tool_switch") ||
                id.equals("inventory_tools") || id.equals("audio_utils");
    }

    static void addModuleNavigation(GuiConfigsBase screen, Runnable flush) {
        for (BiConsumer<?, ?> provider : FabricLoader.getInstance()
                .getEntrypoints("technical_config_navigation", BiConsumer.class)) {
            @SuppressWarnings("unchecked")
            BiConsumer<GuiConfigsBase, Runnable> navigation = (BiConsumer<GuiConfigsBase, Runnable>) provider;
            navigation.accept(screen, flush);
        }
    }
}
