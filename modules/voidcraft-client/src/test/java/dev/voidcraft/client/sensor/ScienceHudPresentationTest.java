package dev.voidcraft.client.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.lock.LockProjection;
import dev.voidcraft.contract.pointdefense.PointDefenseProjection;
import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.KnowledgeProjection;
import dev.voidcraft.contract.sensor.ScanProgressProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.sensor.TargetSolutionProjection;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.lock.LockCause;
import dev.voidcraft.model.lock.LockState;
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
 *
 * <p>Issue #36 adds the two lines a crew gets about locks and about being jammed, and they are
 * derivations too: the lock line is a straight read of what the seat already received, and the
 * interference line is one presentation decision — a suite reporting nothing measurable is not
 * worth a line.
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
                Optional.empty(),
                List.of(),
                InterferenceBand.NONE,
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
                new KnowledgeProjection(1L, List.of(contact)), List.of(progress), Optional.empty(),
                List.of(), InterferenceBand.NONE,
                Optional.empty());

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
                Optional.empty(),
                List.of(),
                InterferenceBand.NONE,
                Optional.empty());

        assertTrue(ScienceHudPresentation.rowsOf(report).isEmpty());
    }

    @Test
    @DisplayName("no held designation means no solution row")
    void noDesignationMeansNoSolutionRow() {
        ScienceProjection report = new ScienceProjection(
                KnowledgeProjection.empty(), List.of(), Optional.empty(), List.of(),
                InterferenceBand.NONE,
                Optional.empty());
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
                        OptionalInt.of(2), Optional.of(SubsystemClass.WEAPON), true)),
                List.of(),
                InterferenceBand.NONE,
                Optional.empty());

        ScienceHudPresentation.SolutionRow row =
                ScienceHudPresentation.solutionRowOf(report).orElseThrow();
        assertEquals(880, row.qualityPermille());
        assertEquals(12, row.ageTicks());
        assertTrue(row.hasSubsystem());
        assertTrue(row.staleSubsystem());
    }

    private static ScienceProjection lockReport(
            List<LockProjection> locks, InterferenceBand interference) {
        return new ScienceProjection(
                KnowledgeProjection.empty(), List.of(), Optional.empty(), locks, interference,
                Optional.empty());
    }

    @Test
    @DisplayName("each of the seat's own locks becomes one row, in the order the report carries them")
    void locksBecomeRows() {
        ScienceProjection report = lockReport(
                List.of(
                        new LockProjection(new ContactToken(4L), LockState.LOCKED,
                                LockCause.SUSTAINED, 820, 1000, InterferenceBand.LIGHT),
                        new LockProjection(new ContactToken(9L), LockState.ACQUIRING,
                                LockCause.PROGRESS, 0, 340, InterferenceBand.NONE)),
                InterferenceBand.LIGHT);

        List<ScienceHudPresentation.LockRow> rows = ScienceHudPresentation.lockRowsOf(report);

        assertEquals(2, rows.size());
        ScienceHudPresentation.LockRow held = rows.get(0);
        assertEquals(new ContactToken(4L), held.contact());
        assertEquals(LockState.LOCKED, held.state());
        assertEquals(LockCause.SUSTAINED, held.cause());
        assertEquals(820, held.qualityPermille());
        assertEquals(1000, held.progressPermille());
        assertEquals(InterferenceBand.LIGHT, held.interference());
        assertTrue(held.guiding());

        ScienceHudPresentation.LockRow acquiring = rows.get(1);
        assertEquals(new ContactToken(9L), acquiring.contact());
        assertEquals(340, acquiring.progressPermille());
        assertEquals(0, acquiring.qualityPermille());
        assertFalse(acquiring.guiding(), "an acquisition in progress steers nothing yet");
    }

    @Test
    @DisplayName("a seat holding no locks gets no lock rows")
    void noLocksMeansNoRows() {
        assertTrue(ScienceHudPresentation.lockRowsOf(
                lockReport(List.of(), InterferenceBand.NONE)).isEmpty());
    }

    @Test
    @DisplayName("a suite measuring nothing gets no interference line, and any band above it does")
    void theInterferenceLineAppearsOnlyWhenThereIsSomethingToSay() {
        assertTrue(ScienceHudPresentation.interferenceRowOf(
                        lockReport(List.of(), InterferenceBand.NONE)).isEmpty(),
                "a permanent NONE line is noise, not information");
        assertEquals(Optional.of(InterferenceBand.LIGHT),
                ScienceHudPresentation.interferenceRowOf(lockReport(List.of(), InterferenceBand.LIGHT)));
        assertEquals(Optional.of(InterferenceBand.MODERATE),
                ScienceHudPresentation.interferenceRowOf(
                        lockReport(List.of(), InterferenceBand.MODERATE)));
        assertEquals(Optional.of(InterferenceBand.SEVERE),
                ScienceHudPresentation.interferenceRowOf(
                        lockReport(List.of(), InterferenceBand.SEVERE)));
    }

    private static ScienceProjection pointDefenseReport(PointDefenseProjection pointDefense) {
        return new ScienceProjection(
                KnowledgeProjection.empty(), List.of(), Optional.empty(), List.of(),
                InterferenceBand.NONE, Optional.ofNullable(pointDefense));
    }

    @Test
    @DisplayName("a seat with no point-defense projection gets no point-defense row")
    void noPointDefenseProjectionMeansNoRow() {
        assertTrue(ScienceHudPresentation.pointDefenseRowOf(pointDefenseReport(null)).isEmpty());
    }

    @Test
    @DisplayName("an array with every mount on AUTO is headlined AUTO")
    void aUniformAutoArrayIsHeadlinedAuto() {
        ScienceHudPresentation.PointDefenseRow row = ScienceHudPresentation.pointDefenseRowOf(
                pointDefenseReport(new PointDefenseProjection(0, 4, 0))).orElseThrow();

        assertEquals(ScienceHudPresentation.PointDefenseRow.Headline.AUTO, row.headline());
        assertEquals(4, row.mounts());
        assertEquals(4, row.auto());
        assertEquals(0, row.manual());
        assertEquals(0, row.off());
    }

    @Test
    @DisplayName("an array with every mount OFF is headlined OFF, and a lone MANUAL mount is headlined MANUAL")
    void uniformOffAndManualArraysAreHeadlinedByTheirMode() {
        ScienceHudPresentation.PointDefenseRow off = ScienceHudPresentation.pointDefenseRowOf(
                pointDefenseReport(new PointDefenseProjection(3, 0, 0))).orElseThrow();
        ScienceHudPresentation.PointDefenseRow manual = ScienceHudPresentation.pointDefenseRowOf(
                pointDefenseReport(new PointDefenseProjection(0, 0, 1))).orElseThrow();

        assertEquals(ScienceHudPresentation.PointDefenseRow.Headline.OFF, off.headline());
        assertEquals(3, off.mounts());
        assertEquals(ScienceHudPresentation.PointDefenseRow.Headline.MANUAL, manual.headline());
        assertEquals(1, manual.mounts());
    }

    @Test
    @DisplayName("an array whose mounts disagree is headlined MIXED and still carries every count")
    void aMixedArrayIsHeadlinedMixedAndKeepsItsCounts() {
        ScienceHudPresentation.PointDefenseRow row = ScienceHudPresentation.pointDefenseRowOf(
                pointDefenseReport(new PointDefenseProjection(1, 3, 2))).orElseThrow();

        assertEquals(ScienceHudPresentation.PointDefenseRow.Headline.MIXED, row.headline());
        assertEquals(6, row.mounts());
        assertEquals(3, row.auto());
        assertEquals(2, row.manual());
        assertEquals(1, row.off());
    }

    @Test
    @DisplayName("two modes in play is MIXED even when one of them holds a single mount")
    void oneStrayMountMakesTheArrayMixed() {
        ScienceHudPresentation.PointDefenseRow row = ScienceHudPresentation.pointDefenseRowOf(
                pointDefenseReport(new PointDefenseProjection(1, 7, 0))).orElseThrow();

        assertEquals(ScienceHudPresentation.PointDefenseRow.Headline.MIXED, row.headline());
    }

    // Issue #164: the tactical plot. Every value below is read from the report, and each bucket
    // becomes a region with exactly its own edges.

    @Test
    @DisplayName("a contact is placed at its disclosed bearing sector and range band, and no finer")
    void aContactIsPlacedAtItsDisclosedSectorAndBand() {
        ContactPlot plot = ScienceHudPresentation.plotOf(PlotFixtures.report(PlotFixtures.basic(4L, 1, 2)));

        ContactPlot.Contact entry = plot.contacts().get(0);
        assertEquals(ContactPlot.Placement.PLOTTED, entry.placement());
        assertEquals(90.0, entry.bearingFromDegrees(), 1e-9, "bucket 1 of 4 starts at east");
        assertEquals(180.0, entry.bearingToDegrees(), 1e-9, "and ends at south: the whole quadrant");
        assertEquals(0.5, entry.rangeFrom(), 1e-9);
        assertEquals(0.75, entry.rangeTo(), 1e-9);
    }

    @Test
    @DisplayName("a classified contact's sixteen-bucket bearing narrows the sector to its own bucket")
    void aClassifiedContactIsNarrowerThanADetection() {
        ContactPlot.Contact entry = ScienceHudPresentation.plotOf(
                PlotFixtures.report(PlotFixtures.classified(4L, 5, 9, 2))).contacts().get(0);

        assertEquals(112.5, entry.bearingFromDegrees(), 1e-9);
        assertEquals(135.0, entry.bearingToDegrees(), 1e-9);
        assertEquals(9 / 16.0, entry.rangeFrom(), 1e-9);
        assertEquals(10 / 16.0, entry.rangeTo(), 1e-9);
    }

    @Test
    @DisplayName("scan depth, the deepest reachable tier and progress come from the contact's own progress entry")
    void scanDepthAndProgressAreRead() {
        ContactPlot.Contact entry = ScienceHudPresentation.plotOf(
                PlotFixtures.report(PlotFixtures.basic(4L, 0, 0))).contacts().get(0);

        assertEquals(ScanTier.BASIC, entry.tier());
        assertEquals(ScanTier.DEEP, entry.deepestReachable());
        assertEquals(450, entry.progressPermille());
        assertEquals(Optional.of(ScanTier.BETTER), entry.nextTier(), "what another scan would buy");
    }

    @Test
    @DisplayName("a contact already as deep as the suite reaches promises no further tier")
    void aContactAtTheSuitesLimitPromisesNothingMore() {
        ContactProjection contact = PlotFixtures.basic(4L, 0, 0);
        ScienceProjection report = new ScienceProjection(
                new KnowledgeProjection(1L, List.of(contact)),
                List.of(new ScanProgressProjection(contact.token(), ScanTier.BASIC, ScanTier.BASIC, 0, 2, 5)),
                Optional.empty(), List.of(), InterferenceBand.NONE, Optional.empty());

        assertEquals(Optional.empty(), ScienceHudPresentation.plotOf(report).contacts().get(0).nextTier());
    }

    @Test
    @DisplayName("a contact with no progress entry is still plotted, with its scan outlook unknown")
    void aContactWithoutProgressIsStillPlotted() {
        ContactProjection contact = PlotFixtures.basic(4L, 3, 1);
        ScienceProjection report = new ScienceProjection(new KnowledgeProjection(1L, List.of(contact)), List.of(),
                Optional.empty(), List.of(), InterferenceBand.NONE, Optional.empty());

        ContactPlot.Contact entry = ScienceHudPresentation.plotOf(report).contacts().get(0);
        assertEquals(ContactPlot.Placement.PLOTTED, entry.placement());
        assertFalse(entry.scanKnown(), "the report did not say how deep this suite can go");
        assertEquals(Optional.empty(), entry.nextTier(), "so nothing is promised, and nothing is ruled out");
        assertEquals(ScanProgressProjection.uncertaintyBandOf(ScanTier.BASIC, contact.confidence(), 5),
                entry.uncertaintyBand(), "derived from the same two disclosed values the server uses");
    }

    @Test
    @DisplayName("freshness is the contact's own lifecycle state, and age fades the drawing")
    void freshnessIsTheAuthoritativeStateAndAgeFades() {
        ContactProjection live = PlotFixtures.basic(1L, 0, 0);
        ContactProjection stale = PlotFixtures.aged(PlotFixtures.basic(2L, 1, 1), ContactState.STALE, 150);
        ContactProjection degraded = PlotFixtures.aged(PlotFixtures.basic(3L, 2, 2), ContactState.DEGRADED, 50);

        List<ContactPlot.Contact> entries =
                ScienceHudPresentation.plotOf(PlotFixtures.report(live, stale, degraded)).contacts();

        assertEquals(ContactPlot.Freshness.LIVE, entries.get(0).freshness());
        assertEquals(ContactPlot.Freshness.STALE, entries.get(1).freshness());
        assertEquals(ContactPlot.Freshness.DEGRADED, entries.get(2).freshness());
        assertTrue(entries.get(1).fade() < entries.get(2).fade() && entries.get(2).fade() < entries.get(0).fade(),
                "an older contact is always drawn fainter than a younger one");
        assertEquals(1.0, ContactPlotPresentation.fadeOf(0), 1e-9);
        assertEquals(ContactPlotPresentation.FADE_FLOOR,
                ContactPlotPresentation.fadeOf(ContactPlotPresentation.FADE_FULL_TICKS * 4), 1e-9,
                "however old, a held contact never fades out of sight");
    }

    @Test
    @DisplayName("a lost contact is listed but never plotted, whatever fields it still carries")
    void aLostContactIsNotPlotted() {
        ContactProjection lost = PlotFixtures.aged(PlotFixtures.basic(5L, 1, 1), ContactState.LOST, 400);

        ContactPlot.Contact entry = ScienceHudPresentation.plotOf(PlotFixtures.report(lost)).contacts().get(0);

        assertEquals(ContactPlot.Placement.UNPLOTTED, entry.placement());
        assertEquals(ContactPlot.Freshness.LOST, entry.freshness());
        assertFalse(entry.drawn());
    }

    @Test
    @DisplayName("the plot carries the suite's interference band and nothing else about the jamming")
    void thePlotCarriesTheBand() {
        ContactPlot plot = ScienceHudPresentation.plotOf(
                PlotFixtures.report(InterferenceBand.MODERATE, PlotFixtures.basic(1L, 0, 0)));

        assertEquals(ContactPlot.Jamming.of(InterferenceBand.MODERATE), plot.jamming());
        assertTrue(plot.jamming().active());
        assertFalse(ScienceHudPresentation.plotOf(PlotFixtures.report()).jamming().active());
    }

    @Test
    @DisplayName("a report with nothing in it is vacant; anything at all in it is not")
    void vacantMeansNothingAtAll() {
        assertTrue(ScienceHudPresentation.vacant(PlotFixtures.report()));
        assertFalse(ScienceHudPresentation.vacant(PlotFixtures.report(PlotFixtures.basic(1L, 0, 0))));
        assertFalse(ScienceHudPresentation.vacant(PlotFixtures.report(InterferenceBand.LIGHT)),
                "a seat being jammed with an empty sky still has something to be told");
        assertFalse(ScienceHudPresentation.vacant(lockReport(List.of(new LockProjection(new ContactToken(2L),
                LockState.ACQUIRING, LockCause.PROGRESS, 0, 100, InterferenceBand.NONE)), InterferenceBand.NONE)));
    }
}
