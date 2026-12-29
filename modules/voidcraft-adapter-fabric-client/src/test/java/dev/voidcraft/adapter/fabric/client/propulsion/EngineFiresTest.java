package dev.voidcraft.adapter.fabric.client.propulsion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.propulsion.ThrusterPlumeEffects.Plume;
import dev.voidcraft.model.propulsion.ActuatorClass;
import dev.voidcraft.model.propulsion.ActuatorPlumeSample;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class EngineFiresTest {

    private static final ModelPoint ANCHOR = new ModelPoint(0, 0, 0);
    private static final double FRAME = 1.0 / 60.0;

    private final EngineFires fires = new EngineFires();
    private double now = 100.0;

    private static Plume burn(double x, double magnitude) {
        ActuatorPlumeSample sample = ActuatorPlumeSample.of(new ModelPoint(x, 0, 0), new ModelVector(0, 0, 1),
                ActuatorClass.MAIN_ENGINE, magnitude, false);
        return new Plume(sample, sample.magnitude());
    }

    /** Plays this many seconds of the same burn, a frame at a time. */
    private void play(double seconds, Plume... plumes) {
        for (double t = 0.0; t < seconds; t += FRAME) {
            now += FRAME;
            fires.observe(1, ANCHOR, List.of(plumes), now);
        }
    }

    private EngineFires.Fire only() {
        List<EngineFires.Fire> all = fires.of(1);
        assertEquals(1, all.size());
        return all.get(0);
    }

    @Test
    @DisplayName("an engine lights in front of the viewer, but one already burning is found burning")
    void lights() {
        play(FRAME, burn(0, 1.0));
        assertTrue(only().age() > 5.0, "already burning when seen");
        play(0.5, burn(0, 1.0), burn(4, 1.0));
        double youngest = fires.of(1).stream().mapToDouble(EngineFires.Fire::age).min().orElseThrow();
        assertTrue(youngest > 0.4 && youngest < 0.6, "lit while watched, age " + youngest);
    }

    @Test
    @DisplayName("thrust climbs within a few frames and never past what the server said")
    void climbs() {
        play(0.5, burn(0, 0.3));
        double before = only().thrust();
        play(FRAME, burn(0, 0.9));
        assertTrue(only().thrust() > before && only().thrust() < 0.6, "eased");
        play(0.6, burn(0, 0.9));
        assertEquals(0.9, only().thrust(), 0.01);
    }

    @Test
    @DisplayName("a jump in thrust sends one surge, a drift none")
    void surges() {
        play(1.0, burn(0, 0.3));
        play(FRAME, burn(0, 0.4));
        assertTrue(only().since() > 0.9, "a drift is no surge");
        play(FRAME, burn(0, 1.0));
        assertTrue(only().since() < 0.05 && only().jump() > 0.5);
        play(0.5, burn(0, 1.0));
        assertTrue(only().since() > 0.4, "the same jump does not surge twice");
    }

    @Test
    @DisplayName("a cut flame flies off, its throat stays hot a while, then it is gone")
    void dies() {
        play(2.0, burn(0, 1.0));
        play(0.5);
        assertTrue(only().flame() && only().cut() > 0.4 && only().thrust() > 0.9);
        play(1.0);
        assertTrue(!only().flame() && only().heat() > 0.1 && only().heat() < 0.6);
        play(8.0);
        assertTrue(fires.of(1).isEmpty() && fires.ships().isEmpty());
    }

    @Test
    @DisplayName("a missed update does not light an engine again, a real cut does")
    void relights() {
        play(1.0, burn(0, 1.0));
        play(0.05);
        play(FRAME, burn(0, 1.0));
        assertTrue(only().age() > 1.0, "never went out");
        play(0.5);
        play(FRAME, burn(0, 1.0));
        assertTrue(only().age() < 0.05 && only().cut() < 0.0, "lit anew");
    }

    @Test
    @DisplayName("ships and engines have a bound, and what burns stays")
    void bounded() {
        for (int i = 0; i < 100; i++) {
            List<Plume> some = new ArrayList<>();
            for (int k = 0; k < 12; k++) {
                some.add(burn(1000 + 12 * i + k, 1.0));
            }
            now += FRAME;
            fires.observe(1, ANCHOR, some, now);
        }
        assertEquals(EngineFires.MOST, fires.of(1).size());
        assertEquals(12, fires.of(1).stream().filter(fire -> fire.cut() < 0.0).count());
    }

    @Test
    @DisplayName("engines side by side burn unalike, and one always alike")
    void seeds() {
        play(FRAME, burn(0, 1.0), burn(1, 1.0));
        List<EngineFires.Fire> two = fires.of(1);
        assertNotEquals(two.get(0).seed(), two.get(1).seed());
        two.forEach(fire -> assertTrue(fire.seed() >= 0.0f && fire.seed() < 1.0f));
    }
}
