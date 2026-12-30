package dev.voidcraft.domain.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
    @Test
    void successivePassesRequireAnUnbrokenFreshPrefixFromTheSameIndexGeneration() {
        var a = new SurveyDetail.Cell(twoSubsystems().get(0), 100);
        var b = new SurveyDetail.Cell(twoSubsystems().get(1), 85);
        var first = new SurveyDetail(List.of(a), 0, 0, 5).appendTo(SurveyDetail.EMPTY, 5);
        var second = new SurveyDetail(List.of(b), 0, 1, 5);
        assertTrue(second.appendTo(SurveyDetail.EMPTY, 6).cells().isEmpty());
        var both = second.appendTo(first, 10);
        assertEquals(2, both.cells().size());
        assertEquals(5, both.cells().get(0).observed());
        assertEquals(10, both.cells().get(1).observed());
        assertEquals(2, second.appendTo(both, 95).cells().size());
        assertEquals(2, second.appendTo(both, 205).cells().size());
        assertTrue(second.appendTo(both, 206).cells().isEmpty());
        var reordered = new SurveyDetail(List.of(b), 0, 1, 6);
        assertTrue(reordered.appendTo(both, 11).cells().isEmpty());
        assertTrue(SurveyDetail.EMPTY.appendTo(both, 11).cells().isEmpty());
    }


    @Test
    void onlyAnAcceptedPageAdvancesThatObserverAndTheThirdPassReturnsToTheStart() {
        var ledger = new DiscoveredSubsystems(4);
        var records = twoSubsystems();
        var cell = new SurveyDetail.Cell(records.get(0), 100);
        for (int i = 0; i < 3; i++) {
            var now = new TickStamp(5 + i * 30);
            assertEquals(48 * i, ledger.nextPass(ALICE, TARGET, now).offset());
            assertEquals(0, ledger.nextPass(BOB, TARGET, now).offset());
            var batch = java.util.Collections.nCopies(i == 2 ? 32 : 48, cell);
            var pass = new SurveyDetail(batch, 0, i * 48, 8);
            ledger.record(ALICE, TARGET, records, now, java.util.Optional.empty(), PowerNetworkSurvey.NONE, pass);
            var held = ledger.detailOf(ALICE, TARGET, now);
            assertEquals(Math.min(128, 48 * (i + 1)), held.cells().size());
            assertEquals(1, held.version());
        }
        assertEquals(0, ledger.nextPass(ALICE, TARGET, new TickStamp(66)).offset());
    }

    private static final ObserverId ALICE = new ObserverId(1L);
    private static final ObserverId BOB = new ObserverId(2L);
    private static final ShipKey TARGET = new ShipKey(500L);
    private static final TickStamp NOW = new TickStamp(100L);

    @Test
    void detailBelongsToOneObserverOneReturnAndDoesNotGrantNewAimIndices() {
        var ledger = new DiscoveredSubsystems(2);
        var detail = new SurveyDetail(List.of(
                new SurveyDetail.Cell(twoSubsystems().get(1), 42)));
        ledger.record(ALICE, TARGET, twoSubsystems(), NOW, java.util.Optional.empty(),
                PowerNetworkSurvey.NONE, detail);
        var first = ledger.detailOf(ALICE, TARGET, NOW);
        assertEquals(detail.cells(), first.cells());
        assertTrue(first.version() > 0);
        var damaged = new SurveyDetail(List.of(new SurveyDetail.Cell(twoSubsystems().get(1), 20)));
        ledger.record(ALICE, TARGET, twoSubsystems(), NOW, java.util.Optional.empty(),
                PowerNetworkSurvey.NONE, damaged);
        assertEquals(first.version(), ledger.detailOf(ALICE, TARGET, NOW).version());
        var changed = new SurveyDetail(List.of(new SurveyDetail.Cell(twoSubsystems().get(0), 20)));
        ledger.record(ALICE, TARGET, twoSubsystems(), NOW, java.util.Optional.empty(),
                PowerNetworkSurvey.NONE, changed);
        assertTrue(first.version() != ledger.detailOf(ALICE, TARGET, NOW).version());
        assertEquals(SurveyDetail.EMPTY, ledger.detailOf(BOB, TARGET, NOW));
        assertEquals(SurveyDetail.EMPTY, ledger.detailOf(ALICE, TARGET, new TickStamp(200)));
        assertTrue(ledger.resolve(ALICE, TARGET, 2).isEmpty());
        ledger.forgetObserver(ALICE);
        assertEquals(SurveyDetail.EMPTY, ledger.detailOf(ALICE, TARGET, NOW));
    }

    private static List<SubsystemIdentity> twoSubsystems() {
        return List.of(
                new SubsystemIdentity(0, new ComponentKey(10L), new ComponentRevision(3L),
                        SubsystemClass.WEAPON, new BlockCell(1, 2, 3), true, false),
                new SubsystemIdentity(1, new ComponentKey(11L), new ComponentRevision(1L),
                        SubsystemClass.PROPULSION, new BlockCell(4, 5, 6), false, false));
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
