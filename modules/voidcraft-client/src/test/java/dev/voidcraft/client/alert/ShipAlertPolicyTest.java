package dev.voidcraft.client.alert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.contract.alert.ShipAlertEntry;
import dev.voidcraft.contract.alert.ShipAlertProjection;
import dev.voidcraft.model.alert.ShipAlert;
import dev.voidcraft.model.alert.ShipAlertBook;
import dev.voidcraft.model.alert.ShipAlertCondition;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.alert.ShipAlertSubject;
import dev.voidcraft.model.alert.ShipAlertView;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #161's whole alert policy — prioritisation, aggregation, expiry and caps — driven end to end
 * with no game running: the shared {@link ShipAlertBook} the server aggregates in, the projection a
 * crew member is sent, and the {@link ShipAlertBoard} that decides what a surface shows.
 */
class ShipAlertPolicyTest {

    private static final long SHIP = 42L;

    @Test
    @DisplayName("a mixed burst reaches a surface worst first, aggregated, capped, and rolled into a count")
    void mixedBurstThroughTheWholeChain() {
        ShipAlertBook book = new ShipAlertBook();
        for (int hit = 0; hit < 12; hit++) {
            book.raise(ShipAlertKind.SHIELDS_HIT, Optional.of(ShipAlertSubject.region(ShieldRegion.PORT)),
                    AlertLevel.CAUTION, hit * 5L);
        }
        book.raise(ShipAlertKind.POINT_DEFENSE_ENGAGING, Optional.empty(), AlertLevel.CAUTION, 55L);
        book.raise(ShipAlertKind.TARGET_LOCK_LOST, Optional.empty(), AlertLevel.WARNING, 55L);
        book.raise(ShipAlertKind.TORPEDO_INCOMING, Optional.empty(), AlertLevel.CRITICAL, 56L);
        book.replaceConditions(List.of(
                new ShipAlertCondition(ShipAlertKind.WEAPON_OVERHEATED,
                        Optional.of(ShipAlertSubject.component(new ComponentKey(3L))), AlertLevel.WARNING),
                new ShipAlertCondition(ShipAlertKind.REACTOR_WARNING,
                        Optional.of(ShipAlertSubject.reactor(new PowerNodeId(1L))), AlertLevel.WARNING)), 56L);
        book.raise(ShipAlertKind.HULL_BREACH, Optional.empty(), AlertLevel.CRITICAL, 57L);

        ShipAlertProjection sent = overviewOf(book, 57L);
        ShipAlertBoard board = new ShipAlertBoard();
        board.accept(SHIP, sent, 1_000L);
        ShipAlertBoard.Display hud = board.display(SHIP, 1_000L, ShipAlertBoard.HUD_DISPLAY_CAP).orElseThrow();

        // ADR-0064: the ship level is the condition — the worst held condition — and an event (the
        // breach, the torpedo) is a row with its own severity that never moves it.
        assertEquals(AlertLevel.WARNING, hud.shipLevel());
        assertEquals(List.of(ShipAlertKind.HULL_BREACH, ShipAlertKind.TORPEDO_INCOMING,
                ShipAlertKind.REACTOR_WARNING, ShipAlertKind.WEAPON_OVERHEATED),
                hud.rows().stream().map(ShipAlertEntry::kind).toList());
        assertEquals(3, hud.hidden(), "lock lost, shield hits and point defense rolled into '+3 more'");
        ShipAlertBoard.Display wide = board.display(SHIP, 1_000L, 8).orElseThrow();
        ShipAlertEntry hits = wide.rows().stream().filter(row -> row.kind() == ShipAlertKind.SHIELDS_HIT)
                .findFirst().orElseThrow();
        assertEquals(12, hits.count(), "twelve hits, one row");
    }

    @Test
    @DisplayName("an event alert expires on the client clock even if no further delivery arrives")
    void clientExpiryNeedsNoFurtherPacket() {
        ShipAlertBook book = new ShipAlertBook();
        book.raise(ShipAlertKind.POINT_DEFENSE_ENGAGING, Optional.empty(), AlertLevel.CAUTION, 10L);
        book.replaceConditions(List.of(new ShipAlertCondition(ShipAlertKind.JAMMING_DETECTED, Optional.empty(),
                AlertLevel.WARNING)), 10L);
        ShipAlertProjection sent = overviewOf(book, 10L);
        ShipAlertBoard board = new ShipAlertBoard();
        board.accept(SHIP, sent, 500L);
        int lifetime = ShipAlertKind.POINT_DEFENSE_ENGAGING.lifetimeTicks();

        assertEquals(2, board.display(SHIP, 500L + lifetime - 1, 4).orElseThrow().rows().size());
        List<ShipAlertEntry> after = board.display(SHIP, 500L + lifetime, 4).orElseThrow().rows();
        assertEquals(List.of(ShipAlertKind.JAMMING_DETECTED), after.stream().map(ShipAlertEntry::kind).toList(),
                "the held condition stays until the server says it cleared; the event is gone on time");
    }

