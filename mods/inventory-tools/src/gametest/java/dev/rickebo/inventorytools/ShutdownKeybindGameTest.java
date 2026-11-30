package dev.rickebo.inventorytools;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

/** Prove an unsaved runtime edit is flushed by the real client shutdown event. */
public final class ShutdownKeybindGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        context.runOnClient(mc -> {
            GuiSettings.SORT.getKeybind().setValueFromString("F8");
            ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
                var stored = InventoryConfig.load().hotkeys.getAsJsonObject("Bindings");
                if (stored == null || !stored.getAsJsonObject("sortNow").get("keys").getAsString().equals("F8"))
                    throw new AssertionError("Real client exit did not save the changed sort key");
            });
        });
    }
}
