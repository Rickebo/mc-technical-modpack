package dev.rickebo.inventorytools;

import dev.rickebo.inventorytools.InventoryPlanner.Stack;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ChestRoutePlannerTest {
    private static Stack stack(String item, int count) { return new Stack(item, "plain", item, count, 64); }
    private static List<Stack> row(Stack... stacks) { return new ArrayList<>(Arrays.asList(stacks)); }
    @SafeVarargs private static List<List<Stack>> chests(List<Stack>... rows) { return new ArrayList<>(Arrays.asList(rows)); }
    private static String category(Stack s) { return s.sortKey().contains("oak") ? "wood" : "redstone"; }

    @Test void categoriesFollowExistingMajoritiesAndConsolidate() {
        var source = chests(row(stack("oak_log", 64), stack("redstone", 8), null),
                row(stack("oak_log", 8), stack("redstone", 64), stack("rail", 16)));
        var plan = ChestRoutePlanner.plan(source, source, ChestRoutePlannerTest::category, Set.of());
        assertTrue(plan.target().get(0).stream().filter(Objects::nonNull).allMatch(s -> category(s).equals("wood")));
        assertTrue(plan.target().get(1).stream().filter(Objects::nonNull).allMatch(s -> category(s).equals("redstone")));
        verify(source, plan, Set.of());
        assertTrue(ChestRoutePlanner.plan(plan.target(), plan.target(), ChestRoutePlannerTest::category, Set.of()).steps().isEmpty());
    }

    @Test void fullStorageCyclesNeedOnlyOneCargoSlot() {
        var source = chests(row(stack("oak", 64), stack("rail", 64)), row(stack("iron", 64), stack("dirt", 64)));
        var target = chests(row(stack("dirt", 64), stack("iron", 64)), row(stack("rail", 64), stack("oak", 64)));
        verify(source, new ChestRoutePlanner.Plan(target, ChestRoutePlanner.route(source, target)), Set.of());
    }

    @Test void personalLoanDoesNotChangeOriginalCategoryAffinity() {
        var original = chests(row(stack("oak", 9), stack("redstone", 1), null),
                row(stack("oak", 8), stack("redstone", 2), null));
        var withLoan = chests(new ArrayList<>(original.get(0)),
                row(stack("oak", 8), stack("redstone", 2), stack("oak", 64)));
        var plan = ChestRoutePlanner.plan(withLoan, original, ChestRoutePlannerTest::category, Set.of());
        assertEquals(81, plan.target().get(0).stream().filter(Objects::nonNull).filter(s -> s.sortKey().equals("oak")).mapToInt(Stack::count).sum());
        verify(withLoan, plan, Set.of());
    }

    @Test void pinnedInteractiveItemsAndDistinctComponentsStaySafe() {
        Stack bundle = new Stack("bundle", "contents:diamond", "bundle", 1, 1);
        Stack namedWood = new Stack("oak", "named", "oak", 5, 64);
        var source = chests(row(stack("oak", 3), bundle, stack("redstone", 6)),
                row(stack("redstone", 4), namedWood, null));
        var pins = Set.of(new ChestRoutePlanner.Cell(0, 1));
        var plan = ChestRoutePlanner.plan(source, source, ChestRoutePlannerTest::category, pins);
        assertEquals(bundle, plan.target().get(0).get(1));
        verify(source, plan, pins);
    }

    @Test void deterministicTiesAndOverflowFitAllSelectedCapacity() {
        var source = chests(row(stack("oak", 64), stack("iron", 64)),
                row(stack("oak", 64), stack("iron", 64)), row(stack("oak", 64), null));
        var plan = ChestRoutePlanner.plan(source, source, s -> s.sortKey(), Set.of());
        assertEquals(plan, ChestRoutePlanner.plan(source, source, s -> s.sortKey(), Set.of()));
        verify(source, plan, Set.of());
    }

    @Test void randomizedDenseAndPartialLayoutsConserveItemsAndKeepCancellationVacancy() {
        Random random = new Random(4612);
        for (int run = 0; run < 2000; run++) {
            var source = new ArrayList<List<Stack>>();
            var pins = new HashSet<ChestRoutePlanner.Cell>();
            int chestCount = 1 + random.nextInt(4);
            for (int chest = 0; chest < chestCount; chest++) {
                var row = new ArrayList<Stack>();
                int size = 1 + random.nextInt(10);
                for (int slot = 0; slot < size; slot++) {
                    int kind = random.nextInt(6);
                    int max = kind == 0 ? 1 : kind == 1 ? 4 : kind == 2 ? 16 : 64;
                    Stack value = random.nextInt(7) == 0 ? null : new Stack("item" + kind,
                            "variant" + random.nextInt(2), "item" + kind, 1 + random.nextInt(max), max);
                    row.add(value);
                    if (kind == 0 && value != null && random.nextBoolean()) pins.add(new ChestRoutePlanner.Cell(chest, slot));
                }
                source.add(row);
            }
            var plan = ChestRoutePlanner.plan(source, source, s -> "category" + (s.sortKey().charAt(4) % 3), pins);
            verify(source, plan, pins);
        }
    }

    @Test void rejectsChangedTotalsAndUnsupportedSplittingBeforeAnyExecution() {
        var source = chests(row(stack("oak", 4), null));
        assertThrows(IllegalArgumentException.class, () -> ChestRoutePlanner.route(source, chests(row(stack("rail", 4), null))));
        assertThrows(IllegalArgumentException.class, () -> ChestRoutePlanner.route(source, chests(row(stack("oak", 2), stack("oak", 2)))));
        assertThrows(IllegalArgumentException.class, () -> ChestRoutePlanner.layout(source, source,
                ChestRoutePlannerTest::category, Set.of(new ChestRoutePlanner.Cell(1, 0))));
    }

    private record Kind(Object item, Object components, int max) { }
    private static Map<Kind, Long> totals(List<List<Stack>> rows, Stack cargo) {
        var result = new HashMap<Kind, Long>();
        for (var row : rows) for (Stack s : row) if (s != null)
            result.merge(new Kind(s.itemIdentity(), s.components(), s.maxCount()), (long) s.count(), Long::sum);
        if (cargo != null) result.merge(new Kind(cargo.itemIdentity(), cargo.components(), cargo.maxCount()), (long) cargo.count(), Long::sum);
        return result;
    }

    private static void verify(List<List<Stack>> source, ChestRoutePlanner.Plan plan, Set<ChestRoutePlanner.Cell> pins) {
        var original = new ArrayList<List<Stack>>();
        var current = new ArrayList<List<Stack>>();
        for (var row : source) { original.add(new ArrayList<>(row)); current.add(new ArrayList<>(row)); }
        var expectedTotals = totals(source, null);
        Stack cargo = null;
        for (var step : plan.steps()) {
            assertFalse(pins.contains(step.cell()), "Pinned item must never be clicked");
            assertEquals(cargo, step.beforeCargo());
            assertEquals(current.get(step.cell().chest()).get(step.cell().slot()), step.beforeSlot());
            current.get(step.cell().chest()).set(step.cell().slot(), step.afterSlot());
            cargo = step.afterCargo();
            assertEquals(expectedTotals, totals(current, cargo), "Every intermediate state must conserve all components/counts");
            if (cargo != null) assertNull(current.get(step.cycleAnchor().chest()).get(step.cycleAnchor().slot()),
                    "Cancellation must be able to return cargo to its cycle vacancy");
        }
        assertNull(cargo);
        assertEquals(plan.target(), current);
        assertEquals(expectedTotals, totals(plan.target(), null));
        assertEquals(original, source, "Planning must not mutate the input snapshot");
    }
}
