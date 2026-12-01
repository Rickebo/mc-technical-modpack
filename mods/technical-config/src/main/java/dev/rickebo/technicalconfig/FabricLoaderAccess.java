package dev.rickebo.technicalconfig;

import java.util.List;
import java.util.function.Supplier;
import net.fabricmc.loader.api.FabricLoader;

final class FabricLoaderAccess {
    private FabricLoaderAccess() { }

    @SuppressWarnings({"rawtypes", "unchecked"})
    static List<Supplier<?>> hotkeyProviders() {
        return (List) FabricLoader.getInstance().getEntrypoints("technical_config_hotkeys", Supplier.class);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    static List<Runnable> saveProviders() {
        return (List) FabricLoader.getInstance().getEntrypoints("technical_config_save", Runnable.class);
    }
}
