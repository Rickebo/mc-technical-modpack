package dev.rickebo.autotool;

import java.lang.reflect.Method;

/** Resolves the optional Inventory Tools bridge atomically so partial older APIs never leak null methods. */
final class InventoryToolsAccess {
    private InventoryToolsAccess() { }

    static Access resolve(Class<?> type) throws ReflectiveOperationException {
        Object candidate = type.getField("INSTANCE").get(null);
        Method pause = type.getMethod("resetAutoSortObservation");
        Method busy = type.getMethod("isChestWorkflowActive");
        return new Access(candidate, pause, busy);
    }

    record Access(Object instance, Method pauseMethod, Method busyMethod) { }
}
