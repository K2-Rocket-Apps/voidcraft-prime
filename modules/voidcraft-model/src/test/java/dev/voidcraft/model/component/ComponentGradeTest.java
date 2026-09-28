package dev.voidcraft.model.component;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #271's class enum: its stable wire codes, its health, and the one scaling rule it owns. */
class ComponentGradeTest {

    @Test
    @DisplayName("the wire codes are pinned: STANDARD 0, LIGHT 1, CAPITAL 2, and nothing else decodes")
    void wireCodesArePinned() {
        assertEquals(0, ComponentGrade.STANDARD.wireCode());
        assertEquals(1, ComponentGrade.LIGHT.wireCode());
        assertEquals(2, ComponentGrade.CAPITAL.wireCode());
        for (ComponentGrade grade : ComponentGrade.values()) {
            assertEquals(Optional.of(grade), ComponentGrade.fromWireCode(grade.wireCode()));
        }
        for (int code : new int[] {-1, 3, 4, 127, 255, Integer.MAX_VALUE}) {
            assertEquals(Optional.empty(), ComponentGrade.fromWireCode(code), "code " + code);
        }
    }

    @Test
    @DisplayName("standard health is the 100/100 every component had; light 60, capital 250")
    void freshHealthPerClass() {
        assertEquals(new ComponentHealth(100, 100), ComponentGrade.STANDARD.freshHealth());
        assertEquals(new ComponentHealth(60, 60), ComponentGrade.LIGHT.freshHealth());
        assertEquals(new ComponentHealth(250, 250), ComponentGrade.CAPITAL.freshHealth());
    }

    @Test
    @DisplayName("block-id words are the lower-case class names")
    void blockSuffixes() {
        assertEquals("light", ComponentGrade.LIGHT.id());
        assertEquals("standard", ComponentGrade.STANDARD.id());
        assertEquals("capital", ComponentGrade.CAPITAL.id());
    }

    @Test
    @DisplayName("the grade sets a descriptor chooses from are immutable and hold what they say")
    void gradeSets() {
        assertEquals(Set.of(ComponentGrade.STANDARD), ComponentGrade.standardOnly());
        assertEquals(EnumSet.allOf(ComponentGrade.class), ComponentGrade.all());
        assertEquals(Set.of(ComponentGrade.STANDARD, ComponentGrade.CAPITAL), ComponentGrade.standardAndCapital());
        assertThrows(UnsupportedOperationException.class, () -> ComponentGrade.all().clear());
    }

    @Test
    @DisplayName("a record built the way records were built before classes is STANDARD; a null class is refused")
    void recordsThatPredateClassesAreStandard() {
        ShipKey ship = new ShipKey(1L);
        ComponentPlacement placement = new ComponentPlacement(
                new BlockCell(0, 0, 0), new ModelVector(1, 0, 0));
        ComponentRecord legacy = new ComponentRecord(new ComponentKey(1L), ship,
                new ComponentTypeId("voidcraft", "test/probe"), ComponentOrigin.EXPLICIT, placement,
                new ComponentHealth(10, 10), ComponentOperatingState.OPERATIONAL, new ComponentRevision(1L),
                Optional.empty(), new TickStamp(0L), ComponentCause.FIXTURE);
        assertEquals(ComponentGrade.STANDARD, legacy.grade());
        ComponentRecord explicit = new ComponentRecord(legacy.key(), ship, legacy.typeId(), legacy.origin(),
                placement, legacy.health(), legacy.operatingState(), legacy.revision(), legacy.extension(),
                legacy.changedAt(), legacy.lastCause(), ComponentGrade.STANDARD);
        assertEquals(legacy, explicit);
        ComponentRecord capital = new ComponentRecord(legacy.key(), ship, legacy.typeId(), legacy.origin(),
                placement, legacy.health(), legacy.operatingState(), legacy.revision(), legacy.extension(),
                legacy.changedAt(), legacy.lastCause(), ComponentGrade.CAPITAL);
        assertTrue(!capital.equals(legacy), "the class is part of a record's value");
        assertThrows(NullPointerException.class, () -> new ComponentRecord(legacy.key(), ship, legacy.typeId(),
                legacy.origin(), placement, legacy.health(), legacy.operatingState(), legacy.revision(),
                legacy.extension(), legacy.changedAt(), legacy.lastCause(), null));
    }

    @Test
    @DisplayName("scaling rounds to the nearest integer and never drops below its floor")
    void scaleRoundsAndFloors() {
        assertEquals(2, ComponentGrade.scale(4, 500, 1));
        assertEquals(6, ComponentGrade.scale(4, 1500, 1));
        assertEquals(1, ComponentGrade.scale(1, 500, 1), "half a round is still a round");
        assertEquals(12, ComponentGrade.scale(24, 500, 1));
        assertEquals(96, ComponentGrade.scale(24, 4000, 1));
        assertEquals(1920, ComponentGrade.scale(3200, 600, 1));
        assertEquals(0, ComponentGrade.scale(0, 3000, 0));
        assertThrows(IllegalArgumentException.class, () -> ComponentGrade.scale(1, -1, 0));
        assertTrue(ComponentGrade.scale(Integer.MAX_VALUE / 2, 1000, 0) > 0);
    }
}
