package dev.voidcraft.domain.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.sensor.EmissionMath;
import dev.voidcraft.model.sensor.EmissionProfile;
import dev.voidcraft.model.sensor.EmissionTuning;
import dev.voidcraft.model.sensor.ObservationInput;
import dev.voidcraft.model.sensor.ScanProgression;
import dev.voidcraft.model.sensor.ScanThresholds;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SensorCapability;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * ADR-0186 (the master plan's B4): a forming warp field is something a sensor hears. The term rises with her charge
 * while she charges, waits ready and spins up, and is gone once she has left; an ordinary search array hears her
 * farther while it lasts.
 */
class WarpFieldEmissionTest {

    private static final ShipKey HERS = new ShipKey(2);

    /** The search array's envelope (ADR-0054): 1.2 km. */
    private static final SensorCapability SEARCH = new SensorCapability(1_200, 120, ScanTier.BETTER, 10, 8, 100);

    private static int farthestHeardMetres(int emission) {
        int farthest = 0;
        for (int range = 0; range <= SEARCH.rangeMetres(); range += 10) {
            ObservationInput input = new ObservationInput(HERS, range, 0, false, 0, emission, 0, new TickStamp(1));
            if (ScanProgression.signalPermille(SEARCH, 300, input, ScanThresholds.DEFAULT)
                    >= ScanThresholds.DEFAULT.basicFloorPermille()) {
                farthest = range;
            }
        }
        return farthest;
    }

    @Test
    void aChargingFieldIsHeardFartherBySearchArrays() {
        Map<ShipKey, Integer> field = new HashMap<>();
        ShipEmissionSource source = new ShipEmissionSource(SweepFixtures.registry(), ShieldSnapshotSource.NONE);
        source.useWarpSignature(ship -> field.getOrDefault(ship, 0));
        WorldVector still = new WorldVector(0, 0, 0);

        int idle = EmissionMath.emissionPermille(source.profileOf(HERS, still), EmissionTuning.DEFAULT);
        field.put(HERS, 500);
        EmissionProfile half = source.profileOf(HERS, still);
        assertEquals(500, half.warpFieldPermille());
        int charging = EmissionMath.emissionPermille(half, EmissionTuning.DEFAULT);
        field.put(HERS, 1000);
        int full = EmissionMath.emissionPermille(source.profileOf(HERS, still), EmissionTuning.DEFAULT);
        assertTrue(idle < charging && charging < full, "louder as her field fills: " + idle + " " + charging + " "
                + full);
        assertTrue(farthestHeardMetres(full) > farthestHeardMetres(idle),
                "a search array hears a full field farther: " + farthestHeardMetres(idle) + " m against "
                        + farthestHeardMetres(full) + " m");

        field.remove(HERS);
        assertEquals(idle, EmissionMath.emissionPermille(source.profileOf(HERS, still), EmissionTuning.DEFAULT),
                "once she has gone the term is gone");
    }

    @Test
    void noSignatureNoTerm() {
        ShipEmissionSource source = new ShipEmissionSource(SweepFixtures.registry(), ShieldSnapshotSource.NONE);
        assertEquals(0, source.profileOf(HERS, new WorldVector(0, 0, 0)).warpFieldPermille());
        assertEquals(0, EmissionProfile.SILENT.warpFieldPermille());
    }
}
