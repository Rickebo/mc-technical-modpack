package dev.rickebo.technicalconfig;

import java.util.function.Function;
import net.minecraft.client.gui.screens.Screen;

public final class ParentProvider implements Function<Screen, Screen> {
    @Override public Screen apply(Screen current) { return HubNavigation.parentForModule(current); }
}
