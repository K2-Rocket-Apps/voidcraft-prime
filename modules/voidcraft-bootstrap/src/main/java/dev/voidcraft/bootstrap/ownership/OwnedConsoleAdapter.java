package dev.voidcraft.bootstrap.ownership;

import dev.voidcraft.domain.station.StationProtocol;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.StationRole;
import java.util.Objects;

/**
 * Ownership's answers to the station protocol: opening a console, and each command that console can send.
 */
public final class OwnedConsoleAdapter implements StationProtocol.OwnedConsoles {

    private final SurvivalOwnershipHost host;

    public OwnedConsoleAdapter(SurvivalOwnershipHost host) {
        this.host = Objects.requireNonNull(host, "host");
    }

    @Override
    public boolean allows(ShipKey ship, ActorKey actor, StationRole role) {
        return host.allowsStation(ship, actor, role);
    }

    @Override
    public boolean allows(ShipKey ship, ActorKey actor, StationRole role, CommandDomain domain) {
        return host.allowsCommand(ship, actor, role, domain);
    }
}
