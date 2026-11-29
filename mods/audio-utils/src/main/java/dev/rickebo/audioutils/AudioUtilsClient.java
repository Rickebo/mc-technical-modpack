package dev.rickebo.audioutils;

import fi.dy.masa.malilib.config.ConfigManager;
import fi.dy.masa.malilib.gui.GuiBase;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;

public final class AudioUtilsClient implements ClientModInitializer {
    public static AudioConfig config = new AudioConfig();

    @Override public void onInitializeClient() {
        config = AudioConfig.load();
        GuiSettings.initialize();
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registry) -> dispatcher.register(
                literal("audio").then(literal("gui").executes(context -> {
                    Minecraft.getInstance().schedule(GuiSettings::open);
                    return 1;
                })).then(literal("status").executes(context -> {
                    context.getSource().sendFeedback(Component.literal(
                            "Audio Utils: " + (config.enabled ? "enabled" : "disabled")
                                    + "; muted entity types=" + config.mutedEntityTypes.size()));
                    return 1;
                }))));
    }
}
