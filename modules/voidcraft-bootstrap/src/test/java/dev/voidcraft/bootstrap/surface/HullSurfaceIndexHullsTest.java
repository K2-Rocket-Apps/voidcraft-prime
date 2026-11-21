package dev.voidcraft.bootstrap.surface;

import dev.voidcraft.bootstrap.scenario.EndeavourHull;
import dev.voidcraft.bootstrap.scenario.StrakeHull;
import dev.voidcraft.bootstrap.scenario.cosco.CoscoHull;
import dev.voidcraft.bootstrap.scenario.cosco.HullProfile;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #661 on the Endeavour, the Strake and the Tempest, on every build: bow, outboard tip and keel boxes cell for
 * cell against a brute-force reference, cold and read through, and a crushed cell exposing the one behind it with one
 * section read. The Cosco's run is {@code HullSurfaceIndexCapitalTest} ({@code capitalScenarioTest}).
 */
class HullSurfaceIndexHullsTest {

    @Test
    @DisplayName("the Endeavour: bow, tip and keel match the reference; a crush exposes the cell behind it")
    void endeavour() {
        SurfaceExercise.run(new SurfaceFixture("endeavour", EndeavourHull.blueprint().asSource()), 400);
    }

    @Test
    @DisplayName("the Strake: bow, tip and keel match the reference; a crush exposes the cell behind it")
    void strake() {
        SurfaceExercise.run(new SurfaceFixture("strake", StrakeHull.blueprint().asSource()), 400);
    }

    @Test
    @DisplayName("the Tempest: bow, tip and keel match the reference; a crush exposes the cell behind it")
    void tempest() {
        SurfaceExercise.run(new SurfaceFixture("tempest", new CoscoHull(HullProfile.TEMPEST)), 2_000);
    }
}
