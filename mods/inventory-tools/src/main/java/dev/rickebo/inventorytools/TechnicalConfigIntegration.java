package dev.rickebo.inventorytools;

import fi.dy.masa.malilib.config.IConfigBase;
import fi.dy.masa.malilib.gui.GuiBase;
import fi.dy.masa.malilib.gui.GuiConfigsBase;
import fi.dy.masa.malilib.registry.Registry;
import fi.dy.masa.malilib.util.data.ModInfo;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Supplier;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.screens.Screen;

public final class TechnicalConfigIntegration implements Supplier<List<IConfigBase>>, Runnable {
    static Screen parent(Screen current) {
        if (!FabricLoader.getInstance().isModLoaded("technical_config")) return current;
        return FabricLoader.getInstance().getEntrypoints("technical_config_screen_parent", Function.class).stream()
                .map(provider -> ((Function<Screen, Screen>) provider).apply(current)).findFirst().orElse(current);
    }

    static void addNavigation(GuiConfigsBase screen, Runnable flush) {
        for (BiConsumer<?, ?> provider : FabricLoader.getInstance()
                .getEntrypoints("technical_config_navigation", BiConsumer.class)) {
            @SuppressWarnings("unchecked")
            BiConsumer<GuiConfigsBase, Runnable> navigation = (BiConsumer<GuiConfigsBase, Runnable>) provider;
            navigation.accept(screen, flush);
        }
    }

    static boolean openHub() {
        if (!FabricLoader.getInstance().isModLoaded("technical_config")) return false;
        ModInfo hub = Registry.CONFIG_SCREEN.getAllModsWithConfigScreens().stream()
                .filter(info -> info.modId().equals("technical_config")).findFirst().orElse(null);
        if (hub == null) return false;
        var factory = Registry.CONFIG_SCREEN.getConfigScreenFactoryFor(hub);
        if (factory == null) return false;
        GuiBase screen = factory.get();
        if (screen != null) GuiBase.openGui(screen);
        return screen != null;
    }

    @Override public List<IConfigBase> get() {
        return GuiSettings.hotkeyRows().stream().filter(row -> !row.getName().equals("openConfigGui")).toList();
    }

    @Override public void run() {
        InventoryConfig config = InventoryTools.INSTANCE.config;
        if (config != null) { GuiSettings.storeHotkeys(config); config.save(); }
    }
}
