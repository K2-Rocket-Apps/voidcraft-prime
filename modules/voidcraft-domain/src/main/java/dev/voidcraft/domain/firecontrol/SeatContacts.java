package dev.voidcraft.domain.firecontrol;

import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.domain.targeting.TargetDesignation;
import dev.voidcraft.domain.targeting.TargetDesignationRegistry;
import dev.voidcraft.model.firecontrol.FireTargetRelation;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.station.SessionKey;
import java.util.Objects;
import java.util.Optional;

/**
 * What a firing seat itself knows about the ships its shots meet: its own contact identity for a
 * struck ship, and where it believes its designated contact lies.
 *
 * <p>Everything here is read from the seat's own knowledge ledger and designation, keyed by its
 * session exactly as {@code ObserverDirectory.ofLedger} keys an observer, so a fire result can name
 * the struck ship by the same {@link ContactToken} the seat's console, lock indicator and viewscreen
 * marker use — and by nothing else. A ship the seat holds no contact on is named by no token at all.
 * A bearing is measured to the seat's <em>believed</em> position of its contact, never to the ship's
 * true position, so a miss explains itself in terms the seat already has.
 */
public interface SeatContacts {

    /** Knows nothing: every struck ship is unidentified and no designation has a bearing. */
    SeatContacts NONE = new SeatContacts() {
        @Override
        public Sighting identify(SessionKey seat, ShipKey seatShip, ShipKey struck) {
            return Sighting.UNIDENTIFIED;
        }

        @Override
        public Optional<Bearing> designatedBearing(
                SessionKey seat, ShipKey seatShip, WorldPoint muzzle, WorldVector axis) {
            return Optional.empty();
        }
    };

    /**
     * How the seat knows one struck ship.
     *
     * @param seat the firing seat
     * @param seatShip the ship the seat is on
     * @param struck the ship the shot met
     * @return the seat's relation to it, and its own contact token when it holds one
     */
    Sighting identify(SessionKey seat, ShipKey seatShip, ShipKey struck);

    /**
     * Where the seat believes its designated contact lies, relative to a mount's line.
     *
     * @param seat the firing seat
     * @param seatShip the ship the seat is on
     * @param muzzle the mount's world position
     * @param axis the mount's world axis
     * @return the bearing, empty when the seat has designated nothing it still holds
     */
    Optional<Bearing> designatedBearing(SessionKey seat, ShipKey seatShip, WorldPoint muzzle, WorldVector axis);

    /**
     * A seat's relation to one ship.
     *
     * @param relation designated, another contact, or unknown to the seat
     * @param contact the seat's token for it, exactly when the relation names one
     */
    record Sighting(FireTargetRelation relation, Optional<ContactToken> contact) {

        /** A ship the seat holds no contact on. */
        public static final Sighting UNIDENTIFIED = new Sighting(FireTargetRelation.UNIDENTIFIED, Optional.empty());

        public Sighting {
            Objects.requireNonNull(relation, "relation");
            Objects.requireNonNull(contact, "contact");
        }
    }

    /**
     * How far a believed contact lies off a mount's line, and how far away.
     *
     * @param offAxisDegrees whole degrees between the mount's axis and the line to the contact
     * @param rangeMetres whole metres to the contact
     */
    record Bearing(int offAxisDegrees, int rangeMetres) {
    }

    /**
     * The production resolver: the seat's own ledger and designation.
     *
     * @param knowledge every seat's knowledge
     * @param designations every seat's designation
     * @return the resolver
     */
    static SeatContacts of(KnowledgeLedger knowledge, TargetDesignationRegistry designations) {
        Objects.requireNonNull(knowledge, "knowledge");
        Objects.requireNonNull(designations, "designations");
        return new SeatContacts() {
            @Override
            public Sighting identify(SessionKey seat, ShipKey seatShip, ShipKey struck) {
                ObserverId observer = new ObserverId(seat.session());
                Optional<ContactRecord> contact = held(knowledge, observer, seatShip)
                        .flatMap(known -> known.of(struck))
                        .filter(record -> record.tier() != ScanTier.NONE);
                if (contact.isEmpty()) {
                    return Sighting.UNIDENTIFIED;
                }
                ContactToken token = contact.orElseThrow().token();
                boolean designated = designations.of(observer)
                        .map(TargetDesignation::contact)
                        .filter(token::equals)
                        .isPresent();
                return new Sighting(
                        designated ? FireTargetRelation.DESIGNATED : FireTargetRelation.OTHER_CONTACT,
                        Optional.of(token));
            }

            @Override
            public Optional<Bearing> designatedBearing(
                    SessionKey seat, ShipKey seatShip, WorldPoint muzzle, WorldVector axis) {
                ObserverId observer = new ObserverId(seat.session());
                Optional<ContactRecord> contact = held(knowledge, observer, seatShip)
                        .flatMap(known -> designations.of(observer).flatMap(held -> known.byToken(held.contact())))
                        .filter(record -> record.tier() != ScanTier.NONE && record.state().plotted());
                if (contact.isEmpty()) {
                    return Optional.empty();
                }
                WorldPoint believed = contact.orElseThrow().estimate().position();
                WorldVector line = new WorldVector(
                        believed.x() - muzzle.x(), believed.y() - muzzle.y(), believed.z() - muzzle.z());
                double range = line.length();
                double axisLength = axis.length();
                if (range <= 0.0 || axisLength <= 0.0 || !Double.isFinite(range)) {
                    return Optional.empty();
                }
                double cos = (line.x() * axis.x() + line.y() * axis.y() + line.z() * axis.z()) / (range * axisLength);
                int degrees = (int) Math.round(Math.toDegrees(Math.acos(Math.max(-1.0, Math.min(1.0, cos)))));
                return Optional.of(new Bearing(degrees, (int) Math.min(65_535L, Math.round(range))));
            }
        };
    }

    private static Optional<ObserverKnowledge> held(KnowledgeLedger knowledge, ObserverId observer, ShipKey ship) {
        return knowledge.knowledgeOf(observer).filter(seat -> seat.context().ship().equals(ship));
    }
}
