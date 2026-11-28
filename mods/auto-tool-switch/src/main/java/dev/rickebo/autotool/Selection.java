package dev.rickebo.autotool;

import java.util.Comparator;
import java.util.List;

/** Pure ordering: eligibility, completion ticks, expected wear, selection stability. */
public final class Selection {
    public record Candidate(int slot, boolean eligible, int ticks, double wear) {}

    public static int choose(List<Candidate> candidates, int selected) {
        return candidates.stream().filter(c -> c.eligible && c.ticks < Integer.MAX_VALUE)
                .min(Comparator.comparingInt(Candidate::ticks).thenComparingDouble(Candidate::wear)
                        .thenComparingInt(c -> c.slot == selected ? 0 : 1).thenComparingInt(Candidate::slot))
                .map(Candidate::slot).orElse(-1);
    }

    public static int ticks(float progress) {
        if (progress >= 1) return 1;
        if (!(progress > 0) || !Float.isFinite(progress)) return Integer.MAX_VALUE;
        float total = 0;
        // Covers long fatigue/water breaks, with a bound for pathological custom attributes.
        for (int i = 1; i <= 1_000_000; i++) {
            float next = total + progress;
            if (next == total) return Integer.MAX_VALUE;
            total = next;
            if (total >= 1) return i;
        }
        return Integer.MAX_VALUE;
    }
}
