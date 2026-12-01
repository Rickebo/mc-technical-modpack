package dev.rickebo.technicalconfig;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;

public final class TechnicalConfig implements ClientModInitializer {
    public static HubConfig config;

    @Override public void onInitializeClient() {
        config = HubConfig.load();
        HubSettings.initialize();
        HubNavigation.registerLifecycle();
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registry) -> dispatcher.register(
                literal("technicalconfig").executes(context -> {
                    net.minecraft.client.Minecraft.getInstance().schedule(HubNavigation::open);
                    return 1;
                })));
        ClientTickEvents.END_CLIENT_TICK.register(HubNavigation::tick);
    }
}
