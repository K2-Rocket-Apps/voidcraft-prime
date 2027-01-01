package dev.voidcraft.replication.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.sensor.ContactPayloadCodec;
import dev.voidcraft.contract.sensor.KnowledgeProjection;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.domain.sensor.ShipTruth;
import dev.voidcraft.domain.sensor.TruthReduction;
import dev.voidcraft.domain.sensor.Observation;
import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.DecayPolicy;
import dev.voidcraft.model.sensor.DisclosureMatrix;
import dev.voidcraft.model.sensor.KnowledgeBudget;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Binds {@link KnowledgeBudget}'s declared per-contact costs to what the wire format actually
 * produces for a maximally populated contact.
 *
 * <p>Without this, the budget is a number somebody typed. With it, widening a disclosure row's
 * entry cap or adding a field to {@code KnowledgeField} fails here until the budget is revisited —
 * which is the only way "5% of the per-observer share" survives contact with a growing matrix.
 */
class KnowledgeBudgetCostTest {

    private static final DecayPolicy POLICY = DecayPolicy.DEFAULT;
    private final ContactPayloadCodec codec = new ContactPayloadCodec();
    private final ContactProjector projector = new ContactProjector(POLICY);

    /** A hull that carries every field the matrix allows, to its declared entry cap. */
    private static ShipTruth saturatedTruth(ShipKey ship) {
        ShipTruth.Builder builder = ShipTruth.of(ship, new WorldPoint(-987_654.25, 512.0, 31_415.5),
                new WorldVector(-88.75, 12.25, 44.5), 480.0);
        for (KnowledgeField field : KnowledgeField.values()) {
            int entries = DisclosureMatrix.INSTANCE.row(field).maximumEntries();
            for (int index = 0; index < entries; index++) {
                switch (field) {
                    case PRESENCE, BEARING, RANGE_BAND, SIZE_BAND, MOTION_STATE,
                            ESTIMATED_POSITION, ESTIMATED_VELOCITY -> {
                        // Derived from geometry and the hull transform, not from a declared value.
                    }
                    case PERSONNEL_TRACKS -> {
                        // Never a contact field: tracks travel only in the transporter console's own view
                        // (ADR-0155 D2). Only a role holding TRANSPORTER, such as the Conn measured below, would
                        // reach it here.
                    }
                    case SUBSYSTEM_CELLS, WEAPON_MOUNT_CELLS, STRUCTURAL_WEAKNESS,
                            INTERNAL_LAYOUT ->
                            builder.vector(field, Long.MIN_VALUE + index, Long.MAX_VALUE - index,
                                    -index);
                    default -> builder.scalar(field, Long.MAX_VALUE - index, Long.MAX_VALUE);
                }
            }
        }
        return builder.build();
    }

    private int contactBytes(ObserverContext observer, ScanTier tier) {
        KnowledgeLedger ledger = new KnowledgeLedger(KnowledgeBudget.FLEET, POLICY);
        ObserverKnowledge knowledge = ledger.register(observer);
        ShipKey target = new ShipKey(987L);
        ledger.observe(observer.id(), Observation.genuine(
                target,
                tier,
                Confidence.FULL,
                KnowledgeFixtures.estimate(),
                Provenance.OWN_SENSORS,
                TruthReduction.reduce(saturatedTruth(target), KnowledgeFixtures.estimate(),
                        KnowledgeFixtures.geometry(), tier, observer.grants()),
                new TickStamp(1)));
        KnowledgeProjection projection = projector.project(knowledge, new TickStamp(1));
        assertEquals(1, projection.contacts().size());
        return codec.encode(projection).length;
    }

    @Test
    @DisplayName("a saturated deep contact fits the declared deep per-contact cost")
    void deepContactCost() {
        for (ObserverContext observer : new ObserverContext[] {
                KnowledgeFixtures.observer(1L, StationRoles.SCIENCE),
                KnowledgeFixtures.observer(2L, StationRoles.TACTICAL),
                KnowledgeFixtures.observer(3L, StationRoles.CONN)}) {
            int bytes = contactBytes(observer, ScanTier.DEEP);
            assertTrue(bytes <= KnowledgeBudget.DEEP_CONTACT_BYTES,
                    observer.role().id() + "'s saturated deep contact is " + bytes
                            + " B against a declared " + KnowledgeBudget.DEEP_CONTACT_BYTES + " B");
        }
    }

    @Test
    @DisplayName("a saturated shallow contact fits the declared per-contact cost")
    void shallowContactCost() {
        for (ScanTier tier : new ScanTier[] {ScanTier.BASIC, ScanTier.BETTER}) {
            for (ObserverContext observer : new ObserverContext[] {
                    KnowledgeFixtures.observer(1L, StationRoles.SCIENCE),
                    KnowledgeFixtures.observer(2L, StationRoles.TACTICAL),
                    KnowledgeFixtures.observer(3L, StationRoles.HELM)}) {
                int bytes = contactBytes(observer, tier);
                assertTrue(bytes <= KnowledgeBudget.CONTACT_BYTES,
                        observer.role().id() + " at " + tier + " is " + bytes
                                + " B against a declared " + KnowledgeBudget.CONTACT_BYTES + " B");
            }
        }
    }

    @Test
    @DisplayName("the matrix can never produce more field entries than the payload format allows")
    void fieldEntryCapCoversTheMatrix() {
        int total = 0;
        for (KnowledgeField field : KnowledgeField.values()) {
            total += DisclosureMatrix.INSTANCE.row(field).maximumEntries();
        }
        assertTrue(total <= ContactPayloadCodec.MAXIMUM_FIELD_ENTRIES,
                "the matrix can produce " + total + " entries against a payload cap of "
                        + ContactPayloadCodec.MAXIMUM_FIELD_ENTRIES);
    }

    @Test
    @DisplayName("every tier's contact cap fits the payload format's own contact cap")
    void contactCapCoversEveryTier() {
        for (KnowledgeBudget budget : KnowledgeBudget.approved()) {
            assertTrue(budget.maximumContacts() <= ContactPayloadCodec.MAXIMUM_CONTACTS,
                    budget.tierId() + " allows more contacts than one payload may carry");
        }
    }
}
