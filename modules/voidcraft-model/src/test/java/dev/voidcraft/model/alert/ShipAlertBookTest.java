package dev.voidcraft.model.alert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.atmosphere.ConnectionId;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.power.PowerNetworkId;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #161: the aggregation, expiry, ordering and live-cap policy, with no game running. */
class ShipAlertBookTest {

    @Test
    @DisplayName("twelve shield hits in three seconds are one alert with a count of twelve")
    void repeatedHitsAggregate() {
        ShipAlertBook book = new ShipAlertBook();
        for (int hit = 0; hit < 12; hit++) {
            book.raise(ShipAlertKind.SHIELDS_HIT, region(ShieldRegion.FORWARD), AlertLevel.CAUTION, hit * 5L);
        }

        List<ShipAlert> live = book.live(59L);

        assertEquals(1, live.size());
        assertEquals(ShipAlertKind.SHIELDS_HIT, live.get(0).kind());
        assertEquals(12, live.get(0).count());
        assertEquals(region(ShieldRegion.FORWARD), live.get(0).subject(),
                "every hit named the same region, so the fold keeps it");
        assertEquals(12L, book.raisedOccurrences());
    }

    @Test
    @DisplayName("hits on different regions still fold into one alert, naming no single region")
    void mixedSubjectsFoldToSeveral() {
        ShipAlertBook book = new ShipAlertBook();
        book.raise(ShipAlertKind.SHIELDS_HIT, region(ShieldRegion.FORWARD), AlertLevel.CAUTION, 0L);
        book.raise(ShipAlertKind.SHIELDS_HIT, region(ShieldRegion.PORT), AlertLevel.CAUTION, 1L);

        ShipAlert alert = book.live(2L).get(0);

        assertEquals(2, alert.count());
        assertTrue(alert.subject().isEmpty());
    }

    @Test
    @DisplayName("an event alert expires its lifetime after the last occurrence, and not before")
    void eventsExpire() {
        ShipAlertBook book = new ShipAlertBook();
        int lifetime = ShipAlertKind.SHIELDS_HIT.lifetimeTicks();
        book.raise(ShipAlertKind.SHIELDS_HIT, Optional.empty(), AlertLevel.CAUTION, 100L);
        book.raise(ShipAlertKind.SHIELDS_HIT, Optional.empty(), AlertLevel.CAUTION, 130L);

        assertEquals(1, book.live(130L + lifetime - 1).size(), "the second hit refreshed the expiry");
        assertEquals(1L, book.live(130L + lifetime - 1).get(0).ticksRemaining(130L + lifetime - 1));
        assertTrue(book.live(130L + lifetime).isEmpty());
        assertTrue(book.isEmpty(), "an expired alert leaves nothing behind");

        book.raise(ShipAlertKind.SHIELDS_HIT, Optional.empty(), AlertLevel.CAUTION, 1_000L);
        assertEquals(1, book.live(1_000L).get(0).count(), "a fresh occurrence after expiry starts a fresh count");
    }

    @Test
    @DisplayName("a condition alert lives exactly while its condition is handed in")
    void conditionsAreNotSticky() {
        ShipAlertBook book = new ShipAlertBook();
        ShipAlertCondition reactorHot = new ShipAlertCondition(ShipAlertKind.REACTOR_WARNING,
                Optional.of(ShipAlertSubject.reactor(new PowerNodeId(4L))), AlertLevel.WARNING);

        book.replaceConditions(List.of(reactorHot), 10L);
        ShipAlert held = book.live(10_000L).get(0);
        assertTrue(held.held(), "a condition that still holds never times out");
        assertEquals(Long.MAX_VALUE, held.ticksRemaining(10_000L));

        book.replaceConditions(List.of(), 10_001L);
        assertTrue(book.live(10_001L).isEmpty(), "released the tick the condition stopped being true");
    }

