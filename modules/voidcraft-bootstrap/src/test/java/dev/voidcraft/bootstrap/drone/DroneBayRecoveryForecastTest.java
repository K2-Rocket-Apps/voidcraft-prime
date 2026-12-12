package dev.voidcraft.bootstrap.drone;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.atmosphere.AirlockTuning;
import dev.voidcraft.model.atmosphere.CompartmentAggregates;
import dev.voidcraft.model.atmosphere.CompartmentAtmosphereStatus;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.drone.DroneBayDesign;
import dev.voidcraft.model.drone.DroneBayId;
import dev.voidcraft.model.drone.DroneBaySite;
import dev.voidcraft.model.drone.DroneFleetSnapshot;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;

/** Authoritative room grouping, including reload discovery and damaged-bay failover. */
class DroneBayRecoveryForecastTest {
    private static final double NOMINAL = 101325;

    @Test
    void allFittedChambersAreCountedWithoutAnyPreviousBayMovementOrGasMutation() {
        Fixture f = new Fixture();
        for (int i = 0; i < 6; i++) {
            f.add(1, i + 2, NOMINAL, false);
        }
        Map<CompartmentId, CompartmentAtmosphereStatus> before = Map.copyOf(f.gas);
        assertEquals(1604, f.forecast(f.sites, false, true).orElseThrow());
        assertEquals(before, f.gas, "the forecast cannot withdraw gas or seed missing rooms");
        assertTrue(f.lookups <= 2 + 2 * DroneFleetSnapshot.MAX_BAYS);
        assertTrue(f.statusReads <= 1 + DroneFleetSnapshot.MAX_BAYS);
    }

    @Test
    void sharedChamberIdentityIsDeduplicatedAndDifferentCabinsDoNotContribute() {
        Fixture f = new Fixture();
        f.add(1, 2, NOMINAL, false);
        f.add(1, 2, NOMINAL, false);
        f.add(9, 10, Double.MAX_VALUE, false);
        f.gas.remove(new CompartmentId(10));
        assertEquals(1322, f.forecast(f.sites, false, true).orElseThrow(),
                "an alias of the same chamber is counted once; unrelated unknown gas cannot veto this cabin");
        f.add(1, 3, NOMINAL, false);
        int distinct = f.forecast(f.sites, false, true).orElseThrow();
        f.add(1, 3, NOMINAL, false);
        assertEquals(distinct, f.forecast(f.sites, false, true).orElseThrow());
        assertTrue(distinct > 1322, "a genuinely distinct chamber adds its reservoir");
    }

    @Test
    void cleanMissingOrSharedPeerSpaceDoesNotStrandAHealthyBayAndIsNotCached() {
        Fixture f = new Fixture();
        f.add(1, 2, NOMINAL, false);
        DroneBaySite peer = f.add(1, 3, NOMINAL, false);
        f.lookup.remove(peer.dock());
        assertEquals(1322, f.forecast(f.sites, false, true).orElseThrow(), "missing peer cabin cannot pump");
        f.lookup.put(peer.dock(), new CompartmentId(1));
        f.lookup.remove(peer.dock().offset(0, 6, 0));
        assertEquals(1322, f.forecast(f.sites, false, true).orElseThrow(), "missing peer chamber cannot pump");
        f.lookup.put(peer.dock().offset(0, 6, 0), new CompartmentId(1));
        assertEquals(1322, f.forecast(f.sites, false, true).orElseThrow(), "cabin gas is not a second reservoir");
        f.lookup.put(peer.dock().offset(0, 6, 0), new CompartmentId(3));
        assertTrue(f.forecast(f.sites, false, true).orElseThrow() > 1322,
                "a newly available peer is included immediately, with no movement or cache reset required");
    }

    @Test
    void unknownSameCabinGasAndDirtyOrUnownedTopologyCannotBecomeZeroCost() {
        Fixture f = new Fixture();
        f.add(1, 2, NOMINAL, false);
        f.add(1, 3, NOMINAL, false);
        f.gas.remove(new CompartmentId(3));
        assertTrue(f.forecast(f.sites, false, true).isEmpty(),
                "a published peer room without trustworthy gas remains unknown");
        f.statusReads = 0;
        assertTrue(f.forecast(f.sites, true, true).isEmpty());
        assertTrue(f.forecast(f.sites, false, false).isEmpty());
        assertEquals(0, f.statusReads, "dirty or unowned topology is refused before reading gas");
        f.gas.put(new CompartmentId(3), Fixture.status(3, 64, NOMINAL, false));
        f.gas.remove(new CompartmentId(2));
        assertTrue(f.forecast(f.sites, false, true).isEmpty(), "the candidate itself always needs known gas");
    }

