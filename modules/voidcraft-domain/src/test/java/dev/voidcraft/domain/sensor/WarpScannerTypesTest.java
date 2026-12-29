package dev.voidcraft.domain.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.DiscoveredComponent;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentOrigin;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentRevision;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** ADR-0186: the warp scanner, one component family (sensor/warp_scanner) in all five classes, five blocks. */
class WarpScannerTypesTest {

    private static final BlockCell CELL = new BlockCell(0, 9, 24);

    @Test
    void oneFamilyInAllFiveClasses() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        WarpScannerTypes.registerInto(catalog);
        assertEquals("sensor/warp_scanner", WarpScannerTypes.WARP_SCANNER.path());
        assertEquals(ComponentGrade.all(),
                catalog.find(WarpScannerTypes.WARP_SCANNER).orElseThrow().supportedGrades());
        assertTrue(catalog.find(WarpScannerTypes.WARP_SCANNER).orElseThrow().capabilities()
                .contains(WarpScannerTypes.CAPABILITY));
    }

    /** Five blocks, warp_scanner and its _light, _capital, _supercapital and _strategic variants, each its class. */
    @Test
    void fiveBlocksEachAuthorTheirClass() {
        ComponentDiscoveryCatalog catalog = new ComponentDiscoveryCatalog();
        WarpScannerTypes.registerDiscoveryInto(catalog);
        var variants = GradedBlocks.variantsOf(WarpScannerTypes.WARP_SCANNER_BLOCK, ComponentGrade.all());
        assertEquals(5, variants.size());
        for (var variant : variants.entrySet()) {
            ComponentDiscoveryCatalog.Entry entry = catalog.find(variant.getValue()).orElseThrow(
                    () -> new AssertionError(variant.getValue() + " has no rule"));
            assertEquals(WarpScannerTypes.WARP_SCANNER, entry.componentType());
            assertEquals(Set.of(InvalidationTopic.POWER_TOPOLOGY), entry.topics(), "a scanner is a power load");
            DiscoveredComponent found = entry.rule().discover(new BlockSample(CELL, variant.getValue(), true))
                    .orElseThrow();
            assertEquals(variant.getKey(), found.grade(), variant.getValue().toString());
            assertEquals(variant.getKey().freshHealth(), found.health());
            assertEquals(ComponentOperatingState.OPERATIONAL, found.operatingState());
        }
    }

    /**
     * A scanner reads only while it is whole enough, served and cool: below half its health it is damaged, destroyed
     * is destroyed, a scanner the last allocation did not serve is unpowered, and her own coils over their heat limit
     * drown out any field it could hear.
     */
    @Test
    void blindWhenDamagedUnpoweredDestroyedOrHot() {
        ComponentRecord whole = scanner(1, ComponentGrade.CAPITAL, ComponentOperatingState.OPERATIONAL, 250);
        assertEquals(WarpScannerTypes.Blindness.NONE, WarpScannerTypes.blindness(whole, true, false));
        assertEquals(WarpScannerTypes.Blindness.NONE, WarpScannerTypes.blindness(
                scanner(1, ComponentGrade.CAPITAL, ComponentOperatingState.DEGRADED, 125), true, false),
                "a scanner at half its health still reads");
        assertEquals(WarpScannerTypes.Blindness.DAMAGED, WarpScannerTypes.blindness(
                scanner(1, ComponentGrade.CAPITAL, ComponentOperatingState.DEGRADED, 124), true, false));
        assertEquals(WarpScannerTypes.Blindness.DAMAGED, WarpScannerTypes.blindness(
                scanner(1, ComponentGrade.CAPITAL, ComponentOperatingState.INOPERATIVE, 250), true, false));
        assertEquals(WarpScannerTypes.Blindness.DESTROYED, WarpScannerTypes.blindness(
                scanner(1, ComponentGrade.CAPITAL, ComponentOperatingState.DESTROYED, 0), true, false));
        assertEquals(WarpScannerTypes.Blindness.UNPOWERED, WarpScannerTypes.blindness(whole, false, false));
        assertEquals(WarpScannerTypes.Blindness.HOT, WarpScannerTypes.blindness(whole, true, true));
        assertEquals(WarpScannerTypes.Blindness.DESTROYED, WarpScannerTypes.blindness(
                scanner(1, ComponentGrade.CAPITAL, ComponentOperatingState.DESTROYED, 0), false, true),
                "the worst cause is named");
    }

    /** A ship with several scanners reads with the largest class that can read; a blind one is never chosen. */
    @Test
    void theScannerThatReadsIsTheLargestThatSees() {
        ComponentRecord light = scanner(2, ComponentGrade.LIGHT, ComponentOperatingState.OPERATIONAL, 60);
        ComponentRecord capital = scanner(3, ComponentGrade.CAPITAL, ComponentOperatingState.OPERATIONAL, 250);
        ComponentRecord deadStrategic = scanner(4, ComponentGrade.STRATEGIC, ComponentOperatingState.DESTROYED, 0);
        assertEquals(Optional.of(capital), WarpScannerTypes.reading(List.of(light, deadStrategic, capital),
                key -> true, false));
        assertEquals(Optional.of(light), WarpScannerTypes.reading(List.of(light, capital),
                key -> key.value() != 3, false), "the capital one is not served");
        assertEquals(Optional.empty(), WarpScannerTypes.reading(List.of(light, capital), key -> true, true));
        assertEquals(Optional.empty(), WarpScannerTypes.reading(List.of(), key -> true, false));
    }

    private static ComponentRecord scanner(long key, ComponentGrade grade, ComponentOperatingState state,
            int health) {
        return new ComponentRecord(new ComponentKey(key), new ShipKey(1), WarpScannerTypes.WARP_SCANNER,
                ComponentOrigin.EXPLICIT, new ComponentPlacement(CELL, new ModelVector(0, 1, 0)),
                new ComponentHealth(health, grade.maxHealth()), state, new ComponentRevision(1L), Optional.empty(),
                new TickStamp(1L), ComponentCause.EXPLICIT_MUTATION, grade);
    }
}
