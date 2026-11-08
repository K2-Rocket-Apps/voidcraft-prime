package dev.voidcraft.bootstrap.ownership;

import dev.voidcraft.adapter.vs.VsShipAdapter;
import dev.voidcraft.application.ownership.CrewCommandPort;
import dev.voidcraft.application.ownership.CrewDesk;
import dev.voidcraft.application.ownership.CrewInviteView;
import dev.voidcraft.application.ownership.CrewTransferOffer;
import dev.voidcraft.domain.match.MatchSides;
import dev.voidcraft.domain.ownership.CrewPolicy;
import dev.voidcraft.domain.ownership.CrewRole;
import dev.voidcraft.domain.ownership.OwnershipBook;
import dev.voidcraft.domain.ownership.OwnershipBook.Invitation;
import dev.voidcraft.domain.ownership.OwnershipBook.Roster;
import dev.voidcraft.domain.ownership.OwnershipRefusal;
import dev.voidcraft.domain.ownership.ShipOrigin;
import dev.voidcraft.domain.ownership.ShipPermission;
import dev.voidcraft.domain.station.StationProtocol;
import dev.voidcraft.domain.transporter.CommunicatorRegistry;
import dev.voidcraft.domain.transporter.TransportOperations;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationSession;
import dev.voidcraft.persistence.ownership.FileOwnershipStore;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The world's ownership book, its files, and the player commands that change it. Disk writes run on one thread.
 * The game thread only queues a snapshot.
 */
public final class SurvivalOwnershipHost implements CrewCommandPort {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/ownership");
    private static final ThreadLocal<ShipOrigin> EXPECTED = new ThreadLocal<>();

    private static volatile SurvivalOwnershipHost active;

    private final MinecraftServer server;
    private final VsShipAdapter ships;
    private final MatchSides matches;
    private final OwnershipBook book;
    private final FileOwnershipStore store;
    private final ExecutorService writer;
    private final Map<UUID, ShipKey> selected = new ConcurrentHashMap<>();
    private StationProtocol stations;
    private CommunicatorRegistry communicators;
    private TransportOperations transports;

    private SurvivalOwnershipHost(MinecraftServer server, VsShipAdapter ships, MatchSides matches, OwnershipBook book,
            FileOwnershipStore store, ExecutorService writer) {
        this.server = server;
        this.ships = ships;
        this.matches = matches;
        this.book = book;
        this.store = store;
        this.writer = writer;
    }