    @Test
    void breachedPeerGasIsStillPricedButAnEqualizedBreachedCabinNeedsNoPump() {
        Fixture f = new Fixture();
        f.add(1, 2, NOMINAL, false);
        f.add(1, 3, NOMINAL, true);
        assertTrue(f.forecast(f.sites, false, true).orElseThrow() > 1322,
                "retained peer gas can cross an open connector even when its own pump is refused");
        f.gas.put(new CompartmentId(1), Fixture.status(1, 1509, 0, true));
        f.gas.put(new CompartmentId(2), Fixture.status(2, 64, 0, true));
        f.gas.remove(new CompartmentId(3));
        assertEquals(0, f.forecast(f.sites, false, true).orElseThrow(),
                "no peer pump can fill a breached cabin; preserve measured zero-conditioning operation");
        f.gas.put(new CompartmentId(1), Fixture.status(1, 1509, NOMINAL, true));
        assertTrue(f.forecast(f.sites, false, true).isEmpty(), "positive pumping still needs intact candidate rooms");
    }

    @Test
    void aBreachedCandidateChamberOnlyAllowsKnownZeroConditioning() {
        Fixture f = new Fixture();
        f.add(1, 2, 0, true);
        assertTrue(f.forecast(f.sites, false, true).isEmpty());
        f.gas.put(new CompartmentId(1), Fixture.status(1, 1509, 0, false));
        assertEquals(0, f.forecast(f.sites, false, true).orElseThrow());
        f.add(1, 3, NOMINAL, false);
        assertEquals(0, f.forecast(f.sites, false, true).orElseThrow(),
                "one 64-cell peer raises this cabin only 4297 Pa, below the actual 5000 Pa interlock");
        f.add(1, 4, NOMINAL, false);
        assertTrue(f.forecast(f.sites, false, true).isEmpty(),
                "two distinct peers raise it above the interlock and require pumping the breached bay cannot do");
    }

    @Test
    void theCompleteFittedContextMustStayInsideTheExistingFleetBound() {
        Fixture f = new Fixture();
        DroneBaySite bay = f.add(1, 2, NOMINAL, false);
        assertTrue(f.forecast(List.of(), false, true).isEmpty());
        assertTrue(f.forecast(Collections.nCopies(DroneFleetSnapshot.MAX_BAYS + 1, bay), false, true).isEmpty());
        assertEquals(0, f.lookups, "an oversized context is refused, never silently truncated");
    }

    private static final class Fixture {
        final List<DroneBaySite> sites = new ArrayList<>();
        final Map<BlockCell, CompartmentId> lookup = new HashMap<>();
        final Map<CompartmentId, CompartmentAtmosphereStatus> gas = new HashMap<>();
        final Map<CompartmentId, CompartmentAggregates> rooms = new HashMap<>();
        int lookups;
        int statusReads;

        DroneBaySite add(long cabin, long chamber, double pressure, boolean breached) {
            BlockCell dock = new BlockCell(sites.size() * 16, 30, -88);
            DroneBaySite bay = new DroneBaySite(new DroneBayId(sites.size() + 1), ComponentGrade.CAPITAL,
                    dock, dock.offset(0, 11, 0), Optional.empty(), DroneBayDesign.BASTION);
            sites.add(bay);
            CompartmentId cabinId = new CompartmentId(cabin), chamberId = new CompartmentId(chamber);
            lookup.put(dock, cabinId);
            lookup.put(dock.offset(0, 6, 0), chamberId);
            gas.putIfAbsent(cabinId, status(cabin, 1509, NOMINAL, false));
            gas.put(chamberId, status(chamber, 64, pressure, breached));
            rooms.put(cabinId, new CompartmentAggregates(1509, 0, false, dock));
            rooms.put(chamberId, new CompartmentAggregates(64, 0, breached, dock.offset(0, 6, 0)));
            return bay;
        }

        OptionalInt forecast(List<DroneBaySite> fitted, boolean dirty, boolean owned) {
            CompartmentPublishedView view = new CompartmentPublishedView(new ShipKey(7), 1, owned, dirty,
                    Map.copyOf(rooms), Map.of(), cell -> {
                        lookups++;
                        return Optional.ofNullable(lookup.get(cell));
                    });
            return DroneBayRecoveryForecast.ticks(sites.get(0), fitted, view, id -> {
                statusReads++;
                return Optional.ofNullable(gas.get(id));
            }, 0, AirlockTuning.defaults(), 2437.3847164667, 5000);
        }

        static CompartmentAtmosphereStatus status(long id, int volume, double pressure, boolean breached) {
            return new CompartmentAtmosphereStatus(new CompartmentId(id), volume, pressure, .21,
                    breached, 0, 0, 0);
        }
    }
}
