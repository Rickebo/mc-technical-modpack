package dev.rickebo.mobutils;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;

/** Actual vanilla creeper detonations, with block and player damage checked independently. */
public final class CreeperProtectionGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestDedicatedServerContext server = context.worldBuilder().createServer();
             TestDedicatedServerConnection connection = server.connect()) {
            connection.waitForChunksDownload();
            server.waitFor(game -> connection.getServerPlayer().connection.hasClientLoaded(), 300);
            server.runCommand("gamemode survival @a");
            server.runCommand("difficulty normal");
            server.runOnServer(game -> {
                ServerPlayer player = connection.getServerPlayer();
                var level = player.level();
                if (!level.getGameRules().get(MobUtils.CREEPER_BLOCK_DAMAGE))
                    throw new AssertionError("New worlds must retain vanilla creeper block damage by default");
                game.getCommands().performPrefixedCommand(game.createCommandSourceStack(),
                        "gamerule mobutils:creeper_block_damage false");
                if (level.getGameRules().get(MobUtils.CREEPER_BLOCK_DAMAGE))
                    throw new AssertionError("The operator gamerule command did not configure creeper protection");
                level.getGameRules().set(MobUtils.CREEPER_BLOCK_DAMAGE, true, game);
                level.getGameRules().set(GameRules.MOB_GRIEFING, true, game);
                player.getAttribute(Attributes.MAX_HEALTH).setBaseValue(200);
                player.setNoGravity(true);
                prepare(player);
                detonate(player, false);
                assertPlayerHurt(player);
                if (remainingFloor(player) == 81)
                    throw new AssertionError("Vanilla control did not destroy blocks");
                for (boolean powered : new boolean[] {false, true}) {
                    prepare(player);
                    level.getGameRules().set(MobUtils.CREEPER_BLOCK_DAMAGE, false, game);
                    detonate(player, powered);
                    assertPlayerHurt(player);
                    if (remainingFloor(player) != 81)
                        throw new AssertionError("Protected " + (powered ? "charged" : "normal") + " creeper destroyed blocks");
                }
                prepare(player);
                level.getGameRules().set(MobUtils.CREEPER_BLOCK_DAMAGE, true, game);
                detonate(player, false);
                assertPlayerHurt(player);
                if (remainingFloor(player) == 81)
                    throw new AssertionError("Re-enabling creeper damage did not restore vanilla block destruction");

                prepare(player);
                level.getGameRules().set(MobUtils.CREEPER_BLOCK_DAMAGE, false, game);
                var tnt = create("tnt", player);
                level.explode(tnt, 0.5, 120, 0.5, 4, Level.ExplosionInteraction.TNT);
                assertPlayerHurt(player);
                if (remainingFloor(player) == 81)
                    throw new AssertionError("Creeper protection unexpectedly protected blocks from TNT");
            });
        }
    }

    private static Entity create(String name, ServerPlayer player) {
        Entity entity = BuiltInRegistries.ENTITY_TYPE.get(Identifier.fromNamespaceAndPath("minecraft", name))
                .orElseThrow().value().create(player.level(), EntitySpawnReason.COMMAND);
        if (entity == null) throw new AssertionError("Could not create " + name);
        return entity;
    }

    private static void prepare(ServerPlayer player) {
        player.setPos(3.5, 120, 0.5);
        player.setDeltaMovement(0, 0, 0);
        player.setHealth(200);
        player.setInvulnerableTime(0);
        player.damageCooldownTime = 0;
        player.fallDistance = 0;

        for (int x = -4; x <= 4; x++) {
            for (int z = -4; z <= 4; z++) {
                player.level().setBlockAndUpdate(new BlockPos(x, 119, z), Blocks.DIRT.defaultBlockState());
            }
        }
    }

    private static void detonate(ServerPlayer player, boolean powered) {
        var level = player.level();
        Creeper creeper = (Creeper) create("creeper", player);
        if (creeper == null) throw new AssertionError("Could not create creeper");
        creeper.setNoAi(true);
        creeper.setNoGravity(true);
        creeper.setPos(0.5, 120, 0.5);
        if (powered) {
            var lightning = (LightningBolt) create("lightning_bolt", player);
            creeper.thunderHit(level, lightning);
            if (!creeper.isPowered()) throw new AssertionError("Lightning did not charge the test creeper");
        }
        level.addFreshEntity(creeper);
        creeper.ignite();
        for (int tick = 0; tick < 40 && !creeper.isRemoved(); tick++) creeper.tick();
        if (!creeper.isRemoved()) throw new AssertionError("Creeper did not detonate");
    }

    private static void assertPlayerHurt(ServerPlayer player) {
        if (!(player.getHealth() > 0 && player.getHealth() < 200))
            throw new AssertionError("Explosion must still hurt the survival player: " + player.getHealth());
    }

    private static int remainingFloor(ServerPlayer player) {
        int count = 0;
        for (int x = -4; x <= 4; x++) {
            for (int z = -4; z <= 4; z++) {
                if (player.level().getBlockState(new BlockPos(x, 119, z)).is(Blocks.DIRT)) count++;
            }
        }
        return count;
    }
}
