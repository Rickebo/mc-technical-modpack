package dev.rickebo.inventorytools;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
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
        return create(source, FIRST_SLOT, Map.of());
    }

    public static Plan create(List<Stack> source, int firstSlot) {
        return create(source, firstSlot, Map.of());
    }

    /**
     * Creates a plan while keeping reserved inventory slots assigned to their remembered item.
     * Reservation keys use the same slot coordinate system as firstSlot. The client translates
     * physical player-slot indexes to these menu indexes when the player inventory is below a chest.
     */
    public static Plan create(List<Stack> source, int firstSlot, Map<Integer, Stack> reservations) {
        if (source.isEmpty() || source.size() > 54 || firstSlot < 0)
            throw new IllegalArgumentException("Expected a bounded storage region");
        Objects.requireNonNull(reservations);
        List<Stack> target = targetLayout(source, firstSlot, reservations);
        if (source.equals(target)) return new Plan(List.of(), target);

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

        var intermediate = intermediateLayout(slots, firstSlot, reservations);
        for (int index = 0; index < source.size(); index++) {
            Stack wanted = intermediate.get(index);
            if (Objects.equals(slots.get(index), wanted)) continue;
            int sourceIndex = index + 1;
            while (sourceIndex < source.size() && !Objects.equals(slots.get(sourceIndex), wanted)) sourceIndex++;
            if (sourceIndex == source.size()) throw new IllegalStateException("Sort target is not a permutation");
            // A vanilla pickup swap uses three clicks and never drops or recreates a stack.
            apply(slots, steps, carried, sourceIndex, 0, firstSlot);
            apply(slots, steps, carried, index, 0, firstSlot);
            if (carried[0] != null) apply(slots, steps, carried, sourceIndex, 0, firstSlot);
        }
        rebalanceCounts(slots, steps, carried, intermediate, target, firstSlot);
        if (!slots.equals(target)) throw new IllegalStateException("Planner did not reach sorted result");
        return new Plan(steps, target);
    }

    private static List<Stack> targetLayout(List<Stack> source, int firstSlot, Map<Integer, Stack> reservations) {
        var reservedIndexes = new boolean[source.size()];
        var reservationGroups = new ArrayList<ReservationGroup>();
        for (var entry : reservations.entrySet()) {
            int offset = entry.getKey() - firstSlot;
            if (offset < 0 || offset >= source.size())
                throw new IllegalArgumentException("Reservation is outside the sorted storage region");
            Stack marker = Objects.requireNonNull(entry.getValue(), "Reservation item");
            reservedIndexes[offset] = true;
            ReservationGroup group = null;
            for (ReservationGroup candidate : reservationGroups) {
                if (candidate.marker.sameKind(marker)) { group = candidate; break; }
            }
            if (group == null) {
                group = new ReservationGroup(marker);
                reservationGroups.add(group);
            }
            group.offsets.add(offset);
        }

        var groups = new ArrayList<ItemGroup>();
        for (Stack stack : source) {
            if (stack == null) continue;
            ItemGroup group = null;
            for (ItemGroup candidate : groups) {
                if (candidate.prototype.sameKind(stack)) { group = candidate; break; }
            }
            if (group == null) {
                group = new ItemGroup(stack);
                groups.add(group);
            }
            group.count += stack.count();
        }

        var result = new ArrayList<Stack>(Collections.nCopies(source.size(), null));
        var remaining = new ArrayList<Stack>();
        for (ReservationGroup reserved : reservationGroups) {
            ItemGroup items = findGroup(groups, reserved.marker);
            if (items == null) continue; // Keep the remembered slot empty until an item arrives.
            reserved.offsets.sort(Integer::compareTo);
            int count = items.count;
            // First guarantee one item per matching reservation while stock allows, then fill
            // those reserved stacks in slot order before producing ordinary stacks.
            int seeded = Math.min(count, reserved.offsets.size());
            for (int i = 0; i < seeded; i++) result.set(reserved.offsets.get(i), items.prototype.withCount(1));
            count -= seeded;
            for (int i = 0; i < seeded && count > 0; i++) {
                int offset = reserved.offsets.get(i);
                int current = result.get(offset).count();
                int moved = Math.min(count, items.prototype.maxCount() - current);
                result.set(offset, items.prototype.withCount(current + moved));
                count -= moved;
            }
            addChunks(remaining, items.prototype, count);
            items.assigned = true;
        }

        for (ItemGroup group : groups) {
            if (group.assigned) continue;
            addChunks(remaining, group.prototype, group.count);
        }
        remaining.sort(SORT_ORDER);
        int next = 0;
        for (Stack stack : remaining) {
            while (next < result.size() && reservedIndexes[next]) next++;
            if (next == result.size())
                throw new IllegalStateException("Reserved storage layout does not fit; inventory was left unchanged");
            result.set(next++, stack);
        }
        return Collections.unmodifiableList(result);
    }

    private static ItemGroup findGroup(List<ItemGroup> groups, Stack stack) {
        for (ItemGroup group : groups) if (group.prototype.sameKind(stack)) return group;
        return null;
    }

    private static void addChunks(List<Stack> target, Stack prototype, int count) {
        while (count > 0) {
            int size = Math.min(count, prototype.maxCount());
            target.add(prototype.withCount(size));
            count -= size;
        }
    }

    /** Places the already-consolidated stack objects in their final reservation-aware positions. */
    private static List<Stack> intermediateLayout(List<Stack> source, int firstSlot,
                                                   Map<Integer, Stack> reservations) {
        var reservedIndexes = new boolean[source.size()];
        var reservedGroups = new ArrayList<ReservationGroup>();
        for (var entry : reservations.entrySet()) {
            int offset = entry.getKey() - firstSlot;
            if (offset < 0 || offset >= source.size())
                throw new IllegalArgumentException("Reservation is outside the sorted storage region");
            reservedIndexes[offset] = true;
            Stack marker = Objects.requireNonNull(entry.getValue(), "Reservation item");
            ReservationGroup group = null;
            for (ReservationGroup candidate : reservedGroups)
                if (candidate.marker.sameKind(marker)) { group = candidate; break; }
            if (group == null) {
                group = new ReservationGroup(marker);
                reservedGroups.add(group);
            }
            group.offsets.add(offset);
        }

        var result = new ArrayList<Stack>(Collections.nCopies(source.size(), null));
        var remaining = new ArrayList<Stack>();
        var assignedSourceIndexes = new boolean[source.size()];
        for (ReservationGroup group : reservedGroups) {
            group.offsets.sort(Integer::compareTo);
            var matchingIndexes = new ArrayList<Integer>();
            for (int i = 0; i < source.size(); i++) {
                Stack stack = source.get(i);
                if (stack != null && group.marker.sameKind(stack)) {
                    matchingIndexes.add(i);
                }
            }
            matchingIndexes.sort(Comparator.comparingInt((Integer i) -> source.get(i).count()).reversed());
            int pinned = Math.min(matchingIndexes.size(), group.offsets.size());
            for (int i = 0; i < pinned; i++) {
                int sourceIndex = matchingIndexes.get(i);
                result.set(group.offsets.get(i), source.get(sourceIndex));
                assignedSourceIndexes[sourceIndex] = true;
            }
        }
        for (int i = 0; i < source.size(); i++)
            if (!assignedSourceIndexes[i] && source.get(i) != null) remaining.add(source.get(i));
        remaining.sort(SORT_ORDER);
        int next = 0;
        for (Stack stack : remaining) {
            while (next < result.size() && reservedIndexes[next]) next++;
            if (next == result.size()) throw new IllegalStateException("Reserved storage layout does not fit");
            result.set(next++, stack);
        }
        return result;
    }

    /** Moves excess items into target reserved stacks one at a time using vanilla right clicks. */
    private static void rebalanceCounts(List<Stack> slots, List<Step> steps, Stack[] carried,
                                        List<Stack> intermediate, List<Stack> target, int firstSlot) {
        var groups = new ArrayList<Stack>();
        for (Stack stack : intermediate) {
            if (stack == null) continue;
            if (groups.stream().noneMatch(existing -> existing.sameKind(stack))) groups.add(stack);
        }
        for (Stack kind : groups) {
            var sources = new ArrayList<Integer>();
            var destinations = new ArrayList<Integer>();
            for (int i = 0; i < slots.size(); i++) {
                Stack current = slots.get(i);
                Stack wanted = target.get(i);
                Stack sourceLayout = intermediate.get(i);
                if (sourceLayout != null && sourceLayout.sameKind(kind)
                        && wanted != null && !wanted.sameKind(kind))
                    throw new IllegalStateException("Reserved target conflicts with its intermediate slot");
                if (wanted != null && wanted.sameKind(kind)
                        && sourceLayout != null && !sourceLayout.sameKind(kind))
                    throw new IllegalStateException("Reserved target conflicts with its intermediate slot");
                int currentCount = current != null && current.sameKind(kind) ? current.count() : 0;
                int wantedCount = wanted != null && wanted.sameKind(kind) ? wanted.count() : 0;
                if (currentCount > wantedCount) sources.add(i);
                if (currentCount < wantedCount) destinations.add(i);
            }
            for (int destination : destinations) {
                int wantedCount = target.get(destination).count();
                while (slots.get(destination) == null ? wantedCount > 0 : slots.get(destination).count() < wantedCount) {
                    int source = -1;
                    for (int candidate : sources) {
                        Stack stack = slots.get(candidate);
                        int required = target.get(candidate) != null && target.get(candidate).sameKind(kind)
                                ? target.get(candidate).count() : 0;
                        if (stack != null && stack.count() > required) { source = candidate; break; }
                    }
                    if (source < 0) throw new IllegalStateException("Cannot safely balance reserved stack counts");
                    moveOne(slots, steps, carried, source, destination, firstSlot);
                }
            }
        }
    }

    private static void moveOne(List<Stack> slots, List<Step> steps, Stack[] carried,
                                int source, int destination, int firstSlot) {
        apply(slots, steps, carried, source, 0, firstSlot);
        apply(slots, steps, carried, destination, 1, firstSlot);
        if (carried[0] != null) apply(slots, steps, carried, source, 0, firstSlot);
    }

    private static final class ItemGroup {
        final Stack prototype;
        int count;
        boolean assigned;
        ItemGroup(Stack prototype) { this.prototype = prototype; }
    }

    private static final class ReservationGroup {
        final Stack marker;
        final List<Integer> offsets = new ArrayList<>();
        ReservationGroup(Stack marker) { this.marker = marker; }
    }

    private static void apply(List<Stack> slots, List<Step> steps, Stack[] carried, int slot, int button, int firstSlot) {
        var before = new ArrayList<>(slots);
        Stack carriedBefore = carried[0];
        Stack clicked = slots.get(slot);
        Stack carriedAfter;
        if (button == 1) {
            if (carried[0] == null) throw new IllegalStateException("Right-click placement needs a carried stack");
            if (clicked == null) {
                slots.set(slot, carried[0].withCount(1));
                carriedAfter = carried[0].withCount(carried[0].count() - 1);
            } else if (carried[0].sameKind(clicked) && clicked.count() < clicked.maxCount()) {
                slots.set(slot, clicked.withCount(clicked.count() + 1));
                carriedAfter = carried[0].withCount(carried[0].count() - 1);
            } else {
                throw new IllegalStateException("Right-click target cannot accept the carried item");
            }
        } else if (button != 0) {
            throw new IllegalArgumentException("Only left and right pickup clicks are planned");
        } else if (carried[0] == null) {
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
