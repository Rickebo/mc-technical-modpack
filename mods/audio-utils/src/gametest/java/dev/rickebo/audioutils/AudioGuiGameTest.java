package dev.rickebo.audioutils;

import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.InputConstants;
import fi.dy.masa.malilib.gui.GuiConfigsBase;
import fi.dy.masa.malilib.gui.GuiListBase;
import fi.dy.masa.malilib.gui.GuiTextFieldGeneric;
import fi.dy.masa.malilib.gui.widgets.WidgetBase;
import fi.dy.masa.malilib.gui.widgets.WidgetListEntryBase;
import fi.dy.masa.malilib.gui.widgets.WidgetListConfigOptions;
import fi.dy.masa.malilib.gui.widgets.WidgetSearchBar;
import fi.dy.masa.malilib.gui.button.ButtonBase;
import fi.dy.masa.malilib.gui.button.ConfigButtonBoolean;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import org.slf4j.LoggerFactory;

/** Clicks and saves the actual MaLiLib controls with the normal keybind and search bar. */
public final class AudioGuiGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        var path = FabricLoader.getInstance().getConfigDir().resolve("audio-utils.json");
        AudioConfig oldConfig = AudioUtilsClient.config;
        byte[] oldFile;
        try { oldFile = Files.exists(path) ? Files.readAllBytes(path) : null; }
        catch (java.io.IOException error) { throw new AssertionError(error); }

        try {
            context.runOnClient(mc -> {
                AudioUtilsClient.config = new AudioConfig();
                GuiSettings.readHotkeys();
                GuiSettings.refresh();
                if (!AudioUtilsClient.config.enabled || !AudioUtilsClient.config.mutedEntityTypes.isEmpty())
                    throw new AssertionError("Audio Utils should start enabled with all mob sounds on");
                for (String id : List.of("minecraft:villager", "minecraft:iron_golem",
                        "minecraft:snow_golem", "minecraft:copper_golem")) {
                    if (!GuiSettings.hasEntityToggle(id)) throw new AssertionError("Missing MISC mob row " + id);
                    if (!GuiSettings.entitySoundEnabled(id)) throw new AssertionError("Mob sound should start enabled: " + id);
                }
                if (!GuiSettings.entitySoundEnabled("minecraft:enderman"))
                    throw new AssertionError("Enderman sound should start enabled by default");
                if (GuiSettings.hasEntityToggle("minecraft:oak_boat") || GuiSettings.hasEntityToggle("minecraft:arrow"))
                    throw new AssertionError("Non-mob MISC entities should not clutter the mob list");
            });
            chord(context, InputConstants.KEY_V, InputConstants.KEY_A);
            context.waitForScreen(AudioConfigScreen.class);
            long opened = System.nanoTime();
            context.waitFor(mc -> System.nanoTime() - opened > 150_000_000L);
            context.runOnClient(mc -> {
                AudioConfigScreen screen = (AudioConfigScreen) mc.gui.screen();
                clickTab(screen, "Entity Sounds");
                WidgetListConfigOptions list = (WidgetListConfigOptions) field(screen, "widget");
                WidgetSearchBar search = list.getSearchBarWidget();
                search.setSearchOpen(true);
                ((GuiTextFieldGeneric) field(search, "searchBox")).setValueWrapper("enderman");
                list.refreshEntries();
                clickOption(screen, GuiSettings.entityToggleName("minecraft:enderman"));
                if (!AudioUtilsClient.config.mutedEntityTypes.contains("minecraft:enderman"))
                    throw new AssertionError("Turning a mob sound off did not persist its mute state");
                if (GuiSettings.entitySoundEnabled("minecraft:enderman"))
                    throw new AssertionError("Muted Enderman row still appears enabled");
            });
            context.waitTicks(2);
            context.takeScreenshot("audio-utils-entity-mutes");
            context.getInput().pressKey(InputConstants.KEY_ESCAPE);
            context.waitTicks(2);
            // The search bar may consume the first Escape to dismiss its text focus.
            context.getInput().pressKey(InputConstants.KEY_ESCAPE);
            context.waitFor(mc -> mc.gui.screen() instanceof TitleScreen || mc.gui.screen() == null, 80);
            context.runOnClient(mc -> {
                AudioConfig loaded = AudioConfig.load();
                if (!loaded.enabled || !loaded.mutedEntityTypes.contains("minecraft:enderman"))
                    throw new AssertionError("Entity mute row did not persist by registry ID");
                AudioUtilsClient.config = loaded;
            });
            LoggerFactory.getLogger("audio-utils-test").info(
                    "MaLiLib screen shortcut, searchable per-entity toggle, registry rows, and config persistence passed.");
        } catch (Exception error) {
            throw new AssertionError("Audio Utils GUI game test failed", error);
        } finally {
            context.runOnClient(mc -> {
                mc.gui.setScreen(new TitleScreen());
                AudioUtilsClient.config = oldConfig;
                GuiSettings.readHotkeys();
                GuiSettings.refresh();
            });
            try {
                if (oldFile == null) Files.deleteIfExists(path);
                else Files.write(path, oldFile);
            } catch (java.io.IOException error) { throw new AssertionError(error); }
        }
    }

    private static void chord(ClientGameTestContext context, int first, int second) {
        preKey(context, first, 1);
        context.getInput().holdKey(first);
        key(context, second);
        preKey(context, first, 0);
        context.getInput().releaseKey(first);
    }

    private static void key(ClientGameTestContext context, int key) {
        preKey(context, key, 1);
        context.getInput().holdKey(key);
        preKey(context, key, 0);
        context.getInput().releaseKey(key);
        context.waitTick();
    }

    private static void preKey(ClientGameTestContext context, int key, int action) {
        context.runOnClient(mc -> fi.dy.masa.malilib.hotkeys.KeybindMulti.onKeyInputPre(
                new net.minecraft.client.input.KeyEvent(key, 0, 0), action));
    }

    private static Object field(Object owner, String name) {
        for (Class<?> type = owner.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(owner);
            } catch (NoSuchFieldException ignored) {
            } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
        }
        throw new AssertionError("Missing GUI field " + name);
    }

    private static Object row(AudioConfigScreen screen, String name) {
        try {
            var getter = GuiListBase.class.getDeclaredMethod("getListWidget");
            getter.setAccessible(true);
            for (Object entry : (List<?>) field(getter.invoke(screen), "listWidgets")) {
                var wrapper = (GuiConfigsBase.ConfigOptionWrapper) ((WidgetListEntryBase<?>) entry).getEntry();
                if (wrapper.getConfig().getName().equals(name)) return entry;
            }
        } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
        throw new AssertionError("Missing searchable entity row " + name);
    }

    private static void clickOption(AudioConfigScreen screen, String name) {
        for (Object widget : (List<?>) field(row(screen, name), "subWidgets")) {
            if (widget instanceof ConfigButtonBoolean button) {
                click(screen, button);
                return;
            }
        }
        throw new AssertionError("Missing boolean control for " + name);
    }

    private static void clickTab(AudioConfigScreen screen, String label) {
        for (Object button : (List<?>) field(screen, "buttons")) {
            if (label.equals(field(button, "displayString"))) { click(screen, (ButtonBase) button); return; }
        }
        throw new AssertionError("Missing tab " + label);
    }

    private static void click(AudioConfigScreen screen, WidgetBase button) {
        var event = new MouseButtonEvent(button.getX() + button.getWidth() / 2d,
                button.getY() + button.getHeight() / 2d,
                new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));
        screen.onMouseClicked(event, false);
        screen.onMouseReleased(event);
    }
}
