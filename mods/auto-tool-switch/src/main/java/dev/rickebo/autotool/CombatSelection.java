package dev.rickebo.autotool;

import java.util.List;

/** Stable hotbar choice for one melee attack. Higher damage wins; an equally strong held sword stays held. */
public final class CombatSelection {
    private CombatSelection() { }

    public record Candidate(int slot, double damage, boolean safe, boolean locked) { }

    public static int choose(List<Candidate> candidates, int selectedSlot) {
        Candidate held = null;
        Candidate bestSelectable = null;
        for (Candidate candidate : candidates) {
            if (!candidate.safe()) continue;
            if (candidate.slot() == selectedSlot) held = candidate;
            if (candidate.locked()) continue;
            if (bestSelectable == null || candidate.damage() > bestSelectable.damage() ||
                    (candidate.damage() == bestSelectable.damage() && candidate.slot() < bestSelectable.slot()))
                bestSelectable = candidate;
        }
        // A locked held sword remains untouched when it already matches the best unlocked option.
        if (held != null && (bestSelectable == null || held.damage() >= bestSelectable.damage())) return selectedSlot;
        return bestSelectable == null ? -1 : bestSelectable.slot();
    }

    /** Vanilla sword damage bonuses: Sharpness is general; Smite/Bane apply only to their target classes. */
    public static double enchantmentBonus(int sharpness, int smite, int bane) {
        return (sharpness > 0 ? 0.5 * sharpness + 0.5 : 0) + 2.5 * Math.max(0, smite) + 2.5 * Math.max(0, bane);
    }
}
