package dev.rickebo.autotool;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SelectionTest {
    @Test void prefersNoWearOverToolWithNoTickBenefit() {
        assertEquals(1, Selection.choose(List.of(
                new Selection.Candidate(0, true, 15, 1),
                new Selection.Candidate(1, true, 15, 0)), 0));
    }
    @Test void goldCanBeatHigherTierAndDropsAreMandatory() {
        assertEquals(1, Selection.choose(List.of(
                new Selection.Candidate(0, true, 5, 1),
                new Selection.Candidate(1, true, 4, 1),
                new Selection.Candidate(2, false, 1, 0)), 0));
    }
    @Test void keepsSelectedSlotWhenBothTicksAndWearTie() {
        assertEquals(7, Selection.choose(List.of(
                new Selection.Candidate(0, true, 2, 1),
                new Selection.Candidate(7, true, 2, 1)), 7));
    }
    @Test void noEligibleChoiceDoesNotInventAnEmptySlot() {
        assertEquals(-1, Selection.choose(List.of(new Selection.Candidate(0, false, 2, 1)), 0));
    }
    @Test void disabledBlockOverridesFallBackToGlobalPreferenceWithoutDeletingRules() {
        ToolConfig config = new ToolConfig();
        config.dropPreference = DropPreference.SILK_TOUCH;
        config.disabledFortuneOverrides.add("minecraft:diamond_ore");

        assertEquals(DropPreference.SILK_TOUCH, DropPreference.forBlockId(config, "minecraft:diamond_ore"));
        assertTrue(config.fortuneOverrides.contains("minecraft:diamond_ore"));
    }
    @Test void enabledSilkRuleWinsOverFortuneAndCanBeDisabledIndependently() {
        ToolConfig config = new ToolConfig();
        config.fortuneOverrides.add("minecraft:diamond_ore");
        config.silkOverrides.add("minecraft:diamond_ore");
        assertEquals(DropPreference.SILK_TOUCH, DropPreference.forBlockId(config, "minecraft:diamond_ore"));

        config.disabledSilkOverrides.add("minecraft:diamond_ore");
        assertEquals(DropPreference.FORTUNE, DropPreference.forBlockId(config, "minecraft:diamond_ore"));
        assertTrue(config.silkOverrides.contains("minecraft:diamond_ore"));
    }
    @Test void optionalInventoryToolsBridgeRequiresAllMethodsBeforeReturningAccess() {
        assertThrows(NoSuchMethodException.class,
                () -> InventoryToolsAccess.resolve(LegacyInventoryToolsApi.class));
        assertDoesNotThrow(() -> InventoryToolsAccess.resolve(CurrentInventoryToolsApi.class));
    }

    public static final class LegacyInventoryToolsApi {
        public static final LegacyInventoryToolsApi INSTANCE = new LegacyInventoryToolsApi();
        public void resetAutoSortObservation() { }
    }
    public static final class CurrentInventoryToolsApi {
        public static final CurrentInventoryToolsApi INSTANCE = new CurrentInventoryToolsApi();
        public void resetAutoSortObservation() { }
        public boolean isChestWorkflowActive() { return false; }
    }
    @Test void floatProgressMatchesMiningThresholds() {
        assertEquals(4, Selection.ticks(12f / 1.5f / 30f));
        assertEquals(5, Selection.ticks(9f / 1.5f / 30f));
        assertEquals(2, Selection.ticks(34f / 1.5f / 30f));
        assertEquals(2, Selection.ticks(35f / 1.5f / 30f));
        assertEquals(1, Selection.ticks(Float.POSITIVE_INFINITY));
        assertEquals(Integer.MAX_VALUE, Selection.ticks(Float.NaN));
        assertEquals(Integer.MAX_VALUE, Selection.ticks(0));
    }
    @Test void longFatigueBreaksRemainEligibleAndSubnormalSpeedsCannotHang() {
        int ticks = Selection.ticks(.00001f);
        assertTrue(ticks > 6000 && ticks < 200000);
        assertEquals(Integer.MAX_VALUE, Selection.ticks(Float.MIN_VALUE));
    }

    @Test void combatKeepsAnEquallyEffectiveHeldSwordAndUsesOnlySafeUnlockedAlternatives() {
        assertEquals(2, CombatSelection.choose(List.of(
                new CombatSelection.Candidate(2, 9.0, true, false),
                new CombatSelection.Candidate(0, 9.0, true, false)), 2));
        assertEquals(1, CombatSelection.choose(List.of(
                new CombatSelection.Candidate(0, 11.0, true, true),
                new CombatSelection.Candidate(1, 10.0, true, false)), 1));
        assertEquals(1, CombatSelection.choose(List.of(
                new CombatSelection.Candidate(0, 12.0, false, false),
                new CombatSelection.Candidate(1, 10.0, true, false)), 0));
        assertEquals(-1, CombatSelection.choose(List.of(
                new CombatSelection.Candidate(0, 12.0, false, false),
                new CombatSelection.Candidate(1, 10.0, true, true)), 0));
    }

    @Test void combatAddsOnlyApplicableVanillaDamageBonuses() {
        assertEquals(2.0, CombatSelection.enchantmentBonus(3, 0, 0));
        assertEquals(7.5, CombatSelection.enchantmentBonus(0, 3, 0));
        assertEquals(5.0, CombatSelection.enchantmentBonus(0, 0, 2));
    }
}
