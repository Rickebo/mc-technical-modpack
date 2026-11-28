package dev.rickebo.inventorytools;

import fi.dy.masa.malilib.config.IConfigOptionListEntry;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.input.InputWithModifiers;

/** Modifier used with a left click to toggle a main-storage reservation. */
public enum ReservationModifier implements IConfigOptionListEntry {
    ALT("Alt"), CONTROL("Ctrl"), SHIFT("Shift");

    private static final ReservationModifier[] VALUES = values();
    private final String displayName;

    ReservationModifier(String displayName) { this.displayName = displayName; }

    public static ReservationModifier parse(String value) {
        if (value != null) for (var modifier : VALUES)
            if (modifier.name().equalsIgnoreCase(value)) return modifier;
        return ALT;
    }

    public boolean isDown(InputWithModifiers input) {
        return switch (this) {
            case ALT -> input.hasAltDown();
            case CONTROL -> input.hasControlDown();
            case SHIFT -> input.hasShiftDown();
        };
    }

    public boolean isPhysicallyDown() {
        return switch (this) {
            case ALT -> InputConstants.isKeyDown(InputConstants.KEY_LALT) || InputConstants.isKeyDown(InputConstants.KEY_RALT);
            case CONTROL -> InputConstants.isKeyDown(InputConstants.KEY_LCONTROL) || InputConstants.isKeyDown(InputConstants.KEY_RCONTROL);
            case SHIFT -> InputConstants.isKeyDown(InputConstants.KEY_LSHIFT) || InputConstants.isKeyDown(InputConstants.KEY_RSHIFT);
        };
    }

    @Override public String getStringValue() { return name(); }
    @Override public String getDisplayName() { return displayName; }
    @Override public IConfigOptionListEntry cycle(boolean forward) {
        int next = Math.floorMod(ordinal() + (forward ? 1 : -1), VALUES.length);
        return VALUES[next];
    }
    @Override public IConfigOptionListEntry fromString(String value) { return parse(value); }
}
