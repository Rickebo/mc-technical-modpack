package dev.rickebo.autotool;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerConnection;
import net.minecraft.core.registries.Registries;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;

/** Exercises sword choice at the native multiplayer attack entrypoint and verifies the packet reaches the server in order. */
public final class CombatGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        try (var server = context.worldBuilder().createServer(); var connection = server.connect()) {
            connection.waitForChunksDownload();
            server.runCommand("gamemode survival @a");
            server.runCommand("fill -4 80 -4 4 80 4 minecraft:bedrock");
            server.runCommand("tp @a 0.5 81 0.5");
            context.waitTicks(10);

            int[] zombieId = {-1};
            int[] sheepId = {-1};
            server.runOnServer(s -> {
                var level = connection.getServerLevel();
                var zombie = (Mob) BuiltInRegistries.ENTITY_TYPE.get(Identifier.withDefaultNamespace("zombie"))
                        .orElseThrow().value().create(level, EntitySpawnReason.COMMAND);
                zombie.setNoAi(true);
                zombie.setPos(0.5, 81, 2.2);
                level.addFreshEntity(zombie);
                zombieId[0] = zombie.getId();

                var sheep = (Mob) BuiltInRegistries.ENTITY_TYPE.get(Identifier.withDefaultNamespace("sheep"))
                        .orElseThrow().value().create(level, EntitySpawnReason.COMMAND);
                sheep.setNoAi(true);
                sheep.setPos(2.5, 81, 0.5);
                level.addFreshEntity(sheep);
                sheepId[0] = sheep.getId();

                var inventory = connection.getServerPlayer().getInventory();
                inventory.setItem(0, new ItemStack(Items.NETHERITE_SWORD));
                var smiteSword = new ItemStack(Items.IRON_SWORD);
                smiteSword.enchant(s.registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
                        .getOrThrow(Enchantments.SMITE), 2);
                inventory.setItem(1, smiteSword);
                connection.getServerPlayer().inventoryMenu.broadcastChanges();
            });
            connection.waitForClientboundPackets();
            context.waitTicks(5);

            context.runOnClient(mc -> {
                AutoToolSwitch.INSTANCE.config = new ToolConfig();
                AutoToolSwitch.INSTANCE.config.enabled = true;
                AutoToolSwitch.INSTANCE.config.autoCombat = true;
                AutoToolSwitch.INSTANCE.config.restoreOnRelease = true;
                GuiSettings.refresh();
                mc.player.getInventory().setSelectedSlot(0);
                mc.options.keyAttack.setDown(true);
                var zombie = mc.level.getEntity(zombieId[0]);
                if (!(zombie instanceof LivingEntity) || !AutoToolSwitch.isHostileTarget(zombie))
                    throw new AssertionError("Expected tracked zombie to be a hostile target");
                mc.gameMode.attack(mc.player, zombie);
                if (mc.player.getInventory().getSelectedSlot() != 1)
                    throw new AssertionError("Pre-attack hook did not select the target-effective Smite sword");
            });
            context.waitTicks(8);
            server.runOnServer(s -> {
                var attacker = connection.getServerPlayer();
                var zombie = (LivingEntity) connection.getServerLevel().getEntity(zombieId[0]);
                if (attacker.getInventory().getSelectedSlot() != 1)
                    throw new AssertionError("Attack packet reached server before selected-slot sync");
                if (zombie == null || zombie.getHealth() >= zombie.getMaxHealth())
                    throw new AssertionError("Native attack packet did not damage the hostile target");
            });

            context.runOnClient(mc -> mc.options.keyAttack.setDown(false));
            context.waitTicks(3);
            context.runOnClient(mc -> {
                if (mc.player.getInventory().getSelectedSlot() != 0)
                    throw new AssertionError("Combat selection was not restored after release");
                var sheep = mc.level.getEntity(sheepId[0]);
                if (sheep == null) throw new AssertionError("Passive target was not tracked");
                mc.gameMode.attack(mc.player, sheep);
                if (mc.player.getInventory().getSelectedSlot() != 0)
                    throw new AssertionError("Passive attack changed the selected sword");
                mc.gameMode.attack(mc.player, mc.player);
                if (mc.player.getInventory().getSelectedSlot() != 0)
                    throw new AssertionError("Player attack changed the selected sword");
                if (AutoToolSwitch.isHostileTarget(sheep) || AutoToolSwitch.isHostileTarget(mc.player))
                    throw new AssertionError("Passive/player target passed hostile predicate");
            });
            org.slf4j.LoggerFactory.getLogger("auto-tool-switch-test").info(
                    "Hostile sword selection preceded the real attack packet; passive/player attacks were unchanged and release restored the anchor.");
        }
    }
}
