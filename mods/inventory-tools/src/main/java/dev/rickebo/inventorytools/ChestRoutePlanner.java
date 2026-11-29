package dev.rickebo.inventorytools;

import dev.rickebo.inventorytools.InventoryPlanner.Stack;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/** Pure category packing and ordinary-pickup routing through one player storage slot. */
public final class ChestRoutePlanner {
    private ChestRoutePlanner() { }

    public record Cell(int chest, int slot) { }

    /** Both cursor and native menus are handled by the executor, not by this model. */
    public record Step(Cell cell, Stack beforeSlot, Stack beforeCargo,
                       Stack afterSlot, Stack afterCargo, Cell cycleAnchor) { }

    public record Plan(List<List<Stack>> target, List<Step> steps) {
        public Plan { target = freeze(target); steps = List.copyOf(steps); }
    }

    private record Kind(Object item, Object components, int maxCount) {
        static Kind of(Stack s) { return new Kind(s.itemIdentity(), s.components(), s.maxCount()); }
    }

    private static final class Group {
        final Stack prototype;
        final String category;
        long count;
        Group(Stack prototype, String category) { this.prototype = prototype; this.category = category; }
    }

    public static Plan plan(List<List<Stack>> current, List<List<Stack>> affinityBeforeLoan,
                            Function<Stack, String> category, Set<Cell> pinned) {
        var target = layout(current, affinityBeforeLoan, category, pinned);
        return new Plan(target, route(current, target));
    }

    /**
     * Affinity comes from the original scan, before personal items were temporarily stashed.
     * Pinned cells retain their exact contents and do not participate in routing.
     */
    public static List<List<Stack>> layout(List<List<Stack>> current, List<List<Stack>> affinityBeforeLoan,
                                           Function<Stack, String> category, Set<Cell> pinned) {
        validateShape(current, affinityBeforeLoan);
        Objects.requireNonNull(category);
        Objects.requireNonNull(pinned);
        var target = new ArrayList<List<Stack>>();
        var affinities = new ArrayList<Map<String, Long>>();
        var assigned = new ArrayList<Set<String>>();
        var groups = new LinkedHashMap<Kind, Group>();
        for (int chest = 0; chest < current.size(); chest++) {
            target.add(new ArrayList<>(Collections.nCopies(current.get(chest).size(), null)));
            assigned.add(new LinkedHashSet<>());
            var scores = new HashMap<String, Long>();
            for (Stack s : affinityBeforeLoan.get(chest))
                if (s != null) scores.merge(categoryName(category, s), (long) s.count(), Long::sum);
            affinities.add(scores);
        }
        for (Cell cell : pinned) {
            checkCell(current, cell);
            Stack s = current.get(cell.chest()).get(cell.slot());
            target.get(cell.chest()).set(cell.slot(), s);
            if (s != null) assigned.get(cell.chest()).add(categoryName(category, s));
        }
        for (int chest = 0; chest < current.size(); chest++) {
            for (int slot = 0; slot < current.get(chest).size(); slot++) {
                Stack s = current.get(chest).get(slot);
                if (s == null || pinned.contains(new Cell(chest, slot))) continue;
                Group group = groups.computeIfAbsent(Kind.of(s), ignored -> new Group(s, categoryName(category, s)));
                group.count += s.count();
            }
        }
        var categories = new LinkedHashMap<String, List<Group>>();
        for (Group group : groups.values()) categories.computeIfAbsent(group.category, ignored -> new ArrayList<>()).add(group);
        var ordered = new ArrayList<>(categories.keySet());
        ordered.sort(Comparator.<String>comparingLong(name -> affinities.stream()
                .mapToLong(score -> score.getOrDefault(name, 0L)).max().orElse(0L)).reversed().thenComparing(Function.identity()));
        for (String name : ordered) {
            var members = categories.get(name);
            members.sort(Comparator.comparing((Group g) -> g.prototype.sortKey())
                    .thenComparing(g -> String.valueOf(g.prototype.components())));
            for (Group group : members) {
                long remaining = group.count;
                while (remaining > 0) {
                    int destination = -1;
                    for (int chest = 0; chest < current.size(); chest++) {
                        if (firstFree(target.get(chest), chest, pinned) < 0) continue;
                        if (destination < 0 || prefer(chest, destination, name, affinities, assigned, target, affinityBeforeLoan))
                            destination = chest;
                    }
                    if (destination < 0) throw new IllegalStateException("Category layout does not fit selected storage");
                    int amount = (int) Math.min(remaining, group.prototype.maxCount());
                    int slot = firstFree(target.get(destination), destination, pinned);
                    target.get(destination).set(slot, group.prototype.withCount(amount));
                    assigned.get(destination).add(name);
                    remaining -= amount;
                }
            }
        }
        if (!totals(current).equals(totals(target))) throw new IllegalStateException("Category layout changed item totals");
        return freeze(target);
    }

    private static boolean prefer(int candidate, int old, String name, List<Map<String, Long>> affinities,
                                  List<Set<String>> assigned, List<List<Stack>> target, List<List<Stack>> initial) {
        long score = affinities.get(candidate).getOrDefault(name, 0L);
        long oldScore = affinities.get(old).getOrDefault(name, 0L);
        if (score != oldScore) return score > oldScore;
        boolean same = assigned.get(candidate).contains(name), oldSame = assigned.get(old).contains(name);
        if (same != oldSame) return same;
        boolean empty = target.get(candidate).stream().allMatch(Objects::isNull);
        boolean oldEmpty = target.get(old).stream().allMatch(Objects::isNull);
        if (score == 0 && empty != oldEmpty) return empty;
        boolean originallyEmpty = initial.get(candidate).stream().allMatch(Objects::isNull);
        boolean oldOriginallyEmpty = initial.get(old).stream().allMatch(Objects::isNull);
        if (score == 0 && originallyEmpty != oldOriginallyEmpty) return originallyEmpty;
        return candidate < old;
    }

