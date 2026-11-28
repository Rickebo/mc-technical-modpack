package dev.rickebo.inventorytools;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class InventoryPlannerTest {
    @Test void mergesOnlyEqualItemAndComponentsAndRespectsMaximums() {
        var input = emptySlots();
        input.set(0, stack("minecraft:apple", "plain", 50, 64));
        input.set(5, stack("minecraft:apple", "plain", 20, 64));
        input.set(8, stack("minecraft:apple", "named", 7, 64));
        input.set(10, stack("minecraft:egg", "plain", 10, 16));
        input.set(11, stack("minecraft:egg", "plain", 14, 16));

        var plan = InventoryPlanner.create(input);

        assertEquals(64, count(plan.result(), "minecraft:apple", "plain"));
        assertEquals(1, count(plan.result(), "minecraft:apple", "plain", 64));
        assertTrue(plan.result().stream().anyMatch(s -> s != null && s.itemIdentity().equals("minecraft:apple")
                && s.components().equals("plain") && s.count() == 6));
        assertEquals(7, count(plan.result(), "minecraft:apple", "named"));
        assertEquals(1, count(plan.result(), "minecraft:egg", "plain", 16));
        assertEquals(1, count(plan.result(), "minecraft:egg", "plain", 8));
        assertEquals(24, total(plan.result(), "minecraft:egg", "plain"));
        assertConserved(input, plan);
        assertTrue(plan.steps().stream().allMatch(step -> step.click().inventorySlot() >= 9
                && step.click().inventorySlot() <= 35 && step.click().button() == 0));
    }

    @Test void sameKindStacksArePackedBeforeSortedAndEmptySlotsStayLast() {
        var input = emptySlots();
        input.set(0, stack("z:item", "", 2, 64));
        input.set(7, stack("a:item", "", 12, 64));
        input.set(18, stack("a:item", "", 60, 64));
        input.set(26, stack("m:item", "", 4, 64));

        var plan = InventoryPlanner.create(input);

        assertEquals(List.of("a:item:64", "a:item:8", "m:item:4", "z:item:2"),
                plan.result().stream().filter(java.util.Objects::nonNull)
                        .map(s -> s.sortKey() + ":" + s.count()).toList());
        assertTrue(plan.result().subList(4, 27).stream().allMatch(java.util.Objects::isNull));
        assertConserved(input, plan);
        assertTrue(InventoryPlanner.create(plan.result()).steps().isEmpty());
    }

    @Test void noOpWhenAllStacksAreAlreadyConsolidatedAndOrdered() {
        var input = emptySlots();
        input.set(0, stack("a:item", "", 64, 64));
        input.set(1, stack("b:item", "", 1, 64));
        assertTrue(InventoryPlanner.create(input).steps().isEmpty());
    }

    @Test void chestPlansConserveStacksAndStayInsideSingleOrDoubleChest() {
        for (int size : new int[]{27, 54}) {
            var input = new ArrayList<InventoryPlanner.Stack>(java.util.Collections.nCopies(size, null));
            input.set(0, stack("minecraft:cobblestone", "", 20, 64));
            input.set(size - 1, stack("minecraft:cobblestone", "", 50, 64));
            input.set(size - 2, stack("minecraft:andesite", "", 3, 64));
            var plan = InventoryPlanner.create(input, 0);
            assertConserved(input, plan);
            assertEquals("minecraft:andesite", plan.result().getFirst().sortKey());
            assertEquals(64, plan.result().get(1).count());
            assertEquals(6, plan.result().get(2).count());
            assertTrue(plan.steps().stream().allMatch(step -> step.click().inventorySlot() >= 0
                    && step.click().inventorySlot() < size));
            int group = 0;
            for (var step : plan.steps()) {
                assertTrue(++group <= 3, "Each operation must leave the cursor empty within three clicks");
                if (step.carriedAfter() == null) group = 0;
            }
            assertEquals(0, group);
            assertTrue(InventoryPlanner.create(plan.result(), 0).steps().isEmpty());
        }
    }

    private static InventoryPlanner.Stack stack(String id, String components, int count, int max) {
        return new InventoryPlanner.Stack(id, components, id, count, max);
    }

    private static List<InventoryPlanner.Stack> emptySlots() {
        var list = new ArrayList<InventoryPlanner.Stack>();
        for (int i = 0; i < InventoryPlanner.SLOT_COUNT; i++) list.add(null);
        return list;
    }

    private static int count(List<InventoryPlanner.Stack> stacks, String id, String components) {
        return stacks.stream().filter(s -> s != null && s.itemIdentity().equals(id) && s.components().equals(components))
                .mapToInt(InventoryPlanner.Stack::count).max().orElse(0);
    }

    private static int count(List<InventoryPlanner.Stack> stacks, String id, String components, int count) {
        return (int) stacks.stream().filter(s -> s != null && s.itemIdentity().equals(id)
                && s.components().equals(components) && s.count() == count).count();
    }

    private static int total(List<InventoryPlanner.Stack> stacks, String id, String components) {
        return stacks.stream().filter(s -> s != null && s.itemIdentity().equals(id) && s.components().equals(components))
                .mapToInt(InventoryPlanner.Stack::count).sum();
    }

    private static void assertConserved(List<InventoryPlanner.Stack> before, InventoryPlanner.Plan plan) {
        assertEquals(totals(before), totals(plan.result()));
        List<InventoryPlanner.Stack> state = new ArrayList<>(before);
        InventoryPlanner.Stack carried = null;
        for (var step : plan.steps()) {
            assertEquals(state, step.before());
            assertEquals(carried, step.carriedBefore());
            state = new ArrayList<>(step.after());
            carried = step.carriedAfter();
            assertEquals(totals(before), totalsWithCursor(state, carried));
        }
        assertNull(carried);
        assertEquals(plan.result(), state);
    }

    private static Map<String, Integer> totals(List<InventoryPlanner.Stack> stacks) {
        return totalsWithCursor(stacks, null);
    }

    private static Map<String, Integer> totalsWithCursor(List<InventoryPlanner.Stack> stacks,
                                                          InventoryPlanner.Stack carried) {
        var totals = new HashMap<String, Integer>();
        for (var stack : stacks) if (stack != null)
            totals.merge(stack.itemIdentity() + "/" + stack.components(), stack.count(), Integer::sum);
        if (carried != null) totals.merge(carried.itemIdentity() + "/" + carried.components(), carried.count(), Integer::sum);
        return totals;
    }
}
