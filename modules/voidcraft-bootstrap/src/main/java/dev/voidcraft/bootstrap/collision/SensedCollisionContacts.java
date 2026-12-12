package dev.voidcraft.bootstrap.collision;

import dev.voidcraft.domain.collision.CollisionWarning;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.model.sensor.DisclosureMatrix;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/**
 * Issue #685 (E3): the contacts a ship's Helm may be warned of, from the same sensor ledger Tactical's picture is
 * projected from (the transporter's {@code CrewSensorPicture} is the precedent): a plotted contact of a seat aboard
 * her, at its estimated position where that is disclosed at its tier, moving at its estimated velocity where that is
 * disclosed too (else treated as still). A cloaked ship is never in the ledger, so it never warns. Each target is
 * taken once. Game thread only.
 */
public final class SensedCollisionContacts implements Function<ShipKey, List<CollisionWarning.Contact>> {

    private final KnowledgeLedger knowledge;

    /** @param knowledge the sensor ledger */
    public SensedCollisionContacts(KnowledgeLedger knowledge) {
        this.knowledge = Objects.requireNonNull(knowledge, "knowledge");
    }

    @Override
    public List<CollisionWarning.Contact> apply(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        List<CollisionWarning.Contact> held = new ArrayList<>();
        Set<ShipKey> seen = new HashSet<>();
        for (ObserverKnowledge seat : knowledge.all()) {
            if (!seat.context().ship().equals(ship)) {
                continue;
            }
            for (ContactRecord record : seat.contacts()) {
                if (!record.state().plotted() || record.target().equals(ship) || !seen.add(record.target())
                        || !DisclosureMatrix.INSTANCE.row(KnowledgeField.ESTIMATED_POSITION)
                                .disclosedTo(record.tier(), seat.context().grants())) {
                    continue;
                }
                WorldVector velocity = DisclosureMatrix.INSTANCE.row(KnowledgeField.ESTIMATED_VELOCITY)
                        .disclosedTo(record.tier(), seat.context().grants())
                        ? record.estimate().velocity() : WorldVector.ZERO;
                held.add(new CollisionWarning.Contact(record.token().value(), record.estimate().position(), velocity,
                        record.estimate().sizeMetres() / 2));
            }
        }
        return held;
    }
}
