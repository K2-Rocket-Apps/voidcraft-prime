package dev.voidcraft.model.environment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ENV-F5: heat moves into rooms through their boundaries and between rooms through open doors, bounded. */
class CompartmentHeatTest {

    private static final CompartmentHeat.Room HALL = new CompartmentHeat.Room(1, 1_000, 500, false);
    private static final CompartmentHeat.Room CLOSET = new CompartmentHeat.Room(2, 8, 24, false);

    @Test
    @DisplayName("a room with more wall per volume heats faster; an open door shares it; a breach is exposed")
    void conduction() {
        CompartmentHeat shut = new CompartmentHeat();
        for (int second = 0; second < 20; second++) {
            shut.step(List.of(HALL, CLOSET), List.of(), 20.0, 120.0, 1.0, 25.0);
        }
        assertTrue(shut.celsius(2) > shut.celsius(1) + 10.0, shut.celsius(1) + " " + shut.celsius(2));
        assertEquals(shut.celsius(2), shut.hottest(), 1.0e-9);
        double hallAlone = shut.celsius(1);

        CompartmentHeat open = new CompartmentHeat();
        for (int second = 0; second < 20; second++) {
            open.step(List.of(HALL, CLOSET), List.of(new CompartmentHeat.Door(1, 2)), 20.0, 120.0, 1.0, 25.0);
        }
        assertTrue(open.celsius(1) > hallAlone, "the hall takes heat from the closet");
        assertTrue(open.celsius(2) < shut.celsius(2));

        CompartmentHeat breached = new CompartmentHeat();
        breached.step(List.of(new CompartmentHeat.Room(1, 1_000, 500, true)), List.of(), 20.0, 120.0, 1.0, 25.0);
        CompartmentHeat sealed = new CompartmentHeat();
        sealed.step(List.of(HALL), List.of(), 20.0, 120.0, 1.0, 25.0);
        assertTrue(breached.celsius(1) > sealed.celsius(1));
    }

    @Test
    @DisplayName("only the largest rooms are kept, and a room that is gone is forgotten")
    void bounded() {
        CompartmentHeat heat = new CompartmentHeat();
        List<CompartmentHeat.Room> many = new ArrayList<>();
        for (int i = 1; i <= 200; i++) {
            many.add(new CompartmentHeat.Room(i, i, 6, false));
        }
        heat.step(many, List.of(), 20.0, 50.0, 1.0, 25.0);
        assertEquals(CompartmentHeat.MAX_ROOMS, heat.size());
        heat.step(List.of(HALL), List.of(), 20.0, 50.0, 1.0, 25.0);
        assertEquals(1, heat.size());
    }
}
