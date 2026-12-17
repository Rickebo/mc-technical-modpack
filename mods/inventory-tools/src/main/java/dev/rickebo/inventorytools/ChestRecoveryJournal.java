package dev.rickebo.inventorytools;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.world.item.ItemStack;
import org.slf4j.LoggerFactory;

/** Explicitly invoked, world-scoped journal for a cargo vacancy or borrowed player stack. */
final class ChestRecoveryJournal {
    private static final String MULTIPLAYER_FINGERPRINT_NAMESPACE = "inventory-tools:chest-recovery:multiplayer:v2";

    private ChestRecoveryJournal() { }

    record Entry(String fingerprint, String dimension, int scratchSlot, BlockPos anchor, int anchorSlot,
                 BlockPos loanChest, int loanSlot, int loanPlayerSlot, int loanCount,
                 ItemStack loanOriginal, ItemStack loanBase, String intentKind, BlockPos intentChest,
                 int intentSlot, int intentSourceSlot, ItemStack intentSlotBefore, ItemStack intentSlotAfter,
                 ItemStack intentCargoBefore, ItemStack intentCargoAfter, ItemStack expectedCargo,
                 boolean expectedCargoKnown) {
        Entry {
            anchor = anchor == null ? null : anchor.immutable();
            loanChest = loanChest == null ? null : loanChest.immutable();
            intentChest = intentChest == null ? null : intentChest.immutable();
            loanOriginal = loanOriginal == null ? ItemStack.EMPTY : loanOriginal.copy();
            loanBase = loanBase == null ? ItemStack.EMPTY : loanBase.copy();
            intentSlotBefore = intentSlotBefore == null ? ItemStack.EMPTY : intentSlotBefore.copy();
            intentSlotAfter = intentSlotAfter == null ? ItemStack.EMPTY : intentSlotAfter.copy();
            intentCargoBefore = intentCargoBefore == null ? ItemStack.EMPTY : intentCargoBefore.copy();
            intentCargoAfter = intentCargoAfter == null ? ItemStack.EMPTY : intentCargoAfter.copy();
            expectedCargo = expectedCargo == null ? ItemStack.EMPTY : expectedCargo.copy();
        }
    }

    static String fingerprint(Minecraft mc) {
        if (mc.player == null || mc.level == null) return null;
        try {
            UUID playerId = mc.player.getUUID();
            if (mc.hasSingleplayerServer()) {
                var server = mc.getSingleplayerServer();
                if (server == null) return null;
                var serverLevel = server.getLevel(mc.level.dimension());
                if (serverLevel == null) return null;
                Path worldPath = server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
                        .toAbsolutePath().normalize();
                long biomeZoomSeed = net.minecraft.world.level.biome.BiomeManager.obfuscateSeed(serverLevel.getSeed());
                return singleplayerFingerprint(worldPath, playerId, biomeZoomSeed);
            }

            var server = mc.getCurrentServer();
            if (server == null || server.ip == null || server.ip.isBlank()) return null;
            return multiplayerFingerprint(server.ip, playerId);
        } catch (Exception e) {
            LoggerFactory.getLogger("inventory-tools").warn("Could not identify the current recovery world", e);
            return null;
        }
    }

