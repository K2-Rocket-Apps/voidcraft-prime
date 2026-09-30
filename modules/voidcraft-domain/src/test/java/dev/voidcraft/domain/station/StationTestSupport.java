package dev.voidcraft.domain.station;

import dev.voidcraft.domain.ship.ProximityQuery;
import dev.voidcraft.domain.ship.ProximityVerdict;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipProximityPort;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.domain.ship.ShipStructureListener;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.CommittedPlan;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipFault;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationFault;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Shared fixtures for the station protocol tests.
 */
final class StationTestSupport {

    static final ShipKey SHIP_KEY = new ShipKey(1);
    static final ShipHandle SHIP = new ShipHandle(SHIP_KEY, ShipEpoch.INITIAL);
    static final BlockCell BRIDGE = new BlockCell(0, 0, 0);
    static final BlockCell ENGINE_ROOM = new BlockCell(0, 0, 20);

    private StationTestSupport() {
    }

    /** Handler fixture for a declared kind a neighbouring subsystem suite never submits. */
    static StationCommandHandler unexercised(StationCommandKind kind) {
        return new StationCommandHandler() {
            @Override
            public StationCommandKind kind() {
                return kind;
            }

            @Override
            public boolean accepts(CommandPayload payload, CommandTarget target) {
                return true;
            }

            @Override
            public Optional<StationFault> apply(AdmittedCommand command) {
                return Optional.empty();
            }
        };
    }

    /**
     * A proximity port whose crew a test can move between calls.
     *
     * <p>It answers the same shape of question the real adapters do — a verdict, never a position
     * — so a test cannot accidentally prove something about the protocol that only holds because
     * the fixture handed back coordinates the live port never would.
     */
    static final class MovableCrew implements ShipProximityPort {

        private final Map<ActorKey, BlockCell> positions = new LinkedHashMap<>();

        void place(ActorKey actor, BlockCell cell) {
            positions.put(actor, cell);
        }

        void remove(ActorKey actor) {
            positions.remove(actor);
        }

        @Override
        public ShipResult<ProximityVerdict> evaluate(ProximityQuery query) {
            BlockCell standingOn = positions.get(query.actor());
            if (standingOn == null) {
                return ShipResult.of(ProximityVerdict.NOT_PRESENT);
            }
            double distance = standingOn.centreInModel()
                    .minus(query.station().centreInModel())
                    .length();
            return ShipResult.of(distance <= query.radiusMetres()
                    ? ProximityVerdict.WITHIN
                    : ProximityVerdict.OUT_OF_RANGE);
        }
    }

    /**
     * A single fixed-frame ship for every port {@code DamageEngine} needs, so a weapon handler
     * registered purely to satisfy {@code StationCommandBus.start()}'s completeness invariant does
     * not need its own copy of this wiring in every test file.
     */
    static final class SingleShipPorts implements ShipDirectory, ShipStatePort, ShipBlockPort {

        private final ShipHandle handle;
        private final dev.voidcraft.model.space.ShipFrame frame;

        SingleShipPorts(ShipHandle handle, dev.voidcraft.model.space.ShipFrame frame) {
            this.handle = handle;
            this.frame = frame;
        }

        @Override
        public ShipResult<ShipHandle> resolve(ShipKey ship) {
            return ship.equals(handle.ship())
                    ? ShipResult.of(handle)
                    : ShipResult.unavailable(ShipFault.of(FaultCode.SHIP_UNKNOWN));
        }

        @Override
        public ShipResult<ShipLifecycleState> stateOf(ShipKey ship) {
            return ShipResult.of(ShipLifecycleState.ACTIVE);
        }

        @Override
        public Set<ShipHandle> activeShips() {
            return Set.of(handle);
        }

        @Override
        public ShipResult<dev.voidcraft.model.space.ShipFrame> frameOf(ShipHandle ship) {
            return ShipResult.of(frame);
        }

        @Override
        public ShipResult<ShipKinematics> kinematicsOf(ShipHandle ship) {
            throw new UnsupportedOperationException("not needed by station handler tests");
        }

        @Override
        public ShipResult<BlockRegion> extentOf(ShipHandle ship) {
            // No extent: the own-hull walk runs its full reach, as it did before it was clipped to one.
            return ShipResult.unavailable(dev.voidcraft.model.fault.ShipFault.of(
                    dev.voidcraft.model.fault.FaultCode.SHIP_NOT_LOADED, ship));
        }

        @Override
        public long maxSampleRegionCells() {
            return 32_768L;
        }

        @Override
        public ShipResult<BlockSample> sample(ShipHandle ship, BlockCell cell) {
            return ShipResult.of(BlockSample.empty(cell));
        }

        @Override
        public ShipResult<List<BlockSample>> sampleRegion(ShipHandle ship, BlockRegion region) {
            throw new UnsupportedOperationException("not needed by station handler tests");
        }

        @Override
        public ShipResult<CommittedPlan> commit(BlockMutationPlan plan) {
            throw new UnsupportedOperationException("not needed by station handler tests");
        }

        @Override
        public ShipResult<CommittedPlan> commitWithoutStructureNotification(BlockMutationPlan plan) {
            throw new UnsupportedOperationException("not needed by station handler tests");
        }

        @Override
        public void addStructureListener(ShipStructureListener listener) {
            // no-op
        }
    }
}
