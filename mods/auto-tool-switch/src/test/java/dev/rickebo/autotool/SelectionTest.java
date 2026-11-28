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
}
