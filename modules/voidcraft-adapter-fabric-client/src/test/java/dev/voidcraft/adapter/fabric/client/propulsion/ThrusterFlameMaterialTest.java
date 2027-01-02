package dev.voidcraft.adapter.fabric.client.propulsion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.propulsion.ThrusterPlumeGeometry;
import dev.voidcraft.model.propulsion.ActuatorClass;
import dev.voidcraft.model.propulsion.ThrusterPlumeStyle;
import java.util.List;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

class ThrusterFlameMaterialTest {

    @Test
    void impairedWarningStaysDistinctFromEveryHealthyNozzlePalette() {
        for (var palette : ThrusterPlumeStyle.Palette.values()) {
            for (var layer : List.of(ThrusterPlumeGeometry.Layer.GLOW,
                    ThrusterPlumeGeometry.Layer.CORE, ThrusterPlumeGeometry.Layer.NOZZLE)) {
                var healthy = new ThrusterPlumeGeometry.Quad(layer, ActuatorClass.MAIN_ENGINE, false, 1,
                        new Vector3d(), new Vector3d(), new Vector3d(), new Vector3d(), 1, 1, 1, 1, palette);
                var impaired = new ThrusterPlumeGeometry.Quad(layer, ActuatorClass.MAIN_ENGINE, true, 1,
                        new Vector3d(), new Vector3d(), new Vector3d(), new Vector3d(), 1, 1, 1, 1, palette);
                assertTrue(ThrusterFlameMaterial.color(healthy) != ThrusterFlameMaterial.color(impaired),
                        palette + " must not hide the authoritative impaired warning on " + layer);
            }
        }
    }

    @Test
    void overlappingBodiesDrawFarToNearIndependentlyOfEmissionOrder() {
        var near = atDepth(2, ThrusterPlumeGeometry.Layer.GLOW);
        var far = atDepth(10, ThrusterPlumeGeometry.Layer.HALO);
        var core = atDepth(6, ThrusterPlumeGeometry.Layer.CORE);
        var forward = new Vector3d(0, 0, 1);
        assertEquals(List.of(far, near),
                ThrusterFlameMaterial.sortedBody(List.of(near, core, far), forward));
        assertEquals(List.of(far, near),
                ThrusterFlameMaterial.sortedBody(List.of(far, near, core), forward));
        assertEquals(List.of(near, far),
                ThrusterFlameMaterial.sortedBody(List.of(far, near), forward.negate()));
    }

    private static ThrusterPlumeGeometry.Quad atDepth(double z, ThrusterPlumeGeometry.Layer layer) {
        return new ThrusterPlumeGeometry.Quad(layer, ActuatorClass.MAIN_ENGINE, false, 1,
                new Vector3d(-1, -1, z), new Vector3d(1, -1, z),
                new Vector3d(1, 1, z), new Vector3d(-1, 1, z), 1, 1, 1, 1);
    }
    @Test
    void coloredBodyKeepsItsHueWhileOnlyItsSmallHotCoreAddsLight() {
        var body = quad(ThrusterPlumeGeometry.Layer.GLOW, false);
        assertFalse(ThrusterFlameMaterial.additive(body.layer()));
        assertEquals(ThrusterPlumeStyle.Palette.PURPLE.bodyColorArgb(),
                ThrusterFlameMaterial.color(body));
        assertTrue(ThrusterFlameMaterial.alpha(body) > 0.8);
        assertTrue(ThrusterFlameMaterial.additive(ThrusterPlumeGeometry.Layer.CORE));
        assertTrue(ThrusterFlameMaterial.alpha(quad(ThrusterPlumeGeometry.Layer.CORE, false)) < 0.8);
    }