    /**
     * @param server the server
     * @param ships the ship adapter
     * @param matches match authority
     * @param directory {@code <world>/voidcraft/ownership}
     * @return the host, with files already loaded
     */
    public static SurvivalOwnershipHost open(MinecraftServer server, VsShipAdapter ships, MatchSides matches,
            Path directory) {
        Objects.requireNonNull(directory, "directory");
        FileOwnershipStore store = new FileOwnershipStore(directory);
        OwnershipBook book = new OwnershipBook(System::currentTimeMillis, id -> known(server, id));
        try {
            book.restore(store.loadAll());
        } catch (RuntimeException failure) {
            LOGGER.error("Ownership files could not be loaded; this world starts with none", failure);
        }
        ExecutorService writer = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "voidcraft-ownership");
            thread.setDaemon(true);
            return thread;
        });
        SurvivalOwnershipHost host = new SurvivalOwnershipHost(server, ships, matches, book, store, writer);
        book.setListener(host::lost);
        active = host;
        return host;
    }

    /**
     * A scenario, a dev spawn, or a match just bound a key. A player assembly already recorded is left alone.
     *
     * @param ship the new key
     * @param origin {@link ShipOrigin#SYSTEM} or {@link ShipOrigin#MATCH}
     */
    public static void created(ShipKey ship, ShipOrigin origin) {
        SurvivalOwnershipHost host = active;
        if (host != null && (origin == ShipOrigin.SYSTEM || origin == ShipOrigin.MATCH)) {
            host.markCreated(ship, origin);
        }
    }

    /** Deletes match rows after a match reset. Player rows stay. */
    public static void matchEnded() {
        SurvivalOwnershipHost host = active;
        if (host != null) {
            host.book.deleteMatchRows();
            host.persist();
        }
    }

    /** @return the book, for the transporter and station checks */
    public OwnershipBook book() {
        return book;
    }

    /**
     * @param protocol station sessions to close when a member loses a permission
     */
    public void useStations(StationProtocol protocol) {
        this.stations = protocol;
    }

    /**
     * @param registry communicators to revoke when pairing is lost
     */
    public void useCommunicators(CommunicatorRegistry registry) {
        this.communicators = registry;
    }

    /**
     * @param operations transports to abort when the member who requested one loses that permission
     */
    public void useTransports(TransportOperations operations) {
        this.transports = operations;
    }

    /**
     * Marks the next unowned ship created on this thread. A player assembly still wins.
     *
     * @param origin {@link ShipOrigin#SYSTEM} or {@link ShipOrigin#MATCH}
     */
    public static void expect(ShipOrigin origin) {
        EXPECTED.set(origin);
    }

    /** Clears {@link #expect}. */
    public static void clearExpected() {
        EXPECTED.remove();
    }

    /**
     * @param before engine ids before an assembler use
     * @param after engine ids after it returned
     * @param player the player on that call
     */
    public void assembled(Set<Long> before, Set<Long> after, UUID player) {
        Set<Long> created = new java.util.HashSet<>(after);
        created.removeAll(before);
        if (created.size() == 1) {
            long engine = created.iterator().next();
            book.noteAssembly(engine, player);
            LOGGER.info("assembler attributed engine {} to {}", engine, player);
            ships.shipKeyForEngine(engine).ifPresent(ship -> {
                if (!book.adoptAssembled(ship, engine)) {
                    book.observe(ship, engine);
                }
                persist();
            });
        } else {
            LOGGER.info("assembler use by {} created {} ship(s), before {}, after {}",
                    player, created.size(), before.size(), after.size());
        }
    }

    /**
     * @param transition a lifecycle move
     */
    public void onLifecycle(ShipLifecycleTransition transition) {
        ShipKey ship = transition.after().ship();
        long engine = ships.engineIdFor(ship).orElse(-1L);
        if (transition.to() == ShipLifecycleState.DISCOVERED || transition.to() == ShipLifecycleState.ACTIVE) {
            LOGGER.info("lifecycle ship {} {}", ship.value(), transition.to());
        }
        if (transition.to() == ShipLifecycleState.RETIRED) {
            book.tombstone(ship);
            persist();
            return;
        }
        if (transition.to() != ShipLifecycleState.DISCOVERED) {
            return;
        }
        if (book.ownershipRevision(ship).isPresent() || book.membershipRevision(ship).isPresent()) {
            if (!book.adoptAssembled(ship, engine)) {
                book.observe(ship, engine);
            }
            persist();
            return;
        }
        Optional<UUID> assembler = book.claimAssembly(engine);
        if (assembler.isPresent()) {
            book.noteAssembly(engine, assembler.get());
            if (!book.adoptAssembled(ship, engine)) {
                book.observe(ship, engine);
            }
        } else if (EXPECTED.get() == ShipOrigin.SYSTEM) {
            book.markSystem(ship, engine);
        } else if (EXPECTED.get() == ShipOrigin.MATCH) {
            book.markMatch(ship, engine);
        } else {
            book.observe(ship, engine);
        }
        persist();
    }

    /**
     * @param ship the ship
     * @param actor the actor
     * @param role the console
     * @return false when an owned ship refuses that role
     */
    public boolean allowsStation(ShipKey ship, ActorKey actor, StationRole role) {
        if (computer(role)) {
            return allowsAny(ship, actor, COMPUTER_OPEN);
        }
        return allows(ship, actor, permissionFor(role));
    }

    /**
     * @param ship the ship
     * @param actor the actor
     * @param role the console they are sitting at
     * @param domain the command
     * @return false when an owned ship refuses that command
     */
    public boolean allowsCommand(ShipKey ship, ActorKey actor, StationRole role, CommandDomain domain) {
        return allows(ship, actor, permissionFor(domain, role));
    }

    private boolean allows(ShipKey ship, ActorKey actor, ShipPermission permission) {
        long engine = ships.engineIdFor(ship).orElse(-1L);
        UUID player = book.playerFor(actor).orElse(null);
        var kind = book.access(ship, player, permission, engine, matches.owns(ship)).kind();
        if (kind == dev.voidcraft.domain.ownership.AccessAnswer.Kind.DENY
                || kind == dev.voidcraft.domain.ownership.AccessAnswer.Kind.ALLOW) {
            LOGGER.info("{} station {} {} {}", kind == dev.voidcraft.domain.ownership.AccessAnswer.Kind.DENY
                    ? "refused" : "allowed", who(actor), ship.value(), permission);
        }
        return kind != dev.voidcraft.domain.ownership.AccessAnswer.Kind.DENY;
    }

    /** The computer's yielding claim can take unattended stations, so pairing or Helm alone does not open it. */
    private boolean allowsAny(ShipKey ship, ActorKey actor, ShipPermission[] permissions) {
        for (ShipPermission permission : permissions) {
            if (allows(ship, actor, permission)) {
                return true;
            }
        }
        return false;
    }

    /**
     * @param player the player
     * @param level the level
     * @param pos the block
     * @return true when an owned ship refuses the edit
     */
    public boolean refusesHull(ServerPlayer player,
            net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos pos) {
        var location = level.dimension().location();
        Optional<dev.voidcraft.model.space.ShipBlockSite> site = ships.locator().shipOwningPlacedBlock(
                new dev.voidcraft.model.space.DimensionKey(location.getNamespace(), location.getPath()),
                new dev.voidcraft.model.space.BlockCell(pos.getX(), pos.getY(), pos.getZ()));
        if (site.isEmpty()) {
            return false;
        }
        ShipKey ship = site.get().ship().ship();
        long engine = ships.engineIdFor(ship).orElse(-1L);
        var kind = book.access(ship, player.getUUID(), ShipPermission.MODIFY_HULL, engine, matches.owns(ship)).kind();
        if (kind == dev.voidcraft.domain.ownership.AccessAnswer.Kind.DENY
                || kind == dev.voidcraft.domain.ownership.AccessAnswer.Kind.ALLOW) {
            // AttackBlockCallback hits this every tick while mining; keep allow/deny off INFO.
            LOGGER.debug("{} hull {} {}", kind == dev.voidcraft.domain.ownership.AccessAnswer.Kind.DENY
                    ? "refused" : "allowed", player.getGameProfile().getName(), ship.value());
        }
        return kind == dev.voidcraft.domain.ownership.AccessAnswer.Kind.DENY;
    }

    /**
     * @param player the player
     * @param level the level
     * @param pos the container
     * @return true when an owned ship refuses opening it
     */
    public boolean refusesCargo(ServerPlayer player, net.minecraft.server.level.ServerLevel level,
            net.minecraft.core.BlockPos pos) {
        return denies(player.getUUID(), level, pos, ShipPermission.CARGO);
    }

    /**
     * @param player the player
     * @param ship the ship that owns the door
     * @return false when an owned ship refuses the door
     */
    public boolean allowsDoor(UUID player, ShipKey ship) {
        long engine = ships.engineIdFor(ship).orElse(-1L);
        return book.access(ship, player, ShipPermission.USE_DOORS, engine, matches.owns(ship)).kind()
                != dev.voidcraft.domain.ownership.AccessAnswer.Kind.DENY;
    }

    /**
     * @param actor the repair actor
     * @param ship the ship
     * @return the ownership answer, so a caller can keep today's rule for {@code LEGACY} and {@code MATCH}
     */
    public dev.voidcraft.domain.ownership.AccessAnswer.Kind repairKind(ActorKey actor, ShipKey ship) {
        long engine = ships.engineIdFor(ship).orElse(-1L);
        return book.access(ship, book.playerFor(actor).orElse(null), ShipPermission.REPAIR, engine,
                matches.owns(ship)).kind();
    }

    private void markCreated(ShipKey ship, ShipOrigin origin) {
        long engine = ships.engineIdFor(ship).orElse(-1L);
        if (origin == ShipOrigin.MATCH) {
            book.markMatch(ship, engine);
        } else {
            book.markSystem(ship, engine);
        }
        persist();
    }

    private boolean denies(UUID player, net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos pos,
            ShipPermission permission) {
        var location = level.dimension().location();
        Optional<dev.voidcraft.model.space.ShipBlockSite> site = ships.locator().shipOwningPlacedBlock(
                new dev.voidcraft.model.space.DimensionKey(location.getNamespace(), location.getPath()),
                new dev.voidcraft.model.space.BlockCell(pos.getX(), pos.getY(), pos.getZ()));
        if (site.isEmpty()) {
            return false;
        }
        ShipKey ship = site.get().ship().ship();
        long engine = ships.engineIdFor(ship).orElse(-1L);
        return book.access(ship, player, permission, engine, matches.owns(ship)).kind()
                == dev.voidcraft.domain.ownership.AccessAnswer.Kind.DENY;
    }

    /** Writes the queued snapshot and stops the writer. */
    public void flush() {
        active = null;
        persist();
        writer.shutdown();
        try {
            if (!writer.awaitTermination(5, TimeUnit.SECONDS)) {
                LOGGER.error("Ownership files were still being written at shutdown");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public String invite(UUID actor, String player, String role) {
        CrewRole parsed = role(role);
        if (parsed == null) {
            return "That role is not one you can give.";
        }
        UUID invitee = resolve(player);
        if (invitee == null) {
            return "That player is not known.";
        }
        ShipKey ship = chosen(actor);
        if (ship == null) {
            return "Stand on your ship, or pick one with /shipcrew use.";
        }
        Optional<OwnershipRefusal> refused = book.invite(actor, ship, invitee, parsed, nameOf(ship),
                book.membershipRevision(ship).orElse(0L));
        return done(refused, "Invited " + player + " as " + parsed.name().toLowerCase(Locale.ROOT) + ".");
    }

    @Override
    public String cancel(UUID actor, String player) {
        UUID invitee = resolve(player);
        ShipKey ship = chosen(actor);
        if (invitee == null || ship == null) {
            return invitee == null ? "That player is not known."
                    : "Stand on your ship, or pick one with /shipcrew use.";
        }
        return done(book.cancel(actor, ship, invitee, book.membershipRevision(ship).orElse(0L)),
                "Cancelled the invitation for " + player + ".");
    }

    @Override
    public String roster(UUID actor) {
        ShipKey ship = chosen(actor);
        if (ship == null) {
            return "You are not a member of a ship here.";
        }
        Optional<Roster> roster = book.roster(ship, actor);
        if (roster.isEmpty()) {
            return "You are not a member of that ship.";
        }
        StringBuilder text = new StringBuilder();
        int index = 1;
        for (ShipKey owned : book.shipsOf(actor)) {
            text.append(index++).append(". ship ").append(owned.value());
            book.role(owned, actor).ifPresent(rank -> text.append(' ').append(rank.name().toLowerCase(Locale.ROOT)));
            if (owned.equals(ship)) {
                text.append(" (this one)");
            }
            text.append('\n');
        }
        text.append("Crew of this ship:\n");
        for (OwnershipBook.Member member : roster.get().members()) {
            boolean online = server.getPlayerList().getPlayer(member.id()) != null;
            text.append(nameOf(member.id())).append(' ').append(member.role().name().toLowerCase(Locale.ROOT))
                    .append(online ? " online" : " offline").append('\n');
        }
        for (Invitation invite : roster.get().invitations()) {
            text.append("Invited ").append(nameOf(invite.invitee())).append(' ')
                    .append(invite.role().name().toLowerCase(Locale.ROOT)).append('\n');
        }
        return text.toString().strip();
    }

    @Override
    public String remove(UUID actor, String player) {
        return change(actor, player, null);
    }

    @Override
    public String role(UUID actor, String player, String role) {
        CrewRole parsed = role(role);
        if (parsed == null) {
            return "That role is not one you can give.";
        }
        return change(actor, player, parsed);
    }

    @Override
    public String leave(UUID actor) {
        ShipKey ship = chosen(actor);
        if (ship == null) {
            return "You are not a member of a ship here.";
        }
        return done(book.leave(actor, ship), "You left the crew.");
    }

    @Override
    public String transfer(UUID actor, String player) {
        UUID recipient = resolve(player);
        ShipKey ship = chosen(actor);
        if (recipient == null || ship == null) {
            return recipient == null ? "That player is not known." : "Stand on the ship you own.";
        }
        return done(book.requestTransfer(actor, ship, recipient, book.ownershipRevision(ship).orElse(0L)),
                "Offered ownership to " + player + ". They accept with /shipcrew transfer-accept.");
    }

    @Override
    public String transferAccept(UUID actor, String shipHint) {
        ShipKey ship = transferShip(actor, shipHint);
        if (ship == null) {
            return "You have no ownership offer waiting, or several — name the ship or /shipcrew use it.";
        }
        return done(book.acceptTransfer(actor, ship, book.ownershipRevision(ship).orElse(0L)),
                "You own this ship now.");
    }

    @Override
    public String transferDecline(UUID actor, String shipHint) {
        ShipKey ship = transferShip(actor, shipHint);
        if (ship == null) {
            return "You have no ownership offer waiting, or several — name the ship or /shipcrew use it.";
        }
        return done(book.declineTransfer(actor, ship), "You declined the transfer.");
    }

    /**
     * Picks which offered transfer the actor is answering. Prefers a display-name hint from the inbox card, then
     * the ship they already chose, then the only open offer.
     */
    private ShipKey transferShip(UUID actor, String shipHint) {
        List<ShipKey> offers = book.transfersOfferedTo(actor);
        if (offers.isEmpty()) {
            return null;
        }
        String wanted = shipHint == null ? "" : shipHint.trim();
        if (!wanted.isEmpty()) {
            for (ShipKey ship : offers) {
                if (wanted.equalsIgnoreCase(nameOf(ship))) {
                    return ship;
                }
            }
            return null;
        }
        ShipKey standing = chosen(actor);
        if (standing != null) {
            for (ShipKey ship : offers) {
                if (ship.equals(standing)) {
                    return standing;
                }
            }
        }
        return offers.size() == 1 ? offers.get(0) : null;
    }

    @Override
    public String invites(UUID actor) {
        List<Invitation> open = book.invitations(actor);
        if (open.isEmpty()) {
            return "You have no invitations.";
        }
        StringBuilder text = new StringBuilder();
        for (Invitation invite : open) {
            text.append(invite.id()).append(". ").append(invite.shipName()).append(' ')
                    .append(invite.role().name().toLowerCase(Locale.ROOT)).append('\n');
        }
        return text.toString().strip();
    }

    @Override
    public String accept(UUID actor, long invitation) {
        Invitation invite = book.invitations(actor).stream().filter(each -> each.id() == invitation).findFirst()
                .orElse(null);
        if (invite == null) {
            return "That invitation is not open.";
        }
        return done(book.accept(actor, invitation, invite.revision()), "You joined the crew.");
    }

    @Override
    public String decline(UUID actor, long invitation) {
        return done(book.decline(actor, invitation), "You declined the invitation.");
    }

    @Override
    public String use(UUID actor, int index) {
        List<ShipKey> shipsOf = book.shipsOf(actor);
        if (index < 1 || index > shipsOf.size()) {
            return "That is not one of your ships.";
        }
        selected.put(actor, shipsOf.get(index - 1));
        return "Using ship " + index + ".";
    }

    @Override
    public String commission(UUID operator, String player) {
        ServerPlayer standing = server.getPlayerList().getPlayer(operator);
        if (standing == null) {
            return "Commission the ship from inside the world.";
        }
        Optional<ShipKey> carried = ships.shipCarrying(standing);
        if (carried.isEmpty()) {
            return "Stand on the ship you are commissioning.";
        }
        UUID owner = resolve(player);
        if (owner == null) {
            return "That player is not known.";
        }
        long engine = ships.engineIdFor(carried.get()).orElse(-1L);
        return done(book.commission(carried.get(), engine, owner), "Commissioned this ship to " + player + ".");
    }

    @Override
    public String policy(UUID actor, String which, boolean on) {
        ShipKey ship = chosen(actor);
        if (ship == null) {
            return "Stand on your ship, or pick one with /shipcrew use.";
        }
        CrewPolicy now = book.policy(ship).orElse(CrewPolicy.defaults());
        String key = which == null ? "" : which.toLowerCase(Locale.ROOT);
        CrewPolicy next = switch (key) {
            case "helm" -> new CrewPolicy(on, now.crewHull(), now.captainGrantsOfficer());
            case "hull" -> new CrewPolicy(now.crewHelm(), on, now.captainGrantsOfficer());
            case "officer" -> new CrewPolicy(now.crewHelm(), now.crewHull(), on);
            default -> null;
        };
        if (next == null) {
            return "That switch is not one of this ship's.";
        }
        return done(book.configure(actor, ship, next), (on ? "On: " : "Off: ") + key + ".");
    }

    @Override
    public CrewDesk desk(UUID actor) {
        ShipKey ship = chosen(actor);
        if (ship == null) {
            return new CrewDesk("You are not a member of a ship here.", false, false, false);
        }
        CrewPolicy policy = book.policy(ship).orElse(CrewPolicy.defaults());
        return new CrewDesk(roster(actor), policy.crewHelm(), policy.crewHull(), policy.captainGrantsOfficer());
    }

    @Override
    public List<CrewInviteView> inbox(UUID actor) {
        List<CrewInviteView> open = new ArrayList<>();
        for (Invitation invite : book.invitations(actor)) {
            open.add(new CrewInviteView(invite.id(), invite.shipName(),
                    invite.role().name().toLowerCase(Locale.ROOT), nameOf(invite.inviter()), invite.expiresAt()));
        }
        return List.copyOf(open);
    }

    @Override
    public List<CrewTransferOffer> transfers(UUID actor) {
        List<CrewTransferOffer> open = new ArrayList<>();
        for (ShipKey ship : book.transfersOfferedTo(actor)) {
            open.add(new CrewTransferOffer(nameOf(ship), book.ownerOf(ship).map(this::nameOf).orElse("owner")));
        }
        return List.copyOf(open);
    }

    private String change(UUID actor, String player, CrewRole replacement) {
        UUID member = resolve(player);
        ShipKey ship = chosen(actor);
        if (member == null || ship == null) {
            return member == null ? "That player is not known." : "Stand on your ship, or pick one with /shipcrew use.";
        }
        long revision = book.membershipRevision(ship).orElse(0L);
        Optional<OwnershipRefusal> refused = replacement == null
                ? book.remove(actor, ship, member, revision)
                : book.setRole(actor, ship, member, replacement, revision);
        String success = replacement == null ? "Removed " + player + "."
                : "Set " + player + " to " + replacement.name().toLowerCase(Locale.ROOT) + ".";
        return done(refused, success);
    }

    private String done(Optional<OwnershipRefusal> refused, String success) {
        if (refused.isPresent()) {
            return text(refused.get());
        }
        persist();
        return success;
    }

    private void lost(ShipKey ship, UUID player, Set<ShipPermission> permissions) {
        if (permissions.contains(ShipPermission.PAIR_COMMUNICATOR) && communicators != null) {
            for (CommunicatorRegistry.Pairing pairing : List.copyOf(communicators.entries())) {
                if (pairing.active() && pairing.home().equals(ship) && pairing.holder().equals(player)) {
                    communicators.revoke(pairing.id());
                }
            }
        }
        if (transports != null) {
            long tick = ships.tick().tick();
            if (permissions.contains(ShipPermission.RECALL) && transports.cancelRecall(ship, player, tick)) {
                LOGGER.info("cancelled recall {} {}", player, ship.value());
            }
            if (permissions.contains(ShipPermission.OPERATE_TRANSPORTER)) {
                int aborted = transports.abortAttributed(ship, player, tick);
                if (aborted > 0) {
                    LOGGER.info("aborted transport {} {} {}", player, ship.value(), aborted);
                }
            }
        }
        StationProtocol protocol = stations;
        if (protocol == null) {
            return;
        }
        ActorKey actor = ActorKeys.fromUuid(player);
        for (SessionKey key : protocol.sessionKeysOf(actor)) {
            StationSession session = protocol.session(key).orElse(null);
            if (session != null && ship.equals(session.ship())) {
                protocol.release(key, ships.tick());
                LOGGER.info("closed session {} {}", player, ship.value());
            }
        }
    }

    private ShipKey chosen(UUID actor) {
        ServerPlayer player = server.getPlayerList().getPlayer(actor);
        if (player != null) {
            Optional<ShipKey> carried = ships.shipCarrying(player);
            if (carried.isPresent() && book.role(carried.get(), actor).isPresent()) {
                return carried.get();
            }
        }
        ShipKey picked = selected.get(actor);
        if (picked != null && book.role(picked, actor).isPresent()) {
            return picked;
        }
        List<ShipKey> owned = book.shipsOf(actor);
        return owned.size() == 1 ? owned.get(0) : null;
    }

    private UUID resolve(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        ServerPlayer online = server.getPlayerList().getPlayerByName(name);
        if (online != null) {
            return online.getUUID();
        }
        return server.getProfileCache().get(name).map(profile -> profile.getId()).orElse(null);
    }

    /** A player who is online, including one who is not a member of any ship yet. */
    private String who(ActorKey actor) {
        UUID known = book.playerFor(actor).orElse(null);
        if (known != null) {
            return nameOf(known);
        }
        for (ServerPlayer online : server.getPlayerList().getPlayers()) {
            if (actor.equals(ActorKeys.fromUuid(online.getUUID()))) {
                return online.getGameProfile().getName();
            }
        }
        return String.valueOf(actor);
    }

    private String nameOf(UUID id) {
        ServerPlayer online = server.getPlayerList().getPlayer(id);
        if (online != null) {
            return online.getGameProfile().getName();
        }
        return server.getProfileCache().get(id).map(profile -> profile.getName()).orElse(id.toString());
    }

    private String nameOf(ShipKey ship) {
        return ships.nameOf(ship).orElse("ship-" + ship.value());
    }

    private void persist() {
        List<dev.voidcraft.domain.ownership.OwnershipBook.ShipOwnership> rows = book.snapshot();
        writer.execute(() -> {
            java.util.Set<Long> live = new java.util.HashSet<>();
            for (var row : rows) {
                store.save(row);
                live.add(row.ship().value());
            }
            store.retain(live);
        });
    }

    private static boolean known(MinecraftServer server, UUID id) {
        if (server.getPlayerList().getPlayer(id) != null) {
            return true;
        }
        return server.getProfileCache().get(id).isPresent();
    }

    private static CrewRole role(String text) {
        if (text == null) {
            return null;
        }
        return switch (text.toLowerCase(Locale.ROOT)) {
            case "captain" -> CrewRole.CAPTAIN;
            case "officer" -> CrewRole.OFFICER;
            case "crew" -> CrewRole.CREW;
            case "guest" -> CrewRole.GUEST;
            default -> null;
        };
    }

    private static final ShipPermission[] COMPUTER_OPEN = {
            ShipPermission.TACTICAL, ShipPermission.ENGINEERING, ShipPermission.SCIENCE,
            ShipPermission.CAPTAIN, ShipPermission.OPERATE_TRANSPORTER
    };

    private static boolean computer(StationRole role) {
        return "voidcraft".equals(role.namespace()) && "computer".equals(role.path());
    }

    private static ShipPermission permissionFor(StationRole role) {
        if (!"voidcraft".equals(role.namespace())) {
            return ShipPermission.CAPTAIN;
        }
        return switch (role.path()) {
            case "helm", "conn" -> ShipPermission.HELM;
            case "tactical", "operations" -> ShipPermission.TACTICAL;
            case "engineering" -> ShipPermission.ENGINEERING;
            case "science" -> ShipPermission.SCIENCE;
            case "captain", "defense" -> ShipPermission.CAPTAIN;
            case "transporter" -> ShipPermission.OPERATE_TRANSPORTER;
            case "damage_control" -> ShipPermission.REPAIR;
            case "automation" -> ShipPermission.ADMINISTER_CREW;
            // Officers hold SCIENCE; Crew only holds PAIR/HELM/doors/repair/cargo, so this keeps the
            // viewscreen off Crew while still open to Officer and above (ADR-0160 D2).
            case "viewscreen" -> ShipPermission.SCIENCE;
            case "computer" -> ShipPermission.CAPTAIN;
            default -> ShipPermission.CAPTAIN;
        };
    }

    /** A command is judged by its domain. The viewscreen follows the console the actor is already sitting at. */
    private static ShipPermission permissionFor(CommandDomain domain, StationRole role) {
        return switch (domain) {
            case FLIGHT, NAVIGATION -> ShipPermission.HELM;
            case WEAPONS, SHIELDS, TRACTOR -> ShipPermission.TACTICAL;
            case POWER -> ShipPermission.ENGINEERING;
            case SENSORS -> ShipPermission.SCIENCE;
            case COMMAND, DEFENSE -> ShipPermission.CAPTAIN;
            case TRANSPORTER -> ShipPermission.OPERATE_TRANSPORTER;
            case DAMAGE_CONTROL -> ShipPermission.REPAIR;
            case AUTOMATION -> ShipPermission.ADMINISTER_CREW;
            case VIEWSCREEN -> permissionFor(role);
        };
    }

    private static String text(OwnershipRefusal refusal) {
        return switch (refusal) {
            case NOT_ALLOWED -> "You are not allowed to do that.";
            case UNKNOWN_PLAYER -> "That player is not known.";
            case EXPIRED -> "That invitation has expired.";
            case NOT_GRANTABLE -> "You cannot give that role.";
            case WRONG_SHIP -> "That is not your ship.";
            case STALE -> "The crew changed. Look again and retry.";
            case NOT_FOUND -> "That is not here.";
            case ALREADY_MEMBER -> "They are already aboard.";
            case OWNER_CANNOT_LEAVE -> "The owner cannot leave. Transfer the ship first.";
            case FULL -> "There is no room for another.";
            case ALREADY_OWNED -> "That ship already has an owner.";
            case NOT_COMMISSIONABLE -> "That ship cannot be commissioned.";
            case ENGINE_MISMATCH -> "That ship is not the one this record belongs to.";
            case TOMBSTONED -> "That ship is gone.";
            case NO_OWNER -> "That ship has no owner.";
        };
    }
}