    @Test
    @DisplayName("a raised event and a held condition of the same kind share one entry")
    void eventAndConditionShareAnEntry() {
        ShipAlertBook book = new ShipAlertBook();
        Optional<ShipAlertSubject> aft = region(ShieldRegion.AFT);
        book.raise(ShipAlertKind.SHIELDS_COLLAPSED, aft, AlertLevel.CRITICAL, 0L);
        book.replaceConditions(List.of(new ShipAlertCondition(ShipAlertKind.SHIELDS_COLLAPSED, aft,
                AlertLevel.CRITICAL)), 0L);

        assertEquals(1, book.live(500L).size());
        assertTrue(book.live(500L).get(0).held(), "still collapsed long after the event's lifetime");

        book.replaceConditions(List.of(), 501L);
        assertTrue(book.live(501L).isEmpty(), "the event has long expired and the region recovered");
    }

    @Test
    @DisplayName("severity ordering holds against a mixed burst: a hull breach outranks a weapon overheat")
    void mixedBurstOrdersBySeverityThenPriority() {
        ShipAlertBook book = new ShipAlertBook();
        long tick = 40L;
        // Raised in the opposite of the expected order, so an insertion-ordered book would fail.
        book.raise(ShipAlertKind.POINT_DEFENSE_ENGAGING, Optional.empty(), AlertLevel.CAUTION, tick);
        book.raise(ShipAlertKind.SHIELDS_HIT, region(ShieldRegion.PORT), AlertLevel.CAUTION, tick);
        book.raise(ShipAlertKind.TARGET_LOCK_LOST, Optional.empty(), AlertLevel.WARNING, tick);
        book.replaceConditions(List.of(
                new ShipAlertCondition(ShipAlertKind.WEAPON_OVERHEATED,
                        Optional.of(ShipAlertSubject.component(new ComponentKey(9L))), AlertLevel.CRITICAL),
                new ShipAlertCondition(ShipAlertKind.REACTOR_OFFLINE,
                        Optional.of(ShipAlertSubject.reactor(new PowerNodeId(2L))), AlertLevel.CAUTION),
                new ShipAlertCondition(ShipAlertKind.DECOMPRESSION,
                        Optional.of(ShipAlertSubject.connection(new ConnectionId(3L))), AlertLevel.WARNING)),
                tick);
        book.raise(ShipAlertKind.TORPEDO_INCOMING, Optional.empty(), AlertLevel.CRITICAL, tick);
        book.raise(ShipAlertKind.HULL_BREACH, Optional.of(ShipAlertSubject.cell(new BlockCell(1, 2, 3))),
                AlertLevel.CAUTION, tick);

        List<ShipAlertKind> order = book.live(tick).stream().map(ShipAlert::kind).toList();

        assertEquals(List.of(
                ShipAlertKind.HULL_BREACH,
                ShipAlertKind.TORPEDO_INCOMING,
                ShipAlertKind.DECOMPRESSION,
                ShipAlertKind.WEAPON_OVERHEATED,
                ShipAlertKind.TARGET_LOCK_LOST,
                ShipAlertKind.REACTOR_OFFLINE,
                ShipAlertKind.SHIELDS_HIT,
                ShipAlertKind.POINT_DEFENSE_ENGAGING), order);
        ShipAlert breach = book.live(tick).get(0);
        assertEquals(AlertLevel.CRITICAL, breach.level(), "a breach is CRITICAL whatever its source asked for");
        ShipAlert overheat = book.live(tick).get(3);
        assertEquals(AlertLevel.WARNING, overheat.level(), "a weapon overheat can never outrank a breach");
    }

    @Test
    @DisplayName("every kind's ceiling keeps a breach above an overheat for every requested level")
    void breachAlwaysOutranksOverheat() {
        // The weakest a breach can ever be recorded at is above the worst an overheat can reach.
        assertTrue(ShipAlertKind.HULL_BREACH.defaultLevel().compareTo(ShipAlertKind.WEAPON_OVERHEATED.maximumLevel())
                > 0);
    }

