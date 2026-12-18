package dev.rickebo.inventorytools;

import com.mojang.blaze3d.platform.InputConstants;
import fi.dy.masa.malilib.gui.GuiConfigsBase;
import fi.dy.masa.malilib.gui.GuiListBase;
import fi.dy.masa.malilib.gui.widgets.WidgetBase;
import fi.dy.masa.malilib.gui.widgets.WidgetListEntryBase;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;

/** A keybind-only edit must survive closing settings and a fresh config reload. */
public final class KeybindGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        var path = FabricLoader.getInstance().getConfigDir().resolve("inventory-tools.json");
        InventoryConfig original = InventoryTools.INSTANCE.config;
        try {
            byte[] previous = Files.exists(path) ? Files.readAllBytes(path) : null;
            try {
                context.runOnClient(mc -> {
                    var stored = InventoryConfig.load().hotkeys;
                    if (stored.has("Bindings") && stored.getAsJsonObject("Bindings").has("sortNow")) {
                        var binding = stored.getAsJsonObject("Bindings").getAsJsonObject("sortNow");
                        if (!binding.get("keys").getAsString().equals(GuiSettings.SORT.getKeybind().getStringValue()))
                            throw new AssertionError("Startup ignored saved sort binding: disk=" + binding
                                    + " runtime=" + GuiSettings.SORT.getKeybind().getStringValue());
                    }
                });
                context.runOnClient(mc -> GuiSettings.open());
                context.waitForScreen(InventoryToolsConfigScreen.class);
                context.waitTicks(4);
                context.runOnClient(mc -> {
                    var screen = (InventoryToolsConfigScreen) mc.gui.screen();
                    try {
                        var getter = GuiListBase.class.getDeclaredMethod("getListWidget");
                        getter.setAccessible(true);
                        for (Object entry : (List<?>) field(getter.invoke(screen), "activeListWidgets")) {
                            var wrapper = (GuiConfigsBase.ConfigOptionWrapper) ((WidgetListEntryBase<?>) entry).getEntry();
                            if (!wrapper.getConfig().getName().equals("sortNow")) continue;
                            for (Object widget : (List<?>) field(entry, "subWidgets")) {
                                if (!widget.getClass().getSimpleName().startsWith("ConfigButtonKeybind")) continue;
                                var button = (WidgetBase) widget;
                                var click = new MouseButtonEvent(button.getX() + button.getWidth() / 2d,
                                        button.getY() + button.getHeight() / 2d,
                                        new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));
                                screen.onMouseClicked(click, false);
                                screen.onMouseReleased(click);
                                return;
                            }
                        }
                        throw new AssertionError("Sort keybind widget is missing");
                    } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
                });
                context.runOnClient(mc -> fi.dy.masa.malilib.hotkeys.KeybindMulti.onKeyInputPre(
                        new KeyEvent(InputConstants.KEY_F7, 0, 0, false), 1));
                context.getInput().holdKey(InputConstants.KEY_F7);
                context.runOnClient(mc -> fi.dy.masa.malilib.hotkeys.KeybindMulti.onKeyInputPre(
                        new KeyEvent(InputConstants.KEY_F7, 0, 0, false), 0));
                context.getInput().releaseKey(InputConstants.KEY_F7);
                context.waitTick();
                context.getInput().pressKey(InputConstants.KEY_ESCAPE);
                context.getInput().pressKey(InputConstants.KEY_ESCAPE);
                context.waitForScreen(TitleScreen.class);
                context.runOnClient(mc -> {
                    if (!GuiSettings.SORT.getKeybind().getStringValue().equals("F7"))
                        throw new AssertionError("GUI capture did not set F7: " + GuiSettings.SORT.getKeybind().getStringValue());
                    InventoryTools.INSTANCE.config = InventoryConfig.load();
                    GuiSettings.SORT.getKeybind().setValueFromString("Y");
                    GuiSettings.readHotkeys();
                    if (!GuiSettings.SORT.getKeybind().getStringValue().equals("F7"))
                        throw new AssertionError("Keybind-only GUI edit was lost on disk/reload: "
                                + GuiSettings.SORT.getKeybind().getStringValue());
                });
            } finally {
                context.runOnClient(mc -> {
                    mc.gui.setScreen(new TitleScreen());
                    InventoryTools.INSTANCE.config = original;
                    GuiSettings.readHotkeys();
                    GuiSettings.refresh();
                });
                if (previous == null) Files.deleteIfExists(path); else Files.write(path, previous);
            }
        } catch (java.io.IOException e) { throw new AssertionError(e); }
    }

    private static Object field(Object owner, String name) {
        for (Class<?> type = owner.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(owner);
            } catch (NoSuchFieldException ignored) {
            } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
        }
        throw new AssertionError("Missing test field " + name);
    }
}
