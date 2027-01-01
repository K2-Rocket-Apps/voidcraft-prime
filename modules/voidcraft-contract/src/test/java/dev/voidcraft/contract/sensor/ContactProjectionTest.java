package dev.voidcraft.contract.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.DisclosedField;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.station.CommandDomain;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ContactProjectionTest {

    private static final ContactToken TOKEN = new ContactToken(7L);
    private static final Set<CommandDomain> SCIENCE = Set.of(CommandDomain.SENSORS);
    private static final Set<CommandDomain> NONE = Set.of();

    private static ContactProjection projection(
            ScanTier tier, Set<CommandDomain> grants, List<DisclosedField> fields) {
        return new ContactProjection(TOKEN, ContactState.TRACKED, tier, Confidence.FULL, 0,
                Provenance.OWN_SENSORS, grants, fields);
    }

    @Test
    @DisplayName("a field the tier does not disclose cannot be put in a projection at all")
    void tierIsEnforced() {
        List<DisclosedField> deepOnly = List.of(new DisclosedField(
                KnowledgeField.SHIELD_FREQUENCY_EXACT, new DisclosedValue.Exact(937L)));
        assertThrows(IllegalArgumentException.class,
                () -> projection(ScanTier.BASIC, SCIENCE, deepOnly));
        assertThrows(IllegalArgumentException.class,
                () -> projection(ScanTier.BETTER, SCIENCE, deepOnly));
        assertTrue(projection(ScanTier.DEEP, SCIENCE, deepOnly)
                .carries(KnowledgeField.SHIELD_FREQUENCY_EXACT));
    }

    @Test
    @DisplayName("a deep scan read by a role without the domain still carries nothing gated")
    void roleIsEnforced() {
        List<DisclosedField> gated = List.of(new DisclosedField(
                KnowledgeField.CARGO_MANIFEST, new DisclosedValue.Exact(4L)));
        assertThrows(IllegalArgumentException.class,
                () -> projection(ScanTier.DEEP, NONE, gated));
        assertThrows(IllegalArgumentException.class,
                () -> projection(ScanTier.DEEP, Set.of(CommandDomain.FLIGHT), gated));
        assertTrue(projection(ScanTier.DEEP, SCIENCE, gated).carries(KnowledgeField.CARGO_MANIFEST));
        // ADR-0191 (plan 3.9, R1): a WEAPONS role is admitted wherever SENSORS is.
        assertTrue(projection(ScanTier.DEEP, Set.of(CommandDomain.WEAPONS), gated)
                .carries(KnowledgeField.CARGO_MANIFEST));
    }

    @Test
    @DisplayName("an exact value cannot travel under a banded field")
    void precisionIsEnforced() {
        assertThrows(IllegalArgumentException.class, () -> projection(ScanTier.BETTER, SCIENCE,
                List.of(new DisclosedField(KnowledgeField.SHIELD_STRENGTH_BAND,
                        new DisclosedValue.Exact(842L)))));
        assertThrows(IllegalArgumentException.class, () -> projection(ScanTier.BETTER, SCIENCE,
                List.of(new DisclosedField(KnowledgeField.ESTIMATED_POSITION,
                        new DisclosedValue.Vector(101L, 202L, 303L, 1)))));
        assertTrue(projection(ScanTier.BETTER, SCIENCE,
                List.of(new DisclosedField(KnowledgeField.ESTIMATED_POSITION,
                        new DisclosedValue.Vector(1600L, 0L, -3200L, 1600))))
                .carries(KnowledgeField.ESTIMATED_POSITION));
    }

    @Test
    @DisplayName("a list field is capped, and a single-valued field cannot repeat")
    void entryCapsAreEnforced() {
        List<DisclosedField> twoBearings = List.of(
                new DisclosedField(KnowledgeField.BEARING, new DisclosedValue.Bucket(0, 16)),
                new DisclosedField(KnowledgeField.BEARING, new DisclosedValue.Bucket(1, 16)));
        assertThrows(IllegalArgumentException.class,
                () -> projection(ScanTier.BETTER, SCIENCE, twoBearings));

        List<DisclosedField> manyCells = new ArrayList<>();
        for (int index = 0; index < 17; index++) {
            manyCells.add(new DisclosedField(KnowledgeField.SUBSYSTEM_CELLS,
                    new DisclosedValue.Vector(index, 0L, 0L, 1)));
        }
        assertThrows(IllegalArgumentException.class,
                () -> projection(ScanTier.DEEP, SCIENCE, manyCells));
        assertEquals(16, projection(ScanTier.DEEP, SCIENCE, manyCells.subList(0, 16))
                .entriesOf(KnowledgeField.SUBSYSTEM_CELLS).size());
    }

    @Test
    @DisplayName("a state no observer is told about cannot be projected")
    void unprojectableStatesRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> new ContactProjection(TOKEN, ContactState.UNDETECTED, ScanTier.BASIC,
                        Confidence.FULL, 0, Provenance.OWN_SENSORS, NONE, List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> new ContactProjection(TOKEN, ContactState.DROPPED, ScanTier.BASIC,
                        Confidence.FULL, 0, Provenance.OWN_SENSORS, NONE, List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> new ContactProjection(TOKEN, ContactState.TRACKED, ScanTier.BASIC,
                        Confidence.FULL, -1, Provenance.OWN_SENSORS, NONE, List.of()));
    }

    @Test
    @DisplayName("an unscanned contact carries no field, whatever a caller passes")
    void unscannedCarriesNothing() {
        assertTrue(projection(ScanTier.NONE, SCIENCE, List.of()).fields().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> projection(ScanTier.NONE, SCIENCE,
                List.of(new DisclosedField(KnowledgeField.PRESENCE,
                        DisclosedValue.Existence.PRESENT))));
        assertFalse(projection(ScanTier.NONE, SCIENCE, List.of())
                .carries(KnowledgeField.PRESENCE));
    }

    @Test
    @DisplayName("the projection is defensively copied, so a caller cannot mutate it afterwards")
    void immutability() {
        List<DisclosedField> fields = new ArrayList<>();
        fields.add(new DisclosedField(KnowledgeField.PRESENCE, DisclosedValue.Existence.PRESENT));
        ContactProjection projection = projection(ScanTier.BASIC, SCIENCE, fields);
        fields.add(new DisclosedField(KnowledgeField.BEARING, new DisclosedValue.Bucket(1, 4)));
        assertEquals(1, projection.fields().size());
        assertThrows(UnsupportedOperationException.class, () -> projection.fields().clear());
    }
}