    @Test
    @DisplayName("a saturating burst from every system at once holds the live cap")
    void saturationHoldsTheLiveCap() {
        ShipAlertBook book = new ShipAlertBook();
        long raised = 0;
        for (long tick = 0; tick < 200; tick++) {
            List<ShipAlertCondition> conditions = new ArrayList<>();
            for (int subject = 1; subject <= 100; subject++) {
                conditions.add(new ShipAlertCondition(ShipAlertKind.PROPULSION_OFFLINE,
                        Optional.of(ShipAlertSubject.component(new ComponentKey(subject))), AlertLevel.WARNING));
                conditions.add(new ShipAlertCondition(ShipAlertKind.FIRE,
                        Optional.of(ShipAlertSubject.cell(new BlockCell(subject, 0, 0))), AlertLevel.CRITICAL));
                conditions.add(new ShipAlertCondition(ShipAlertKind.REACTOR_WARNING,
                        Optional.of(ShipAlertSubject.reactor(new PowerNodeId(subject))), AlertLevel.WARNING));
                conditions.add(new ShipAlertCondition(ShipAlertKind.COOLANT_LOW,
                        Optional.of(ShipAlertSubject.reactor(new PowerNodeId(subject))), AlertLevel.WARNING));
                conditions.add(new ShipAlertCondition(ShipAlertKind.POWER_OVERLOAD,
                        Optional.of(ShipAlertSubject.network(new PowerNetworkId(subject))), AlertLevel.WARNING));
                conditions.add(new ShipAlertCondition(ShipAlertKind.DECOMPRESSION,
                        Optional.of(ShipAlertSubject.connection(new ConnectionId(subject))), AlertLevel.CRITICAL));
                conditions.add(new ShipAlertCondition(ShipAlertKind.WEAPON_OVERHEATED,
                        Optional.of(ShipAlertSubject.component(new ComponentKey(1_000 + subject))),
                        AlertLevel.WARNING));
                conditions.add(new ShipAlertCondition(ShipAlertKind.REACTOR_OFFLINE,
                        Optional.of(ShipAlertSubject.reactor(new PowerNodeId(subject))), AlertLevel.CAUTION));
            }
            conditions.add(new ShipAlertCondition(ShipAlertKind.JAMMING_DETECTED, Optional.empty(),
                    AlertLevel.WARNING));
            // ADR-0072's held condition names nothing: which hull holds the beam is not the crew's to know.
            conditions.add(new ShipAlertCondition(ShipAlertKind.TRACTOR_HELD, Optional.empty(), AlertLevel.WARNING));
            // ADR-0068's damage, supply and breach conditions, one subject each, so every kind is live.
            for (ShipAlertKind kind : List.of(ShipAlertKind.POWER_SUPPLY_LOW, ShipAlertKind.POWER_DAMAGED,
                    ShipAlertKind.WEAPONS_DAMAGED, ShipAlertKind.SHIELD_EMITTERS_DAMAGED, ShipAlertKind.SENSORS_DAMAGED,
                    ShipAlertKind.LIFE_SUPPORT_DAMAGED, ShipAlertKind.HULL_DAMAGED, ShipAlertKind.SYSTEMS_DAMAGED,
                    ShipAlertKind.SYSTEMS_UNPOWERED,
                    // Issue #312's out-of-the-fight conditions.
                    ShipAlertKind.MISSION_KILLED, ShipAlertKind.SHIP_DESTROYED,
                    // ADR-0180's environment conditions.
                    ShipAlertKind.HULL_HEAT, ShipAlertKind.RADIATION_EXPOSURE, ShipAlertKind.SOLAR_FLARE,
                    // ADR-0016 Amendment 1's life support lock, a condition that names no subject.
                    ShipAlertKind.LIFE_SUPPORT_LOCK)) {
                Optional<ShipAlertSubject> subject = switch (kind.subjectType()) {
                    case COMPONENT ->
                            Optional.of(ShipAlertSubject.component(new ComponentKey(5_000L + kind.ordinal())));
                    case CELL -> Optional.of(ShipAlertSubject.cell(new BlockCell(0, 9, kind.ordinal())));
                    default -> Optional.empty();
                };
                conditions.add(new ShipAlertCondition(kind, subject, AlertLevel.WARNING));
            }
            for (ShieldRegion region : ShieldRegion.values()) {
                conditions.add(new ShipAlertCondition(ShipAlertKind.SHIELD_FAULT, region(region), AlertLevel.WARNING));
            }
            book.replaceConditions(conditions, tick);
            for (ShipAlertKind kind : ShipAlertKind.values()) {
                if (kind.raisable()) {
                    for (int burst = 0; burst < 10; burst++) {
                        book.raise(kind, Optional.empty(), AlertLevel.CRITICAL, tick);
                        raised++;
                    }
                }
            }
            assertTrue(book.live(tick).size() <= ShipAlertBook.MAX_LIVE_ALERTS);
        }

        List<ShipAlert> live = book.live(199L);
        assertEquals(ShipAlertKind.values().length, live.size(), "every kind is live, each exactly once");
        assertEquals(ShipAlertBook.MAX_LIVE_ALERTS, book.peakLive());
        assertEquals(raised, book.raisedOccurrences());
        ShipAlert fires = live.stream().filter(alert -> alert.kind() == ShipAlertKind.FIRE).findFirst().orElseThrow();
        assertEquals(100, fires.count(), "past the subject cap the fires are still counted");
        assertTrue(fires.subject().isEmpty());
        assertEquals(200L * 8 * (100 - ShipAlertBook.MAX_HELD_SUBJECTS), book.heldOverflow());
        System.out.printf(
                "Issue #161 saturation (book): %d event occurrences + %d condition subjects/tick over 200 ticks "
                        + "-> peak %d live alerts (cap %d); %d subjects counted past the per-kind cap%n",
                raised, 8 * 100 + 1 + ShieldRegion.values().length, book.peakLive(), ShipAlertBook.MAX_LIVE_ALERTS,
                book.heldOverflow());
    }

