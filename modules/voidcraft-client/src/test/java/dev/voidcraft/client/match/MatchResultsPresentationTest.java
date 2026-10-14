package dev.voidcraft.client.match;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.match.MatchResultsProjection;
import dev.voidcraft.model.match.MatchResults;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MatchResultsPresentationTest {
    @Test
    void bothHumanAndAiRowsExposeExactDamageWeaponsAndOwnRoleTime() {
        var totals = new MatchResults.Totals(123, Long.MAX_VALUE, 3, 4, 1, 2, 3, 4, 5, 81,
                List.of(new MatchResults.WeaponCount(MatchResults.Family.TORPEDO, 7, 6)));
        var projection = new MatchResultsProjection(UUID.randomUUID(), "fleet", "DRAW", "Match drawn", -1,
                List.of(new MatchResultsProjection.ShipRow(0, "Ship A", 0, "OPERATIONAL", totals),
                        new MatchResultsProjection.ShipRow(1, "Ship B", 1, "DISABLED", totals)),
                List.of(new MatchResultsProjection.ActorRow("Human", false, 0, 0, totals,
                                Map.of(MatchResults.Role.TACTICAL, 41L)),
                        new MatchResultsProjection.ActorRow("AI Helm", true, 1, 1, totals,
                                Map.of(MatchResults.Role.HELM, 40L))), List.of(), List.of());
        var rows = new java.util.ArrayList<>(MatchResultsPresentation.details(projection,
                MatchResultsPresentation.Page.CREW, 0));
        rows.addAll(MatchResultsPresentation.details(projection, MatchResultsPresentation.Page.CREW, 1));
        assertEquals(2, rows.stream().filter(row -> row.value().equals(Long.toString(Long.MAX_VALUE))).count());
        assertEquals(2, rows.stream().filter(row -> row.value().equals("7 / 6")).count());
        assertTrue(rows.stream().anyMatch(row -> row.value().equals("2.05 s")));
        assertTrue(rows.stream().anyMatch(row -> row.value().equals("2 s")));
        assertTrue(rows.stream().anyMatch(row -> row.label().equals("Human") && row.heading()));
        assertTrue(rows.stream().anyMatch(row -> row.label().equals("AI Helm") && row.heading()));
    }

    @Test
    void emptyAwardsStillHaveFourCardsAndBothSidesHaveSummaryCards() {
        var result = new MatchResultsProjection(UUID.randomUUID(), "fleet", "DRAW", "Time limit reached", -1,
                List.of(), List.of(), List.of(), List.of());
        var summary = MatchResultsPresentation.summary(result);
        assertEquals(2, summary.teams().size());
        assertEquals(4, summary.awards().size());
        assertTrue(summary.awards().stream().allMatch(award -> award.actorIndex() == -1));
        assertTrue(summary.teams().stream().allMatch(team -> team.ships() == 0));
    }
}
