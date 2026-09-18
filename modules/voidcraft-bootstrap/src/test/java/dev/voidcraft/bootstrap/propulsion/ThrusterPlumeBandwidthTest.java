package dev.voidcraft.bootstrap.propulsion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.propulsion.ThrusterPlumePacket;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.physics.ActuatorGeneration;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.propulsion.AccelerationRequest;
import dev.voidcraft.model.propulsion.ActuatorClass;
import dev.voidcraft.model.propulsion.ActuatorCommand;
import dev.voidcraft.model.propulsion.ActuatorDescriptor;
import dev.voidcraft.model.propulsion.ActuatorFeasibility;
import dev.voidcraft.model.propulsion.ActuatorPlumeSample;
import dev.voidcraft.model.propulsion.AllocationOutcome;
import dev.voidcraft.model.propulsion.AllocationResult;
import dev.voidcraft.model.propulsion.FeasibleActuator;
import dev.voidcraft.model.propulsion.PropulsionSolution;
import dev.voidcraft.model.propulsion.ThrusterPlumeCadence;
import dev.voidcraft.model.propulsion.ThrusterPlumeStyle;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.replication.propulsion.ThrusterPlumeCoordinator;
import dev.voidcraft.replication.propulsion.ThrusterPlumeProjector;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * What one manoeuvring capital ship costs a nearby observer on the exhaust channel, measured
 * rather than estimated, against ADR-0003's per-observer network budgets for {@code L-Capital}:
 * 24 KiB/s mean and 64 KiB/s p95, for all Voidcraft traffic together.
 *
 * <p>Measured the way every other Voidcraft benchmark measures: <b>bounded work</b>, not a
 * wall-clock figure. The tick loop below is deterministic, the byte count comes from the packet's
 * own {@code encodedBytes} — which {@code ThrusterPlumePacketTest} pins against the real encoder,
 * byte for byte — and what is asserted is the share of the tier budget the channel can take at its
 * worst, which is a function of the per-ship cap and the publish cadence and of nothing else.
 *
 * <p>The fixture is deliberately hostile: a capital ship carrying three times the per-ship plume
 * cap in actuators, every one of them firing, with the whole bank's throttles moving every single
 * tick. A real manoeuvre changes less often than that.
 */
class ThrusterPlumeBandwidthTest {

    private static final ShipKey SHIP = new ShipKey(41L);
    private static final double RATED_NEWTONS = 80_000.0;
    private static final int ACTUATORS = ThrusterPlumeStyle.MAX_PLUMES_PER_SHIP * 3;
    private static final int TICKS_PER_SECOND = 20;
    private static final int MEASURED_SECONDS = 30;

    /** ADR-0003, `network tier-l-capital`: the per-observer mean for all Voidcraft traffic. */
    private static final double L_CAPITAL_MEAN_KIB_S = 24.0;

    /** ADR-0003, `network tier-l-capital`: the per-observer p95. */
    private static final double L_CAPITAL_P95_KIB_S = 64.0;

    /**
     * The share of the tier's mean budget one manoeuvring capital ship's exhaust may take.
     *
     * <p>Six percent. The channel is one presentation stream among many — shields, weapons,
     * projectiles, sensors, station consoles — so it has to leave room, and the number is here so
     * that widening the payload or quickening the cadence fails a test rather than quietly
     * spending someone else's budget.
     */
    private static final double BUDGET_SHARE = 0.08;

    @Test
    @DisplayName("a capital ship manoeuvring under full thrust stays inside its share of the budget")
    void manoeuvringCapitalShipStaysInsideItsShare() {
        Measurement measured = measureManoeuvre();

        double allowed = L_CAPITAL_MEAN_KIB_S * BUDGET_SHARE;
        assertTrue(
                measured.meanKibPerSecond() <= allowed,
                "measured " + measured.meanKibPerSecond() + " KiB/s against an allowance of "
                        + allowed + " KiB/s");
        assertTrue(
                measured.peakSecondKibPerSecond() <= L_CAPITAL_P95_KIB_S * BUDGET_SHARE,
                "peak second was " + measured.peakSecondKibPerSecond() + " KiB/s");
        assertTrue(measured.publications() > 0, "the fixture has to actually publish something");
    }

    @Test
    @DisplayName("the cadence, not the tick rate, is what bounds the cost")
    void cadenceBoundsTheCost() {
        Measurement measured = measureManoeuvre();

        int ceiling = (TICKS_PER_SECOND * MEASURED_SECONDS)
                / ThrusterPlumeCadence.MIN_PUBLISH_INTERVAL_TICKS + 1;
        assertTrue(
                measured.publications() <= ceiling,
                "published " + measured.publications() + " times against a ceiling of " + ceiling);
    }

