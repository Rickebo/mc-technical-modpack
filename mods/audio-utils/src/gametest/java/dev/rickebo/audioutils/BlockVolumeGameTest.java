package dev.rickebo.audioutils;

import java.util.concurrent.atomic.AtomicReference;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DispenserBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;
import org.slf4j.LoggerFactory;

/** Exercises actual server block sound effects through SoundEngine with silent OpenAL. */
public final class BlockVolumeGameTest implements FabricClientGameTest {
    private static final BlockPos DISPENSER = new BlockPos(2, 80, 2);
    private static final BlockPos DROPPER = new BlockPos(2, 80, 3);
    private static final BlockPos DISPENSER_LAUNCH_SOUND = DISPENSER.relative(Direction.EAST);

    @Override public void runTest(ClientGameTestContext context) {
        AudioConfig oldConfig = AudioUtilsClient.config;
        try (var server = context.worldBuilder().createServer(); var connection = server.connect()) {
            connection.waitForChunksDownload();
            server.runCommand("gamemode survival @a");
            server.runCommand("fill -8 79 -8 16 79 8 minecraft:stone");
            server.runCommand("tp @a 0.5 80 0.5");
            server.runOnServer(s -> {
                var level = connection.getServerLevel();
                // Face the output into air: launch audio is positioned just outside the
                // dispenser, not at the source block's center.
                level.setBlockAndUpdate(DISPENSER, Blocks.DISPENSER.defaultBlockState()
                        .setValue(DispenserBlock.FACING, Direction.EAST));
                level.setBlockAndUpdate(DROPPER, Blocks.DROPPER.defaultBlockState());
            });
            connection.waitForClientboundPackets();
            context.waitTicks(2);

            context.runOnClient(mc -> {
                AudioUtilsClient.config = new AudioConfig();
                AudioVolumeProbe.clear();
            });

            float normal = playFailedDispenser(context, () -> {
                server.runOnServer(s -> triggerDispense(connection.getServerLevel(), Blocks.DISPENSER, DISPENSER));
                connection.waitForClientboundPackets();
            }, DISPENSER,
                    "minecraft:dispenser", 100);
            float quarter = playFailedDispenser(context, () -> {
                server.runOnServer(s -> triggerDispense(connection.getServerLevel(), Blocks.DISPENSER, DISPENSER));
                connection.waitForClientboundPackets();
            }, DISPENSER,
                    "minecraft:dispenser", 25);
            if (normal <= 0.0F || Math.abs(quarter / normal - 0.25F) > 0.015F)
                throw new AssertionError("SoundEngine initial volume was not scaled to 25%: normal="
                        + normal + ", quarter=" + quarter);

            float dispenseNormal = playNativeSound(context, () -> {
                server.runOnServer(s -> connection.getServerLevel().levelEvent(null, 1000, DISPENSER, 0));
                connection.waitForClientboundPackets();
            }, DISPENSER, SoundEvents.DISPENSER_DISPENSE, "minecraft:dispenser", 100);
            float dispenseQuarter = playNativeSound(context, () -> {
                server.runOnServer(s -> connection.getServerLevel().levelEvent(null, 1000, DISPENSER, 0));
                connection.waitForClientboundPackets();
            }, DISPENSER, SoundEvents.DISPENSER_DISPENSE, "minecraft:dispenser", 25);
            if (dispenseNormal <= 0.0F || Math.abs(dispenseQuarter / dispenseNormal - 0.25F) > 0.015F)
                throw new AssertionError("Successful dispenser dispense event did not use 25% volume: normal="
                        + dispenseNormal + ", quarter=" + dispenseQuarter);

            context.runOnClient(mc -> AudioUtilsClient.config.setBlockVolume("minecraft:dispenser", 0));
            float muted = playFailedDispenser(context, () -> {
                server.runOnServer(s -> triggerDispense(connection.getServerLevel(), Blocks.DISPENSER, DISPENSER));
                connection.waitForClientboundPackets();
            }, DISPENSER,
                    "minecraft:dispenser", 0);
            if (muted != 0.0F) throw new AssertionError("0% dispenser volume reached SoundEngine at " + muted);

            // 26.4.1 emits projectile launch audio through ShootProjectileDispenseBehavior,
            // whose sound uses ServerLevel.playSound rather than legacy level event 1002.
            float launchMuted = playNativeSound(context, () -> {
                server.runOnServer(s -> triggerProjectileDispense(connection.getServerLevel(), DISPENSER));
                connection.waitForClientboundPackets();
            }, DISPENSER_LAUNCH_SOUND, SoundEvents.DISPENSER_LAUNCH.value(), "minecraft:dispenser", 0);
            if (launchMuted != 0.0F)
                throw new AssertionError("0% dispenser volume did not suppress projectile-launch sound: " + launchMuted);

            // Same native level event and sound ID, but the position belongs to a dropper.
            float adjacentDropper = playFailedDispenser(context, () -> {
                server.runOnServer(s -> triggerDispense(connection.getServerLevel(), Blocks.DROPPER, DROPPER));
                connection.waitForClientboundPackets();
            }, DROPPER,
                    "minecraft:dropper", 100);
            if (Math.abs(adjacentDropper / normal - 1.0F) > 0.015F)
                throw new AssertionError("Muting dispenser also changed adjacent dropper sound: " + adjacentDropper
                        + " vs " + normal);

            // A block sound ID emitted in another category must keep native volume.
            float playerEvent = playLocal(context, DISPENSER, SoundEvents.DISPENSER_FAIL, SoundSource.PLAYERS);
            if (playerEvent <= 0.0F || Math.abs(playerEvent / normal - 1.0F) > 0.015F)
                throw new AssertionError("Player-category sound was affected by a block override: " + playerEvent);

            // Keep the native sound active while changing its setting; the category refresh path must
            // recalculate from the original sound volume rather than compounding prior multipliers.
            AtomicReference<Float> initial = new AtomicReference<>();
            AtomicReference<Float> refreshed = new AtomicReference<>();
            context.runOnClient(mc -> {
                AudioUtilsClient.config.setBlockVolume("minecraft:dispenser", 25);
                AudioVolumeProbe.watchAt(SoundEvents.DISPENSER_FAIL.location(), DISPENSER);
                mc.level.playLocalSound(DISPENSER, SoundEvents.DISPENSER_FAIL, SoundSource.BLOCKS,
                        1.0F, 1.0F, false);
                initial.set(AudioVolumeProbe.initialVolume());
                AudioUtilsClient.config.setBlockVolume("minecraft:dispenser", 50);
                mc.getSoundManager().refreshCategoryVolume(SoundSource.BLOCKS);
            });
            context.waitTicks(2);
            context.runOnClient(mc -> refreshed.set(AudioVolumeProbe.refreshedVolume()));
            if (initial.get() == null || refreshed.get() == null
                    || Math.abs(refreshed.get() / initial.get() - 2.0F) > 0.03F)
                throw new AssertionError("Category refresh did not recompute the block multiplier once: initial="
                        + initial.get() + ", refreshed=" + refreshed.get());

            context.runOnClient(mc -> GuiSettings.ENABLED.setBooleanValue(false));
            context.waitTicks(2);
            AtomicReference<Float> masterDisabled = new AtomicReference<>();
            context.runOnClient(mc -> masterDisabled.set(AudioVolumeProbe.refreshedVolume()));
            if (masterDisabled.get() == null || Math.abs(masterDisabled.get() / initial.get() - 4.0F) > 0.03F)
                throw new AssertionError("Master disable did not restore native block volume: " + masterDisabled.get());
            context.runOnClient(mc -> GuiSettings.ENABLED.setBooleanValue(true));
            context.waitTicks(2);
            AtomicReference<Float> masterEnabled = new AtomicReference<>();
            context.runOnClient(mc -> masterEnabled.set(AudioVolumeProbe.refreshedVolume()));
            if (masterEnabled.get() == null || Math.abs(masterEnabled.get() / initial.get() - 2.0F) > 0.03F)
                throw new AssertionError("Master re-enable did not reapply the block volume: " + masterEnabled.get());

            LoggerFactory.getLogger("audio-utils-test").info(
                    "Block volume native tests passed: dispenser fail/dispense/launch sounds, 100/25/0, dropper and player isolation, and category/master volume refresh.");
        } catch (Exception error) {
            throw new AssertionError("Audio Utils block volume game test failed", error);
        } finally {
            context.runOnClient(mc -> {
                AudioVolumeProbe.clear();
                AudioUtilsClient.config = oldConfig;
                if (oldConfig != null) GuiSettings.refresh();
            });
        }
    }

