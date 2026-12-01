package dev.rickebo.technicalconfig;

import fi.dy.masa.malilib.gui.GuiConfigsBase;
import java.util.function.BiConsumer;

public final class NavigationProvider implements BiConsumer<GuiConfigsBase, Runnable> {
    @Override public void accept(GuiConfigsBase screen, Runnable flushPendingEdits) {
        HubNavigation.attachToModule(screen, flushPendingEdits);
    }
}
