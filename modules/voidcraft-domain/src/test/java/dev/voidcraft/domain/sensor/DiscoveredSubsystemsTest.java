package dev.voidcraft.domain.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRevision;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.SubsystemClass;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #35: the server-side join between a disclosed subsystem index and the component it names.
 */
class DiscoveredSubsystemsTest {

    private static final ObserverId ALICE = new ObserverId(1L);
    private static final ObserverId BOB = new ObserverId(2L);
    private static final ShipKey TARGET = new ShipKey(500L);
    private static final TickStamp NOW = new TickStamp(100L);

    private static List<SubsystemIdentity> twoSubsystems() {
        return List.of(
                new SubsystemIdentity(0, new ComponentKey(10L), new ComponentRevision(3L),
                        SubsystemClass.WEAPON, new BlockCell(1, 2, 3)),
                new SubsystemIdentity(1, new ComponentKey(11L), new ComponentRevision(1L),
                        SubsystemClass.PROPULSION, new BlockCell(4, 5, 6)));
    }

    @Test
    @DisplayName("an index resolves to the component the scan actually found")
    void anIndexResolves() {
        DiscoveredSubsystems discovered = new DiscoveredSubsystems(4);
        discovered.record(ALICE, TARGET, twoSubsystems(), NOW);
        assertEquals(new ComponentKey(11L),
                discovered.resolve(ALICE, TARGET, 1).orElseThrow().component());
    }

    @Test
    @DisplayName("one observer's index never resolves against another's analysis")
    void indicesAreScopedToTheirObserver() {
        DiscoveredSubsystems discovered = new DiscoveredSubsystems(4);
        discovered.record(ALICE, TARGET, twoSubsystems(), NOW);
        assertTrue(discovered.resolve(BOB, TARGET, 1).isEmpty());
    }

    @Test
    @DisplayName("an index outside the analysis resolves to nothing rather than to something else")
    void anIndexOutsideTheAnalysisResolvesToNothing() {
        DiscoveredSubsystems discovered = new DiscoveredSubsystems(4);
        discovered.record(ALICE, TARGET, twoSubsystems(), NOW);
        assertTrue(discovered.resolve(ALICE, TARGET, 2).isEmpty());
        assertTrue(discovered.resolve(ALICE, TARGET, -1).isEmpty());
    }

    @Test
    @DisplayName("a fresh analysis replaces the last one rather than merging with it")
    void aFreshAnalysisReplaces() {
        DiscoveredSubsystems discovered = new DiscoveredSubsystems(4);
        discovered.record(ALICE, TARGET, twoSubsystems(), NOW);
        discovered.record(ALICE, TARGET, List.of(twoSubsystems().get(0)), new TickStamp(200L));
        assertTrue(discovered.resolve(ALICE, TARGET, 1).isEmpty(),
                "the rebuilt hull no longer has a second subsystem");
        assertEquals(new TickStamp(200L),
                discovered.discoveryOf(ALICE, TARGET).orElseThrow().discoveredAt());
    }

    @Test
    @DisplayName("an observer's store is bounded, and gives up its oldest analysis first")
    void theStoreIsBounded() {
        DiscoveredSubsystems discovered = new DiscoveredSubsystems(2);
        for (int index = 0; index < 5; index++) {
            discovered.record(ALICE, new ShipKey(600L + index), twoSubsystems(),
                    new TickStamp(100L + index));
        }
        assertEquals(2, discovered.size());
        assertTrue(discovered.discoveryOf(ALICE, new ShipKey(600L)).isEmpty(),
                "the first analysis should have been evicted");
        assertTrue(discovered.discoveryOf(ALICE, new ShipKey(604L)).isPresent(),
                "the newest should survive");
    }

    @Test
    @DisplayName("forgetting a contact forgets its analysis, so a mapping never outlives its contact")
    void forgettingDropsTheMapping() {
        DiscoveredSubsystems discovered = new DiscoveredSubsystems(4);
        discovered.record(ALICE, TARGET, twoSubsystems(), NOW);
        assertTrue(discovered.forget(ALICE, TARGET));
        assertFalse(discovered.forget(ALICE, TARGET));
        assertTrue(discovered.resolve(ALICE, TARGET, 0).isEmpty());
    }

    @Test
    @DisplayName("an observer who gives up their seat takes nothing with them")
    void forgettingAnObserverDropsEverything() {
        DiscoveredSubsystems discovered = new DiscoveredSubsystems(4);
        discovered.record(ALICE, TARGET, twoSubsystems(), NOW);
        discovered.record(ALICE, new ShipKey(501L), twoSubsystems(), NOW);
        assertEquals(2, discovered.forgetObserver(ALICE));
        assertEquals(0, discovered.size());
    }

    @Test
    @DisplayName("a store that can hold nothing is refused rather than silently useless")
    void aZeroSizedStoreIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new DiscoveredSubsystems(0));
    }
}
