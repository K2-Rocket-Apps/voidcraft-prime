package dev.voidcraft.client.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.DisclosedField;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.DisclosureMatrix;
import dev.voidcraft.model.sensor.DisclosurePrecision;
import dev.voidcraft.model.sensor.FieldDisclosure;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.station.CommandDomain;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #164's disclosure negatives: for every field the tactical plot reads, an observer whose scan
 * depth does not disclose it sees it as unknown — the whole axis, or "unidentified" — and never a
 * value, a default, or a best guess.
 *
 * <p>Each observer here is given the richest projection its tier legally allows: every field the
 * {@link DisclosureMatrix} discloses at that tier, to an observer holding every domain. So a value
 * appearing on the plot for a field the tier withholds could only have been invented by the plot.
 */
class ContactPlotDisclosureTest {

    /** The fields the plot reads. Each is proved separately below. */
    private static final List<KnowledgeField> PLOT_FIELDS =
            List.of(KnowledgeField.BEARING, KnowledgeField.RANGE_BAND, KnowledgeField.IFF_RELATION);

    private static final Set<CommandDomain> EVERY_DOMAIN = EnumSet.allOf(CommandDomain.class);

    /** The richest projection an observer at this tier may be sent, with every value at its highest bucket. */
    private static ContactProjection richestAt(ScanTier tier) {
        List<DisclosedField> fields = new ArrayList<>();
        for (KnowledgeField field : DisclosureMatrix.INSTANCE.disclosedAt(tier, EVERY_DOMAIN)) {
            FieldDisclosure row = DisclosureMatrix.INSTANCE.row(field);
            DisclosurePrecision precision = row.precisionAt(tier);
            DisclosedValue value = switch (precision) {
                case EXISTENCE -> DisclosedValue.Existence.PRESENT;
                case COARSE -> new DisclosedValue.Bucket(row.coarseScale() - 1, row.coarseScale());
                case BANDED -> row.bandedScale() >= 2
                        ? new DisclosedValue.Bucket(row.bandedScale() - 1, row.bandedScale())
                        : new DisclosedValue.Vector(0L, 0L, 0L, row.vectorQuantum());
                case EXACT -> row.vectorQuantum() >= 1
                        ? new DisclosedValue.Vector(0L, 0L, 0L, 1)
                        : new DisclosedValue.Exact(1L);
                case ABSENT -> throw new IllegalStateException("disclosedAt never returns an absent field");
            };
            fields.add(new DisclosedField(field, value));
        }
        return new ContactProjection(PlotFixtures.basic(9L, 0, 0).token(), ContactState.TRACKED, tier,
                PlotFixtures.basic(9L, 0, 0).confidence(), 5, PlotFixtures.basic(9L, 0, 0).provenance(),
                EVERY_DOMAIN, fields);
    }

    private static ContactPlot.Contact plotted(ContactProjection contact) {
        return ContactPlotPresentation.plotOf(PlotFixtures.report(contact)).contacts().get(0);
    }

    @Test
    @DisplayName("every field the plot reads is withheld at some tier, so every negative below is reachable")
    void everyPlotFieldHasAShallowTier() {
        for (KnowledgeField field : PLOT_FIELDS) {
            assertEquals(DisclosurePrecision.ABSENT, DisclosureMatrix.INSTANCE.row(field).precisionAt(ScanTier.NONE),
                    field + " must be withheld from an unscanned contact");
        }
    }

    @Test
    @DisplayName("a withheld bearing spans the whole circle: the plot never guesses a direction")
    void aWithheldBearingIsTheWholeCircle() {
        for (ScanTier tier : ScanTier.values()) {
            if (DisclosureMatrix.INSTANCE.row(KnowledgeField.BEARING).precisionAt(tier) != DisclosurePrecision.ABSENT) {
                continue;
            }
            ContactPlot.Contact entry = plotted(richestAt(tier));
            assertEquals(0.0, entry.bearingFromDegrees(), 0.0, tier + ": no bearing was disclosed");
            assertEquals(360.0, entry.bearingToDegrees(), 0.0, tier + ": no bearing was disclosed");
            assertTrue(entry.placement() == ContactPlot.Placement.UNPLOTTED
                    || entry.placement() == ContactPlot.Placement.RANGE_ONLY, tier + " must not be plotted by bearing");
        }
    }

    @Test
    @DisplayName("a withheld range spans every band: the plot never guesses a distance")
    void aWithheldRangeIsEveryBand() {
        for (ScanTier tier : ScanTier.values()) {
            if (DisclosureMatrix.INSTANCE.row(KnowledgeField.RANGE_BAND).precisionAt(tier)
                    != DisclosurePrecision.ABSENT) {
                continue;
            }
            ContactPlot.Contact entry = plotted(richestAt(tier));
            assertEquals(0.0, entry.rangeFrom(), 0.0, tier + ": no range was disclosed");
            assertEquals(1.0, entry.rangeTo(), 0.0, tier + ": no range was disclosed");
            assertTrue(entry.placement() == ContactPlot.Placement.UNPLOTTED
                    || entry.placement() == ContactPlot.Placement.BEARING_ONLY, tier + " must not be plotted by range");
        }
    }

    @Test
    @DisplayName("a withheld relation is unidentified, never a default side")
    void aWithheldRelationIsUnidentified() {
        int negatives = 0;
        for (ScanTier tier : ScanTier.values()) {
            if (DisclosureMatrix.INSTANCE.row(KnowledgeField.IFF_RELATION).precisionAt(tier)
                    != DisclosurePrecision.ABSENT) {
                continue;
            }
            negatives++;
            ContactPlot.Contact entry = plotted(richestAt(tier));
            assertEquals(ContactPlot.Identification.UNIDENTIFIED, entry.identification(), tier.name());
            assertFalse(entry.identification().identified(), tier.name());
        }
        assertEquals(2, negatives, "NONE and BASIC both withhold the relation today");
    }

    @Test
    @DisplayName("an unscanned contact is unplotted and unidentified")
    void anUnscannedContactIsUnknownOnEveryAxis() {
        ContactPlot.Contact entry = plotted(PlotFixtures.unscanned(3L));

        assertEquals(ContactPlot.Placement.UNPLOTTED, entry.placement());
        assertFalse(entry.drawn());
        assertEquals(ContactPlot.Identification.UNIDENTIFIED, entry.identification());
        assertEquals(ScanTier.NONE, entry.tier());
    }

    @Test
    @DisplayName("a disclosed field reads as exactly its bucket, at every tier that discloses it")
    void aDisclosedFieldReadsAsItsBucket() {
        for (ScanTier tier : ScanTier.values()) {
            ContactPlot.Contact entry = plotted(richestAt(tier));
            FieldDisclosure bearing = DisclosureMatrix.INSTANCE.row(KnowledgeField.BEARING);
            DisclosurePrecision precision = bearing.precisionAt(tier);
            if (precision == DisclosurePrecision.ABSENT) {
                continue;
            }
            int scale = precision == DisclosurePrecision.COARSE ? bearing.coarseScale() : bearing.bandedScale();
            assertEquals(360.0 - 360.0 / scale, entry.bearingFromDegrees(), 1e-9, tier.name());
            assertEquals(360.0, entry.bearingToDegrees(), 1e-9, tier.name());
        }
    }
}
