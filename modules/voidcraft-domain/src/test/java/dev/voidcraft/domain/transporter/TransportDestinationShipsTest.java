package dev.voidcraft.domain.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ewar.DecoyIdentity;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.transporter.TransportFaultCode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0152 Amendment 24: the console offers what her sensors hold, and says why a ship cannot be chosen. */
class TransportDestinationShipsTest {

    private static final ShipKey OURS = new ShipKey(1);
    private static final WorldPoint HERE = new WorldPoint(0, 64, 0);

    /** Rules over a little world: true positions, hostiles, boarding and landings. */
    private static final class World implements TransportDestinationShips.Rules {
        final Map<ShipKey, WorldPoint> at = new HashMap<>();
        final Set<ShipKey> hostiles = new HashSet<>();
        final Set<ShipKey> boardable = new HashSet<>();
        final Set<ShipKey> landings = new HashSet<>();

        World() {
            at.put(OURS, HERE);
        }

        ShipKey ship(long id, double x, boolean landing) {
            ShipKey ship = new ShipKey(id);
            at.put(ship, new WorldPoint(x, 64, 0));
            if (landing) {
                landings.add(ship);
            }
            return ship;
        }

        @Override
        public boolean hostile(ShipKey from, ShipKey to) {
            return hostiles.contains(to);
        }

        @Override
        public boolean mayBoard(ShipKey from, ShipKey to) {
            return boardable.contains(to);
        }

        @Override
        public boolean hasLanding(ShipKey ship) {
            return landings.contains(ship);
        }
    }

    private static TransportDestinationShips.Sensed seen(ShipKey ship, World world) {
        return new TransportDestinationShips.Sensed(ship, ContactState.TRACKED, Optional.of(world.at.get(ship)));
    }

    @Test
    @DisplayName("a ship the engine knows but her sensors do not hold is never offered (the root cause)")
    void onlyWhatHerSensorsHold() {
        World world = new World();
        ShipKey held = world.ship(2, 200, true);
        world.ship(3, 150, true);
        List<TransportDestinationShips.Candidate> offered = TransportDestinationShips.of(OURS, Optional.of(HERE),
                List.of(seen(held, world)), 1_024, world);
        assertEquals(List.of(OURS, held), offered.stream().map(TransportDestinationShips.Candidate::ship).toList(),
                "her own first, then only the contact; the unseen ship nearer to her is not listed");
        assertTrue(offered.get(0).own());
        assertEquals(1, TransportDestinationShips.of(OURS, Optional.of(HERE), List.of(), 1_024, world).size(),
                "with nothing held, only her own ship");
    }

    @Test
    @DisplayName("a friendly ship without a pad is offered and choosable once a landing site is known")
    void noPadsNeeded() {
        World world = new World();
        ShipKey bare = world.ship(2, 100, false);
        TransportDestinationShips.Candidate surveying = TransportDestinationShips.of(OURS, Optional.of(HERE),
                List.of(seen(bare, world)), 1_024, world).get(1);
        assertEquals(Optional.of(TransportFaultCode.TARGET_NOT_READY), surveying.unavailable(),
                "listed while her sites are surveyed");
        world.landings.add(bare);
        assertTrue(TransportDestinationShips.of(OURS, Optional.of(HERE), List.of(seen(bare, world)), 1_024, world)
                .get(1).available(), "no transporter equipment of her own is needed");
    }

    @Test
    @DisplayName("out of reach, hostile without boarding rules, or only a stale memory: listed with its reason")
    void reasons() {
        World world = new World();
        ShipKey far = world.ship(2, 2_000, true);
        ShipKey hostile = world.ship(3, 50, true);
        ShipKey boardable = world.ship(4, 60, false);
        ShipKey stale = world.ship(5, 70, true);
        world.hostiles.add(hostile);
        world.hostiles.add(boardable);
        world.boardable.add(boardable);
        List<TransportDestinationShips.Sensed> picture = new ArrayList<>(List.of(seen(far, world),
                seen(hostile, world), seen(boardable, world),
                new TransportDestinationShips.Sensed(stale, ContactState.STALE, Optional.of(world.at.get(stale)))));
        Map<ShipKey, Optional<TransportFaultCode>> why = new HashMap<>();
        for (TransportDestinationShips.Candidate candidate : TransportDestinationShips.of(OURS, Optional.of(HERE),
                picture, 1_024, world)) {
            why.put(candidate.ship(), candidate.unavailable());
        }
        assertEquals(Optional.of(TransportFaultCode.OUT_OF_RANGE), why.get(far));
        assertEquals(Optional.of(TransportFaultCode.NOT_AUTHORIZED), why.get(hostile));
        assertEquals(Optional.empty(), why.get(boardable), "a hostile the rules let her board lands on sites");
        assertEquals(Optional.of(TransportFaultCode.NO_TRACK), why.get(stale));
    }

