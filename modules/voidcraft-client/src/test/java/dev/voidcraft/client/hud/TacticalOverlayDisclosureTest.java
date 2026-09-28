package dev.voidcraft.client.hud;

import static dev.voidcraft.client.hud.OverlayFixtures.north;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.KnowledgeProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.DisclosedField;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.DisclosureMatrix;
import dev.voidcraft.model.sensor.DisclosurePrecision;
import dev.voidcraft.model.sensor.FieldDisclosure;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.station.CommandDomain;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Issue #216's disclosure negatives, one per {@link KnowledgeField}, on {@code KnowledgeLeakTest}'s and
 * {@code SensorPayloadSecrecyTest}'s pattern.
 *
 * <p>Each case starts from the richest projection a seat can legally hold — every field
 * {@link DisclosureMatrix} discloses at {@code DEEP}, to a seat holding every domain — and withholds
 * one field. For a field the overlay reads, the mark must fall back to what "unknown" means for it:
 * no position is a strobe, no velocity is no pip and no closing rate, no relation is UNKNOWN, no
 * bearing or range reads UNKNOWN in the text alternative. For every other field the marks and the
 * listing must be exactly what they were, and changing that field's value must change nothing either:
 * the overlay draws no field it was not built to draw, so there is no path by which it could show
 * one.
 *
 * <p>A second pass walks every tier: wherever the matrix withholds a field the overlay reads, the
 * richest projection that tier may carry is marked as unknown for it.
 */
class TacticalOverlayDisclosureTest {

    /** The fields the overlay draws from. ADR-0078 D5 added the size band, which sizes the hull box. */
    private static final Set<KnowledgeField> READ = EnumSet.of(KnowledgeField.BEARING, KnowledgeField.RANGE_BAND,
            KnowledgeField.ESTIMATED_POSITION, KnowledgeField.ESTIMATED_VELOCITY, KnowledgeField.IFF_RELATION,
            KnowledgeField.SIZE_BAND);

    private static final Set<CommandDomain> EVERY_DOMAIN = EnumSet.allOf(CommandDomain.class);
    private static final AccessibilityConfig DEFAULTS = AccessibilityConfig.defaults();
    private static final OptionalDouble ROUND = OptionalDouble.of(400.0);

    /** A believed position 576 m north and a little east, so the richest contact is bracketed in view. */
    private static final long POSITION_X_CM = 4_800;
    private static final long POSITION_Z_CM = -57_600;

    /** The richest projection a seat at this tier may hold, with the one excluded field left out. */
    private static ContactProjection richestAt(ScanTier tier, Optional<KnowledgeField> excluded, boolean alternate) {
        List<DisclosedField> fields = new ArrayList<>();
        for (KnowledgeField field : DisclosureMatrix.INSTANCE.disclosedAt(tier, EVERY_DOMAIN)) {
            if (excluded.isPresent() && excluded.get() == field) {
                continue;
            }
            FieldDisclosure row = DisclosureMatrix.INSTANCE.row(field);
            fields.add(new DisclosedField(field, valueOf(field, row, row.precisionAt(tier), alternate)));
        }
        return new ContactProjection(new ContactToken(9L), ContactState.TRACKED, tier, new Confidence(900), 5,
                Provenance.OWN_SENSORS, EVERY_DOMAIN, fields);
    }

    private static DisclosedValue valueOf(KnowledgeField field, FieldDisclosure row, DisclosurePrecision precision,
            boolean alternate) {
        int quantum = precision == DisclosurePrecision.EXACT ? 1 : row.vectorQuantum();
        return switch (precision) {
            case EXISTENCE -> DisclosedValue.Existence.PRESENT;
            case COARSE -> new DisclosedValue.Bucket(alternate ? 0 : row.coarseScale() - 1, row.coarseScale());
            case BANDED -> row.bandedScale() >= 2
                    ? new DisclosedValue.Bucket(alternate ? 0 : row.bandedScale() - 1, row.bandedScale())
                    : vectorOf(field, quantum, alternate);
            case EXACT -> row.vectorQuantum() >= 1
                    ? vectorOf(field, quantum, alternate)
                    : new DisclosedValue.Exact(alternate ? 2L : 1L);
            case ABSENT -> throw new IllegalStateException("disclosedAt never returns an absent field");
        };
    }

    private static DisclosedValue.Vector vectorOf(KnowledgeField field, int quantum, boolean alternate) {
        long step = alternate ? quantum : 0L;
        return switch (field) {
            case ESTIMATED_POSITION -> new DisclosedValue.Vector(POSITION_X_CM, 0L, POSITION_Z_CM, quantum);
            case ESTIMATED_VELOCITY -> new DisclosedValue.Vector(1_600L, 0L, 1_600L, quantum);
            default -> new DisclosedValue.Vector(step, step, step, quantum);
        };
    }

    private static ScienceProjection reportOf(ContactProjection contact) {
        return new ScienceProjection(new KnowledgeProjection(1L, List.of(contact)), List.of(), Optional.empty(),
                List.of(), InterferenceBand.NONE, Optional.empty());
    }

    private static List<OverlayMark> marks(ContactProjection contact) {
        return TacticalOverlay.marksOf(north(), reportOf(contact), DEFAULTS, ROUND);
    }

    private static OverlayListing.Line listed(ContactProjection contact) {
        return OverlayListing.linesOf(OverlayContacts.of(reportOf(contact))).get(0);
    }

    @Test
    @DisplayName("the richest contact is fully marked: a bracket with a relation, a pip and a closing rate")
    void theRichestContactIsFullyMarked() {
        OverlayMark mark = marks(richestAt(ScanTier.DEEP, Optional.empty(), false)).get(0);
        assertEquals(OverlayMark.Kind.BRACKET, mark.kind());
        assertTrue(mark.identified());
        assertTrue(mark.pip());
        assertTrue(mark.closing());
    }