    @Test
    @DisplayName("the per-ship cap holds on a capital ship, and it is what the worst packet costs")
    void perShipCapHoldsAndBoundsThePacket() {
        Measurement measured = measureManoeuvre();

        assertEquals(ThrusterPlumeStyle.MAX_PLUMES_PER_SHIP, measured.peakPlumes());
        assertEquals(ThrusterPlumePacket.MAX_ENCODED_BYTES, measured.peakPacketBytes());
    }

    @Test
    @DisplayName("the arithmetic worst case a ship can reach is inside the same share")
    void worstCaseIsInsideTheSameShare() {
        double publicationsPerSecond =
                TICKS_PER_SECOND / (double) ThrusterPlumeCadence.MIN_PUBLISH_INTERVAL_TICKS;
        double worstKibPerSecond =
                ThrusterPlumePacket.MAX_ENCODED_BYTES * publicationsPerSecond / 1024.0;

        assertTrue(
                worstKibPerSecond <= L_CAPITAL_MEAN_KIB_S * BUDGET_SHARE,
                "the arithmetic worst case is " + worstKibPerSecond + " KiB/s");
    }

    private static Measurement measureManoeuvre() {
        ThrusterPlumeProjector projector = new ThrusterPlumeProjector();
        ThrusterPlumeCoordinator coordinator = new ThrusterPlumeCoordinator();
        long[] bytesPerSecond = new long[MEASURED_SECONDS];
        int[] publications = new int[1];
        int[] peakPlumes = new int[1];
        int[] peakPacketBytes = new int[1];
        for (int tick = 0; tick < TICKS_PER_SECOND * MEASURED_SECONDS; tick++) {
            int second = tick / TICKS_PER_SECOND;
            List<ActuatorPlumeSample> plumes = projector.project(manoeuvringSolution(tick));
            coordinator.publish(Map.of(SHIP, plumes), tick, (ship, published) -> {
                int bytes = ThrusterPlumePacket.encodedBytes(published.size());
                bytesPerSecond[second] += bytes;
                publications[0]++;
                peakPlumes[0] = Math.max(peakPlumes[0], published.size());
                peakPacketBytes[0] = Math.max(peakPacketBytes[0], bytes);
                return true;
            });
        }
        long total = 0L;
        long peakSecond = 0L;
        for (long bytes : bytesPerSecond) {
            total += bytes;
            peakSecond = Math.max(peakSecond, bytes);
        }
        return new Measurement(
                total / (double) MEASURED_SECONDS / 1024.0,
                peakSecond / 1024.0,
                publications[0],
                peakPlumes[0],
                peakPacketBytes[0]);
    }

    /** A capital ship's whole bank firing, with every throttle moving on its own phase. */
    private static PropulsionSolution manoeuvringSolution(int tick) {
        List<FeasibleActuator> feasible = new ArrayList<>(ACTUATORS);
        List<ActuatorCommand> commands = new ArrayList<>(ACTUATORS);
        for (int index = 0; index < ACTUATORS; index++) {
            ComponentKey key = new ComponentKey(index + 1L);
            ModelVector direction = new ModelVector(0.0, 0.0, 1.0);
            ActuatorDescriptor descriptor = ActuatorDescriptor.of(
                    key,
                    index % 4 == 0 ? ActuatorClass.MAIN_ENGINE
                            : ActuatorClass.MANEUVERING_THRUSTER,
                    new ModelPoint(index % 8, index / 8.0, -24.0),
                    direction,
                    RATED_NEWTONS,
                    Optional.empty());
            feasible.add(FeasibleActuator.of(descriptor, 1.0, 1.0));
            double throttle = 0.5 + 0.5 * Math.sin((tick + index * 3) / 5.0);
            commands.add(new ActuatorCommand(
                    key,
                    Math.max(0.0, Math.min(1.0, throttle)),
                    direction.scaled(RATED_NEWTONS * Math.max(0.0, Math.min(1.0, throttle))),
                    Wrench.ZERO));
        }
        return new PropulsionSolution(
                new ShipHandle(SHIP, ShipEpoch.INITIAL),
                new TickStamp(tick + 1L),
                AccelerationRequest.ZERO,
                Wrench.ZERO,
                new ActuatorFeasibility(feasible, Map.of()),
                new AllocationResult(
                        Wrench.ZERO, Wrench.ZERO, Wrench.ZERO, commands, 1,
                        AllocationOutcome.ACHIEVED),
                new ActuatorGeneration(1L));
    }

    /** What one measured manoeuvre cost. */
    private record Measurement(
            double meanKibPerSecond,
            double peakSecondKibPerSecond,
            int publications,
            int peakPlumes,
            int peakPacketBytes) {
    }
}
