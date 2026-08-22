package dev.voidcraft.domain.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.DisclosureMatrix;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.station.CommandDomain;
import java.util.List;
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

    private static boolean carriesExact(List<BelievedField> believed, long value) {
        return believed.stream().anyMatch(field ->
                field.value() instanceof DisclosedValue.Exact exact && exact.value() == value);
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
    @DisplayName("a deep Science scan is the only reduction that carries the exact frequency")
    void deepScienceEarnsTheFrequency() {
        assertTrue(carriesExact(reduce(ScanTier.DEEP, SCIENCE), SensorFixtures.SECRET_FREQUENCY));
        assertFalse(carriesExact(reduce(ScanTier.DEEP, TACTICAL), SensorFixtures.SECRET_FREQUENCY));
    }

    @Test
    @DisplayName("a deep Tactical scan earns mount cells and weakness, and nothing Science-gated")
    void deepTacticalEarnsGunneryData() {
        List<BelievedField> believed = reduce(ScanTier.DEEP, TACTICAL);
        assertTrue(believed.stream()
                .anyMatch(field -> field.field() == KnowledgeField.WEAPON_MOUNT_CELLS));
        assertTrue(believed.stream()
                .anyMatch(field -> field.field() == KnowledgeField.STRUCTURAL_WEAKNESS));
        assertTrue(believed.stream()
                .noneMatch(field -> field.field() == KnowledgeField.SUBSYSTEM_CELLS));
        assertTrue(believed.stream()
                .noneMatch(field -> field.field() == KnowledgeField.CREW_COUNT));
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
        // The true x is 1234.56 m, which is 123,456 cm. On a 1,600 cm grid that floors to 123,200.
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
}
