package dev.voidcraft.domain.lock;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipFault;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.lock.LockQualityView;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Set;
import java.util.function.LongUnaryOperator;
import org.junit.jupiter.api.Test;

class DefaultLockQualityProviderTest {

    @Test
    void closeTargetHasHigherQualityThanFarTarget() {
        FakeShipState state = new FakeShipState(1L, key -> key == 2L ? 50L : 490L);
        FakeShipDirectory ships = new FakeShipDirectory(2L, 3L);
        DefaultLockQualityProvider provider = new DefaultLockQualityProvider(state, ships, 500);
        ShipHandle observer = handle(1L);
        TickStamp tick = new TickStamp(1L);

        LockQualityView near = provider.query(observer, new TargetRef(new ShipKey(2L)), tick);
        LockQualityView far = provider.query(observer, new TargetRef(new ShipKey(3L)), tick);

        assertTrue(near.quality().partsPerThousand() > far.quality().partsPerThousand());
    }

    @Test
    void beyondMaxRangeQualityIsZero() {
        FakeShipState state = new FakeShipState(1L, key -> 10_000L);
        FakeShipDirectory ships = new FakeShipDirectory(2L);
        DefaultLockQualityProvider provider = new DefaultLockQualityProvider(state, ships, 500);

        LockQualityView view = provider.query(handle(1L), new TargetRef(new ShipKey(2L)), new TickStamp(1L));

        assertTrue(view.quality().isLost());
    }

    @Test
    void targetShipNotLiveHasNoLockQuality() {
        FakeShipState state = new FakeShipState(1L, key -> {
            throw new AssertionError("kinematics must not be queried for a target that is not live");
        });
        FakeShipDirectory ships = new FakeShipDirectory();
        DefaultLockQualityProvider provider = new DefaultLockQualityProvider(state, ships, 500);

        LockQualityView view = provider.query(handle(1L), new TargetRef(new ShipKey(2L)), new TickStamp(1L));

        assertTrue(view.quality().isLost());
    }

    private static ShipHandle handle(long value) {
        return new ShipHandle(new ShipKey(value), ShipEpoch.INITIAL);
    }

    private static ShipKinematics kinematicsAt(ShipHandle ship, WorldPoint point) {
        ShipFrame frame = new ShipFrame(
                new DimensionKey("minecraft", "overworld"), ModelPoint.ORIGIN, point, Rotation.IDENTITY, 1.0);
        return new ShipKinematics(
                ship,
                frame,
                new MassProperties(1000.0, ModelPoint.ORIGIN),
                new InertiaTensor(1000.0, 0, 0, 0, 1000.0, 0, 0, 0, 1000.0),
                WorldVector.ZERO,
                WorldVector.ZERO,
                new TickStamp(1L),
                1L);
    }

    /**
     * A ship-state fake whose observer sits fixed at the world origin, so that only the target's
     * distance from the observer varies per scenario. {@code ShipStatePort} is not a functional
     * interface — it declares both {@code frameOf} and {@code kinematicsOf} — so a concrete fake is
     * needed rather than a lambda.
     */
    private static final class FakeShipState implements ShipStatePort {

        private final long observerShipKeyValue;
        private final LongUnaryOperator targetDistanceMetres;

        FakeShipState(long observerShipKeyValue, LongUnaryOperator targetDistanceMetres) {
            this.observerShipKeyValue = observerShipKeyValue;
            this.targetDistanceMetres = targetDistanceMetres;
        }

        @Override
        public ShipResult<ShipFrame> frameOf(ShipHandle ship) {
            throw new UnsupportedOperationException("not needed by DefaultLockQualityProviderTest");
        }

        @Override
        public ShipResult<ShipKinematics> kinematicsOf(ShipHandle ship) {
            long keyValue = ship.ship().value();
            long distance = keyValue == observerShipKeyValue ? 0L : targetDistanceMetres.applyAsLong(keyValue);
            return ShipResult.of(kinematicsAt(ship, new WorldPoint(0, 0, distance)));
        }
    }

    /** A directory fake where only the given ship keys are live. */
    private static final class FakeShipDirectory implements ShipDirectory {

        private final Set<Long> liveShipKeyValues;

        FakeShipDirectory(Long... liveShipKeyValues) {
            this.liveShipKeyValues = Set.of(liveShipKeyValues);
        }

        @Override
        public ShipResult<ShipHandle> resolve(ShipKey ship) {
            return liveShipKeyValues.contains(ship.value())
                    ? ShipResult.of(new ShipHandle(ship, ShipEpoch.INITIAL))
                    : ShipResult.unavailable(ShipFault.of(FaultCode.SHIP_NOT_LOADED));
        }

        @Override
        public ShipResult<ShipLifecycleState> stateOf(ShipKey ship) {
            throw new UnsupportedOperationException("not needed by DefaultLockQualityProviderTest");
        }

        @Override
        public Set<ShipHandle> activeShips() {
            throw new UnsupportedOperationException("not needed by DefaultLockQualityProviderTest");
        }
    }
}
