package dev.rickebo.audioutils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;

/** The entity types exposed by the mob sound controls. */
final class MobTypeCatalog {
    private static final Set<String> VANILLA_MISC_MOBS = Set.of(
            "minecraft:copper_golem", "minecraft:iron_golem", "minecraft:snow_golem", "minecraft:villager");

    private MobTypeCatalog() { }

    static boolean isSelectable(String id) {
        var type = BuiltInRegistries.ENTITY_TYPE.get(net.minecraft.resources.Identifier.parse(id));
        return type.isPresent() && isSelectable(type.get().value());
    }

    static boolean isSelectable(EntityType<?> type) {
        String id = BuiltInRegistries.ENTITY_TYPE.getKey(type).toString();
        return !"minecraft:player".equals(id)
                && (type.getCategory() != MobCategory.MISC || VANILLA_MISC_MOBS.contains(id));
    }

    static List<EntityType<?>> all() {
        var types = new ArrayList<EntityType<?>>();
        BuiltInRegistries.ENTITY_TYPE.stream().filter(MobTypeCatalog::isSelectable).forEach(types::add);
        types.sort(Comparator.comparing(type -> BuiltInRegistries.ENTITY_TYPE.getKey(type).toString()));
        return List.copyOf(types);
    }

    static List<String> hostileIds() {
        return BuiltInRegistries.ENTITY_TYPE.stream()
                .filter(MobTypeCatalog::isSelectable)
                .filter(type -> type.getCategory() == MobCategory.MONSTER)
                .map(type -> BuiltInRegistries.ENTITY_TYPE.getKey(type).toString())
                .sorted()
                .toList();
    }
}
