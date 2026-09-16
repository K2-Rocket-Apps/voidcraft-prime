package dev.voidcraft.model.damage;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.SessionKey;
import java.util.Objects;
import java.util.Optional;

/** Immutable server-resolved attacker identity captured when a shot is authorized. */
public record DamageProvenance(
        ActorKey actor, ShipKey sourceShip, Optional<SessionKey> stationSession) {

    public DamageProvenance {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(sourceShip, "sourceShip");
        Objects.requireNonNull(stationSession, "stationSession");
    }

    public static DamageProvenance station(ActorKey actor, ShipKey sourceShip, SessionKey session) {
        return new DamageProvenance(actor, sourceShip, Optional.of(session));
    }

    public static DamageProvenance automation(ActorKey actor, ShipKey sourceShip) {
        return new DamageProvenance(actor, sourceShip, Optional.empty());
    }
}
