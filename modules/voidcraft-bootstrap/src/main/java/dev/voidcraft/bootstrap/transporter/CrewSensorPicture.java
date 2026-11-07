package dev.voidcraft.bootstrap.transporter;

import dev.voidcraft.domain.sensor.BelievedField;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.domain.transporter.TransportDestinationShips;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.DisclosureMatrix;
import dev.voidcraft.model.sensor.FieldDisclosure;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * What a ship's crew's sensors hold, for the transporter console's SHIPS tab (ADR-0152 Amendment 24): every contact of
 * every seat aboard her, read from the sensor ledger (crew knowledge is shared, ADR-0031, so a contact one seat holds
 * the rest hold too). Each contact carries what {@code ContactProjector} would tell that seat and no more: its {@link
 * KnowledgeField#ESTIMATED_POSITION} where that is disclosed at its tier, and otherwise its bearing sector and range
 * band. It is the same ledger Tactical's picture is projected from, so the transporter never offers a ship Tactical
 * cannot see. Reads only; bounded by the ledger's per-observer budget. Game thread only.
 */
public final class CrewSensorPicture implements Function<ShipKey, List<TransportDestinationShips.Sensed>> {

    private final KnowledgeLedger knowledge;

    /** @param knowledge the sensor ledger */
    public CrewSensorPicture(KnowledgeLedger knowledge) {
        this.knowledge = Objects.requireNonNull(knowledge, "knowledge");
    }

    @Override
    public List<TransportDestinationShips.Sensed> apply(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        List<TransportDestinationShips.Sensed> held = new ArrayList<>();
        for (ObserverKnowledge seat : knowledge.all()) {
            if (!seat.context().ship().equals(ship)) {
                continue;
            }
            for (ContactRecord record : seat.contacts()) {
                Optional<WorldPoint> estimate = record.state().plotted()
                        && DisclosureMatrix.INSTANCE.row(KnowledgeField.ESTIMATED_POSITION)
                                .disclosedTo(record.tier(), seat.context().grants())
                        ? Optional.of(record.estimate().position()) : Optional.empty();
                held.add(new TransportDestinationShips.Sensed(record.target(), record.state(), estimate,
                        bucket(record, KnowledgeField.BEARING, seat),
                        bucket(record, KnowledgeField.RANGE_BAND, seat)));
            }
        }
        return held;
    }

    /** A disclosed bucket of one field, as {@code ContactProjector} decides it: the row allows it at this precision. */
    private static Optional<DisclosedValue.Bucket> bucket(ContactRecord record, KnowledgeField field,
            ObserverKnowledge seat) {
        FieldDisclosure row = DisclosureMatrix.INSTANCE.row(field);
        if (!record.state().plotted() || !row.disclosedTo(record.tier(), seat.context().grants())) {
            return Optional.empty();
        }
        for (BelievedField believed : record.believed()) {
            if (believed.field() == field && believed.precision() == row.precisionAt(record.tier())
                    && believed.value() instanceof DisclosedValue.Bucket bucket) {
                return Optional.of(bucket);
            }
        }
        return Optional.empty();
    }
}