    static String singleplayerFingerprint(Path worldPath, UUID playerId, long biomeZoomSeed) throws Exception {
        String origin = "singleplayer:" + worldPath.toAbsolutePath().normalize();
        String identity = origin + "|" + playerId + "|" + Long.toUnsignedString(biomeZoomSeed);
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(identity.getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(hash);
    }

    static String multiplayerFingerprint(String serverAddress, UUID playerId) throws Exception {
        if (serverAddress == null || serverAddress.isBlank() || playerId == null) return null;

        String normalizedAddress = serverAddress.trim().toLowerCase(java.util.Locale.ROOT);
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        updateLengthPrefixed(digest, MULTIPLAYER_FINGERPRINT_NAMESPACE);
        updateLengthPrefixed(digest, normalizedAddress);
        updateLengthPrefixed(digest, playerId.toString());
        return HexFormat.of().formatHex(digest.digest());
    }

    private static void updateLengthPrefixed(MessageDigest digest, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
        digest.update(bytes);
    }

    static Entry load(Minecraft mc) {
        String fingerprint = fingerprint(mc);
        if (fingerprint == null) return null;
        Path path = path(fingerprint);
        if (!Files.isRegularFile(path)) return null;
        try {
            JsonObject json = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
            if (!fingerprint.equals(json.get("fingerprint").getAsString())) return null;
            BlockPos anchor = readPos(json, "anchor");
            BlockPos loanChest = readPos(json, "loanChest");
            var original = readStack(mc.level.registryAccess(), json.getAsJsonObject("loanOriginal"));
            var base = readStack(mc.level.registryAccess(), json.getAsJsonObject("loanBase"));
            BlockPos intentChest = readPos(json, "intentChest");
            boolean expectedKnown = json.has("expectedCargoKnown")
                    ? json.get("expectedCargoKnown").getAsBoolean() : json.has("expectedCargo");
            return new Entry(fingerprint, json.get("dimension").getAsString(), json.get("scratchSlot").getAsInt(),
                    anchor, json.get("anchorSlot").getAsInt(), loanChest, json.get("loanSlot").getAsInt(),
                    json.get("loanPlayerSlot").getAsInt(), json.get("loanCount").getAsInt(), original, base,
                    json.has("intentKind") && !json.get("intentKind").isJsonNull() ? json.get("intentKind").getAsString() : null,
                    intentChest, json.has("intentSlot") ? json.get("intentSlot").getAsInt() : -1,
                    json.has("intentSourceSlot") ? json.get("intentSourceSlot").getAsInt() : -1,
                    readStack(mc.level.registryAccess(), json.has("intentSlotBefore") ? json.getAsJsonObject("intentSlotBefore") : null),
                    readStack(mc.level.registryAccess(), json.has("intentSlotAfter") ? json.getAsJsonObject("intentSlotAfter") : null),
                    readStack(mc.level.registryAccess(), json.has("intentCargoBefore") ? json.getAsJsonObject("intentCargoBefore") : null),
                    readStack(mc.level.registryAccess(), json.has("intentCargoAfter") ? json.getAsJsonObject("intentCargoAfter") : null),
                    readStack(mc.level.registryAccess(), json.has("expectedCargo") ? json.getAsJsonObject("expectedCargo") : null),
                    expectedKnown);
        } catch (Exception e) {
            LoggerFactory.getLogger("inventory-tools").warn("Could not read chest recovery journal; leaving it untouched", e);
            return null;
        }
    }

    static boolean exists(Minecraft mc) {
        String fingerprint = fingerprint(mc);
        return fingerprint != null && Files.isRegularFile(path(fingerprint));
    }

    static Path journalPath(Minecraft mc) {
        String fingerprint = fingerprint(mc);
        return fingerprint == null ? null : path(fingerprint);
    }

    static boolean save(Minecraft mc, Entry entry) {
        if (entry == null || !entry.fingerprint().equals(fingerprint(mc)) || mc.level == null) return false;
        Path temp = null;
        try {
            JsonObject json = new JsonObject();
            json.addProperty("fingerprint", entry.fingerprint());
            json.addProperty("dimension", entry.dimension());
            json.addProperty("scratchSlot", entry.scratchSlot());
            writePos(json, "anchor", entry.anchor());
            json.addProperty("anchorSlot", entry.anchorSlot());
            writePos(json, "loanChest", entry.loanChest());
            json.addProperty("loanSlot", entry.loanSlot());
            json.addProperty("loanPlayerSlot", entry.loanPlayerSlot());
            json.addProperty("loanCount", entry.loanCount());
            json.add("loanOriginal", writeStack(mc.level.registryAccess(), entry.loanOriginal()));
            json.add("loanBase", writeStack(mc.level.registryAccess(), entry.loanBase()));
            json.addProperty("intentKind", entry.intentKind());
            writePos(json, "intentChest", entry.intentChest());
            json.addProperty("intentSlot", entry.intentSlot());
            json.addProperty("intentSourceSlot", entry.intentSourceSlot());
            json.add("intentSlotBefore", writeStack(mc.level.registryAccess(), entry.intentSlotBefore()));
            json.add("intentSlotAfter", writeStack(mc.level.registryAccess(), entry.intentSlotAfter()));
            json.add("intentCargoBefore", writeStack(mc.level.registryAccess(), entry.intentCargoBefore()));
            json.add("intentCargoAfter", writeStack(mc.level.registryAccess(), entry.intentCargoAfter()));
            json.add("expectedCargo", writeStack(mc.level.registryAccess(), entry.expectedCargo()));
            json.addProperty("expectedCargoKnown", entry.expectedCargoKnown());
            var path = path(entry.fingerprint());
            Files.createDirectories(path.getParent());
            temp = path.resolveSibling(path.getFileName() + ".tmp");
            Files.writeString(temp, json.toString() + "\n");
            try {
                Files.move(temp, path, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException ignored) {
                Files.move(temp, path, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (Exception e) {
            if (temp != null) try { Files.deleteIfExists(temp); } catch (java.io.IOException ignored) { }
            LoggerFactory.getLogger("inventory-tools").error("Could not save chest recovery journal", e);
            return false;
        }
    }

    static void clear(Minecraft mc, String fingerprint) {
        if (fingerprint == null || !fingerprint.equals(fingerprint(mc))) return;
        try { Files.deleteIfExists(path(fingerprint)); }
        catch (java.io.IOException e) { LoggerFactory.getLogger("inventory-tools").warn("Could not remove resolved recovery journal", e); }
    }

    private static Path path(String fingerprint) {
        return FabricLoader.getInstance().getConfigDir().resolve("inventory-tools")
                .resolve("recovery-" + fingerprint + ".json");
    }

    private static void writePos(JsonObject json, String key, BlockPos pos) {
        if (pos == null) { json.add(key, null); return; }
        JsonObject value = new JsonObject();
        value.addProperty("x", pos.getX()); value.addProperty("y", pos.getY()); value.addProperty("z", pos.getZ());
        json.add(key, value);
    }

    private static BlockPos readPos(JsonObject json, String key) {
        if (json.get(key) == null || json.get(key).isJsonNull()) return null;
        JsonObject pos = json.getAsJsonObject(key);
        return new BlockPos(pos.get("x").getAsInt(), pos.get("y").getAsInt(), pos.get("z").getAsInt());
    }

    private static com.google.gson.JsonElement writeStack(RegistryAccess registries, ItemStack stack) {
        if (stack.isEmpty()) return new JsonObject();
        return ItemStack.CODEC.encodeStart(registries.createSerializationContext(JsonOps.INSTANCE), stack)
                .getOrThrow(error -> new IllegalStateException("Cannot encode recovery item: " + error));
    }

    private static ItemStack readStack(RegistryAccess registries, JsonObject json) {
        if (json == null || json.size() == 0) return ItemStack.EMPTY;
        return ItemStack.CODEC.parse(registries.createSerializationContext(JsonOps.INSTANCE), json)
                .getOrThrow(error -> new IllegalStateException("Cannot decode recovery item: " + error));
    }
}
