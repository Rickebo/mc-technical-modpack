package dev.rickebo.autotool;

import com.mojang.blaze3d.platform.InputConstants;
import fi.dy.masa.malilib.gui.GuiConfigsBase;
import fi.dy.masa.malilib.gui.GuiListBase;
import fi.dy.masa.malilib.gui.button.ButtonBase;
import fi.dy.masa.malilib.gui.widgets.WidgetBase;
import fi.dy.masa.malilib.gui.widgets.WidgetListEntryBase;
import fi.dy.masa.malilib.gui.wrappers.TextFieldWrapper;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;

/** Actual MaLiLib widgets and key input, with legacy-file and reload verification. */
public final class GuiGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        var path = FabricLoader.getInstance().getConfigDir().resolve("auto-tool-switch.json");
        var original = AutoToolSwitch.INSTANCE.config;
        GuiSettings.storeHotkeys(original);
        byte[] oldFile;
        try { oldFile = Files.exists(path) ? Files.readAllBytes(path) : null; }
        catch (java.io.IOException e) { throw new AssertionError(e); }
        try {
            Files.writeString(path, "{\"enabled\":false,\"durabilityReserve\":7,\"restoreOnRelease\":false,\"debug\":true,\"lockedSlots\":[2,8]}");
            context.runOnClient(mc -> {
                AutoToolSwitch.INSTANCE.config = ToolConfig.load();
                GuiSettings.OPEN.getKeybind().setValueFromString("V,C");
                GuiSettings.OPEN.getKeybind().resetSettingsToDefaults();
                GuiSettings.readHotkeys();
            });
            chord(context, InputConstants.KEY_V, InputConstants.KEY_C);
            context.waitForScreen(ToolConfigScreen.class);
            // MaLiLib intentionally suppresses the opening character for 100 ms.
            long opened = System.nanoTime();
            context.waitFor(mc -> System.nanoTime() - opened > 150_000_000L);
            context.runOnClient(mc -> {
                if (GuiSettings.ENABLED.getBooleanValue() || GuiSettings.RESERVE.getIntegerValue() != 7 ||
                        GuiSettings.RESTORE.getBooleanValue() || !GuiSettings.DEBUG.getBooleanValue() ||
                        !GuiSettings.LOCKS.get(1).getBooleanValue() || !GuiSettings.LOCKS.get(7).getBooleanValue())
                    throw new AssertionError("GUI did not preserve legacy settings");
                if (AutoToolSwitch.INSTANCE.config.dropPreference != DropPreference.DYNAMIC ||
                        !AutoToolSwitch.INSTANCE.config.fortuneOverrides.equals(ToolConfig.DEFAULT_FORTUNE_BLOCKS))
                    throw new AssertionError("legacy config did not get Dynamic and default ores");
                if (!GuiSettings.AUTO_BOAT.getBooleanValue() || !AutoToolSwitch.INSTANCE.config.autoBoat)
                    throw new AssertionError("Auto Boat did not default to enabled in the GUI");
                if (!GuiSettings.AUTO_COMBAT.getBooleanValue() || !AutoToolSwitch.INSTANCE.config.autoCombat)
                    throw new AssertionError("Auto Combat did not default to enabled in the GUI");
                clickOption((ToolConfigScreen) mc.gui.screen(), "autoCombat", "ConfigButtonBoolean");
                if (AutoToolSwitch.INSTANCE.config.autoCombat) throw new AssertionError("Auto Combat GUI toggle did not disable it");
                clickOption((ToolConfigScreen) mc.gui.screen(), "autoCombat", "ConfigButtonBoolean");
                if (!AutoToolSwitch.INSTANCE.config.autoCombat) throw new AssertionError("Auto Combat GUI toggle did not re-enable it");
                clickOption((ToolConfigScreen) mc.gui.screen(), "autoBoat", "ConfigButtonBoolean");
                if (AutoToolSwitch.INSTANCE.config.autoBoat) throw new AssertionError("Auto Boat GUI toggle did not disable it");
                clickOption((ToolConfigScreen) mc.gui.screen(), "autoBoat", "ConfigButtonBoolean");
                if (!AutoToolSwitch.INSTANCE.config.autoBoat) throw new AssertionError("Auto Boat GUI toggle did not re-enable it");
                clickOption((ToolConfigScreen) mc.gui.screen(), "dropPreference", "ConfigButtonOptionList");
                if (AutoToolSwitch.INSTANCE.config.dropPreference != DropPreference.SILK_TOUCH)
                    throw new AssertionError("GUI preference did not update runtime");
                if (!GuiSettings.RESERVE.getTranslatedName().equals("Durability reserve"))
                    throw new AssertionError("untranslated GUI label: " + GuiSettings.RESERVE.getTranslatedName());
                clickOption((ToolConfigScreen) mc.gui.screen(), "enabled", "ConfigButtonBoolean");
                if (!AutoToolSwitch.INSTANCE.config.enabled) throw new AssertionError("GUI toggle did not update runtime");
                if (!"R".equalsIgnoreCase(GuiSettings.ENABLED.getKeybind().getStringValue()))
                    throw new AssertionError("Master toggle should default to R: " + GuiSettings.ENABLED.getKeybind().getStringValue());
                var wrapper = (TextFieldWrapper<?>) field(row((ToolConfigScreen) mc.gui.screen(), "durabilityReserve"), "textField");
                wrapper.textField().setValueWrapper("");
                wrapper.setFocused(true);
            });
            context.getInput().typeChars("11");
            context.runOnClient(mc -> {
                var wrapper = (TextFieldWrapper<?>) field(row((ToolConfigScreen) mc.gui.screen(), "durabilityReserve"), "textField");
                if (!wrapper.textField().getValueWrapper().equals("11")) throw new AssertionError(
                        "numeric input did not reach widget: " + wrapper.textField().getValueWrapper());
                clickTab((ToolConfigScreen) mc.gui.screen(), "Hotbar");
            });
            context.runOnClient(mc -> {
                if (AutoToolSwitch.INSTANCE.config.durabilityReserve != 11) throw new AssertionError(
                        "tab switch lost numeric edit: " + AutoToolSwitch.INSTANCE.config.durabilityReserve + " native=" + GuiSettings.RESERVE.getIntegerValue());
                clickOption((ToolConfigScreen) mc.gui.screen(), "lockSlot1", "ConfigButtonBoolean");
                if (!AutoToolSwitch.INSTANCE.config.lockedSlots.containsAll(List.of(1, 2, 8)))
                    throw new AssertionError("hotbar edits lost existing locks");
            });
            context.waitTicks(2);
            context.takeScreenshot("auto-tool-switch-hotbar");
            context.runOnClient(mc -> {
                clickTab((ToolConfigScreen) mc.gui.screen(), "Overrides");
                clickOption((ToolConfigScreen) mc.gui.screen(), "fortuneOverrides", "ConfigButtonStringList");
            });
            context.waitFor(mc -> mc.gui.screen() != null && mc.gui.screen().getClass().getSimpleName().contains("StringList"));
            context.getInput().pressKey(InputConstants.KEY_ESCAPE);
            context.waitForScreen(ToolConfigScreen.class);
            context.runOnClient(mc -> {
                clickOption((ToolConfigScreen) mc.gui.screen(),
                        GuiSettings.overrideToggleName("minecraft:coal_ore", true), "ConfigButtonBoolean");
                if (!AutoToolSwitch.INSTANCE.config.fortuneOverrides.contains("minecraft:coal_ore")
                        || !AutoToolSwitch.INSTANCE.config.disabledFortuneOverrides.contains("minecraft:coal_ore"))
                    throw new AssertionError("Disabling an ore override must preserve its configured rule: fortune="
                            + AutoToolSwitch.INSTANCE.config.fortuneOverrides + ", disabled="
                            + AutoToolSwitch.INSTANCE.config.disabledFortuneOverrides);
            });
            context.runOnClient(mc -> {
                GuiSettings.SILK_BLOCKS.setStrings(List.of("minecraft:ancient_debris"));
                clickTab((ToolConfigScreen) mc.gui.screen(), "Hotkeys");
                clickTab((ToolConfigScreen) mc.gui.screen(), "Overrides");
                clickOption((ToolConfigScreen) mc.gui.screen(),
                        GuiSettings.overrideToggleName("minecraft:ancient_debris", false), "ConfigButtonBoolean");
                if (!AutoToolSwitch.INSTANCE.config.silkOverrides.equals(List.of("minecraft:ancient_debris")))
                    throw new AssertionError("Per-block Silk override toggle did not enable the configured rule");
            });
            context.waitTicks(2);
            context.takeScreenshot("auto-tool-switch-overrides");
            context.runOnClient(mc -> {
                clickTab((ToolConfigScreen) mc.gui.screen(), "Hotkeys");
            });
            context.runOnClient(mc -> clickOption((ToolConfigScreen) mc.gui.screen(), "openConfigGui", "ConfigButtonKeybind"));
            chord(context, InputConstants.KEY_V, InputConstants.KEY_B);
            context.getInput().pressKey(InputConstants.KEY_ESCAPE);
            context.runOnClient(mc -> clickOption((ToolConfigScreen) mc.gui.screen(), "enabled", "ConfigButtonKeybind"));
            context.getInput().pressKey(InputConstants.KEY_J);
            context.getInput().pressKey(InputConstants.KEY_ESCAPE);
            context.waitTicks(2);
            context.takeScreenshot("auto-tool-switch-hotkeys");
            context.getInput().pressKey(InputConstants.KEY_ESCAPE);
            context.waitForScreen(TitleScreen.class);
            context.runOnClient(mc -> {
                var loaded = ToolConfig.load();
                if (loaded.dropPreference != DropPreference.SILK_TOUCH || !loaded.silkOverrides.equals(List.of("minecraft:ancient_debris")) ||
                        !loaded.autoBoat || !loaded.fortuneOverrides.contains("minecraft:coal_ore") ||
                        !loaded.autoCombat ||
                        !loaded.disabledFortuneOverrides.contains("minecraft:coal_ore") ||
                        !loaded.enabled || loaded.durabilityReserve != 11 || loaded.restoreOnRelease ||
                        !loaded.debug || !loaded.lockedSlots.containsAll(List.of(1, 2, 8)))
                    throw new AssertionError("GUI settings did not persist");
                AutoToolSwitch.INSTANCE.config = loaded;
                GuiSettings.OPEN.getKeybind().setValueFromString("V,C");
                GuiSettings.ENABLED.getKeybind().clearKeys();
                GuiSettings.readHotkeys();
                if (!GuiSettings.OPEN.getKeybind().getKeys().equals(List.of(InputConstants.KEY_V, InputConstants.KEY_B)))
                    throw new AssertionError("menu shortcut did not persist: " + GuiSettings.OPEN.getKeybind().getStringValue());
            });
            try (var world = context.worldBuilder().create()) {
                world.getConnection().waitForChunksDownload();
                key(context, InputConstants.KEY_J);
                context.runOnClient(mc -> {
                    if (AutoToolSwitch.INSTANCE.config.enabled) throw new AssertionError("rebound toggle hotkey did not run");
                    if (!overlayMessage(mc).contains("disabled")) throw new AssertionError("Toggle hotkey did not show actionbar feedback");
                });
                key(context, InputConstants.KEY_J);
                context.runOnClient(mc -> {
                    GuiSettings.ENABLED.getKeybind().setValueFromString("R");
                    AutoToolSwitch.INSTANCE.config.save();
                    GuiSettings.readHotkeys();
                });
                key(context, InputConstants.KEY_R);
                context.runOnClient(mc -> {
                    if (AutoToolSwitch.INSTANCE.config.enabled || !overlayMessage(mc).contains("disabled"))
                        throw new AssertionError("R did not toggle Auto Tool Switch with actionbar feedback: enabled=" +
                                AutoToolSwitch.INSTANCE.config.enabled + " overlay=" + overlayMessage(mc) +
                                " key=" + GuiSettings.ENABLED.getKeybind().getStringValue());
                });
                key(context, InputConstants.KEY_R);
                context.runOnClient(mc -> {
                    if (!AutoToolSwitch.INSTANCE.config.enabled || !overlayMessage(mc).contains("enabled"))
                        throw new AssertionError("R did not re-enable Auto Tool Switch with actionbar feedback");
                });
                context.getInput().pressKey(options -> options.keyChat);
                context.getInput().typeChars("/autotool toggle");
                context.getInput().pressKey(InputConstants.KEY_RETURN);
                context.waitTicks(2);
                context.runOnClient(mc -> {
                    if (AutoToolSwitch.INSTANCE.config.enabled || !overlayMessage(mc).contains("disabled"))
                        throw new AssertionError("/autotool toggle did not show disabled actionbar feedback");
                });
                context.getInput().pressKey(options -> options.keyChat);
                context.getInput().typeChars("/autotool toggle");
                context.getInput().pressKey(InputConstants.KEY_RETURN);
                context.waitTicks(2);
                context.runOnClient(mc -> {
                    if (!AutoToolSwitch.INSTANCE.config.enabled || !overlayMessage(mc).contains("enabled"))
                        throw new AssertionError("/autotool toggle did not show enabled actionbar feedback");
                });
                chord(context, InputConstants.KEY_V, InputConstants.KEY_B);
                context.waitForScreen(ToolConfigScreen.class);
                context.runOnClient(mc -> {
                    clickTab((ToolConfigScreen) mc.gui.screen(), "General");
                    clickOption((ToolConfigScreen) mc.gui.screen(), "enabled", "ConfigButtonBoolean");
                    if (AutoToolSwitch.INSTANCE.config.enabled || !overlayMessage(mc).contains("disabled"))
                        throw new AssertionError("In-game GUI did not show the disabled toggle actionbar");
                    clickOption((ToolConfigScreen) mc.gui.screen(), "enabled", "ConfigButtonBoolean");
                    if (!AutoToolSwitch.INSTANCE.config.enabled || !overlayMessage(mc).contains("enabled"))
                        throw new AssertionError("In-game GUI did not show the enabled toggle actionbar");
                });
                context.waitTicks(2);
                context.takeScreenshot("auto-tool-switch-general");
                context.getInput().pressKey(InputConstants.KEY_ESCAPE);
                context.waitFor(mc -> mc.gui.screen() == null);
                context.getInput().pressKey(options -> options.keyChat);
                context.getInput().typeChars("/autotool gui");
                context.getInput().pressKey(InputConstants.KEY_RETURN);
                context.waitForScreen(ToolConfigScreen.class);
                context.getInput().pressKey(InputConstants.KEY_ESCAPE);
                context.waitFor(mc -> mc.gui.screen() == null);
            }
            context.waitForScreen(TitleScreen.class);
            org.slf4j.LoggerFactory.getLogger("auto-tool-switch-test").info(
                    "GUI clicks, numeric edits, slot locks, key capture, rebound hotkeys, legacy settings, and saved reload passed.");
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        } finally {
            context.runOnClient(mc -> {
                mc.gui.setScreen(new TitleScreen());
                AutoToolSwitch.INSTANCE.config = original;
                GuiSettings.readHotkeys();
                GuiSettings.refresh();
            });
            try {
                if (oldFile == null) Files.deleteIfExists(path);
                else Files.write(path, oldFile);
            } catch (java.io.IOException e) { throw new AssertionError(e); }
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
        // Fabric injects into KeyboardHandler after SDL's event pump. Supply the
        // pressed-state prelude that MaLiLib normally receives from that pump.
        context.runOnClient(mc -> fi.dy.masa.malilib.hotkeys.KeybindMulti.onKeyInputPre(
                new net.minecraft.client.input.KeyEvent(key, 0, 0, false), action));
    }

    private static String overlayMessage(net.minecraft.client.Minecraft mc) {
        var message = (net.minecraft.network.chat.Component) field(mc.gui.hud, "overlayMessageString");
        return message == null ? "" : message.getString();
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
        throw new AssertionError("Missing MaLiLib test field " + name);
    }

    private static Object row(ToolConfigScreen screen, String name) {
        try {
            var getter = GuiListBase.class.getDeclaredMethod("getListWidget");
            getter.setAccessible(true);
            for (Object entry : (List<?>) field(getter.invoke(screen), "activeListWidgets")) {
                var wrapper = (GuiConfigsBase.ConfigOptionWrapper) ((WidgetListEntryBase<?>) entry).getEntry();
                if (wrapper.getConfig().getName().equals(name)) return entry;
            }
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
        throw new AssertionError("Missing visible option " + name);
    }

    private static void clickOption(ToolConfigScreen screen, String name, String type) {
        for (Object widget : (List<?>) field(row(screen, name), "subWidgets")) {
            if (widget.getClass().getSimpleName().startsWith(type)) {
                click(screen, (WidgetBase) widget);
                return;
            }
        }
        throw new AssertionError("Missing " + type + " widget for " + name);
    }

    private static void clickTab(ToolConfigScreen screen, String label) {
        for (Object button : buttons(screen)) {
            if (label.equals(field(button, "displayString"))) { click(screen, (ButtonBase) button); return; }
        }
        throw new AssertionError("Missing tab " + label);
    }

    private static List<?> buttons(ToolConfigScreen screen) {
        return ((List<?>) field(screen, "widgets")).stream()
                .filter(ButtonBase.class::isInstance)
                .toList();
    }

    private static void click(ToolConfigScreen screen, WidgetBase button) {
        var event = new MouseButtonEvent(button.getX() + button.getWidth() / 2d,
                button.getY() + button.getHeight() / 2d, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));
        screen.onMouseClicked(event, false);
        screen.onMouseReleased(event);
    }
}