    @ParameterizedTest(name = "withholding {0}")
    @EnumSource(KnowledgeField.class)
    @DisplayName("withholding one field shows it as unknown if the overlay reads it, and changes nothing otherwise")
    void withholdingOneField(KnowledgeField field) {
        ContactProjection richest = richestAt(ScanTier.DEEP, Optional.empty(), false);
        ContactProjection withheld = richestAt(ScanTier.DEEP, Optional.of(field), false);
        assertTrue(richest.carries(field), field + " is disclosed at DEEP to a seat holding every domain");
        OverlayMark full = marks(richest).get(0);
        OverlayMark without = marks(withheld).get(0);
        OverlayListing.Line line = listed(withheld);
        switch (field) {
            case ESTIMATED_POSITION -> {
                assertEquals(OverlayMark.Kind.STROBE, without.kind(), "no position is a strobe, never a box");
                assertEquals(0.0, without.halfSize());
                assertFalse(without.pip(), "no position, no pip");
                assertFalse(without.closing(), "no position, no closing rate");
                assertEquals(OverlayMark.Range.BAND, without.range(), "the range falls back to the band alone");
                assertEquals(OverlayListing.Shape.BEARING, line.shape());
            }
            case ESTIMATED_VELOCITY -> {
                assertEquals(OverlayMark.Kind.BRACKET, without.kind());
                assertFalse(without.pip(), "no velocity, no pip");
                assertFalse(without.closing(), "no velocity, no closing rate");
            }
            case IFF_RELATION -> {
                assertFalse(without.identified());
                assertEquals(ConsoleState.UNKNOWN_AFFILIATION, without.colourState(), "unknown, never neutral");
                assertEquals(OverlayKeys.RELATION_UNKNOWN, line.relationKey());
            }
            case BEARING -> {
                assertTrue(full.sameAppearance(without), "a position still places the bracket without a bearing");
                assertFalse(line.bearing(), "the listing says the bearing is unknown");
            }
            case RANGE_BAND -> {
                assertTrue(full.sameAppearance(without), "a position still gives the range without a band");
                assertFalse(line.ranged(), "the listing says the band is unknown");
            }
            case SIZE_BAND -> {
                assertTrue(full.hullBox(), "the richest contact's hull is boxed");
                assertFalse(without.hullBox(), "no size, no hull box");
                assertEquals(OverlayMark.Kind.BRACKET, without.kind(), "the position still brackets it");
                assertEquals(full.x(), without.x(), 1e-9);
                assertEquals(full.y(), without.y(), 1e-9);
                assertTrue(without.halfSize() <= full.halfSize(), "without a size the bracket is the error radius");
                assertEquals(listed(richest), line, "the listing never said the size");
            }
            default -> {
                assertFalse(READ.contains(field));
                assertTrue(full.sameAppearance(without), field + " is not drawn, so withholding it changes no mark");
                assertEquals(listed(richest), line, field + " is not listed, so withholding it changes no line");
                ContactProjection altered = richestAt(ScanTier.DEEP, Optional.empty(), true);
                OverlayMark alteredMark = marks(withValuesOf(richest, altered, field)).get(0);
                assertTrue(full.sameAppearance(alteredMark), "a different " + field + " changes no mark either");
            }
        }
    }

    /** The richest contact with one field's value taken from another projection. */
    private static ContactProjection withValuesOf(
            ContactProjection base, ContactProjection donor, KnowledgeField field) {
        List<DisclosedField> fields = new ArrayList<>();
        for (DisclosedField entry : base.fields()) {
            if (entry.field() != field) {
                fields.add(entry);
            }
        }
        fields.addAll(donor.entriesOf(field));
        return new ContactProjection(base.token(), base.state(), base.tier(), base.confidence(), base.ageTicks(),
                base.provenance(), base.grants(), fields);
    }

    @Test
    @DisplayName("at every tier that withholds a field the overlay reads, that field is marked unknown")
    void everyTierMarksWithheldFieldsUnknown() {
        int negatives = 0;
        for (ScanTier tier : ScanTier.values()) {
            ContactProjection richest = richestAt(tier, Optional.empty(), false);
            List<OverlayMark> marks = marks(richest);
            OverlayListing.Line line = listed(richest);
            for (KnowledgeField field : READ) {
                if (DisclosureMatrix.INSTANCE.row(field).precisionAt(tier) != DisclosurePrecision.ABSENT) {
                    continue;
                }
                negatives++;
                switch (field) {
                    case ESTIMATED_POSITION -> assertTrue(marks.isEmpty()
                            || marks.get(0).kind() != OverlayMark.Kind.BRACKET, tier + ": no box without a position");
                    case ESTIMATED_VELOCITY -> assertTrue(marks.isEmpty() || !marks.get(0).pip(),
                            tier + ": no pip without a velocity");
                    case IFF_RELATION -> assertTrue(line.relation().isEmpty()
                            && (marks.isEmpty() || marks.get(0).colourState() == ConsoleState.UNKNOWN_AFFILIATION),
                            tier + ": unknown without a relation");
                    case BEARING -> assertFalse(line.bearing(), tier.name());
                    case RANGE_BAND -> assertFalse(line.ranged(), tier.name());
                    case SIZE_BAND -> assertTrue(marks.isEmpty() || !marks.get(0).hullBox(),
                            tier + ": no hull box without a size");
                    default -> throw new IllegalStateException(field.name());
                }
            }
        }
        assertEquals(9, negatives, "NONE withholds all six read fields, BASIC withholds position, velocity and IFF, "
                + "BETTER and DEEP withhold none");
    }
}
