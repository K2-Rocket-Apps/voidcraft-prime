package dev.voidcraft.application.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.match.MatchSides;
import dev.voidcraft.domain.match.SideId;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.atmosphere.CompartmentAggregates;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.transporter.TransporterRules;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RulesTransportBoardingTest {

    private static final ShipKey RED = new ShipKey(1);
    private static final ShipKey BLUE = new ShipKey(2);
    private static final ShipKey STRAY = new ShipKey(3);
    private static final MatchSides SIDES = new MatchSides() {
        @Override
        public Optional<SideId> sideOf(ShipKey ship) {
            return ship.equals(RED) ? Optional.of(new SideId("red"))
                    : ship.equals(BLUE) ? Optional.of(new SideId("blue")) : Optional.empty();
        }

        @Override
        public Optional<ShipKey> crewShipOf(ActorKey actor) {
            return Optional.empty();
        }
    };

    private boolean live;
    private TransporterRules rules = TransporterRules.DEFAULTS;

    private RulesTransportBoarding boarding() {
        CompartmentId breached = new CompartmentId(1);
        CompartmentId sealed = new CompartmentId(2);
        return new RulesTransportBoarding(() -> rules, SIDES, () -> live, ship -> Optional.of(
                new CompartmentPublishedView(ship, 1, true, false, Map.of(
                        breached, new CompartmentAggregates(10, 10, true, new BlockCell(0, 1, 0)),
                        sealed, new CompartmentAggregates(10, 10, false, new BlockCell(5, 1, 0))), Map.of(),
                        cell -> cell.x() < 3 ? Optional.of(breached) : Optional.of(sealed))));
    }

    @Test
    void theRulesDecideWhoMayBoardWhomInAndOutOfAMatch() {
        RulesTransportBoarding boarding = boarding();
        assertTrue(boarding.allows(RED, BLUE), "opposing sides, outside a match, by default");
        assertFalse(boarding.allows(RED, STRAY), "a ship of no side");
        live = true;
        assertFalse(boarding.allows(RED, BLUE), "a Fleet Battle boards nobody by default");
        rules = new TransporterRules(TransporterRules.Boarding.OFF, TransporterRules.Boarding.OPPOSING_SIDES, false,
                64);
        assertTrue(boarding.allows(RED, BLUE));
        live = false;
        assertFalse(boarding.allows(RED, BLUE), "OFF outside a match");
        rules = new TransporterRules(TransporterRules.Boarding.ON, TransporterRules.Boarding.OFF, false, 64);
        assertTrue(boarding.allows(RED, STRAY));
    }

    @Test
    void onlyARoomOpenToSpaceIsKnownToBoarders() {
        RulesTransportBoarding boarding = boarding();
        assertTrue(boarding.disclosed(RED, BLUE, new BlockCell(1, 0, 0)));
        assertFalse(boarding.disclosed(RED, BLUE, new BlockCell(6, 0, 0)));
    }

    @Test
    @DisplayName("Amendment 15: a reactor room is no_transport by default, and near a station during a LIVE match")
    void forbiddenLandings() {
        RulesTransportBoarding boarding = boarding()
                .useReactors(ship -> java.util.List.of(new BlockCell(9, 1, 0)))
                .useStations(ship -> java.util.List.of(new BlockCell(1, 1, 3)));
        assertEquals(Optional.of(dev.voidcraft.model.transporter.TransportFaultCode.NO_TRANSPORT_ROOM),
                boarding.forbidden(RED, BLUE, new BlockCell(6, 0, 0)), "the sealed room holds the reactor");
        assertEquals(Optional.empty(), boarding.forbidden(RED, BLUE, new BlockCell(1, 0, 0)), "outside a match");
        live = true;
        assertEquals(Optional.of(dev.voidcraft.model.transporter.TransportFaultCode.PROTECTED_SPAWN),
                boarding.forbidden(RED, BLUE, new BlockCell(1, 0, 1)), "within 2 cells of a station");
        assertEquals(Optional.empty(), boarding.forbidden(RED, BLUE, new BlockCell(1, 0, -3)));
        rules = new TransporterRules(TransporterRules.Boarding.ON, TransporterRules.Boarding.ON, false, 64, false,
                false, false);
        assertEquals(Optional.empty(), boarding.forbidden(RED, BLUE, new BlockCell(6, 0, 3)),
                "the rule turned off, and far from the station");
    }

    @Test
    @DisplayName("Issue #473: rooms numbered afresh at the same topology version move no reactor room")
    void aRepublishedTopologyKeepsTheReactorRoom() {
        CompartmentPublishedView[] published = {numbered(new CompartmentId(1), new CompartmentId(2))};
        int[] built = {0};
        RulesTransportBoarding boarding = new RulesTransportBoarding(() -> rules, SIDES, () -> live,
                ship -> Optional.of(published[0])).useReactors(ship -> {
                    built[0]++;
                    return java.util.List.of(new BlockCell(9, 1, 0));
                });
        for (int publication = 1; publication <= 2; publication++) {
            for (int asked = 0; asked < 3; asked++) {
                assertEquals(Optional.of(dev.voidcraft.model.transporter.TransportFaultCode.NO_TRANSPORT_ROOM),
                        boarding.forbidden(RED, BLUE, new BlockCell(6, 0, 0)),
                        "the reactor's room, publication " + publication);
                assertEquals(Optional.empty(), boarding.forbidden(RED, BLUE, new BlockCell(1, 0, 0)),
                        "the room beside it, publication " + publication);
            }
            assertEquals(publication, built[0], "her reactor rooms are found once a publication, not once a question");
            published[0] = numbered(new CompartmentId(2), new CompartmentId(1));
        }
    }

    @Test
    @DisplayName("nothing is kept of a ship that is gone, so her topology is not either")
    void aShipThatIsGoneIsForgotten() {
        CompartmentPublishedView view = numbered(new CompartmentId(1), new CompartmentId(2));
        int[] built = {0};
        RulesTransportBoarding boarding = new RulesTransportBoarding(() -> rules, SIDES, () -> live,
                ship -> Optional.of(view)).useReactors(ship -> {
                    built[0]++;
                    return java.util.List.of(new BlockCell(9, 1, 0));
                });
        boarding.forbidden(RED, BLUE, new BlockCell(6, 0, 0));
        boarding.forget(BLUE);
        boarding.forbidden(RED, BLUE, new BlockCell(6, 0, 0));
        assertEquals(2, built[0], "her rooms are found anew");
    }

    /** The two rooms of {@link #boarding()}, at one version whatever their numbers are. */
    private static CompartmentPublishedView numbered(CompartmentId breached, CompartmentId sealed) {
        return new CompartmentPublishedView(BLUE, 1, true, false, Map.of(
                breached, new CompartmentAggregates(10, 10, true, new BlockCell(0, 1, 0)),
                sealed, new CompartmentAggregates(10, 10, false, new BlockCell(5, 1, 0))), Map.of(),
                cell -> Optional.of(cell.x() < 3 ? breached : sealed));
    }
}
