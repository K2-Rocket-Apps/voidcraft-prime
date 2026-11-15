package dev.voidcraft.bootstrap.defense;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.contract.hullfield.HullFieldEventProjection;
import dev.voidcraft.model.hullfield.StealthMode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** What an outsider is told of a hidden ship's hull-field events (ADR-0148 D5, D10). */
class HullFieldReplicationHookTest {

    @Test
    @DisplayName("an outsider sees a cloaked hit's ripple, and a camouflaged ship's fire exposure, and nothing else")
    void visibleThroughStealth() {
        for (HullFieldEventProjection.Kind kind : HullFieldEventProjection.Kind.values()) {
            assertEquals(kind == HullFieldEventProjection.Kind.CLOAKED_HIT,
                    HullFieldReplicationHook.visibleThroughStealth(kind, StealthMode.CLOAK), "cloak: " + kind);
            assertEquals(kind == HullFieldEventProjection.Kind.CLOAKED_HIT
                            || kind == HullFieldEventProjection.Kind.FIRE_EXPOSURE,
                    HullFieldReplicationHook.visibleThroughStealth(kind, StealthMode.CAMOUFLAGE),
                    "camouflage: " + kind);
        }
    }
}
