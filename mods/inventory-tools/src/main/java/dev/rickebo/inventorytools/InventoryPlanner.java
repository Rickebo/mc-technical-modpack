package dev.rickebo.inventorytools;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/** Builds a deterministic, click-only plan for a bounded inventory region. */
public final class InventoryPlanner {
    public static final int FIRST_SLOT = 9;
    public static final int LAST_SLOT = 35;
    public static final int SLOT_COUNT = LAST_SLOT - FIRST_SLOT + 1;

    private static final Comparator<Stack> SORT_ORDER = Comparator
            .comparing(Stack::sortKey)
            .thenComparing(s -> String.valueOf(s.components()))
            .thenComparing(Comparator.comparingInt(Stack::count).reversed());

    private InventoryPlanner() { }

    /** itemIdentity and components use the game objects in production, strings in pure planner tests. */
    public record Stack(Object itemIdentity, Object components, String sortKey, int count, int maxCount) {
        public Stack {
            Objects.requireNonNull(itemIdentity);
            Objects.requireNonNull(components);
            Objects.requireNonNull(sortKey);
            if (count < 1 || maxCount < count) throw new IllegalArgumentException("Invalid stack size");
        }

        Stack withCount(int nextCount) {
            return nextCount == 0 ? null : new Stack(itemIdentity, components, sortKey, nextCount, maxCount);
        }

        boolean sameKind(Stack other) {
            return other != null && itemIdentity.equals(other.itemIdentity) && components.equals(other.components);
        }
    }

    public record Click(int inventorySlot, int button) { }

    public record Step(Click click, List<Stack> before, Stack carriedBefore,
                       List<Stack> after, Stack carriedAfter) {
        public Step {
            before = Collections.unmodifiableList(new ArrayList<>(before));
            after = Collections.unmodifiableList(new ArrayList<>(after));
        }
    }

    public record Plan(List<Step> steps, List<Stack> result) {
        public Plan {
            steps = List.copyOf(steps);
            result = Collections.unmodifiableList(new ArrayList<>(result));
        }
    }

    public static Plan create(List<Stack> source) {
        if (source.size() != SLOT_COUNT) throw new IllegalArgumentException("Expected 27 storage slots");
        return create(source, FIRST_SLOT);
    }

    public static Plan create(List<Stack> source, int firstSlot) {
        if (source.isEmpty() || source.size() > 54 || firstSlot < 0)
            throw new IllegalArgumentException("Expected a bounded storage region");
        var slots = new ArrayList<>(source);
        var steps = new ArrayList<Step>();
        var carried = new Stack[] { null };

        // Merge matching stacks first. Every intermediate cursor state is explicit and can be
        // checked against vanilla prediction before the next click is issued.
        for (int sourceIndex = 0; sourceIndex < source.size(); sourceIndex++) {
            for (int targetIndex = 0; targetIndex < source.size(); targetIndex++) {
                // Move later stacks toward earlier storage slots only. A one-way merge order
                // keeps plans idempotent after the output has been sorted.
                if (targetIndex >= sourceIndex) continue;
                Stack from = slots.get(sourceIndex);
                Stack into = slots.get(targetIndex);
                if (from == null || into == null || !from.sameKind(into) || into.count() >= into.maxCount()) continue;
                apply(slots, steps, carried, sourceIndex, 0, firstSlot);
                apply(slots, steps, carried, targetIndex, 0, firstSlot);
                if (steps.getLast().carriedAfter() != null) apply(slots, steps, carried, sourceIndex, 0, firstSlot);
            }
        }

        var target = new ArrayList<>(slots);
        target.sort(Comparator.nullsLast(SORT_ORDER));
        for (int index = 0; index < source.size(); index++) {
            Stack wanted = target.get(index);
            if (Objects.equals(slots.get(index), wanted)) continue;
            int sourceIndex = index + 1;
            while (sourceIndex < source.size() && !Objects.equals(slots.get(sourceIndex), wanted)) sourceIndex++;
            if (sourceIndex == source.size()) throw new IllegalStateException("Sort target is not a permutation");
            // A vanilla pickup swap uses three clicks and never drops or recreates a stack.
            apply(slots, steps, carried, sourceIndex, 0, firstSlot);
            apply(slots, steps, carried, index, 0, firstSlot);
            if (carried[0] != null) apply(slots, steps, carried, sourceIndex, 0, firstSlot);
        }
        if (!slots.equals(target)) throw new IllegalStateException("Planner did not reach sorted result");
        return new Plan(steps, target);
    }

    private static void apply(List<Stack> slots, List<Step> steps, Stack[] carried, int slot, int button, int firstSlot) {
        var before = new ArrayList<>(slots);
        Stack carriedBefore = carried[0];
        Stack clicked = slots.get(slot);
        Stack carriedAfter;
        if (button != 0) throw new IllegalArgumentException("Only left-click actions are planned");
        if (carried[0] == null) {
            if (clicked == null) throw new IllegalStateException("Cannot pick up an empty slot");
            slots.set(slot, null);
            carriedAfter = clicked;
        } else if (clicked == null) {
            slots.set(slot, carried[0]);
            carriedAfter = null;
        } else if (carried[0].sameKind(clicked) && clicked.count() < clicked.maxCount()) {
            int moved = Math.min(carried[0].count(), clicked.maxCount() - clicked.count());
            slots.set(slot, clicked.withCount(clicked.count() + moved));
            carriedAfter = carried[0].withCount(carried[0].count() - moved);
        } else {
            slots.set(slot, carried[0]);
            carriedAfter = clicked;
        }
        steps.add(new Step(new Click(firstSlot + slot, button), before, carriedBefore,
                new ArrayList<>(slots), carriedAfter));
        carried[0] = carriedAfter;
    }
}
