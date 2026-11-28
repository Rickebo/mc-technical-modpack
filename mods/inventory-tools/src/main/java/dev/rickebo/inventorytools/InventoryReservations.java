package dev.rickebo.inventorytools;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.item.ItemStack;
import org.slf4j.LoggerFactory;

/** Per-player, per-world remembered item types for reserved main-storage slots. */
final class InventoryReservations {
    private final Map<Integer, ItemStack> entries = new TreeMap<>();
    private String context;

    void refreshContext(Minecraft mc) {
        String next = contextKey(mc);
        if (next == null || next.equals(context)) return;
        context = next;
        entries.clear();
        load(mc);
    }

    ItemStack get(int slot, Minecraft mc) {
        refreshContext(mc);
        ItemStack stack = entries.get(slot);
        return stack == null ? ItemStack.EMPTY : stack.copy();
    }

    Map<Integer, InventoryPlanner.Stack> plannerSnapshot(Minecraft mc) {
        refreshContext(mc);
        var result = new TreeMap<Integer, InventoryPlanner.Stack>();
        entries.forEach((slot, stack) -> result.put(slot, toPlanStack(stack)));
        return Map.copyOf(result);
    }

    ToggleResult toggle(int slot, ItemStack current, Minecraft mc) {
        refreshContext(mc);
        if (context == null) return ToggleResult.NO_WORLD;
        if (entries.remove(slot) != null) {
            save(mc);
            return ToggleResult.REMOVED;
        }
        if (current == null || current.isEmpty()) return ToggleResult.EMPTY_SLOT;
        entries.put(slot, current.copyWithCount(1));
        save(mc);
        return ToggleResult.ADDED;
    }

    boolean isReserved(int slot, Minecraft mc) {
        refreshContext(mc);
        return entries.containsKey(slot);
    }

    boolean hasReservations(Minecraft mc) {
        refreshContext(mc);
        return !entries.isEmpty();
    }

    private void load(Minecraft mc) {
        if (context == null) return;
        Path path = path(context);
        if (!Files.exists(path)) return;
        try {
            JsonObject root = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
            var ops = RegistryOps.create(JsonOps.INSTANCE, mc.level.registryAccess());
            for (var entry : root.entrySet()) {
                int slot;
                try { slot = Integer.parseInt(entry.getKey()); }
                catch (NumberFormatException ignored) { continue; }
                if (slot < InventoryPlanner.FIRST_SLOT || slot > InventoryPlanner.LAST_SLOT) continue;
                ItemStack stack = ItemStack.CODEC.parse(ops, entry.getValue())
                        .resultOrPartial(error -> LoggerFactory.getLogger("inventory-tools")
                                .warn("Cannot load remembered reservation for slot {}: {}", slot, error))
                        .orElse(ItemStack.EMPTY);
                if (!stack.isEmpty()) entries.put(slot, stack.copyWithCount(1));
            }
        } catch (Exception e) {
            LoggerFactory.getLogger("inventory-tools").warn("Cannot load reserved inventory slots", e);
        }
    }

    private void save(Minecraft mc) {
        if (context == null || mc.level == null) return;
        try {
            var ops = RegistryOps.create(JsonOps.INSTANCE, mc.level.registryAccess());
            JsonObject root = new JsonObject();
            for (var entry : entries.entrySet()) {
                ItemStack one = entry.getValue().copyWithCount(1);
                ItemStack.CODEC.encodeStart(ops, one)
                        .resultOrPartial(error -> LoggerFactory.getLogger("inventory-tools")
                                .warn("Cannot save remembered reservation for slot {}: {}", entry.getKey(), error))
                        .ifPresent(json -> root.add(Integer.toString(entry.getKey()), json));
            }
            Path target = path(context);
            Files.createDirectories(target.getParent());
            Path temporary = target.resolveSibling(target.getFileName() + ".tmp");
            Files.writeString(temporary, root.toString() + "\n");
            try { Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
            catch (IOException unsupportedAtomicMove) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            LoggerFactory.getLogger("inventory-tools").warn("Cannot save reserved inventory slots", e);
        }
    }

    private static Path path(String context) {
        return FabricLoader.getInstance().getConfigDir().resolve("inventory-tools/reservations")
                .resolve(sha256(context) + ".json");
    }

    private static String contextKey(Minecraft mc) {
        if (mc.player == null || mc.level == null) return null;
        String world;
        if (mc.getSingleplayerServer() != null) {
            world = "singleplayer:" + mc.getSingleplayerServer()
                    .getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).toAbsolutePath().normalize();
        } else if (mc.getCurrentServer() != null) {
            world = "server:" + mc.getCurrentServer().ip.trim().toLowerCase(java.util.Locale.ROOT);
        } else {
            return null;
        }
        return world + "|player:" + mc.player.getUUID();
    }

    private static String sha256(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException("SHA-256 unavailable", e); }
    }

    private static InventoryPlanner.Stack toPlanStack(ItemStack stack) {
        String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        DataComponentMap components = DataComponentMap.builder().addAll(stack.getComponents()).build();
        return new InventoryPlanner.Stack(stack.getItem(), components, id, 1, stack.getMaxStackSize());
    }

    enum ToggleResult { ADDED, REMOVED, EMPTY_SLOT, NO_WORLD }
}
