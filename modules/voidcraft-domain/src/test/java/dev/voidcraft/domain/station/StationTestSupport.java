package dev.voidcraft.domain.station;

import dev.voidcraft.domain.ship.ProximityQuery;
import dev.voidcraft.domain.ship.ProximityVerdict;
import dev.voidcraft.domain.ship.ShipProximityPort;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.LinkedHashMap;
import java.util.Map;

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
}