    @Test
    @DisplayName("nearest first by what the crew believe, one row a ship, lost tracks dropped, at most eight")
    void orderAndCap() {
        World world = new World();
        List<TransportDestinationShips.Sensed> picture = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            ShipKey ship = world.ship(10 + i, 900 - 50 * i, true);
            picture.add(seen(ship, world));
        }
        ShipKey twice = new ShipKey(21);
        picture.add(new TransportDestinationShips.Sensed(twice, ContactState.DEGRADED, Optional.of(HERE)));
        ShipKey lost = world.ship(40, 10, true);
        picture.add(new TransportDestinationShips.Sensed(lost, ContactState.LOST, Optional.empty()));
        List<TransportDestinationShips.Candidate> offered = TransportDestinationShips.of(OURS, Optional.of(HERE),
                picture, 1_024, world);
        assertEquals(TransportDestinationShips.MAX_SHIPS, offered.size());
        // Ship 21 is held twice: TRACKED 350 m out and DEGRADED at her side. The fresher track places her.
        assertEquals(1, offered.stream().filter(candidate -> candidate.ship().equals(twice)).count());
        assertEquals(Optional.of(world.at.get(twice)), offered.get(1).estimate(), "the freshest track's estimate");
        assertTrue(offered.stream().noneMatch(candidate -> candidate.ship().equals(lost)),
                "a lost track is not offered");
        for (int i = 2; i < offered.size(); i++) {
            // Here a nearer ship has a larger id, so nearest first reads as falling ids.
            assertTrue(offered.get(i).ship().value() < offered.get(i - 1).ship().value(), offered.toString());
        }
    }

    @Test
    @DisplayName("every reason comes from what the crew are told, never from where the ship truly is")
    void reasonsFromDisclosureNotTruth() {
        World world = new World();
        // Truly 2,000 m out, but the crew's estimate puts her 300 m off: offered as the crew believe.
        ShipKey misplaced = world.ship(2, 2_000, true);
        // Truly 100 m out, but only a range band is disclosed: band 3 of 4 starts at 3,072 m.
        ShipKey banded = world.ship(3, 100, true);
        // Truly 3,000 m out, only band 0 of 4 (under 1,024 m) disclosed: not ruled out of reach.
        ShipKey nearBand = world.ship(4, 3_000, true);
        List<TransportDestinationShips.Sensed> picture = List.of(
                new TransportDestinationShips.Sensed(misplaced, ContactState.TRACKED,
                        Optional.of(new WorldPoint(300, 64, 0))),
                new TransportDestinationShips.Sensed(banded, ContactState.TRACKED, Optional.empty(),
                        Optional.of(new DisclosedValue.Bucket(1, 8)), Optional.of(new DisclosedValue.Bucket(3, 4))),
                new TransportDestinationShips.Sensed(nearBand, ContactState.TRACKED, Optional.empty(),
                        Optional.of(new DisclosedValue.Bucket(1, 8)), Optional.of(new DisclosedValue.Bucket(0, 4))));
        Map<ShipKey, Optional<TransportFaultCode>> why = new HashMap<>();
        for (TransportDestinationShips.Candidate candidate : TransportDestinationShips.of(OURS, Optional.of(HERE),
                picture, 1_024, world)) {
            why.put(candidate.ship(), candidate.unavailable());
        }
        assertEquals(Optional.empty(), why.get(misplaced), "the estimate, not the truth, decides reach");
        assertEquals(Optional.of(TransportFaultCode.OUT_OF_RANGE), why.get(banded), "the band's near edge");
        assertEquals(Optional.empty(), why.get(nearBand), "a band inside reach is not ruled out");
    }

    @Test
    @DisplayName("a decoy is listed as a hostile contact, under the boarding rules of the real hostiles she holds")
    void decoysAreListedLikeShips() {
        World world = new World();
        ShipKey decoy = DecoyIdentity.ofSequence(0);
        ShipKey enemy = world.ship(2, 80, true);
        world.hostiles.add(enemy);
        TransportDestinationShips.Sensed decoySeen = new TransportDestinationShips.Sensed(decoy,
                ContactState.TRACKED, Optional.of(new WorldPoint(60, 64, 0)));
        List<TransportDestinationShips.Candidate> refused = TransportDestinationShips.of(OURS, Optional.of(HERE),
                List.of(decoySeen, seen(enemy, world)), 1_024, world);
        assertEquals(List.of(OURS, decoy, enemy), refused.stream().map(TransportDestinationShips.Candidate::ship)
                .toList(), "the decoy is not dropped for want of a ship behind it");
        assertTrue(refused.get(1).hostile());
        assertEquals(refused.get(2).unavailable(), refused.get(1).unavailable(), "the same reason as the enemy");
        world.boardable.add(enemy);
        List<TransportDestinationShips.Candidate> allowed = TransportDestinationShips.of(OURS, Optional.of(HERE),
                List.of(decoySeen, seen(enemy, world)), 1_024, world);
        assertTrue(allowed.get(1).available() && allowed.get(2).available(), allowed.toString());
        assertFalse(TransportDestinationShips.of(OURS, Optional.of(HERE), List.of(decoySeen), 1_024, world).get(1)
                .available(), "with no real hostile she may board, neither may she board the decoy");
    }
}
