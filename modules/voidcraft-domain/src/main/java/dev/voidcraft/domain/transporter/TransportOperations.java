package dev.voidcraft.domain.transporter;

import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.transporter.ActorMove;
import dev.voidcraft.model.transporter.LandingClearance;
import dev.voidcraft.model.transporter.LandingMarkerColour;
import dev.voidcraft.model.transporter.LandingMarkerReason;
import dev.voidcraft.model.transporter.LockQualityMath;
import dev.voidcraft.model.transporter.RelocationPlan;
import dev.voidcraft.model.transporter.TransportAnchor;
import dev.voidcraft.model.transporter.TransportFaultCode;
import dev.voidcraft.model.transporter.TransportJournalEntry;
import dev.voidcraft.model.transporter.TransportOperationId;
import dev.voidcraft.model.transporter.TransportOperationKind;
import dev.voidcraft.model.transporter.TransportSequence;
import dev.voidcraft.model.transporter.TransportStage;
import dev.voidcraft.model.transporter.TransportTimingProfile;
import dev.voidcraft.model.transporter.TransporterPowerHeatMath;
import dev.voidcraft.model.transporter.TransporterPowerHeatMath.DemandState;
import dev.voidcraft.model.transporter.TransporterTuning;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Every ship's transport operations (ADR-0152, Amendments 3 and 4): one operation an installation, run as a stage
 * machine on the server tick and nowhere else.
 *
 * <p><b>The tick.</b> A command (from a station handler in P3) chooses the pads, locks, energizes, aborts or stands
 * the installation by. {@link #declareDemand} (P3) asks the allocator for each core's watts by its operation's state.
 * {@link #step} (P6) reads what P5 served, fills the capacitor, advances the stage machine
 * ({@link TransportSequence#next}), and checks every passenger is still where they stood and the destination still
 * exists. {@link #resolve} (P7) re-validates every passenger, landing, range and shield path against this tick's
 * frames and builds the {@link RelocationPlan}; {@link #commit} (P8) moves each passenger at most once, setting its
 * commit marker before it calls the adapter.
 *
 * <p><b>Targets.</b> A pad on the installation's own ship or on a friendly ship ({@link TransportAffiliation}), within
 * the core's range ({@link LockQualityMath#effectiveRange}). Destinations are stored as ship-local anchors and resolved
 * to world space only at the commit, through the destination ship's frame, so both ships may move and turn throughout;
 * the arrival velocity is the destination deck's ({@code v + ω × r}).
 *
 * <p><b>Groups.</b> Energizing sends one passenger from each of the installation's pads that has exactly one standing
 * on it (the chosen source pad first, up to the core's pad count), and lands them on the chosen destination pad and
 * the destination ship's next free pads. More than one passenger, or a target beyond half the core's range, needs a
 * pattern buffer in service ({@code BUFFER_REQUIRED}). Each passenger is validated and moved on their own: one who
 * steps off is left behind and the others go.
 *
 * <p><b>Shields.</b> The beam path rule ({@link ShieldPathEvaluator}) is checked when the operation is energized and
 * again in P7; a raised region turned into the path during the charge aborts it ({@code SHIELD_RESTORED}).
 *
 * <p><b>Journal.</b> An operation's {@code Intent} is appended when it is energized, and it may pass its commit only
 * once the journal says the intent is durable ({@code JOURNAL_NOT_DURABLE} otherwise). A move appends
 * {@code Committed}, and an ended operation appends {@code Settled}. Recovery never moves anyone
 * ({@link TransportRecovery}).
 */
@CalledOn(ThreadRole.GAME)
public final class TransportOperations {

    /** The self-energize countdown the console offers by default: 5 s. */
    public static final int DEFAULT_SELF_DELAY_TICKS = 100;

    /** How far outside a pad's footprint a passenger's feet may be and still stand on it, in metres. */
    public static final double STANDING_MARGIN = 0.2;

    /** How high above a pad's top a passenger's feet may be and still stand on it, in metres. */
    public static final double STANDING_HEIGHT = 0.6;

    /** The share of the core's range beyond which a transport needs a pattern buffer (plan section 5.5). */
    public static final double BUFFER_RANGE_SHARE = 0.5;

    /** The share of the core's range within which an involuntary transport's target must stand (ADR-0156 D5). */
    public static final double INVOLUNTARY_RANGE_SHARE = 0.5;
    /** An involuntary transport's energy, and so its heat, against a voluntary one's (plan section 11.4). */
    public static final double INVOLUNTARY_ENERGY_FACTOR = 2.0;
    /** An installation's cooldown after an involuntary transport, ticks: 30 s. */
    public static final long INVOLUNTARY_COOLDOWN_TICKS = 600L;
    /** How long any involuntary attempt makes its target immune to another, ticks: 60 s (D-13). */
    public static final long INVOLUNTARY_IMMUNITY_TICKS = 1_200L;
    /** The most involuntary attempts one ship may make in a minute. */
    public static final int INVOLUNTARY_ATTEMPTS_PER_MINUTE = 3;
    /** How far outside a hull an exterior slot may be, metres, nearest first (plan section 11.4: 8 to 16). */
    public static final double[] EXTERIOR_DISTANCES = {8.0, 12.0, 16.0};

    /** What an involuntary transport tells its target and their ship (plan section 11.4's warning). */
    public interface InvoluntaryWarnings {

        /** Tells nobody. */
        InvoluntaryWarnings NONE = new InvoluntaryWarnings() {
        };

        /**
         * The warning begins: the target's banner and sound, the shimmer on them, their crew's alert.
         *
         * @param target the person
         * @param targetShip the ship they are aboard
         * @param operatorShip the ship beaming them
         * @param commitTicks ticks until the commit
         * @param tick the server tick
         */
        default void warn(UUID target, ShipKey targetShip, ShipKey operatorShip, int commitTicks, long tick) {
        }

        /**
         * The warning ends: committed, or aborted.
         *
         * @param target the person
         * @param moved whether they were moved
         */
        default void ended(UUID target, boolean moved) {
        }
    }

    /**
     * What involuntary transport needs (ADR-0156 D5): the server's rules, the match, the Captain's authorizations,
     * the pattern locks, the brig cages, who wears a sealed suit, which places are open space, and the warnings.
     *
     * @param rules the server's transporter rules
     * @param matchLive whether a match is LIVE now
     * @param authorizations the Captain's authorizations
     * @param sensing the scans and pattern locks
     * @param brigs the brig receivers' cages
     * @param sealedSuit whether a person wears a sealed suit and helmet
     * @param openSpace whether a place in a dimension is clear: air, and aboard no ship
     * @param warnings what the target and their ship are told
     */
    public record Involuntary(java.util.function.Supplier<dev.voidcraft.model.transporter.TransporterRules> rules,
            java.util.function.BooleanSupplier matchLive, CaptainAuthorizations authorizations,
            PersonnelSensing sensing, BrigFields brigs, java.util.function.Predicate<UUID> sealedSuit,
            java.util.function.BiPredicate<dev.voidcraft.model.space.DimensionKey, WorldPoint> openSpace,
            InvoluntaryWarnings warnings) {

        public Involuntary {
            Objects.requireNonNull(rules, "rules");
            Objects.requireNonNull(matchLive, "matchLive");
            Objects.requireNonNull(authorizations, "authorizations");
            Objects.requireNonNull(sensing, "sensing");
            Objects.requireNonNull(brigs, "brigs");
            Objects.requireNonNull(sealedSuit, "sealedSuit");
            Objects.requireNonNull(openSpace, "openSpace");
            Objects.requireNonNull(warnings, "warnings");
        }
    }

    /**
     * The pipeline's ports.
     *
     * @param state ship frames and kinematics
     * @param blocks ship blocks, for landing clearance
     * @param directory the live ships, to resolve another ship's target; empty for a rig of one ship
     * @param passengers where the server holds each player
     * @param actors moves a player
     * @param journal the transport journal
     * @param shields the beam path rule; empty for a rig with no shields
     * @param affiliation who is friendly to whom
     */
    public record Ports(ShipStatePort state, ShipBlockPort blocks, Optional<ShipDirectory> directory,
            TransportPassengerPort passengers, TransportActorPort actors, TransportJournalPort journal,
            Optional<ShieldPathEvaluator> shields, TransportAffiliation affiliation) {

        public Ports {
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(blocks, "blocks");
            Objects.requireNonNull(directory, "directory");
            Objects.requireNonNull(passengers, "passengers");
            Objects.requireNonNull(actors, "actors");
            Objects.requireNonNull(journal, "journal");
            Objects.requireNonNull(shields, "shields");
            Objects.requireNonNull(affiliation, "affiliation");
        }

        /**
         * Ports for a rig of one ship with no shields: other ships cannot be targeted.
         *
         * @param state ship frames
         * @param blocks ship blocks
         * @param passengers where each player is
         * @param actors moves a player
         * @param journal the journal
         */
        public Ports(ShipStatePort state, ShipBlockPort blocks, TransportPassengerPort passengers,
                TransportActorPort actors, TransportJournalPort journal) {
            this(state, blocks, Optional.empty(), passengers, actors, journal, Optional.empty(),
                    TransportAffiliation.EVERYONE);
        }
    }

    /**
     * One installation's operation, as a console and the inspector read it.
     *
     * @param core the installation's core
     * @param standby whether it stands by
     * @param stage its stage, empty while nothing is chosen
     * @param sourcePad the chosen source pad
     * @param destinationShip the ship the destination pad is on, when it is another ship
     * @param destinationPad the chosen destination pad, empty when the destination is a site
     * @param destinationSite the chosen landing site's floor cell, when the destination is not a pad (Amendment 7)
     * @param sequenceTick ticks since ENERGIZE, or -1 outside a sequence
     * @param capacitor the energy stored for the next transport
     * @param requiredEnergy the energy the chosen transport needs
     * @param lockQuality the lock's quality, 0 when there is no target
     * @param distance the beam's length at the last tick, metres
     * @param passengers the passengers of the operation in flight
     * @param cooldownTicks ticks until the installation may energize again
     * @param selfCountdownTicks ticks until a self-energize fires, or -1
     * @param operation the operation in flight
     * @param lastFault the last thing refused or that cancelled an operation
     * @param transports how many passengers this installation has moved since boot
     * @param deployment whether the chosen destination is open space beside the ship (Amendment 21)
     * @param station the chosen station, when the destination is one (Amendment 22)
     * @param stationSite its chosen site's id in its catalog, or -1
     * @param beacon the chosen beacon, when the destination is one (Amendment 23)
     */
    public record OperationView(ComponentKey core, boolean standby, Optional<TransportStage> stage,
            Optional<ComponentKey> sourcePad, Optional<ShipKey> destinationShip, Optional<ComponentKey> destinationPad,
            int sequenceTick, long capacitor, long requiredEnergy, double lockQuality, double distance,
            List<UUID> passengers, long cooldownTicks, long selfCountdownTicks,
            Optional<TransportOperationId> operation, Optional<TransportFaultCode> lastFault, long transports,
            Optional<BlockCell> destinationSite, boolean deployment,
            Optional<dev.voidcraft.model.celestial.CelestialKey> station, int stationSite, Optional<UUID> beacon) {

        public OperationView {
            Objects.requireNonNull(beacon, "beacon");
            Objects.requireNonNull(station, "station");
            Objects.requireNonNull(destinationSite, "destinationSite");
            Objects.requireNonNull(core, "core");
            Objects.requireNonNull(stage, "stage");
            Objects.requireNonNull(sourcePad, "sourcePad");
            Objects.requireNonNull(destinationShip, "destinationShip");
            Objects.requireNonNull(destinationPad, "destinationPad");
            passengers = List.copyOf(passengers);
            Objects.requireNonNull(operation, "operation");
            Objects.requireNonNull(lastFault, "lastFault");
        }

        /** @return the lock's band, from its quality */
        public LockQualityMath.Band band() {
            return LockQualityMath.band(lockQuality);
        }
    }

    private final TransporterSystem system;
    private final Ports ports;
    private final TransportTimingProfile profile;
    private final Map<ShipKey, Map<ComponentKey, Control>> ships = new HashMap<>();
    private TransportBoarding boarding = TransportBoarding.NONE;
    private TransportLoadHold loadHold = TransportLoadHold.NONE;
    /** Plan section 4.5's request limits: a player's requests, an installation's operations, communicators. */
    private final TransportRequestLimits requestLimits = new TransportRequestLimits();
    /** Which landing floors are in a room open to vacuum, and who wears a sealed suit (plan sections 7.2 and 7.4). */
    private java.util.function.BiPredicate<ShipKey, BlockCell> vacuumAt = (ship, floor) -> false;
    private java.util.function.Predicate<UUID> sealedSuit = actor -> false;
    /** Which places are open space, and which dimensions are space, for a space deployment (T15). */
    private java.util.function.BiPredicate<dev.voidcraft.model.space.DimensionKey, WorldPoint> openSpace =
            (dimension, at) -> false;
    private java.util.function.Predicate<dev.voidcraft.model.space.DimensionKey> spaceDimension = dimension -> false;
    /** The stations and derelicts a transporter may beam to, and their landing sites (T15, Amendment 22). */
    private TransportStations stations = TransportStations.NONE;
    private StationSiteCatalog stationSites = new StationSiteCatalog(TransportStations.NONE);
    private long stationTick = Long.MIN_VALUE;
    /** The transport beacons and who crews which ship, for beacon destinations and extraction (Amendment 23). */
    private TransportBeacons beacons;
    private TransportCrew crew = TransportCrew.EVERYONE;
    private final Set<Marker> commitMarkers = new HashSet<>();
    private Consumer<TransportFaultPoint> faultHook = point -> { };
    private TransportCycleListener cycle = TransportCycleListener.NONE;
    private Involuntary involuntary;
    /** The tick {@link #step} last ran, for the reads it makes outside a tick argument. */
    private long lastTick;
    private final Map<UUID, Long> immuneUntil = new HashMap<>();
    private java.util.function.BiConsumer<UUID, ShipKey> emergencyCue = (holder, home) -> { };
    private final Map<ShipKey, java.util.ArrayDeque<Long>> involuntaryAttempts = new HashMap<>();

    /**
     * @param cue told when an emergency extraction energizes: its holder and their home ship, so the
     *     {@code emergency_recall} cue is played for them and at her console (plan section 15.1)
     */
    public void useEmergencyCue(java.util.function.BiConsumer<UUID, ShipKey> cue) {
        this.emergencyCue = Objects.requireNonNull(cue, "cue");
    }

    /**
     * @param system the installations, their power and heat
     * @param ports the ship, passenger, actor and journal ports
     */
    public TransportOperations(TransporterSystem system, Ports ports) {
        this(system, ports, TransportTimingProfile.STANDARD);
    }

    /**
     * @param system the installations, their power and heat
     * @param ports the ship, passenger, actor and journal ports
     * @param profile the sequence's tick table
     */
    public TransportOperations(TransporterSystem system, Ports ports, TransportTimingProfile profile) {
        this.system = Objects.requireNonNull(system, "system");
        this.ports = Objects.requireNonNull(ports, "ports");
        this.profile = Objects.requireNonNull(profile, "profile");
    }

    /**
     * Installs the crash-injection hook (plan section 19.6). Only a test or the developer-only pause property installs
     * one.
     *
     * @param hook called at each {@link TransportFaultPoint}; it may throw to simulate a stop there
     */
    public void useFaultHook(Consumer<TransportFaultPoint> hook) {
        this.faultHook = Objects.requireNonNull(hook, "hook");
    }

    /**
     * Installs the listener the presentation is driven by (plan section 14.5).
     *
     * @param listener told when each sequence begins, commits and ends
     */
    public void useCycleListener(TransportCycleListener listener) {
        this.cycle = Objects.requireNonNull(listener, "listener");
    }

    /**
     * Tells the operations which landings are in vacuum and who is suited (plan sections 7.2 and 7.4): a vacuum site is
     * AMBER, offered only once the operator acknowledged the hazard, and a transport lands in vacuum only then and
     * only with every passenger in a sealed suit, checked at ENERGIZE and again at the commit.
     *
     * @param vacuum whether a floor of a ship is in a room open to vacuum
     * @param suited whether a person wears a sealed suit and helmet
     */
    public void useVacuum(java.util.function.BiPredicate<ShipKey, BlockCell> vacuum,
            java.util.function.Predicate<UUID> suited) {
        this.vacuumAt = Objects.requireNonNull(vacuum, "vacuum");
        this.sealedSuit = Objects.requireNonNull(suited, "suited");
    }

    /**
     * Tells the operations where open space is, for a space deployment (plan section 8, mode 6; ADR-0152 Amendment
     * 21): a place is open when its two body cells are loaded air and no ship reaches it, and a deployment is offered
     * only from a ship in a space dimension, where open space is not a fall.
     *
     * @param openSpace whether a place in a dimension is open space
     * @param space whether a dimension is space
     */
    public void useOpenSpace(java.util.function.BiPredicate<dev.voidcraft.model.space.DimensionKey, WorldPoint>
            openSpace, java.util.function.Predicate<dev.voidcraft.model.space.DimensionKey> space) {
        this.openSpace = Objects.requireNonNull(openSpace, "openSpace");
        this.spaceDimension = Objects.requireNonNull(space, "space");
    }

    /**
     * The operator acknowledges, or withdraws, the hazard of a landing in vacuum (plan section 7.2). It holds until
     * the operation in flight ends.
     *
     * @param ship the installation's ship
     * @param core its core
     * @param acknowledged whether the hazard is acknowledged
     * @return why not, if refused
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public Optional<TransportFaultCode> acknowledgeVacuum(ShipHandle ship, ComponentKey core, boolean acknowledged) {
        if (system.installationOf(ship.ship(), core).isEmpty()) {
            return Optional.of(TransportFaultCode.CORE_OFFLINE);
        }
        control(ship.ship(), core).vacuumAcknowledged = acknowledged;
        return Optional.empty();
    }

    /**
     * @param ship an installation's ship
     * @param core its core
     * @return whether its operator has acknowledged a landing in vacuum
     */
    public boolean vacuumAcknowledged(ShipKey ship, ComponentKey core) {
        Control control = ships.getOrDefault(ship, Map.of()).get(core);
        return control != null && control.vacuumAcknowledged;
    }

    /** A landing in vacuum: refused unless acknowledged and, with passengers named, unless every one is suited. */
    private Optional<TransportFaultCode> vacuumFault(Control control, ShipKey destinationShip, BlockCell floor,
            java.util.Collection<UUID> passengers) {
        if (!vacuumAt.test(destinationShip, floor)) {
            return Optional.empty();
        }
        if (!control.vacuumAcknowledged) {
            return Optional.of(TransportFaultCode.VACUUM_NOT_ACKNOWLEDGED);
        }
        return passengers.stream().allMatch(sealedSuit) ? Optional.empty()
                : Optional.of(TransportFaultCode.VACUUM_UNSUITED);
    }

    /** The floor a landing puts its passenger on: a site's, or a pad's own cell. */
    private BlockCell floorOf(Landing landing, ShipKey destinationShip) {
        if (landing.pad() == null) {
            return landing.floor();
        }
        return padOn(destinationShip, landing.pad()).map(record -> record.placement().cell())
                .orElse(landing.floor());
    }

    /** @return the transporter's request limits, shared by its handlers and the communicator */
    public TransportRequestLimits requestLimits() {
        return requestLimits;
    }

    /**
     * Keeps distant destinations loaded while an operation is between LOCKED and its end (plan section 7).
     *
     * @param hold the adapter's bounded chunk hold
     */
    public void useLoadHold(TransportLoadHold hold) {
        this.loadHold = Objects.requireNonNull(hold, "hold");
    }

    /**
     * Lets transports land on ships that are not friendly, under the server's rules (ADR-0152 Amendment 9).
     *
     * @param rules who may board whom, and which rooms are known to them
     */
    public void useBoarding(TransportBoarding rules) {
        this.boarding = Objects.requireNonNull(rules, "rules");
    }

    /**
     * Turns involuntary transport's machinery on (ADR-0156 D5); without it every involuntary command is refused
     * {@code INVOLUNTARY_DISABLED}, as the server's rules refuse it by default.
     *
     * @param config what it needs
     */
    public void useInvoluntary(Involuntary config) {
        this.involuntary = Objects.requireNonNull(config, "config");
    }

    /**
     * @param person a person
     * @param tick the server tick
     * @return ticks left on their immunity to involuntary transport, 0 when none
     */
    public long immunity(UUID person, long tick) {
        Long until = immuneUntil.get(person);
        return until == null ? 0L : Math.max(0L, until - tick);
    }

    /**
     * Starts an involuntary transport of the person an installation holds a pattern lock on (ADR-0156 D5, plan
     * section 11.4): to a free brig receiver of its own ship, or to a slot in open space (beside her when the person
     * wears a sealed suit; beside their own ship, in vacuum, only when the rules allow it). Every gate is checked now
     * and again each tick until the commit; the attempt counts toward the ship's rate and grants the person their
     * immunity at once, whether or not it succeeds. The installation charges as for any transport, and the warning
     * begins when it energizes.
     *
     * @param ship the installation's ship
     * @param core its core
     * @param toBrig true for a brig receiver, false for open space
     * @param tick the server tick
     * @return why not, if refused
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public Optional<TransportFaultCode> involuntary(ShipHandle ship, ComponentKey core, boolean toBrig, long tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(core, "core");
        Control control = control(ship.ship(), core);
        Involuntary config = involuntary;
        if (config == null || !config.rules().get().involuntaryNow(config.matchLive().getAsBoolean())) {
            return refuse(control, TransportFaultCode.INVOLUNTARY_DISABLED);
        }
        Optional<TransporterSystem.InstallationView> view = system.installationOf(ship.ship(), core);
        if (view.isEmpty() || view.get().state() != TransporterSystem.InstallationState.IDLE) {
            return refuse(control, TransportFaultCode.CORE_OFFLINE);
        }
        if (control.inSequence() || control.recall != null || control.abduction != null) {
            return refuse(control, TransportFaultCode.OPERATION_IN_PROGRESS);
        }
        if (control.standby) {
            return refuse(control, TransportFaultCode.STANDBY);
        }
        Optional<TransportFaultCode> ready = installationReadiness(ship.ship(), control, tick);
        if (ready.isPresent()) {
            return refuse(control, ready.orElseThrow());
        }
        if (!config.authorizations().authorized(ship.ship(), tick)) {
            return refuse(control, TransportFaultCode.AUTHORIZATION_REQUIRED);
        }
        java.util.ArrayDeque<Long> attempts = involuntaryAttempts.computeIfAbsent(ship.ship(),
                key -> new java.util.ArrayDeque<>());
        while (!attempts.isEmpty() && attempts.peekFirst() <= tick - CaptainAuthorizations.VALID_TICKS) {
            attempts.pollFirst();
        }
        if (attempts.size() >= INVOLUNTARY_ATTEMPTS_PER_MINUTE) {
            return refuse(control, TransportFaultCode.RATE_LIMITED);
        }
        TransporterInstallations.Installation installation = view.get().installation();
        if (!installation.hasBuffer()) {
            return refuse(control, TransportFaultCode.BUFFER_REQUIRED);
        }
        Optional<UUID> target = config.sensing().patternOf(ship.ship(), core);
        Optional<ShipKey> targetShip = config.sensing().targetOf(ship.ship(), core);
        if (target.isEmpty() || targetShip.isEmpty()) {
            return refuse(control, TransportFaultCode.PATTERN_LOCK_REQUIRED);
        }
        Optional<TransportFaultCode> locked = config.sensing().patternFault(ship.ship(), core, tick);
        if (locked.isPresent()) {
            return refuse(control, locked.orElseThrow());
        }
        if (immunity(target.orElseThrow(), tick) > 0) {
            return refuse(control, TransportFaultCode.TARGET_IMMUNE);
        }
        Abduction abduction = new Abduction(target.orElseThrow(), targetShip.orElseThrow(), toBrig, tick);
        Optional<TransportFaultCode> fault = abductionFault(ship, installation, abduction, tick);
        attempts.addLast(tick);
        immuneUntil.put(target.orElseThrow(), tick + INVOLUNTARY_IMMUNITY_TICKS);
        if (fault.isPresent()) {
            return refuse(control, fault.orElseThrow());
        }
        control.sourcePad = null;
        control.destinationShip = toBrig ? ship.ship() : null;
        control.destinationPad = null;
        control.destinationSite = null;
        control.deployment = false;
        control.station = null;
        control.beacon = null;
        control.abduction = abduction;
        control.profile = TransportTimingProfile.involuntary(config.rules().get().involuntaryWarningTicks());
        control.stage = TransportStage.LOCKING;
        control.capacitor = 0;
        control.energizeRequested = true;
        control.selfDeadline = -1;
        control.selfRider = null;
        control.lastFault = null;
        return Optional.empty();
    }

    /**
     * Every gate of an involuntary transport but the authorization, the rate and the immunity: the lock, where the
     * person is, range, inhibitors, the shields at both ends, and the destination. Resolves the destination into the
     * abduction.
     */
    private Optional<TransportFaultCode> abductionFault(ShipHandle ship,
            TransporterInstallations.Installation installation, Abduction abduction, long tick) {
        Involuntary config = involuntary;
        if (config == null || !config.rules().get().involuntaryNow(config.matchLive().getAsBoolean())) {
            return Optional.of(TransportFaultCode.INVOLUNTARY_DISABLED);
        }
        if (!installation.hasBuffer()) {
            return Optional.of(TransportFaultCode.BUFFER_REQUIRED);
        }
        Optional<UUID> locked = config.sensing().patternOf(ship.ship(), installation.core().key());
        if (locked.filter(abduction.target()::equals).isEmpty()) {
            return Optional.of(TransportFaultCode.PATTERN_LOCK_REQUIRED);
        }
        Optional<TransportFaultCode> pattern = config.sensing().patternFault(ship.ship(), installation.core().key(),
                tick);
        if (pattern.isPresent()) {
            return pattern;
        }
        Optional<TransportPassengerPort.Presence> presence = ports.passengers().locate(abduction.target());
        if (presence.isEmpty()) {
            return Optional.of(TransportFaultCode.ACTOR_DISCONNECTED);
        }
        Optional<ShipHandle> theirs = ports.directory().flatMap(directory -> {
            ShipResult<ShipHandle> resolved = directory.resolve(abduction.targetShip());
            return resolved.isAvailable() ? Optional.of(resolved.orElseThrow()) : Optional.empty();
        });
        ShipResult<ShipFrame> here = ports.state().frameOf(ship);
        if (theirs.isEmpty() || !here.isAvailable()) {
            return Optional.of(TransportFaultCode.TARGET_NOT_READY);
        }
        ShipResult<ShipFrame> there = ports.state().frameOf(theirs.get());
        if (!there.isAvailable() || presence.get().aboard().filter(abduction.targetShip()::equals).isEmpty()
                || !here.orElseThrow().dimension().equals(presence.get().dimension())) {
            return Optional.of(TransportFaultCode.TARGET_NOT_READY);
        }
        WorldPoint feet = presence.get().feet();
        WorldPoint coreAt = here.orElseThrow().toWorld(new ModelPoint(installation.core().placement().cell().x()
                + 0.5, installation.core().placement().cell().y() + 0.5, installation.core().placement().cell().z()
                + 0.5));
        if (distance(coreAt, feet) > INVOLUNTARY_RANGE_SHARE * installation.tuning().rangeMetres()) {
            return Optional.of(TransportFaultCode.OUT_OF_RANGE);
        }
        if (system.inhibited(abduction.targetShip(), there.orElseThrow().toModel(feet),
                !hostile(installation.core().ship(), abduction.targetShip()))) {
            return Optional.of(TransportFaultCode.INHIBITED_SOURCE);
        }
        if (ports.shields().isPresent()) {
            // The lock reaches the person through their ship's bubble: every region crossed must be down there.
            Optional<TransportFaultCode> reaching = ports.shields().orElseThrow().blocked(ship, coreAt, theirs.get(),
                    feet, tick);
            if (reaching.isPresent()) {
                return reaching;
            }
        }
        if (abduction.toBrig()) {
            Optional<ComponentRecord> brig = abduction.brig() == null ? config.brigs().free(ship, installation)
                    : installation.brigs().stream().filter(record -> record.key().equals(abduction.brig()))
                            .filter(record -> config.brigs().stillFree(ship, record)).findFirst();
            if (brig.isEmpty()) {
                return Optional.of(TransportFaultCode.BRIG_UNAVAILABLE);
            }
            abduction.brig = brig.get().key();
            abduction.brigCell = brig.get().placement().cell();
            if (ports.shields().isPresent()) {
                WorldPoint landing = here.orElseThrow().toWorld(slot(Landing.of(brig.get())));
                Optional<TransportFaultCode> out = ports.shields().orElseThrow().blocked(theirs.get(), feet, ship,
                        landing, tick);
                if (out.isPresent()) {
                    return out;
                }
            }
            return Optional.empty();
        }
        boolean suited = config.sealedSuit().test(abduction.target());
        if (!suited && !config.rules().get().involuntaryVacuum()) {
            return Optional.of(TransportFaultCode.VACUUM_FORBIDDEN);
        }
        // Suited: beside the operator's ship. Unsuited, where the rules allow it: beside their own ship, in vacuum.
        ShipHandle beside = suited ? ship : theirs.get();
        ShipHandle away = suited ? theirs.get() : ship;
        Optional<WorldPoint> slot = abduction.exterior != null && config.openSpace().test(abduction.dimension,
                abduction.exterior) ? Optional.of(abduction.exterior) : exteriorSlot(beside, away);
        if (slot.isEmpty()) {
            return Optional.of(TransportFaultCode.DESTINATION_UNSAFE);
        }
        abduction.exterior = slot.get();
        abduction.dimension = here.orElseThrow().dimension();
        if (ports.shields().isPresent()) {
            Optional<TransportFaultCode> out = ports.shields().orElseThrow().blockedIntoOpenSpace(theirs.get(), feet,
                    slot.get(), tick);
            if (out.isPresent()) {
                return out;
            }
        }
        return Optional.empty();
    }

    /**
     * A place in open space 8, 12 or 16 m outside a ship's hull, on the side away from another ship, then above her
     * and below her: the first that is clear.
     */
    private Optional<WorldPoint> exteriorSlot(ShipHandle beside, ShipHandle away) {
        Involuntary config = involuntary;
        ShipResult<ShipFrame> frame = ports.state().frameOf(beside);
        ShipResult<dev.voidcraft.model.space.BlockRegion> extent = ports.blocks().extentOf(beside);
        if (config == null || !frame.isAvailable() || !extent.isAvailable()) {
            return Optional.empty();
        }
        dev.voidcraft.model.space.BlockRegion box = extent.orElseThrow();
        ModelPoint middle = new ModelPoint((box.min().x() + box.max().x() + 1) / 2.0,
                (box.min().y() + box.max().y() + 1) / 2.0, (box.min().z() + box.max().z() + 1) / 2.0);
        WorldPoint centre = frame.orElseThrow().toWorld(middle);
        double half = 0.5 * frame.orElseThrow().scale() * Math.sqrt(Math.pow(box.max().x() - box.min().x() + 1, 2)
                + Math.pow(box.max().y() - box.min().y() + 1, 2) + Math.pow(box.max().z() - box.min().z() + 1, 2));
        ShipResult<ShipFrame> other = ports.state().frameOf(away);
        List<double[]> directions = new ArrayList<>();
        if (other.isAvailable()) {
            WorldPoint them = other.orElseThrow().worldAnchor();
            double dx = centre.x() - them.x();
            double dz = centre.z() - them.z();
            double length = Math.sqrt(dx * dx + dz * dz);
            if (length > 1e-6) {
                directions.add(new double[] {dx / length, 0, dz / length});
            }
        }
        directions.add(new double[] {0, 1, 0});
        directions.add(new double[] {0, -1, 0});
        for (double[] direction : directions) {
            for (double gap : EXTERIOR_DISTANCES) {
                double reach = half + gap;
                WorldPoint at = new WorldPoint(centre.x() + direction[0] * reach, centre.y() + direction[1] * reach,
                        centre.z() + direction[2] * reach);
                if (config.openSpace().test(frame.orElseThrow().dimension(), at)) {
                    return Optional.of(at);
                }
            }
        }
        return Optional.empty();
    }

    /** Ends an involuntary transport that never reached its sequence: the installation goes back to idle. */
    private void endAbduction(Control control, TransportFaultCode fault) {
        Involuntary config = involuntary;
        if (config != null && control.abduction != null && control.inSequence()) {
            config.warnings().ended(control.abduction.target(), false);
        }
        control.abduction = null;
        control.profile = null;
        control.energizeRequested = false;
        control.capacitor = 0;
        control.stage = TransportStage.TARGETING;
        control.lastFault = fault;
    }

    /**
     * @param from an installation's ship
     * @param to another ship
     * @return whether a transport from one to the other would be boarding: they are different and not friendly
     */
    public boolean hostile(ShipKey from, ShipKey to) {
        return !from.equals(to) && !ports.affiliation().friendly(from, to);
    }

    /** @return the boarding rules in force */
    public TransportBoarding boarding() {
        return boarding;
    }

    // ------------------------------------------------------------------------------------------------ commands

    /**
     * Chooses an installation's source pad and a destination pad on her own ship; the operation goes to TARGETING.
     *
     * @param ship the ship
     * @param core the installation's core
     * @param sourcePad the pad passengers leave from
     * @param destinationPad the pad they arrive on
     * @return why not, if refused
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public Optional<TransportFaultCode> selectTarget(ShipHandle ship, ComponentKey core, ComponentKey sourcePad,
            ComponentKey destinationPad) {
        return selectTarget(ship, core, sourcePad, ship.ship(), destinationPad);
    }

    /**
     * Chooses an installation's source pad and a destination pad on any friendly ship; the operation goes to
     * TARGETING.
     *
     * @param ship the ship
     * @param core the installation's core
     * @param sourcePad the pad passengers leave from
     * @param destinationShip the ship the destination pad is on
     * @param destinationPad the pad they arrive on
     * @return why not, if refused
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public Optional<TransportFaultCode> selectTarget(ShipHandle ship, ComponentKey core, ComponentKey sourcePad,
            ShipKey destinationShip, ComponentKey destinationPad) {
        Objects.requireNonNull(destinationShip, "destinationShip");
        Optional<TransporterSystem.InstallationView> view = system.installationOf(ship.ship(), core);
        if (view.isEmpty()) {
            return Optional.of(TransportFaultCode.CORE_OFFLINE);
        }
        Control control = control(ship.ship(), core);
        if (control.inSequence() || control.abduction != null) {
            return refuse(control, TransportFaultCode.OPERATION_IN_PROGRESS);
        }
        TransporterInstallations.Installation installation = view.orElseThrow().installation();
        boolean sameShip = destinationShip.equals(ship.ship());
        if (pad(installation, sourcePad).isEmpty() || sameShip && sourcePad.equals(destinationPad)
                || padOn(destinationShip, destinationPad).isEmpty()) {
            return refuse(control, TransportFaultCode.STALE_OPERATION);
        }
        if (!sameShip) {
            if (ports.directory().isEmpty()
                    || !ports.directory().orElseThrow().resolve(destinationShip).isAvailable()) {
                return refuse(control, TransportFaultCode.TARGET_NOT_READY);
            }
            if (!ports.affiliation().friendly(ship.ship(), destinationShip)) {
                return refuse(control, TransportFaultCode.NOT_AUTHORIZED);
            }
        }
        control.sourcePad = sourcePad;
        control.destinationShip = destinationShip;
        control.destinationPad = destinationPad;
        control.destinationSite = null;
        control.deployment = false;
        control.station = null;
        control.beacon = null;
        control.recall = null;
        control.stage = TransportStage.TARGETING;
        control.capacitor = 0;
        control.energizeRequested = false;
        control.selfDeadline = -1;
        control.selfRider = null;
        control.lastFault = null;
        return Optional.empty();
    }

    /**
     * Remembers who last chose, locked, or energized this installation. A later revocation aborts that request and
     * leaves a request another crew member made.
     *
     * @param ship the ship
     * @param core the installation's core
     * @param actor the crew member who issued the command
     */
    public void attribute(ShipKey ship, ComponentKey core, ActorKey actor) {
        Objects.requireNonNull(actor, "actor");
        Map<ComponentKey, Control> controls = ships.get(Objects.requireNonNull(ship, "ship"));
        if (controls == null) {
            return;
        }
        Control control = controls.get(Objects.requireNonNull(core, "core"));
        if (control != null) {
            control.requester = actor;
        }
    }

    /**
     * Aborts every pre-commit operation on this ship that {@code actor} last requested. A sequence that has already
     * committed is left to finish. Another crew member's request is left alone.
     *
     * @param ship the ship
     * @param actor the crew member who lost transporter permission
     * @param tick the server tick now
     * @return how many operations were aborted
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public int abortAttributed(ShipKey ship, UUID actor, long tick) {
        Objects.requireNonNull(actor, "actor");
        Map<ComponentKey, Control> controls = ships.get(Objects.requireNonNull(ship, "ship"));
        if (controls == null) {
            return 0;
        }
        ActorKey key = ActorKeys.fromUuid(actor);
        int aborted = 0;
        for (Map.Entry<ComponentKey, Control> entry : List.copyOf(controls.entrySet())) {
            Control control = entry.getValue();
            if (!key.equals(control.requester) || control.stage == null || !control.stage.isBeforeCommit()) {
                continue;
            }
            cancel(ship, entry.getKey(), control, TransportFaultCode.NOT_AUTHORIZED, tick);
            control.stage = control.sourcePad == null ? null : TransportStage.TARGETING;
            control.requester = null;
            aborted++;
        }
        return aborted;
    }

    /**
     * Chooses an installation's source pad and a landing site on any friendly ship: the floor cell a landing marker
     * stands on (ADR-0152 Amendment 7). One passenger goes, from the source pad; the site is checked now, again at
     * ENERGIZE and again at the commit, so a block or a person put there meanwhile refuses the transport.
     *
     * @param ship the ship
     * @param core the installation's core
     * @param sourcePad the pad the passenger leaves from
     * @param destinationShip the ship the site is on
     * @param floor the cell the passenger will stand on top of, in that ship's model space
     * @return why not, if refused
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public Optional<TransportFaultCode> selectSite(ShipHandle ship, ComponentKey core, ComponentKey sourcePad,
            ShipKey destinationShip, BlockCell floor) {
        Objects.requireNonNull(destinationShip, "destinationShip");
        Objects.requireNonNull(floor, "floor");
        Optional<TransporterSystem.InstallationView> view = system.installationOf(ship.ship(), core);
        if (view.isEmpty()) {
            return Optional.of(TransportFaultCode.CORE_OFFLINE);
        }
        Control control = control(ship.ship(), core);
        if (control.inSequence() || control.abduction != null) {
            return refuse(control, TransportFaultCode.OPERATION_IN_PROGRESS);
        }
        Optional<ComponentRecord> source = pad(view.orElseThrow().installation(), sourcePad);
        boolean sameShip = destinationShip.equals(ship.ship());
        if (source.isEmpty() || sameShip && source.orElseThrow().placement().cell().equals(floor)) {
            return refuse(control, TransportFaultCode.STALE_OPERATION);
        }
        Optional<ShipHandle> destination = Optional.of(ship);
        if (!sameShip) {
            if (ports.directory().isEmpty()
                    || !ports.directory().orElseThrow().resolve(destinationShip).isAvailable()) {
                return refuse(control, TransportFaultCode.TARGET_NOT_READY);
            }
            if (!ports.affiliation().friendly(ship.ship(), destinationShip)
                    && (!boarding.allows(ship.ship(), destinationShip)
                            || !boarding.disclosed(ship.ship(), destinationShip, floor))) {
                // A hostile ship may be boarded only as the rules allow, and only into a room known to the boarders.
                return refuse(control, TransportFaultCode.NOT_AUTHORIZED);
            }
            if (!ports.affiliation().friendly(ship.ship(), destinationShip)) {
                Optional<TransportFaultCode> forbidden = boarding.forbidden(ship.ship(), destinationShip, floor);
                if (forbidden.isPresent()) {
                    return refuse(control, forbidden.orElseThrow());
                }
            }
            destination = Optional.of(ports.directory().orElseThrow().resolve(destinationShip).orElseThrow());
        }
        Optional<TransportFaultCode> landing = landingFault(destination.orElseThrow(), Landing.site(floor),
                destinationShip);
        if (landing.isPresent()) {
            return refuse(control, landing.orElseThrow());
        }
        // Plan section 7.2: a vacuum site is offered only once the operator acknowledged the hazard.
        Optional<TransportFaultCode> vacuum = vacuumFault(control, destinationShip, floor, List.of());
        if (vacuum.isPresent()) {
            return refuse(control, vacuum.orElseThrow());
        }
        control.sourcePad = sourcePad;
        control.destinationShip = destinationShip;
        control.destinationPad = null;
        control.destinationSite = floor;
        control.deployment = false;
        control.station = null;
        control.beacon = null;
        control.recall = null;
        control.stage = TransportStage.TARGETING;
        control.capacitor = 0;
        control.energizeRequested = false;
        control.selfDeadline = -1;
        control.selfRider = null;
        control.lastFault = null;
        return Optional.empty();
    }

    /**
     * Chooses open space beside the ship as an installation's destination (plan section 8, mode 6; ADR-0152
     * Amendment 21): the passengers on its pads, the chosen source pad's first, go to places 4 to 12 m outside her
     * hull ({@link SpaceDeployment}). Offered only from a ship in space and only while every passenger on the pads
     * wears a sealed suit and helmet; both are checked again at ENERGIZE and at the commit.
     *
     * @param ship the ship
     * @param core the installation's core
     * @param sourcePad the pad the first passenger leaves from
     * @return why not, if refused
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public Optional<TransportFaultCode> selectDeployment(ShipHandle ship, ComponentKey core, ComponentKey sourcePad) {
        Objects.requireNonNull(sourcePad, "sourcePad");
        Optional<TransporterSystem.InstallationView> view = system.installationOf(ship.ship(), core);
        if (view.isEmpty()) {
            return Optional.of(TransportFaultCode.CORE_OFFLINE);
        }
        Control control = control(ship.ship(), core);
        if (control.inSequence() || control.abduction != null) {
            return refuse(control, TransportFaultCode.OPERATION_IN_PROGRESS);
        }
        Optional<ComponentRecord> source = pad(view.orElseThrow().installation(), sourcePad);
        if (source.isEmpty()) {
            return refuse(control, TransportFaultCode.STALE_OPERATION);
        }
        Optional<TransportFaultCode> fault = deploymentFault(ship, view.orElseThrow().installation(),
                source.orElseThrow());
        if (fault.isPresent()) {
            return refuse(control, fault.orElseThrow());
        }
        control.sourcePad = sourcePad;
        control.destinationShip = ship.ship();
        control.destinationPad = null;
        control.destinationSite = null;
        control.deployment = true;
        control.station = null;
        control.beacon = null;
        control.recall = null;
        control.stage = TransportStage.TARGETING;
        control.capacitor = 0;
        control.energizeRequested = false;
        control.selfDeadline = -1;
        control.selfRider = null;
        control.lastFault = null;
        return Optional.empty();
    }

    /**
     * What the console's SPACE key offers now for a source pad (plan section 8, mode 6): lit only when the ship is in
     * space, someone stands on the pads, every one of them is suited, and open space beside her is clear.
     *
     * @param ship the ship
     * @param core the installation's core
     * @param sourcePad the chosen source pad, or empty
     * @return the offer
     */
    public dev.voidcraft.model.transporter.TransporterConsoleView.DeploymentOffer deploymentOffer(ShipHandle ship,
            ComponentKey core, Optional<ComponentKey> sourcePad) {
        Optional<TransporterSystem.InstallationView> view = system.installationOf(ship.ship(), core);
        Optional<ComponentRecord> source = view.flatMap(found -> sourcePad.flatMap(key -> pad(found.installation(),
                key)));
        if (source.isEmpty()) {
            return dev.voidcraft.model.transporter.TransporterConsoleView.DeploymentOffer.NO_PASSENGER;
        }
        Optional<TransportFaultCode> fault = deploymentFault(ship, view.orElseThrow().installation(),
                source.orElseThrow());
        if (fault.isEmpty()) {
            return dev.voidcraft.model.transporter.TransporterConsoleView.DeploymentOffer.OFFERED;
        }
        return switch (fault.orElseThrow()) {
            case NOT_IN_SPACE -> dev.voidcraft.model.transporter.TransporterConsoleView.DeploymentOffer.NOT_IN_SPACE;
            case VACUUM_UNSUITED ->
                    dev.voidcraft.model.transporter.TransporterConsoleView.DeploymentOffer.SUIT_REQUIRED;
            case NO_PASSENGER -> dev.voidcraft.model.transporter.TransporterConsoleView.DeploymentOffer.NO_PASSENGER;
            default -> dev.voidcraft.model.transporter.TransporterConsoleView.DeploymentOffer.NO_SLOT;
        };
    }

    /**
     * Beams a paired crew member home (ADR-0152 Amendment 8, plan section 9.3): the home ship's first installation, in
     * core key order, that may beam now and has a free pad in service takes the holder, wherever they are, onto its
     * first free pad, in pad key order. The holder's own signal is the lock's sensor (confidence 1.0); range, the
     * shields on the way and the holder staying put still apply, now, at ENERGIZE and at the commit. An emergency
     * extraction needs a pattern buffer and costs half again the energy. Who may ask, and with what consent, is
     * {@link TransportRecallService}'s to decide before this is called.
     *
     * @param home the home ship
     * @param holder the crew member
     * @param kind RECALL, REMOTE_BEAM_UP or EMERGENCY_RECALL
     * @param tick the server tick now
     * @return why not, if refused
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public Optional<TransportFaultCode> recall(ShipHandle home, UUID holder, TransportOperationKind kind, long tick) {
        return recall(home, holder, kind, tick, kind == TransportOperationKind.EMERGENCY_RECALL);
    }

    /** As {@link #recall(ShipHandle, UUID, TransportOperationKind, long)}, only from an installation with a buffer. */
    private Optional<TransportFaultCode> recall(ShipHandle home, UUID holder, TransportOperationKind kind, long tick,
            boolean needsBuffer) {
        Objects.requireNonNull(home, "home");
        Objects.requireNonNull(holder, "holder");
        if (kind == null || kind == TransportOperationKind.VOLUNTARY) {
            throw new IllegalArgumentException("a recall is not a voluntary pad-to-pad transport: " + kind);
        }
        Optional<TransportPassengerPort.Presence> presence = ports.passengers().locate(holder);
        if (presence.isEmpty()) {
            return Optional.of(TransportFaultCode.ACTOR_DISCONNECTED);
        }
        for (Map<ComponentKey, Control> controls : ships.values()) {
            for (Control other : controls.values()) {
                if (other.recall != null && other.recall.holder().equals(holder)) {
                    return Optional.of(TransportFaultCode.OPERATION_IN_PROGRESS);
                }
            }
        }
        TransportFaultCode why = TransportFaultCode.CORE_OFFLINE;
        List<TransporterSystem.InstallationView> views = new ArrayList<>(system.installationsOf(home.ship()));
        views.sort(java.util.Comparator.comparingLong(view -> view.installation().core().key().value()));
        // An installation nobody has chosen a target on first; one with a prepared transport only when none is idle,
        // and then its operator's choice is replaced, as the console then shows.
        List<TransporterSystem.InstallationView> ordered = new ArrayList<>();
        for (TransporterSystem.InstallationView view : views) {
            Control existing = ships.getOrDefault(home.ship(), Map.of()).get(view.installation().core().key());
            if (existing == null || existing.stage == null) {
                ordered.add(view);
            }
        }
        for (TransporterSystem.InstallationView view : views) {
            if (!ordered.contains(view)) {
                ordered.add(view);
            }
        }
        for (TransporterSystem.InstallationView view : ordered) {
            ComponentKey core = view.installation().core().key();
            Control existing = ships.getOrDefault(home.ship(), Map.of()).get(core);
            if (view.state() != TransporterSystem.InstallationState.IDLE || view.tripped()) {
                continue;
            }
            if (existing != null && (existing.inSequence() || existing.standby || existing.recall != null
                    || existing.abduction != null
                    || tick < existing.cooldownUntil)) {
                why = existing.inSequence() || existing.recall != null || existing.abduction != null
                        ? TransportFaultCode.OPERATION_IN_PROGRESS
                        : existing.standby ? TransportFaultCode.STANDBY : TransportFaultCode.COOLING_DOWN;
                continue;
            }
            TransporterInstallations.Installation installation = view.installation();
            if (needsBuffer && !installation.hasBuffer()) {
                why = TransportFaultCode.BUFFER_REQUIRED;
                continue;
            }
            List<ComponentRecord> pads = new ArrayList<>(installation.padsInService());
            pads.sort(java.util.Comparator.comparingLong(pad -> pad.key().value()));
            Optional<ComponentRecord> free = pads.stream().filter(pad -> landingFault(home, pad).isEmpty())
                    .findFirst();
            if (free.isEmpty()) {
                why = TransportFaultCode.NO_PAD_FREE;
                continue;
            }
            Optional<TransportFaultCode> reach = recallReach(home, installation, presence.orElseThrow(),
                    free.orElseThrow(), kind == TransportOperationKind.EMERGENCY_RECALL, tick);
            if (reach.isPresent()) {
                return reach;
            }
            Control control = control(home.ship(), core);
            control.sourcePad = null;
            control.destinationShip = home.ship();
            control.destinationPad = free.orElseThrow().key();
            control.destinationSite = null;
            control.deployment = false;
            control.station = null;
            control.beacon = null;
            control.recall = new Recall(holder, kind, tick);
            control.stage = TransportStage.LOCKING;
            control.capacitor = 0;
            control.energizeRequested = true;
            control.selfDeadline = -1;
            control.selfRider = null;
            control.lastFault = null;
            return Optional.empty();
        }
        return Optional.of(why);
    }

    /** A recall's range, dimension and shield path, from where the holder is to the home pad, at this tick. */
    private Optional<TransportFaultCode> recallReach(ShipHandle home,
            TransporterInstallations.Installation installation, TransportPassengerPort.Presence presence,
            ComponentRecord pad, boolean emergency, long tick) {
        ShipResult<ShipFrame> frame = ports.state().frameOf(home);
        if (!frame.isAvailable() || !frame.orElseThrow().dimension().equals(presence.dimension())) {
            return Optional.of(TransportFaultCode.TARGET_NOT_READY);
        }
        WorldPoint end = frame.orElseThrow().toWorld(slot(pad));
        double reach = emergency ? installation.tuning().rangeMetres()
                : LockQualityMath.effectiveRange(installation.tuning().rangeMetres(), installation.hasBuffer());
        if (distance(presence.feet(), end) > reach) {
            return Optional.of(TransportFaultCode.OUT_OF_RANGE);
        }
        if (system.inhibited(home.ship(), slot(pad), true)) {
            // The home pad's room is in LOCKDOWN (plan section 5.8).
            return Optional.of(TransportFaultCode.INHIBITED_DESTINATION);
        }
        // An inhibitor over the holder refuses the recall at its source: a hostile ship's in HOSTILE_ONLY or LOCKDOWN,
        // any ship's (her own included) in LOCKDOWN (plan section 5.8).
        Optional<ShipKey> aboardShip = presence.aboard();
        if (aboardShip.isPresent() && ports.directory().isPresent()) {
            ShipResult<ShipHandle> aboard = ports.directory().orElseThrow().resolve(aboardShip.orElseThrow());
            if (aboard.isAvailable()) {
                ShipResult<ShipFrame> there = ports.state().frameOf(aboard.orElseThrow());
                if (there.isAvailable() && system.inhibited(aboardShip.orElseThrow(),
                        there.orElseThrow().toModel(presence.feet()), !hostile(home.ship(), aboardShip.get()))) {
                    return Optional.of(TransportFaultCode.INHIBITED_SOURCE);
                }
            }
        }
        if (ports.shields().isPresent()) {
            if (presence.aboard().filter(home.ship()::equals).isPresent()) {
                return Optional.empty();
            }
            Optional<ShipHandle> source = presence.aboard().flatMap(ship -> ports.directory().flatMap(directory -> {
                ShipResult<ShipHandle> resolved = directory.resolve(ship);
                return resolved.isAvailable() ? Optional.of(resolved.orElseThrow()) : Optional.empty();
            }));
            // Aboard another ship, out of her bubble and into the home ship's; aboard none, into it from open space.
            return source.isPresent()
                    ? ports.shields().orElseThrow().blocked(source.orElseThrow(), presence.feet(), home, end, tick)
                    : ports.shields().orElseThrow().blockedFromOpenSpace(presence.feet(), home, end, tick);
        }
        return Optional.empty();
    }

    /**
     * Starts locking the chosen target.
     *
     * @param ship the ship
     * @param core the installation's core
     * @return why not, if refused
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public Optional<TransportFaultCode> lock(ShipHandle ship, ComponentKey core) {
        Control control = control(ship.ship(), core);
        if (control.stage == null || control.sourcePad == null) {
            return refuse(control, TransportFaultCode.NO_TARGET);
        }
        if (control.inSequence() || control.abduction != null) {
            return refuse(control, TransportFaultCode.OPERATION_IN_PROGRESS);
        }
        if (control.standby) {
            return refuse(control, TransportFaultCode.STANDBY);
        }
        if (control.stage == TransportStage.TARGETING) {
            control.stage = TransportStage.LOCKING;
        }
        control.lastFault = null;
        return Optional.empty();
    }

    /**
     * Energizes when the lock is stable and the capacitor full: now, or after a countdown in which the operator steps
     * onto any pad of the installation in service (plan section 17.1); the pad they stand on when it ends is the
     * source (ADR-0152, "The self-energize operator").
     *
     * @param ship the ship
     * @param core the installation's core
     * @param selfDelayTicks 0 to energize as soon as offered, otherwise the countdown
     * @param operator the actor who pressed it, for a self-energize
     * @param tick the server tick now
     * @return why not, if refused
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public Optional<TransportFaultCode> energize(ShipHandle ship, ComponentKey core, int selfDelayTicks,
            Optional<ActorKey> operator, long tick) {
        Objects.requireNonNull(operator, "operator");
        if (selfDelayTicks < 0) {
            throw new IllegalArgumentException("a countdown is not negative, got " + selfDelayTicks);
        }
        Control control = control(ship.ship(), core);
        Optional<TransportFaultCode> ready = readiness(ship.ship(), control, tick);
        if (ready.isPresent()) {
            return refuse(control, ready.orElseThrow());
        }
        if (control.stage != TransportStage.LOCKED && control.stage != TransportStage.LOCKING) {
            return refuse(control, TransportFaultCode.LOCK_TOO_WEAK);
        }
        if (selfDelayTicks > 0) {
            if (operator.isEmpty()) {
                return refuse(control, TransportFaultCode.NOT_AUTHORIZED);
            }
            control.selfDeadline = tick + selfDelayTicks;
            control.selfOperator = operator.orElseThrow();
            control.selfRider = null;
            control.energizeRequested = false;
        } else {
            control.energizeRequested = true;
            control.selfDeadline = -1;
            control.selfRider = null;
        }
        control.lastFault = null;
        return Optional.empty();
    }

    /**
     * Aborts the installation's operation if it has not committed; a cancelled sequence still costs its heat and
     * cooldown.
     *
     * @param ship the ship
     * @param core the installation's core
     * @param tick the server tick now
     * @return why not, if refused
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public Optional<TransportFaultCode> abort(ShipHandle ship, ComponentKey core, long tick) {
        Control control = control(ship.ship(), core);
        if (control.stage == null) {
            return Optional.empty();
        }
        if (!control.stage.isBeforeCommit()) {
            return refuse(control, TransportFaultCode.OPERATION_IN_PROGRESS);
        }
        cancel(ship.ship(), core, control, null, tick);
        control.stage = control.sourcePad == null ? null : TransportStage.TARGETING;
        return Optional.empty();
    }

    /**
     * The raised shield region an installation's chosen beam would cross, which a transport window could open (plan
     * section 12.3, D-07): from its source pad to its chosen pad or landing site, at this tick's frames.
     *
     * @param ship the installation's ship
     * @param core its core
     * @return the region in the way, empty when nothing is chosen, no evaluator is wired, or the path is clear
     */
    public Optional<ShieldPathEvaluator.Blocking> windowNeeded(ShipHandle ship, ComponentKey core) {
        Optional<ChosenLeg> leg = chosenLeg(ship, core);
        return leg.flatMap(chosen -> ports.shields().orElseThrow().blockingRegion(ship, chosen.from(),
                chosen.destination(), chosen.to()));
    }

    /**
     * The shield faces an installation's chosen beam crosses and whether each is open, for the hologram's shield-path
     * line (plan section 6.5): the server's verdict at this tick's frames and windows.
     *
     * @param ship the installation's ship
     * @param core its core
     * @param tick the tick now
     * @return the faces; {@link ShieldPathEvaluator.Verdict#NONE} when nothing is chosen, no evaluator is wired, or
     *     the beam stays within one ship
     */
    public ShieldPathEvaluator.Verdict pathOf(ShipHandle ship, ComponentKey core, long tick) {
        return chosenLeg(ship, core).map(chosen -> ports.shields().orElseThrow().verdict(ship, chosen.from(),
                chosen.destination(), chosen.to(), tick)).orElse(ShieldPathEvaluator.Verdict.NONE);
    }

    private record ChosenLeg(WorldPoint from, ShipHandle destination, WorldPoint to) {
    }

    /** The chosen source pad's slot and the chosen pad's or site's, world space, at this tick's frames. */
    private Optional<ChosenLeg> chosenLeg(ShipHandle ship, ComponentKey core) {
        Control control = control(ship.ship(), core);
        if (ports.shields().isEmpty() || control.destinationShip == null) {
            return Optional.empty();
        }
        Optional<ComponentRecord> source = padOn(ship.ship(), control.sourcePad);
        Optional<ShipHandle> destination = destinationHandle(ship, control);
        if (source.isEmpty() || destination.isEmpty()) {
            return Optional.empty();
        }
        ModelPoint end;
        if (control.destinationSite != null) {
            end = slot(Landing.site(control.destinationSite));
        } else {
            Optional<ComponentRecord> pad = padOn(control.destinationShip, control.destinationPad);
            if (pad.isEmpty()) {
                return Optional.empty();
            }
            end = slot(pad.orElseThrow());
        }
        ShipResult<ShipFrame> from = ports.state().frameOf(ship);
        ShipResult<ShipFrame> to = ports.state().frameOf(destination.orElseThrow());
        if (!from.isAvailable() || !to.isAvailable()) {
            return Optional.empty();
        }
        return Optional.of(new ChosenLeg(from.orElseThrow().toWorld(slot(source.get())), destination.orElseThrow(),
                to.orElseThrow().toWorld(end)));
    }

    /**
     * @param home the home ship
     * @param holder a paired crew member
     * @return whether a recall of theirs is under way on her, before its commit or in its sequence
     */
    public boolean recalling(ShipKey home, UUID holder) {
        Map<ComponentKey, Control> controls = ships.get(Objects.requireNonNull(home, "home"));
        return controls != null && controls.values().stream().anyMatch(control -> control.recall != null
                && control.recall.holder().equals(holder) && control.stage != null);
    }

    /**
     * The holder cancels their own recall on their home ship (plan section 9.4's CANCEL), while it has not yet passed
     * its commit; a sequence already energized aborts as any other does, before anyone moves.
     *
     * @param home the home ship
     * @param holder the holder
     * @param tick the server tick now
     * @return whether a recall of theirs was cancelled
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public boolean cancelRecall(ShipKey home, UUID holder, long tick) {
        Map<ComponentKey, Control> controls = ships.get(Objects.requireNonNull(home, "home"));
        if (controls == null) {
            return false;
        }
        for (Map.Entry<ComponentKey, Control> entry : controls.entrySet()) {
            Control control = entry.getValue();
            if (control.recall == null || !control.recall.holder().equals(holder) || control.stage == null
                    || !control.stage.isBeforeCommit()) {
                continue;
            }
            if (control.inSequence()) {
                cancel(home, entry.getKey(), control, TransportFaultCode.CONSENT_REVOKED, tick);
            }
            endRecall(control, TransportFaultCode.CONSENT_REVOKED);
            return true;
        }
        return false;
    }

    /**
     * Stands an installation by (it draws nothing and refuses to lock) or brings it back.
     *
     * @param ship the ship
     * @param core the installation's core
     * @param standby whether it should stand by
     * @param tick the server tick now
     * @return why not, if refused
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public Optional<TransportFaultCode> setStandby(ShipHandle ship, ComponentKey core, boolean standby, long tick) {
        if (system.installationOf(ship.ship(), core).isEmpty()) {
            return Optional.of(TransportFaultCode.CORE_OFFLINE);
        }
        Control control = control(ship.ship(), core);
        if (standby && control.inSequence()) {
            return refuse(control, TransportFaultCode.OPERATION_IN_PROGRESS);
        }
        control.standby = standby;
        if (standby && control.stage != null) {
            cancel(ship.ship(), core, control, null, tick);
            control.stage = control.sourcePad == null ? null : TransportStage.TARGETING;
        }
        return Optional.empty();
    }

    // ------------------------------------------------------------------------------------------------ the tick

    /**
     * P3: every core asks for the watts its operation's state needs.
     *
     * @param ship the incarnation
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public void declareDemand(ShipHandle ship) {
        Map<ComponentKey, Control> controls = ships.getOrDefault(ship.ship(), Map.of());
        system.declareDemand(ship, core -> demandState(controls.get(core)));
    }

    /**
     * P6: reads what was served, then advances every operation of the ship by one tick.
     *
     * @param ship the incarnation
     * @param tick the server tick now
     */
    @CalledIn(TickPhase.P6_SOLVE_SYSTEMS)
    public void step(ShipHandle ship, long tick) {
        if (tick != stationTick) {
            // Once a tick, on the pipeline's own clock: the stations' site scans advance within their budget.
            stationTick = tick;
            stationSites.tick(tick);
        }
        if (beacons != null) {
            beacons.stepShip(ship.ship(), key -> system.beaconServed(ship.ship(), key));
        }
        lastTick = tick;
        system.step(ship.ship());
        Map<ComponentKey, Control> controls = ships.get(ship.ship());
        if (controls == null) {
            return;
        }
        List<ComponentKey> cores = new ArrayList<>(controls.keySet());
        for (ComponentKey core : cores) {
            Control control = controls.get(core);
            Optional<TransporterSystem.InstallationView> view = system.installationOf(ship.ship(), core);
            if (view.isEmpty()) {
                // The core is gone: an operation before its commit is cancelled; after it, it has nothing left to do.
                if (control.stage != null && control.stage.isBeforeCommit()) {
                    cancel(ship.ship(), core, control, TransportFaultCode.CORE_DAMAGED, tick);
                } else if (control.operation != null) {
                    settle(control, TransportJournalEntry.Outcome.COMPLETED, tick);
                }
                controls.remove(core);
                continue;
            }
            stepOne(ship, view.orElseThrow(), control, tick);
        }
        if (controls.isEmpty()) {
            ships.remove(ship.ship());
        }
    }

    /**
     * P7: for every operation at its commit tick, re-validates each passenger, the landings, the range and the shield
     * path, and holds the plan {@link #commit} carries out. Nothing is moved here.
     *
     * @param ship the incarnation
     * @param tick the server tick now
     */
    @CalledIn(TickPhase.P7_RESOLVE_INTERACTIONS)
    public void resolve(ShipHandle ship, long tick) {
        Map<ComponentKey, Control> controls = ships.get(ship.ship());
        if (controls == null) {
            return;
        }
        for (Map.Entry<ComponentKey, Control> entry : controls.entrySet()) {
            Control control = entry.getValue();
            if (control.stage != TransportStage.COMMIT || control.plan != null) {
                continue;
            }
            Optional<TransporterSystem.InstallationView> view = system.installationOf(ship.ship(), entry.getKey());
            if (view.isEmpty()) {
                continue;
            }
            control.plan = plan(ship, view.orElseThrow().installation(), control, tick);
        }
    }

    /**
     * P8: carries out every plan {@link #resolve} held, moving each passenger at most once.
     *
     * @param ship the incarnation
     * @param tick the server tick now
     */
    @CalledIn(TickPhase.P8_COMMIT)
    public void commit(ShipHandle ship, long tick) {
        Map<ComponentKey, Control> controls = ships.get(ship.ship());
        if (controls == null) {
            return;
        }
        for (Control control : controls.values()) {
            RelocationPlan plan = control.plan;
            if (plan == null || control.committed) {
                continue;
            }
            control.committed = true;
            List<UUID> moved = new ArrayList<>();
            for (ActorMove move : plan.moves()) {
                Marker marker = new Marker(plan.operation(), move.actor());
                if (!commitMarkers.add(marker)) {
                    continue;
                }
                faultHook.accept(TransportFaultPoint.BEFORE_RELOCATE);
                try {
                    ports.actors().relocate(move);
                } catch (RuntimeException failure) {
                    control.lastFault = TransportFaultCode.RELOCATION_FAILED;
                    control.legs.remove(move.actor());
                    continue;
                }
                faultHook.accept(TransportFaultPoint.AFTER_RELOCATE_BEFORE_COMMITTED);
                ports.journal().append(new TransportJournalEntry.Committed(plan.operation(), move.actor(), tick));
                faultHook.accept(TransportFaultPoint.AFTER_COMMITTED);
                control.transports++;
                moved.add(move.actor());
                Involuntary config = involuntary;
                if (control.abduction != null && config != null) {
                    if (control.abduction.toBrig()) {
                        Abduction abduction = control.abduction;
                        system.installationOf(ship.ship(), control.core).flatMap(view -> view.installation().brigs()
                                .stream().filter(record -> record.key().equals(abduction.brig)).findFirst())
                                .ifPresent(brig -> config.brigs().detain(ship, brig, move.actor(), tick));
                    }
                    config.warnings().ended(move.actor(), true);
                }
            }
            if (!moved.isEmpty()) {
                cycle.committed(plan.operation(), moved, tick);
            }
        }
        for (Control control : controls.values()) {
            holdDestination(ship, control, tick);
        }
    }

    /**
     * Renews, or lets go, an installation's hold on its destination (plan section 7): held from LOCKED until the
     * operation's end while the destination is another ship. The anchor is the destination slot where it was last
     * seen, so a hold outlives the moment the ship would have unloaded.
     */
    private void holdDestination(ShipHandle ship, Control control, long tick) {
        TransportLoadHold.Key key = new TransportLoadHold.Key(ship.ship(), control.core);
        boolean wanted = control.stage != null && control.stage.ordinal() >= TransportStage.LOCKED.ordinal()
                && control.stage.ordinal() <= TransportStage.COMPLETING.ordinal() && control.destinationShip != null
                && !control.destinationShip.equals(ship.ship());
        if (!wanted) {
            if (control.holdAnchor != null) {
                loadHold.release(key);
                control.holdAnchor = null;
                control.holdDimension = null;
                control.held = false;
            }
            return;
        }
        Optional<ShipHandle> destination = destinationHandle(ship, control);
        if (destination.isPresent()) {
            ShipResult<ShipFrame> frame = ports.state().frameOf(destination.get());
            Optional<ModelPoint> slot = control.destinationSite != null
                    ? Optional.of(slot(Landing.site(control.destinationSite)))
                    : padOn(control.destinationShip, control.destinationPad).map(TransportOperations::slot);
            if (frame.isAvailable() && slot.isPresent()) {
                control.holdDimension = frame.orElseThrow().dimension();
                control.holdAnchor = frame.orElseThrow().toWorld(slot.get());
            }
        }
        if (control.holdAnchor != null) {
            control.held = loadHold.holdLoaded(key, control.holdDimension, control.holdAnchor,
                    tick + TransportLoadHold.RENEW_TICKS);
        }
    }

    /**
     * @param ship an installation's ship
     * @param core its core
     * @return whether its destination is held loaded now (plan section 7), for the inspector
     */
    public boolean destinationHeld(ShipKey ship, ComponentKey core) {
        Control control = ships.getOrDefault(ship, Map.of()).get(core);
        return control != null && control.held;
    }

    // --------------------------------------------------------------------------------------------- read views

    /**
     * @param ship the ship
     * @return every installation's operation view, in core key order, its countdowns (cooldown, the sequence's
     *     tick, the self-energize countdown) counted from the last tick this ran
     */
    public List<OperationView> viewsOf(ShipKey ship) {
        List<OperationView> views = new ArrayList<>();
        Map<ComponentKey, Control> controls = ships.getOrDefault(ship, Map.of());
        for (TransporterSystem.InstallationView installation : system.installationsOf(ship)) {
            ComponentKey core = installation.installation().core().key();
            views.add(viewOf(ship, core, controls.get(core), lastTick));
        }
        return List.copyOf(views);
    }

    /**
     * @param ship the ship
     * @param core an installation's core
     * @param tick the server tick now, for the countdowns
     * @return its operation view, empty when no installation has that core
     */
    public Optional<OperationView> viewOf(ShipKey ship, ComponentKey core, long tick) {
        if (system.installationOf(ship, core).isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(viewOf(ship, core, ships.getOrDefault(ship, Map.of()).get(core), tick));
    }

    /** @return the installations, for the inspector and the console */
    public TransporterSystem installations() {
        return system;
    }

    /** @return the ports, for a console that lists target ships */
    public Ports ports() {
        return ports;
    }

    /**
     * Drops a retired ship. An operation not yet committed is settled as cancelled, so the journal holds nothing
     * unsettled for it.
     *
     * @param ship the ship
     * @param tick the server tick now
     */
    public void forget(ShipKey ship, long tick) {
        Map<ComponentKey, Control> controls = ships.remove(ship);
        if (controls != null) {
            for (Control control : controls.values()) {
                if (control.holdAnchor != null) {
                    loadHold.release(new TransportLoadHold.Key(ship, control.core));
                }
                if (control.operation != null && control.stage != null && !control.stage.isTerminal()) {
                    settle(control, control.stage.isBeforeCommit() ? TransportJournalEntry.Outcome.CANCELLED
                            : TransportJournalEntry.Outcome.COMPLETED, tick);
                }
            }
        }
        system.forget(ship);
    }

    // -------------------------------------------------------------------------------------------- the machine

    private void stepOne(ShipHandle ship, TransporterSystem.InstallationView view, Control control, long tick) {
        if (control.station != null && control.station.beacon() == null) {
            // Chosen, a station is held built and resident, and its sites catalogued (cause TRANSPORT_DESTINATION).
            stations.demand(control.station.station(), STATION_HOLD_TICKS);
            stationSites.request(control.station.station(), tick);
        }
        TransporterInstallations.Installation installation = view.installation();
        ComponentKey core = installation.core().key();
        if (control.stage == TransportStage.TARGETING && control.sourcePad == null && control.recall == null
                && control.abduction == null) {
            // A recall ended: the installation is idle again, with nothing chosen.
            control.stage = null;
            control.destinationPad = null;
            control.destinationShip = null;
        }
        if (control.stage == null || control.standby) {
            return;
        }
        if (control.recall != null && !control.inSequence() && tick - control.recall.since() > RECALL_WAIT_TICKS) {
            endRecall(control, TransportFaultCode.LOCK_TOO_WEAK);
            return;
        }
        if (control.abduction != null && !control.inSequence()) {
            // Before the warning: the gates hold while the installation charges, or the attempt ends.
            Optional<TransportFaultCode> lapsed = tick - control.abduction.since > RECALL_WAIT_TICKS
                    ? Optional.of(TransportFaultCode.LOCK_TOO_WEAK)
                    : abductionFault(ship, installation, control.abduction, tick);
            if (lapsed.isPresent()) {
                endAbduction(control, lapsed.orElseThrow());
                return;
            }
        }
        if (control.stage.isBeforeCommit() && !control.inSequence()) {
            control.quality = quality(ship, installation, control);
            control.requiredEnergy = requiredEnergy(ship, installation, control);
            if (control.stage == TransportStage.LOCKED && control.capacitor < control.requiredEnergy
                    && view.state() == TransporterSystem.InstallationState.IDLE) {
                control.capacitor = Math.min(control.requiredEnergy,
                        control.capacitor + (long) Math.floor(view.coreServed()));
            }
            fireSelfEnergize(ship, installation, control, tick);
        }
        if (control.inSequence()) {
            if (control.stage.isBeforeCommit()) {
                Optional<TransportFaultCode> broken = sequenceFault(ship, view, control, tick);
                if (broken.isPresent()) {
                    cancel(ship.ship(), core, control, broken.orElseThrow(), tick);
                    control.stage = TransportStage.TARGETING;
                    return;
                }
            }
            if (!control.acknowledged && ports.journal().durable(control.operation)) {
                control.acknowledged = true;
                faultHook.accept(TransportFaultPoint.AFTER_INTENT_ACK);
            }
        }
        int sequenceTick = control.inSequence() ? (int) Math.min(Integer.MAX_VALUE, tick - control.sequenceStart)
                : 0;
        TransportSequence.Inputs inputs = new TransportSequence.Inputs(LockQualityMath.band(control.quality),
                control.capacitor >= control.requiredEnergy && control.requiredEnergy > 0,
                control.energizeRequested, control.acknowledged, emergency(control));
        TransportSequence.Step step = TransportSequence.next(control.stage, sequenceTick,
                control.profile != null ? control.profile : profile, inputs);
        if (step instanceof TransportSequence.Step.Abort abort) {
            cancel(ship.ship(), core, control, abort.fault(), tick);
            control.stage = TransportStage.TARGETING;
            return;
        }
        if (!(step instanceof TransportSequence.Step.Advance advance)) {
            return;
        }
        TransportStage next = advance.next();
        if (next == TransportStage.ENERGIZING) {
            control.energizeRequested = false;
            ActorKey rider = control.selfRider;
            control.selfRider = null;
            if (rider != null && pad(installation, control.sourcePad)
                    .filter(pad -> operatorOn(ship, pad, rider)).isEmpty()) {
                // A self-energize waited for the capacitor and its operator has left the pad since: nobody else is
                // sent in their place.
                control.lastFault = TransportFaultCode.ACTOR_INTERRUPTED;
                return;
            }
            Optional<TransportFaultCode> refused = begin(ship, view, control, tick);
            if (refused.isPresent()) {
                control.lastFault = refused.orElseThrow();
                return;
            }
        }
        if (next == TransportStage.MATERIALIZING && control.plan != null && control.plan.moves().isEmpty()) {
            // P7 found the beam blocked, the target gone or out of range, or nobody left to send: nobody moved, and
            // the operation ends as an abort at its commit, with its cooldown.
            cancelAfterResolve(ship.ship(), installation, control, tick);
            return;
        }
        if (next == TransportStage.COMPLETED) {
            finish(ship.ship(), installation, control, tick);
            return;
        }
        control.stage = next;
    }

    /** At ENERGIZE: the passengers, their landings, range and path, the intent, the energy spent. */
    private Optional<TransportFaultCode> begin(ShipHandle ship, TransporterSystem.InstallationView view,
            Control control, long tick) {
        Optional<TransportFaultCode> ready = readiness(ship.ship(), control, tick);
        if (ready.isPresent()) {
            return ready;
        }
        TransporterInstallations.Installation installation = view.installation();
        if (control.recall != null) {
            return beginRecall(ship, installation, control, tick);
        }
        if (control.abduction != null) {
            return beginAbduction(ship, installation, control, tick);
        }
        if (control.deployment) {
            return beginDeployment(ship, installation, control, tick);
        }
        if (control.beacon != null && !installation.hasBuffer()) {
            // Plan section 5.5: a beacon transport is an advanced operation; its buffer may be gone since the choice.
            return Optional.of(TransportFaultCode.BUFFER_REQUIRED);
        }
        if (control.station != null) {
            return beginStation(ship, installation, control, tick);
        }
        if (control.beacon != null) {
            // A ship's beacon is landed on as one of her sites; it must still transmit (BEACON_OFFLINE).
            Optional<TransportFaultCode> offline = beaconFault(control.beacon);
            if (offline.isPresent()) {
                return offline;
            }
        }
        Optional<ShipHandle> destinationShip = destinationHandle(ship, control);
        if (destinationShip.isEmpty()) {
            return Optional.of(TransportFaultCode.TARGET_NOT_READY);
        }
        Optional<ComponentRecord> source = pad(installation, control.sourcePad);
        boolean toSite = control.destinationSite != null;
        Optional<ComponentRecord> destination = toSite ? Optional.empty()
                : padOn(control.destinationShip, control.destinationPad);
        if (source.isEmpty() || !toSite && destination.isEmpty()) {
            return Optional.of(TransportFaultCode.STALE_OPERATION);
        }
        if (hostile(ship.ship(), control.destinationShip) && (!toSite
                || !boarding.allows(ship.ship(), control.destinationShip)
                || !boarding.disclosed(ship.ship(), control.destinationShip, control.destinationSite))) {
            // A ship that turned hostile since she was chosen, or rules that changed: a pad is never a boarding
            // landing, and a site only while the rules and the room allow it.
            return Optional.of(TransportFaultCode.NOT_AUTHORIZED);
        }
        if (hostile(ship.ship(), control.destinationShip)) {
            Optional<TransportFaultCode> forbidden = boarding.forbidden(ship.ship(), control.destinationShip,
                    control.destinationSite);
            if (forbidden.isPresent()) {
                return forbidden;
            }
        }
        // The group: the chosen source pad first, then every other pad of the installation with one passenger on it.
        List<ComponentRecord> sourcePads = new ArrayList<>();
        sourcePads.add(source.orElseThrow());
        for (ComponentRecord other : installation.padsInService()) {
            if (!other.key().equals(source.orElseThrow().key())) {
                sourcePads.add(other);
            }
        }
        Map<ComponentKey, TransportPassengerPort.Passenger> riders = new LinkedHashMap<>();
        for (ComponentRecord pad : sourcePads) {
            if (riders.size() >= installation.tuning().pads()) {
                break;
            }
            if (control.destinationShip.equals(ship.ship()) && destination.isPresent()
                    && pad.key().equals(destination.orElseThrow().key())) {
                continue;
            }
            List<TransportPassengerPort.Passenger> aboard = ports.passengers().standingOn(ship,
                    pad.placement().cell());
            if (aboard.size() > 1) {
                return Optional.of(TransportFaultCode.PAD_OBSTRUCTED);
            }
            if (aboard.size() == 1) {
                riders.put(pad.key(), aboard.get(0));
            }
        }
        if (!riders.containsKey(source.orElseThrow().key())) {
            return Optional.of(TransportFaultCode.NO_PASSENGER);
        }
        if (toSite) {
            // A landing site has one slot: the passenger on the chosen pad goes, anyone on another pad stays.
            riders.keySet().retainAll(java.util.Set.of(source.orElseThrow().key()));
        }
        if (riders.size() > 1 && !installation.hasBuffer()) {
            return Optional.of(TransportFaultCode.BUFFER_REQUIRED);
        }
        // The landings: the chosen site, or the chosen destination pad and then the destination ship's next free pads.
        Landing chosen = toSite ? Landing.site(control.destinationSite) : Landing.of(destination.orElseThrow());
        Optional<TransportFaultCode> first = landingFault(destinationShip.orElseThrow(), chosen,
                control.destinationShip);
        if (first.isPresent()) {
            return first;
        }
        List<Landing> landings = new ArrayList<>();
        landings.add(chosen);
        for (ComponentRecord pad : toSite ? List.<ComponentRecord>of() : system.padsOf(control.destinationShip)) {
            if (landings.size() >= riders.size()) {
                break;
            }
            boolean used = landings.stream().anyMatch(landing -> pad.key().equals(landing.pad()))
                    || control.destinationShip.equals(ship.ship()) && riders.containsKey(pad.key());
            if (!used && landingFault(destinationShip.orElseThrow(), pad).isEmpty()) {
                landings.add(Landing.of(pad));
            }
        }
        if (landings.size() < riders.size()) {
            return Optional.of(TransportFaultCode.NO_PAD_FREE);
        }
        Map<ComponentKey, ComponentRecord> sourcesByKey = new LinkedHashMap<>();
        for (ComponentRecord pad : sourcePads) {
            sourcesByKey.put(pad.key(), pad);
        }
        List<Leg> legs = new ArrayList<>();
        int index = 0;
        for (Map.Entry<ComponentKey, TransportPassengerPort.Passenger> rider : riders.entrySet()) {
            legs.add(new Leg(rider.getValue().actor(), sourcesByKey.get(rider.getKey()), landings.get(index++),
                    rider.getValue().yawDegrees(), null));
        }
        for (Leg leg : legs) {
            Optional<TransportFaultCode> vacuum = vacuumFault(control, control.destinationShip,
                    floorOf(leg.destination(), control.destinationShip), List.of(leg.actor()));
            if (vacuum.isPresent()) {
                return vacuum;
            }
        }
        Optional<TransportFaultCode> reach = reachFault(ship, destinationShip.orElseThrow(), installation, legs, tick);
        if (reach.isPresent()) {
            return reach;
        }
        return startSequence(ship, installation, control, legs, TransportOperationKind.VOLUNTARY, tick);
    }

    /** A recall at ENERGIZE: the holder where they are now, the reserved pad, range and path again. */
    private Optional<TransportFaultCode> beginRecall(ShipHandle home,
            TransporterInstallations.Installation installation, Control control, long tick) {
        Optional<TransportPassengerPort.Presence> presence = ports.passengers().locate(control.recall.holder());
        if (presence.isEmpty()) {
            endRecall(control, TransportFaultCode.ACTOR_DISCONNECTED);
            return Optional.of(TransportFaultCode.ACTOR_DISCONNECTED);
        }
        Optional<ComponentRecord> pad = padOn(home.ship(), control.destinationPad);
        Optional<TransportFaultCode> fault = pad.isEmpty() ? Optional.of(TransportFaultCode.NO_PAD_FREE)
                : landingFault(home, pad.orElseThrow());
        if (fault.isEmpty()) {
            fault = recallReach(home, installation, presence.orElseThrow(), pad.orElseThrow(), emergency(control),
                    tick);
        }
        if (fault.isPresent()) {
            endRecall(control, fault.orElseThrow());
            return fault;
        }
        TransportPassengerPort.Presence holder = presence.orElseThrow();
        Leg leg = new Leg(holder.actor(), null, Landing.of(pad.orElseThrow()), holder.yawDegrees(),
                new TransportAnchor.World(holder.dimension(), holder.feet()));
        if (emergency(control)) {
            // Plan section 4.5: an emergency extraction runs the EMERGENCY profile, and is heard energizing.
            control.profile = TransportTimingProfile.EMERGENCY;
            emergencyCue.accept(holder.actor(), home.ship());
        }
        return startSequence(home, installation, control, List.of(leg), control.recall.kind(), tick);
    }

    /** Whether an installation's recall is an emergency extraction, which may energize on an unstable lock (D-14). */
    private static boolean emergency(Control control) {
        return control.recall != null && control.recall.kind() == TransportOperationKind.EMERGENCY_RECALL;
    }

    /** An involuntary transport at ENERGIZE: every gate again, then the warning and the sequence. */
    private Optional<TransportFaultCode> beginAbduction(ShipHandle ship,
            TransporterInstallations.Installation installation, Control control, long tick) {
        Abduction abduction = control.abduction;
        Optional<TransportFaultCode> fault = abductionFault(ship, installation, abduction, tick);
        Optional<TransportPassengerPort.Presence> presence = ports.passengers().locate(abduction.target());
        if (fault.isEmpty() && presence.isEmpty()) {
            fault = Optional.of(TransportFaultCode.ACTOR_DISCONNECTED);
        }
        if (fault.isPresent()) {
            endAbduction(control, fault.orElseThrow());
            return fault;
        }
        TransportPassengerPort.Presence person = presence.orElseThrow();
        Leg leg;
        if (abduction.toBrig()) {
            ComponentRecord brig = installation.brigs().stream().filter(record -> record.key().equals(abduction.brig))
                    .findFirst().orElseThrow();
            leg = new Leg(person.actor(), null, Landing.of(brig), person.yawDegrees(),
                    new TransportAnchor.World(person.dimension(), person.feet()));
        } else {
            leg = new Leg(person.actor(), null, null, person.yawDegrees(),
                    new TransportAnchor.World(person.dimension(), person.feet()),
                    new TransportAnchor.World(abduction.dimension, abduction.exterior));
        }
        Optional<TransportFaultCode> started = startSequence(ship, installation, control, List.of(leg),
                TransportOperationKind.INVOLUNTARY, tick);
        Involuntary config = involuntary;
        if (started.isEmpty() && config != null) {
            config.warnings().warn(abduction.target(), abduction.targetShip(), ship.ship(),
                    (control.profile != null ? control.profile : profile).commitTick(), tick);
        }
        return started;
    }

    /** Ends a recall that never reached its sequence: the installation goes back to idle. */
    private void endRecall(Control control, TransportFaultCode fault) {
        control.recall = null;
        control.energizeRequested = false;
        control.capacitor = 0;
        control.stage = TransportStage.TARGETING;
        control.lastFault = fault;
    }

    /** The intent, the energy spent, the sequence begun: shared by every kind of operation. */
    private Optional<TransportFaultCode> startSequence(ShipHandle ship,
            TransporterInstallations.Installation installation, Control control, List<Leg> legs,
            TransportOperationKind kind, long tick) {
        if (!requestLimits.admitOperation(ship.ship(), installation.core().key(), tick)) {
            // Plan section 4.5: one new operation an installation every 10 ticks; nothing is journalled.
            return Optional.of(TransportFaultCode.RATE_LIMITED);
        }
        control.operation = new TransportOperationId(UUID.randomUUID(), ports.journal().serverEpoch());
        control.legs.clear();
        List<TransportJournalEntry.PlannedMove> planned = new ArrayList<>();
        for (Leg leg : legs) {
            control.legs.put(leg.actor(), leg);
            planned.add(new TransportJournalEntry.PlannedMove(leg.actor(), leg.from(ship.ship()),
                    leg.to(control.destinationShip)));
        }
        control.spentEnergy = control.capacitor;
        control.capacitor = 0;
        control.sequenceStart = tick;
        control.acknowledged = false;
        control.committed = false;
        control.plan = null;
        control.selfDeadline = -1;
        control.selfRider = null;
        control.lastFault = null;
        ports.journal().append(new TransportJournalEntry.Intent(control.operation, kind,
                installation.core().key(), planned, tick));
        List<TransportCycleListener.Leg> cycleLegs = new ArrayList<>();
        for (Leg leg : legs) {
            cycleLegs.add(new TransportCycleListener.Leg(leg.actor(), leg.from(ship.ship()),
                    leg.to(control.destinationShip)));
        }
        cycle.started(control.operation, cycleLegs, tick, kind,
                (control.profile != null ? control.profile : profile).commitTick());
        faultHook.accept(TransportFaultPoint.BEFORE_INTENT_ACK);
        return Optional.empty();
    }

    /** Range, the buffer rule and the shield path for every leg, at this tick's frames. */
    private Optional<TransportFaultCode> reachFault(ShipHandle source, ShipHandle destination,
            TransporterInstallations.Installation installation, List<Leg> legs, long tick) {
        ShipResult<ShipFrame> from = ports.state().frameOf(source);
        ShipResult<ShipFrame> to = ports.state().frameOf(destination);
        if (!from.isAvailable() || !to.isAvailable()) {
            return Optional.of(TransportFaultCode.TARGET_NOT_READY);
        }
        if (!from.orElseThrow().dimension().equals(to.orElseThrow().dimension())) {
            return Optional.of(TransportFaultCode.TARGET_NOT_READY);
        }
        double range = LockQualityMath.effectiveRange(installation.tuning().rangeMetres(), installation.hasBuffer());
        for (Leg leg : legs) {
            if (leg.source() == null) {
                continue;
            }
            WorldPoint start = from.orElseThrow().toWorld(slot(leg.source()));
            WorldPoint end = to.orElseThrow().toWorld(slot(leg.destination()));
            double distance = distance(start, end);
            if (distance > range) {
                return Optional.of(TransportFaultCode.OUT_OF_RANGE);
            }
            if (distance > BUFFER_RANGE_SHARE * installation.tuning().rangeMetres() && !installation.hasBuffer()) {
                return Optional.of(TransportFaultCode.BUFFER_REQUIRED);
            }
            if (system.inhibited(source.ship(), slot(leg.source()), true)) {
                // The source pad's own room is in LOCKDOWN (plan section 5.8): no departure, the crew's own included.
                return Optional.of(TransportFaultCode.INHIBITED_SOURCE);
            }
            if (system.inhibited(destination.ship(), slot(leg.destination()),
                    !hostile(source.ship(), destination.ship()))) {
                return Optional.of(TransportFaultCode.INHIBITED_DESTINATION);
            }
            if (ports.shields().isPresent()) {
                Optional<TransportFaultCode> blocked = ports.shields().orElseThrow().blocked(source, start,
                        destination, end, tick);
                if (blocked.isPresent()) {
                    return blocked;
                }
            }
        }
        return Optional.empty();
    }

    /** What may stop an operation between ENERGIZE and its commit. */
    private Optional<TransportFaultCode> sequenceFault(ShipHandle ship, TransporterSystem.InstallationView view,
            Control control, long tick) {
        if (!TransporterInstallations.inService(view.installation().core())) {
            return Optional.of(TransportFaultCode.CORE_DAMAGED);
        }
        if (view.state() != TransporterSystem.InstallationState.IDLE) {
            return Optional.of(TransportFaultCode.POWER_INTERRUPTED);
        }
        if (control.abduction != null) {
            // Every counterplay of plan section 11.4 lands here, each tick of the warning: a raised region, an
            // inhibitor, a scrambler, jamming, distance, a lost lock, a depowered core, buffer or brig.
            return abductionFault(ship, view.installation(), control.abduction, tick);
        }
        if (destinationHandle(ship, control).isEmpty()) {
            return Optional.of(TransportFaultCode.TARGET_DESTROYED);
        }
        TransportFaultCode last = null;
        for (Leg leg : List.copyOf(control.legs.values())) {
            if (leg.source() == null) {
                Optional<TransportFaultCode> drifted = recallDrift(leg);
                if (drifted.isPresent()) {
                    control.legs.remove(leg.actor());
                    last = drifted.orElseThrow();
                }
                continue;
            }
            Optional<ComponentRecord> source = pad(view.installation(), leg.source().key());
            boolean padGone = leg.destination().pad() != null
                    && padOn(control.destinationShip, leg.destination().pad())
                            .filter(TransporterInstallations::inService).isEmpty();
            if (source.isEmpty() || !TransporterInstallations.inService(source.orElseThrow()) || padGone) {
                control.legs.remove(leg.actor());
                last = TransportFaultCode.STALE_OPERATION;
                continue;
            }
            Optional<TransportPassengerPort.Passenger> where = ports.passengers().find(leg.actor(), ship);
            if (where.isEmpty()) {
                control.legs.remove(leg.actor());
                last = TransportFaultCode.ACTOR_DISCONNECTED;
            } else if (!standingOn(source.orElseThrow().placement().cell(), where.orElseThrow().feet())) {
                control.legs.remove(leg.actor());
                last = TransportFaultCode.ACTOR_INTERRUPTED;
            }
        }
        if (last != null) {
            control.lastFault = last;
        }
        return control.legs.isEmpty() ? Optional.ofNullable(last) : Optional.empty();
    }

    /** P7's re-validation and the plan; a shield turned into the path, or a target out of range, empties it. */
    private RelocationPlan plan(ShipHandle ship, TransporterInstallations.Installation installation,
            Control control, long tick) {
        if (control.abduction != null) {
            return planAbduction(ship, installation, control, tick);
        }
        if (control.deployment) {
            return planDeployment(ship, installation, control, tick);
        }
        if (control.station != null) {
            return planStation(ship, installation, control, tick);
        }
        if (control.beacon != null && beaconFault(control.beacon).isPresent()) {
            control.lastFault = beaconFault(control.beacon).orElseThrow();
            return new RelocationPlan(control.operation, List.of(), tick);
        }
        Optional<ShipHandle> destination = destinationHandle(ship, control);
        if (destination.isEmpty() || !ports.state().frameOf(destination.orElseThrow()).isAvailable()) {
            control.lastFault = TransportFaultCode.TARGET_NOT_READY;
            return new RelocationPlan(control.operation, List.of(), tick);
        }
        ShipFrame live = ports.state().frameOf(destination.orElseThrow()).orElseThrow();
        List<Leg> legs = List.copyOf(control.legs.values());
        Optional<TransportFaultCode> reach = reachFault(ship, destination.orElseThrow(), installation, legs, tick);
        if (reach.isPresent()) {
            TransportFaultCode fault = reach.orElseThrow();
            control.lastFault = fault == TransportFaultCode.SHIELD_BLOCKED_SOURCE
                    || fault == TransportFaultCode.SHIELD_BLOCKED_DESTINATION
                    || fault == TransportFaultCode.SHIELD_BLOCKED_PATH ? TransportFaultCode.SHIELD_RESTORED : fault;
            return new RelocationPlan(control.operation, List.of(), tick);
        }
        for (Leg leg : legs) {
            // Plan section 7.4: a landing that turned to vacuum since ENERGIZE aborts unless the operator acknowledged
            // vacuum and every passenger wears a sealed suit.
            Optional<TransportFaultCode> vacuum = vacuumFault(control, control.destinationShip,
                    floorOf(leg.destination(), control.destinationShip), List.of(leg.actor()));
            if (vacuum.isPresent()) {
                control.lastFault = vacuum.orElseThrow();
                return new RelocationPlan(control.operation, List.of(), tick);
            }
        }
        var motion = ports.state().kinematicsOf(destination.orElseThrow());
        List<ActorMove> moves = new ArrayList<>();
        for (Leg leg : legs) {
            if (leg.source() == null) {
                Optional<TransportFaultCode> drifted = recallDrift(leg);
                Optional<TransportPassengerPort.Presence> holder = ports.passengers().locate(leg.actor());
                Optional<ComponentRecord> pad = padOn(control.destinationShip, leg.destination().pad());
                if (drifted.isEmpty() && (holder.isEmpty() || pad.isEmpty())) {
                    drifted = Optional.of(TransportFaultCode.ACTOR_DISCONNECTED);
                }
                if (drifted.isEmpty()) {
                    drifted = landingFault(destination.orElseThrow(), pad.orElseThrow());
                }
                if (drifted.isEmpty()) {
                    drifted = recallReach(destination.orElseThrow(), installation, holder.orElseThrow(),
                            pad.orElseThrow(), emergency(control), tick);
                }
                if (drifted.isPresent()) {
                    TransportFaultCode fault = drifted.orElseThrow();
                    control.lastFault = fault == TransportFaultCode.SHIELD_BLOCKED_SOURCE
                            || fault == TransportFaultCode.SHIELD_BLOCKED_DESTINATION
                            || fault == TransportFaultCode.SHIELD_BLOCKED_PATH ? TransportFaultCode.SHIELD_RESTORED
                            : fault;
                    control.legs.remove(leg.actor());
                    continue;
                }
                ModelPoint to = slot(leg.destination());
                WorldPoint feet = live.toWorld(to);
                WorldVector velocity = motion.isAvailable()
                        ? deckVelocity(motion.orElseThrow().linearVelocityMetresPerSecond(),
                                motion.orElseThrow().angularVelocityRadiansPerSecond(), live, feet)
                        : new WorldVector(0, 0, 0);
                TransportPassengerPort.Presence now = holder.orElseThrow();
                moves.add(new ActorMove(leg.actor(), new TransportAnchor.World(now.dimension(), now.feet()),
                        new TransportAnchor.Ship(control.destinationShip, to), feet, velocity, live.dimension(),
                        leg.yaw()));
                continue;
            }
            Optional<TransportPassengerPort.Passenger> where = ports.passengers().find(leg.actor(), ship);
            if (where.isEmpty() || !standingOn(leg.source().placement().cell(), where.orElseThrow().feet())) {
                control.lastFault = where.isEmpty() ? TransportFaultCode.ACTOR_DISCONNECTED
                        : TransportFaultCode.ACTOR_INTERRUPTED;
                control.legs.remove(leg.actor());
                continue;
            }
            Optional<TransportFaultCode> landing = hostile(ship.ship(), control.destinationShip)
                    && (leg.destination().pad() != null || !boarding.allows(ship.ship(), control.destinationShip)
                            || !boarding.disclosed(ship.ship(), control.destinationShip, leg.destination().floor()))
                    ? Optional.of(TransportFaultCode.NOT_AUTHORIZED)
                    : hostile(ship.ship(), control.destinationShip)
                            ? boarding.forbidden(ship.ship(), control.destinationShip, leg.destination().floor())
                                    .or(() -> landingFault(destination.orElseThrow(), leg.destination(),
                                            control.destinationShip))
                            : landingFault(destination.orElseThrow(), leg.destination(), control.destinationShip);
            if (landing.isPresent()) {
                control.lastFault = landing.orElseThrow();
                control.legs.remove(leg.actor());
                continue;
            }
            ModelPoint to = slot(leg.destination());
            WorldPoint feet = live.toWorld(to);
            WorldVector velocity = motion.isAvailable()
                    ? deckVelocity(motion.orElseThrow().linearVelocityMetresPerSecond(),
                            motion.orElseThrow().angularVelocityRadiansPerSecond(), live, feet)
                    : new WorldVector(0, 0, 0);
            moves.add(new ActorMove(leg.actor(), new TransportAnchor.Ship(ship.ship(), where.orElseThrow().feet()),
                    new TransportAnchor.Ship(control.destinationShip, to), feet, velocity, live.dimension(),
                    leg.yaw()));
        }
        return new RelocationPlan(control.operation, moves, tick);
    }

    /** P7 for an involuntary transport: every gate once more, then the one move, to the brig or into open space. */
    private RelocationPlan planAbduction(ShipHandle ship, TransporterInstallations.Installation installation,
            Control control, long tick) {
        Abduction abduction = control.abduction;
        Optional<TransportFaultCode> fault = abductionFault(ship, installation, abduction, tick);
        Optional<TransportPassengerPort.Presence> presence = ports.passengers().locate(abduction.target());
        Leg leg = control.legs.get(abduction.target());
        if (fault.isEmpty() && (presence.isEmpty() || leg == null)) {
            fault = Optional.of(TransportFaultCode.ACTOR_DISCONNECTED);
        }
        if (fault.isPresent()) {
            TransportFaultCode why = fault.orElseThrow();
            control.lastFault = why == TransportFaultCode.SHIELD_BLOCKED_SOURCE
                    || why == TransportFaultCode.SHIELD_BLOCKED_DESTINATION
                    || why == TransportFaultCode.SHIELD_BLOCKED_PATH ? TransportFaultCode.SHIELD_RESTORED : why;
            control.legs.clear();
            return new RelocationPlan(control.operation, List.of(), tick);
        }
        TransportPassengerPort.Presence person = presence.orElseThrow();
        TransportAnchor.World from = new TransportAnchor.World(person.dimension(), person.feet());
        if (abduction.toBrig()) {
            ShipFrame live = ports.state().frameOf(ship).orElseThrow();
            ComponentRecord brig = installation.brigs().stream().filter(record -> record.key().equals(abduction.brig))
                    .findFirst().orElseThrow();
            ModelPoint to = slot(Landing.of(brig));
            WorldPoint feet = live.toWorld(to);
            var motion = ports.state().kinematicsOf(ship);
            WorldVector velocity = motion.isAvailable()
                    ? deckVelocity(motion.orElseThrow().linearVelocityMetresPerSecond(),
                            motion.orElseThrow().angularVelocityRadiansPerSecond(), live, feet)
                    : new WorldVector(0, 0, 0);
            return new RelocationPlan(control.operation, List.of(new ActorMove(abduction.target(), from,
                    new TransportAnchor.Ship(ship.ship(), to), feet, velocity, live.dimension(), leg.yaw())), tick);
        }
        return new RelocationPlan(control.operation, List.of(new ActorMove(abduction.target(), from,
                new TransportAnchor.World(abduction.dimension, abduction.exterior), abduction.exterior,
                new WorldVector(0, 0, 0), abduction.dimension, leg.yaw())), tick);
    }

    /**
     * The destination deck's velocity at a point: {@code v + ω × r}, r from the body's origin.
     *
     * @param linear the ship's linear velocity
     * @param angular her angular velocity
     * @param frame her frame
     * @param at the point
     * @return the deck's velocity there
     */
    static WorldVector deckVelocity(WorldVector linear, WorldVector angular, ShipFrame frame, WorldPoint at) {
        double rx = at.x() - frame.worldAnchor().x();
        double ry = at.y() - frame.worldAnchor().y();
        double rz = at.z() - frame.worldAnchor().z();
        return new WorldVector(linear.x() + angular.y() * rz - angular.z() * ry,
                linear.y() + angular.z() * rx - angular.x() * rz, linear.z() + angular.x() * ry - angular.y() * rx);
    }

    /**
     * The countdown's end (ADR-0152, "The self-energize operator"). The operator may stand on any pad of this
     * installation that is in service: the chosen source pad, or another one, which then becomes the source and the
     * lock is judged again for it. On no pad is {@code NO_PASSENGER}; on the chosen destination pad of a transport
     * within the ship is {@code DESTINATION_OCCUPIED}; a lock the new pad cannot hold says why. The operator is
     * remembered so that {@code begin} sends nobody from the source pad in their place.
     */
    private void fireSelfEnergize(ShipHandle ship, TransporterInstallations.Installation installation,
            Control control, long tick) {
        if (control.selfDeadline < 0 || tick < control.selfDeadline) {
            return;
        }
        control.selfDeadline = -1;
        ActorKey operator = control.selfOperator;
        if (control.recall != null || control.abduction != null) {
            // Neither has a source pad: nobody can stand on one for them.
            control.lastFault = TransportFaultCode.ACTOR_INTERRUPTED;
            return;
        }
        Optional<ComponentRecord> chosen = pad(installation, control.sourcePad);
        if (chosen.isPresent() && operatorOn(ship, chosen.orElseThrow(), operator)) {
            control.selfRider = operator;
            control.energizeRequested = true;
            return;
        }
        Optional<ComponentRecord> theirs = installation.padsInService().stream()
                .filter(pad -> operatorOn(ship, pad, operator)).findFirst();
        if (theirs.isEmpty()) {
            control.lastFault = TransportFaultCode.NO_PASSENGER;
            return;
        }
        ComponentKey padKey = theirs.orElseThrow().key();
        if (control.destinationSite == null && control.station == null && !control.deployment
                && ship.ship().equals(control.destinationShip) && padKey.equals(control.destinationPad)) {
            // They stand where the beam would land.
            control.lastFault = TransportFaultCode.DESTINATION_OCCUPIED;
            return;
        }
        control.sourcePad = padKey;
        control.lastFault = null;
        control.quality = quality(ship, installation, control);
        control.requiredEnergy = requiredEnergy(ship, installation, control);
        if (LockQualityMath.band(control.quality) != LockQualityMath.Band.STABLE) {
            // Judged again for their pad, the lock does not hold: say why rather than wait for it.
            if (control.lastFault == null) {
                control.lastFault = TransportFaultCode.LOCK_TOO_WEAK;
            }
            return;
        }
        control.selfRider = operator;
        control.energizeRequested = true;
    }

    private boolean operatorOn(ShipHandle ship, ComponentRecord pad, ActorKey operator) {
        return ports.passengers().standingOn(ship, pad.placement().cell()).stream()
                .anyMatch(passenger -> ActorKeys.fromUuid(passenger.actor()).equals(operator));
    }

    private void finish(ShipKey ship, TransporterInstallations.Installation installation, Control control,
            long tick) {
        settle(control, TransportJournalEntry.Outcome.COMPLETED, tick);
        coolDown(ship, installation, control, tick);
        control.legs.clear();
        control.abduction = null;
        control.profile = null;
        control.stage = TransportStage.TARGETING;
    }

    /** P7 left nobody to move: the operation ends as an abort, its energy spent. */
    private void cancelAfterResolve(ShipKey ship, TransporterInstallations.Installation installation,
            Control control, long tick) {
        settle(control, TransportJournalEntry.Outcome.CANCELLED, tick);
        coolDown(ship, installation, control, tick);
        control.legs.clear();
        Involuntary config = involuntary;
        if (control.abduction != null && config != null) {
            config.warnings().ended(control.abduction.target(), false);
        }
        control.abduction = null;
        control.profile = null;
        control.stage = TransportStage.TARGETING;
    }

    /** Ends an operation that did not reach its commit: settles its intent and, inside a sequence, its heat. */
    private void cancel(ShipKey ship, ComponentKey core, Control control, TransportFaultCode fault, long tick) {
        TransportStage from = control.stage;
        if (control.operation != null) {
            settle(control, TransportJournalEntry.Outcome.CANCELLED, tick);
            if (from != null && TransportSequence.startsCooldown(from, TransportStage.CANCELLED)) {
                system.installationOf(ship, core).ifPresent(view ->
                        coolDown(ship, view.installation(), control, tick));
            }
        }
        control.energizeRequested = false;
        control.selfDeadline = -1;
        control.selfRider = null;
        control.capacitor = 0;
        control.plan = null;
        control.legs.clear();
        // A recall cancelled before its sequence (an ABORT, STANDBY) is over: settle() clears one that had begun.
        control.recall = null;
        Involuntary config = involuntary;
        if (control.abduction != null && config != null) {
            config.warnings().ended(control.abduction.target(), false);
        }
        control.abduction = null;
        control.profile = null;
        if (fault != null) {
            control.lastFault = fault;
        }
    }

    private void settle(Control control, TransportJournalEntry.Outcome outcome, long tick) {
        if (control.operation == null) {
            return;
        }
        ports.journal().append(new TransportJournalEntry.Settled(control.operation, outcome, tick));
        cycle.ended(control.operation, outcome == TransportJournalEntry.Outcome.COMPLETED, tick);
        TransportOperationId settled = control.operation;
        commitMarkers.removeIf(marker -> marker.operation().equals(settled));
        control.operation = null;
        control.plan = null;
        control.committed = false;
        control.acknowledged = false;
        // Plan section 7.2: the vacuum acknowledgement is for one transport.
        control.vacuumAcknowledged = false;
        control.sequenceStart = -1;
        control.recall = null;
    }

    private void coolDown(ShipKey ship, TransporterInstallations.Installation installation, Control control,
            long tick) {
        TransporterTuning tuning = installation.tuning();
        system.addHeat(ship, installation.core().key(), TransporterPowerHeatMath.heatFor(tuning, control.spentEnergy));
        control.spentEnergy = 0;
        long cooldown = tuning.cooldownTicks();
        if (control.abduction != null) {
            cooldown = Math.max(cooldown, INVOLUNTARY_COOLDOWN_TICKS);
        }
        if (installation.core().operatingState() == ComponentOperatingState.DEGRADED) {
            cooldown = cooldown * 3 / 2;
        }
        control.cooldownUntil = tick + cooldown;
    }

    /** Whether a new transport may begin: standby, heat and cooldown. */
    private Optional<TransportFaultCode> readiness(ShipKey ship, Control control, long tick) {
        if (control.standby) {
            return Optional.of(TransportFaultCode.STANDBY);
        }
        if (control.inSequence()) {
            return Optional.of(TransportFaultCode.OPERATION_IN_PROGRESS);
        }
        if (control.sourcePad == null && control.recall == null && control.abduction == null) {
            return Optional.of(TransportFaultCode.NO_TARGET);
        }
        return installationReadiness(ship, control, tick);
    }

    /** Whether the installation itself may start a transport: IDLE, not tripped, not cooling down. */
    private Optional<TransportFaultCode> installationReadiness(ShipKey ship, Control control, long tick) {
        Optional<TransporterSystem.InstallationView> view = system.installationOf(ship, control.core);
        if (view.isEmpty() || view.orElseThrow().state() != TransporterSystem.InstallationState.IDLE) {
            return Optional.of(TransportFaultCode.CORE_OFFLINE);
        }
        if (view.orElseThrow().tripped()) {
            return Optional.of(TransportFaultCode.OVERHEATED);
        }
        if (tick < control.cooldownUntil) {
            return Optional.of(TransportFaultCode.COOLING_DOWN);
        }
        return Optional.empty();
    }

    private Optional<TransportFaultCode> landingFault(ShipHandle ship, ComponentRecord destination) {
        BlockCell pad = destination.placement().cell();
        if (!TransporterInstallations.inService(destination)) {
            return Optional.of(TransportFaultCode.DESTINATION_UNSAFE);
        }
        if (!ports.passengers().standingOn(ship, pad).isEmpty()) {
            return Optional.of(TransportFaultCode.DESTINATION_OCCUPIED);
        }
        LandingClearance.Verdict verdict = LandingClearance.check(cell -> kindOf(ship, cell),
                new BlockCell(pad.x(), pad.y() + 1, pad.z()));
        return verdict == LandingClearance.Verdict.CLEAR ? Optional.empty()
                : Optional.of(TransportFaultCode.DESTINATION_UNSAFE);
    }

    /** A landing, pad or site: the pad's own checks, or a site's floor, clearance and occupancy, fresh. */
    private Optional<TransportFaultCode> landingFault(ShipHandle ship, Landing landing, ShipKey destinationShip) {
        if (landing.pad() != null) {
            Optional<ComponentRecord> pad = padOn(destinationShip, landing.pad());
            return pad.isEmpty() ? Optional.of(TransportFaultCode.DESTINATION_UNSAFE)
                    : landingFault(ship, pad.orElseThrow());
        }
        return siteFault(ship, landing.floor());
    }

    /** How far a recall's holder may drift from where the sequence found them before it is interrupted, metres. */
    public static final double RECALL_DRIFT_METRES = 2.0;

    /** How long a recall may wait for its lock and charge before it gives up, ticks. */
    public static final long RECALL_WAIT_TICKS = 200;

    /** The energy premium of an emergency extraction (plan section 9.3, PROPOSED). */
    public static final double EMERGENCY_ENERGY_FACTOR = 1.5;

    /** How fast a ship may turn before a site on her reads AMBER, radians a second (plan section 7.2). */
    public static final double SITE_ROTATION_LIMIT = 0.3;

    /** The share of the reach beyond which a site reads AMBER, at the edge of range. */
    public static final double SITE_EDGE_SHARE = 0.9;

    /**
     * One landing site's state for an installation, from published state and this tick's frames (plan section 7.3,
     * step 5). It reads no hull: one sample of three cells, one shield path and two frames a site.
     *
     * @param colour its colour
     * @param reasons why it is not GREEN
     */
    public record SiteVerdict(LandingMarkerColour colour, java.util.Set<LandingMarkerReason> reasons) {

        public SiteVerdict {
            Objects.requireNonNull(colour, "colour");
            reasons = java.util.Set.copyOf(reasons);
        }
    }

    /**
     * Evaluates landing sites for an installation (plan section 7.2): RED when known to be blocked, AMBER when it
     * would pass but at the edge of range or on a turning ship, GREY when the installation cannot beam or the site is
     * out of reach, else GREEN. The commit checks every one of these again.
     *
     * @param ship the installation's ship
     * @param core its core
     * @param destinationShip the ship the sites are on
     * @param floors each site's floor cell, in that ship's model space
     * @param vacuum which of them are in a room open to vacuum
     * @param tick the server tick now
     * @return one verdict a site, in order
     */
    public List<SiteVerdict> evaluateSites(ShipHandle ship, ComponentKey core, ShipKey destinationShip,
            List<BlockCell> floors, java.util.function.Predicate<BlockCell> vacuum, long tick) {
        List<SiteVerdict> verdicts = new ArrayList<>();
        Optional<TransporterSystem.InstallationView> view = system.installationOf(ship.ship(), core);
        Control control = ships.getOrDefault(ship.ship(), Map.of()).get(core);
        Optional<ShipHandle> destination = destinationShip.equals(ship.ship()) ? Optional.of(ship)
                : ports.directory().flatMap(directory -> {
                    ShipResult<ShipHandle> resolved = directory.resolve(destinationShip);
                    return resolved.isAvailable() ? Optional.of(resolved.orElseThrow()) : Optional.empty();
                });
        boolean unavailable = view.isEmpty() || view.orElseThrow().state() != TransporterSystem.InstallationState.IDLE
                || view.orElseThrow().tripped() || destination.isEmpty() || control != null && control.standby;
        Optional<ComponentRecord> source = Optional.empty();
        if (!unavailable) {
            TransporterInstallations.Installation installation = view.orElseThrow().installation();
            source = control != null && control.sourcePad != null ? pad(installation, control.sourcePad)
                    : installation.padsInService().stream().findFirst();
        }
        ShipResult<ShipFrame> from = unavailable ? null : ports.state().frameOf(ship);
        ShipResult<ShipFrame> to = unavailable ? null : ports.state().frameOf(destination.orElseThrow());
        if (unavailable || source.isEmpty() || !from.isAvailable() || !to.isAvailable()
                || !from.orElseThrow().dimension().equals(to.orElseThrow().dimension())) {
            for (int i = 0; i < floors.size(); i++) {
                verdicts.add(new SiteVerdict(LandingMarkerColour.GREY,
                        java.util.EnumSet.of(LandingMarkerReason.UNAVAILABLE)));
            }
            return verdicts;
        }
        TransporterInstallations.Installation installation = view.orElseThrow().installation();
        double range = installation.tuning().rangeMetres();
        double reach = LockQualityMath.effectiveRange(range, installation.hasBuffer());
        boolean turning = spinOf(destination.orElseThrow()) > SITE_ROTATION_LIMIT;
        boolean cooling = control != null && tick < control.cooldownUntil;
        WorldPoint start = from.orElseThrow().toWorld(slot(source.orElseThrow()));
        boolean boarding = hostile(ship.ship(), destinationShip);
        for (BlockCell floor : floors) {
            java.util.EnumSet<LandingMarkerReason> reasons = java.util.EnumSet.noneOf(LandingMarkerReason.class);
            LandingMarkerColour colour = LandingMarkerColour.GREEN;
            if (boarding && (!this.boarding.allows(ship.ship(), destinationShip)
                    || !this.boarding.disclosed(ship.ship(), destinationShip, floor))) {
                verdicts.add(new SiteVerdict(LandingMarkerColour.GREY,
                        java.util.EnumSet.of(LandingMarkerReason.UNDISCLOSED)));
                continue;
            }
            if (boarding && this.boarding.forbidden(ship.ship(), destinationShip, floor).isPresent()) {
                // Plan section 11.2: a no_transport room or a protected spawn is never a boarder's landing.
                verdicts.add(new SiteVerdict(LandingMarkerColour.RED,
                        java.util.EnumSet.of(LandingMarkerReason.FORBIDDEN)));
                continue;
            }
            if (system.inhibited(destinationShip, slot(Landing.site(floor)), !boarding)) {
                reasons.add(LandingMarkerReason.INHIBITED);
            }
            if (!ports.passengers().standingOn(destination.orElseThrow(), floor).isEmpty()) {
                reasons.add(LandingMarkerReason.OCCUPIED);
            }
            LandingClearance.Verdict clearance = LandingClearance.check(cell -> kindOf(destination.orElseThrow(),
                    cell), new BlockCell(floor.x(), floor.y() + 1, floor.z()));
            if (clearance == LandingClearance.Verdict.NO_FLOOR) {
                reasons.add(LandingMarkerReason.NO_FLOOR);
            } else if (clearance != LandingClearance.Verdict.CLEAR) {
                reasons.add(LandingMarkerReason.OBSTRUCTED);
            }
            // Plan section 7.2: vacuum is AMBER, a hazard the operator may acknowledge, never RED by itself.
            boolean inVacuum = vacuum.test(floor);
            WorldPoint end = to.orElseThrow().toWorld(slot(Landing.site(floor)));
            double distance = distance(start, end);
            boolean outOfRange = distance > reach;
            if (!outOfRange && distance > BUFFER_RANGE_SHARE * range && !installation.hasBuffer()) {
                reasons.add(LandingMarkerReason.UNAVAILABLE);
            }
            if (ports.shields().isPresent() && !outOfRange && ports.shields().orElseThrow().blocked(ship, start,
                    destination.orElseThrow(), end, tick).isPresent()) {
                reasons.add(LandingMarkerReason.SHIELD);
            }
            if (!reasons.isEmpty()) {
                colour = LandingMarkerColour.RED;
            } else if (outOfRange) {
                colour = LandingMarkerColour.GREY;
                reasons.add(LandingMarkerReason.OUT_OF_RANGE);
            } else {
                if (distance > SITE_EDGE_SHARE * reach) {
                    reasons.add(LandingMarkerReason.EDGE_OF_RANGE);
                }
                if (turning) {
                    reasons.add(LandingMarkerReason.ROTATING);
                }
                if (cooling) {
                    reasons.add(LandingMarkerReason.UNAVAILABLE);
                }
                if (inVacuum) {
                    reasons.add(LandingMarkerReason.VACUUM);
                }
                colour = reasons.isEmpty() ? LandingMarkerColour.GREEN : LandingMarkerColour.AMBER;
            }
            verdicts.add(new SiteVerdict(colour, reasons));
        }
        return verdicts;
    }

    /**
     * Whether a site can be landed on now (plan section 7.4): solid floor, an empty body and head cell, nobody on it.
     *
     * @param ship the site's ship
     * @param floor the cell the passenger stands on top of
     * @return why not, if not
     */
    public Optional<TransportFaultCode> siteFault(ShipHandle ship, BlockCell floor) {
        if (!ports.passengers().standingOn(ship, floor).isEmpty()) {
            return Optional.of(TransportFaultCode.DESTINATION_OCCUPIED);
        }
        LandingClearance.Verdict verdict = LandingClearance.check(cell -> kindOf(ship, cell),
                new BlockCell(floor.x(), floor.y() + 1, floor.z()));
        return verdict == LandingClearance.Verdict.CLEAR ? Optional.empty()
                : Optional.of(TransportFaultCode.DESTINATION_UNSAFE);
    }

    private LandingClearance.CellKind kindOf(ShipHandle ship, BlockCell cell) {
        ShipResult<BlockSample> sample = ports.blocks().sample(ship, cell);
        if (!sample.isAvailable()) {
            return LandingClearance.CellKind.HAZARD;
        }
        BlockSample block = sample.orElseThrow();
        if (block.solid()) {
            return LandingClearance.CellKind.FULL_SOLID;
        }
        // Air is passable; a non-solid block (a seat, a console's base, a rail) is no place to materialise into.
        return block.type().equals(BlockTypeId.AIR) ? LandingClearance.CellKind.PASSABLE
                : LandingClearance.CellKind.PARTIAL_SOLID;
    }

    /**
     * The lock's quality for the chosen pads (plan section 10.5): range, the two ships' motion, hardware, the source
     * pad's emitter (required by STANDARD and CAPITAL cores), the destination pad's, and the buffer.
     */
    private double quality(ShipHandle ship, TransporterInstallations.Installation installation, Control control) {
        if (control.recall != null) {
            return recallQuality(ship, installation, control);
        }
        if (control.abduction != null) {
            Involuntary config = involuntary;
            return config == null ? 0.0 : config.sensing().patternQuality(ship.ship(), installation.core().key(),
                    lastTick);
        }
        if (control.deployment) {
            return deploymentQuality(ship, installation, control);
        }
        if (control.station != null) {
            return stationQuality(ship, installation, control);
        }
        Optional<ComponentRecord> source = pad(installation, control.sourcePad);
        boolean toSite = control.destinationSite != null;
        Optional<ComponentRecord> destination = toSite ? Optional.empty()
                : padOn(control.destinationShip, control.destinationPad);
        Optional<ShipHandle> destinationShip = destinationHandle(ship, control);
        if (source.isEmpty() || !toSite && destination.isEmpty() || destinationShip.isEmpty()
                || !TransporterInstallations.inService(source.orElseThrow())
                || !toSite && !TransporterInstallations.inService(destination.orElseThrow())) {
            control.distance = 0;
            return 0.0;
        }
        TransporterTuning tuning = installation.tuning();
        if (!installation.emitterOver().containsKey(source.orElseThrow().key())
                && tuning.grade() != ComponentGrade.LIGHT) {
            control.lastFault = TransportFaultCode.EMITTER_DAMAGED;
            return 0.0;
        }
        ShipResult<ShipFrame> from = ports.state().frameOf(ship);
        ShipResult<ShipFrame> to = ports.state().frameOf(destinationShip.orElseThrow());
        if (!from.isAvailable() || !to.isAvailable()
                || !from.orElseThrow().dimension().equals(to.orElseThrow().dimension())) {
            return 0.0;
        }
        ModelPoint landingSlot = toSite ? slot(Landing.site(control.destinationSite)) : slot(destination.orElseThrow());
        control.distance = distance(from.orElseThrow().toWorld(slot(source.orElseThrow())),
                to.orElseThrow().toWorld(landingSlot));
        double hardware = installation.core().operatingState() == ComponentOperatingState.DEGRADED ? 0.8 : 1.0;
        List<ComponentRecord> padsUsed = toSite ? List.of(source.orElseThrow())
                : List.of(source.orElseThrow(), destination.orElseThrow());
        for (ComponentRecord pad : padsUsed) {
            if (pad.operatingState() == ComponentOperatingState.DEGRADED) {
                hardware *= 0.9;
            }
        }
        double spin = Math.max(spinOf(ship), spinOf(destinationShip.orElseThrow()));
        double reach = LockQualityMath.effectiveRange(tuning.rangeMetres(), installation.hasBuffer());
        if (control.distance > reach) {
            // The lock cannot hold beyond the core's reach: say so, rather than leave the console LOCKING.
            control.lastFault = TransportFaultCode.OUT_OF_RANGE;
        }
        // Plan section 10.5: the range factor is against the core's nominal range. Taken against the reach, where
        // that factor is already 0.75, it counted range twice and held a lock short of stable well inside reach.
        double range = LockQualityMath.rangeFactor(control.distance, tuning.rangeMetres());
        // A site has no emitter over it: the beam lands without one, as a pad without an emitter does.
        boolean destinationEmitter = !toSite && emitterOver(control.destinationShip, destination.orElseThrow().key());
        return LockQualityMath.quality(1.0, range, LockQualityMath.motionFactor(spin, 0.0), hardware, 1.0,
                destinationEmitter ? 1.0 : LockQualityMath.NO_EMITTER_FACTOR,
                installation.hasBuffer() ? LockQualityMath.BUFFER_FACTOR : 1.0);
    }

    /** A recall's lock: the holder's own signal (sensor confidence 1.0), range, the home ship's spin and hardware. */
    private double recallQuality(ShipHandle home, TransporterInstallations.Installation installation,
            Control control) {
        Optional<TransportPassengerPort.Presence> holder = ports.passengers().locate(control.recall.holder());
        Optional<ComponentRecord> pad = padOn(home.ship(), control.destinationPad);
        ShipResult<ShipFrame> frame = ports.state().frameOf(home);
        if (holder.isEmpty() || pad.isEmpty() || !frame.isAvailable()
                || !frame.orElseThrow().dimension().equals(holder.orElseThrow().dimension())) {
            control.distance = 0;
            return 0.0;
        }
        TransporterTuning tuning = installation.tuning();
        control.distance = distance(holder.orElseThrow().feet(), frame.orElseThrow().toWorld(slot(pad.orElseThrow())));
        if (control.distance > recallReach(installation, control)) {
            control.lastFault = TransportFaultCode.OUT_OF_RANGE;
        }
        double hardware = installation.core().operatingState() == ComponentOperatingState.DEGRADED ? 0.8 : 1.0;
        boolean emitter = emitterOver(home.ship(), pad.orElseThrow().key());
        // Plan section 10.5: the range factor is against the core's nominal range, 1 - 0.5 (d/R)^2.
        return LockQualityMath.quality(1.0, LockQualityMath.rangeFactor(control.distance, tuning.rangeMetres()),
                LockQualityMath.motionFactor(spinOf(home), 0.0), hardware, 1.0,
                emitter ? 1.0 : LockQualityMath.NO_EMITTER_FACTOR,
                installation.hasBuffer() ? LockQualityMath.BUFFER_FACTOR : 1.0);
    }

    /**
     * How far a recall reaches: the stable lock's effective range, or for an emergency extraction (which may energize
     * on an unstable lock, D-14) the core's nominal range.
     */
    private static double recallReach(TransporterInstallations.Installation installation, Control control) {
        return emergency(control) ? installation.tuning().rangeMetres()
                : LockQualityMath.effectiveRange(installation.tuning().rangeMetres(), installation.hasBuffer());
    }

    /** Whether a recall's holder is still there and still where the sequence found them. */
    private Optional<TransportFaultCode> recallDrift(Leg leg) {
        Optional<TransportPassengerPort.Presence> holder = ports.passengers().locate(leg.actor());
        if (holder.isEmpty()) {
            return Optional.of(TransportFaultCode.ACTOR_DISCONNECTED);
        }
        TransportAnchor.World start = leg.startedAt();
        if (!holder.orElseThrow().dimension().equals(start.dimension())
                || distance(holder.orElseThrow().feet(), start.feet()) > RECALL_DRIFT_METRES) {
            return Optional.of(TransportFaultCode.ACTOR_INTERRUPTED);
        }
        return Optional.empty();
    }

    private double spinOf(ShipHandle ship) {
        var motion = ports.state().kinematicsOf(ship);
        if (!motion.isAvailable()) {
            return 0.0;
        }
        WorldVector w = motion.orElseThrow().angularVelocityRadiansPerSecond();
        return Math.sqrt(w.x() * w.x() + w.y() * w.y() + w.z() * w.z());
    }

    private boolean emitterOver(ShipKey ship, ComponentKey pad) {
        for (TransporterSystem.InstallationView view : system.installationsOf(ship)) {
            if (view.installation().emitterOver().containsKey(pad)) {
                return true;
            }
        }
        return false;
    }

    private long requiredEnergy(ShipHandle ship, TransporterInstallations.Installation installation,
            Control control) {
        if (control.abduction != null) {
            // Twice a voluntary passenger's energy, so twice the heat (plan section 11.4).
            return Math.round(INVOLUNTARY_ENERGY_FACTOR * TransporterPowerHeatMath.operationEnergy(
                    installation.tuning(), 1, control.distance, 0));
        }
        if (control.recall != null) {
            long energy = TransporterPowerHeatMath.operationEnergy(installation.tuning(), 1, control.distance, 0);
            return control.recall.kind() == TransportOperationKind.EMERGENCY_RECALL
                    ? Math.round(energy * EMERGENCY_ENERGY_FACTOR) : energy;
        }
        int passengers = 0;
        // A landing site takes one passenger (Amendment 7), and so does a station or a world beacon (beginStation moves
        // the passenger on the chosen pad alone); pads take one from each pad.
        int most = control.destinationSite != null || control.station != null ? 1 : installation.tuning().pads();
        for (ComponentRecord pad : installation.padsInService()) {
            if (passengers >= most) {
                break;
            }
            if (ports.passengers().standingOn(ship, pad.placement().cell()).size() == 1) {
                passengers++;
            }
        }
        return TransporterPowerHeatMath.operationEnergy(installation.tuning(), Math.max(1, passengers),
                control.distance, 0);
    }

    private DemandState demandState(Control control) {
        if (control == null) {
            return DemandState.IDLE;
        }
        if (control.standby) {
            return DemandState.OFFLINE;
        }
        if (control.inSequence()) {
            return DemandState.SEQUENCE;
        }
        if (control.stage == TransportStage.LOCKED && control.capacitor < control.requiredEnergy) {
            return DemandState.PRE_CHARGING;
        }
        if (control.stage == TransportStage.TARGETING || control.stage == TransportStage.LOCKING
                || control.stage == TransportStage.LOCKED) {
            return DemandState.TARGETING;
        }
        return DemandState.IDLE;
    }

    private Optional<ShipHandle> destinationHandle(ShipHandle ship, Control control) {
        if (control.destinationShip == null || control.destinationShip.equals(ship.ship())) {
            return Optional.of(ship);
        }
        if (ports.directory().isEmpty()) {
            return Optional.empty();
        }
        ShipResult<ShipHandle> resolved = ports.directory().orElseThrow().resolve(control.destinationShip);
        return resolved.isAvailable() ? Optional.of(resolved.orElseThrow()) : Optional.empty();
    }

    private Optional<ComponentRecord> padOn(ShipKey ship, ComponentKey key) {
        if (ship == null || key == null) {
            return Optional.empty();
        }
        return system.padsOf(ship).stream().filter(pad -> pad.key().equals(key)).findFirst();
    }

    /**
     * How a part of an installation moves (plan section 14.2): what its block-entity renderer animates, from the
     * installation's committed stage alone.
     */
    public enum PartMotion {
        /** Nothing in hand. */
        IDLE,
        /** Locked: the capacitor builds, the pad's petals light, the emitter's vanes turn. */
        CHARGING,
        /** ENERGIZE to the commit: the petals flash outward, the emitter's lens burns. */
        BEAMING,
        /** The materialize and the completion: the pad returns to idle, the vanes slow. */
        SETTLING,
        /** A pad chosen as the destination before ENERGIZE (plan section 5.3): its petals chase clockwise. */
        TARGETED,
        /** A chosen pad refused as occupied or obstructed (plan section 5.3): an amber pulse. */
        OBSTRUCTED,
        /** Locking: the scan for the target's pattern (plan section 15.1's sensor_scan). */
        SCANNING
    }

    /** The most a part's charge reads, the capacitor's quarters. */
    public static final int MAX_CHARGE = 4;

    /**
     * How one transporter part looks and moves, for the block states the server writes (ADR-0152 Amendment 17).
     *
     * @param condition lit, flickering or dark, from {@link TransporterSystem#appearanceOf}
     * @param motion how it moves now
     * @param charge 0 to {@link #MAX_CHARGE}: the core's capacitor, in quarters of what its operation needs; 0 on
     *     every other part
     */
    public record PartLook(TransporterSystem.PartCondition condition, PartMotion motion, int charge) {

        public PartLook {
            Objects.requireNonNull(condition, "condition");
            Objects.requireNonNull(motion, "motion");
            if (charge < 0 || charge > MAX_CHARGE) {
                throw new IllegalArgumentException("charge out of range: " + charge);
            }
        }
    }

    /**
     * Every transporter block of a ship's look and motion, from the last {@link #step}: the condition
     * {@link TransporterSystem#appearanceOf} gives, with the core, pads, emitters and buffers of an installation moving
     * as its stage says (plan sections 5.2 to 5.5). A destination pad chosen before ENERGIZE is TARGETED, and
     * OBSTRUCTED while the last refusal named a pad occupied or blocked. Dark parts never move.
     *
     * @param ship the ship
     * @return each part's cell and look; empty when she has no transporter part
     */
    public Map<BlockCell, PartLook> looksOf(ShipKey ship) {
        Map<BlockCell, TransporterSystem.PartCondition> conditions = system.appearanceOf(ship);
        Map<BlockCell, PartLook> looks = new LinkedHashMap<>();
        for (Map.Entry<BlockCell, TransporterSystem.PartCondition> each : conditions.entrySet()) {
            looks.put(each.getKey(), new PartLook(each.getValue(), PartMotion.IDLE, 0));
        }
        Map<ComponentKey, Control> controls = ships.getOrDefault(ship, Map.of());
        for (TransporterSystem.InstallationView view : system.installationsOf(ship)) {
            TransporterInstallations.Installation installation = view.installation();
            Control control = controls.get(installation.core().key());
            PartMotion motion = motionOf(control);
            if (motion != PartMotion.IDLE) {
                int charge = chargeOf(control);
                move(looks, installation.core().placement().cell(), motion, charge);
                for (List<ComponentRecord> parts : List.of(installation.pads(), installation.emitters(),
                        installation.buffers())) {
                    for (ComponentRecord part : parts) {
                        move(looks, part.placement().cell(), motion, 0);
                    }
                }
            }
            if (control != null && control.destinationPad != null && ship.equals(control.destinationShip)
                    && !control.inSequence()) {
                boolean obstructed = control.lastFault == TransportFaultCode.PAD_OBSTRUCTED
                        || control.lastFault == TransportFaultCode.DESTINATION_OCCUPIED;
                for (ComponentRecord pad : installation.pads()) {
                    if (pad.key().equals(control.destinationPad)) {
                        move(looks, pad.placement().cell(), obstructed ? PartMotion.OBSTRUCTED : PartMotion.TARGETED,
                                0);
                    }
                }
            }
        }
        return looks;
    }

    private static void move(Map<BlockCell, PartLook> looks, BlockCell cell, PartMotion motion, int charge) {
        PartLook look = looks.get(cell);
        if (look != null && look.condition() != TransporterSystem.PartCondition.OFFLINE) {
            looks.put(cell, new PartLook(look.condition(), motion, charge));
        }
    }

    private static PartMotion motionOf(Control control) {
        if (control == null || control.stage == null) {
            return PartMotion.IDLE;
        }
        return switch (control.stage) {
            case LOCKING -> PartMotion.SCANNING;
            case LOCKED -> PartMotion.CHARGING;
            case ENERGIZING, DEMATERIALIZING, COMMIT -> PartMotion.BEAMING;
            case MATERIALIZING, COMPLETING -> PartMotion.SETTLING;
            default -> PartMotion.IDLE;
        };
    }

    private static int chargeOf(Control control) {
        if (control == null || control.stage == null) {
            return 0;
        }
        if (control.inSequence()) {
            return control.stage == TransportStage.MATERIALIZING || control.stage == TransportStage.COMPLETING
                    ? 0 : MAX_CHARGE;
        }
        if (control.requiredEnergy <= 0) {
            return 0;
        }
        long quarters = control.capacitor * MAX_CHARGE / control.requiredEnergy;
        return (int) Math.max(0, Math.min(MAX_CHARGE, quarters));
    }

    private OperationView viewOf(ShipKey ship, ComponentKey core, Control control, long tick) {
        if (control == null) {
            return new OperationView(core, false, Optional.empty(), Optional.empty(), Optional.empty(),
                    Optional.empty(), -1, 0, 0, 0.0, 0.0, List.of(), 0, -1, Optional.empty(), Optional.empty(), 0,
                    Optional.empty(), false, Optional.empty(), -1, Optional.empty());
        }
        return new OperationView(core, control.standby, Optional.ofNullable(control.stage),
                Optional.ofNullable(control.sourcePad),
                Optional.ofNullable(control.destinationShip).filter(other -> !other.equals(ship)),
                Optional.ofNullable(control.destinationPad),
                control.inSequence() ? (int) Math.min(Integer.MAX_VALUE, tick - control.sequenceStart) : -1,
                control.capacitor, control.requiredEnergy, control.quality, control.distance,
                List.copyOf(control.legs.keySet()), Math.max(0, control.cooldownUntil - tick),
                control.selfDeadline < 0 ? -1 : Math.max(0, control.selfDeadline - tick),
                Optional.ofNullable(control.operation), Optional.ofNullable(control.lastFault), control.transports,
                Optional.ofNullable(control.destinationSite), control.deployment,
                Optional.ofNullable(control.station).filter(choice -> choice.beacon() == null)
                        .map(choice -> choice.station().key()),
                control.station == null || control.station.beacon() != null ? -1 : control.station.site(),
                Optional.ofNullable(control.beacon));
    }

    private Control control(ShipKey ship, ComponentKey core) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(core, "core");
        return ships.computeIfAbsent(ship, key -> new LinkedHashMap<>()).computeIfAbsent(core, Control::new);
    }

    private static Optional<TransportFaultCode> refuse(Control control, TransportFaultCode fault) {
        control.lastFault = fault;
        return Optional.of(fault);
    }

    private static Optional<ComponentRecord> pad(TransporterInstallations.Installation installation,
            ComponentKey key) {
        if (key == null) {
            return Optional.empty();
        }
        return installation.pads().stream().filter(pad -> pad.key().equals(key)).findFirst();
    }

    /** Where a passenger stands on a pad: the middle of its top, in the ship's model space. */
    static ModelPoint slot(ComponentRecord pad) {
        BlockCell cell = pad.placement().cell();
        return new ModelPoint(cell.x() + 0.5, cell.y() + 1.0, cell.z() + 0.5);
    }

    /**
     * @param pad a pad's cell
     * @param feet feet in the same ship's model space
     * @return whether the feet are on that pad's top
     */
    public static boolean standingOn(BlockCell pad, ModelPoint feet) {
        double top = pad.y() + 1.0;
        return feet.x() >= pad.x() - STANDING_MARGIN && feet.x() <= pad.x() + 1.0 + STANDING_MARGIN
                && feet.z() >= pad.z() - STANDING_MARGIN && feet.z() <= pad.z() + 1.0 + STANDING_MARGIN
                && feet.y() >= top - STANDING_MARGIN && feet.y() <= top + STANDING_HEIGHT;
    }

    private static double distance(WorldPoint a, WorldPoint b) {
        double dx = a.x() - b.x();
        double dy = a.y() - b.y();
        double dz = a.z() - b.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /**
     * One passenger's journey: from a pad, or (for a recall) from where the holder stood at ENERGIZE, to a landing.
     *
     * @param actor the passenger
     * @param source the pad they leave from, or null for a recall
     * @param destination where they land
     * @param yaw their facing
     * @param startedAt where a recall found them, or null
     */
    private record Leg(UUID actor, ComponentRecord source, Landing destination, double yaw,
            TransportAnchor.World startedAt, TransportAnchor.World exterior) {

        Leg(UUID actor, ComponentRecord source, Landing destination, double yaw, TransportAnchor.World startedAt) {
            this(actor, source, destination, yaw, startedAt, null);
        }

        /** @return where they leave from, as the journal and the presentation name it */
        TransportAnchor from(ShipKey ship) {
            return source == null ? startedAt : new TransportAnchor.Ship(ship, slot(source));
        }

        /** @return where they arrive: a deck of the destination ship, or a place in open space */
        TransportAnchor to(ShipKey destinationShip) {
            return exterior != null ? exterior : new TransportAnchor.Ship(destinationShip, slot(destination));
        }
    }

    /**
     * A recall in flight on an installation (Amendment 8).
     *
     * @param holder the crew member
     * @param kind its kind
     * @param since the tick it was asked for
     */
    private record Recall(UUID holder, TransportOperationKind kind, long since) {
    }

    /** An involuntary transport (ADR-0156 D5): who, from which ship, and where to, resolved at each check. */
    private static final class Abduction {
        private final UUID target;
        private final ShipKey targetShip;
        private final boolean toBrig;
        private final long since;
        private ComponentKey brig;
        private BlockCell brigCell;
        private WorldPoint exterior;
        private dev.voidcraft.model.space.DimensionKey dimension;

        private Abduction(UUID target, ShipKey targetShip, boolean toBrig, long since) {
            this.target = target;
            this.targetShip = targetShip;
            this.toBrig = toBrig;
            this.since = since;
        }

        private UUID target() {
            return target;
        }

        private ShipKey targetShip() {
            return targetShip;
        }

        private boolean toBrig() {
            return toBrig;
        }

        private ComponentKey brig() {
            return brig;
        }
    }

    // ------------------------------------------------------------------------------------- space deployment

    /** The passengers a deployment from a source pad takes: one on each pad in service, the chosen one's first. */
    private record Riders(Map<ComponentKey, TransportPassengerPort.Passenger> riders,
            Map<ComponentKey, ComponentRecord> pads, Optional<TransportFaultCode> fault) {
    }

    private Riders deploymentRiders(ShipHandle ship, TransporterInstallations.Installation installation,
            ComponentRecord source) {
        List<ComponentRecord> sourcePads = new ArrayList<>();
        sourcePads.add(source);
        for (ComponentRecord other : installation.padsInService()) {
            if (!other.key().equals(source.key())) {
                sourcePads.add(other);
            }
        }
        Map<ComponentKey, TransportPassengerPort.Passenger> riders = new LinkedHashMap<>();
        Map<ComponentKey, ComponentRecord> pads = new LinkedHashMap<>();
        for (ComponentRecord pad : sourcePads) {
            if (riders.size() >= installation.tuning().pads()) {
                break;
            }
            List<TransportPassengerPort.Passenger> aboard = ports.passengers().standingOn(ship,
                    pad.placement().cell());
            if (aboard.size() > 1) {
                return new Riders(Map.of(), Map.of(), Optional.of(TransportFaultCode.PAD_OBSTRUCTED));
            }
            if (aboard.size() == 1) {
                riders.put(pad.key(), aboard.get(0));
                pads.put(pad.key(), pad);
            }
        }
        if (!riders.containsKey(source.key())) {
            return new Riders(Map.of(), Map.of(), Optional.of(TransportFaultCode.NO_PASSENGER));
        }
        return new Riders(riders, pads, Optional.empty());
    }

    /** Why a deployment from a source pad cannot be offered now: not in space, nobody on it, unsuited, no room. */
    private Optional<TransportFaultCode> deploymentFault(ShipHandle ship,
            TransporterInstallations.Installation installation, ComponentRecord source) {
        ShipResult<ShipFrame> frame = ports.state().frameOf(ship);
        if (!frame.isAvailable()) {
            return Optional.of(TransportFaultCode.TARGET_NOT_READY);
        }
        if (!spaceDimension.test(frame.orElseThrow().dimension())) {
            return Optional.of(TransportFaultCode.NOT_IN_SPACE);
        }
        Riders riders = deploymentRiders(ship, installation, source);
        if (riders.fault().isPresent()) {
            return riders.fault();
        }
        if (!riders.riders().values().stream().map(TransportPassengerPort.Passenger::actor).allMatch(sealedSuit)) {
            return Optional.of(TransportFaultCode.VACUUM_UNSUITED);
        }
        if (deploymentSlots(ship, source, riders.riders().size()).isEmpty()) {
            return Optional.of(TransportFaultCode.DESTINATION_UNSAFE);
        }
        return Optional.empty();
    }

    /** The first set of {@code count} places beside her, nearest the source pad first, that are all open space. */
    private List<WorldPoint> deploymentSlots(ShipHandle ship, ComponentRecord source, int count) {
        ShipResult<ShipFrame> frame = ports.state().frameOf(ship);
        ShipResult<dev.voidcraft.model.space.BlockRegion> extent = ports.blocks().extentOf(ship);
        if (!frame.isAvailable() || !extent.isAvailable()) {
            return List.of();
        }
        ShipFrame live = frame.orElseThrow();
        for (List<ModelPoint> set : SpaceDeployment.candidates(extent.orElseThrow(), slot(source), count)) {
            List<WorldPoint> world = new ArrayList<>(set.size());
            for (ModelPoint feet : set) {
                world.add(live.toWorld(feet));
            }
            if (world.stream().allMatch(at -> openSpace.test(live.dimension(), at))) {
                return List.copyOf(world);
            }
        }
        return List.of();
    }

    /** A deployment's lock: the source pad's slot to the first place beside her, her spin, the hardware. */
    private double deploymentQuality(ShipHandle ship, TransporterInstallations.Installation installation,
            Control control) {
        Optional<ComponentRecord> source = pad(installation, control.sourcePad);
        ShipResult<ShipFrame> frame = ports.state().frameOf(ship);
        if (source.isEmpty() || !TransporterInstallations.inService(source.orElseThrow()) || !frame.isAvailable()) {
            control.distance = 0;
            return 0.0;
        }
        TransporterTuning tuning = installation.tuning();
        if (!installation.emitterOver().containsKey(source.orElseThrow().key())
                && tuning.grade() != ComponentGrade.LIGHT) {
            control.lastFault = TransportFaultCode.EMITTER_DAMAGED;
            return 0.0;
        }
        List<WorldPoint> slots = deploymentSlots(ship, source.orElseThrow(), 1);
        if (slots.isEmpty()) {
            control.distance = 0;
            control.lastFault = TransportFaultCode.DESTINATION_UNSAFE;
            return 0.0;
        }
        control.distance = distance(frame.orElseThrow().toWorld(slot(source.orElseThrow())), slots.get(0));
        double hardware = installation.core().operatingState() == ComponentOperatingState.DEGRADED ? 0.8 : 1.0;
        if (source.orElseThrow().operatingState() == ComponentOperatingState.DEGRADED) {
            hardware *= 0.9;
        }
        double reach = LockQualityMath.effectiveRange(tuning.rangeMetres(), installation.hasBuffer());
        if (control.distance > reach) {
            control.lastFault = TransportFaultCode.OUT_OF_RANGE;
        }
        // Open space has no emitter over it: the beam lands without one, as on a landing site.
        return LockQualityMath.quality(1.0, LockQualityMath.rangeFactor(control.distance, tuning.rangeMetres()),
                LockQualityMath.motionFactor(spinOf(ship), 0.0), hardware, 1.0, LockQualityMath.NO_EMITTER_FACTOR,
                installation.hasBuffer() ? LockQualityMath.BUFFER_FACTOR : 1.0);
    }

    /** At ENERGIZE: the suited passengers, a place in open space for each, range and the way out, the intent. */
    private Optional<TransportFaultCode> beginDeployment(ShipHandle ship,
            TransporterInstallations.Installation installation, Control control, long tick) {
        Optional<ComponentRecord> source = pad(installation, control.sourcePad);
        if (source.isEmpty()) {
            return Optional.of(TransportFaultCode.STALE_OPERATION);
        }
        Optional<TransportFaultCode> fault = deploymentFault(ship, installation, source.orElseThrow());
        if (fault.isPresent()) {
            return fault;
        }
        Riders riders = deploymentRiders(ship, installation, source.orElseThrow());
        if (riders.riders().size() > 1 && !installation.hasBuffer()) {
            return Optional.of(TransportFaultCode.BUFFER_REQUIRED);
        }
        List<WorldPoint> slots = deploymentSlots(ship, source.orElseThrow(), riders.riders().size());
        ShipResult<ShipFrame> frame = ports.state().frameOf(ship);
        if (slots.size() < riders.riders().size() || !frame.isAvailable()) {
            return Optional.of(TransportFaultCode.DESTINATION_UNSAFE);
        }
        dev.voidcraft.model.space.DimensionKey dimension = frame.orElseThrow().dimension();
        List<Leg> legs = new ArrayList<>();
        int index = 0;
        for (Map.Entry<ComponentKey, TransportPassengerPort.Passenger> rider : riders.riders().entrySet()) {
            ComponentRecord pad = riders.pads().get(rider.getKey());
            legs.add(new Leg(rider.getValue().actor(), pad, Landing.of(pad), rider.getValue().yawDegrees(), null,
                    new TransportAnchor.World(dimension, slots.get(index++))));
        }
        Optional<TransportFaultCode> reach = deploymentReach(ship, installation, legs, tick);
        if (reach.isPresent()) {
            return reach;
        }
        return startSequence(ship, installation, control, legs, TransportOperationKind.VOLUNTARY, tick);
    }

    /** Range, the buffer rule, the source room's inhibitor and the ship's own shields, for every leg into space. */
    private Optional<TransportFaultCode> deploymentReach(ShipHandle ship,
            TransporterInstallations.Installation installation, List<Leg> legs, long tick) {
        ShipResult<ShipFrame> frame = ports.state().frameOf(ship);
        if (!frame.isAvailable()) {
            return Optional.of(TransportFaultCode.TARGET_NOT_READY);
        }
        double range = LockQualityMath.effectiveRange(installation.tuning().rangeMetres(), installation.hasBuffer());
        for (Leg leg : legs) {
            WorldPoint start = frame.orElseThrow().toWorld(slot(leg.source()));
            WorldPoint end = leg.exterior().feet();
            double distance = distance(start, end);
            if (distance > range) {
                return Optional.of(TransportFaultCode.OUT_OF_RANGE);
            }
            if (distance > BUFFER_RANGE_SHARE * installation.tuning().rangeMetres() && !installation.hasBuffer()) {
                return Optional.of(TransportFaultCode.BUFFER_REQUIRED);
            }
            if (system.inhibited(ship.ship(), slot(leg.source()), true)) {
                return Optional.of(TransportFaultCode.INHIBITED_SOURCE);
            }
            if (ports.shields().isPresent()) {
                Optional<TransportFaultCode> blocked = ports.shields().orElseThrow().blockedIntoOpenSpace(ship, start,
                        end, tick);
                if (blocked.isPresent()) {
                    return blocked;
                }
            }
        }
        return Optional.empty();
    }

    /**
     * P7 for a deployment: each passenger still on their pad and suited, their place still open space, range and
     * shields once more; then each goes there moving as her deck moves, so they stay beside her.
     */
    private RelocationPlan planDeployment(ShipHandle ship, TransporterInstallations.Installation installation,
            Control control, long tick) {
        ShipResult<ShipFrame> frame = ports.state().frameOf(ship);
        if (!frame.isAvailable()) {
            control.lastFault = TransportFaultCode.TARGET_NOT_READY;
            return new RelocationPlan(control.operation, List.of(), tick);
        }
        ShipFrame live = frame.orElseThrow();
        List<Leg> legs = List.copyOf(control.legs.values());
        Optional<TransportFaultCode> reach = deploymentReach(ship, installation, legs, tick);
        if (reach.isPresent()) {
            TransportFaultCode fault = reach.orElseThrow();
            control.lastFault = fault == TransportFaultCode.SHIELD_BLOCKED_SOURCE
                    || fault == TransportFaultCode.SHIELD_BLOCKED_DESTINATION
                    || fault == TransportFaultCode.SHIELD_BLOCKED_PATH ? TransportFaultCode.SHIELD_RESTORED : fault;
            return new RelocationPlan(control.operation, List.of(), tick);
        }
        var motion = ports.state().kinematicsOf(ship);
        List<ActorMove> moves = new ArrayList<>();
        for (Leg leg : legs) {
            Optional<TransportPassengerPort.Passenger> where = ports.passengers().find(leg.actor(), ship);
            TransportFaultCode fault = null;
            if (where.isEmpty()) {
                fault = TransportFaultCode.ACTOR_DISCONNECTED;
            } else if (!standingOn(leg.source().placement().cell(), where.orElseThrow().feet())) {
                fault = TransportFaultCode.ACTOR_INTERRUPTED;
            } else if (!sealedSuit.test(leg.actor())) {
                fault = TransportFaultCode.VACUUM_UNSUITED;
            } else if (!openSpace.test(live.dimension(), leg.exterior().feet())) {
                fault = TransportFaultCode.DESTINATION_UNSAFE;
            }
            if (fault != null) {
                control.lastFault = fault;
                control.legs.remove(leg.actor());
                continue;
            }
            WorldPoint feet = leg.exterior().feet();
            WorldVector velocity = motion.isAvailable()
                    ? deckVelocity(motion.orElseThrow().linearVelocityMetresPerSecond(),
                            motion.orElseThrow().angularVelocityRadiansPerSecond(), live, feet)
                    : new WorldVector(0, 0, 0);
            moves.add(new ActorMove(leg.actor(), new TransportAnchor.Ship(ship.ship(), where.orElseThrow().feet()),
                    leg.exterior(), feet, velocity, live.dimension(), leg.yaw()));
        }
        return new RelocationPlan(control.operation, moves, tick);
    }

    // ---------------------------------------------------------------------------------------------- beacons

    /** The most beacons a console is offered. */
    public static final int MAX_BEACONS = 5;

    /**
     * A beacon within an installation's reach.
     *
     * @param beacon the beacon
     * @param slot where a passenger landing on it stands, world space
     * @param distance how far the slot is from the ship's anchor, metres
     */
    public record BeaconInReach(TransportBeacons.Beacon beacon, WorldPoint slot, double distance) {
    }

    /**
     * Tells the operations about the transport beacons (plan section 5.9, ADR-0152 Amendment 23) and who crews which
     * ship, for a world beacon whose placer crewed no ship and for extraction. Ship beacons charge from her power.
     *
     * @param registry every beacon
     * @param shipCrew who crews which ship
     */
    public void useBeacons(TransportBeacons registry, TransportCrew shipCrew) {
        this.beacons = Objects.requireNonNull(registry, "registry");
        this.crew = Objects.requireNonNull(shipCrew, "shipCrew");
        system.useBeacons(registry::wantsCharge);
    }

    /**
     * @param ship an installation's ship
     * @param core its core
     * @return the beacons offered to her within its reach, nearest first, at most {@link #MAX_BEACONS}; offline ones
     *     too, so the console can say why
     */
    public List<BeaconInReach> beaconsInReach(ShipHandle ship, ComponentKey core) {
        Optional<TransporterSystem.InstallationView> view = system.installationOf(ship.ship(), core);
        ShipResult<ShipFrame> frame = ports.state().frameOf(ship);
        if (beacons == null || view.isEmpty() || !frame.isAvailable()) {
            return List.of();
        }
        TransporterInstallations.Installation installation = view.orElseThrow().installation();
        double range = LockQualityMath.effectiveRange(installation.tuning().rangeMetres(), installation.hasBuffer());
        ShipFrame here = frame.orElseThrow();
        Map<ShipKey, ShipFrame> frames = new LinkedHashMap<>();
        frames.put(ship.ship(), here);
        if (ports.directory().isPresent()) {
            for (ShipHandle other : ports.directory().orElseThrow().activeShips()) {
                ShipResult<ShipFrame> otherFrame = ports.state().frameOf(other);
                if (otherFrame.isAvailable() && otherFrame.orElseThrow().dimension().equals(here.dimension())) {
                    frames.putIfAbsent(other.ship(), otherFrame.orElseThrow());
                }
            }
        }
        List<BeaconInReach> out = new ArrayList<>();
        for (TransportBeacons.Beacon beacon : beacons.all(frames.keySet())) {
            if (!TransportBeacons.offered(beacon, ship.ship(), ports.affiliation(), crew)) {
                continue;
            }
            Optional<WorldPoint> slot = beaconSlot(beacon, frames);
            if (slot.isEmpty() || beacon.dimension().filter(dimension -> !dimension.equals(here.dimension()))
                    .isPresent()) {
                continue;
            }
            double distance = distance(here.worldAnchor(), slot.orElseThrow());
            if (distance <= range) {
                out.add(new BeaconInReach(beacon, slot.orElseThrow(), distance));
            }
        }
        out.sort(java.util.Comparator.comparingDouble(BeaconInReach::distance));
        return out.size() > MAX_BEACONS ? List.copyOf(out.subList(0, MAX_BEACONS)) : List.copyOf(out);
    }

    private static Optional<WorldPoint> beaconSlot(TransportBeacons.Beacon beacon, Map<ShipKey, ShipFrame> frames) {
        BlockCell cell = beacon.cell();
        ModelPoint top = new ModelPoint(cell.x() + 0.5, cell.y() + 1.0, cell.z() + 0.5);
        if (beacon.ship().isEmpty()) {
            return Optional.of(new WorldPoint(top.x(), top.y(), top.z()));
        }
        ShipFrame frame = frames.get(beacon.ship().orElseThrow());
        return frame == null ? Optional.empty() : Optional.of(frame.toWorld(top));
    }

    private Optional<TransportBeacons.Beacon> beacon(UUID id) {
        if (beacons == null) {
            return Optional.empty();
        }
        java.util.Set<ShipKey> named = new java.util.LinkedHashSet<>();
        if (ports.directory().isPresent()) {
            for (ShipHandle handle : ports.directory().orElseThrow().activeShips()) {
                named.add(handle.ship());
            }
        }
        named.addAll(ships.keySet());
        return beacons.all(named).stream().filter(candidate -> candidate.id().equals(id)).findFirst();
    }

    /** A beacon that is gone or has run dry: {@code BEACON_OFFLINE}. */
    private Optional<TransportFaultCode> beaconFault(UUID id) {
        return beacon(id).filter(found -> found.state().usable()).isPresent() ? Optional.empty()
                : Optional.of(TransportFaultCode.BEACON_OFFLINE);
    }

    /** The two cells over a world beacon clear, and nobody standing there. */
    private Optional<TransportFaultCode> beaconLandingFault(dev.voidcraft.model.space.DimensionKey dimension,
            BlockCell beaconCell) {
        BlockCell feet = new BlockCell(beaconCell.x(), beaconCell.y() + 1, beaconCell.z());
        BlockCell head = new BlockCell(beaconCell.x(), beaconCell.y() + 2, beaconCell.z());
        if (!stations.clear(dimension, feet) || !stations.clear(dimension, head)) {
            return Optional.of(TransportFaultCode.DESTINATION_UNSAFE);
        }
        return stations.occupied(dimension, feet) ? Optional.of(TransportFaultCode.DESTINATION_OCCUPIED)
                : Optional.empty();
    }

    /**
     * Chooses a beacon as an installation's destination (plan section 5.9): one passenger, from the chosen source pad,
     * to the cell over it. A ship's beacon is landed on as one of her sites, under her rules (friendly or boarding); a
     * world beacon as a place in the world, under the station rules (clear cells, the vacuum acknowledgement and a
     * sealed suit in space). A beacon that has run dry, or is gone, is refused {@code BEACON_OFFLINE}.
     *
     * @param ship the ship
     * @param core the installation's core
     * @param sourcePad the pad the passenger leaves from
     * @param id the beacon, as the console was told it
     * @return why not, if refused
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public Optional<TransportFaultCode> selectBeacon(ShipHandle ship, ComponentKey core, ComponentKey sourcePad,
            UUID id) {
        Objects.requireNonNull(id, "id");
        Optional<BeaconInReach> found = beaconsInReach(ship, core).stream()
                .filter(candidate -> candidate.beacon().id().equals(id)).findFirst();
        Control control = control(ship.ship(), core);
        if (found.isEmpty()) {
            return refuse(control, TransportFaultCode.OUT_OF_RANGE);
        }
        TransportBeacons.Beacon beacon = found.orElseThrow().beacon();
        if (!beacon.state().usable()) {
            return refuse(control, TransportFaultCode.BEACON_OFFLINE);
        }
        Optional<TransporterSystem.InstallationView> view = system.installationOf(ship.ship(), core);
        if (view.isEmpty()) {
            return Optional.of(TransportFaultCode.CORE_OFFLINE);
        }
        if (!view.orElseThrow().installation().hasBuffer()) {
            // Plan section 5.5: a beacon transport is an advanced operation.
            return refuse(control, TransportFaultCode.BUFFER_REQUIRED);
        }
        if (beacon.onShip()) {
            Optional<TransportFaultCode> refused = selectSite(ship, core, sourcePad, beacon.ship().orElseThrow(),
                    beacon.cell());
            if (refused.isEmpty()) {
                control.beacon = id;
            }
            return refused;
        }
        if (control.inSequence() || control.abduction != null) {
            return refuse(control, TransportFaultCode.OPERATION_IN_PROGRESS);
        }
        if (pad(view.orElseThrow().installation(), sourcePad).isEmpty()) {
            return refuse(control, TransportFaultCode.STALE_OPERATION);
        }
        dev.voidcraft.model.space.DimensionKey dimension = beacon.dimension().orElseThrow();
        Optional<TransportFaultCode> landing = beaconLandingFault(dimension, beacon.cell());
        if (landing.isPresent()) {
            return refuse(control, landing.orElseThrow());
        }
        if (spaceDimension.test(dimension) && !control.vacuumAcknowledged) {
            return refuse(control, TransportFaultCode.VACUUM_NOT_ACKNOWLEDGED);
        }
        WorldPoint slot = found.orElseThrow().slot();
        TransportStations.Station place = new TransportStations.Station(
                new dev.voidcraft.model.celestial.CelestialKey("voidcraft", "beacon/" + id), "BEACON", dimension,
                slot, 1);
        control.sourcePad = sourcePad;
        control.destinationShip = ship.ship();
        control.destinationPad = null;
        control.destinationSite = null;
        control.deployment = false;
        control.station = new StationChoice(place, 0, beacon.cell(), id);
        control.beacon = id;
        control.recall = null;
        control.stage = TransportStage.TARGETING;
        control.capacitor = 0;
        control.energizeRequested = false;
        control.selfDeadline = -1;
        control.selfRider = null;
        control.lastFault = null;
        return Optional.empty();
    }

    /**
     * Extraction from a beacon (plan section 5.9; the owner's decision): the one person standing on it is beamed to a
     * free pad of this ship, as a remote beam-up, when they crew this ship or the beacon's owner. Standing on your own
     * side's beacon is the asking; a stranger or a hostile standing on it is never taken.
     *
     * @param ship the ship
     * @param core the installation's core, whose console asked
     * @param id the beacon
     * @param tick the server tick
     * @return why not, if refused
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public Optional<TransportFaultCode> extractAtBeacon(ShipHandle ship, ComponentKey core, UUID id, long tick) {
        Objects.requireNonNull(id, "id");
        Optional<BeaconInReach> found = beaconsInReach(ship, core).stream()
                .filter(candidate -> candidate.beacon().id().equals(id)).findFirst();
        if (found.isEmpty()) {
            return Optional.of(TransportFaultCode.OUT_OF_RANGE);
        }
        TransportBeacons.Beacon beacon = found.orElseThrow().beacon();
        if (!beacon.state().usable()) {
            return Optional.of(TransportFaultCode.BEACON_OFFLINE);
        }
        List<UUID> standing = new ArrayList<>();
        if (beacon.onShip()) {
            Optional<ShipHandle> on = ports.directory().isEmpty() ? Optional.empty()
                    : Optional.of(ports.directory().orElseThrow().resolve(beacon.ship().orElseThrow()))
                            .filter(ShipResult::isAvailable).map(ShipResult::orElseThrow);
            if (beacon.ship().orElseThrow().equals(ship.ship())) {
                on = Optional.of(ship);
            }
            if (on.isEmpty()) {
                return Optional.of(TransportFaultCode.TARGET_NOT_READY);
            }
            ports.passengers().standingOn(on.orElseThrow(), beacon.cell())
                    .forEach(passenger -> standing.add(passenger.actor()));
        } else {
            BlockCell feet = new BlockCell(beacon.cell().x(), beacon.cell().y() + 1, beacon.cell().z());
            standing.addAll(stations.standingAt(beacon.dimension().orElseThrow(), feet));
        }
        if (standing.isEmpty()) {
            return Optional.of(TransportFaultCode.NO_PASSENGER);
        }
        if (standing.size() > 1) {
            return Optional.of(TransportFaultCode.PAD_OBSTRUCTED);
        }
        UUID person = standing.get(0);
        boolean ours = crew.crew(person, ship.ship())
                || beacon.owner().filter(owner -> crew.crew(person, owner)).isPresent();
        if (!ours) {
            return Optional.of(TransportFaultCode.NOT_AUTHORIZED);
        }
        // Plan section 5.5: a beacon transport is an advanced operation, run only by an installation with a buffer.
        return recall(ship, person, TransportOperationKind.REMOTE_BEAM_UP, tick, true);
    }

    // --------------------------------------------------------------------------------------------- stations

    /** How long one step's demand holds a chosen station realized, ticks: two seconds past the last step. */
    public static final long STATION_HOLD_TICKS = 40;
    /** The most stations a console is offered. */
    public static final int MAX_STATIONS = 8;

    /**
     * A chosen station and its site.
     *
     * @param station the station
     * @param site the chosen site's id in its catalog, or -1 while only the station is chosen
     * @param floor that site's floor cell, world space, or null
     */
    private record StationChoice(TransportStations.Station station, int site, BlockCell floor, UUID beacon) {

        StationChoice(TransportStations.Station station, int site, BlockCell floor) {
            this(station, site, floor, null);
        }
    }

    /**
     * Tells the operations which stations and derelicts there are and where their sites are (T15, Amendment 22).
     *
     * @param world the stations and their blocks
     * @param sites their site catalog, ticked by the caller
     */
    public void useStations(TransportStations world, StationSiteCatalog sites) {
        this.stations = Objects.requireNonNull(world, "world");
        this.stationSites = Objects.requireNonNull(sites, "sites");
    }

    /** @return the station site catalog */
    public StationSiteCatalog stationSites() {
        return stationSites;
    }

    /**
     * @param ship an installation's ship
     * @param core its core
     * @return the stations within its reach, nearest first, at most {@link #MAX_STATIONS}
     */
    public List<TransportStations.Station> stationsInReach(ShipHandle ship, ComponentKey core) {
        Optional<TransporterSystem.InstallationView> view = system.installationOf(ship.ship(), core);
        ShipResult<ShipFrame> frame = ports.state().frameOf(ship);
        if (view.isEmpty() || !frame.isAvailable()) {
            return List.of();
        }
        TransporterInstallations.Installation installation = view.orElseThrow().installation();
        double range = LockQualityMath.effectiveRange(installation.tuning().rangeMetres(), installation.hasBuffer());
        return stations.near(frame.orElseThrow().dimension(), frame.orElseThrow().worldAnchor(), range,
                MAX_STATIONS);
    }

    /**
     * @param station a station
     * @return whether it is built and resident now
     */
    public boolean stationReady(TransportStations.Station station) {
        return stations.ready(station);
    }

    /**
     * Chooses a station or derelict as an installation's destination (plan section 8, mode 5; ADR-0152 Amendment
     * 22). With no site, the station alone is chosen: it is held realized (cause {@code TRANSPORT_DESTINATION}) and
     * its sites catalogued, so they can be offered. With a site, one passenger goes from the chosen source pad to it.
     * An unrealized or unloaded station refuses a site with {@code TARGET_NOT_READY}; a landing in vacuum is offered
     * only once acknowledged and taken only by a sealed suit, as on a ship.
     *
     * @param ship the ship
     * @param core the installation's core
     * @param sourcePad the pad the passenger leaves from
     * @param station the station's key, as the console was told it
     * @param site a site's id in the station's catalog, or -1 for the station alone
     * @return why not, if refused
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public Optional<TransportFaultCode> selectStation(ShipHandle ship, ComponentKey core, ComponentKey sourcePad,
            dev.voidcraft.model.celestial.CelestialKey station, int site) {
        Objects.requireNonNull(sourcePad, "sourcePad");
        Objects.requireNonNull(station, "station");
        Optional<TransporterSystem.InstallationView> view = system.installationOf(ship.ship(), core);
        if (view.isEmpty()) {
            return Optional.of(TransportFaultCode.CORE_OFFLINE);
        }
        Control control = control(ship.ship(), core);
        if (control.inSequence() || control.abduction != null) {
            return refuse(control, TransportFaultCode.OPERATION_IN_PROGRESS);
        }
        if (pad(view.orElseThrow().installation(), sourcePad).isEmpty()) {
            return refuse(control, TransportFaultCode.STALE_OPERATION);
        }
        Optional<TransportStations.Station> found = stationsInReach(ship, core).stream()
                .filter(candidate -> candidate.key().equals(station)).findFirst();
        if (found.isEmpty()) {
            return refuse(control, TransportFaultCode.OUT_OF_RANGE);
        }
        BlockCell floor = null;
        if (site >= 0) {
            if (!stations.ready(found.orElseThrow())) {
                return refuse(control, TransportFaultCode.TARGET_NOT_READY);
            }
            Optional<StationSiteCatalog.Site> chosen = stationSites.catalogOf(station)
                    .flatMap(catalog -> catalog.site(site));
            if (chosen.isEmpty()) {
                return refuse(control, TransportFaultCode.TARGET_NOT_READY);
            }
            floor = chosen.orElseThrow().floor();
            Optional<TransportFaultCode> landing = stationLandingFault(found.orElseThrow(), floor);
            if (landing.isPresent()) {
                return refuse(control, landing.orElseThrow());
            }
            if (spaceDimension.test(found.orElseThrow().dimension()) && !control.vacuumAcknowledged) {
                // Plan section 7.2: a station in space is vacuum, offered only once the operator acknowledged it.
                return refuse(control, TransportFaultCode.VACUUM_NOT_ACKNOWLEDGED);
            }
        }
        control.sourcePad = sourcePad;
        control.destinationShip = ship.ship();
        control.destinationPad = null;
        control.destinationSite = null;
        control.deployment = false;
        control.station = new StationChoice(found.orElseThrow(), floor == null ? -1 : site, floor);
        control.recall = null;
        control.stage = TransportStage.TARGETING;
        control.capacitor = 0;
        control.energizeRequested = false;
        control.selfDeadline = -1;
        control.selfRider = null;
        control.lastFault = null;
        stations.demand(found.orElseThrow(), STATION_HOLD_TICKS);
        stationSites.request(found.orElseThrow(), lastTick);
        return Optional.empty();
    }

    /**
     * How a station site is offered now (plan section 7.2's colours): RED when it cannot be landed on or is beyond
     * reach, AMBER for vacuum (a station in space), GREEN otherwise.
     *
     * @param ship an installation's ship
     * @param core its core
     * @param station the station
     * @param floor the site's floor, world space
     * @return its colour and reasons
     */
    public SiteVerdict evaluateStationSite(ShipHandle ship, ComponentKey core, TransportStations.Station station,
            BlockCell floor) {
        java.util.Set<LandingMarkerReason> reasons = java.util.EnumSet.noneOf(LandingMarkerReason.class);
        Optional<TransportFaultCode> landing = stationLandingFault(station, floor);
        landing.ifPresent(fault -> reasons.add(fault == TransportFaultCode.DESTINATION_OCCUPIED
                ? LandingMarkerReason.OCCUPIED : LandingMarkerReason.OBSTRUCTED));
        Optional<TransporterSystem.InstallationView> view = system.installationOf(ship.ship(), core);
        ShipResult<ShipFrame> frame = ports.state().frameOf(ship);
        if (view.isPresent() && frame.isAvailable()) {
            TransporterInstallations.Installation installation = view.orElseThrow().installation();
            double reach = LockQualityMath.effectiveRange(installation.tuning().rangeMetres(),
                    installation.hasBuffer());
            if (distance(frame.orElseThrow().worldAnchor(), stationSlot(floor)) > reach) {
                reasons.add(LandingMarkerReason.OUT_OF_RANGE);
            }
        }
        if (spaceDimension.test(station.dimension())) {
            reasons.add(LandingMarkerReason.VACUUM);
        }
        boolean red = reasons.contains(LandingMarkerReason.OBSTRUCTED) || reasons.contains(LandingMarkerReason.OCCUPIED)
                || reasons.contains(LandingMarkerReason.OUT_OF_RANGE);
        LandingMarkerColour colour = red ? LandingMarkerColour.RED
                : reasons.contains(LandingMarkerReason.VACUUM) ? LandingMarkerColour.AMBER : LandingMarkerColour.GREEN;
        return new SiteVerdict(colour, reasons);
    }

    /** A station site a person may land on now: a floor, two clear cells over it, nobody standing there. */
    private Optional<TransportFaultCode> stationLandingFault(TransportStations.Station station, BlockCell floor) {
        BlockCell feet = new BlockCell(floor.x(), floor.y() + 1, floor.z());
        BlockCell head = new BlockCell(floor.x(), floor.y() + 2, floor.z());
        if (!stations.floor(station.dimension(), floor) || !stations.clear(station.dimension(), feet)
                || !stations.clear(station.dimension(), head)) {
            return Optional.of(TransportFaultCode.DESTINATION_UNSAFE);
        }
        if (stations.occupied(station.dimension(), feet)) {
            return Optional.of(TransportFaultCode.DESTINATION_OCCUPIED);
        }
        return Optional.empty();
    }

    private static WorldPoint stationSlot(BlockCell floor) {
        return new WorldPoint(floor.x() + 0.5, floor.y() + 1.0, floor.z() + 0.5);
    }

    /** A station's lock: the source pad's slot to the site (or, before one is chosen, the station's centre). */
    private double stationQuality(ShipHandle ship, TransporterInstallations.Installation installation,
            Control control) {
        Optional<ComponentRecord> source = pad(installation, control.sourcePad);
        ShipResult<ShipFrame> frame = ports.state().frameOf(ship);
        if (source.isEmpty() || !TransporterInstallations.inService(source.orElseThrow()) || !frame.isAvailable()) {
            control.distance = 0;
            return 0.0;
        }
        StationChoice choice = control.station;
        WorldPoint end = choice.floor() != null ? stationSlot(choice.floor()) : choice.station().centre();
        control.distance = distance(frame.orElseThrow().toWorld(slot(source.orElseThrow())), end);
        if (choice.floor() == null) {
            // The station alone is chosen: there is nothing to lock on until a site is.
            return 0.0;
        }
        Optional<TransportFaultCode> unready = choice.beacon() != null ? beaconFault(choice.beacon())
                : stations.ready(choice.station()) ? Optional.empty()
                        : Optional.of(TransportFaultCode.TARGET_NOT_READY);
        if (unready.isPresent()) {
            control.lastFault = unready.orElseThrow();
            return 0.0;
        }
        TransporterTuning tuning = installation.tuning();
        if (!installation.emitterOver().containsKey(source.orElseThrow().key())
                && tuning.grade() != ComponentGrade.LIGHT) {
            control.lastFault = TransportFaultCode.EMITTER_DAMAGED;
            return 0.0;
        }
        double hardware = installation.core().operatingState() == ComponentOperatingState.DEGRADED ? 0.8 : 1.0;
        if (source.orElseThrow().operatingState() == ComponentOperatingState.DEGRADED) {
            hardware *= 0.9;
        }
        double reach = LockQualityMath.effectiveRange(tuning.rangeMetres(), installation.hasBuffer());
        if (control.distance > reach) {
            control.lastFault = TransportFaultCode.OUT_OF_RANGE;
        }
        return LockQualityMath.quality(1.0, LockQualityMath.rangeFactor(control.distance, tuning.rangeMetres()),
                LockQualityMath.motionFactor(spinOf(ship), 0.0), hardware, 1.0, LockQualityMath.NO_EMITTER_FACTOR,
                installation.hasBuffer() ? LockQualityMath.BUFFER_FACTOR : 1.0);
    }

    /** Why a station landing cannot be taken now by a passenger: not built, the site, the vacuum and the suit. */
    private Optional<TransportFaultCode> stationFault(Control control, UUID passenger) {
        StationChoice choice = control.station;
        if (choice.floor() == null) {
            return Optional.of(TransportFaultCode.NO_TARGET);
        }
        if (choice.beacon() != null) {
            Optional<TransportFaultCode> offline = beaconFault(choice.beacon());
            if (offline.isPresent()) {
                return offline;
            }
        } else if (!stations.ready(choice.station())) {
            return Optional.of(TransportFaultCode.TARGET_NOT_READY);
        }
        Optional<TransportFaultCode> landing = choice.beacon() != null
                ? beaconLandingFault(choice.station().dimension(), choice.floor())
                : stationLandingFault(choice.station(), choice.floor());
        if (landing.isPresent()) {
            return landing;
        }
        if (spaceDimension.test(choice.station().dimension())) {
            if (!control.vacuumAcknowledged) {
                return Optional.of(TransportFaultCode.VACUUM_NOT_ACKNOWLEDGED);
            }
            if (!sealedSuit.test(passenger)) {
                return Optional.of(TransportFaultCode.VACUUM_UNSUITED);
            }
        }
        return Optional.empty();
    }

    /** At ENERGIZE: the passenger on the chosen source pad, the site once more, range and the way out. */
    private Optional<TransportFaultCode> beginStation(ShipHandle ship,
            TransporterInstallations.Installation installation, Control control, long tick) {
        Optional<ComponentRecord> source = pad(installation, control.sourcePad);
        ShipResult<ShipFrame> frame = ports.state().frameOf(ship);
        if (source.isEmpty() || !frame.isAvailable()) {
            return Optional.of(TransportFaultCode.STALE_OPERATION);
        }
        if (!frame.orElseThrow().dimension().equals(control.station.station().dimension())) {
            return Optional.of(TransportFaultCode.TARGET_NOT_READY);
        }
        List<TransportPassengerPort.Passenger> aboard = ports.passengers().standingOn(ship,
                source.orElseThrow().placement().cell());
        if (aboard.size() > 1) {
            return Optional.of(TransportFaultCode.PAD_OBSTRUCTED);
        }
        if (aboard.isEmpty()) {
            return Optional.of(TransportFaultCode.NO_PASSENGER);
        }
        TransportPassengerPort.Passenger rider = aboard.get(0);
        Optional<TransportFaultCode> fault = stationFault(control, rider.actor());
        if (fault.isPresent()) {
            return fault;
        }
        Leg leg = new Leg(rider.actor(), source.orElseThrow(), Landing.of(source.orElseThrow()), rider.yawDegrees(),
                null, new TransportAnchor.World(control.station.station().dimension(),
                        stationSlot(control.station.floor())));
        Optional<TransportFaultCode> reach = deploymentReach(ship, installation, List.of(leg), tick);
        if (reach.isPresent()) {
            return reach;
        }
        return startSequence(ship, installation, control, List.of(leg), TransportOperationKind.VOLUNTARY, tick);
    }

    /** P7 for a station: the passenger still on the pad, the station built, the site, the suit, range and shields. */
    private RelocationPlan planStation(ShipHandle ship, TransporterInstallations.Installation installation,
            Control control, long tick) {
        ShipResult<ShipFrame> frame = ports.state().frameOf(ship);
        if (!frame.isAvailable()) {
            control.lastFault = TransportFaultCode.TARGET_NOT_READY;
            return new RelocationPlan(control.operation, List.of(), tick);
        }
        List<Leg> legs = List.copyOf(control.legs.values());
        Optional<TransportFaultCode> reach = deploymentReach(ship, installation, legs, tick);
        if (reach.isPresent()) {
            TransportFaultCode fault = reach.orElseThrow();
            control.lastFault = fault == TransportFaultCode.SHIELD_BLOCKED_SOURCE
                    || fault == TransportFaultCode.SHIELD_BLOCKED_DESTINATION
                    || fault == TransportFaultCode.SHIELD_BLOCKED_PATH ? TransportFaultCode.SHIELD_RESTORED : fault;
            return new RelocationPlan(control.operation, List.of(), tick);
        }
        List<ActorMove> moves = new ArrayList<>();
        for (Leg leg : legs) {
            Optional<TransportPassengerPort.Passenger> where = ports.passengers().find(leg.actor(), ship);
            Optional<TransportFaultCode> fault = where.isEmpty() ? Optional.of(TransportFaultCode.ACTOR_DISCONNECTED)
                    : !standingOn(leg.source().placement().cell(), where.orElseThrow().feet())
                            ? Optional.of(TransportFaultCode.ACTOR_INTERRUPTED)
                            : stationFault(control, leg.actor());
            if (fault.isPresent()) {
                control.lastFault = fault.orElseThrow();
                control.legs.remove(leg.actor());
                continue;
            }
            // A station does not move: the passenger arrives at rest.
            moves.add(new ActorMove(leg.actor(), new TransportAnchor.Ship(ship.ship(), where.orElseThrow().feet()),
                    leg.exterior(), leg.exterior().feet(), new WorldVector(0, 0, 0), leg.exterior().dimension(),
                    leg.yaw()));
        }
        return new RelocationPlan(control.operation, moves, tick);
    }

    /**
     * Where a passenger lands: a pad, or a landing site's floor cell (Amendment 7).
     *
     * @param floor the cell they stand on top of
     * @param pad the pad, or null for a site
     */
    private record Landing(BlockCell floor, ComponentKey pad) {

        static Landing of(ComponentRecord pad) {
            return new Landing(pad.placement().cell(), pad.key());
        }

        static Landing site(BlockCell floor) {
            return new Landing(floor, null);
        }
    }

    /** Where a passenger stands on a landing: the middle of its floor cell's top. */
    private static ModelPoint slot(Landing landing) {
        BlockCell cell = landing.floor();
        return new ModelPoint(cell.x() + 0.5, cell.y() + 1.0, cell.z() + 0.5);
    }

    /** One installation's operation state. */
    private static final class Control {
        private final ComponentKey core;
        private boolean standby;
        private TransportStage stage;
        private ComponentKey sourcePad;
        private ShipKey destinationShip;
        private ComponentKey destinationPad;
        private BlockCell destinationSite;
        private Recall recall;
        /** An involuntary transport in flight (ADR-0156 D5), or null. */
        private Abduction abduction;
        /** The timing table of the operation in flight when it is not the installation's own, or null. */
        private TransportTimingProfile profile;
        private double quality;
        private double distance;
        private long requiredEnergy;
        private long capacitor;
        private long spentEnergy;
        private boolean energizeRequested;
        private long selfDeadline = -1;
        private ActorKey selfOperator;
        /** The operator a self-energize was granted for, until the sequence begins; null otherwise. */
        private ActorKey selfRider;
        /** The crew member who last chose, locked, or energized this installation, or null. */
        private ActorKey requester;
        private long sequenceStart = -1;
        private TransportOperationId operation;
        private boolean acknowledged;
        private boolean committed;
        private RelocationPlan plan;
        private final Map<UUID, Leg> legs = new LinkedHashMap<>();
        private long cooldownUntil;
        private TransportFaultCode lastFault;
        private long transports;
        /** Where the destination was last seen, for the load hold (plan section 7), or null when none is held. */
        private dev.voidcraft.model.space.WorldPoint holdAnchor;
        private dev.voidcraft.model.space.DimensionKey holdDimension;
        private boolean held;
        /** Whether the operator acknowledged a landing in vacuum (plan section 7.2), until the operation ends. */
        private boolean vacuumAcknowledged;
        /** Whether the chosen destination is open space beside the ship (T15, Amendment 21). */
        private boolean deployment;
        /** The chosen station and, once chosen, its site (T15, Amendment 22), or null. */
        private StationChoice station;
        /** The chosen beacon (Amendment 23), whether it is on a ship or off one, or null. */
        private UUID beacon;

        private Control(ComponentKey core) {
            this.core = core;
        }

        private boolean inSequence() {
            return stage != null && stage.isInSequence();
        }
    }

    /** A passenger of an operation, moved at most once. */
    private record Marker(TransportOperationId operation, UUID actor) {
    }
}
