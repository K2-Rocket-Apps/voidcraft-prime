package dev.voidcraft.model.damage;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.SessionKey;
import java.util.Objects;
import java.util.Optional;

/** Immutable server-resolved origin identity captured when damage is admitted. */
public record DamageProvenance(
        ActorKey actor, Optional<ShipKey> sourceShip, Optional<SessionKey> stationSession,
        Optional<ContactSource> contact) {

    /**
     * The one stable server-world actor used for environmental damage, such as a vanilla TNT
     * explosion. Operators can grant this actor through the ordinary claim policy without
     * attributing environmental damage to a player or a ship.
     */
    public static final ActorKey ENVIRONMENT_ACTOR = new ActorKey(Long.MAX_VALUE);

    public DamageProvenance {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(sourceShip, "sourceShip");
        Objects.requireNonNull(stationSession, "stationSession");
        Objects.requireNonNull(contact, "contact");
        if (contact.isPresent() && (!actor.equals(ENVIRONMENT_ACTOR) || stationSession.isPresent()
                || !sourceShip.equals(contact.orElseThrow().otherShip().map(ShipHandle::ship)))) {
            throw new IllegalArgumentException("collision provenance must name its witnessed body");
        }
        if (sourceShip.isEmpty() && stationSession.isPresent()) {
            throw new IllegalArgumentException("a station session requires a source ship");
        }
    }

    public DamageProvenance(ActorKey actor, Optional<ShipKey> sourceShip, Optional<SessionKey> stationSession) {
        this(actor, sourceShip, stationSession, Optional.empty());
    }

    public static DamageProvenance collision(ContactSource source) {
        return new DamageProvenance(ENVIRONMENT_ACTOR, source.otherShip().map(ShipHandle::ship),
                Optional.empty(), Optional.of(source));
    }

    public static DamageProvenance station(ActorKey actor, ShipKey sourceShip, SessionKey session) {
        return new DamageProvenance(actor, Optional.of(sourceShip), Optional.of(session));
    }

    public static DamageProvenance automation(ActorKey actor, ShipKey sourceShip) {
        return new DamageProvenance(actor, Optional.of(sourceShip), Optional.empty());
    }

    /** Server-world origin with no fabricated ship or player identity. */
    public static DamageProvenance environment() {
        return new DamageProvenance(ENVIRONMENT_ACTOR, Optional.empty(), Optional.empty());
    }
}
