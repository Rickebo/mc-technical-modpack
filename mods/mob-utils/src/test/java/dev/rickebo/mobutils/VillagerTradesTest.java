package dev.rickebo.mobutils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.Test;

class VillagerTradesTest {
    @Test
    void emeraldPriceUsesVanillaEnchantedBookFormulaAndCapsAtStackSize() {
        assertEquals(5, VillagerTrades.emeraldCost(1));
        assertEquals(14, VillagerTrades.emeraldCost(4));
        assertEquals(64, VillagerTrades.emeraldCost(255));
    }
}
