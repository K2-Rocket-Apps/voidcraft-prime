package dev.voidcraft.bootstrap.match;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.combat.ShipCombatStatus;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** ADR-0120 D4's outcome rule as a pure function of ship statuses and ticks. */
class MatchOutcomeRuleTest {

    private static final int LIMIT = 18_000;
    private static final int WINDOW = 1_200;

    private static MatchOutcomeRule.Standing ship(String name, MatchSide side, ShipCombatStatus status) {
        return new MatchOutcomeRule.Standing(name, side, status, status == ShipCombatStatus.OPERATIONAL ? ""
                : "weapons lost");
    }

    private static List<MatchOutcomeRule.Standing> fleet(ShipCombatStatus a1, ShipCombatStatus a2,
            ShipCombatStatus b1, ShipCombatStatus b2) {
        return List.of(ship("A1", MatchSide.A, a1), ship("A2", MatchSide.A, a2), ship("B1", MatchSide.B, b1),
                ship("B2", MatchSide.B, b2));
    }

    private static final ShipCombatStatus OK = ShipCombatStatus.OPERATIONAL;
    private static final ShipCombatStatus KILLED = ShipCombatStatus.MISSION_KILLED;
    private static final ShipCombatStatus GONE = ShipCombatStatus.DESTROYED;

    @Test
    void aSideWithAnOperationalShipIsIn() {
        MatchOutcomeRule rule = new MatchOutcomeRule(0, LIMIT, WINDOW);
        assertEquals(Optional.empty(), rule.evaluate(10, fleet(OK, KILLED, KILLED, OK)));
        assertTrue(rule.windowSince(MatchSide.A).isEmpty());
        assertTrue(rule.windowSince(MatchSide.B).isEmpty());
    }

    @Test
    void aSideOutOfTheFightForTheWholeWindowLoses() {
        MatchOutcomeRule rule = new MatchOutcomeRule(0, LIMIT, WINDOW);
        assertEquals(Optional.empty(), rule.evaluate(100, fleet(OK, OK, KILLED, GONE)));
        assertEquals(100, rule.windowSince(MatchSide.B).getAsLong());
        assertEquals(Optional.empty(), rule.evaluate(100 + WINDOW - 1, fleet(OK, OK, KILLED, GONE)));
        MatchResult result = rule.evaluate(100 + WINDOW, fleet(OK, OK, KILLED, GONE)).orElseThrow();
        assertEquals(MatchResult.Kind.VICTORY, result.kind());
        assertEquals(MatchSide.A, result.winner().orElseThrow());
        assertEquals(MatchResult.Verdict.DEFEAT, result.verdict(MatchSide.B));
        assertTrue(result.cause().contains("no ship of Side B was operational for 60 s"), result.cause());
        assertTrue(result.cause().contains("B1 MISSION_KILLED, weapons lost"), result.cause());
    }

    @Test
    void aRepairInsideTheWindowClosesIt() {
        MatchOutcomeRule rule = new MatchOutcomeRule(0, LIMIT, WINDOW);
        rule.evaluate(100, fleet(OK, OK, KILLED, KILLED));
        assertEquals(Optional.empty(), rule.evaluate(700, fleet(OK, OK, OK, KILLED)), "back in the fight");
        assertTrue(rule.windowSince(MatchSide.B).isEmpty());
        // Out again: a fresh window, not the remainder of the old one.
        rule.evaluate(800, fleet(OK, OK, KILLED, KILLED));
        assertEquals(Optional.empty(), rule.evaluate(800 + WINDOW - 1, fleet(OK, OK, KILLED, KILLED)));
        assertTrue(rule.evaluate(800 + WINDOW, fleet(OK, OK, KILLED, KILLED)).isPresent());
    }

