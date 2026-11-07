package dev.voidcraft.bootstrap.transporter;

import dev.voidcraft.adapter.fabric.transporter.ScramblerItem;
import dev.voidcraft.application.hullfield.ShipOccupancy;
import dev.voidcraft.domain.hullfield.HullFieldSystem;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.transporter.CommunicatorRegistry;
import dev.voidcraft.domain.transporter.InteriorDisclosure;
import dev.voidcraft.domain.transporter.PersonnelSensing;
import dev.voidcraft.domain.transporter.TransportAffiliation;
import dev.voidcraft.domain.transporter.TransportCrew;
import dev.voidcraft.domain.transporter.TransportPassengerPort;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * What personnel sensing reads on a live server (ADR-0155): the sensor ledger's deepest tier of a ship from any
 * observer aboard the scanning ship, the interference against her suite, who the occupancy counts aboard a ship and
 * where (ADR-0148 D9, widened by ADR-0155 D1), the hull's polarization over a cell, the off-hand scrambler, and who the
 * observer's side may name. It also records each player's visits to rooms of ships, the first rule of interior
 * disclosure ({@link #recordVisits}).
 */
public final class FabricPersonnelSensing implements PersonnelSensing.Ports {

    /** How often visits are recorded, ticks. */
    public static final int VISIT_TICKS = 20;

    private final MinecraftServer server;
    private final KnowledgeLedger knowledge;
    private final Function<ShipKey, InterferenceBand> jamming;
    private final Function<UUID, ShipOccupancy.Answer> occupancy;
    private final TransportPassengerPort passengers;
    private final ShipDirectory directory;
    private final HullFieldSystem hullFields;
    private final TransportCrew crew;
    private final TransportAffiliation affiliation;
    private final Supplier<CommunicatorRegistry> communicators;

    /**
     * @param server the running server
     * @param knowledge the sensor ledger
     * @param jamming the interference band against a ship's suite now
     * @param occupancy where the server counts each player
     * @param passengers where each player stands on a ship
     * @param directory the live ships
     * @param hullFields hull polarization
     * @param crew who is crew of which ship
     * @param affiliation who is friendly to whom
     * @param communicators the communicator pairings, null until they are read
     */
    public FabricPersonnelSensing(MinecraftServer server, KnowledgeLedger knowledge,
            Function<ShipKey, InterferenceBand> jamming, Function<UUID, ShipOccupancy.Answer> occupancy,
            TransportPassengerPort passengers, ShipDirectory directory, HullFieldSystem hullFields, TransportCrew crew,
            TransportAffiliation affiliation, Supplier<CommunicatorRegistry> communicators) {
        this.server = Objects.requireNonNull(server, "server");
        this.knowledge = Objects.requireNonNull(knowledge, "knowledge");
        this.jamming = Objects.requireNonNull(jamming, "jamming");
        this.occupancy = Objects.requireNonNull(occupancy, "occupancy");
        this.passengers = Objects.requireNonNull(passengers, "passengers");
        this.directory = Objects.requireNonNull(directory, "directory");
        this.hullFields = Objects.requireNonNull(hullFields, "hullFields");
        this.crew = Objects.requireNonNull(crew, "crew");
        this.affiliation = Objects.requireNonNull(affiliation, "affiliation");
        this.communicators = Objects.requireNonNull(communicators, "communicators");
    }

    @Override
    public ScanTier deepest(ShipKey observer, ShipKey target) {
        ScanTier deepest = ScanTier.NONE;
        for (ObserverKnowledge held : knowledge.all()) {
            if (!held.context().ship().equals(observer)) {
                continue;
            }
            Optional<ScanTier> tier = held.of(target).map(record -> record.tier());
            if (tier.isPresent() && tier.get().atLeast(deepest)) {
                deepest = tier.get();
            }
        }
        return deepest;
    }

    @Override
    public InterferenceBand jamming(ShipKey observer) {
        return jamming.apply(observer);
    }

    @Override
    public List<PersonnelSensing.Person> aboard(ShipKey ship) {
        ShipResult<ShipHandle> handle = directory.resolve(ship);
        if (!handle.isAvailable()) {
            return List.of();
        }
        List<PersonnelSensing.Person> aboard = new ArrayList<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player.isSpectator() || !occupancy.apply(player.getUUID()).aboard().filter(ship::equals).isPresent()) {
                continue;
            }
            passengers.find(player.getUUID(), handle.orElseThrow()).ifPresent(found ->
                    aboard.add(new PersonnelSensing.Person(player.getUUID(), found.feet())));
        }
        return aboard;
    }

    @Override
    public boolean polarizedAt(ShipKey ship, BlockCell cell) {
        return hullFields.resistance(ship, cell) > 0.0;
    }

    @Override
    public boolean scrambled(UUID person) {
        ServerPlayer player = server.getPlayerList().getPlayer(person);
        return player != null && ScramblerItem.active(player);
    }

    @Override
    public boolean identifiable(ShipKey observer, UUID person) {
        if (crew.crew(person, observer)) {
            return true;
        }
        CommunicatorRegistry registry = communicators.get();
        if (registry == null) {
            return false;
        }
        for (CommunicatorRegistry.Pairing pairing : registry.pairingsOf(person)) {
            if (pairing.active() && (pairing.home().equals(observer)
                    || affiliation.friendly(observer, pairing.home()) && affiliation.friendly(pairing.home(),
                            observer))) {
                return true;
            }
        }
        return false;
    }

    @Override
    public Optional<String> nameOf(UUID person) {
        ServerPlayer player = server.getPlayerList().getPlayer(person);
        return player == null ? Optional.empty() : Optional.of(player.getGameProfile().getName());
    }

    /**
     * Records where every player stands, as interior disclosure's first rule (plan section 10.4): a room of a ship a
     * player stands in is known to that player's side for the rest of her incarnation.
     *
     * @param disclosure the disclosure store
     * @param tick the server tick
     */
    public void recordVisits(InteriorDisclosure disclosure, long tick) {
        if (tick % VISIT_TICKS != 0) {
            return;
        }
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player.isSpectator()) {
                continue;
            }
            ShipOccupancy.Answer answer = occupancy.apply(player.getUUID());
            if (answer.aboard().isEmpty() || answer.room().isEmpty()) {
                continue;
            }
            ShipResult<ShipHandle> handle = directory.resolve(answer.aboard().orElseThrow());
            if (handle.isAvailable()) {
                disclosure.visited(handle.orElseThrow(), answer.room().orElseThrow(), player.getUUID());
            }
        }
    }
}
