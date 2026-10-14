package dev.voidcraft.replication.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.sensor.KnowledgeProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.sensor.TacticalPictureProjection;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.model.sensor.SharePolicy;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0066 D1 and D2: whose picture a ship's screens show, and who is shown it. */
class TacticalPicturesTest {

    private static final ShipKey ENDEAVOUR = new ShipKey(1L);
    private static final ShipKey RAIDER = new ShipKey(2L);

    private static ObserverContext seat(long id, ShipKey ship, StationRole role) {
        return new ObserverContext(new ObserverId(id), new ActorKey(100L + id), ship, role, 0L,
                Set.of(CommandDomain.WEAPONS), SharePolicy.CREW);
    }

    private static ScienceProjection reportTagged(InterferenceBand band) {
        return new ScienceProjection(KnowledgeProjection.empty(), List.of(), Optional.empty(), List.of(), band,
                Optional.empty());
    }

    @Test
    @DisplayName("the source is the ship's first-seated Tactical seat; other roles and other ships are not")
    void sources() {
        ObserverContext helm = seat(1, ENDEAVOUR, StationRoles.HELM);
        ObserverContext secondTactical = seat(9, ENDEAVOUR, StationRoles.TACTICAL);
        ObserverContext firstTactical = seat(4, ENDEAVOUR, StationRoles.TACTICAL);
        ObserverContext raiderScience = seat(2, RAIDER, StationRoles.SCIENCE);
        Map<ShipKey, ObserverContext> sources =
                TacticalPictures.sources(List.of(helm, secondTactical, firstTactical, raiderScience));
        assertEquals(firstTactical, sources.get(ENDEAVOUR));
        assertFalse(sources.containsKey(RAIDER), "a Science seat is not the Tactical picture");
    }

    @Test
    @DisplayName("a single-seat ship's Conn is her picture; a Tactical seat still wins where both exist")
    void connSources() {
        ObserverContext raiderConn = seat(3, RAIDER, StationRoles.CONN);
        ObserverContext earlyConn = seat(1, ENDEAVOUR, StationRoles.CONN);
        ObserverContext lateTactical = seat(8, ENDEAVOUR, StationRoles.TACTICAL);
        Map<ShipKey, ObserverContext> sources =
                TacticalPictures.sources(List.of(raiderConn, earlyConn, lateTactical));
        assertEquals(raiderConn, sources.get(RAIDER), "a ship with no Tactical seat shows her Conn's picture");
        assertEquals(lateTactical, sources.get(ENDEAVOUR), "a Tactical seat outranks a Conn seated first");
    }

    @Test
    @DisplayName("a ship shows its source's own report; a ship with no Tactical seat is unmanned")
    void pictures() {
        ObserverContext tactical = seat(4, ENDEAVOUR, StationRoles.TACTICAL);
        ScienceProjection report = reportTagged(InterferenceBand.SEVERE);
        Map<ShipKey, TacticalPictureProjection> pictures = TacticalPictures.pictures(List.of(ENDEAVOUR, RAIDER),
                Map.of(ENDEAVOUR, tactical), context -> context.equals(tactical) ? report : null);
        assertEquals(TacticalPictureProjection.of(report), pictures.get(ENDEAVOUR));
        assertEquals(TacticalPictureProjection.UNMANNED, pictures.get(RAIDER));
    }

    @Test
    @DisplayName("only an online player aboard the ship and within reach of one of its live screens is shown it")
    void recipients() {
        BlockCell screen = new BlockCell(0, 3, 12);
        Map<Long, ShipKey> aboard = new LinkedHashMap<>();
        aboard.put(10L, ENDEAVOUR);
        aboard.put(11L, ENDEAVOUR);
        aboard.put(12L, ENDEAVOUR);
        aboard.put(13L, RAIDER);
        Map<Long, ShipKey> shown = TacticalPictures.recipients(aboard,
                actor -> actor != 12L,
                ship -> ship.equals(ENDEAVOUR) ? List.of(screen) : List.of(),
                (actor, ship, cell) -> actor == 10L || actor == 12L || actor == 13L);
        assertEquals(Map.of(10L, ENDEAVOUR), shown,
                "11 is aboard but out of reach, 12 is offline, 13's ship has no live screen");
    }

    @Test
    @DisplayName("an occupied chair is read by crew beside it aboard her, never by its occupant or another ship's")
    void chairReaders() {
        BlockCell chair = new BlockCell(0, 3, 4);
        Map<Long, ShipKey> aboard = new LinkedHashMap<>();
        aboard.put(20L, ENDEAVOUR);
        aboard.put(21L, ENDEAVOUR);
        aboard.put(22L, ENDEAVOUR);
        aboard.put(23L, ENDEAVOUR);
        aboard.put(24L, RAIDER);
        Map<Long, ShipKey> shown = TacticalPictures.chairReaders(aboard,
                actor -> actor != 23L,
                Set.of(21L),
                ship -> List.of(new BlockCell(0, 3, 12)),
                Map.of(ENDEAVOUR, List.of(chair)),
                (actor, ship, cell) -> actor != 22L && ship.equals(ENDEAVOUR) && cell.equals(chair));
        assertEquals(Map.of(20L, ENDEAVOUR), shown,
                "21 sits in it, 22 stands out of reach, 23 is offline, 24 is aboard a ship with no occupied chair");
        assertEquals(Map.of(), TacticalPictures.chairReaders(aboard, actor -> true, Set.of(),
                ship -> List.of(new BlockCell(0, 3, 12)), Map.of(), (actor, ship, cell) -> true),
                "no occupied chair, no reader through one");
        assertEquals(Map.of(), TacticalPictures.chairReaders(aboard, actor -> true, Set.of(), ship -> List.of(),
                Map.of(ENDEAVOUR, List.of(chair), RAIDER, List.of(chair)), (actor, ship, cell) -> true),
                "a ship with no live screen has no chair readers: a single-seat craft's pilot's report stays theirs");
        assertTrue(TacticalPictures.CHAIR_READ_RADIUS_METRES < TacticalPictures.DISPLAY_READ_RADIUS_METRES,
                "a chair is read from beside it, a wall screen from across the bridge");
    }

    @Test
    @DisplayName("the cadence sends once, holds an unchanged picture, and goes out at once when manning changes")
    void cadence() {
        TacticalPictureCadence cadence = new TacticalPictureCadence();
        TacticalPictureProjection manned = TacticalPictureProjection.of(reportTagged(InterferenceBand.NONE));
        assertTrue(cadence.due(10L, ENDEAVOUR, manned, 100L));
        cadence.sent(10L, ENDEAVOUR, manned, 100L);
        assertFalse(cadence.due(10L, ENDEAVOUR, manned, 101L), "nothing changed");
        assertTrue(cadence.due(10L, ENDEAVOUR, TacticalPictureProjection.UNMANNED, 101L),
                "an unmanned bridge is said at once even though its picture equals an empty one");
        assertTrue(cadence.due(10L, RAIDER, manned, 101L), "another ship's screens are a new picture");
        assertEquals(Set.of(10L), cadence.retain(Set.of()), "a reader who left is told once");
        assertEquals(Set.of(), cadence.retain(Set.of()));
    }
}
