package dev.voidcraft.client.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.KnowledgeProjection;
import dev.voidcraft.contract.sensor.ScanProgressProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.sensor.TargetSolutionProjection;
import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.DisclosedField;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SubsystemClass;
import dev.voidcraft.model.station.CommandDomain;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #35: the pure derivation behind the Science HUD — joining a contact with its own scan
 * progress and reading a designated solution, with nothing that touches rendering.
 */
class ScienceHudPresentationTest {

    private static ContactProjection contact(long token, int confidencePermille, int ageTicks) {
        return new ContactProjection(
                new ContactToken(token),
                ContactState.TRACKED,
                ScanTier.BASIC,
                new Confidence(confidencePermille),
                ageTicks,
                Provenance.OWN_SENSORS,
                Set.of(CommandDomain.SENSORS),
                List.of(
                        new DisclosedField(KnowledgeField.PRESENCE, DisclosedValue.Existence.PRESENT),
                        new DisclosedField(KnowledgeField.BEARING, new DisclosedValue.Bucket(2, 4))));
    }

    @Test
    @DisplayName("a contact is joined with its own progress entry by token")
    void joinsContactWithItsOwnProgress() {
        ScanProgressProjection progress = new ScanProgressProjection(
                new ContactToken(1L), ScanTier.BASIC, ScanTier.DEEP, 250, 3, 5);
        ScienceProjection report = new ScienceProjection(
                new KnowledgeProjection(1L, List.of(contact(1L, 700, 40))),
                List.of(progress),
                Optional.empty());

        List<ScienceHudPresentation.ContactRow> rows = ScienceHudPresentation.rowsOf(report);

        assertEquals(1, rows.size());
        ScienceHudPresentation.ContactRow row = rows.get(0);
        assertEquals(new ContactToken(1L), row.token());
        assertEquals(700, row.confidencePermille());
        assertEquals(40, row.ageTicks());
        assertEquals(List.of("PRESENCE", "BEARING=2/4"), row.facts());
        assertEquals(ScanTier.BASIC, row.tier());
        assertEquals(ScanTier.DEEP, row.deepestReachable());
        assertEquals(250, row.progressPermille());
        assertEquals(3, row.uncertaintyBand());
        assertEquals(5, row.uncertaintyBandCount());
    }

    @Test
    @DisplayName("every disclosed value shape gets a readable description, not just a count")
    void everyDisclosedValueShapeIsDescribed() {
        ContactProjection contact = new ContactProjection(
                new ContactToken(2L),
                ContactState.TRACKED,
                ScanTier.DEEP,
                new Confidence(900),
                5,
                Provenance.OWN_SENSORS,
                Set.of(CommandDomain.SENSORS),
                List.of(
                        new DisclosedField(KnowledgeField.PRESENCE, DisclosedValue.Existence.PRESENT),
                        new DisclosedField(KnowledgeField.BEARING, new DisclosedValue.Bucket(1, 16)),
                        new DisclosedField(KnowledgeField.SHIELD_FREQUENCY_EXACT, new DisclosedValue.Exact(937L)),
                        new DisclosedField(
                                KnowledgeField.ESTIMATED_POSITION, new DisclosedValue.Vector(1200L, -400L, 900L, 1))));
        ScanProgressProjection progress =
                new ScanProgressProjection(new ContactToken(2L), ScanTier.DEEP, ScanTier.DEEP, 1000, 0, 5);
        ScienceProjection report = new ScienceProjection(
                new KnowledgeProjection(1L, List.of(contact)), List.of(progress), Optional.empty());

        List<String> facts = ScienceHudPresentation.rowsOf(report).get(0).facts();

        assertEquals(List.of(
                "PRESENCE",
                "BEARING=1/16",
                "SHIELD_FREQUENCY_EXACT=937",
                "ESTIMATED_POSITION=(1200,-400,900)"), facts);
    }

    @Test
    @DisplayName("a contact with no matching progress entry is omitted rather than guessed at")
    void aContactWithNoProgressEntryIsOmitted() {
        ScienceProjection report = new ScienceProjection(
                new KnowledgeProjection(1L, List.of(contact(1L, 700, 40))),
                List.of(),
                Optional.empty());

        assertTrue(ScienceHudPresentation.rowsOf(report).isEmpty());
    }

    @Test
    @DisplayName("no held designation means no solution row")
    void noDesignationMeansNoSolutionRow() {
        ScienceProjection report =
                new ScienceProjection(KnowledgeProjection.empty(), List.of(), Optional.empty());
        assertTrue(ScienceHudPresentation.solutionRowOf(report).isEmpty());
    }

    @Test
    @DisplayName("a designated subsystem solution reports its quality, age, and staleness")
    void aDesignatedSubsystemSolutionReports() {
        ScienceProjection report = new ScienceProjection(
                KnowledgeProjection.empty(),
                List.of(),
                Optional.of(new TargetSolutionProjection(
                        new ContactToken(1L), ScanTier.DEEP, 880, 12,
                        OptionalInt.of(2), Optional.of(SubsystemClass.WEAPON), true)));

        ScienceHudPresentation.SolutionRow row =
                ScienceHudPresentation.solutionRowOf(report).orElseThrow();
        assertEquals(880, row.qualityPermille());
        assertEquals(12, row.ageTicks());
        assertTrue(row.hasSubsystem());
        assertTrue(row.staleSubsystem());
    }
}
