package dev.voidcraft.domain.atmosphere;

import static dev.voidcraft.domain.atmosphere.CompartmentTestSupport.apply;
import static dev.voidcraft.domain.atmosphere.CompartmentTestSupport.converge;
import static dev.voidcraft.domain.atmosphere.CompartmentTestSupport.grid;
import static dev.voidcraft.domain.atmosphere.CompartmentTestSupport.write;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.atmosphere.CellState;
import dev.voidcraft.model.atmosphere.CompartmentAggregates;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.space.BlockCell;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * ADR-0032 D5 named the compartment's anchor cell plus volume as Issue #29's durable rebinding
 * key. Rebinding only works if the anchor is (a) genuinely a member of the compartment it names and
 * (b) reproduced by a rebuild from the same blocks, so both engines are held to both.
 */
class CompartmentAnchorContractTest {

    static Stream<org.junit.jupiter.params.provider.Arguments> engines() {
        return Stream.of(
                org.junit.jupiter.params.provider.Arguments.of(
                        "region-graph", supplier(RegionGraphEngine::new)),
                org.junit.jupiter.params.provider.Arguments.of(
                        "frontier-flood", supplier(FrontierFloodEngine::new)));
    }

    private static Function<CompartmentGrid, CompartmentEngine> supplier(
            java.util.function.Supplier<CompartmentEngine> factory) {
        return grid -> {
            CompartmentEngine engine = factory.get();
            engine.attach(grid);
            return engine;
        };
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("engines")
    @DisplayName("every published anchor resolves back to the compartment that published it")
    void anchorsAreMembersOfTheirOwnCompartment(
            String name, Function<CompartmentGrid, CompartmentEngine> factory) {
        CompartmentGrid grid = grid();
        CompartmentEngine engine = factory.apply(grid);
        apply(grid, CompartmentFixtures.hollowBox(
                new BlockCell(0, 0, 0), 7, 5, 5, CellState.SOLID), engine);
        // A dividing wall with a door in it: two rooms, so two anchors to check rather than one.
        for (int y = 1; y < 4; y++) {
            for (int z = 1; z < 4; z++) {
                write(grid, new BlockCell(3, y, z), CellState.SOLID, engine);
            }
        }
        write(grid, new BlockCell(3, 2, 2), CellState.DOOR_CLOSED, engine);

        CompartmentPublishedView view = converge(engine);
        assertEquals(2, view.compartments().size(), name + " should see two rooms");
        assertAnchorsResolve(view, name);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("engines")
    @DisplayName("a rebuild from the same blocks reproduces the same anchor for the same room")
    void anchorsSurviveARebuild(
            String name, Function<CompartmentGrid, CompartmentEngine> factory) {
        Map<BlockCell, Integer> first = anchorsByVolume(factory);
        Map<BlockCell, Integer> second = anchorsByVolume(factory);
        assertEquals(first, second,
                name + " must rebind by anchor after a reload, so the anchors have to match");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("engines")
    @DisplayName("a room that splits leaves each remnant an anchor of its own")
    void splitRemnantsEachCarryAnAnchor(
            String name, Function<CompartmentGrid, CompartmentEngine> factory) {
        CompartmentGrid grid = grid();
        CompartmentEngine engine = factory.apply(grid);
        apply(grid, CompartmentFixtures.hollowBox(
                new BlockCell(0, 0, 0), 9, 5, 5, CellState.SOLID), engine);
        assertEquals(1, converge(engine).compartments().size());

        for (int y = 1; y < 4; y++) {
            for (int z = 1; z < 4; z++) {
                write(grid, new BlockCell(4, y, z), CellState.SOLID, engine);
            }
        }
        CompartmentPublishedView split = converge(engine);
        assertEquals(2, split.compartments().size(), name + " should have split the room");
        assertAnchorsResolve(split, name);
        assertEquals(
                2,
                split.compartments().values().stream()
                        .map(CompartmentAggregates::anchorCell)
                        .distinct()
                        .count(),
                name + " must not give two remnants the same anchor");
    }

    private static Map<BlockCell, Integer> anchorsByVolume(
            Function<CompartmentGrid, CompartmentEngine> factory) {
        CompartmentGrid grid = grid();
        CompartmentEngine engine = factory.apply(grid);
        apply(grid, CompartmentFixtures.hollowBox(
                new BlockCell(-4, -4, -4), 8, 6, 6, CellState.SOLID), engine);
        for (int y = -3; y < 1; y++) {
            for (int z = -3; z < 1; z++) {
                write(grid, new BlockCell(-1, y, z), CellState.SOLID, engine);
            }
        }
        Map<BlockCell, Integer> byAnchor = new LinkedHashMap<>();
        converge(engine).compartments().values().forEach(aggregates ->
                byAnchor.put(aggregates.anchorCell(), aggregates.volumeCells()));
        assertTrue(byAnchor.size() >= 2, "the fixture is meant to produce more than one room");
        return byAnchor;
    }

    private static void assertAnchorsResolve(CompartmentPublishedView view, String name) {
        for (Map.Entry<CompartmentId, CompartmentAggregates> entry
                : view.compartments().entrySet()) {
            BlockCell anchor = entry.getValue().anchorCell();
            assertEquals(
                    java.util.Optional.of(entry.getKey()),
                    view.lookup().compartmentAt(anchor),
                    name + ": anchor " + anchor + " must belong to " + entry.getKey());
        }
    }
}
