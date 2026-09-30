package dev.voidcraft.replication.sensor;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.lock.LockProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.sensor.ScienceProjectionCodec;
import dev.voidcraft.domain.lock.LockRecord;
import dev.voidcraft.domain.lock.LockRegistry;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.domain.targeting.TargetSolution;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.lock.LockCause;
import dev.voidcraft.model.lock.LockCycle;
import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.lock.LockTuning;
import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.DecayPolicy;
import dev.voidcraft.model.sensor.ScanThresholds;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.replication.lock.LockProjector;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #36's payload threat model for locks, on {@code SensorPayloadSecrecyTest}'s method and
 * beside it: every secret is a distinctive 64-bit value, the real Science report is encoded through
 * the production codec, and the bytes are scanned for it at every alignment.
 *
 * <p>The claim under test is the one the whole subsystem rests on. A lock is the only place the
 * server holds a live, per-tick association between a seat and a specific enemy hull, and it holds
 * that hull's {@code ShipKey} and the believed aim point guidance steers by. None of it may reach a
 * client, in any lock state, at any scan depth, for any station role. {@code voidcraft-contract}'s
 * classpath is what makes that structural — {@code LockRecord} and {@code TargetSolution} are not
 * on it — and this is the crude, direct check that the structure was not worked around.
 */
class LockPayloadSecrecyTest {

    /**
     * Four distinctive target identities, one per lock state a seat can hold a record in. Minted
     * high on purpose, for the reason {@code SweepWorld} gives about component keys: a key of 1 or
     * 2 is seven zero bytes and a small one, a sequence that occurs by chance in almost any
     * payload, so the test would fail on encoding noise rather than on a leak.
     */
    private static final ShipKey[] SECRET_TARGETS = {
        new ShipKey(0x00C3_51D0_7A2B_0011L),
        new ShipKey(0x00C3_51D0_7A2B_0022L),
        new ShipKey(0x00C3_51D0_7A2B_0033L),
        new ShipKey(0x00C3_51D0_7A2B_0044L),
    };

    private static final LockState[] HELD_STATES = {
        LockState.ACQUIRING, LockState.LOCKED, LockState.DEGRADED, LockState.BROKEN,
    };

    /** The believed northing of every lock's aim point: the number a decoy exists to move. */
    private static final double SECRET_AIM_NORTHING = -7_431_552.5;

    private final ScienceProjectionCodec codec = new ScienceProjectionCodec();
    private final ContactProjector contactProjector = new ContactProjector(DecayPolicy.DEFAULT);
    private final ScienceProjector scienceProjector = new ScienceProjector(ScanThresholds.DEFAULT);
    private final LockProjector lockProjector = new LockProjector();

