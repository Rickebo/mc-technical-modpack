package dev.rickebo.inventorytools;

import java.util.Locale;

/** Practical default chest affinities; mechanisms precede block-material rules. */
final class ChestCategories {
    private ChestCategories() { }

    static String category(InventoryPlanner.Stack stack) {
        String id = stack.sortKey().toLowerCase(Locale.ROOT);
        String path = id.substring(id.indexOf(':') + 1);
        if (has(path, "redstone", "rail", "minecart", "repeater", "comparator", "piston", "lever", "button",
                "pressure_plate", "observer", "dispenser", "dropper", "hopper", "target", "tripwire",
                "daylight_detector", "note_block", "tnt", "lightning_rod")) return "redstone";
        if (has(path, "log", "wood", "planks", "stem", "hyphae", "bamboo_block", "bamboo_mosaic",
                "scaffolding", "sign", "hanging_sign", "boat", "chest_boat", "fence", "gate", "door", "trapdoor")) return "wood";
        if (has(path, "stone", "cobble", "deepslate", "andesite", "diorite", "granite", "tuff", "brick",
                "terracotta", "concrete", "basalt", "blackstone", "sandstone", "prismarine", "quartz_block",
                "end_stone", "netherrack", "obsidian")) return "stone";
        if (has(path, "dirt", "grass_block", "mud", "sand", "gravel", "clay", "snow", "ice", "soul_soil", "soul_sand", "podzol", "mycelium")) return "earth";
        if (has(path, "ore", "raw_", "ingot", "nugget", "gem", "diamond", "emerald", "lapis", "coal", "copper",
                "iron", "gold", "netherite", "amethyst", "quartz", "ancient_debris", "flint")) return "minerals";
        if (has(path, "seed", "sapling", "flower", "leaves", "mushroom", "vine", "cactus", "sugar_cane", "bamboo",
                "crop", "wheat", "carrot", "potato", "beetroot", "melon", "pumpkin", "kelp", "seagrass", "fern", "root", "berry", "cocoa", "nether_wart")) return "plants";
        if (has(path, "bread", "apple", "stew", "soup", "meat", "beef", "pork", "chicken", "mutton", "rabbit", "fish",
                "cod", "salmon", "cookie", "cake", "pie", "melon_slice", "berries", "honey_bottle")) return "food";
        if (has(path, "bone", "string", "gunpowder", "spider_eye", "ender_pearl", "blaze_rod", "blaze_powder", "ghast_tear",
                "slimeball", "leather", "feather", "ink_sac", "shell", "membrane", "phantom", "shulker", "rabbit_hide", "honeycomb", "wool")) return "mob_drops";
        if (has(path, "sword", "pickaxe", "axe", "shovel", "hoe", "helmet", "chestplate", "leggings", "boots", "shield",
                "bow", "crossbow", "trident", "elytra", "armor", "armour", "tool", "fishing_rod", "shears")) return "equipment";
        return "misc";
    }

    private static boolean has(String path, String... values) {
        for (String value : values) if (path.contains(value)) return true;
        return false;
    }
}
