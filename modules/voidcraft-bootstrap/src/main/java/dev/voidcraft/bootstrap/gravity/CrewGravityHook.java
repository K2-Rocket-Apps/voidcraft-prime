package dev.voidcraft.bootstrap.gravity;

import dev.voidcraft.adapter.fabric.gravity.CrewGravityPacket;
import dev.voidcraft.adapter.fabric.gravity.CrewGravityPosePacket;
import dev.voidcraft.adapter.fabric.gravity.CrewGravityServerMoves;
import dev.voidcraft.adapter.fabric.gravity.CrewTravel;
import dev.voidcraft.adapter.fabric.gravity.HeldCrewTravel;
import dev.voidcraft.application.gravity.CrewGravityService;
import dev.voidcraft.bootstrap.engine.CrewCarry;
import dev.voidcraft.bootstrap.engine.HeldCrew;
import dev.voidcraft.bootstrap.engine.ReplicatedShips;
import dev.voidcraft.domain.gravity.CrewFooting;
import dev.voidcraft.domain.gravity.PlayerInteractionPose;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Composition-root bridge from ADR-0079's artificial gravity to each player's client.
 *
 * <p>The rule is {@link CrewGravityService}'s. What this owns is what needs a server: which players
 * are online, which ships each may be aboard ({@link ReplicatedShips#shipsCarrying}), which engine id their
 * client knows that ship by, and the one server-side effect of the field, which is that ship motion
 * never deals fall damage to anyone it holds.
 *
 * <p><b>Issue #513: where a held player is.</b> A held player's client reports their feet in her frame each
 * tick ({@link CrewGravityPosePacket}). While a fresh report names the ship this server last told them holds
 * them, and agrees with the world position the client sent within her motion over the lag allowance
 * ({@link CrewGravityService#poseAgrees}), and fits a bounded movement budget from server-owned local feet
 * ({@link CrewInteractionPoses}), the field's rule is applied at those feet rather than at that world
 * position read back through her <i>current</i> transform, which under way put them her speed times the round
 * trip aft of where they stood. The server's own copy of their position is put where her current transform puts
 * those feet, each tick, so everything else the server asks of a player aboard (station reach, compartments,
 * occupancy) sees them on her deck. Valkyrien Skies' own dragging of that player is forgotten while this places
 * them, so the two never both carry them. Without a fresh report (a client that does not send one, or one that has
 * stopped because it let them go) the old rule from the world position applies, unchanged. Every release is logged
 * on {@code voidcraft/gravity} with its cause ({@link CrewHoldDecision.Release}). {@code -Dvoidcraft.gravity.pose=off}
 * ignores the reports and the grace: the behaviour before this issue, for a before-and-after run.
 * Station reach reads these fresh local feet directly; a held player without them cannot authorize a station
 * through their stale world position. Acquiring a hold names its server-local baseline in the existing placement
 * payload, so both ends start from the same feet even while her world transform advances.
 *
 * <p><b>Cadence and cost.</b> Membership is re-evaluated every {@value #EVALUATE_EVERY_TICKS} server
 * ticks, one aboard lookup or one pose and one {@link CrewGravityService#judge} per online player, and sent only
 * on change, recorded only once it has gone out ({@link CrewGravityLedger}). Fall distance is
 * cleared every tick, for players settled on a deck only, and held players with a fresh report are placed every
 * tick (one frame read each). It runs on server ticks, not Voidcraft ticks: players move at full speed under
 * ADR-0059's slow motion, and so must the field that holds them.
 */
public final class CrewGravityHook implements HeldCrew {

    /** How often, in server ticks, each player's membership is re-evaluated. */
    public static final int EVALUATE_EVERY_TICKS = 2;

    /**
     * How old, in server ticks, a client's report of their feet may be and still decide their hold and place them. A
     * held client reports every tick; one that has let them go stops, and its last report must not hold them on.
     */
    public static final int POSE_FRESH_TICKS = 4;

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/gravity");

    /** How often, in server ticks, one player's releases and refused reports are logged at INFO. */
    private static final int LOG_EVERY_TICKS = 20;

    private final ReplicatedShips ships;
    private final CrewCarry carry;
    private final CrewGravityService service;
    private final CrewGravityLedger ledger = new CrewGravityLedger();
    private final CrewHoldDecision decision = new CrewHoldDecision();
    private final CrewInteractionPoses interactionPoses = new CrewInteractionPoses();
    private final CrewReturns returns;
    private final boolean poses;
    /**
     * Players let go by the field because they sat in a command seat, which holds them now. Their "weightless" is
     * owed, not lost: it is told when they stand up loose, and dropped if a field takes them as they stand.
     */
    private final Set<UUID> owedRelease = new HashSet<>();
    private final Map<UUID, Report> reports = new HashMap<>();
    /** Where this hook last put each held player's server copy, to tell a client hitch from a client moving. */
    private final Map<UUID, Standing> lastPlaced = new HashMap<>();

    /** A server placement can bridge the gap until a report arrives, but it cannot grant interaction reach. */
    record Standing(long ship, WorldPoint at, WorldPoint sent, long since) {

        private static final int GRACE = EVALUATE_EVERY_TICKS * CrewHoldDecision.UNKNOWN_GRACE_EVALUATIONS;

        static Standing placed(Standing before, long ship, WorldPoint at, long tick) {
            // Repeated corrections while the client catches up must not renew the grace.
            return new Standing(ship, at, at, before != null && before.ship == ship ? before.since : tick);
        }

        boolean waiting(long held, WorldPoint here, long tick) {
            // Vanilla's teleport acknowledgment and automatic PosRot can both restore the exact point sent.
            return ship == held && (at.equals(here) || sent.equals(here)) && tick >= since && tick - since < GRACE;
        }

        Standing carried(WorldPoint now) {
            return new Standing(ship, now, sent, since);
        }
    }

    private final Map<UUID, Long> lastLogged = new HashMap<>();
    /**
     * When each player's last release was logged at INFO: apart from their refused reports, so a report refused after
     * a teleport does not hide the release that follows it a second later (seen live 2026-12-28, warp finding 4).
     */
    private final Map<UUID, Long> lastReleaseLogged = new HashMap<>();
    /** How many position packets this server has sent each player on this connection. */
    private final Map<UUID, Long> moves = new HashMap<>();
    private final LeavingCrew<ServerPlayer> leaving = new LeavingCrew<>();
    private final Map<UUID, String> lastRelease = new HashMap<>();
    /** What the last evaluation of each online player found, for the operator lines. */
    private final Map<UUID, String> lastJudged = new HashMap<>();
    private final EnumMap<CrewHoldDecision.Release, Long> releases = new EnumMap<>(CrewHoldDecision.Release.class);
    private long accepted;
    private long refused;
    private long ignored;
    private long graced;
    private long ticks;

    /** A client's report of where its player's feet are in a ship's frame. */
    private record Report(CrewGravityPosePacket.Pose pose, long tick) {

        long ship() {
            return pose.shipId();
        }

        ModelPoint feet() {
            return pose.feet();
        }
    }

    /**
     * @param ships the ships, for the aboard lookup and engine ids
     * @param carry how the engine carries a player with a moving hull, which this hook takes over while a field holds
     * @param service the gravity rule
     */
    public CrewGravityHook(ReplicatedShips ships, CrewCarry carry, CrewGravityService service) {
        this(ships, carry, service, !"off".equalsIgnoreCase(System.getProperty("voidcraft.gravity.pose", "on"))
                && !"false".equalsIgnoreCase(System.getProperty("voidcraft.gravity.pose", "on")));
    }

    CrewGravityHook(ReplicatedShips ships, CrewCarry carry, CrewGravityService service, boolean poses) {
        this.ships = Objects.requireNonNull(ships, "ships");
        this.carry = Objects.requireNonNull(carry, "carry");
        this.service = Objects.requireNonNull(service, "service");
        this.poses = poses;
        returns = new CrewReturns(service, this::activeHandle);
        carry.setPlayerInteractionPoses(this::interactionPose);
        ships.lifecycle().addLifecycleListener(transition -> {
            if (transition.to() != ShipLifecycleState.ACTIVE) {
                interactionPoses.forgetShip(transition.after().ship());
            }
        });
        if (!poses) {
            LOGGER.warn("Issue #513: -Dvoidcraft.gravity.pose=off: held players' reports of their feet are ignored,"
                    + " as before the fix");
        }
    }

    /**
     * One server tick.
     *
     * @param server the server
     */
    public void tick(MinecraftServer server) {
        ticks++;
        boolean evaluate = ticks % EVALUATE_EVERY_TICKS == 0;
        Set<UUID> online = new HashSet<>();
        for (ServerPlayer player : leaving.here(server.getPlayerList().getPlayers())) {
            UUID id = player.getUUID();
            online.add(id);
            if (evaluate) {
                Optional<Long> before = ledger.told(id);
                Evaluated evaluated = evaluate(player);
                lastJudged.put(id, evaluated.evaluation().ship().map(ship -> "ship " + ship + " ").orElse("")
                        + evaluated.evaluation().verdict().map(Enum::name)
                                .orElse(evaluated.evaluation().withoutShip().name()) + " from " + evaluated.source());
                CrewHoldDecision.Outcome outcome = poses ? decision.decide(id, before, evaluated.evaluation())
                        : withoutGrace(before, evaluated.evaluation());
                if (outcome.graced()) {
                    graced++;
                }
                if (!before.equals(outcome.holding())) {
                    lastPlaced.remove(id);
                    reports.remove(id);
                }
                if (poses && !before.equals(outcome.holding()) && outcome.holding().isPresent()) {
                    interactionPoses.forget(id);
                    activeHere(player, outcome.holding().get()).ifPresent(handle -> evaluated.feet()
                            .ifPresent(feet -> interactionPoses.seed(id, handle, feet, ticks)));
                }
                if (before.isEmpty() && outcome.holding().isPresent() && returns.of(id).isPresent()
                        && CrewGravityPacket.reaches(player)) {
                    // Their client can listen now, and still has them where she was when they were loaded. The move
                    // comes back through serverMoved, which names their feet on her along with it.
                    placeFromReport(player);
                    CrewGravityServerMoves.catchUp(player, () -> player.connection.teleport(
                            player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot()));
                }
                ledger.evaluated(id, outcome.holding(), wire(player));
                if (!ledger.held(id)) {
                    interactionPoses.forget(id);
                }
                if (outcome.release().isPresent() && !ledger.held(id)) {
                    released(player, before.orElse(0L), outcome.release().get(), evaluated);
                }
                if (owedRelease.contains(id) && !seated(player)) {
                    owedRelease.remove(id);
                    if (!ledger.held(id)) {
                        CrewGravityPacket.announce(player, false);
                    }
                }
            }
            placeFromReport(player);
            leaving.remember(player, carrying(player));
            if (ledger.settled(id) || returns.of(id).isPresent()) {
                player.resetFallDistance();
            }
        }
        ledger.retain(online);
        owedRelease.retainAll(online);
        decision.retain(online);
        returns.retain(online);
        reports.keySet().retainAll(online);
        lastPlaced.keySet().retainAll(online);
        interactionPoses.retain(online);
        lastLogged.keySet().retainAll(online);
        lastReleaseLogged.keySet().retainAll(online);
        lastRelease.keySet().retainAll(online);
        lastJudged.keySet().retainAll(online);
        moves.keySet().retainAll(online);
    }

    /**
     * In the game players get, {@link #tick} runs before the engine moves its ships, so the server's copy of every
     * held player was a tick of flight behind her until their client's next report: 5 m at 100 m/s. What they dropped
     * or shot meanwhile started there.
     */
    @Override
    public void shipsMoved(MinecraftServer server) {
        server.getPlayerList().getPlayers().stream().filter(player -> !leaving.gone(player))
                .forEach(this::placeFromReport);
    }

    /**
     * Their client cannot be told of the hold for a second or more: until it says where they stand on her, they are
     * kept there.
     */
    @Override
    public void returned(ServerPlayer player, long ship, ModelPoint feet) {
        if (poses) {
            returns.returned(player.getUUID(), ship, feet, ticks);
            leaving.remember(player, Optional.of(new CrewFooting(ship, Optional.of(feet))));
        }
    }

    /**
     * Which ship's field holds a player now (ADR-0170 Amendment 1 waits for it before letting an arrived hull go).
     *
     * @param player a player
     * @return the engine id of the ship whose field holds them, empty when none does
     */
    public Optional<Long> holding(UUID player) {
        return ledger.told(Objects.requireNonNull(player, "player"));
    }

    /**
     * Which ship carries a player in her field and where on her they stand, for what they drop, for a block put where
     * they are and for the save their logout makes: unlike {@link #heldFeet}, a player who is dying, or
     * who has left and is not saved yet, still counts.
     */
    @Override
    public Optional<CrewFooting> carrying(ServerPlayer player) {
        if (leaving.gone(player)) {
            return leaving.of(player);
        }
        return ledger.told(player.getUUID()).map(ship -> new CrewFooting(ship, lastFeet(player, ship)))
                .or(() -> returns.of(player.getUUID()).map(place ->
                        new CrewFooting(place.ship(), Optional.of(place.feet()))));
    }

    /**
     * What carries a player for their hunger and travel statistics: a field, or a deck under the world's gravity.
     *
     * @param player a player
     * @return what carries them, empty when no ship does
     */
    public Optional<CrewTravel.Deck> deckUnder(ServerPlayer player) {
        Optional<Long> field = ledger.told(player.getUUID());
        long moved = moves.getOrDefault(player.getUUID(), 0L);
        if (field.isPresent()) {
            return Optional.of(new CrewTravel.Deck(field.get(), heldFeet(player, field.get())
                    .map(feet -> new Vec3(feet.x(), feet.y(), feet.z())), new Quaterniond(), moved));
        }
        return carry.carriedBy(player).map(footing -> {
            Optional<Quaterniond> attitude = attitude(footing.ship());
            // Carried by a ship whose attitude is not known yet: her flight is still not theirs.
            return new CrewTravel.Deck(footing.ship(), attitude.flatMap(turned -> footing.feet())
                    .map(feet -> new Vec3(feet.x(), feet.y(), feet.z())), attitude.orElseGet(Quaterniond::new),
                    moved);
        });
    }

    /**
     * Where a player her field holds stands on her, for the server's own copy of them.
     *
     * @param player a player
     * @return where they stand and how she lies, empty when no field holds them or the server does not know
     */
    public Optional<HeldCrewTravel.Footing> footing(ServerPlayer player) {
        return poses ? ledger.told(player.getUUID()).flatMap(ship -> heldFeet(player, ship)
                .flatMap(feet -> attitude(ship).map(turned -> new HeldCrewTravel.Footing(ship,
                        new Vec3(feet.x(), feet.y(), feet.z()), turned,
                        moves.getOrDefault(player.getUUID(), 0L))))) : Optional.empty();
    }

    /** How an active ship lies: ship to world. */
    private Optional<Quaterniond> attitude(long ship) {
        return activeHandle(ship).flatMap(handle -> ships.state().frameOf(handle).value()).map(frame ->
                new Quaterniond(frame.rotation().x(), frame.rotation().y(), frame.rotation().z(),
                        frame.rotation().w()));
    }

    /**
     * @param player a player
     * @return what their last evaluation found: the ship and verdict, or why no ship was judged, and from what
     */
    public String judged(UUID player) {
        return lastJudged.getOrDefault(Objects.requireNonNull(player, "player"), "not yet");
    }

    /**
     * A held player's client reported where their feet are in a ship's frame (Issue #513). On the server
     * thread, behind the movement packet it sent just before.
     *
     * @param player the player
     * @param pose the report
     */
    public void pose(ServerPlayer player, CrewGravityPosePacket.Pose pose) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(pose, "pose");
        if (!poses) {
            return;
        }
        UUID id = player.getUUID();
        Optional<Long> told = ledger.told(id);
        if (pose.moves() != moves.getOrDefault(id, 0L)) {
            // An old packet cannot revoke a newer server placement.
            ignored++;
            reports.remove(id);
            return;
        }
        lastPlaced.remove(id);
        if (told.isEmpty() || told.get() != pose.shipId() || !mayBeHeld(player)) {
            // A report for a hold this server has withdrawn or never gave.
            ignored++;
            reports.remove(id);
            return;
        }
        Optional<ShipHandle> handle = activeHere(player, pose.shipId());
        if (handle.isEmpty()) {
            ignored++;
            reports.remove(id);
            return;
        }
        WorldPoint reported = new WorldPoint(player.getX(), player.getY(), player.getZ());
        CrewGravityService.PoseCheck check =
                service.poseAgrees(handle.get(), pose.feet(), player.getEyeHeight(), reported);
        if (check.verdict() != CrewGravityService.PoseVerdict.AGREES) {
            refused++;
            reports.remove(id);
            if (mayLog(id)) {
                LOGGER.info("Issue #513: {}'s report of their feet on ship {} was not believed ({}): {} m from the"
                        + " world position they sent, {} m allowed", player.getGameProfile().getName(),
                        pose.shipId(), check.verdict(), format(check.distanceMetres()),
                        format(check.allowedMetres()));
            }
            return;
        }
        if (!interactionPoses.accept(id, handle.get(), pose.feet(), ticks)) {
            refused++;
            reports.remove(id);
            return;
        }
        accepted++;
        freshReport(player).ifPresent(before -> HeldCrewTravel.accepted(player, before.pose(), pose));
        reports.put(id, new Report(pose, ticks));
        leaving.remember(player, Optional.of(new CrewFooting(pose.shipId(), Optional.of(pose.feet()))));
        returns.ended(id);
        placeFromReport(player);
    }

    /**
     * The server has just sent a player a position packet (Issue #513): a {@code /tp}, a correction, Valkyrien
     * Skies' own teleport into a ship. A client the field holds drops its hold on a server move and boards again
     * from the world point it was sent, read through its own lagging view of her; so a player still in her field
     * at the point they were put is told that point in her frame too, as a turbolift arrival is.
     *
     * @param player the player moved
     */
    public void serverMoved(ServerPlayer player) {
        Objects.requireNonNull(player, "player");
        reports.remove(player.getUUID());
        interactionPoses.forget(player.getUUID());
        long move = moves.merge(player.getUUID(), 1L, Long::sum);
        Optional<CrewReturns.Place> returning = returns.of(player.getUUID());
        if (returns.loginMove(player.getUUID(), ticks, move)) {
            // The join itself, naming the place they were loaded at.
            return;
        }
        Optional<Long> told = ledger.told(player.getUUID()).or(() -> returning.map(CrewReturns.Place::ship));
        if (!poses || told.isEmpty()) {
            lastPlaced.remove(player.getUUID());
            return;
        }
        Optional<ShipKey> key = ships.shipKeyForEngine(told.get());
        Optional<ShipHandle> handle = activeHere(player, told.get());
        if (key.isEmpty() || handle.isEmpty()) {
            correctionFailed(player);
            return;
        }
        WorldPoint eye = new WorldPoint(player.getX(), player.getEyeY(), player.getZ());
        Optional<ModelPoint> feet = service.feetFromEye(handle.get(), eye, player.getEyeHeight());
        if (feet.isEmpty()) {
            correctionFailed(player);
            return;
        }
        placed(player, key.get(), feet.get());
    }

    private void correctionFailed(ServerPlayer player) {
        lastPlaced.remove(player.getUUID());
        returns.ended(player.getUUID());
        correctionFailed(ledger, decision, player.getUUID(), wire(player)).ifPresent(ship -> released(player, ship,
                CrewHoldDecision.Release.UNREADABLE, new Evaluated(CrewHoldDecision.Evaluation.none(
                        CrewHoldDecision.Release.UNREADABLE), Optional.empty(),
                        "a server move whose ship could not be read")));
    }

    /**
     * A server move whose ship could not be read: the correction discarded the anchor. An actual reacquisition is
     * forced on frame recovery, even if the engine ship ID stays the same, so its new trusted feet also go to the
     * client through placedAt.
     *
     * @return the ship that held them, whose hold this lets go ({@link CrewHoldDecision.Release#UNREADABLE}); empty
     *     when none did
     */
    static Optional<Long> correctionFailed(CrewGravityLedger ledger, CrewHoldDecision decision, UUID player,
            CrewGravityLedger.Wire wire) {
        Optional<Long> before = ledger.told(player);
        decision.forget(player);
        ledger.correctionFailed(player, wire);
        return before;
    }

    /**
     * The server has just put a player's feet at a point of a ship's own frame (a turbolift
     * arrival). When her field holds them there, their client is told that point along with their
     * state, so it lands them on it rather than on the world point the move named, which a ship
     * under way has already carried her deck past.
     *
     * @param player the player moved
     * @param ship the ship they were put aboard
     * @param feet where their feet were put, in her own frame
     */
    public void placed(ServerPlayer player, ShipKey ship, ModelPoint feet) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(feet, "feet");
        reports.remove(player.getUUID());
        interactionPoses.forget(player.getUUID());
        Standing before = lastPlaced.remove(player.getUUID());
        Optional<Long> engineId = ships.engineIdFor(ship);
        if (engineId.isEmpty()) {
            // The next evaluation tells them whatever holds them where they now are.
            returns.ended(player.getUUID());
            return;
        }
        UUID id = player.getUUID();
        ShipResult<ShipHandle> handle = ships.directory().resolve(ship);
        Optional<CrewGravityService.Verdict> there = mayBeHeld(player) && handle.isAvailable()
                ? Optional.of(judge(player, handle.orElseThrow(), feet, true)) : Optional.empty();
        Placement placement = place(ledger, id, engineId.get(), there, handle.isAvailable(), feet, wire(player));
        if (placement.held()) {
            returns.moved(id, engineId.get(), feet);
        } else {
            returns.ended(id);
        }
        if (poses && placement.held()) {
            activeHere(player, engineId.get()).ifPresent(active -> {
                interactionPoses.seed(id, active, feet, ticks);
                lastPlaced.put(id, Standing.placed(before, engineId.get(), position(player), ticks));
            });
        }
        leaving.remember(player, carrying(player));
        // A placement that lets go is a release like any other, and is said (seen live 2026-12-28: a warp move let a
        // player go and neither side wrote why).
        placement.release().ifPresent(why -> released(player, placement.before().orElseThrow(), why,
                new Evaluated(there.map(verdict -> CrewHoldDecision.Evaluation.judged(engineId.get(), verdict))
                        .orElse(CrewHoldDecision.Evaluation.none(why)), Optional.of(feet), "placement")));
    }

    /**
     * What a server placement of a player on a ship decided.
     *
     * @param before the ship their client was told held them before it
     * @param held whether her field keeps them, as decided, whether or not their client could be told
     * @param release why it let go of one a field held before it; empty when it keeps them, when nothing held them, or
     *     when their client could not be told it let go
     */
    record Placement(Optional<Long> before, boolean held, Optional<CrewHoldDecision.Release> release) {

        Placement {
            Objects.requireNonNull(before, "before");
            Objects.requireNonNull(release, "release");
        }
    }

    /**
     * Places a player in the ledger, as {@link #placed} does and its tests do: whom their client was told held them is
     * read before the ledger is changed, the field keeps them as {@link #keepsHold} says, their client is told, and a
     * placement that lets go of one a field held names why, as an evaluation would ({@link CrewHoldDecision#decide}):
     * another ship's answer is {@link CrewHoldDecision.Release#OTHER_SHIP}.
     *
     * @param ledger what their client was told
     * @param player the player
     * @param ship the engine id of the ship they were placed on
     * @param there her field's answer at their feet; empty when they could not be judged (their state, or her frame)
     * @param shipReadable whether the ship could be resolved, when they could not be judged
     * @param feet where their feet were put, in her own frame
     * @param wire their connection
     * @return what it decided
     */
    static Placement place(CrewGravityLedger ledger, UUID player, long ship,
            Optional<CrewGravityService.Verdict> there, boolean shipReadable, ModelPoint feet,
            CrewGravityLedger.Wire wire) {
        Optional<Long> before = ledger.told(player);
        boolean held = there.filter(verdict -> keepsHold(before, ship, verdict)).isPresent();
        ledger.placed(player, ship, held ? Optional.of(feet) : Optional.empty(), wire);
        if (before.isEmpty() || ledger.held(player)) {
            // What it decided, not what the ledger holds: a send that failed leaves the ledger as it was, and the next
            // evaluation tells their client and names a release (final review 3, note 1).
            return new Placement(before, held, Optional.empty());
        }
        CrewHoldDecision.Release why = there.isEmpty()
                ? shipReadable ? CrewHoldDecision.Release.PLAYER_STATE : CrewHoldDecision.Release.SHIP_GONE
                : before.get() != ship ? CrewHoldDecision.Release.OTHER_SHIP
                        : CrewHoldDecision.releaseFor(there.get());
        return new Placement(before, false, Optional.of(why));
    }

    /**
     * Whether a server placement of a player on a ship keeps her field's hold on them: where her field holds them, and,
     * for one it held already, where it is only not known this moment whether it does ({@link
     * CrewGravityService.Verdict#transientUnknown}). A warp move runs her lifecycle fence, so on the tick her crew are
     * put back aboard her power is not known; letting go then dropped a player in mid-jump into weightlessness, and
     * the field (which catches someone it does not hold only within
     * {@link dev.voidcraft.model.gravity.DeckSupport#CATCH_REACH} of her deck) never took them again (seen live
     * 2026-12-28). The evaluations after it grace the unknown as they do anywhere ({@link CrewHoldDecision}), and let
     * go if it does not clear.
     *
     * @param told the ship their client was last told holds them
     * @param ship the ship they were placed on
     * @param there her field's answer at the feet they were placed at
     * @return whether they stay held
     */
    static boolean keepsHold(Optional<Long> told, long ship, CrewGravityService.Verdict there) {
        Objects.requireNonNull(told, "told");
        Objects.requireNonNull(there, "there");
        return there.held() || there.transientUnknown() && told.equals(Optional.of(ship));
    }

    /**
     * Forgets a player who left, so a returning one is told their state afresh.
     *
     * @param player the player
     */
    public void disconnect(ServerPlayer player) {
        if (player.server.isSameThread()) {
            leaving.left(player, carrying(player));
            forgetVisit(player);
        } else {
            leaving.closed(player);
            player.server.execute(() -> forgetVisit(player));
        }
    }

    private void forgetVisit(ServerPlayer player) {
        ServerPlayer current = player.server.getPlayerList().getPlayer(player.getUUID());
        if (current != null && current != player) {
            return;
        }
        ledger.forget(player.getUUID());
        owedRelease.remove(player.getUUID());
        decision.forget(player.getUUID());
        returns.ended(player.getUUID());
        reports.remove(player.getUUID());
        interactionPoses.forget(player.getUUID());
        moves.remove(player.getUUID());
        lastPlaced.remove(player.getUUID());
    }

    /**
     * Whether a generator's field holds this player to a deck, as their client has been told.
     * ADR-0107: in voidcraft:space anyone it does not hold is weightless.
     *
     * @param player the player
     * @return whether they are held
     */
    public boolean holds(ServerPlayer player) {
        return ledger.settled(player.getUUID());
    }

    /**
     * Whether this server has told a player's client a field holds them (Issue #513: the movement handler's fall check
     * is skipped for them, since the server places them on her deck ahead of the position their client sends), or will
     * tell it once it can listen.
     *
     * @param player the player
     * @return whether their client holds them in a ship's frame, or is about to
     */
    public boolean held(ServerPlayer player) {
        return poses && (ledger.held(player.getUUID()) || returns.of(player.getUUID()).isPresent());
    }

    /**
     * Issue #513's operator lines: the counters since start, and each online player's hold and last release.
     *
     * @param server the server
     * @return the lines
     */
    public List<String> describe(MinecraftServer server) {
        List<String> lines = new ArrayList<>();
        lines.add(String.format(Locale.ROOT, "gravity: reports=%s accepted=%d refused=%d ignored=%d graced=%d"
                + " releases=%s", poses ? "on" : "off", accepted, refused, ignored, graced, releases));
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            UUID id = player.getUUID();
            Report report = reports.get(id);
            String source = report != null && ticks - report.tick() <= POSE_FRESH_TICKS
                    ? String.format(Locale.ROOT, "report age=%dt feet=(%.2f, %.2f, %.2f)", ticks - report.tick(),
                            report.feet().x(), report.feet().y(), report.feet().z())
                    : returns.of(id).isPresent() ? "where they logged out" : "world position";
            lines.add(String.format(Locale.ROOT, "  %s: held=%s settled=%s from %s; judged %s; last release: %s",
                    player.getGameProfile().getName(), ledger.told(id).map(String::valueOf).orElse("no"),
                    ledger.settled(id), source, lastJudged.getOrDefault(id, "not yet"),
                    lastRelease.getOrDefault(id, "none")));
        }
        return lines;
    }

    /** Whether the player rides a Voidcraft command seat, which holds them in its own frame. */
    private static boolean seated(ServerPlayer player) {
        return player.getVehicle() instanceof dev.voidcraft.adapter.fabric.seat.VoidcraftSeatEntity;
    }

    private CrewGravityLedger.Wire wire(ServerPlayer player) {
        return new CrewGravityLedger.Wire() {
            @Override
            public boolean send(CrewGravityPacket.Payload payload) {
                long payloadShip = payload.shipId();
                if (poses && payload.held() && payload.placedAt().isEmpty()
                        && ledger.told(player.getUUID()).filter(ship -> ship == payloadShip).isEmpty()) {
                    // Give a newly held client the same server-owned baseline used for station authorization.
                    Optional<ModelPoint> anchor = activeHere(player, payload.shipId()).flatMap(handle ->
                            interactionPoses.anchor(player.getUUID(), handle));
                    if (anchor.isPresent()) {
                        payload = new CrewGravityPacket.Payload(true, payload.shipId(), anchor);
                    }
                }
                return CrewGravityPacket.send(player, payload);
            }

            @Override
            public void announce(boolean held) {
                // A pilot let go because a command seat holds them now is not weightless yet: the release is told
                // when they stand up loose (tick), not while they are strapped in.
                if (!held && seated(player)) {
                    owedRelease.add(player.getUUID());
                    return;
                }
                owedRelease.remove(player.getUUID());
                CrewGravityPacket.announce(player, held);
            }
        };
    }

    /** Whether anything about the player themself keeps a field from holding them. */
    private static boolean mayBeHeld(ServerPlayer player) {
        return !player.isSpectator() && !player.isPassenger() && !player.isSleeping() && !player.isFallFlying()
                && !player.isDeadOrDying() && !player.isRemoved();
    }

    private PlayerInteractionPose interactionPose(ServerPlayer player, ShipHandle queriedShip) {
        if (!poses || !ledger.held(player.getUUID()) || !mayBeHeld(player)) {
            return PlayerInteractionPose.WORLD;
        }
        Optional<Report> report = freshReport(player);
        Optional<ShipHandle> heldShip = ledger.told(player.getUUID()).flatMap(this::activeHandle);
        if (report.isEmpty() || heldShip.isEmpty() || !heldShip.get().equals(queriedShip)) {
            return PlayerInteractionPose.UNAVAILABLE;
        }
        return new PlayerInteractionPose(true,
                interactionPoses.fresh(player.getUUID(), queriedShip, ticks, POSE_FRESH_TICKS));
    }

    /** What one evaluation looked at, kept for the release line. */
    private record Evaluated(CrewHoldDecision.Evaluation evaluation, Optional<ModelPoint> feet, String source) {
    }

    /**
     * Whether her field holds them at these feet, by who they are to it ({@link CrewGravityService#judge}): caught only
     * close over her outside and as before under her own ceiling, and a real drop (or a jump out of the field) once
     * they are held.
     */
    private CrewGravityService.Verdict judge(ServerPlayer player, ShipHandle ship, ModelPoint feet, boolean held) {
        return service.judge(ship, feet, held, player.getAbilities().flying);
    }

    private Evaluated evaluate(ServerPlayer player) {
        if (!mayBeHeld(player)) {
            returns.ended(player.getUUID());
            return new Evaluated(CrewHoldDecision.Evaluation.none(CrewHoldDecision.Release.PLAYER_STATE),
                    Optional.empty(), "player");
        }
        Optional<Report> report = freshReport(player);
        if (report.isPresent()) {
            Optional<ShipHandle> handle = activeHere(player, report.get().ship());
            if (handle.isEmpty()) {
                return new Evaluated(CrewHoldDecision.Evaluation.none(CrewHoldDecision.Release.SHIP_GONE),
                        Optional.of(report.get().feet()), "report");
            }
            CrewGravityService.Verdict verdict = judge(player, handle.get(), report.get().feet(), true);
            return new Evaluated(CrewHoldDecision.Evaluation.judged(report.get().ship(), verdict),
                    Optional.of(report.get().feet()), "report");
        }
        Optional<CrewReturns.Place> returning = returns.of(player.getUUID());
        Optional<CrewHoldDecision.Evaluation> joining = returns.judge(player.getUUID(), ticks,
                handle -> sameWorld(player, handle).map(here -> !here).orElse(false));
        if (joining.isPresent()) {
            return new Evaluated(joining.get(), returning.map(CrewReturns.Place::feet), "where they logged out");
        }
        Optional<Long> heldShip = poses ? ledger.told(player.getUUID()) : Optional.empty();
        if (heldShip.isPresent()) {
            Optional<ShipHandle> handle = activeHere(player, heldShip.get());
            if (handle.isEmpty()) {
                return new Evaluated(CrewHoldDecision.Evaluation.none(CrewHoldDecision.Release.SHIP_GONE),
                        Optional.empty(), "waiting for report");
            }
            Optional<ModelPoint> lastFeet = interactionPoses.anchor(player.getUUID(), handle.get());
            if (lastFeet.isPresent()) {
                // Catch-up ticks after a stall can outpace client reports. A world position from the older
                // client transform cannot establish departure from the newer ship frame. Keep only the
                // existing bounded unknown-data grace, without granting stale reach;
                // placeFromReport keeps their server copy at these feet through a real hitch (ADR-0170 A5).
                return new Evaluated(CrewHoldDecision.Evaluation.awaitingPose(heldShip.get(),
                        judge(player, handle.get(), lastFeet.get(), true)), lastFeet,
                        "waiting for report");
            }
        }
        List<Evaluated> around = ships.shipsCarrying(player).stream().map(ship -> aboard(player, ship)).toList();
        return CrewHoldDecision.Evaluation.nearShips(around.stream().map(Evaluated::evaluation).toList())
                .map(chosen -> around.stream().filter(one -> one.evaluation() == chosen).findFirst().orElseThrow())
                .orElseGet(() -> new Evaluated(CrewHoldDecision.Evaluation.none(CrewHoldDecision.Release.NOT_ABOARD),
                        Optional.empty(), "world"));
    }

    /** What one ship's field makes of a player, from where the server has them in the world. */
    private Evaluated aboard(ServerPlayer player, ShipKey ship) {
        ShipResult<ShipHandle> handle = ships.directory().resolve(ship);
        Optional<Long> engineId = ships.engineIdFor(ship);
        if (!handle.isAvailable() || engineId.isEmpty()) {
            return new Evaluated(CrewHoldDecision.Evaluation.none(CrewHoldDecision.Release.SHIP_GONE),
                    Optional.empty(), "world");
        }
        WorldPoint eye = new WorldPoint(player.getX(), player.getEyeY(), player.getZ());
        Optional<ModelPoint> feet = service.feetFromEye(handle.orElseThrow(), eye, player.getEyeHeight());
        CrewGravityService.Verdict verdict = feet.isEmpty() ? CrewGravityService.Verdict.FRAME_UNAVAILABLE
                : judge(player, handle.orElseThrow(), feet.get(),
                        ledger.told(player.getUUID()).filter(engineId.get()::equals).isPresent());
        return new Evaluated(CrewHoldDecision.Evaluation.judged(engineId.get(), verdict), feet, "world");
    }

    /** The behaviour before Issue #513, for {@code -Dvoidcraft.gravity.pose=off}: no grace. */
    private static CrewHoldDecision.Outcome withoutGrace(Optional<Long> told, CrewHoldDecision.Evaluation found) {
        boolean held = found.verdict().map(CrewGravityService.Verdict::held).orElse(false);
        if (held) {
            return new CrewHoldDecision.Outcome(found.ship(), Optional.empty(), false);
        }
        CrewHoldDecision.Release why = found.verdict().map(verdict -> switch (verdict) {
            case NO_FIELD -> CrewHoldDecision.Release.NO_FIELD;
            case NO_DECK -> CrewHoldDecision.Release.NO_DECK;
            default -> CrewHoldDecision.Release.UNREADABLE;
        }).orElse(found.withoutShip());
        return new CrewHoldDecision.Outcome(Optional.empty(), told.isPresent() ? Optional.of(why) : Optional.empty(),
                false);
    }

    private Optional<Report> freshReport(ServerPlayer player) {
        Report report = reports.get(player.getUUID());
        if (report == null || ticks - report.tick() > POSE_FRESH_TICKS) {
            return Optional.empty();
        }
        Optional<Long> told = ledger.told(player.getUUID());
        return told.isPresent() && told.get() == report.ship() ? Optional.of(report) : Optional.empty();
    }

    /**
     * Where in the world a player a ship carries is now, for a correction the server is about to send them: its copy
     * of them is where their client's last packet had them, and she has flown on since.
     *
     * @param player a player
     * @return where they stand, empty when no field holds them or the server does not know
     */
    public Optional<Vec3> standing(ServerPlayer player) {
        return placeFromReport(player) ? Optional.of(player.position()) : Optional.empty();
    }

    /**
     * Puts the server's copy of a held player where her current transform puts the feet their client reported.
     *
     * @return whether it did
     */
    private boolean placeFromReport(ServerPlayer player) {
        if (!poses || !mayBeHeld(player)) {
            return false;
        }
        Optional<Report> report = freshReport(player);
        Optional<CrewReturns.Place> returning = returns.of(player.getUUID());
        Optional<ShipHandle> handle;
        Optional<ModelPoint> feet;
        if (report.isPresent()) {
            handle = activeHere(player, report.get().ship());
            feet = Optional.of(report.get().feet());
        } else if (returning.isPresent()) {
            handle = activeHere(player, returning.get().ship());
            feet = Optional.of(returning.get().feet());
        } else {
            // The owner's 2026-11-22 ascent: no fresh report (the client's frame hitched, or its reports are behind
            // a catch-up) while the field still holds them. Valkyrien Skies' dragging is switched off for a held
            // player, so nothing else moves the server's copy: left where the last report put it while she flew
            // on at 500 m/s, it was hundreds of metres behind her within a second, the engine stopped sending her
            // to that client, the client lost her transform and let go, and a planet crossing's roster no longer
            // found them aboard. Their last server-accepted feet ride with her through her current transform until
            // a report comes or the hold's bounded grace ends; reach is still granted from fresh reports only.
            // A correction also supplies trusted feet until the next report. A movement packet that
            // changes the player's position ends this carry, even if they later return to the same point.
            UUID id = player.getUUID();
            Optional<Long> held = ledger.told(id);
            Report last = reports.get(id);
            Standing placed = lastPlaced.get(id);
            if (held.isEmpty() || placed == null || placed.ship() != held.get()) {
                lastPlaced.remove(id);
                return false;
            }
            WorldPoint here = position(player);
            boolean hitch = last != null && last.ship() == held.get();
            if (hitch ? !placed.at().equals(here) : !placed.waiting(held.get(), here, ticks)) {
                if (hitch || !placed.at().equals(here) && !placed.sent().equals(here)) {
                    lastPlaced.remove(id);
                }
                return false;
            }
            handle = activeHere(player, held.get());
            feet = handle.flatMap(active -> interactionPoses.anchor(player.getUUID(), active));
        }
        if (handle.isEmpty() || feet.isEmpty()) {
            return false;
        }
        Optional<WorldPoint> now = service.positionAt(handle.get(), feet.get(), player.getEyeHeight());
        now.ifPresent(at -> {
            carry.forgetCarrier(player);
            player.setPos(at.x(), at.y(), at.z());
            UUID id = player.getUUID();
            WorldPoint there = position(player);
            if (report.isPresent()) {
                lastPlaced.put(id, new Standing(report.get().ship(), there, there, report.get().tick()));
            } else {
                lastPlaced.computeIfPresent(id, (key, before) -> before.carried(there));
            }
        });
        if (returning.isPresent() && ledger.held(player.getUUID())) {
            // Their client is on its way after her and sends no movement yet, which is what the chunks it needs
            // follow otherwise.
            player.serverLevel().getChunkSource().move(player);
        }
        return now.isPresent();
    }

    private static WorldPoint position(ServerPlayer player) {
        return new WorldPoint(player.getX(), player.getY(), player.getZ());
    }

    /** A ship, while she is active in the dimension a player is in. */
    private Optional<ShipHandle> activeHere(ServerPlayer player, long engineId) {
        return activeHandle(engineId).filter(active -> sameWorld(player, active).orElse(false));
    }

    /** An unreadable frame may load later. A frame in another world cannot hold the player here. */
    private Optional<Boolean> sameWorld(ServerPlayer player, ShipHandle active) {
        net.minecraft.resources.ResourceLocation level = player.level().dimension().location();
        return ships.state().frameOf(active).value().map(frame ->
                frame.dimension().namespace().equals(level.getNamespace())
                        && frame.dimension().path().equals(level.getPath()));
    }

    /**
     * Where a player's feet are on a ship whose field holds them, as the server last accepted them (ADR-0170: a
     * planet crossing's roster counts the crew her field holds, wherever a stalled client last put them).
     *
     * @param player a player
     * @param engineId the ship's engine id
     * @return their feet in her frame, empty when her field does not hold them or nothing is known
     */
    public Optional<ModelPoint> heldFeet(ServerPlayer player, long engineId) {
        Objects.requireNonNull(player, "player");
        if (!mayBeHeld(player) || !ledger.told(player.getUUID()).equals(Optional.of(engineId))) {
            return Optional.empty();
        }
        return lastFeet(player, engineId);
    }

    private Optional<ModelPoint> lastFeet(ServerPlayer player, long engineId) {
        Report report = reports.get(player.getUUID());
        if (report != null && report.ship() == engineId && ticks - report.tick() <= POSE_FRESH_TICKS) {
            return Optional.of(report.feet());
        }
        return activeHere(player, engineId).flatMap(handle -> interactionPoses.anchor(player.getUUID(), handle));
    }

    private Optional<ShipHandle> activeHandle(long engineId) {
        Optional<ShipKey> key = ships.shipKeyForEngine(engineId);
        if (key.isEmpty()) {
            return Optional.empty();
        }
        ShipResult<ShipLifecycleState> state = ships.directory().stateOf(key.get());
        if (!state.isAvailable() || state.orElseThrow() != ShipLifecycleState.ACTIVE) {
            return Optional.empty();
        }
        ShipResult<ShipHandle> handle = ships.directory().resolve(key.get());
        return handle.isAvailable() ? Optional.of(handle.orElseThrow()) : Optional.empty();
    }

    private void released(ServerPlayer player, long ship, CrewHoldDecision.Release why, Evaluated evaluated) {
        releases.merge(why, 1L, Long::sum);
        String feet = evaluated.feet().map(point -> String.format(Locale.ROOT, "(%.2f, %.2f, %.2f)", point.x(),
                point.y(), point.z())).orElse("unknown");
        double speed = activeHandle(ship).map(service::speedOf).orElse(Double.NaN);
        String line = String.format(Locale.ROOT, "%s at tick %d from ship %d: feet %s from %s, world (%.2f, %.2f,"
                + " %.2f), her speed %s m/s", why, ticks, ship, feet, evaluated.source(), player.getX(), player.getY(),
                player.getZ(), format(speed));
        lastRelease.put(player.getUUID(), line);
        if (mayLog(lastReleaseLogged, player.getUUID())) {
            LOGGER.info("Issue #513: gravity released {}: {}", player.getGameProfile().getName(), line);
        } else {
            LOGGER.debug("Issue #513: gravity released {}: {}", player.getGameProfile().getName(), line);
        }
        powerPastGrace(why, evaluated.evaluation().verdict(), activeHandle(ship).map(service::powerUnknownBecause)
                .orElse("her ship is not active")).ifPresent(text -> LOGGER.info(
                        "Issue #513: gravity released {} from ship {}: {}", player.getGameProfile().getName(), ship,
                        text));
    }

    /**
     * Final review 2, finding 4: a hold the grace kept through power that was not known, and let go because it still
     * was not, is said with why (P4's own state), so a live run shows a ship whose power took longer than the grace.
     *
     * @param why the release
     * @param verdict the field's answer at the evaluation that released them
     * @param because why her power is not known ({@link CrewGravityService#powerUnknownBecause})
     * @return the line's text, when it is that case
     */
    static Optional<String> powerPastGrace(CrewHoldDecision.Release why, Optional<CrewGravityService.Verdict> verdict,
            String because) {
        if (why != CrewHoldDecision.Release.UNREADABLE
                || !verdict.equals(Optional.of(CrewGravityService.Verdict.POWER_UNKNOWN))) {
            return Optional.empty();
        }
        return Optional.of("her power was still not known after " + CrewHoldDecision.UNKNOWN_GRACE_EVALUATIONS
                + " evaluations (" + because + ")");
    }

    private boolean mayLog(UUID player) {
        return mayLog(lastLogged, player);
    }

    private boolean mayLog(Map<UUID, Long> logged, UUID player) {
        Long last = logged.get(player);
        if (last != null && ticks - last < LOG_EVERY_TICKS) {
            return false;
        }
        logged.put(player, ticks);
        return true;
    }

    private static String format(double value) {
        return Double.isFinite(value) ? String.format(Locale.ROOT, "%.1f", value) : "unknown";
    }
}
