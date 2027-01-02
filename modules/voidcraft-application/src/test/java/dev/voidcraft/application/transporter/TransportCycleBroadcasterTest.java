package dev.voidcraft.application.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.domain.transporter.TransportCycleListener;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipFault;
import dev.voidcraft.model.fault.ShipResult;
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
import dev.voidcraft.model.transporter.TransportCycleEvent;
import dev.voidcraft.model.transporter.TransportOperationId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TransportCycleBroadcasterTest {

    private static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");
    private static final ShipKey HOME = new ShipKey(1);
    private static final ShipKey AWAY = new ShipKey(2);
    private static final UUID CREW = new UUID(7, 7);

    private final Map<ShipKey, WorldPoint> positions = new HashMap<>();
    private final List<Sent> sent = new ArrayList<>();
    private final Map<ShipKey, Long> engineIds = new HashMap<>(Map.of(HOME, 901L, AWAY, 902L));
    private final TransportCycleBroadcaster broadcaster = new TransportCycleBroadcaster(new Directory(), new State(),
            ship -> java.util.Optional.ofNullable(engineIds.get(ship)),
            (dimension, anchors, radius, event) -> sent.add(new Sent(dimension, anchors, radius, event)));
    private final TransportOperationId operation = new TransportOperationId(new UUID(1, 2), 3);

    @Test
    void aWholeCycleIsSentAtItsAuthoritativeMomentsAndFollowsAMovingDeck() {
        positions.put(HOME, new WorldPoint(100, 64, 0));
        positions.put(AWAY, new WorldPoint(140, 64, 0));
        List<TransportCycleListener.Leg> legs = List.of(new TransportCycleListener.Leg(CREW, HOME,
                new ModelPoint(10.5, 5, 10.5), AWAY, new ModelPoint(12.5, 3, 8.5)));

        broadcaster.started(operation, legs, 1_000);
        assertEquals(1, sent.size());
        Sent start = sent.get(0);
        assertEquals(TransportCycleEvent.Kind.START, start.event().kind());
        assertEquals(SPACE, start.dimension());
        assertEquals(0, start.event().sequenceTick());
        assertEquals(TransportCycleBroadcaster.AUDIENCE_METRES, start.radius());
        assertEquals(new WorldPoint(102.5, 61, 2.5), start.event().legs().get(0).from().orElseThrow().at());
        assertEquals(new WorldPoint(144.5, 59, 0.5), start.event().legs().get(0).to().orElseThrow().at());
        assertEquals(List.of(start.event().legs().get(0).from().orElseThrow().at(),
                start.event().legs().get(0).to().orElseThrow().at()), start.anchors());

        broadcaster.tick(1_001);
        assertEquals(1, sent.size(), "odd ticks send nothing");
        positions.put(AWAY, new WorldPoint(150, 64, 0));
        broadcaster.tick(1_002);
        assertEquals(2, sent.size());
        Sent update = sent.get(1);
        assertEquals(TransportCycleEvent.Kind.UPDATE, update.event().kind());
        assertEquals(2, update.event().sequenceTick());
        assertEquals(new WorldPoint(154.5, 59, 0.5), update.event().legs().get(0).to().orElseThrow().at(),
                "the destination follows the moving deck");

        broadcaster.committed(operation, List.of(CREW), 1_032);
        assertEquals(TransportCycleEvent.Kind.COMMIT, sent.get(2).event().kind());
        assertEquals(32, sent.get(2).event().sequenceTick());
        broadcaster.ended(operation, true, 1_050);
        assertEquals(TransportCycleEvent.Kind.COMPLETE, sent.get(3).event().kind());
        assertEquals(0, broadcaster.activeCount());
        broadcaster.tick(1_052);
        assertEquals(4, sent.size(), "an ended operation is not sent again");
    }

    @Test
    void everyEventOfAnInvoluntaryTransportCarriesItsLookAndItsLateCommit() {
        positions.put(HOME, new WorldPoint(0, 64, 0));
        broadcaster.started(operation, List.of(new TransportCycleListener.Leg(CREW, HOME, new ModelPoint(8, 5, 8),
                HOME, new ModelPoint(8, 5, 12))), 10,
                dev.voidcraft.model.transporter.TransportOperationKind.INVOLUNTARY, 64);
        broadcaster.tick(12);
        broadcaster.ended(operation, false, 20);
        assertEquals(3, sent.size());
        for (Sent each : sent) {
            assertEquals(TransportCycleEvent.Look.INVOLUNTARY, each.event().look());
            assertEquals(64, each.event().commitTick());
        }
        sent.clear();
        broadcaster.started(operation, List.of(new TransportCycleListener.Leg(CREW, HOME, new ModelPoint(8, 5, 8),
                HOME, new ModelPoint(8, 5, 12))), 30);
        assertEquals(TransportCycleEvent.Look.STANDARD, sent.get(0).event().look());
        assertEquals(TransportCycleEvent.STANDARD_COMMIT, sent.get(0).event().commitTick());
    }

    @Test
    void anOperationEndedWithoutAMoveIsAnAbort() {
        positions.put(HOME, new WorldPoint(0, 64, 0));
        broadcaster.started(operation, List.of(new TransportCycleListener.Leg(CREW, HOME, new ModelPoint(8, 5, 8),
                HOME, new ModelPoint(8, 5, 12))), 10);
        broadcaster.ended(operation, false, 20);
        assertEquals(TransportCycleEvent.Kind.ABORT, sent.get(sent.size() - 1).event().kind());
        assertEquals(10, sent.get(sent.size() - 1).event().sequenceTick());
    }

    @Test
    void aLegWhoseShipCannotBeReadIsLeftOutAndNothingIsSentWithoutOne() {
        positions.put(HOME, new WorldPoint(0, 64, 0));
        broadcaster.started(operation, List.of(new TransportCycleListener.Leg(CREW, HOME, new ModelPoint(8, 5, 8),
                AWAY, new ModelPoint(8, 5, 12))), 10);
        assertTrue(sent.isEmpty(), "no leg could be placed, so no event: " + sent);
        assertEquals(1, broadcaster.activeCount(), "it is still followed, in case the ship comes back");
    }

    @Test
    void anOperationNothingEndedIsDroppedOnceStale() {
        positions.put(HOME, new WorldPoint(0, 64, 0));
        broadcaster.started(operation, List.of(new TransportCycleListener.Leg(CREW, HOME, new ModelPoint(8, 5, 8),
                HOME, new ModelPoint(8, 5, 12))), 10);
        broadcaster.tick(10 + TransportCycleBroadcaster.STALE_TICKS + 1);
        assertEquals(0, broadcaster.activeCount());
    }

    @Test
    void aShipEndNamesHerByTheEngineIdAndHerDeckAWorldEndNamesNone() {
        positions.put(HOME, new WorldPoint(100, 64, 0));
        DimensionKey space = SPACE;
        broadcaster.started(operation, List.of(new TransportCycleListener.Leg(CREW,
                new dev.voidcraft.model.transporter.TransportAnchor.Ship(HOME, new ModelPoint(10.5, 5, 10.5)),
                new dev.voidcraft.model.transporter.TransportAnchor.World(space, new WorldPoint(130.5, 64, 4.5)))),
                1_000);
        TransportCycleEvent.Leg leg = sent.get(0).event().legs().get(0);
        TransportCycleEvent.End from = leg.from().orElseThrow();
        assertEquals(new TransportCycleEvent.Deck(901L, 10.5, 5, 10.5), from.deck().orElseThrow(),
                "the engine's id and the feet in her own model space");
        assertEquals(new WorldPoint(102.5, 61, 2.5), from.at());
        assertEquals(java.util.Optional.empty(), leg.to().orElseThrow().deck(), "the open world has no deck");
        assertEquals(new WorldPoint(130.5, 64, 4.5), leg.to().orElseThrow().at());

        positions.put(HOME, new WorldPoint(110, 66, 0));
        broadcaster.tick(1_002);
        TransportCycleEvent.End moved = sent.get(1).event().legs().get(0).from().orElseThrow();
        assertEquals(new WorldPoint(112.5, 63, 2.5), moved.at(), "a moving ship's place follows her");
        assertEquals(new TransportCycleEvent.Deck(901L, 10.5, 5, 10.5), moved.deck().orElseThrow(),
                "and the deck does not move on her");
    }

    @Test
    void aShipTheEngineCannotNameIsSentByHerPlaceAlone() {
        positions.put(HOME, new WorldPoint(100, 64, 0));
        engineIds.remove(HOME);
        broadcaster.started(operation, List.of(new TransportCycleListener.Leg(CREW, HOME, new ModelPoint(8, 5, 8),
                HOME, new ModelPoint(8, 5, 12))), 10);
        TransportCycleEvent.Leg leg = sent.get(0).event().legs().get(0);
        assertEquals(java.util.Optional.empty(), leg.from().orElseThrow().deck());
        assertEquals(new WorldPoint(100, 61, 0), leg.from().orElseThrow().at());
    }

    @Test
    void everyEventAfterTheCommitSaysTheMoveWasMade() {
        positions.put(HOME, new WorldPoint(0, 64, 0));
        broadcaster.started(operation, List.of(new TransportCycleListener.Leg(CREW, HOME, new ModelPoint(8, 5, 8),
                HOME, new ModelPoint(8, 5, 12))), 10);
        broadcaster.tick(12);
        broadcaster.committed(operation, List.of(CREW), 42);
        broadcaster.tick(50);
        broadcaster.ended(operation, true, 60);
        List<Boolean> committed = sent.stream().map(each -> each.event().committed()).toList();
        assertEquals(List.of(false, false, true, true, true), committed,
                "START, UPDATE, COMMIT, the UPDATE a late joiner first hears, COMPLETE");
        assertEquals(40, sent.get(3).event().sequenceTick());
    }

    @Test
    void anAbortIsNeverCommitted() {
        positions.put(HOME, new WorldPoint(0, 64, 0));
        broadcaster.started(operation, List.of(new TransportCycleListener.Leg(CREW, HOME, new ModelPoint(8, 5, 8),
                HOME, new ModelPoint(8, 5, 12))), 10);
        broadcaster.ended(operation, false, 20);
        assertEquals(false, sent.get(sent.size() - 1).event().committed());
    }

    private record Sent(DimensionKey dimension, List<WorldPoint> anchors, double radius, TransportCycleEvent event) {
    }

    private ShipHandle handle(ShipKey ship) {
        return new ShipHandle(ship, ShipEpoch.INITIAL);
    }

    private final class Directory implements ShipDirectory {
        @Override
        public ShipResult<ShipHandle> resolve(ShipKey ship) {
            return positions.containsKey(ship) ? ShipResult.of(handle(ship))
                    : ShipResult.unavailable(ShipFault.of(FaultCode.SHIP_UNKNOWN));
        }

        @Override
        public ShipResult<ShipLifecycleState> stateOf(ShipKey ship) {
            return ShipResult.of(ShipLifecycleState.ACTIVE);
        }

        @Override
        public Set<ShipHandle> activeShips() {
            return Set.of();
        }
    }

    private final class State implements ShipStatePort {
        @Override
        public ShipResult<ShipFrame> frameOf(ShipHandle ship) {
            return ShipResult.of(new ShipFrame(SPACE, new ModelPoint(8, 8, 8), positions.get(ship.ship()),
                    Rotation.IDENTITY, 1.0));
        }

        @Override
        public ShipResult<ShipKinematics> kinematicsOf(ShipHandle ship) {
            return ShipResult.unavailable(ShipFault.of(FaultCode.SHIP_UNKNOWN));
        }
    }
}
