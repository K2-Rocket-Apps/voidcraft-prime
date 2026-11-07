package dev.voidcraft.domain.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.transporter.BeaconRatings;
import dev.voidcraft.model.transporter.BeaconState;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Plan section 5.9 and decision D-21: world beacons, who they are offered to, their cells, and what is saved. */
class TransportBeaconsTest {

    private static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");
    private static final ShipKey OURS = new ShipKey(7);
    private static final ShipKey ALLY = new ShipKey(8);
    private static final ShipKey THEIRS = new ShipKey(9);
    private static final UUID PLACER = new UUID(1, 2);
    private static final UUID DRIFTER = new UUID(3, 4);

    private static TransportBeacons beacons() {
        ComponentTypeCatalog types = new ComponentTypeCatalog();
        TransporterTypes.registerInto(types);
        return new TransportBeacons(new ComponentRegistry(types));
    }

    /** Ours and the ally are friendly; they are not. */
    private static final TransportAffiliation SIDES = (from, to) -> !from.equals(THEIRS) && !to.equals(THEIRS);

    @Test
    @DisplayName("placed, a world beacon is registered once; removed, it is gone and its cell is handed back")
    void registerAndRemove() {
        TransportBeacons beacons = beacons();
        BlockCell cell = new BlockCell(10, 64, -3);
        Optional<UUID> id = beacons.placeWorld(SPACE, cell, PLACER, Optional.of(OURS), BeaconRatings.CELL_MILLI);
        assertTrue(id.isPresent());
        List<TransportBeacons.Beacon> all = beacons.all(Set.of());
        assertEquals(1, all.size());
        assertEquals(BeaconState.TRANSMITTING, all.get(0).state());
        assertEquals(Optional.of(OURS), all.get(0).owner());
        assertEquals(OptionalLong.of(BeaconRatings.CELL_MILLI), beacons.removeWorld(SPACE, cell));
        assertEquals(List.of(), beacons.all(Set.of()));
        assertEquals(OptionalLong.empty(), beacons.removeWorld(SPACE, cell), "nothing there now");
    }

    @Test
    @DisplayName("offered to its owner and the owner's friends, never to a hostile; unowned, to the placer's ships")
    void ownershipAndSharing() {
        TransportBeacons beacons = beacons();
        beacons.placeWorld(SPACE, new BlockCell(0, 64, 0), PLACER, Optional.of(OURS), BeaconRatings.CELL_MILLI);
        TransportBeacons.Beacon owned = beacons.all(Set.of()).get(0);
        TransportCrew crew = (player, ship) -> player.equals(DRIFTER) && ship.equals(ALLY);
        assertTrue(TransportBeacons.offered(owned, OURS, SIDES, crew));
        assertTrue(TransportBeacons.offered(owned, ALLY, SIDES, crew), "shared with a friendly ship");
        assertFalse(TransportBeacons.offered(owned, THEIRS, SIDES, crew));

        beacons.placeWorld(SPACE, new BlockCell(5, 64, 0), DRIFTER, Optional.empty(), BeaconRatings.CELL_MILLI);
        TransportBeacons.Beacon unowned = beacons.all(Set.of()).get(1);
        assertTrue(TransportBeacons.offered(unowned, ALLY, SIDES, crew), "the ship its placer crews");
        assertFalse(TransportBeacons.offered(unowned, OURS, SIDES, crew));
    }

    @Test
    @DisplayName("a full cell transmits ten minutes, LOW CELL in its last fifth, then OFFLINE; nothing recharges it")
    void depletion() {
        TransportBeacons beacons = beacons();
        BlockCell cell = new BlockCell(0, 64, 0);
        beacons.placeWorld(SPACE, cell, PLACER, Optional.of(OURS), BeaconRatings.CELL_MILLI);
        long version = beacons.version();
        for (int tick = 0; tick < BeaconRatings.UNPOWERED_TICKS * 0.81; tick++) {
            beacons.tickWorld();
        }
        assertEquals(BeaconState.LOW_CELL, beacons.all(Set.of()).get(0).state());
        for (int tick = 0; tick < BeaconRatings.UNPOWERED_TICKS * 0.2; tick++) {
            beacons.tickWorld();
        }
        assertEquals(BeaconState.OFFLINE, beacons.all(Set.of()).get(0).state());
        assertFalse(beacons.all(Set.of()).get(0).state().usable());
        assertTrue(beacons.version() > version, "running dry is a change worth saving");
        assertEquals(OptionalLong.of(0), beacons.removeWorld(SPACE, cell), "picked up, its item is empty");
        beacons.placeWorld(SPACE, cell, PLACER, Optional.of(OURS), 0);
        assertEquals(BeaconState.OFFLINE, beacons.all(Set.of()).get(0).state(), "placed again, still dry");
    }

    @Test
    @DisplayName("what is saved comes back, world beacons and ship cells both, and the cap holds")
    void saveAndCap() {
        TransportBeacons beacons = beacons();
        beacons.placeWorld(SPACE, new BlockCell(1, 2, 3), PLACER, Optional.of(OURS), 1_234);
        UUID shipBeacon = new UUID(9, 9);
        TransportBeacons restored = beacons();
        restored.restore(beacons.worldSnapshot(), Map.of(shipBeacon, 999L));
        assertEquals(beacons.worldSnapshot(), restored.worldSnapshot());
        assertEquals(Map.of(shipBeacon, 999L), restored.shipCellSnapshot());
        TransportBeacons full = beacons();
        for (int i = 0; i < TransportBeacons.MAX_WORLD_BEACONS; i++) {
            assertTrue(full.placeWorld(SPACE, new BlockCell(i, 64, 0), PLACER, Optional.empty(), 1).isPresent());
        }
        assertTrue(full.placeWorld(SPACE, new BlockCell(-1, 64, 0), PLACER, Optional.empty(), 1).isEmpty());
    }
}