    @Test
    @DisplayName("a stale or duplicate delivery never replaces a newer one")
    void staleVersionsAreRejected() {
        ShipAlertBoard board = new ShipAlertBoard();
        ShipAlertProjection newer = projection(2L, AlertLevel.CRITICAL, ShipAlertKind.HULL_BREACH);
        ShipAlertProjection older = projection(1L, AlertLevel.CAUTION, ShipAlertKind.SHIELDS_HIT);

        assertTrue(board.accept(SHIP, newer, 0L));
        assertFalse(board.accept(SHIP, older, 1L));
        assertFalse(board.accept(SHIP, newer, 2L));
        assertEquals(ShipAlertKind.HULL_BREACH, board.display(SHIP, 3L, 4).orElseThrow().rows().get(0).kind());

        board.clear(SHIP);
        assertTrue(board.display(SHIP, 3L, 4).isEmpty(), "an entitlement removal leaves nothing to draw");
    }

    @Test
    @DisplayName("every alert, subject, and HUD string is a translation key the client ships")
    void everyAlertIsTranslatable() throws IOException {
        JsonObject lang;
        try (InputStream stream = ShipAlertPolicyTest.class.getResourceAsStream("/assets/voidcraft/lang/en_us.json")) {
            assertNotNull(stream, "en_us.json is on the client classpath");
            lang = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
        }
        for (ShipAlertKind kind : ShipAlertKind.values()) {
            assertTrue(lang.has(kind.translationKey()), "missing " + kind.translationKey());
        }
        for (ShipAlertKind.SubjectType type : ShipAlertKind.SubjectType.values()) {
            if (type == ShipAlertKind.SubjectType.NONE || type == ShipAlertKind.SubjectType.REGION) {
                continue;
            }
            ShipAlertSubject subject = type == ShipAlertKind.SubjectType.CELL
                    ? ShipAlertSubject.cell(new BlockCell(1, 2, 3))
                    : new ShipAlertSubject(type, 5L, Optional.empty());
            assertTrue(lang.has(ShipAlertPresentation.labelOf(subject).key()), "missing subject key for " + type);
        }
        for (ShieldRegion region : ShieldRegion.values()) {
            assertTrue(lang.has(ShipAlertPresentation.labelOf(ShipAlertSubject.region(region)).key()));
        }
        for (AlertLevel level : AlertLevel.values()) {
            assertTrue(lang.has(ShipAlertPresentation.levelKey(level)));
        }
        for (String key : List.of("voidcraft.ship_alert.header", "voidcraft.ship_alert.more",
                "voidcraft.ship_alert.count", "voidcraft.ship_alert.level_tag")) {
            assertTrue(lang.has(key), "missing " + key);
        }
    }

    /**
     * A projection carrying every live alert, worst first, at most
     * {@link ShipAlertProjection#MAX_ENTRIES}, the rest counted, as the Captain's overview does. It
     * is a fixture, built from model and contract types only because {@code voidcraft-client} may not
     * name the replication module: which alerts a scope carries, and with which subjects, is
     * {@code ShipAlertProjectorTest}'s to prove. What this class proves is the board — ordering,
     * local expiry, the display cap and the roll-up — on alerts the real {@link ShipAlertBook}
     * aggregated.
     */
    private static ShipAlertProjection overviewOf(ShipAlertBook book, long tick) {
        ShipAlertView view = ShipAlertView.of(book.live(tick));
        List<ShipAlertEntry> entries = new ArrayList<>();
        int rolledUp = 0;
        for (ShipAlert alert : view.alerts()) {
            if (alert.ticksRemaining(tick) == 0L) {
                continue;
            }
            if (entries.size() < ShipAlertProjection.MAX_ENTRIES) {
                entries.add(new ShipAlertEntry(alert.kind(), alert.level(), Optional.empty(), alert.count(),
                        alert.held(), alert.held() ? 0 : (int) alert.ticksRemaining(tick)));
            } else {
                rolledUp++;
            }
        }
        return new ShipAlertProjection(
                true, 1L, ShipAlertProjection.Scope.OVERVIEW, view.shipLevel(), entries, rolledUp);
    }

    private static ShipAlertProjection projection(long version, AlertLevel level, ShipAlertKind kind) {
        return new ShipAlertProjection(true, version, ShipAlertProjection.Scope.HUD, level,
                List.of(new ShipAlertEntry(kind, level, Optional.empty(), 1, false, kind.lifetimeTicks())), 0);
    }
}
