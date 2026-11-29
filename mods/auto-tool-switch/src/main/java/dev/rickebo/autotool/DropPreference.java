package dev.rickebo.autotool;

import fi.dy.masa.malilib.config.IConfigOptionListEntry;
import fi.dy.masa.malilib.util.StringUtils;
import java.util.List;
import java.util.Locale;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.state.BlockState;

public enum DropPreference implements IConfigOptionListEntry {
    DYNAMIC, SILK_TOUCH, FORTUNE;

    @Override public String getStringValue() { return name().toLowerCase(Locale.ROOT); }
    @Override public String getDisplayName() { return StringUtils.translate("auto_tool_switch.preference." + getStringValue()); }
    @Override public DropPreference cycle(boolean forward) {
        return values()[Math.floorMod(ordinal() + (forward ? 1 : -1), values().length)];
    }
    @Override public DropPreference fromString(String text) {
        for (var value : values()) if (value.name().equalsIgnoreCase(text)) return value;
        return DYNAMIC;
    }

    public static DropPreference forBlock(ToolConfig config, BlockState state) {
        String id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        return forBlockId(config, id);
    }

    static DropPreference forBlockId(ToolConfig config, String id) {
        // A Silk exception can override an ore still present in the default Fortune list.
        if (matches(config.silkOverrides, id) && !matches(config.disabledSilkOverrides, id)) return SILK_TOUCH;
        if (matches(config.fortuneOverrides, id) && !matches(config.disabledFortuneOverrides, id)) return FORTUNE;
        return config.dropPreference;
    }

    private static boolean matches(List<String> rules, String id) {
        return rules.stream().anyMatch(rule -> rule != null && id.equals(rule.strip()));
    }
}
