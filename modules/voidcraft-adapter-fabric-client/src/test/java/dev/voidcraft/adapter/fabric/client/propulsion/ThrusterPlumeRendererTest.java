package dev.voidcraft.adapter.fabric.client.propulsion;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.client.propulsion.ThrusterPlumeGeometry;
import dev.voidcraft.client.propulsion.ThrusterTrailHistory;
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
        EngineLook strategic = EngineLook.of("voidcraft", "main_engine_strategic", ActuatorClass.MAIN_ENGINE);
        assertEquals(30.5 + FLUSH + 6 / 16.0 + EngineLook.STREAK_FROM * strategic.lengthAt(1.0),
                wake(block("main_engine_strategic")).nozzle().z(), 1e-9);
        assertEquals(30.5 + FLUSH + EngineLook.STREAK_FROM * EngineLook.MAIN.lengthAt(1.0),
                wake(null).nozzle().z(), 1e-9);
    }

    @Test
    @DisplayName("a streak has the colour and the sort of its flame, though all four burn in one actuator class")
    void aStreakIsItsFlames() {
        assertStreak("lift_engine", ThrusterPlumeStyle.Palette.MINT, EngineLook.Act.COLUMN);
        assertStreak("lift_engine_strategic", ThrusterPlumeStyle.Palette.MINT, EngineLook.Act.COLUMN);
        assertStreak("maneuvering_engine_light", ThrusterPlumeStyle.Palette.ORANGE, EngineLook.Act.BLAST);
        assertStreak("main_engine_capital", ThrusterPlumeStyle.Palette.PURPLE, EngineLook.Act.BEAM);
        assertStreak("thruster", ThrusterPlumeStyle.Palette.CYAN, EngineLook.Act.PUFF);
    }

    @Test
    @DisplayName("an engine's light stands at one place of its ship, half a metre before the nozzle")
    void theLightStandsBeforeTheNozzle() {
        var at = ThrusterPlumeRenderer.lightSource(new ModelPoint(100.0, 50.0, -20.0), PLUME.sample(),
                block("main_engine_strategic"));
        assertEquals(100.5, at.x, 1e-9);
        assertEquals(50.5, at.y, 1e-9);
        assertEquals(-20.0 + 0.5 + FLUSH + 6 / 16.0 + 0.5, at.z, 1e-9);
    }

    private static void assertStreak(String path, ThrusterPlumeStyle.Palette palette, EngineLook.Act act) {
        ThrusterTrailHistory.Kind kind = wake(block(path)).kind();
        assertEquals(palette, kind.palette(), path);
        assertEquals(act.ordinal(), kind.act(), path);
        assertEquals(act.streak, kind.lifeTicks(), path);
        assertEquals(ThrusterPlumeRenderer.emission(PLUME, block(path)).palette(), kind.palette(), path);
    }

    private static ThrusterTrailHistory.Source wake(ResourceLocation block) {
        var ship = new ThrusterPlumeEffects.ShipExhaust(7L, List.of(PLUME));
        ThrusterTrailHistory.Source source = ThrusterPlumeRenderer.trailSource(ship, PLUME,
                new Matrix4d().translation(10.0, 20.0, 30.0), block);
        assertEquals(7L, source.shipId());
        assertEquals(PLUME.sample(), source.sample());
        return source;
    }

    private static ResourceLocation block(String path) {
        return new ResourceLocation("voidcraft", path);
    }
}
