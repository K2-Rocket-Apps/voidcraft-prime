package dev.voidcraft.bootstrap.navigation;

import dev.voidcraft.contract.navigation.NavMapView;
import dev.voidcraft.domain.sensor.BelievedField;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.DisclosureMatrix;
import dev.voidcraft.model.sensor.IffRelation;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.replication.navigation.NavMapProjector;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * The ships a ship's crew's sensors hold, for the star map (Issue #43, the owner's star map extra): every contact of
 * every seat aboard her, read from the sensor ledger as {@code CrewSensorPicture} reads it for the transporter. A
 * contact is drawn only where its {@link KnowledgeField#ESTIMATED_POSITION} is disclosed at its tier, and its IFF only
 * where {@link KnowledgeField#IFF_RELATION} is; one entry a target ship, whichever seat holds it best. Reads only;
 * bounded by the ledger's per-observer budget. Game thread only.
 */
public final class NavigationContacts implements Function<ShipKey, List<NavMapProjector.Sensed>> {

    private final KnowledgeLedger knowledge;

    /** @param knowledge the sensor ledger */
    public NavigationContacts(KnowledgeLedger knowledge) {
        this.knowledge = Objects.requireNonNull(knowledge, "knowledge");
    }

    @Override
    public List<NavMapProjector.Sensed> apply(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Map<ShipKey, NavMapProjector.Sensed> held = new LinkedHashMap<>();
        for (ObserverKnowledge seat : knowledge.all()) {
            if (!seat.context().ship().equals(ship)) {
                continue;
            }
            for (ContactRecord record : seat.contacts()) {
                if (!record.state().plotted() || !DisclosureMatrix.INSTANCE.row(KnowledgeField.ESTIMATED_POSITION)
                        .disclosedTo(record.tier(), seat.context().grants())) {
                    continue;
                }
                NavMapView.ContactRelation relation = relation(record, seat);
                NavMapProjector.Sensed sensed = new NavMapProjector.Sensed(record.estimate().position(), relation);
                held.merge(record.target(), sensed, (kept, offered) -> kept.relation()
                        == NavMapView.ContactRelation.UNKNOWN ? offered : kept);
            }
        }
        return new ArrayList<>(held.values());
    }

    private static NavMapView.ContactRelation relation(ContactRecord record, ObserverKnowledge seat) {
        if (!DisclosureMatrix.INSTANCE.row(KnowledgeField.IFF_RELATION).disclosedTo(record.tier(),
                seat.context().grants())) {
            return NavMapView.ContactRelation.UNKNOWN;
        }
        for (BelievedField field : record.believed()) {
            if (field.field() == KnowledgeField.IFF_RELATION && field.value() instanceof DisclosedValue.Bucket bucket) {
                return IffRelation.of(bucket).map(NavigationContacts::relation)
                        .orElse(NavMapView.ContactRelation.UNKNOWN);
            }
        }
        return NavMapView.ContactRelation.UNKNOWN;
    }

    static NavMapView.ContactRelation relation(IffRelation iff) {
        return switch (iff) {
            case HOSTILE, SUSPECT -> NavMapView.ContactRelation.HOSTILE;
            case NEUTRAL -> NavMapView.ContactRelation.NEUTRAL;
            case FRIENDLY -> NavMapView.ContactRelation.FRIENDLY;
        };
    }
}