    private static int firstFree(List<Stack> row, int chest, Set<Cell> pinned) {
        for (int slot = 0; slot < row.size(); slot++)
            if (row.get(slot) == null && !pinned.contains(new Cell(chest, slot))) return slot;
        return -1;
    }

    /**
     * Routes canonical targets using only pickup, ordinary swaps and compatible merges.
     * Full target stacks are filled before partial ones, so arbitrary stack splitting is unnecessary.
     * While cargo remains, cycleAnchor stays empty and can receive it during cancellation.
     */
    public static List<Step> route(List<List<Stack>> source, List<List<Stack>> target) {
        validateShape(source, target);
        if (!totals(source).equals(totals(target))) throw new IllegalArgumentException("Source and target item totals differ");
        var current = mutable(source);
        var steps = new ArrayList<Step>();
        Stack cargo = null;
        Cell anchor = null;
        int cells = source.stream().mapToInt(List::size).sum();
        int limit = Math.max(128, cells * 16);
        while (cargo != null || !current.equals(target)) {
            if (steps.size() >= limit) throw new IllegalStateException("Routing did not converge safely");
            if (cargo == null) {
                Cell from = null;
                for (int chest = 0; chest < current.size() && from == null; chest++) {
                    for (int slot = 0; slot < current.get(chest).size(); slot++) {
                        Stack actual = current.get(chest).get(slot), wanted = target.get(chest).get(slot);
                        if (actual != null && !Objects.equals(actual, wanted)
                                && (wanted == null || !actual.sameKind(wanted) || actual.count() > wanted.count())) {
                            from = new Cell(chest, slot); break;
                        }
                    }
                }
                if (from == null) throw new IllegalStateException("No safe routing source");
                Stack picked = current.get(from.chest()).set(from.slot(), null);
                anchor = from;
                steps.add(new Step(from, picked, null, null, picked, anchor));
                cargo = picked;
                continue;
            }
            Cell to = null;
            for (int chest = 0; chest < current.size(); chest++) {
                for (int slot = 0; slot < current.get(chest).size(); slot++) {
                    Stack wanted = target.get(chest).get(slot), actual = current.get(chest).get(slot);
                    if (wanted == null || !wanted.sameKind(cargo)
                            || (actual != null && actual.sameKind(cargo) && actual.count() >= wanted.count())) continue;
                    if (to == null || wanted.count() > target.get(to.chest()).get(to.slot()).count())
                        to = new Cell(chest, slot);
                }
            }
            if (to == null) throw new IllegalStateException("No safe routing destination");
            Stack before = current.get(to.chest()).get(to.slot());
            Stack after, next;
            if (before == null) { after = cargo; next = null; }
            else if (before.sameKind(cargo)) {
                int moved = Math.min(before.maxCount() - before.count(), cargo.count());
                after = before.withCount(before.count() + moved);
                next = cargo.withCount(cargo.count() - moved);
            } else { after = cargo; next = before; }
            Stack wanted = target.get(to.chest()).get(to.slot());
            if (after.count() > wanted.count()) throw new IllegalArgumentException("Target needs noncanonical partial-stack splitting");
            current.get(to.chest()).set(to.slot(), after);
            steps.add(new Step(to, before, cargo, after, next, anchor));
            cargo = next;
            if (cargo == null) anchor = null;
            else if (current.get(anchor.chest()).get(anchor.slot()) != null)
                throw new IllegalStateException("Cancellation vacancy was overwritten");
        }
        return List.copyOf(steps);
    }

    private static String categoryName(Function<Stack, String> category, Stack stack) {
        return Objects.requireNonNull(category.apply(stack), "Missing item category");
    }

    private static void validateShape(List<List<Stack>> source, List<List<Stack>> other) {
        Objects.requireNonNull(source); Objects.requireNonNull(other);
        if (source.isEmpty() || source.size() != other.size()) throw new IllegalArgumentException("Storage shape mismatch");
        for (int chest = 0; chest < source.size(); chest++)
            if (source.get(chest).isEmpty() || source.get(chest).size() != other.get(chest).size())
                throw new IllegalArgumentException("Storage capacity mismatch");
    }

    private static void checkCell(List<List<Stack>> rows, Cell cell) {
        if (cell.chest() < 0 || cell.chest() >= rows.size() || cell.slot() < 0 || cell.slot() >= rows.get(cell.chest()).size())
            throw new IllegalArgumentException("Pinned cell is outside selected storage");
    }

    private static Map<Kind, Long> totals(List<List<Stack>> rows) {
        var result = new HashMap<Kind, Long>();
        for (var row : rows) for (Stack s : row) if (s != null) result.merge(Kind.of(s), (long) s.count(), Long::sum);
        return result;
    }

    private static List<List<Stack>> mutable(List<List<Stack>> rows) {
        var result = new ArrayList<List<Stack>>();
        for (var row : rows) result.add(new ArrayList<>(row));
        return result;
    }

    private static List<List<Stack>> freeze(List<List<Stack>> rows) {
        var result = new ArrayList<List<Stack>>();
        for (var row : rows) result.add(Collections.unmodifiableList(new ArrayList<>(row)));
        return Collections.unmodifiableList(result);
    }
}