    @Test
    void impairedBurnUsesWarmFlameAndAWakeKeepsTheColourOfItsFlame() {
        int warning = ThrusterFlameMaterial.color(quad(ThrusterPlumeGeometry.Layer.GLOW, true));
        assertTrue(((warning >> 16) & 255) > 220
                && ((warning >> 8) & 255) < 100 && (warning & 255) < 100);
        for (boolean impaired : new boolean[] {false, true}) {
            assertEquals(ThrusterFlameMaterial.color(quad(ThrusterPlumeGeometry.Layer.CORE, impaired)),
                    ThrusterFlameMaterial.color(quad(ThrusterPlumeGeometry.Layer.TRAIL_CORE, impaired)));
            assertEquals(ThrusterFlameMaterial.color(quad(ThrusterPlumeGeometry.Layer.GLOW, impaired)),
                    ThrusterFlameMaterial.color(quad(ThrusterPlumeGeometry.Layer.TRAIL_GLOW, impaired)));
        }
    }

    @Test
    void paletteUsesOnlyRecognizedVisibleVoidcraftNozzleTypes() {
        assertEquals(ThrusterPlumeStyle.Palette.MINT,
                ThrusterFlameMaterial.palette("voidcraft", "lift_engine_capital", ActuatorClass.MAIN_ENGINE));
        assertEquals(ThrusterPlumeStyle.Palette.ORANGE,
                ThrusterFlameMaterial.palette("voidcraft", "maneuvering_engine", ActuatorClass.MAIN_ENGINE));
        assertEquals(ThrusterPlumeStyle.Palette.CYAN,
                ThrusterFlameMaterial.palette("voidcraft", "thruster_light", ActuatorClass.MANEUVERING_THRUSTER));
        assertEquals(ThrusterPlumeStyle.Palette.PURPLE,
                ThrusterFlameMaterial.palette("voidcraft", "main_engine", ActuatorClass.MAIN_ENGINE));
        assertEquals(ThrusterPlumeStyle.Palette.CYAN,
                ThrusterFlameMaterial.palette("other", "main_engine", ActuatorClass.MANEUVERING_THRUSTER));
    }

    /**
     * The supercapital and strategic nozzles stand out of their blocks; `scripts/test_five_class_machines.py` holds
     * these numbers to the committed models.
     */
    @Test
    void flameStartsAtTheMouthOfTheTwoLargestClassesNozzles() {
        double flush = ThrusterPlumeStyle.NOZZLE_OFFSET_METRES;
        for (String path : List.of("thruster", "thruster_light", "thruster_capital", "main_engine",
                "main_engine_capital", "lift_engine", "maneuvering_engine", "stone")) {
            assertEquals(flush, ThrusterFlameMaterial.nozzleOffsetMetres("voidcraft", path), 1e-9, path);
        }
        assertEquals(flush + 3 / 16.0, ThrusterFlameMaterial.nozzleOffsetMetres("voidcraft", "thruster_supercapital"),
                1e-9);
        assertEquals(flush + 6 / 16.0, ThrusterFlameMaterial.nozzleOffsetMetres("voidcraft", "thruster_strategic"),
                1e-9);
        assertEquals(flush + 4 / 16.0,
                ThrusterFlameMaterial.nozzleOffsetMetres("voidcraft", "main_engine_supercapital"), 1e-9);
        assertEquals(flush + 6 / 16.0, ThrusterFlameMaterial.nozzleOffsetMetres("voidcraft", "main_engine_strategic"),
                1e-9);
        assertEquals(flush + 4 / 16.0,
                ThrusterFlameMaterial.nozzleOffsetMetres("voidcraft", "lift_engine_supercapital"), 1e-9);
        assertEquals(flush + 5 / 16.0, ThrusterFlameMaterial.nozzleOffsetMetres("voidcraft", "lift_engine_strategic"),
                1e-9);
        assertEquals(flush, ThrusterFlameMaterial.nozzleOffsetMetres("other", "main_engine_strategic"), 1e-9);
    }

    private static ThrusterPlumeGeometry.Quad quad(ThrusterPlumeGeometry.Layer layer, boolean impaired) {
        return new ThrusterPlumeGeometry.Quad(layer, ActuatorClass.MAIN_ENGINE, impaired, 1,
                new Vector3d(), new Vector3d(), new Vector3d(), new Vector3d(), 1, 1, 1, 1,
                ThrusterPlumeStyle.Palette.PURPLE);
    }
}
