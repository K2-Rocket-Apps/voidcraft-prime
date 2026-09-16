package dev.voidcraft.domain.station;

import dev.voidcraft.model.damage.DamageProvenance;
import java.util.Objects;

/** Principal minted only inside the validated station command handler package. */
public final class StationAttackPrincipal {

    private final DamageProvenance provenance;

    private StationAttackPrincipal(DamageProvenance provenance) {
        this.provenance = provenance;
    }

    static StationAttackPrincipal from(AdmittedCommand command) {
        Objects.requireNonNull(command, "command");
        var session = command.session();
        var lease = command.lease();
        var envelope = command.envelope();
        if (!envelope.session().equals(session.key())
                || !envelope.ship().ship().equals(session.ship())
                || !lease.ship().equals(session.ship())
                || !lease.holder().equals(session.key())
                || !lease.actor().equals(session.actor())) {
            throw new IllegalArgumentException("station attacker differs from admitted lease");
        }
        return new StationAttackPrincipal(DamageProvenance.station(
                session.actor(), session.ship(), session.key()));
    }

    public DamageProvenance provenance() {
        return provenance;
    }
}
