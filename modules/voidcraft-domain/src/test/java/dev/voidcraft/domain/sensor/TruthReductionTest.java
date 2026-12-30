package dev.voidcraft.domain.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.DisclosureMatrix;
import dev.voidcraft.model.sensor.DisclosurePrecision;
import dev.voidcraft.model.sensor.IffRelation;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.station.CommandDomain;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TruthReductionTest {

    private static final Set<CommandDomain> SCIENCE = Set.of(CommandDomain.SENSORS);
    private static final Set<CommandDomain> TACTICAL =
            Set.of(CommandDomain.SHIELDS, CommandDomain.WEAPONS);
    private static final Set<CommandDomain> NONE = Set.of();

    private static List<BelievedField> reduce(ScanTier tier, Set<CommandDomain> grants) {
        return TruthReduction.reduce(SensorFixtures.truth(), SensorFixtures.estimate(),
                SensorFixtures.geometry(), tier, grants);
    }

    @Test
    void onlyADeepTacticalReadingNamesASparseBankWithoutAddingRows() {
        var hull = SensorFixtures.truth();
        var bank = ShipTruth.of(hull.ship(), hull.position(), hull.velocity(), hull.sizeMetres())
                .raisedFace(dev.voidcraft.model.shield.ShieldRegion.PORT, 612)
                .raisedFace(dev.voidcraft.model.shield.ShieldRegion.DORSAL, 943).build();
        var fields = TruthReduction.reduce(bank, SensorFixtures.estimate(), SensorFixtures.geometry(),
                ScanTier.DEEP, TACTICAL).stream().filter(b -> b.field() == KnowledgeField.SHIELD_REGION_CHARGE)
                .map(b -> ((DisclosedValue.Exact) b.value()).value()).toList();
        assertEquals(2, fields.size());
        var reading = dev.voidcraft.model.sensor.ShieldFaceReading.decode(fields.get(0)).orElseThrow();
        assertEquals(2, reading.face());
        assertEquals(20, reading.mask());
        assertEquals(612, reading.permille());
        assertEquals(943, dev.voidcraft.model.sensor.ShieldFaceReading.charge(fields.get(1)));
        assertTrue(dev.voidcraft.model.sensor.ShieldFaceReading.decode(612).isEmpty());
        var science = TruthReduction.reduce(bank, SensorFixtures.estimate(), SensorFixtures.geometry(),
                ScanTier.DEEP, SCIENCE);
        assertTrue(carriesExact(science, 612));
        assertTrue(carriesExact(science, 943));
        assertFalse(carriesExact(science, fields.get(0)));
        assertTrue(TruthReduction.reduce(bank, SensorFixtures.estimate(), SensorFixtures.geometry(),
                ScanTier.BETTER, TACTICAL).stream().noneMatch(b -> b.field() == KnowledgeField.SHIELD_REGION_CHARGE));
        assertTrue(TruthReduction.reduce(bank, SensorFixtures.estimate(), SensorFixtures.geometry(),
                ScanTier.DEEP, NONE).stream().noneMatch(b -> b.field() == KnowledgeField.SHIELD_REGION_CHARGE));
    }

    @Test
    void subsystemPagesRequireADeepWeaponsSeat() {
        assertTrue(SurveyDetail.admits(ScanTier.DEEP, TACTICAL));
        assertFalse(SurveyDetail.admits(ScanTier.BETTER, TACTICAL));
        assertFalse(SurveyDetail.admits(ScanTier.DEEP, NONE));
        assertFalse(SurveyDetail.admits(ScanTier.DEEP, SCIENCE));
    }

    private static boolean carriesExact(List<BelievedField> believed, long value) {
        return believed.stream().anyMatch(field ->
                field.value() instanceof DisclosedValue.Exact exact && exact.value() == value);
    }

    /**
     * Issue #174. This grid is sixteen metres wide and it was floored, so every position and every
     * velocity a classification disclosed was short on x, y and z at once — by eight metres on
     * average, which is a hull length, and always in the same world direction. An observer could
     * have added eight metres to every plot and been closer to the truth than the reduction
     * intended, and two observers on opposite sides of a contact agreed on which way to add it.
     *
     * <p>The sweep's own quantiser had the same defect and is what the issue was filed for; this
     * one is downstream of it, on the value a client actually plots, and is the coarser of the two.
     */
    @Test
    @DisplayName("a banded disclosure lands on the nearest grid line, and is as often long as short")
    void bandedDisclosureRoundsRatherThanFloors() {
        int quantum = DisclosureMatrix.BANDED_QUANTUM_CENTIMETRES;
        long signedError = 0L;
        long worstError = 0L;
        int longOfTruth = 0;
        int shortOfTruth = 0;
        // Twenty-five grid steps in ten-centimetre increments, symmetric about the world origin, so
        // the sample sees every phase of the grid and both sides of it.
        for (int step = -2000; step <= 2000; step++) {
            long centimetres = step * 10L;
            double metres = centimetres / 100.0;
            DisclosedValue.Vector vector =
                    TruthReduction.quantised(metres, -metres, metres, DisclosurePrecision.BANDED);
            assertEquals(0L, vector.x() % quantum, metres + " m is off the declared grid");
            // Odd symmetry, exactly: the reduction cannot know which side of the origin it is on.
            assertEquals(-vector.x(), vector.y(),
                    "the reduction of " + metres + " m must mirror the reduction of its negation");
            long error = vector.x() - centimetres;
            signedError += error;
            worstError = Math.max(worstError, Math.abs(error));
            if (error > 0L) {
                longOfTruth++;
            } else if (error < 0L) {
                shortOfTruth++;
            }
        }
        assertEquals(0L, signedError,
                "a symmetric sample must disclose no net displacement in any world direction");
        assertTrue(worstError <= quantum / 2L,
                "worst disclosed error was " + worstError + " cm, past the half-grid bound");
        assertEquals(longOfTruth, shortOfTruth,
                "the disclosure ran long " + longOfTruth + " times and short " + shortOfTruth);
    }

    /** An exact disclosure is on a one-centimetre grid, so rounding must not have coarsened it. */
    @Test
    @DisplayName("an exact disclosure is still the centimetre it always was")
    void exactDisclosureIsUnchanged() {
        DisclosedValue.Vector vector =
                TruthReduction.quantised(1234.56, -1234.56, 7.0, DisclosurePrecision.EXACT);
        assertEquals(123_456L, vector.x());
        assertEquals(-123_456L, vector.y());
        assertEquals(700L, vector.z());
        assertEquals(1L, vector.quantum());
        assertTrue(vector.isFullResolution());
    }

    /**
     * The metres-to-centimetres conversion is part of the reduction, and it is where Issue #174's
     * defect hid a second time.
     *
     * <p>The first fix rounded the grid step with {@code Math.rint} but left the conversion beneath
     * it as {@code Math.round}, which is {@code floor(x + 0.5)} — a tie broken <em>upward</em> on
     * both sides of zero, which is a fixed world direction, which is the whole defect. Two
     * independent reviews found it, with different counterexamples, and both are asserted here.
     *
     * <p>The {@code BANDED} pair is the sharper of the two, because it breaks the magnitude bound
     * and not only the symmetry: pre-rounding {@code 2399.5} to {@code 2400} manufactures an exact
     * tie at {@code 2400 / 1600}, and ties-to-even then picks {@code 3200} — the <em>second</em>
     * nearest grid line, 800.5 cm from the truth, past the half-grid bound the record claims. One
     * rounding instead of two is what makes the claim true.
     */
    @Test
    @DisplayName("the reduction of a coordinate is the reduction of its negation, sign flipped")
    void theDisclosureIsOddAboutZero() {
        // Each of these lands on an exact tie once scaled into grid units, which is precisely
        // where round-half-up and round-half-even part company. The old code disclosed the first
        // as 5 and its negation as -4; ties-to-even gives 4 and -4.
        assertOddAboutZero(0.045, DisclosurePrecision.EXACT, 4L);
        assertOddAboutZero(24.005, DisclosurePrecision.EXACT, 2400L);
        assertOddAboutZero(100.005, DisclosurePrecision.EXACT, 10_000L);
        assertOddAboutZero(23.995, DisclosurePrecision.BANDED, 1600L);
        assertOddAboutZero(791.995, DisclosurePrecision.BANDED, 78_400L);

        // And the bound the symmetry was hiding: 23.995 m is 2,399.5 cm, which is 799.5 cm from
        // the 1,600 cm grid line and 800.5 cm from the 3,200 cm one.
        long disclosed = TruthReduction
                .quantised(23.995, 0.0, 0.0, DisclosurePrecision.BANDED).x();
        assertTrue(Math.abs(disclosed - 2399.5) <= DisclosureMatrix.BANDED_QUANTUM_CENTIMETRES / 2,
                "disclosed " + disclosed + " cm is past half a grid step from 2,399.5 cm");
    }

    private static void assertOddAboutZero(
            double metres, DisclosurePrecision precision, long expected) {
        assertEquals(expected,
                TruthReduction.quantised(metres, 0.0, 0.0, precision).x(),
                metres + " m must disclose as " + expected);
        assertEquals(-expected,
                TruthReduction.quantised(-metres, 0.0, 0.0, precision).x(),
                "and " + -metres + " m as its negation");
    }

    /**
     * A coordinate exactly between two grid lines goes to the even one, on both sides of zero.
     *
     * <p>ADR-0031 Decision D3 makes this a decision rather than an accident: ties away from zero,
     * which is what {@code Math.round} does, is a bias in a fixed world direction again — small,
     * and of exactly the kind Issue #174 removed. Nothing asserted it until an independent review
     * pointed out that the sweep's own cases cannot tell {@code rint} from {@code round}.
     */
    @Test
    @DisplayName("a coordinate exactly between two grid lines goes to the even one")
    void tiesResolveToEven() {
        int quantum = DisclosureMatrix.BANDED_QUANTUM_CENTIMETRES;
        // 8 m is 800 cm, exactly half a 1,600 cm step: half a step from 0 and from 1,600, and 0 is
        // the even multiple. 24 m is 2,400 cm, half a step from 1,600 and 3,200, and 3,200 is.
        assertEquals(0L, TruthReduction.quantised(8.0, 0.0, 0.0, DisclosurePrecision.BANDED).x());
        assertEquals(2L * quantum,
                TruthReduction.quantised(24.0, 0.0, 0.0, DisclosurePrecision.BANDED).x());
        assertEquals(0L, TruthReduction.quantised(-8.0, 0.0, 0.0, DisclosurePrecision.BANDED).x());
        assertEquals(-2L * quantum,
                TruthReduction.quantised(-24.0, 0.0, 0.0, DisclosurePrecision.BANDED).x());
    }

    @Test
    @DisplayName("a basic reduction produces five detection fields and no exact number at all")
    void basicIsDetectionOnly() {
        List<BelievedField> believed = reduce(ScanTier.BASIC, SCIENCE);
        assertEquals(5, believed.size());
        assertTrue(believed.stream().noneMatch(
                field -> field.value() instanceof DisclosedValue.Exact));
        assertFalse(carriesExact(believed, SensorFixtures.SECRET_FREQUENCY));
        assertFalse(carriesExact(believed, SensorFixtures.SECRET_SHIELD_CHARGE));
    }

    @Test
    @DisplayName("no exact secret survives a reduction below the tier that grants it")
    void secretsNeverLeakDownward() {
        long[] secrets = {
            SensorFixtures.SECRET_FREQUENCY,
            SensorFixtures.SECRET_REACTOR_OUTPUT,
            SensorFixtures.SECRET_CREW,
            SensorFixtures.SECRET_SHIELD_CHARGE,
            SensorFixtures.SECRET_HULL};
        for (ScanTier tier : new ScanTier[] {ScanTier.NONE, ScanTier.BASIC, ScanTier.BETTER}) {
            for (Set<CommandDomain> grants : List.of(NONE, SCIENCE, TACTICAL)) {
                List<BelievedField> believed = reduce(tier, grants);
                for (long secret : secrets) {
                    assertFalse(carriesExact(believed, secret),
                            "secret " + secret + " leaked at " + tier + " with " + grants);
                }
            }
        }
    }

    @Test
    @DisplayName("a deep scan with no sensor role still carries no gated intelligence")
    void deepWithoutRoleCarriesNoIntelligence() {
        List<BelievedField> believed = reduce(ScanTier.DEEP, NONE);
        assertFalse(carriesExact(believed, SensorFixtures.SECRET_FREQUENCY));
        assertFalse(carriesExact(believed, SensorFixtures.SECRET_CREW));
        assertTrue(believed.stream()
                .noneMatch(field -> field.field() == KnowledgeField.SUBSYSTEM_CELLS));
        assertTrue(believed.stream()
                .noneMatch(field -> field.field() == KnowledgeField.CARGO_MANIFEST));
    }

    @Test
    @DisplayName("a deep Science or Tactical scan carries the exact frequency, and no shallower one does")
    void deepScienceEarnsTheFrequency() {
        assertTrue(carriesExact(reduce(ScanTier.DEEP, SCIENCE), SensorFixtures.SECRET_FREQUENCY));
        // ADR-0191 (plan 3.9, R1): Tactical is told everything Science is.
        assertTrue(carriesExact(reduce(ScanTier.DEEP, TACTICAL), SensorFixtures.SECRET_FREQUENCY));
        assertFalse(carriesExact(reduce(ScanTier.BETTER, TACTICAL), SensorFixtures.SECRET_FREQUENCY));
    }

    @Test
    @DisplayName("a deep Tactical scan earns mount cells and weakness, and every Science-gated field (ADR-0191)")
    void deepTacticalEarnsGunneryData() {
        List<BelievedField> believed = reduce(ScanTier.DEEP, TACTICAL);
        assertTrue(believed.stream()
                .anyMatch(field -> field.field() == KnowledgeField.WEAPON_MOUNT_CELLS));
        assertTrue(believed.stream()
                .anyMatch(field -> field.field() == KnowledgeField.STRUCTURAL_WEAKNESS));
        assertTrue(believed.stream()
                .anyMatch(field -> field.field() == KnowledgeField.SUBSYSTEM_CELLS));
        assertTrue(believed.stream()
                .anyMatch(field -> field.field() == KnowledgeField.CREW_COUNT));
    }

    @Test
    @DisplayName("a banded position is on its declared grid, and only a deep one is exact")
    void positionQuantisation() {
        DisclosedValue betterPosition = reduce(ScanTier.BETTER, SCIENCE).stream()
                .filter(field -> field.field() == KnowledgeField.ESTIMATED_POSITION)
                .findFirst().orElseThrow().value();
        DisclosedValue.Vector banded = (DisclosedValue.Vector) betterPosition;
        assertEquals(DisclosureMatrix.BANDED_QUANTUM_CENTIMETRES, banded.quantum());
        assertEquals(0L, banded.x() % DisclosureMatrix.BANDED_QUANTUM_CENTIMETRES);
        // The true x is 1234.56 m, which is 123,456 cm. The nearest 1,600 cm grid line is 123,200,
        // 77 steps up; the next one is 124,800 and it is more than twice as far.
        assertEquals(123_200L, banded.x());

        DisclosedValue deepPosition = reduce(ScanTier.DEEP, SCIENCE).stream()
                .filter(field -> field.field() == KnowledgeField.ESTIMATED_POSITION)
                .findFirst().orElseThrow().value();
        assertEquals(123_456L, ((DisclosedValue.Vector) deepPosition).x());
        assertTrue(((DisclosedValue.Vector) deepPosition).isFullResolution());
    }

    @Test
    @DisplayName("a band discloses a bucket index, not the value or the scale behind it")
    void bandsAreBuckets() {
        DisclosedValue shield = reduce(ScanTier.BETTER, SCIENCE).stream()
                .filter(field -> field.field() == KnowledgeField.SHIELD_STRENGTH_BAND)
                .findFirst().orElseThrow().value();
        DisclosedValue.Bucket bucket = (DisclosedValue.Bucket) shield;
        assertEquals(DisclosureMatrix.BANDED_BUCKETS, bucket.bucketCount());
        // 8,421 of 10,000 in sixteen bands is band 13.
        assertEquals(13, bucket.index());

        DisclosedValue coarseBearing = reduce(ScanTier.BASIC, SCIENCE).stream()
                .filter(field -> field.field() == KnowledgeField.BEARING)
                .findFirst().orElseThrow().value();
        assertEquals(DisclosureMatrix.COARSE_BUCKETS,
                ((DisclosedValue.Bucket) coarseBearing).bucketCount());
        // 210 degrees of 360 in four quadrants is quadrant 2.
        assertEquals(2, ((DisclosedValue.Bucket) coarseBearing).index());
    }

    @Test
    @DisplayName("every reduced value is stamped with the precision its tier granted")
    void valuesCarryTheirPrecision() {
        for (ScanTier tier : new ScanTier[] {ScanTier.BASIC, ScanTier.BETTER, ScanTier.DEEP}) {
            for (BelievedField field : reduce(tier, SCIENCE)) {
                assertEquals(DisclosureMatrix.INSTANCE.row(field.field()).precisionAt(tier),
                        field.precision());
                assertTrue(field.survivesAt(tier));
            }
        }
    }

    @Test
    @DisplayName("a coarse value survives a shed tier; a finer one does not")
    void survivalFollowsPrecision() {
        for (BelievedField field : reduce(ScanTier.DEEP, SCIENCE)) {
            switch (field.field()) {
                case PRESENCE, MOTION_STATE -> assertTrue(field.survivesAt(ScanTier.BASIC),
                        field.field() + " is the same precision at every tier");
                case SHIELD_FREQUENCY_EXACT, CARGO_MANIFEST, SUBSYSTEM_CELLS ->
                        assertFalse(field.survivesAt(ScanTier.BETTER),
                                field.field() + " must not survive a shed tier");
                case BEARING, RANGE_BAND, SIZE_BAND -> assertFalse(field.survivesAt(ScanTier.BASIC),
                        field.field() + " is narrower than a basic contact earns");
                default -> {
                    // The remaining fields are covered by the disclosure matrix tests directly.
                }
            }
        }
    }

    @Test
    @DisplayName("a list field is capped at the matrix's entry limit")
    void entryCapsApply() {
        ShipTruth.Builder builder = ShipTruth.of(SensorFixtures.TARGET,
                SensorFixtures.truth().position(), SensorFixtures.truth().velocity(), 50.0);
        for (int index = 0; index < 200; index++) {
            builder.vector(KnowledgeField.SUBSYSTEM_CELLS, index, 0L, 0L);
        }
        List<BelievedField> believed = TruthReduction.reduce(builder.build(),
                SensorFixtures.estimate(), SensorFixtures.geometry(), ScanTier.DEEP, SCIENCE);
        long cells = believed.stream()
                .filter(field -> field.field() == KnowledgeField.SUBSYSTEM_CELLS).count();
        assertEquals(16L, cells);
    }

    /**
     * Issue #224. The relation is a fact about the pair, so the geometry carries it. It must still
     * be withheld where the matrix withholds {@code IFF_RELATION}, and win over anything a truth
     * declares, because a relation on a ship's own truth would be one answer for every observer.
     */
    @Test
    @DisplayName("an assessed relation is disclosed as its bucket from BETTER, and withheld below it")
    void anAssessedRelationFollowsTheMatrix() {
        ObservationGeometry plain = SensorFixtures.geometry();
        for (IffRelation relation : IffRelation.values()) {
            ObservationGeometry assessed = new ObservationGeometry(
                    plain.rangeMetres(), plain.bearingDegrees(), plain.underWay(), Optional.of(relation));
            for (ScanTier tier : ScanTier.values()) {
                List<BelievedField> believed = TruthReduction.reduce(SensorFixtures.truth(),
                        SensorFixtures.estimate(), assessed, tier, NONE);
                List<BelievedField> iff = believed.stream()
                        .filter(field -> field.field() == KnowledgeField.IFF_RELATION).toList();
                if (tier.atLeast(ScanTier.BETTER)) {
                    assertEquals(1, iff.size(), "one relation at " + tier);
                    assertEquals(relation.bucket(), iff.get(0).value(),
                            "the assessed relation, not the fixture truth's declared bucket, at " + tier);
                    assertEquals(DisclosurePrecision.COARSE, iff.get(0).precision());
                } else {
                    assertTrue(iff.isEmpty(), "no relation at " + tier);
                }
            }
        }
    }
}
