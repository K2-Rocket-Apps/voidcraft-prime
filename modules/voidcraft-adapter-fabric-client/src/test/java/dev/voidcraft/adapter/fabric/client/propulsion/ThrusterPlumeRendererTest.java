package dev.voidcraft.adapter.fabric.client.propulsion;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.adapter.vs.client.propulsion.ThrusterPlumeGeometry;
import dev.voidcraft.adapter.vs.client.propulsion.ThrusterTrailHistory;
import dev.voidcraft.client.propulsion.ThrusterPlumeEffects;
import dev.voidcraft.model.propulsion.ActuatorClass;
import dev.voidcraft.model.propulsion.ActuatorPlumeSample;
import dev.voidcraft.model.propulsion.ThrusterPlumeStyle;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.List;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4d;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** From the block an engine is to where its flame and its wake start and what colour it burns. */
class ThrusterPlumeRendererTest {

    private static final double FLUSH = ThrusterPlumeStyle.NOZZLE_OFFSET_METRES;

    /** Pushes the ship towards -Z, so it burns towards +Z. */
    private static final ThrusterPlumeEffects.Plume PLUME = new ThrusterPlumeEffects.Plume(new ActuatorPlumeSample(
            new ModelPoint(0.5, 0.5, 0.5), new ModelVector(0.0, 0.0, -1.0), ActuatorClass.MAIN_ENGINE, 1.0, false),
            1.0);

    @Test
    @DisplayName("a strategic main engine's flame starts at the mouth of its nozzle, six pixels out of its block")
    void theFlameStartsAtTheNozzleOfItsBlock() {
        ThrusterPlumeGeometry.Emission strategic =
                ThrusterPlumeRenderer.emission(PLUME, block("main_engine_strategic"));
        assertEquals(FLUSH + 6 / 16.0, strategic.nozzleOffsetMetres(), 1e-9);
        assertEquals(ThrusterPlumeStyle.Palette.PURPLE, strategic.palette());
        assertEquals(PLUME.sample(), strategic.sample());
        assertEquals(FLUSH, ThrusterPlumeRenderer.emission(PLUME, block("main_engine")).nozzleOffsetMetres(), 1e-9);
    }

    @Test
    @DisplayName("an engine whose chunk the client does not have burns flush, in its kind's own colour")
    void anUnknownBlockBurnsFlush() {
        ThrusterPlumeGeometry.Emission unknown = ThrusterPlumeRenderer.emission(PLUME, null);
        assertEquals(FLUSH, unknown.nozzleOffsetMetres(), 1e-9);
        assertEquals(ThrusterPlumeStyle.defaultPalette(ActuatorClass.MAIN_ENGINE), unknown.palette());
    }

    @Test
    @DisplayName("the wake starts where the flame does")
    void theWakeStartsWhereTheFlameDoes() {
        assertEquals(new ThrusterTrailHistory.WorldPoint(10.5, 20.5, 30.5 + FLUSH + 6 / 16.0),
                wake(block("main_engine_strategic")));
        assertEquals(new ThrusterTrailHistory.WorldPoint(10.5, 20.5, 30.5 + FLUSH), wake(null));
    }

    private static ThrusterTrailHistory.WorldPoint wake(ResourceLocation block) {
        var ship = new ThrusterPlumeEffects.ShipExhaust(7L, List.of(PLUME));
        ThrusterTrailHistory.Source source = ThrusterPlumeRenderer.trailSource(ship, PLUME,
                new Matrix4d().translation(10.0, 20.0, 30.0), block);
        assertEquals(7L, source.shipId());
        assertEquals(PLUME.sample(), source.sample());
        return source.nozzle();
    }

    private static ResourceLocation block(String path) {
        return new ResourceLocation("voidcraft", path);
    }
}