    private static float playFailedDispenser(ClientGameTestContext context, Runnable emit,
            BlockPos pos, String id, int volume) {
        context.runOnClient(mc -> {
            AudioUtilsClient.config.setBlockVolume(id, volume);
            AudioVolumeProbe.watchAt(SoundEvents.DISPENSER_FAIL.location(), pos);
        });
        emit.run();
        context.waitTicks(1);
        AtomicReference<Float> result = new AtomicReference<>();
        context.runOnClient(mc -> result.set(AudioVolumeProbe.initialVolume()));
        if (result.get() == null) throw new AssertionError("Native dispenser/dropper fail sound was not observed at " + pos);
        return result.get();
    }

    private static void triggerDispense(ServerLevel level, Block block, BlockPos pos) {
        try {
            java.lang.reflect.Method method = null;
            for (Class<?> type = block.getClass(); type != null && method == null; type = type.getSuperclass()) {
                try { method = type.getDeclaredMethod("dispenseFrom", ServerLevel.class, BlockState.class, BlockPos.class); }
                catch (NoSuchMethodException ignored) { }
            }
            if (method == null) throw new NoSuchMethodException("dispenseFrom");
            method.setAccessible(true);
            method.invoke(block, level, level.getBlockState(pos), pos);
        } catch (ReflectiveOperationException error) { throw new AssertionError("Cannot invoke vanilla dispenser behavior", error); }
    }

