package dev.voidcraft.model.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.station.CommandDomain;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DisclosureMatrixTest {

    private static final Set<CommandDomain> NO_GRANTS = Set.of();
    private static final Set<CommandDomain> SCIENCE = Set.of(CommandDomain.SENSORS);
    private static final Set<CommandDomain> TACTICAL =
            Set.of(CommandDomain.SHIELDS, CommandDomain.WEAPONS);

    @Test
    @DisplayName("every planned datum has a row, so a forgotten decision is not a silent policy")
    void totality() {
        for (KnowledgeField field : KnowledgeField.values()) {
            FieldDisclosure row = DisclosureMatrix.INSTANCE.row(field);
            assertEquals(field, row.field());
            assertEquals(DisclosurePrecision.ABSENT, row.precisionAt(ScanTier.NONE));
        }
    }

    @Test
    @DisplayName("Tactical is told everything Science is, at every tier (plan 3.9, R1)")
    void tacticalSeesEverythingScienceSees() {
        for (ScanTier tier : ScanTier.values()) {
            Set<KnowledgeField> science = DisclosureMatrix.INSTANCE.disclosedAt(tier, SCIENCE);
            Set<KnowledgeField> tactical = DisclosureMatrix.INSTANCE.disclosedAt(tier, TACTICAL);
            assertTrue(tactical.containsAll(science),
                    "at " + tier + " Tactical misses " + difference(science, tactical));
        }
    }

    @Test
    @DisplayName("a Science seat is not given Tactical's weapon fields by the same rule")
    void scienceIsNotGivenTheWeaponFields() {
        Set<KnowledgeField> science = DisclosureMatrix.INSTANCE.disclosedAt(ScanTier.DEEP, SCIENCE);
        assertFalse(science.contains(KnowledgeField.WEAPON_MOUNT_CELLS));
        assertFalse(science.contains(KnowledgeField.STRUCTURAL_WEAKNESS));
    }

    @Test
    @DisplayName("a role holding neither domain is still told no gated field")
    void theWidenedGateAdmitsOnlyWeapons() {
        Set<CommandDomain> helm = Set.of(CommandDomain.FLIGHT);
        FieldDisclosure row = DisclosureMatrix.INSTANCE.row(KnowledgeField.SUBSYSTEM_CELLS);
        assertTrue(row.admits(TACTICAL));
        assertTrue(row.admits(SCIENCE));
        assertFalse(row.admits(helm));
        assertFalse(row.admits(NO_GRANTS));
    }

    private static Set<KnowledgeField> difference(Set<KnowledgeField> from, Set<KnowledgeField> minus) {
        Set<KnowledgeField> left = EnumSet.noneOf(KnowledgeField.class);
        left.addAll(from);
        left.removeAll(minus);
        return left;
    }

    @Test
    @DisplayName("an unscanned contact discloses nothing at all")
    void unscannedDisclosesNothing() {
        assertTrue(DisclosureMatrix.INSTANCE.disclosedAt(ScanTier.NONE, SCIENCE).isEmpty());
        assertTrue(DisclosureMatrix.INSTANCE.disclosedAt(ScanTier.NONE, TACTICAL).isEmpty());
    }

    @Test
    @DisplayName("exact frequency, subsystem, cargo and internal data are DEEP-only and role-gated")
    void gatedIntelligence() {
        Set<KnowledgeField> gated = EnumSet.of(
                KnowledgeField.SHIELD_FREQUENCY_EXACT,
                KnowledgeField.SHIELD_REGION_CHARGE,
                KnowledgeField.WEAPON_MOUNT_CELLS,
                KnowledgeField.SUBSYSTEM_INVENTORY,
                KnowledgeField.SUBSYSTEM_HEALTH,
                KnowledgeField.SUBSYSTEM_CELLS,
                KnowledgeField.REACTOR_OUTPUT_EXACT,
                KnowledgeField.POWER_TOPOLOGY,
                KnowledgeField.CARGO_MANIFEST,
                KnowledgeField.CREW_COUNT,
                KnowledgeField.STRUCTURAL_WEAKNESS,
                KnowledgeField.INTERNAL_LAYOUT);
        for (KnowledgeField field : gated) {
            FieldDisclosure row = DisclosureMatrix.INSTANCE.row(field);
            assertEquals(ScanTier.DEEP, row.minimumTier(), field + " must be DEEP-only");
            assertTrue(row.requiredDomain().isPresent(), field + " must be role-gated");
            assertFalse(row.disclosedTo(ScanTier.DEEP, NO_GRANTS),
                    field + " must stay hidden from a role with no domain");
        }
    }

    @Test
    @DisplayName("a deep scan alone is not enough: the two gates are independent")
    void tierAndRoleAreIndependent() {
        Set<KnowledgeField> deepNoRole = DisclosureMatrix.INSTANCE.disclosedAt(ScanTier.DEEP,
                NO_GRANTS);
        assertFalse(deepNoRole.contains(KnowledgeField.SHIELD_FREQUENCY_EXACT));
        assertFalse(deepNoRole.contains(KnowledgeField.CARGO_MANIFEST));

        Set<KnowledgeField> betterScience = DisclosureMatrix.INSTANCE.disclosedAt(ScanTier.BETTER,
                SCIENCE);
        assertFalse(betterScience.contains(KnowledgeField.SHIELD_FREQUENCY_EXACT),
                "the SENSORS domain must not substitute for scan depth");

        assertTrue(DisclosureMatrix.INSTANCE.disclosedAt(ScanTier.DEEP, SCIENCE)
                .contains(KnowledgeField.SHIELD_FREQUENCY_EXACT));
    }

    @Test
    @DisplayName("Tactical earns Science's deep intelligence and keeps its own (plan 3.9, R1)")
    void rolesDiffer() {
        Set<KnowledgeField> science = DisclosureMatrix.INSTANCE.disclosedAt(ScanTier.DEEP, SCIENCE);
        Set<KnowledgeField> tactical =
                DisclosureMatrix.INSTANCE.disclosedAt(ScanTier.DEEP, TACTICAL);
        assertTrue(science.contains(KnowledgeField.CARGO_MANIFEST));
        assertTrue(tactical.contains(KnowledgeField.CARGO_MANIFEST));
        assertTrue(tactical.contains(KnowledgeField.STRUCTURAL_WEAKNESS));
        assertFalse(science.contains(KnowledgeField.STRUCTURAL_WEAKNESS));
    }

    @Test
    @DisplayName("no internal component coordinate is disclosed below a deep scan")
    void noInternalCoordinatesBelowDeep() {
        Set<KnowledgeField> coordinates = EnumSet.of(
                KnowledgeField.SUBSYSTEM_CELLS,
                KnowledgeField.WEAPON_MOUNT_CELLS,
                KnowledgeField.INTERNAL_LAYOUT,
                KnowledgeField.STRUCTURAL_WEAKNESS);
        for (ScanTier tier : new ScanTier[] {ScanTier.NONE, ScanTier.BASIC, ScanTier.BETTER}) {
            for (KnowledgeField field : coordinates) {
                assertEquals(DisclosurePrecision.ABSENT,
                        DisclosureMatrix.INSTANCE.row(field).precisionAt(tier),
                        field + " must be absent at " + tier);
            }
        }
    }

    @Test
    @DisplayName("a row whose disclosure narrows as the scan deepens cannot be built")
    void precisionNeverNarrows() {
        assertThrows(IllegalArgumentException.class, () -> new FieldDisclosure(
                KnowledgeField.BEARING,
                DisclosurePrecision.ABSENT,
                DisclosurePrecision.EXACT,
                DisclosurePrecision.COARSE,
                DisclosurePrecision.EXACT,
                Optional.empty(),
                1, 4, 16, 0));
    }

    @Test
    @DisplayName("a row that discloses at the unscanned tier, or never, cannot be built")
    void degenerateRowsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new FieldDisclosure(
                KnowledgeField.PRESENCE,
                DisclosurePrecision.EXISTENCE,
                DisclosurePrecision.EXISTENCE,
                DisclosurePrecision.EXISTENCE,
                DisclosurePrecision.EXISTENCE,
                Optional.empty(),
                1, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new FieldDisclosure(
                KnowledgeField.PRESENCE,
                DisclosurePrecision.ABSENT,
                DisclosurePrecision.ABSENT,
                DisclosurePrecision.ABSENT,
                DisclosurePrecision.ABSENT,
                Optional.empty(),
                1, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new FieldDisclosure(
                KnowledgeField.PRESENCE,
                DisclosurePrecision.ABSENT,
                DisclosurePrecision.EXISTENCE,
                DisclosurePrecision.EXISTENCE,
                DisclosurePrecision.EXISTENCE,
                Optional.empty(),
                0, 0, 0, 0));
    }

    @Test
    @DisplayName("a row that discloses in buckets or bands without declaring a scale is refused")
    void scalesAreRequired() {
        assertThrows(IllegalArgumentException.class, () -> new FieldDisclosure(
                KnowledgeField.BEARING,
                DisclosurePrecision.ABSENT,
                DisclosurePrecision.COARSE,
                DisclosurePrecision.BANDED,
                DisclosurePrecision.BANDED,
                Optional.empty(),
                1, 0, 16, 0));
        assertThrows(IllegalArgumentException.class, () -> new FieldDisclosure(
                KnowledgeField.BEARING,
                DisclosurePrecision.ABSENT,
                DisclosurePrecision.COARSE,
                DisclosurePrecision.BANDED,
                DisclosurePrecision.BANDED,
                Optional.empty(),
                1, 4, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new FieldDisclosure(
                KnowledgeField.BEARING,
                DisclosurePrecision.ABSENT,
                DisclosurePrecision.COARSE,
                DisclosurePrecision.BANDED,
                DisclosurePrecision.BANDED,
                Optional.empty(),
                1, 4, 16, 1600));
    }

    @Test
    @DisplayName("a value at the right precision but the wrong scale is refused")
    void scaleIsBoundToPrecision() {
        // The decay guard depends on this. A sixteen-band bearing and a four-band bearing are
        // both buckets; without the scale check the finer one could travel under the coarser
        // field's label, which is exactly what shedding a tier is supposed to prevent.
        assertThrows(IllegalArgumentException.class, () -> DisclosureMatrix.requireCompatible(
                KnowledgeField.BEARING,
                DisclosurePrecision.COARSE,
                new DisclosedValue.Bucket(9, DisclosureMatrix.BANDED_BUCKETS)));
        assertThrows(IllegalArgumentException.class, () -> DisclosureMatrix.requireCompatible(
                KnowledgeField.BEARING,
                DisclosurePrecision.BANDED,
                new DisclosedValue.Bucket(1, DisclosureMatrix.COARSE_BUCKETS)));
        assertThrows(IllegalArgumentException.class, () -> DisclosureMatrix.requireCompatible(
                KnowledgeField.ESTIMATED_POSITION,
                DisclosurePrecision.BANDED,
                new DisclosedValue.Vector(200L, 0L, 0L, 100)));
        assertThrows(IllegalArgumentException.class, () -> DisclosureMatrix.requireCompatible(
                KnowledgeField.SHIELD_FREQUENCY_EXACT,
                DisclosurePrecision.EXACT,
                new DisclosedValue.Vector(1L, 2L, 3L, 1)));
        assertThrows(IllegalArgumentException.class, () -> DisclosureMatrix.requireCompatible(
                KnowledgeField.SUBSYSTEM_CELLS,
                DisclosurePrecision.EXACT,
                new DisclosedValue.Exact(7L)));

        DisclosureMatrix.requireCompatible(KnowledgeField.BEARING, DisclosurePrecision.COARSE,
                new DisclosedValue.Bucket(1, DisclosureMatrix.COARSE_BUCKETS));
        DisclosureMatrix.requireCompatible(KnowledgeField.MOTION_STATE, DisclosurePrecision.COARSE,
                new DisclosedValue.Bucket(1, 2));
        DisclosureMatrix.requireCompatible(KnowledgeField.SUBSYSTEM_CELLS,
                DisclosurePrecision.EXACT, new DisclosedValue.Vector(1L, 2L, 3L, 1));
    }

    @Test
    @DisplayName("a value shape finer than the precision it claims is refused")
    void shapesAreBoundToPrecision() {
        assertThrows(IllegalArgumentException.class, () -> DisclosureMatrix.requireCompatible(
                KnowledgeField.SHIELD_STRENGTH_BAND,
                DisclosurePrecision.BANDED,
                new DisclosedValue.Exact(937L)));
        assertThrows(IllegalArgumentException.class, () -> DisclosureMatrix.requireCompatible(
                KnowledgeField.ESTIMATED_POSITION,
                DisclosurePrecision.BANDED,
                new DisclosedValue.Vector(100L, 200L, 300L, 1)));
        assertThrows(IllegalArgumentException.class, () -> DisclosureMatrix.requireCompatible(
                KnowledgeField.PRESENCE,
                DisclosurePrecision.ABSENT,
                DisclosedValue.Existence.PRESENT));
        DisclosureMatrix.requireCompatible(
                KnowledgeField.ESTIMATED_POSITION,
                DisclosurePrecision.BANDED,
                new DisclosedValue.Vector(1600L, 3200L, 0L, 1600));
        DisclosureMatrix.requireCompatible(
                KnowledgeField.SHIELD_FREQUENCY_EXACT,
                DisclosurePrecision.EXACT,
                new DisclosedValue.Exact(937L));
    }

    @Test
    @DisplayName("a basic contact carries only detection-grade fields")
    void basicIsDetectionOnly() {
        Set<KnowledgeField> basic = DisclosureMatrix.INSTANCE.disclosedAt(ScanTier.BASIC, SCIENCE);
        assertEquals(EnumSet.of(
                KnowledgeField.PRESENCE,
                KnowledgeField.BEARING,
                KnowledgeField.RANGE_BAND,
                KnowledgeField.SIZE_BAND,
                KnowledgeField.MOTION_STATE), basic);
    }

    @Test
    @DisplayName("Issue #312: whether a contact is in the fight is one coarse bit, from a classification scan up")
    void combatStatusIsOneBitFromBetterUp() {
        FieldDisclosure row = DisclosureMatrix.INSTANCE.row(KnowledgeField.COMBAT_STATUS);
        assertEquals(DisclosurePrecision.ABSENT, row.precisionAt(ScanTier.BASIC),
                "a bare detection is not told whether a contact is out");
        assertEquals(DisclosurePrecision.COARSE, row.precisionAt(ScanTier.BETTER));
        assertEquals(DisclosurePrecision.COARSE, row.precisionAt(ScanTier.DEEP),
                "a deep scan is told no more of it: never which state, never why");
        assertEquals(2, row.coarseScale(), "two buckets: in the fight, or out of it");
        assertEquals(1, row.maximumEntries());
        assertTrue(DisclosureMatrix.INSTANCE.disclosedAt(ScanTier.BETTER, NO_GRANTS)
                .contains(KnowledgeField.COMBAT_STATUS), "no role gate: any crew that classified it may know");
        assertFalse(DisclosureMatrix.INSTANCE.disclosedAt(ScanTier.BASIC, SCIENCE)
                .contains(KnowledgeField.COMBAT_STATUS));
        assertThrows(IllegalArgumentException.class, () -> DisclosureMatrix.requireCompatible(
                        KnowledgeField.COMBAT_STATUS, DisclosurePrecision.COARSE, new DisclosedValue.Bucket(2, 3)),
                "a finer value than the bit is refused at the boundary");
        DisclosureMatrix.requireCompatible(KnowledgeField.COMBAT_STATUS, DisclosurePrecision.COARSE,
                new DisclosedValue.Bucket(1, 2));
    }

    /**
     * ADR-0186: a warp field is read by a warp scanner, by its class, on its own channel; no scan tier earns it. Its
     * row is a gate one entry wide at DEEP that no truth contributor fills, so a contact never carries it.
     */
    @Test
    void warpFieldIsAScannerGateNeverAContactTier() {
        FieldDisclosure row = DisclosureMatrix.INSTANCE.row(KnowledgeField.WARP_FIELD);
        assertEquals(DisclosurePrecision.ABSENT, row.precisionAt(ScanTier.BASIC));
        assertEquals(DisclosurePrecision.ABSENT, row.precisionAt(ScanTier.BETTER));
        assertEquals(DisclosurePrecision.EXISTENCE, row.precisionAt(ScanTier.DEEP));
        assertEquals(1, row.maximumEntries());
        assertEquals(KnowledgeField.values().length - 1, KnowledgeField.WARP_FIELD.ordinal(),
                "appended last, so every ordinal a contact payload already carries keeps its meaning");
    }
}
