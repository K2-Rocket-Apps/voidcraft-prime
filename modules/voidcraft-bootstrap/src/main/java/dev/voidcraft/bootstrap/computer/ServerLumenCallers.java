package dev.voidcraft.bootstrap.computer;

import dev.voidcraft.adapter.vs.VsShipAdapter;
import dev.voidcraft.application.computer.ComputerLinks;
import dev.voidcraft.application.computer.LumenCaller;
import dev.voidcraft.application.computer.LumenCallers;
import dev.voidcraft.application.station.PhysicalStationHost;
import dev.voidcraft.application.station.StationGateway;
import dev.voidcraft.domain.computer.ShipComputers;
import dev.voidcraft.domain.match.MatchSideRegistry;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationPermissions;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Resolves who is asking the ship computer, from server state alone (ADR-0136 D4).
 *
 * <p>The seat is the player's one physical session ({@link PhysicalStationHost#sessionKeyOf}), its station and role
 * from the station protocol, and its domains from the server's role table plus the Captain's claims (ADR-0132). The
 * ship is the seat's ship, or else the one Valkyrien Skies says carries the player — never distance from a block.
 * A player who holds no physical seat but a shipboard link (ADR-0137 D5) is seated at the link's Computer Station,
 * while Valkyrien Skies says the link's ship carries them. A ship a match owns has a computer only for her own crew
 * (ADR-0123). Nothing here reads a packet.
 */
public final class ServerLumenCallers implements LumenCallers {

    private final MinecraftServer server;
    private final VsShipAdapter ships;
    private final StationGateway gateway;
    private final StationPermissions permissions;
    private final MatchSideRegistry matchSides;
    private final ShipComputers computers;
    private ComputerLinks links;

    /**
     * @param server the live server, to find an online player
     * @param ships the Valkyrien Skies adapter, for the ship carrying a player
     * @param gateway the station protocol's application face
     * @param permissions the server's role table
     * @param matchSides which ships a match owns and who crews them
     * @param computers each ship's computer availability
     */
    public ServerLumenCallers(MinecraftServer server, VsShipAdapter ships, StationGateway gateway,
            StationPermissions permissions, MatchSideRegistry matchSides, ShipComputers computers) {
        this.server = Objects.requireNonNull(server, "server");
        this.ships = Objects.requireNonNull(ships, "ships");
        this.gateway = Objects.requireNonNull(gateway, "gateway");
        this.permissions = Objects.requireNonNull(permissions, "permissions");
        this.matchSides = Objects.requireNonNull(matchSides, "matchSides");
        this.computers = Objects.requireNonNull(computers, "computers");
    }

    /**
     * Seats a player holding a shipboard link at its Computer Station, once, at composition.
     *
     * @param composed the links
     */
    public void useLinks(ComputerLinks composed) {
        this.links = Objects.requireNonNull(composed, "composed");
    }

    @Override
    public LumenCaller resolve(ActorKey actor) {
        Optional<ServerPlayer> player = player(actor);
        if (player.isEmpty()) {
            return LumenCaller.notAboard(actor, "");
        }
        String name = player.get().getGameProfile().getName();
        SessionKey physical = PhysicalStationHost.sessionKeyOf(actor);
        Optional<StationDescriptor> station = gateway.stationOfSession(physical).flatMap(gateway::descriptor);
        Optional<ShipKey> carrying = ships.shipCarrying(player.get());
        SessionKey session = physical;
        if (station.isEmpty() && links != null) {
            Optional<ComputerLinks.Link> link = links.linkOf(actor)
                    .filter(held -> carrying.filter(held.ship().ship()::equals).isPresent());
            if (link.isPresent()) {
                session = link.get().session();
                station = gateway.descriptor(link.get().station());
            }
        }
        Optional<ShipKey> ship = station.map(StationDescriptor::ship).or(() -> carrying);
        if (ship.isEmpty() || !crewOf(actor, ship.get())) {
            return LumenCaller.notAboard(actor, name);
        }
        SessionKey seated = session;
        Optional<LumenCaller.Seat> seat = station.map(descriptor -> {
            Set<CommandDomain> domains = EnumSet.noneOf(CommandDomain.class);
            domains.addAll(permissions.commandRoles().getOrDefault(descriptor.role(), Set.of()));
            domains.addAll(gateway.claimsOf(seated, descriptor.ship()));
            return new LumenCaller.Seat(seated, descriptor.id(), descriptor.role(), domains);
        });
        return new LumenCaller(actor, name, ship, computers.statusOf(ship.get()), seat);
    }

    @Override
    public List<ActorKey> aboard(ShipKey ship) {
        List<ActorKey> crew = new ArrayList<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            ActorKey actor = ActorKeys.fromUuid(player.getUUID());
            Optional<ShipKey> on = gateway.stationOfSession(PhysicalStationHost.sessionKeyOf(actor))
                    .flatMap(gateway::descriptor).map(StationDescriptor::ship)
                    .or(() -> ships.shipCarrying(player));
            if (on.filter(ship::equals).isPresent() && crewOf(actor, ship)) {
                crew.add(actor);
            }
        }
        return crew;
    }

    private boolean crewOf(ActorKey actor, ShipKey ship) {
        return matchSides.sideOf(ship).isEmpty() || matchSides.crewShipOf(actor).filter(ship::equals).isPresent();
    }

    private Optional<ServerPlayer> player(ActorKey actor) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (ActorKeys.fromUuid(player.getUUID()).equals(actor)) {
                return Optional.of(player);
            }
        }
        return Optional.empty();
    }
}