    @Test
    void everyShipDestroyedIsOutAtOnce() {
        MatchOutcomeRule rule = new MatchOutcomeRule(0, LIMIT, WINDOW);
        MatchResult result = rule.evaluate(50, fleet(GONE, GONE, OK, KILLED)).orElseThrow();
        assertEquals(MatchSide.B, result.winner().orElseThrow());
        assertTrue(result.cause().contains("every ship of Side A is DESTROYED"), result.cause());
    }

    @Test
    void bothSidesOutOnOneTickIsADraw() {
        MatchOutcomeRule rule = new MatchOutcomeRule(0, LIMIT, WINDOW);
        MatchResult result = rule.evaluate(50, fleet(GONE, GONE, GONE, GONE)).orElseThrow();
        assertEquals(MatchResult.Kind.DRAW, result.kind());
        assertEquals(MatchResult.Verdict.DRAW, result.verdict(MatchSide.A));
        assertTrue(result.cause().startsWith("both sides went out on the same tick"), result.cause());

        MatchOutcomeRule windows = new MatchOutcomeRule(0, LIMIT, WINDOW);
        windows.evaluate(10, fleet(KILLED, KILLED, KILLED, KILLED));
        assertEquals(MatchResult.Kind.DRAW,
                windows.evaluate(10 + WINDOW, fleet(KILLED, KILLED, KILLED, KILLED)).orElseThrow().kind());
    }

    @Test
    void theTimeLimitWithBothSidesInIsADraw() {
        MatchOutcomeRule rule = new MatchOutcomeRule(1_000, LIMIT, WINDOW);
        assertEquals(Optional.empty(), rule.evaluate(1_000 + LIMIT - 1, fleet(OK, KILLED, OK, OK)));
        MatchResult result = rule.evaluate(1_000 + LIMIT, fleet(OK, KILLED, OK, OK)).orElseThrow();
        assertEquals(MatchResult.Kind.DRAW, result.kind());
        assertTrue(result.cause().contains("900 s time limit"), result.cause());
    }

    @Test
    void aSideGoingOutOnTheLimitTickLosesRatherThanDraws() {
        MatchOutcomeRule rule = new MatchOutcomeRule(0, LIMIT, WINDOW);
        MatchResult result = rule.evaluate(LIMIT, fleet(OK, OK, GONE, GONE)).orElseThrow();
        assertEquals(MatchResult.Kind.VICTORY, result.kind());
    }

    @Test
    void definitionsAreValidated() {
        MatchDefinition one = MatchDefinition.alphaFleetBattle(1);
        assertEquals(1, one.shipsPerSide());
        assertEquals(16, one.seats(), "8 seats a hull (ADR-0120 D2)");
        assertEquals(18_000, one.timeLimitTicks());
        MatchDefinition two = MatchDefinition.alphaFleetBattle(2);
        assertEquals(List.of(MatchHull.ENDEAVOUR, MatchHull.STRAKE), two.sides().get(MatchSide.B));
        assertThrows(IllegalArgumentException.class, () -> MatchDefinition.alphaFleetBattle(3));
        assertThrows(IllegalArgumentException.class, () -> new MatchDefinition("x", "X",
                java.util.Map.of(MatchSide.A, List.of(MatchHull.ENDEAVOUR),
                        MatchSide.B, List.of(MatchHull.ENDEAVOUR, MatchHull.STRAKE)),
                MatchDefinition.OutcomeRule.LAST_SIDE_OPERATIONAL, 1, 1, 1, 1, 1, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> one.withTimeLimitTicks(0));
    }

    @Test
    void theArenaIsReadFromItsProperty() {
        assertEquals(MatchArena.DEFAULT, MatchArena.parse(null));
        MatchArena space = MatchArena.parse("voidcraft:space, 100, 64.5, -200");
        assertEquals("voidcraft", space.dimension().namespace());
        assertEquals(64.5, space.origin().y());
        assertThrows(IllegalArgumentException.class, () -> MatchArena.parse("overworld,1,2,3"));
        assertThrows(IllegalArgumentException.class, () -> MatchArena.parse("minecraft:overworld,1,two,3"));
    }
}