    private static void triggerProjectileDispense(ServerLevel level, BlockPos pos) {
        if (!(level.getBlockEntity(pos) instanceof DispenserBlockEntity dispenser))
            throw new AssertionError("No dispenser block entity at " + pos);
        dispenser.setItem(0, new ItemStack(Items.ARROW));
        triggerDispense(level, Blocks.DISPENSER, pos);
    }

    private static float playLocal(ClientGameTestContext context, BlockPos pos,
            net.minecraft.sounds.SoundEvent event, SoundSource source) {
        context.runOnClient(mc -> {
            AudioVolumeProbe.watchAt(event.location(), pos);
            mc.level.playLocalSound(pos, event, source, 1.0F, 1.0F, false);
        });
        AtomicReference<Float> result = new AtomicReference<>();
        context.runOnClient(mc -> result.set(AudioVolumeProbe.initialVolume()));
        if (result.get() == null) throw new AssertionError("Expected native sound engine dispatch " + event);
        return result.get();
    }

    private static float playNativeSound(ClientGameTestContext context, Runnable emit, BlockPos pos,
            net.minecraft.sounds.SoundEvent sound, String id, int volume) {
        context.runOnClient(mc -> {
            AudioUtilsClient.config.setBlockVolume(id, volume);
            AudioVolumeProbe.watchAt(sound.location(), pos);
        });
        emit.run();
        context.waitTicks(1);
        AtomicReference<Float> result = new AtomicReference<>();
        context.runOnClient(mc -> result.set(AudioVolumeProbe.initialVolume()));
        if (result.get() == null) throw new AssertionError("Native server sound was not observed: " + sound);
        return result.get();
    }
}
