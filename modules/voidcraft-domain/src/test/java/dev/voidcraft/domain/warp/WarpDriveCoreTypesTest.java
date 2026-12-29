package dev.voidcraft.domain.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.DiscoveredComponent;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentGrade;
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
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.topology.InvalidationTopic;
import dev.voidcraft.model.warp.Warp;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** ADR-0185: the Transwarp and Riptide drive cores, one component family each, in all five classes. */
class WarpDriveCoreTypesTest {

    private static final BlockCell CELL = new BlockCell(12, 6, -12);

    @Test
    void bothFamiliesComeInAllFiveClasses() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        WarpDriveCoreTypes.registerInto(catalog);
        for (ComponentTypeId type : new ComponentTypeId[] {WarpDriveCoreTypes.TRANSWARP_CORE,
            WarpDriveCoreTypes.RIPTIDE_CORE}) {
            assertEquals(ComponentGrade.all(), catalog.find(type).orElseThrow().supportedGrades(), type.toString());
        }
        assertTrue(catalog.find(WarpDriveCoreTypes.TRANSWARP_CORE).orElseThrow().capabilities()
                .contains(WarpDriveCoreTypes.TRANSWARP_CAPABILITY));
        assertTrue(catalog.find(WarpDriveCoreTypes.RIPTIDE_CORE).orElseThrow().capabilities()
                .contains(WarpDriveCoreTypes.RIPTIDE_CAPABILITY));
    }

    @Test
    void discoveryAuthorsOneComponentPerBlockAndClass() {
        ComponentDiscoveryCatalog catalog = new ComponentDiscoveryCatalog();
        WarpDriveCoreTypes.registerDiscoveryInto(catalog);
        check(catalog, WarpDriveCoreTypes.TRANSWARP_CORE_BLOCK, WarpDriveCoreTypes.TRANSWARP_CORE);
        check(catalog, WarpDriveCoreTypes.RIPTIDE_CORE_BLOCK, WarpDriveCoreTypes.RIPTIDE_CORE);
    }

    private static void check(ComponentDiscoveryCatalog catalog, BlockTypeId standard, ComponentTypeId type) {
        for (var variant : GradedBlocks.variantsOf(standard, ComponentGrade.all()).entrySet()) {
            ComponentDiscoveryCatalog.Entry entry = catalog.find(variant.getValue()).orElseThrow(
                    () -> new AssertionError(variant.getValue() + " has no rule"));
            assertEquals(type, entry.componentType());
            assertEquals(Set.of(InvalidationTopic.POWER_TOPOLOGY), entry.topics(), "a core is a power load");
            DiscoveredComponent found = entry.rule().discover(new BlockSample(CELL, variant.getValue(), true))
                    .orElseThrow();
            assertEquals(type, found.typeId());
            assertEquals(variant.getKey(), found.grade(), variant.getValue().toString());
            assertEquals(CELL, found.placement().cell());
            assertEquals(ComponentOperatingState.OPERATIONAL, found.operatingState());
        }
    }

    @Test
    void kindOfNamesTheDrive() {
        assertEquals(Optional.of(Warp.Kind.TRANSWARP), WarpDriveCoreTypes.kindOf(record(
                WarpDriveCoreTypes.TRANSWARP_CORE, ComponentOperatingState.OPERATIONAL, 10)));
        assertEquals(Optional.of(Warp.Kind.RIPTIDE), WarpDriveCoreTypes.kindOf(record(
                WarpDriveCoreTypes.RIPTIDE_CORE, ComponentOperatingState.OPERATIONAL, 10)));
        assertEquals(Optional.empty(), WarpDriveCoreTypes.kindOf(record(
                WarpCoilTypes.COIL, ComponentOperatingState.OPERATIONAL, 10)));
    }

    /** A core works when it is operational and whole; a hit on it, or its loss, takes its drive away. */
    @Test
    void onlyAWholeOperationalCoreWorks() {
        assertTrue(WarpDriveCoreTypes.works(record(WarpDriveCoreTypes.RIPTIDE_CORE,
                ComponentOperatingState.OPERATIONAL, 10)));
        assertFalse(WarpDriveCoreTypes.works(record(WarpDriveCoreTypes.RIPTIDE_CORE,
                ComponentOperatingState.DEGRADED, 6)));
        assertFalse(WarpDriveCoreTypes.works(record(WarpDriveCoreTypes.RIPTIDE_CORE,
                ComponentOperatingState.DESTROYED, 0)));
        assertFalse(WarpDriveCoreTypes.works(record(WarpCoilTypes.COIL, ComponentOperatingState.OPERATIONAL, 10)),
                "a coil is not a core");
    }

    /** A ship with two Riptide cores flies by the larger one that works; a broken one is never chosen. */
    @Test
    void theCoreADriveGoesByIsTheLargestThatWorks() {
        ComponentRecord light = graded(2, ComponentGrade.LIGHT, ComponentOperatingState.OPERATIONAL, false);
        ComponentRecord capital = graded(3, ComponentGrade.CAPITAL, ComponentOperatingState.OPERATIONAL, false);
        ComponentRecord brokenStrategic = graded(4, ComponentGrade.STRATEGIC, ComponentOperatingState.DEGRADED, true);
        assertEquals(Optional.of(capital), WarpDriveCoreTypes.working(java.util.List.of(light, brokenStrategic,
                capital)));
        assertEquals(Optional.empty(), WarpDriveCoreTypes.working(java.util.List.of(brokenStrategic)));
        assertEquals(Optional.empty(), WarpDriveCoreTypes.working(java.util.List.of()));
        ComponentRecord otherLight = graded(1, ComponentGrade.LIGHT, ComponentOperatingState.OPERATIONAL, false);
        assertEquals(Optional.of(otherLight), WarpDriveCoreTypes.working(java.util.List.of(light, otherLight)),
                "between equals, the lowest key, so the answer never depends on the order she was read in");
    }

    private static ComponentRecord graded(long key, ComponentGrade grade, ComponentOperatingState state,
            boolean hurt) {
        int max = grade.maxHealth();
        return new ComponentRecord(new ComponentKey(key), new ShipKey(1), WarpDriveCoreTypes.RIPTIDE_CORE,
                ComponentOrigin.EXPLICIT, new ComponentPlacement(CELL, new ModelVector(0, 1, 0)),
                new ComponentHealth(hurt ? max / 2 : max, max), state, new ComponentRevision(1L), Optional.empty(),
                new TickStamp(1L), ComponentCause.EXPLICIT_MUTATION, grade);
    }

    private static ComponentRecord record(ComponentTypeId type, ComponentOperatingState state, int health) {
        return new ComponentRecord(new ComponentKey(5), new ShipKey(1), type, ComponentOrigin.EXPLICIT,
                new ComponentPlacement(CELL, new ModelVector(0, 1, 0)), new ComponentHealth(health, 10), state,
                new ComponentRevision(1L), Optional.empty(), new TickStamp(1L), ComponentCause.EXPLICIT_MUTATION);
    }
}
