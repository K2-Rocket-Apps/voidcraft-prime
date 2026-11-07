package dev.voidcraft.domain.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.transporter.TransportFaultCode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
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

        @Override
        public OptionalDouble distance(ShipKey from, ShipKey to) {
            WorldPoint a = at.get(from);
            WorldPoint b = at.get(to);
            return a == null || b == null ? OptionalDouble.empty() : OptionalDouble.of(a.distanceTo(b));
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
}