    @Test
    @DisplayName("counts saturate rather than overflow")
    void countsSaturate() {
        ShipAlertBook book = new ShipAlertBook();
        for (int hit = 0; hit < ShipAlert.MAX_COUNT + 50; hit++) {
            book.raise(ShipAlertKind.POINT_DEFENSE_ENGAGING, Optional.empty(), AlertLevel.CAUTION, 0L);
        }
        assertEquals(ShipAlert.MAX_COUNT, book.live(0L).get(0).count());
    }

    @Test
    @DisplayName("a condition-only kind cannot be raised, and no kind may name another kind's subject")
    void vocabularyIsEnforced() {
        ShipAlertBook book = new ShipAlertBook();
        assertThrows(IllegalArgumentException.class, () ->
                book.raise(ShipAlertKind.REACTOR_WARNING, Optional.empty(), AlertLevel.WARNING, 0L));
        assertThrows(IllegalArgumentException.class, () ->
                book.raise(ShipAlertKind.SHIELDS_HIT, Optional.of(ShipAlertSubject.cell(new BlockCell(0, 0, 0))),
                        AlertLevel.CAUTION, 0L));
        for (ShipAlertKind kind : ShipAlertKind.values()) {
            assertTrue(kind.translationKey().startsWith(ShipAlertKind.TRANSLATION_PREFIX));
            assertFalse(kind.domains().isEmpty(), kind + " must route somewhere");
        }
    }

    private static Optional<ShipAlertSubject> region(ShieldRegion region) {
        return Optional.of(ShipAlertSubject.region(region));
    }
}
