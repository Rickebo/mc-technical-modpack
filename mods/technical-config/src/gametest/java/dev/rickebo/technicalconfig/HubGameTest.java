package dev.rickebo.technicalconfig;

import com.mojang.blaze3d.platform.InputConstants;
import fi.dy.masa.malilib.config.IConfigBase;
import fi.dy.masa.malilib.gui.GuiBase;
import fi.dy.masa.malilib.gui.GuiConfigsBase;
import fi.dy.masa.malilib.gui.GuiListBase;
import fi.dy.masa.malilib.gui.button.ButtonBase;
import fi.dy.masa.malilib.gui.widgets.WidgetListEntryBase;
import fi.dy.masa.malilib.gui.wrappers.TextFieldWrapper;
import fi.dy.masa.malilib.hotkeys.IHotkey;
import fi.dy.masa.malilib.registry.Registry;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.ChatComponent.ChatMethod;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.network.chat.Component;

/** Native MaLiLib hub navigation, hotkeys, pending-edit saves, and back-stack coverage. */
public final class HubGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        var savedFiles = backupConfigs();
        try {
            context.waitForScreen(TitleScreen.class);
            Screen[] originalTitle = new Screen[1];
            HubScreen[] firstRoot = new HubScreen[1];
            context.runOnClient(mc -> {
                originalTitle[0] = mc.gui.screen();
                HubSettings.OPEN.getKeybind().setValueFromString("V,C");
            });

            chord(context, InputConstants.KEY_V, InputConstants.KEY_C);
            context.waitForScreen(HubScreen.class);
            context.waitTicks(2);
            context.takeScreenshot("technical-config-overview");
            context.runOnClient(mc -> {
                HubScreen hub = (HubScreen) mc.gui.screen();
                if (hub.section() != HubNavigation.Section.OVERVIEW || hub.getParent() != originalTitle[0])
                    throw new AssertionError("V+C should open Overview over the original parent: section=" +
                            hub.section() + ", parent=" + hub.getParent() + ", expected=" + originalTitle[0]);
                firstRoot[0] = hub;
            });
            verifyActiveRootOpenFlush(context);

            boolean fullPack = FabricLoader.getInstance().isModLoaded("auto_tool_switch") &&
                    FabricLoader.getInstance().isModLoaded("inventory_tools") &&
                    FabricLoader.getInstance().isModLoaded("audio_utils");
            if (fullPack) verifyModuleNavigationAndHotkeys(context, originalTitle[0], firstRoot[0]);
            verifyMobCommandPrefill(context);
            context.runOnClient(mc -> mc.gui.setScreen(new TitleScreen()));
            context.waitForScreen(TitleScreen.class);

            // Legacy per-mod GUI chords are inactive when the shared hub is installed.
            chord(context, InputConstants.KEY_J, InputConstants.KEY_C);
            context.runOnClient(mc -> {
                if (!(mc.gui.screen() instanceof TitleScreen)) throw new AssertionError("Legacy J+C still opens Inventory Tools");
            });
            chord(context, InputConstants.KEY_V, InputConstants.KEY_A);
            context.runOnClient(mc -> {
                if (!(mc.gui.screen() instanceof TitleScreen)) throw new AssertionError("Legacy V+A still opens Audio Utils");
            });
            if (fullPack) chord(context, InputConstants.KEY_F8, -1);
            else context.runOnClient(mc -> HubNavigation.open());
            context.waitForScreen(HubScreen.class);
            context.getInput().pressKey(InputConstants.KEY_ESCAPE);
            context.waitForScreen(TitleScreen.class);
            context.waitTicks(2);

            // Opening the registered feature screen directly (MaLiLib's screen switcher path)
            // must normalize its parent to a fresh Overview, not another feature screen.
            if (FabricLoader.getInstance().isModLoaded("auto_tool_switch")) {
                context.runOnClient(mc -> {
                    Screen[] freshParent = {mc.gui.screen()};
                    var info = Registry.CONFIG_SCREEN.getAllModsWithConfigScreens().stream()
                            .filter(mod -> mod.modId().equals("auto_tool_switch")).findFirst().orElseThrow();
                    GuiBase screen = Registry.CONFIG_SCREEN.getConfigScreenFactoryFor(info).get();
                    GuiBase.openGui(screen);
                    if (!(screen.getParent() instanceof HubScreen root) || root.getParent() != freshParent[0])
                        throw new AssertionError("Direct MaLiLib module opening did not use this session's Overview");
                });
                context.waitFor(mc -> mc.gui.screen() instanceof GuiConfigsBase screen &&
                        screen.getModId().equals("auto_tool_switch"));
                context.getInput().pressKey(InputConstants.KEY_ESCAPE);
                context.waitForScreen(HubScreen.class);
                context.runOnClient(mc -> {
                    if (!(((HubScreen) mc.gui.screen()).getParent() instanceof TitleScreen))
                        throw new AssertionError("Feature Escape did not return to its external parent");
                });
                context.getInput().pressKey(InputConstants.KEY_ESCAPE);
                context.waitForScreen(TitleScreen.class);
            }

            if (FabricLoader.getInstance().isModLoaded("auto_tool_switch"))
                verifyRecoveryCommand(context, "/autotool gui");
            verifyRecoveryCommand(context, "/technicalconfig");
            org.slf4j.LoggerFactory.getLogger("technical-config-test").info(
                    "V+C hub, module navigation, combined hotkeys, edit persistence, legacy shortcut suppression, and command recovery passed.");
        } finally {
            context.runOnClient(mc -> {
                if (mc.gui.screen() instanceof HubScreen ||
                        (mc.gui.screen() instanceof GuiConfigsBase screen && isOurModule(screen.getModId())))
                    mc.gui.setScreen(new TitleScreen());
            });
            restoreConfigs(savedFiles);
        }
    }

    private static void verifyModuleNavigationAndHotkeys(ClientGameTestContext context, Screen originalTitle,
                                                         HubScreen firstRoot) {
        context.runOnClient(mc -> clickButton((GuiBase) mc.gui.screen(), "Tools"));
        waitForModScreen(context, "auto_tool_switch");
        context.runOnClient(mc -> {
            GuiConfigsBase tools = (GuiConfigsBase) mc.gui.screen();
            if (!(tools.getParent() instanceof HubScreen root) || root.getParent() != originalTitle)
                throw new AssertionError("Tools page parent is not the Overview root");
            if (findButtonY(tools, "General") != 50)
                throw new AssertionError("Module tabs should sit below the shared navigation row");
            editNumber(tools, "durabilityReserve");
        });
        context.waitTick();
        context.getInput().typeChars("17");
        context.runOnClient(mc -> {
            var wrapper = (TextFieldWrapper<?>) field(row((GuiConfigsBase) mc.gui.screen(), "durabilityReserve"), "textField");
            if (!wrapper.textField().getValueWrapper().equals("17"))
                throw new AssertionError("Numeric edit did not reach the setting widget: " + wrapper.textField().getValueWrapper());
            clickButton((GuiBase) mc.gui.screen(), "Audio");
        });
        waitForModScreen(context, "audio_utils");
        assertFileContains(configPath("auto-tool-switch.json"), "\"durabilityReserve\": 17",
                "Tool text edit was lost when navigating modules");

        context.runOnClient(mc -> clickButton((GuiBase) mc.gui.screen(), "Block Sounds"));
        context.runOnClient(mc -> {
            GuiConfigsBase audio = (GuiConfigsBase) mc.gui.screen();
            var config = audio.getConfigs().stream().map(GuiConfigsBase.ConfigOptionWrapper::getConfig)
                    .filter(option -> option.getName().equals("block_minecraft_dispenser")).findFirst().orElseThrow();
            if (!(config instanceof fi.dy.masa.malilib.config.options.ConfigInteger value))
                throw new AssertionError("Dispenser control is not a native MaLiLib integer slider");
            value.setIntegerValue(25);
            clickButton((GuiBase) audio, "Inventory");
        });
        waitForModScreen(context, "inventory_tools");
        assertFileContains(configPath("audio-utils.json"), "\"minecraft:dispenser\": 25",
                "Audio slider edit was lost when navigating modules");

        context.runOnClient(mc -> clickButton((GuiBase) mc.gui.screen(), "Audio"));
        waitForModScreen(context, "audio_utils");
        context.runOnClient(mc -> clickButton((GuiBase) mc.gui.screen(), "Inventory"));
        waitForModScreen(context, "inventory_tools");
        context.runOnClient(mc -> clickButton((GuiBase) mc.gui.screen(), "Tools"));
        waitForModScreen(context, "auto_tool_switch");
        context.runOnClient(mc -> {
            GuiConfigsBase leaf = (GuiConfigsBase) mc.gui.screen();
            if (!(leaf.getParent() instanceof HubScreen)) throw new AssertionError("Repeated navigation grew the parent tree");
            clickButton((GuiBase) leaf, "Overview");
        });
        context.waitForScreen(HubScreen.class);

        context.runOnClient(mc -> clickButton((GuiBase) mc.gui.screen(), "Hotkeys"));
        context.waitFor(mc -> mc.gui.screen() instanceof HubScreen hub && hub.section() == HubNavigation.Section.HOTKEYS);
        context.waitTicks(2);
        context.takeScreenshot("technical-config-hotkeys");
        context.runOnClient(mc -> {
            HubScreen hub = (HubScreen) mc.gui.screen();
            List<IConfigBase> options = hub.getConfigs().stream().map(GuiConfigsBase.ConfigOptionWrapper::getConfig).toList();
            long openCount = options.stream().filter(option -> option.getName().equals("openConfigGui")).count();
            if (openCount != 1) throw new AssertionError("Combined editor should contain only the hub open shortcut");
            if (options.stream().noneMatch(option -> option.getName().equals("sortNow")) ||
                    options.stream().noneMatch(option -> option.getName().equals("autoCombat")))
                throw new AssertionError("Combined editor is missing module hotkeys");
            var sortKey = options.stream().filter(option -> option.getName().equals("sortNow"))
                    .filter(IHotkey.class::isInstance).map(IHotkey.class::cast).findFirst().orElseThrow();
            sortKey.getKeybind().setValueFromString("F7");
            HubSettings.OPEN.getKeybind().setValueFromString("F8");
            clickButton((GuiBase) hub, "Overview");
        });
        context.waitForScreen(HubScreen.class);
        assertFileContains(configPath("inventory-tools.json"), "F7",
                "Combined feature hotkey was not flushed on navigation");
        assertFileContains(configPath("technical-config.json"), "F8",
                "Hub shortcut was not persisted on navigation");
        context.runOnClient(mc -> {
            TechnicalConfig.config = HubConfig.load();
            HubSettings.readHotkeys();
            if (!HubSettings.OPEN.getKeybind().getStringValue().contains("F8"))
                throw new AssertionError("Hub shortcut did not reload from its settings file");
        });
        context.takeScreenshot("technical-config-overview-after-navigation");

        // Escape from a leaf returns to Overview; a second Escape returns to the original parent.
        context.runOnClient(mc -> clickButton((GuiBase) mc.gui.screen(), "Tools"));
        waitForModScreen(context, "auto_tool_switch");
        context.getInput().pressKey(InputConstants.KEY_ESCAPE);
        context.waitForScreen(HubScreen.class);
        context.runOnClient(mc -> {
            if (((HubScreen) mc.gui.screen()).getParent() != originalTitle || mc.gui.screen() != firstRoot)
                throw new AssertionError("Leaf Escape returned to a stale or nested parent");
        });
        context.getInput().pressKey(InputConstants.KEY_ESCAPE);
        context.waitForScreen(TitleScreen.class);

        // A different outside screen starts a new session even if the previous root is still cached this tick.
        Screen[] freshParent = new Screen[1];
        context.runOnClient(mc -> {
            HubNavigation.registerRoot(firstRoot); // Simulate a cached root from a just-closed session.
            freshParent[0] = new TitleScreen();
            mc.gui.setScreen(freshParent[0]);
            HubNavigation.open();
        });
        context.waitForScreen(HubScreen.class);
        context.runOnClient(mc -> {
            HubScreen freshRoot = (HubScreen) mc.gui.screen();
            if (freshRoot == firstRoot || freshRoot.getParent() != freshParent[0])
                throw new AssertionError("A new outside session reused a stale root or parent");
        });
        context.runOnClient(mc -> clickButton((GuiBase) mc.gui.screen(), "Tools"));
        waitForModScreen(context, "auto_tool_switch");
        context.getInput().pressKey(InputConstants.KEY_ESCAPE);
        context.waitForScreen(HubScreen.class);
        context.getInput().pressKey(InputConstants.KEY_ESCAPE);
        context.waitFor(mc -> mc.gui.screen() == freshParent[0]);
    }

    private static void verifyMobCommandPrefill(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            world.getConnection().waitForChunksDownload();
            context.runOnClient(mc -> HubNavigation.open());
            context.waitForScreen(HubScreen.class);
            context.runOnClient(mc -> clickButton((GuiBase) mc.gui.screen(), "Mobs"));
            context.waitFor(mc -> mc.gui.screen() instanceof HubScreen hub && hub.section() == HubNavigation.Section.MOBS);
            context.waitTicks(2);
            context.takeScreenshot("technical-config-mobs");
            context.runOnClient(mc -> clickButton((GuiBase) mc.gui.screen(), "Prefill Feather Falling IV"));
            context.waitForScreen(ChatScreen.class);
            context.runOnClient(mc -> {
                String value = ((net.minecraft.client.gui.components.EditBox) field(mc.gui.screen(), "input")).getValue();
                if (!value.equals("/mobutils trade minecraft:feather_falling 4"))
                    throw new AssertionError("Mob action did not prefill the existing command: " + value);
            });
        }
    }

    private static void verifyActiveRootOpenFlush(ClientGameTestContext context) {
        context.runOnClient(mc -> clickButton((GuiBase) mc.gui.screen(), "Hotkeys"));
        context.waitTicks(4);
        context.runOnClient(mc -> {
            HubScreen hub = (HubScreen) mc.gui.screen();
            String original = HubSettings.OPEN.getKeybind().getStringValue();
            for (Object widget : (List<?>) field(row(hub, "openConfigGui"), "subWidgets")) {
                if (!widget.getClass().getSimpleName().equals("ConfigButtonKeybind")) continue;
                var button = (fi.dy.masa.malilib.gui.widgets.WidgetBase) widget;
                var event = new MouseButtonEvent(button.getX() + button.getWidth() / 2d,
                        button.getY() + button.getHeight() / 2d,
                        new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));
                hub.onMouseClicked(event, false);
                hub.onMouseReleased(event);
                hub.onKeyTyped(new net.minecraft.client.input.KeyEvent(InputConstants.KEY_F6, 0, 0, false));
                if (field(hub, "activeKeybindButton") == null
                        || !HubSettings.OPEN.getKeybind().getStringValue().equals("F6"))
                    throw new AssertionError("Fixture did not leave an edited key capture active");
                HubNavigation.open();
                if (mc.gui.screen() != hub || hub.section() != HubNavigation.Section.OVERVIEW)
                    throw new AssertionError("Shared open did not reuse the active root");
                assertFileContains(configPath("technical-config.json"), "F6",
                        "Shared open discarded the active root's unsaved key edit");
                if (field(hub, "activeKeybindButton") != null)
                    throw new AssertionError("Key capture survived a shared-root page change");
                HubSettings.OPEN.getKeybind().setValueFromString(original);
                HubSettings.saveAll();
                return;
            }
            throw new AssertionError("Hub open key capture widget was missing");
        });
    }

    private static void verifyRecoveryCommand(ClientGameTestContext context, String command) {
        try (var world = context.worldBuilder().create()) {
            world.getConnection().waitForChunksDownload();
            context.getInput().pressKey(options -> options.keyChat);
            context.waitForScreen(ChatScreen.class);
            context.runOnClient(mc -> ((net.minecraft.client.gui.components.EditBox) field(
                    mc.gui.screen(), "input")).setValue(command));
            context.getInput().pressKey(InputConstants.KEY_RETURN);
            context.waitForScreen(HubScreen.class);
        }
        context.getInput().pressKey(InputConstants.KEY_ESCAPE);
        context.waitFor(mc -> mc.gui.screen() == null || mc.gui.screen() instanceof TitleScreen);
    }

    private static void waitForModScreen(ClientGameTestContext context, String id) {
        context.waitFor(mc -> mc.gui.screen() instanceof GuiConfigsBase screen && screen.getModId().equals(id));
        // MaLiLib suppresses the opening character briefly and builds its option rows during this window.
        long opened = System.nanoTime();
        context.waitFor(mc -> System.nanoTime() - opened > 150_000_000L);
    }

    private static void editNumber(GuiConfigsBase screen, String name) {
        var wrapper = (TextFieldWrapper<?>) field(row(screen, name), "textField");
        wrapper.textField().setValueWrapper("");
        wrapper.setFocused(true);
    }

    private static void clickButton(GuiBase screen, String label) {
        for (Object candidate : buttons(screen)) {
            if (!label.equals(field(candidate, "displayString"))) continue;
            ButtonBase button = (ButtonBase) candidate;
            var event = new MouseButtonEvent(button.getX() + button.getWidth() / 2d,
                    button.getY() + button.getHeight() / 2d, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));
            screen.onMouseClicked(event, false);
            screen.onMouseReleased(event);
            return;
        }
        throw new AssertionError("No visible button labeled " + label + " on " + screen.getClass().getSimpleName());
    }

    private static int findButtonY(GuiBase screen, String label) {
        for (Object candidate : buttons(screen))
            if (label.equals(field(candidate, "displayString"))) return ((ButtonBase) candidate).getY();
        throw new AssertionError("Missing button " + label);
    }

    private static List<?> buttons(GuiBase screen) {
        return ((List<?>) field(screen, "widgets")).stream()
                .filter(ButtonBase.class::isInstance)
                .toList();
    }

    private static Object row(GuiConfigsBase screen, String name) {
        try {
            var getter = GuiListBase.class.getDeclaredMethod("getListWidget");
            getter.setAccessible(true);
            for (Object entry : (List<?>) field(getter.invoke(screen), "activeListWidgets")) {
                var wrapper = (GuiConfigsBase.ConfigOptionWrapper) ((WidgetListEntryBase<?>) entry).getEntry();
                if (wrapper.getConfig().getName().equals(name)) return entry;
            }
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
        throw new AssertionError("Missing visible setting " + name);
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
        throw new AssertionError("Missing field " + name + " on " + owner.getClass().getName());
    }

    private static void chord(ClientGameTestContext context, int first, int second) {
        if (second < 0) { key(context, first); return; }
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
        fi.dy.masa.malilib.hotkeys.KeybindMulti.onKeyInputPre(
                new net.minecraft.client.input.KeyEvent(key, 0, 0, false), action);
    }

    private static Path configPath(String name) {
        return FabricLoader.getInstance().getConfigDir().resolve(name);
    }

    private static Map<Path, byte[]> backupConfigs() {
        var result = new LinkedHashMap<Path, byte[]>();
        for (String file : List.of("technical-config.json", "auto-tool-switch.json", "inventory-tools.json", "audio-utils.json")) {
            Path path = configPath(file);
            try { result.put(path, Files.exists(path) ? Files.readAllBytes(path) : null); }
            catch (java.io.IOException e) { throw new AssertionError(e); }
        }
        return result;
    }

    private static void restoreConfigs(Map<Path, byte[]> files) {
        for (var entry : files.entrySet()) {
            try {
                if (entry.getValue() == null) Files.deleteIfExists(entry.getKey());
                else Files.write(entry.getKey(), entry.getValue());
            } catch (java.io.IOException e) { throw new AssertionError(e); }
        }
    }

    private static void assertFileContains(Path path, String text, String error) {
        try {
            if (!Files.exists(path) || !Files.readString(path).contains(text)) throw new AssertionError(error);
        } catch (java.io.IOException e) { throw new AssertionError(e); }
    }

    private static boolean isOurModule(String id) {
        return List.of("technical_config", "auto_tool_switch", "inventory_tools", "audio_utils").contains(id);
    }
}
