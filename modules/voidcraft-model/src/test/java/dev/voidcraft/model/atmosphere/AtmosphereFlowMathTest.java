package dev.voidcraft.model.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AtmosphereFlowMathTest {

    private static final AtmosphereTuning TUNING = AtmosphereTuning.defaults();
    private static final CompartmentId A = new CompartmentId(1L);
    private static final CompartmentId B = new CompartmentId(2L);
    private static final CompartmentId C = new CompartmentId(3L);

    @Test
    @DisplayName("a closed network conserves both species to within floating-point rounding")
    void closedNetworkConserves() {
        Map<CompartmentId, CompartmentGasState> cells = new LinkedHashMap<>();
        cells.put(A, new CompartmentGasState(8, TUNING.nominalAtmosphere(8)));
        cells.put(B, new CompartmentGasState(12, CompartmentAtmosphere.VACUUM));
        List<CompartmentConnection> links = List.of(door(A, B, 1, true));

        double oxygenBefore = totalOxygen(cells);
        double inertBefore = totalInert(cells);
        for (int tick = 0; tick < 500; tick++) {
            AtmosphereFlowResult result = AtmosphereFlowMath.step(cells, links, 1.0, TUNING);
            cells = advance(cells, result);
            assertEquals(0.0, result.vacuumLoss().totalMoles(), "no vacuum side, no loss");
        }
        assertEquals(oxygenBefore, totalOxygen(cells), 1e-9);
        assertEquals(inertBefore, totalInert(cells), 1e-9);
    }

    @Test
    @DisplayName("two rooms joined by an open door equalize pressure, not amount")
    void openDoorEqualizesPressure() {
        Map<CompartmentId, CompartmentGasState> cells = new LinkedHashMap<>();
        cells.put(A, new CompartmentGasState(8, TUNING.nominalAtmosphere(8)));
        cells.put(B, new CompartmentGasState(24, CompartmentAtmosphere.VACUUM));
        List<CompartmentConnection> links = List.of(door(A, B, 4, true));

        for (int tick = 0; tick < 4_000; tick++) {
            cells = advance(cells, AtmosphereFlowMath.step(cells, links, 1.0, TUNING));
        }
        assertEquals(pressure(cells.get(A), TUNING), pressure(cells.get(B), TUNING), 1.0,
                "equal pressure is the equilibrium, not equal moles");
        assertTrue(cells.get(B).gas().totalMoles() > cells.get(A).gas().totalMoles(),
                "the larger room ends up holding three times the gas");
    }

    @Test
    @DisplayName("a closed door conducts nothing at all: a seal is not a slow leak")
    void closedDoorStopsFlow() {
        Map<CompartmentId, CompartmentGasState> cells = new LinkedHashMap<>();
        cells.put(A, new CompartmentGasState(8, TUNING.nominalAtmosphere(8)));
        cells.put(B, new CompartmentGasState(8, CompartmentAtmosphere.VACUUM));
        List<CompartmentConnection> links = List.of(door(A, B, 4, false));

        AtmosphereFlowResult result = AtmosphereFlowMath.step(cells, links, 1_000.0, TUNING);
        assertEquals(0, result.activeConnections());
        assertEquals(0.0, result.maxPressureChangePascals());
        assertTrue(result.next().isEmpty(), "an inert step publishes no changed compartment");
    }

    @Test
    @DisplayName("connection kinds have the ADR-0034 D2 ordering: door faster than breach faster than vent")
    void connectionKindsRankByConductance() {
        double door = ventedFractionAfterOneTick(ConnectionKind.DOOR);
        double breach = ventedFractionAfterOneTick(ConnectionKind.BREACH);
        double vent = ventedFractionAfterOneTick(ConnectionKind.VENT);
        assertTrue(door > breach, "an open door is the widest aperture");
        assertTrue(breach > vent, "a breach vents faster than authored ventilation");
        assertTrue(vent > 0.0, "a vent still conducts");
    }

    @Test
    @DisplayName("a breach to vacuum drains the room, accounts the loss, and stops at empty")
    void vacuumLossIsAccountedAndBounded() {
        Map<CompartmentId, CompartmentGasState> cells = new LinkedHashMap<>();
        cells.put(A, new CompartmentGasState(6, TUNING.nominalAtmosphere(6)));
        List<CompartmentConnection> links = List.of(vacuumBreach(A, 3));

        double before = totalMoles(cells);
        double lost = 0.0;
        for (int tick = 0; tick < 20_000; tick++) {
            AtmosphereFlowResult result = AtmosphereFlowMath.step(cells, links, 1.0, TUNING);
            lost += result.vacuumLoss().totalMoles();
            cells = advance(cells, result);
            assertTrue(cells.get(A).gas().totalMoles() >= 0.0, "amount never goes negative");
        }
        assertEquals(before, lost + totalMoles(cells), 1e-9, "every mole is either here or lost");
        assertTrue(pressure(cells.get(A), TUNING) < 1.0, "the room reaches space pressure");
    }

    @Test
    @DisplayName("vacuum loss carries the room's own mix, not a nominal one")
    void vacuumLossCarriesComposition() {
        Map<CompartmentId, CompartmentGasState> cells = new LinkedHashMap<>();
        cells.put(A, new CompartmentGasState(4, CompartmentAtmosphere.of(100.0, 0.8)));
        AtmosphereFlowResult result =
                AtmosphereFlowMath.step(cells, List.of(vacuumBreach(A, 2)), 1.0, TUNING);
        assertEquals(0.8, result.vacuumLoss().oxygenFraction(), 1e-9);
    }

    @Test
    @DisplayName("ADR-0034 D2: the discrete maximum principle survives an absurd aperture and step")
    void maximumPrincipleHoldsUnderExtremeConductance() {
        Map<CompartmentId, CompartmentGasState> cells = new LinkedHashMap<>();
        cells.put(A, new CompartmentGasState(1, TUNING.nominalAtmosphere(1)));
        cells.put(B, new CompartmentGasState(1, CompartmentAtmosphere.VACUUM));
        // A one-cubic-metre room with a ten-thousand-cell aperture, stepped a thousand ticks at
        // once: undamped explicit Euler would swing past equilibrium and diverge from here.
        List<CompartmentConnection> links = List.of(door(A, B, 10_000, true));

        double ceiling = pressure(cells.get(A), TUNING);
        for (int tick = 0; tick < 200; tick++) {
            cells = advance(cells, AtmosphereFlowMath.step(cells, links, 1_000.0, TUNING));
            for (CompartmentGasState state : cells.values()) {
                double pressure = pressure(state, TUNING);
                assertTrue(pressure >= 0.0, "pressure never goes negative, got " + pressure);
                assertTrue(pressure <= ceiling + 1e-6,
                        "pressure never exceeds the starting maximum, got " + pressure);
            }
        }
        assertEquals(pressure(cells.get(A), TUNING), pressure(cells.get(B), TUNING), 1e-6);
    }

    @Test
    @DisplayName("varying the timestep changes the path but never conservation or the equilibrium")
    void timestepVariationIsStable() {
        for (double step : new double[] {0.25, 1.0, 5.0, 60.0}) {
            Map<CompartmentId, CompartmentGasState> cells = new LinkedHashMap<>();
            cells.put(A, new CompartmentGasState(10, TUNING.nominalAtmosphere(10)));
            cells.put(B, new CompartmentGasState(30, CompartmentAtmosphere.VACUUM));
            List<CompartmentConnection> links = List.of(door(A, B, 2, true));
            double before = totalMoles(cells);
            for (int tick = 0; tick < (int) Math.ceil(20_000 / step); tick++) {
                cells = advance(cells, AtmosphereFlowMath.step(cells, links, step, TUNING));
            }
            assertEquals(before, totalMoles(cells), 1e-9, "step " + step + " conserves");
            assertEquals(
                    pressure(cells.get(A), TUNING),
                    pressure(cells.get(B), TUNING),
                    1.0,
                    "step " + step + " reaches the same equilibrium");
        }
    }

    @Test
    @DisplayName("a three-sided vent cluster conserves, and moves gas between all three rooms")
    void multiEndpointConnectionConserves() {
        Map<CompartmentId, CompartmentGasState> cells = new LinkedHashMap<>();
        cells.put(A, new CompartmentGasState(5, TUNING.nominalAtmosphere(5)));
        cells.put(B, new CompartmentGasState(5, CompartmentAtmosphere.VACUUM));
        cells.put(C, new CompartmentGasState(5, CompartmentAtmosphere.VACUUM));
        List<CompartmentConnection> links = List.of(new CompartmentConnection(
                new ConnectionId(9L), ConnectionKind.VENT, true, 2, cells(2), false,
                List.of(A, B, C), false));

        double before = totalMoles(cells);
        for (int tick = 0; tick < 60_000; tick++) {
            AtmosphereFlowResult result = AtmosphereFlowMath.step(cells, links, 1.0, TUNING);
            assertEquals(0.0, result.vacuumLoss().totalMoles());
            cells = advance(cells, result);
        }
        assertEquals(before, totalMoles(cells), 1e-9);
        assertEquals(before / 3.0, cells.get(B).gas().totalMoles(), 1e-3);
        assertEquals(before / 3.0, cells.get(C).gas().totalMoles(), 1e-3);
    }

    @Test
    @DisplayName("a connection at equilibrium sleeps rather than churning rounding error")
    void equilibratedConnectionsSleep() {
        Map<CompartmentId, CompartmentGasState> cells = new LinkedHashMap<>();
        cells.put(A, new CompartmentGasState(8, TUNING.nominalAtmosphere(8)));
        cells.put(B, new CompartmentGasState(8, TUNING.nominalAtmosphere(8)));
        AtmosphereFlowResult result =
                AtmosphereFlowMath.step(cells, List.of(door(A, B, 4, true)), 1.0, TUNING);
        assertEquals(0, result.activeConnections());
        assertTrue(result.next().isEmpty());
    }

    @Test
    @DisplayName("a difference just above the sleep threshold is still simulated")
    void aboveThresholdConnectionsRun() {
        double perCell = TUNING.nominalMolesPerCell();
        double bump = 2.0 * TUNING.equilibriumPressurePascals()
                / TUNING.molarPressurePerCubicMetre();
        Map<CompartmentId, CompartmentGasState> cells = new LinkedHashMap<>();
        cells.put(A, new CompartmentGasState(1, CompartmentAtmosphere.of(perCell + bump, 0.2)));
        cells.put(B, new CompartmentGasState(1, CompartmentAtmosphere.of(perCell, 0.2)));
        AtmosphereFlowResult result =
                AtmosphereFlowMath.step(cells, List.of(door(A, B, 4, true)), 1.0, TUNING);
        assertEquals(1, result.activeConnections());
        assertNotEquals(0.0, result.maxPressureChangePascals());
    }

    @Test
    @DisplayName("gas arriving in an empty room brings the source's composition with it")
    void flowCarriesComposition() {
        Map<CompartmentId, CompartmentGasState> cells = new LinkedHashMap<>();
        cells.put(A, new CompartmentGasState(4, CompartmentAtmosphere.of(200.0, 0.9)));
        cells.put(B, new CompartmentGasState(4, CompartmentAtmosphere.VACUUM));
        cells = advance(cells,
                AtmosphereFlowMath.step(cells, List.of(door(A, B, 1, true)), 1.0, TUNING));
        assertEquals(0.9, cells.get(B).gas().oxygenFraction(), 1e-9);
        assertEquals(0.9, cells.get(A).gas().oxygenFraction(), 1e-9);
    }

    @Test
    @DisplayName("a connection naming a compartment the caller did not supply is skipped, not thrown")
    void unknownEndpointsAreSkipped() {
        Map<CompartmentId, CompartmentGasState> cells = new LinkedHashMap<>();
        cells.put(A, new CompartmentGasState(4, TUNING.nominalAtmosphere(4)));
        AtmosphereFlowResult result = AtmosphereFlowMath.step(
                cells, List.of(door(A, B, 4, true)), 1.0, TUNING);
        assertEquals(0, result.activeConnections(),
                "a half-known connection conducts nothing rather than inventing a room");
        assertEquals(0.0, result.vacuumLoss().totalMoles());
    }

    @Test
    @DisplayName("randomized networks conserve, stay non-negative, and never exceed their maximum")
    void randomizedNetworksSatisfyEveryInvariant() {
        Random random = new Random(29L);
        for (int trial = 0; trial < 200; trial++) {
            int rooms = 2 + random.nextInt(7);
            Map<CompartmentId, CompartmentGasState> cells = new LinkedHashMap<>();
            for (int i = 1; i <= rooms; i++) {
                int volume = 1 + random.nextInt(64);
                double fill = random.nextDouble() * TUNING.nominalMolesPerCell() * volume;
                cells.put(
                        new CompartmentId(i),
                        new CompartmentGasState(
                                volume, CompartmentAtmosphere.of(fill, random.nextDouble())));
            }
            List<CompartmentConnection> links = new ArrayList<>();
            int linkCount = 1 + random.nextInt(rooms * 2);
            for (int link = 0; link < linkCount; link++) {
                ConnectionKind kind =
                        ConnectionKind.values()[random.nextInt(ConnectionKind.values().length)];
                boolean vacuum = random.nextInt(4) == 0;
                List<CompartmentId> endpoints = new ArrayList<>();
                int sides = vacuum ? 1 + random.nextInt(2) : 2 + random.nextInt(2);
                for (int side = 0; side < sides && side < rooms; side++) {
                    CompartmentId id = new CompartmentId(1 + random.nextInt(rooms));
                    if (!endpoints.contains(id)) {
                        endpoints.add(id);
                    }
                }
                if (endpoints.size() + (vacuum ? 1 : 0) < 2) {
                    continue;
                }
                int area = 1 + random.nextInt(2_000);
                links.add(new CompartmentConnection(
                        new ConnectionId(100L + link),
                        kind,
                        true,
                        area,
                        cells(area),
                        false,
                        endpoints,
                        vacuum));
            }

            double ceiling = 0.0;
            for (CompartmentGasState state : cells.values()) {
                ceiling = Math.max(ceiling, pressure(state, TUNING));
            }
            double budget = totalMoles(cells);
            double lost = 0.0;
            double step = 1.0 + random.nextInt(120);
            for (int tick = 0; tick < 40; tick++) {
                AtmosphereFlowResult result = AtmosphereFlowMath.step(cells, links, step, TUNING);
                lost += result.vacuumLoss().totalMoles();
                cells = advance(cells, result);
                for (CompartmentGasState state : cells.values()) {
                    assertTrue(state.gas().oxygenMoles() >= 0.0, "trial " + trial);
                    assertTrue(state.gas().inertMoles() >= 0.0, "trial " + trial);
                    assertTrue(pressure(state, TUNING) <= ceiling + 1e-6,
                            "trial " + trial + " exceeded its starting maximum");
                }
            }
            assertEquals(budget, lost + totalMoles(cells), 1e-6 * Math.max(1.0, budget),
                    "trial " + trial + " lost track of gas");
        }
    }

    @Test
    @DisplayName("the answer is a function of the conducting set, not of the caller's iteration order")
    void connectionOrderDoesNotChangeTheAnswer() {
        Random random = new Random(2_903L);
        for (int trial = 0; trial < 100; trial++) {
            Map<CompartmentId, CompartmentGasState> start = new LinkedHashMap<>();
            for (int i = 1; i <= 6; i++) {
                int volume = 1 + random.nextInt(32);
                start.put(
                        new CompartmentId(i),
                        new CompartmentGasState(
                                volume,
                                CompartmentAtmosphere.of(
                                        random.nextDouble() * TUNING.nominalMolesPerCell() * volume,
                                        random.nextDouble())));
            }
            List<CompartmentConnection> links = new ArrayList<>();
            for (int i = 1; i < 6; i++) {
                links.add(door(new CompartmentId(i), new CompartmentId(i + 1), 1 + i, true));
            }
            links.add(vacuumBreach(new CompartmentId(3), 2));
            links.add(new CompartmentConnection(
                    new ConnectionId(77L), ConnectionKind.VENT, true, 3,
                    cells(3), false,
                    List.of(new CompartmentId(1), new CompartmentId(4), new CompartmentId(6)),
                    false));

            AtmosphereFlowResult reference = AtmosphereFlowMath.step(start, links, 1.0, TUNING);
            for (int permutation = 0; permutation < 6; permutation++) {
                List<CompartmentConnection> shuffled = new ArrayList<>(links);
                java.util.Collections.shuffle(shuffled, new Random(trial * 31L + permutation));
                AtmosphereFlowResult other = AtmosphereFlowMath.step(start, shuffled, 1.0, TUNING);
                assertEquals(reference.next(), other.next(),
                        "trial " + trial + " permutation " + permutation);
                assertEquals(reference.vacuumLoss(), other.vacuumLoss());
                assertEquals(
                        reference.maxPressureChangePascals(), other.maxPressureChangePascals());
                assertEquals(reference.activeConnections(), other.activeConnections());
            }
        }
    }

    @Test
    @DisplayName("ADR-0034 D2: damping engages only on a one-cell room open on every face")
    void dampingEngagesOnlyAtTheSmallestRoom() {
        // scale_k leaves 1.0 only once the conductance row sum passes θ·V/(R·T·dt). A compartment
        // cannot have more aperture cells than boundary faces, so the worst case any hull can
        // present is a cube sheathed entirely in open door — and because faces grow as the square
        // while volume grows as the cube, only the very smallest room reaches it.
        //
        // This matters beyond curiosity: the row sum is taken over the connections handed in
        // rather than all of a compartment's apertures, and that distinction is observable only
        // where damping engages. Pinning the boundary in both directions means a later conductance
        // rebalance that moves it fails here rather than quietly changing what the subset rule
        // means.
        double share = worstCaseExchangeShare(1);
        assertTrue(share > TUNING.stabilityFactor(),
                "a 1 m³ closet with six open doors is the one case that damps, got " + share);

        for (int side : new int[] {2, 3, 5, 8, 16}) {
            double larger = worstCaseExchangeShare(side);
            assertTrue(larger <= TUNING.stabilityFactor(),
                    "a " + (side * side * side) + " m³ room sheathed entirely in open door reaches "
                            + larger + ", past θ=" + TUNING.stabilityFactor());
        }

        // Cubes are not the only shape. A 1xN column has 4N+2 faces against N of volume, so its
        // share falls as N grows too: the closet is the unique solution, not merely the smallest
        // case anyone thought to check.
        for (int length = 2; length <= 64; length++) {
            double column = TUNING.molarPressurePerCubicMetre()
                    * TUNING.doorConductance() * (4 * length + 2) / length;
            assertTrue(column <= TUNING.stabilityFactor(),
                    "a 1x1x" + length + " column sheathed in open door reaches " + column);
        }

        // And only a door reaches it at all: the other two kinds conduct too little per cell for
        // six faces to be enough, so a breached or vented closet runs undamped.
        for (ConnectionKind kind : new ConnectionKind[] {
                ConnectionKind.BREACH, ConnectionKind.VENT}) {
            double closet = TUNING.molarPressurePerCubicMetre()
                    * TUNING.conductancePerCell(kind) * 6;
            assertTrue(closet <= TUNING.stabilityFactor(),
                    "a one-cell " + kind + " closet reaches " + closet);
        }
    }

    /** The exchange share of a cube whose every boundary face is a cell of open door. */
    private static double worstCaseExchangeShare(int side) {
        int volume = side * side * side;
        int boundaryFaces = 6 * side * side;
        return TUNING.molarPressurePerCubicMetre()
                * TUNING.doorConductance() * boundaryFaces / volume;
    }

    @Test
    @DisplayName("a non-positive or non-finite step is refused rather than silently doing nothing")
    void invalidStepsAreRefused() {
        Map<CompartmentId, CompartmentGasState> cells =
                Map.of(A, new CompartmentGasState(4, TUNING.nominalAtmosphere(4)));
        List<CompartmentConnection> links = List.of(vacuumBreach(A, 1));
        assertThrows(IllegalArgumentException.class,
                () -> AtmosphereFlowMath.step(cells, links, 0.0, TUNING));
        assertThrows(IllegalArgumentException.class,
                () -> AtmosphereFlowMath.step(cells, links, -1.0, TUNING));
        assertThrows(IllegalArgumentException.class,
                () -> AtmosphereFlowMath.step(cells, links, Double.NaN, TUNING));
    }

    // ------------------------------------------------------------------ helpers

    private static double ventedFractionAfterOneTick(ConnectionKind kind) {
        Map<CompartmentId, CompartmentGasState> cells =
                Map.of(A, new CompartmentGasState(64, TUNING.nominalAtmosphere(64)));
        CompartmentConnection link = new CompartmentConnection(
                new ConnectionId(1L), kind, true, 1, cells(1), false, List.of(A), true);
        AtmosphereFlowResult result = AtmosphereFlowMath.step(cells, List.of(link), 1.0, TUNING);
        return result.vacuumLoss().totalMoles();
    }

    private static CompartmentConnection door(
            CompartmentId left, CompartmentId right, int area, boolean open) {
        return new CompartmentConnection(
                new ConnectionId(left.value() * 100 + right.value()),
                ConnectionKind.DOOR,
                open,
                area,
                cells(area),
                false,
                List.of(left, right),
                false);
    }

    private static CompartmentConnection vacuumBreach(CompartmentId room, int area) {
        return new CompartmentConnection(
                new ConnectionId(500L + room.value()),
                ConnectionKind.BREACH,
                true,
                area,
                cells(area),
                false,
                List.of(room),
                true);
    }

    private static List<BlockCell> cells(int area) {
        List<BlockCell> cells = new ArrayList<>(Math.max(0, area));
        for (int index = 0; index < area; index++) {
            cells.add(new BlockCell(index, 0, 0));
        }
        return cells;
    }

    private static Map<CompartmentId, CompartmentGasState> advance(
            Map<CompartmentId, CompartmentGasState> cells, AtmosphereFlowResult result) {
        Map<CompartmentId, CompartmentGasState> next = new LinkedHashMap<>(cells);
        result.next().forEach((id, gas) ->
                next.put(id, new CompartmentGasState(cells.get(id).volumeCells(), gas)));
        return next;
    }

    private static double pressure(CompartmentGasState state, AtmosphereTuning tuning) {
        return state.gas().pressurePascals(state.volumeCells(), tuning);
    }

    private static double totalMoles(Map<CompartmentId, CompartmentGasState> cells) {
        return totalOxygen(cells) + totalInert(cells);
    }

    private static double totalOxygen(Map<CompartmentId, CompartmentGasState> cells) {
        double total = 0.0;
        for (CompartmentGasState state : cells.values()) {
            total += state.gas().oxygenMoles();
        }
        return total;
    }

    private static double totalInert(Map<CompartmentId, CompartmentGasState> cells) {
        double total = 0.0;
        for (CompartmentGasState state : cells.values()) {
            total += state.gas().inertMoles();
        }
        return total;
    }
}
