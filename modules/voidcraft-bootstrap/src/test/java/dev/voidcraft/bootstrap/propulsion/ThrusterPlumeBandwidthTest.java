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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * What this channel costs <b>one observer</b>, measured rather than estimated, against ADR-0003's
 * per-observer network budgets.
 *
 * <p>The numbers that govern it, from {@code verification/issue-3-scale-and-budgets}: at
 * {@code tier-l-capital} an observer's whole Voidcraft traffic is budgeted at 24 KiB/s mean and
 * 64 KiB/s p95, the tier itself is <b>six active ships</b>, and this channel belongs to the
 * {@code high-rate-presentation} stream class, which is allowed 35% of that — 8.4 KiB/s mean.
 *
 * <p><b>The tier, not one ship.</b> A review pointed out that measuring a single hull and
 * comparing it to a per-observer budget answers a question nobody asked: an observer at this tier
 * can have six burning hulls inside the interest radius, so the figure that matters is six times
 * the per-ship one, and it is asserted here. The same review pointed out that the body is not what
 * the connection carries; {@link ThrusterPlumePacket#wireBytes} adds the custom-payload framing,
 * and every figure below includes it.
 *
 * <p>Measured the way every other Voidcraft benchmark measures: <b>bounded work</b>, not a
 * wall-clock figure. The tick loop is deterministic, the byte count comes from the packet's own
 * accounting — which {@code ThrusterPlumePacketTest} pins against the real encoder, byte for
 * byte — and what is asserted is a share of a budget that is a function of the per-ship cap and
 * the publish cadence and of nothing else.
 *
 * <p>The fixture is deliberately hostile: capital ships carrying four times the per-ship plume
 * cap in actuators, every one firing, with the whole bank's throttles moving every single tick. A
 * real manoeuvre changes less often than that, and a ship holding a steady burn costs the
 * heartbeat case below instead.
 */
class ThrusterPlumeBandwidthTest {

    private static final double RATED_NEWTONS = 80_000.0;
    private static final int ACTUATORS = ThrusterPlumeStyle.MAX_PLUMES_PER_SHIP * 4;
    private static final int TICKS_PER_SECOND = 20;
    private static final int MEASURED_SECONDS = 30;

    /** ADR-0003, {@code tier tier-l-capital}: how many ships are active at this tier. */
    private static final int L_CAPITAL_SHIPS = 6;

    /** ADR-0003, {@code network tier-l-capital}: the per-observer mean for all Voidcraft traffic. */
    private static final double L_CAPITAL_MEAN_KIB_S = 24.0;

    /** ADR-0003, {@code network tier-l-capital}: the per-observer p95. */
    private static final double L_CAPITAL_P95_KIB_S = 64.0;

    /** ADR-0003, {@code stream-class high-rate-presentation}: this channel's class share. */
    private static final double HIGH_RATE_PRESENTATION_SHARE = 0.35;

    /**
     * How much of the {@code high-rate-presentation} share one manoeuvring tier may take.
     *
     * <p>Half. Shields, weapon beams and projectile tracks are in the same stream class and have
     * no measurement of their own yet, so exhaust taking more than half of it would be spending a
     * budget nobody has checked the other side of. The number is here so that widening the payload
     * or quickening the cadence fails a test rather than quietly taking someone else's room.
     */
    private static final double CLASS_SHARE_ALLOWED = 0.5;

    @Test
    @DisplayName("a manoeuvring capital ship costs one observer well under a KiB a second")
    void onePerObserverShipIsSmall() {
        Measurement measured = measureManoeuvre(1);

        assertTrue(
                measured.meanKibPerSecond() < 1.0,
                "one ship measured " + measured.meanKibPerSecond() + " KiB/s");
        assertEquals(ThrusterPlumeStyle.MAX_PLUMES_PER_SHIP, measured.peakPlumes());
        assertEquals(
                ThrusterPlumePacket.wireBytes(ThrusterPlumeStyle.MAX_PLUMES_PER_SHIP),
                measured.peakPacketBytes());
    }

    @Test
    @DisplayName("a whole manoeuvring tier stays inside half of its stream class's share")
    void aWholeTierStaysInsideItsStreamClassShare() {
        Measurement measured = measureManoeuvre(L_CAPITAL_SHIPS);

        double classShareKibPerSecond = L_CAPITAL_MEAN_KIB_S * HIGH_RATE_PRESENTATION_SHARE;
        double allowed = classShareKibPerSecond * CLASS_SHARE_ALLOWED;
        assertTrue(
                measured.meanKibPerSecond() <= allowed,
                L_CAPITAL_SHIPS + " manoeuvring ships measured " + measured.meanKibPerSecond()
                        + " KiB/s against an allowance of " + allowed + " KiB/s");
        assertTrue(
                measured.peakSecondKibPerSecond() <= L_CAPITAL_P95_KIB_S
                        * HIGH_RATE_PRESENTATION_SHARE * CLASS_SHARE_ALLOWED,
                "peak second was " + measured.peakSecondKibPerSecond() + " KiB/s");
    }

    @Test
    @DisplayName("a tier holding a steady burn costs a fraction of a manoeuvring one")
    void aSteadyBurnCostsTheHeartbeatAndNothingElse() {
        Measurement manoeuvring = measureManoeuvre(L_CAPITAL_SHIPS);
        Measurement steady = measureSteadyBurn(L_CAPITAL_SHIPS);

        assertTrue(
                steady.meanKibPerSecond() < manoeuvring.meanKibPerSecond() / 3.0,
                "a steady burn cost " + steady.meanKibPerSecond() + " KiB/s against a manoeuvre's "
                        + manoeuvring.meanKibPerSecond());
        assertEquals(
                L_CAPITAL_SHIPS * (MEASURED_SECONDS * TICKS_PER_SECOND
                        / ThrusterPlumeCadence.HEARTBEAT_TICKS),
                steady.publications(),
                "a steady burn publishes exactly on the heartbeat");
    }

    @Test
    @DisplayName("the cadence, not the tick rate, is what bounds the cost")
    void cadenceBoundsTheCost() {
        Measurement measured = measureManoeuvre(1);

        int ceiling = (TICKS_PER_SECOND * MEASURED_SECONDS)
                / ThrusterPlumeCadence.MIN_PUBLISH_INTERVAL_TICKS + 1;
        assertTrue(
                measured.publications() <= ceiling,
                "published " + measured.publications() + " times against a ceiling of " + ceiling);
    }

    @Test
    @DisplayName("the arithmetic worst case for a tier is the one the measurement reproduces")
    void worstCaseIsWhatWasMeasured() {
        double publicationsPerSecond =
                TICKS_PER_SECOND / (double) ThrusterPlumeCadence.MIN_PUBLISH_INTERVAL_TICKS;
        double worstKibPerSecond = L_CAPITAL_SHIPS
                * ThrusterPlumePacket.wireBytes(ThrusterPlumeStyle.MAX_PLUMES_PER_SHIP)
                * publicationsPerSecond / 1024.0;

        Measurement measured = measureManoeuvre(L_CAPITAL_SHIPS);

        assertTrue(
                measured.meanKibPerSecond() <= worstKibPerSecond + 1e-6,
                "the measurement exceeded the arithmetic worst case");
        assertTrue(
                measured.meanKibPerSecond() >= worstKibPerSecond * 0.9,
                "the fixture is supposed to be the worst case: measured "
                        + measured.meanKibPerSecond() + " against " + worstKibPerSecond);
    }

    private static Measurement measureManoeuvre(int shipCount) {
        return measure(shipCount, true);
    }

    private static Measurement measureSteadyBurn(int shipCount) {
        return measure(shipCount, false);
    }

    private static Measurement measure(int shipCount, boolean manoeuvring) {
        ThrusterPlumeProjector projector = new ThrusterPlumeProjector();
        ThrusterPlumeCoordinator coordinator = new ThrusterPlumeCoordinator();
        Set<ShipKey> ships = new LinkedHashSet<>();
        for (int ship = 0; ship < shipCount; ship++) {
            ships.add(new ShipKey(ship + 1L));
        }
        long[] bytesPerSecond = new long[MEASURED_SECONDS];
        int[] publications = new int[1];
        int[] peakPlumes = new int[1];
        int[] peakPacketBytes = new int[1];
        for (int tick = 0; tick < TICKS_PER_SECOND * MEASURED_SECONDS; tick++) {
            int second = tick / TICKS_PER_SECOND;
            int currentTick = tick;
            coordinator.publish(
                    ships,
                    tick,
                    (ship, previous) -> projector.project(
                            solution(ship, manoeuvring ? currentTick : 0), previous),
                    (ship, published) -> {
                        int bytes = ThrusterPlumePacket.wireBytes(published.size());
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
    private static PropulsionSolution solution(ShipKey ship, int tick) {
        List<FeasibleActuator> feasible = new ArrayList<>(ACTUATORS);
        List<ActuatorCommand> commands = new ArrayList<>(ACTUATORS);
        for (int index = 0; index < ACTUATORS; index++) {
            ComponentKey key = new ComponentKey(index + 1L);
            ModelVector direction = new ModelVector(0.0, 0.0, 1.0);
            ActuatorDescriptor descriptor = ActuatorDescriptor.of(
                    key,
                    index % 4 == 0 ? ActuatorClass.MAIN_ENGINE
                            : ActuatorClass.MANEUVERING_THRUSTER,
                    new ModelPoint(index % 8, index / 8, -24.0),
                    direction,
                    RATED_NEWTONS,
                    Optional.empty());
            feasible.add(FeasibleActuator.of(descriptor, 1.0, 1.0));
            double throttle = 0.5 + 0.5 * Math.sin((tick + index * 3) / 5.0);
            double clamped = Math.max(0.05, Math.min(1.0, throttle));
            commands.add(new ActuatorCommand(
                    key,
                    clamped,
                    direction.scaled(RATED_NEWTONS * clamped),
                    Wrench.ZERO));
        }
        return new PropulsionSolution(
                new ShipHandle(ship, ShipEpoch.INITIAL),
                new TickStamp(tick + 1L),
                AccelerationRequest.ZERO,
                Wrench.ZERO,
                new ActuatorFeasibility(feasible, Map.of()),
                new AllocationResult(
                        Wrench.ZERO, Wrench.ZERO, Wrench.ZERO, commands, 1,
                        AllocationOutcome.ACHIEVED),
                new ActuatorGeneration(1L));
    }

    /** What one measured run cost. */
    private record Measurement(
            double meanKibPerSecond,
            double peakSecondKibPerSecond,
            int publications,
            int peakPlumes,
            int peakPacketBytes) {
    }
}
