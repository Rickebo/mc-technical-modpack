package dev.rickebo.autotool;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.block.state.BlockState;

/** These fingerprints describe vanilla 26.3, not server-private loot tables. */
public final class DropProfiles {
    private static final JsonObject PROFILES = load();
    /** A negative Fortune level permits any level, while preserving the selected loot branch. */
    public record Intent(boolean silk, int fortune, boolean shears, boolean breaksPots) {
        public static Intent from(Player player, ItemStack stack) {
            return new Intent(level(player, stack, Enchantments.SILK_TOUCH) > 0,
                    level(player, stack, Enchantments.FORTUNE), stack.is(Items.SHEARS),
                    stack.is(ItemTags.BREAKS_DECORATED_POTS));
        }
    }

    static int level(Player player, ItemStack stack,
                     net.minecraft.resources.ResourceKey<net.minecraft.world.item.enchantment.Enchantment> key) {
        return EnchantmentHelper.getItemEnchantmentLevel(player.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(key), stack);
    }

    public static boolean compatible(Player player, BlockState state, Intent intent, ItemStack candidate) {
        String id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        if (!PROFILES.has(id)) return false;
        if (id.equals("minecraft:suspicious_sand") || id.equals("minecraft:suspicious_gravel")) return false;
        Intent actual = Intent.from(player, candidate);
        // Pot cracking and infested-block side effects aren't fully represented by loot JSON.
        if (id.equals("minecraft:decorated_pot") &&
                (intent.breaksPots && !intent.silk) != (actual.breaksPots && !actual.silk)) return false;
        if (id.contains(":infested_") && intent.silk != actual.silk) return false;
        if (id.equals("minecraft:spawner") && intent.silk != actual.silk) return false;
        var rows = PROFILES.getAsJsonArray(id);
        // Prefer the full-yield amethyst branch when a harvesting pickaxe is available.
        var expected = rows.get(index(intent.silk, intent.shears, true)).getAsJsonObject();
        var tested = rows.get(index(actual.silk, actual.shears, candidate.is(ItemTags.CLUSTER_MAX_HARVESTABLES))).getAsJsonObject();
        return expected.get("signature").equals(tested.get("signature")) &&
                (!expected.get("fortune").getAsBoolean() || intent.fortune < 0 || intent.fortune == actual.fortune);
    }

    private static int index(boolean silk, boolean shears, boolean cluster) {
        return (silk ? 4 : 0) + (shears ? 2 : 0) + (cluster ? 1 : 0);
    }

    private static JsonObject load() {
        var stream = DropProfiles.class.getResourceAsStream("/auto-tool-loot-profiles.json");
        if (stream == null) throw new IllegalStateException("Missing vanilla loot profiles");
        try (var reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(reader).getAsJsonObject().getAsJsonObject("profiles");
        } catch (java.io.IOException e) {
            throw new IllegalStateException("Cannot load vanilla loot profiles", e);
        }
    }
}
