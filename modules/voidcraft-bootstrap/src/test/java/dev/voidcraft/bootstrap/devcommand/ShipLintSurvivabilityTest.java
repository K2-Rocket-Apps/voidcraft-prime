package dev.voidcraft.bootstrap.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.application.devcommand.ShipLintFinding;
import dev.voidcraft.application.devcommand.ShipLintSeverity;
import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.atmosphere.CompartmentAggregates;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentOrigin;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentRevision;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ShipLintSurvivabilityTest {

    private static final ShipKey SHIP = new ShipKey(1);
    private static final CompartmentId ROOM = new CompartmentId(1);
    private static final CompartmentId SECOND_ROOM = new CompartmentId(2);
    private static final BlockCell FIRST = new BlockCell(2, 2, 2);
    private static final BlockCell SECOND = new BlockCell(5, 2, 2);
    private static final BlockRegion EXTENT = BlockRegion.between(
            new BlockCell(0, 0, 0), new BlockCell(10, 10, 10));

    @Test
    void allReactorsInOneRoomFailAtReactorCell() {
        ComponentRecord first = record(1, PowerTypes.GENERATOR, FIRST);
        ComponentRecord second = record(2, PowerTypes.GENERATOR, SECOND);
        CompartmentPublishedView view = view(Map.of(
                FIRST.offset(1, 0, 0), ROOM,
                SECOND.offset(1, 0, 0), ROOM));

        ShipLintFinding finding = ShipLintSurvivability.check(view,
                List.of(first, second), Set.of(first.key(), second.key()),
                Optional.of(EXTENT)).stream()
                .filter(f -> f.code().equals("survivability.reactors_one_room"))
                .findFirst().orElseThrow();

        assertEquals(ShipLintSeverity.FAIL, finding.severity());
        assertEquals(FIRST, finding.cell().orElseThrow());
    }

    @Test
    void allLifeSupportInOneRoomFailsAtUnitCell() {
        ComponentRecord first = record(1, AtmosphereTypes.LIFE_SUPPORT, FIRST);
        ComponentRecord second = record(2, AtmosphereTypes.LIFE_SUPPORT, SECOND);
        CompartmentPublishedView view = view(Map.of(
                FIRST.offset(1, 0, 0), ROOM,
                SECOND.offset(1, 0, 0), ROOM));

        ShipLintFinding finding = ShipLintSurvivability.check(view,
                List.of(first, second), Set.of(), Optional.of(EXTENT)).stream()
                .filter(f -> f.code().equals("survivability.life_support_one_room"))
                .findFirst().orElseThrow();

        assertEquals(ShipLintSeverity.FAIL, finding.severity());
        assertEquals(FIRST, finding.cell().orElseThrow());
    }

    @Test
    void separatedGeneratorsAndLifeSupportPassDistributionChecks() {
        ComponentRecord first = record(1, PowerTypes.GENERATOR, FIRST);
        ComponentRecord second = record(2, PowerTypes.GENERATOR, SECOND);
        CompartmentPublishedView view = view(Map.of(
                FIRST.offset(1, 0, 0), ROOM,
                SECOND.offset(1, 0, 0), SECOND_ROOM));

        List<ShipLintFinding> findings = ShipLintSurvivability.check(view,
                List.of(first, second), Set.of(first.key(), second.key()),
                Optional.of(EXTENT));

        assertTrue(findings.stream().anyMatch(f -> f.code().equals("survivability.reactors_distributed")
                && f.severity() == ShipLintSeverity.PASS));
        assertTrue(findings.stream().anyMatch(f -> f.code().equals("survivability.generators_distributed")
                && f.severity() == ShipLintSeverity.PASS));
    }

    @Test
    void allCriticalComponentsOnOuterFaceFailAtFirstCell() {
        BlockCell firstCell = new BlockCell(0, 2, 2);
        BlockCell secondCell = new BlockCell(10, 2, 2);
        ComponentRecord first = record(1, PowerTypes.GENERATOR, firstCell);
        ComponentRecord second = record(2, AtmosphereTypes.LIFE_SUPPORT, secondCell);
        CompartmentPublishedView view = view(Map.of(
                firstCell.offset(1, 0, 0), ROOM,
                secondCell.offset(-1, 0, 0), SECOND_ROOM));

        ShipLintFinding finding = ShipLintSurvivability.check(view,
                List.of(first, second), Set.of(first.key()), Optional.of(EXTENT)).stream()
                .filter(f -> f.code().equals("survivability.outer_hull_cluster"))
                .findFirst().orElseThrow();

        assertEquals(ShipLintSeverity.FAIL, finding.severity());
        assertEquals(firstCell, finding.cell().orElseThrow());
    }

    @Test
    void interiorOfBoundingBoxDoesNotProveProtectionFromAnOuterRecess() {
        ComponentRecord first = record(1, PowerTypes.GENERATOR, FIRST);
        ComponentRecord second = record(2, AtmosphereTypes.LIFE_SUPPORT, SECOND);
        CompartmentPublishedView view = view(Map.of(
                FIRST.offset(1, 0, 0), ROOM,
                SECOND.offset(1, 0, 0), SECOND_ROOM));

        ShipLintFinding finding = ShipLintSurvivability.check(view,
                List.of(first, second), Set.of(first.key()), Optional.of(EXTENT)).stream()
                .filter(f -> f.code().equals("survivability.hull_depth_unproven"))
                .findFirst().orElseThrow();

        assertEquals(ShipLintSeverity.WARN, finding.severity());
    }

    @Test
    void criticalUnitOutsideTheShipExtentFailsAtItsCell() {
        BlockCell outside = new BlockCell(11, 2, 2);
        ComponentRecord first = record(1, PowerTypes.GENERATOR, outside);
        ComponentRecord second = record(2, AtmosphereTypes.LIFE_SUPPORT, SECOND);
        CompartmentPublishedView view = view(Map.of(
                outside.offset(-1, 0, 0), ROOM,
                SECOND.offset(1, 0, 0), SECOND_ROOM));

        ShipLintFinding finding = ShipLintSurvivability.check(view,
                List.of(first, second), Set.of(first.key()), Optional.of(EXTENT)).stream()
                .filter(f -> f.code().equals("survivability.outside_extent"))
                .findFirst().orElseThrow();

        assertEquals(ShipLintSeverity.FAIL, finding.severity());
        assertEquals(outside, finding.cell().orElseThrow());
    }

    @Test
    void singleCriticalUnitOutsideTheShipExtentStillFails() {
        BlockCell outside = new BlockCell(11, 2, 2);
        ComponentRecord only = record(1, PowerTypes.GENERATOR, outside);
        CompartmentPublishedView view = view(Map.of(
                outside.offset(-1, 0, 0), ROOM));

        ShipLintFinding finding = ShipLintSurvivability.check(view,
                List.of(only), Set.of(only.key()), Optional.of(EXTENT)).stream()
                .filter(f -> f.code().equals("survivability.outside_extent"))
                .findFirst().orElseThrow();

        assertEquals(ShipLintSeverity.FAIL, finding.severity());
        assertEquals(outside, finding.cell().orElseThrow());
    }

    @Test
    void fixtureWithoutInteriorWarnsInsteadOfFailingDistribution() {
        ComponentRecord reactor = record(1, PowerTypes.GENERATOR, FIRST);

        List<ShipLintFinding> findings = ShipLintSurvivability.check(
                CompartmentPublishedView.empty(SHIP, 1), List.of(reactor),
                Set.of(reactor.key()), Optional.of(EXTENT));

        assertTrue(findings.stream().anyMatch(f -> f.code().equals("survivability.no_interior")
                && f.severity() == ShipLintSeverity.WARN));
        assertTrue(findings.stream().noneMatch(f -> f.severity() == ShipLintSeverity.FAIL));
    }

    private static CompartmentPublishedView view(Map<BlockCell, CompartmentId> members) {
        return new CompartmentPublishedView(SHIP, 1, true, false, Map.of(
                ROOM, new CompartmentAggregates(20, 40, false, new BlockCell(3, 2, 2)),
                SECOND_ROOM, new CompartmentAggregates(20, 40, false, new BlockCell(6, 2, 2))),
                Map.of(), cell -> Optional.ofNullable(members.get(cell)));
    }

    private static ComponentRecord record(long key, ComponentTypeId type, BlockCell cell) {
        return new ComponentRecord(new ComponentKey(key), SHIP, type,
                ComponentOrigin.PHYSICAL,
                new ComponentPlacement(cell, new ModelVector(0, 0, 1)),
                new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                new ComponentRevision(1), Optional.empty(), new TickStamp(1),
                ComponentCause.DISCOVERY);
    }
}
