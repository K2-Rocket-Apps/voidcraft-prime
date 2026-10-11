package dev.voidcraft.model.presentation;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class MachineryProjectionBudgetTest {

    @Test
    void globalWorkIsBoundedAndRotatesAcrossShips() {
        Class<?> type = assertDoesNotThrow(() -> Class.forName(
                "dev.voidcraft.model.presentation.MachineryProjectionBudget"));
        Object budget = assertDoesNotThrow(() -> type.getConstructor().newInstance());
        List<ShipKey> ships = new ArrayList<>();
        for (int i = 1; i <= 9; i++) {
            ships.add(new ShipKey(i));
        }
        List<?> first = assertDoesNotThrow(() -> (List<?>) type.getMethod("select", List.class)
                .invoke(budget, ships));
        List<?> second = assertDoesNotThrow(() -> (List<?>) type.getMethod("select", List.class)
                .invoke(budget, ships));
        assertEquals(List.of(new ShipKey(1), new ShipKey(2), new ShipKey(3), new ShipKey(4)), first);
        assertEquals(List.of(new ShipKey(5), new ShipKey(6), new ShipKey(7), new ShipKey(8)), second);
        assertEquals(4, first.size());
    }
}
