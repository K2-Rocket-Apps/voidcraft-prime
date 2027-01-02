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
    private EngineLook.Act act = EngineLook.Act.COLUMN;

    private static Plume burn(double x, double magnitude) {
        ActuatorPlumeSample sample = ActuatorPlumeSample.of(new ModelPoint(x, 0, 0), new ModelVector(0, 0, 1),
                ActuatorClass.MAIN_ENGINE, magnitude, false);
        return new Plume(sample, sample.magnitude());
    }

    /** Plays this many seconds of the same burn, a frame at a time. */
    private void play(double seconds, Plume... plumes) {
        for (double t = 0.0; t < seconds; t += FRAME) {
            now += FRAME;
            fires.observe(1, ANCHOR, List.of(plumes), sample -> act, now);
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
        play(1.2, burn(0, 0.9));
        assertEquals(0.9, only().thrust(), 0.01);
    }

    @Test
    @DisplayName("a main engine builds up, maneuvering engines and thrusters are there at once, lift engines between")
    void eachInItsOwnTime() {
        double[] after = new double[EngineLook.Act.values().length];
        for (EngineLook.Act each : EngineLook.Act.values()) {
            act = each;
            fires.clear();
            play(1.0, burn(4, 1.0));
            play(0.1, burn(4, 1.0), burn(0, 1.0));
            after[each.ordinal()] = fires.of(1).stream().mapToDouble(EngineFires.Fire::thrust).min().orElseThrow();
        }
        assertTrue(after[EngineLook.Act.PUFF.ordinal()] > 0.98);
        assertTrue(after[EngineLook.Act.BLAST.ordinal()] > 0.98);
        assertTrue(after[EngineLook.Act.COLUMN.ordinal()] > 0.55 && after[EngineLook.Act.COLUMN.ordinal()] < 0.85);
        assertTrue(after[EngineLook.Act.BEAM.ordinal()] < 0.5);
    }

    @Test
    @DisplayName("whatever the sort, a cut engine is dark in the very next frame")
    void allDieAtOnce() {
        for (EngineLook.Act each : EngineLook.Act.values()) {
            act = each;
            fires.clear();
            play(3.0, burn(0, 1.0));
            play(FRAME);
            assertTrue(fires.of(1).isEmpty(), each + " still burns");
        }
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
    @DisplayName("an engine that is cut is dark in the very next frame, however long and hard it burned")
    void dies() {
        for (double thrust : new double[] {1.0, 0.1}) {
            play(20.0, burn(0, thrust));
            assertTrue(only().heat() > 0.9 * thrust, "hot through");
            play(FRAME);
            assertTrue(fires.of(1).isEmpty(), "no flame and no glow after a cut from " + thrust);
        }
        play(EngineFires.DARK_SECONDS + 1.0);
        assertTrue(fires.ships().isEmpty(), "a ship dark for good is forgotten");
    }

    @Test
    @DisplayName("one engine cut goes dark alone: those that burn on are as they were")
    void onlyTheCutOne() {
        play(2.0, burn(0, 1.0), burn(4, 0.6));
        play(FRAME, burn(4, 0.6));
        assertEquals(4.0, only().sample().position().x(), 1e-6);
        assertEquals(0.6, only().thrust(), 0.01);
        assertTrue(only().age() > 1.9, "it was not lit again");
    }

    @Test
    @DisplayName("a missed update does not light an engine again, a real cut does")
    void relights() {
        play(1.0, burn(0, 1.0));
        play(0.05);
        play(FRAME, burn(0, 1.0));
        assertTrue(only().age() > 1.0, "never went out");
        for (double dark : new double[] {0.5, 60.0}) {
            play(dark);
            play(FRAME, burn(0, 1.0));
            assertTrue(only().age() < 0.05 && only().heat() < 0.1, "lit anew, from cold, after " + dark);
            play(1.0, burn(0, 1.0));
        }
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
            fires.observe(1, ANCHOR, some, sample -> act, now);
        }
        assertEquals(12, fires.of(1).size());
        List<Plume> many = new ArrayList<>();
        for (int i = 0; i < 2 * EngineFires.MOST; i++) {
            many.add(burn(i, i < EngineFires.MOST ? 0.2 : 1.0));
        }
        play(1.0, many.toArray(Plume[]::new));
        assertEquals(EngineFires.MOST, fires.of(1).size());
        assertTrue(fires.of(1).stream().allMatch(fire -> fire.thrust() > 0.9), "the hardest burning stay");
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