    /** Whether an eight-byte value appears anywhere in a payload, at any alignment. */
    private static boolean contains(byte[] payload, long secret) {
        byte[] needle = new byte[Long.BYTES];
        for (int index = 0; index < Long.BYTES; index++) {
            needle[index] = (byte) (secret >>> (56 - 8 * index));
        }
        outer:
        for (int start = 0; start + needle.length <= payload.length; start++) {
            for (int index = 0; index < needle.length; index++) {
                if (payload[start + index] != needle[index]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    private static LockRecord lockOn(
            ObserverContext observer, ShipKey target, LockState state, long token, int interference) {
        boolean guiding = state.guiding();
        TargetSolution solution = new TargetSolution(
                target,
                new ContactToken(token),
                ScanTier.BETTER,
                new Confidence(700),
                4,
                new WorldPoint(0.0, 64.0, SECRET_AIM_NORTHING),
                new WorldVector(0.0, 0.0, -31.0),
                12.0,
                40.0,
                new LockQuality(700),
                Optional.empty(),
                new TickStamp(100L));
        return new LockRecord(
                observer.id(),
                target,
                new ContactToken(token),
                new LockCycle(state, state == LockState.LOCKED ? 1000 : 500, 20, 30),
                interference,
                guiding ? 640 : 0,
                Optional.of(solution),
                guiding ? LockCause.SUSTAINED : LockCause.INTERFERENCE,
                new TickStamp(10L),
                new TickStamp(100L),
                4L);
    }

    private LockRegistry registryFor(ObserverContext observer) {
        LockRegistry registry =
                new LockRegistry(new LockTuning(420, 300, 120, 30, 50, 40, 100, 600, 600, 500, 8));
        for (int index = 0; index < HELD_STATES.length; index++) {
            registry.put(lockOn(
                    observer, SECRET_TARGETS[index], HELD_STATES[index], 5100L + index,
                    200 * index));
        }
        return registry;
    }

    /** One whole encoded Science report for a role, after a sweep of the given length. */
    private byte[] payloadFor(StationRole role, int sweepTicks, int suiteInterferencePermille) {
        SweepWorld world = SweepWorld.engagement();
        ObserverContext observer = world.seat(1L, role);
        world.run(10L, sweepTicks);
        return payloadFor(world, observer, sweepTicks, suiteInterferencePermille);
    }

    private byte[] payloadFor(
            SweepWorld world, ObserverContext observer, int sweepTicks, int suiteInterferencePermille) {
        ObserverKnowledge knowledge = world.ledger.knowledgeOf(observer.id()).orElseThrow();
        TickStamp now = new TickStamp(10L + sweepTicks);
        return codec.encode(new ScienceProjection(
                contactProjector.project(knowledge, now),
                scienceProjector.progress(knowledge, Optional.empty()),
                Optional.empty(),
                lockProjector.project(registryFor(observer), observer.id()),
                lockProjector.bandOf(suiteInterferencePermille),
                Optional.empty()));
    }

    @Test
    @DisplayName("the fixture really does put four locks, in four states, on the wire")
    void theFixtureIsNotVacuous() {
        ScienceProjection decoded = codec.decode(payloadFor(StationRoles.SCIENCE, 400, 880));

        assertEquals(HELD_STATES.length, decoded.locks().size());
        List<LockState> states = new ArrayList<>();
        for (LockProjection lock : decoded.locks()) {
            states.add(lock.state());
        }
        assertTrue(states.containsAll(List.of(
                LockState.ACQUIRING, LockState.LOCKED, LockState.DEGRADED, LockState.BROKEN)));
        assertEquals(InterferenceBand.SEVERE, decoded.interference());
        assertFalse(decoded.knowledge().contacts().isEmpty(), "the sweep should have found the target");
    }

    @Test
    @DisplayName("no locked ship's identity reaches any client, in any state, at any role or depth")
    void aLockedTargetsShipKeyNeverReachesTheWire() {
        for (StationRole role : StationRoles.builtIn()) {
            for (int sweepTicks : new int[] {20, 120, 400}) {
                byte[] payload = payloadFor(role, sweepTicks, 420);
                for (ShipKey target : SECRET_TARGETS) {
                    assertFalse(contains(payload, target.value()),
                            role + " received a locked ship's key after " + sweepTicks + " ticks");
                }
            }
        }
    }

    @Test
    @DisplayName("the believed aim point a lock steers by never reaches the wire either")
    void theBelievedAimPointNeverReachesTheWire() {
        long northingBits = Double.doubleToLongBits(SECRET_AIM_NORTHING);
        for (StationRole role : StationRoles.builtIn()) {
            byte[] payload = payloadFor(role, 400, 420);
            assertFalse(contains(payload, northingBits),
                    role + " received the believed aim point a decoy exists to move");
        }
    }

    @Test
    @DisplayName("the suite interference band carries a band and not a strength")
    void theInterferenceBandCarriesNoStrength() {
        // Two strengths inside the same band, read off one world so the only thing that differs
        // is the measured permille. If the report carried it these would differ — and a strength
        // inverts to a range on the emitter, which is the one thing a jammed crew must not learn.
        SweepWorld world = SweepWorld.engagement();
        ObserverContext observer = world.seat(1L, StationRoles.SCIENCE);
        world.run(10L, 400);
        byte[] weaker = payloadFor(world, observer, 400, 360);
        byte[] stronger = payloadFor(world, observer, 400, 690);
        assertArrayEquals(weaker, stronger);
        assertEquals(InterferenceBand.MODERATE, codec.decode(weaker).interference());
    }

    @Test
    @DisplayName("a per-lock band carries no strength either, however hard the jamming")
    void aPerLockBandCarriesNoStrength() {
        SweepWorld world = SweepWorld.engagement();
        ObserverContext observer = world.seat(1L, StationRoles.TACTICAL);
        LockRegistry lighter =
                new LockRegistry(new LockTuning(420, 300, 120, 30, 50, 40, 100, 600, 600, 500, 8));
        LockRegistry heavier =
                new LockRegistry(new LockTuning(420, 300, 120, 30, 50, 40, 100, 600, 600, 500, 8));
        lighter.put(lockOn(observer, SECRET_TARGETS[0], LockState.LOCKED, 5100L, 720));
        heavier.put(lockOn(observer, SECRET_TARGETS[0], LockState.LOCKED, 5100L, 995));

        assertEquals(
                lockProjector.project(lighter, observer.id()),
                lockProjector.project(heavier, observer.id()));
    }
}
