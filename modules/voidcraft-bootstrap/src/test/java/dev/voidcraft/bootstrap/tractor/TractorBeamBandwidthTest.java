package dev.voidcraft.bootstrap.tractor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.tractor.TractorBeamPacket;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.tractor.TractorWire;
import dev.voidcraft.model.tractor.TractorBeamCadence;
import dev.voidcraft.model.tractor.TractorBeamPhase;
import dev.voidcraft.model.tractor.TractorBeamSample;
import dev.voidcraft.model.tractor.TractorMode;
import dev.voidcraft.replication.tractor.TractorBeamCoordinator;
import dev.voidcraft.replication.tractor.TractorBeamVisual;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * What the tractor beam channel costs <b>one observer</b>, measured through the real coordinator and
 * the real packet's byte accounting, against ADR-0003's per-observer budget — the same method and the
 * same numbers as {@code ThrusterPlumeBandwidthTest}.
 *
 * <p>{@code tier-l-capital} is six active ships and 24 KiB/s mean per observer, of which the
 * {@code high-rate-presentation} stream class may take 35%. The exhaust channel's own test allows
 * itself half of that share; this channel is held to what the exhaust left, and the arithmetic worst
 * case is asserted to be what the hostile fixture reproduces.
 *
 * <p>The fixture is hostile on purpose: every ship in the tier holds the per-ship cap of four beams,
 * and every beam's strain band changes every tick. A real tow's band moves a handful of times over a
 * whole tow, and a steady one costs the heartbeat case below.
 */
class TractorBeamBandwidthTest {

    private static final int TICKS_PER_SECOND = 20;
    private static final int MEASURED_SECONDS = 30;
    private static final int L_CAPITAL_SHIPS = 6;
    private static final double L_CAPITAL_MEAN_KIB_S = 24.0;
    private static final double HIGH_RATE_PRESENTATION_SHARE = 0.35;

    /** What {@code ThrusterPlumeBandwidthTest} leaves of the class share for every other channel. */
    private static final double LEFT_BY_EXHAUST = 0.5;

    @Test
    @DisplayName("a whole tier of ships each holding four flickering beams stays inside what the exhaust left")
    void hostileTierFits() {
        // Tractor v2 lifts the wire's cap to twelve for one ship's groups; a whole tier of hostile ships still
        // flickers four each, the case ADR-0073 D2 sized the share for.
        Measurement measured = measure(L_CAPITAL_SHIPS, TIER_BEAMS_PER_SHIP, true);

        double allowed = L_CAPITAL_MEAN_KIB_S * HIGH_RATE_PRESENTATION_SHARE * LEFT_BY_EXHAUST;
        assertTrue(measured.meanKibPerSecond() <= allowed,
                "measured " + measured.meanKibPerSecond() + " KiB/s against " + allowed);
        assertEquals(TractorBeamPacket.wireBytes(TIER_BEAMS_PER_SHIP), measured.peakPacketBytes());
        assertEquals(245 + TractorBeamPacket.WIRE_OVERHEAD_BYTES, measured.peakPacketBytes());
    }

    /** How many flickering beams each ship of the hostile tier holds. */
    private static final int TIER_BEAMS_PER_SHIP = 4;

    @Test
    @DisplayName("one ship holding twelve flickering beams (two groups of six) stays inside one ship's share")
    void oneShipOfTwelveFits() {
        Measurement measured = measure(1, TractorWire.MAX_BEAMS_PER_SHIP, true);

        double allowed = L_CAPITAL_MEAN_KIB_S * HIGH_RATE_PRESENTATION_SHARE * LEFT_BY_EXHAUST;
        assertTrue(measured.meanKibPerSecond() <= allowed,
                "measured " + measured.meanKibPerSecond() + " KiB/s against " + allowed);
        assertEquals(717 + TractorBeamPacket.WIRE_OVERHEAD_BYTES, measured.peakPacketBytes());
    }

    @Test
    @DisplayName("the arithmetic worst case is the one the hostile fixture reproduces")
    void worstCaseIsWhatWasMeasured() {
        double publicationsPerSecond = TICKS_PER_SECOND / (double) TractorBeamCadence.MIN_BAND_INTERVAL_TICKS;
        double worst = L_CAPITAL_SHIPS * TractorBeamPacket.wireBytes(TractorWire.MAX_BEAMS_PER_SHIP)
                * publicationsPerSecond / 1024.0;

        Measurement measured = measure(L_CAPITAL_SHIPS, TractorWire.MAX_BEAMS_PER_SHIP, true);

        assertTrue(measured.meanKibPerSecond() <= worst + 1e-6, "exceeded the arithmetic worst case");
        assertTrue(measured.meanKibPerSecond() >= worst * 0.9,
                "the fixture should be the worst case: " + measured.meanKibPerSecond() + " against " + worst);
    }

    @Test
    @DisplayName("a steady tow publishes exactly on the heartbeat")
    void steadyTowCostsTheHeartbeat() {
        Measurement measured = measure(L_CAPITAL_SHIPS, 1, false);

        // One latch publication per ship, then one every heartbeat after it.
        int expected = L_CAPITAL_SHIPS * (1 + (MEASURED_SECONDS * TICKS_PER_SECOND - 1)
                / TractorBeamCadence.HEARTBEAT_TICKS);
        assertEquals(expected, measured.publications());
        assertTrue(measured.meanKibPerSecond() < 1.0, "a steady tier cost " + measured.meanKibPerSecond());
    }

    private static Measurement measure(int shipCount, int beamsPerShip, boolean flickering) {
        TractorBeamCoordinator coordinator = new TractorBeamCoordinator();
        Set<ShipKey> ships = new LinkedHashSet<>();
        for (int ship = 0; ship < shipCount; ship++) {
            ships.add(new ShipKey(ship + 1L));
        }
        long totalBytes = 0L;
        int[] publications = new int[1];
        int[] peak = new int[1];
        long[] tickBytes = new long[1];
        for (int tick = 0; tick < TICKS_PER_SECOND * MEASURED_SECONDS; tick++) {
            int band = flickering ? tick % (TractorBeamSample.MAX_STRAIN_BAND + 1) : 1;
            tickBytes[0] = 0L;
            coordinator.publish(ships, tick, ship -> beams(ship, beamsPerShip, band), (ship, beams) -> {
                List<TractorBeamSample> samples = new ArrayList<>();
                for (TractorBeamVisual visual : beams) {
                    samples.add(visual.toSample(visual.target().value()));
                }
                // The payload's own constructor and the packet's accounting, not an estimate.
                new TractorBeamPacket.Payload(ship.value(), samples);
                int bytes = TractorBeamPacket.wireBytes(samples.size());
                tickBytes[0] += bytes;
                peak[0] = Math.max(peak[0], bytes);
                publications[0]++;
                return true;
            });
            totalBytes += tickBytes[0];
        }
        return new Measurement(totalBytes / 1024.0 / MEASURED_SECONDS, publications[0], peak[0]);
    }

    private static List<TractorBeamVisual> beams(ShipKey ship, int count, int band) {
        List<TractorBeamVisual> beams = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            beams.add(new TractorBeamVisual(new ComponentKey(ship.value() * 10L + index),
                    new ModelPoint(index + 0.5, 1.5, 3.5), new ShipKey(100L + ship.value() * 10L + index),
                    new ModelPoint(0.5, 2.5, -3.5), TractorMode.PULL, band, TractorBeamPhase.HELD));
        }
        return beams;
    }

    private record Measurement(double meanKibPerSecond, int publications, int peakPacketBytes) {
    }
}
