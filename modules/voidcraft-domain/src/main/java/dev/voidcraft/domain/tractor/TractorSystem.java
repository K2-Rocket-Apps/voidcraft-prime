package dev.voidcraft.domain.tractor;

import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.component.ComponentListener;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.damage.DamageCommitObserver;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipLifecycleListener;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentEvent;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.telemetry.CausalConsumer;
import dev.voidcraft.model.telemetry.CausalKind;
import dev.voidcraft.model.telemetry.CausalOutcome;
import dev.voidcraft.model.telemetry.CausalSeverity;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.topology.InvalidationTopic;
import dev.voidcraft.model.tractor.TractorAim;
import dev.voidcraft.model.tractor.TractorAutoLevel;
import dev.voidcraft.model.tractor.TractorBehaviour;
import dev.voidcraft.model.tractor.TractorDockMath;
import dev.voidcraft.model.tractor.TractorEmitterExtension;
import dev.voidcraft.model.tractor.TractorEmitterPhase;
import dev.voidcraft.model.tractor.TractorEmitterSample;
import dev.voidcraft.model.tractor.TractorEmitterSwitch;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorGroupEventKind;
import dev.voidcraft.model.tractor.TractorMode;
import dev.voidcraft.model.tractor.TractorOrderRefusal;
import dev.voidcraft.model.tractor.TractorShipSettings;
import dev.voidcraft.model.tractor.TractorPowerHeatMath;
import dev.voidcraft.model.tractor.TractorSpringMath;
import dev.voidcraft.model.tractor.TractorTetherMath;
import dev.voidcraft.model.tractor.TractorTuning;
import dev.voidcraft.model.tractor.TractorWire;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * Authoritative tractor beams (ADR-0072): emitters, links, forces, power, heat, and every refusal
 * and break named.
 *
 * <p><b>Tick shape</b> (the plan's section 10, re-cited against the current bootstrap):
 * <ul>
 *   <li><b>P3</b> — a station handler stores a desired mode ({@link #requestMode}) or strength
 *       ({@link #setStrength}); {@link #declareDemand} reserves every engaged or engaging emitter's
 *       watts; after {@code FlightTickDriver.bind}, {@link #bind} pins the one physics view both
 *       ships of every link are solved against — the same pinned view propulsion reads (ADR-0002 G5).
 *   <li><b>P6</b> — {@link #solve}: reel, range, arc, served power, the spring and its load integral
 *       (ADR-0072 D13), strain and heat for every link, and each link's two wrenches into the
 *       {@link TractorWrenchLedger}. Breaks are
 *       staged, never committed here (ADR-0002 G3).
 *   <li><b>P7</b> — {@link #resolve}, after the locks advance: pending engages are resolved against
 *       the line of fire, the designation, the lock and the protection policy, and held links' lines
 *       are re-checked, all within a server-wide budget of {@code lineChecksPerTick} walks on a
 *       rotating cursor (ADR-0002 G7). Staged only.
 *   <li><b>P8</b> — {@link #commit}: latches and breaks become state, a breaking link's ledger
 *       entries are cleared before P10 can publish them, heat is written back per whole quantum,
 *       over-heat self-damage costs a health point, and every transition is journaled and told to
 *       the hooks (alerts).
 *   <li><b>P10</b> — {@code PropulsionSystem.publish} folds the ledger into each ship's one actuator
 *       frame (through {@link #ledger()}, an {@code ExternalWrenchSource}).
 * </ul>
 *
 * <p><b>Scale.</b> Work is proportional to links and to emitters with something to do — a pending
 * engage, a link, or residual heat — never to every emitter or every ship: an idle cold emitter holds
 * no state here at all. Line walks are budgeted server-wide.
 *
 * <p><b>Links are not persisted.</b> A restart, or any lifecycle transition of either ship, ends every
 * link that ship was part of; heat, strength and the tow length setting persist on the component.
 *
 * <p><b>Modes</b> (ADR-0081). HOLD, PULL and PUSH are ADR-0072's spring with its rest point carried rigidly
 * with the source. TOW is a one-sided tether at the crew's tow length ({@link TractorTetherMath}), reeled to
 * {@link #setTowLength}'s setting. DOCK leads the craft to a dock point {@link TractorDocks} names and turns
 * her to its attitude ({@link TractorDockMath}). The emitter's hold cone breaks a latched PULL or PUSH only:
 * a hold, a tow or a dock survives its ship turning the cone away from what it holds.
 */
@CalledOn(ThreadRole.GAME)
public final class TractorSystem
        implements ShipLifecycleListener, ComponentListener, DamageCommitObserver, TractorSettingsBook {

    private final ComponentRegistry components;
    private final TractorPowerPort power;
    private final TractorWrenchLedger ledger = new TractorWrenchLedger();
    private final Map<EmitterId, EmitterState> emitters = new LinkedHashMap<>();
    private final Map<Long, Link> links = new TreeMap<>();
    private final List<Link> latching = new ArrayList<>();
    private final List<TractorLinkHook.Event> events = new ArrayList<>();
    private final Map<ShipKey, ShipHandle> liveHandles = new LinkedHashMap<>();
    private final Map<ShipKey, ShipKinematics> views = new LinkedHashMap<>();
    /** The view the last bind pinned, for a crew order at an automatic level on a ship nothing of hers is bound for. */
    private ShipStatePort lastPinned;

    /** Each seat's newest refused order at its designation (the owner's Aeternum bug): at most one a seat. */
    private final Map<ObserverId, SeatRefusal> seatRefusals = new LinkedHashMap<>();

    /** No more seats than this are told at once; past it, a new refusal waits for old words to lapse. */
    private static final int MAXIMUM_SEAT_REFUSALS = 1024;

    /** How many refusals have been told, so the same refusal told again is new to its seat; not saved. */
    private long refusalsTold;
    private final Map<ShipKey, Long> journalSequences = new LinkedHashMap<>();
    private final List<TractorLinkHook> hooks = new ArrayList<>();
    private final List<TractorGroupHook> groupHooks = new ArrayList<>();
    private final List<TractorGroupEvent> groupEvents = new ArrayList<>();
    /** Per source ship, the tick each hull it held was last let go: tractor v2's quick start window. */
    private final Map<ShipKey, Map<ShipKey, Long>> heldRecently = new LinkedHashMap<>();
    /** The crew's switches on each emitter (tractor v2); kept while the emitter's state comes and goes. */
    private final Map<EmitterId, Switches> switches = new LinkedHashMap<>();
    /** Per source ship, the tick each hull last strained a beam off: tractor v2's "Can't hold her". */
    private final Map<ShipKey, Map<ShipKey, Long>> strainOuts = new LinkedHashMap<>();
    /** Tractor v2: one group for each hull a ship holds or is reaching for (plan section 3). */
    private final Map<GroupKey, Group> groups = new LinkedHashMap<>();
    /** Tractor v2: each ship's level; a ship not here is at {@link TractorTuning#DEFAULT_AUTO_LEVEL}. */
    private final Map<ShipKey, TractorAutoLevel> autoLevels = new LinkedHashMap<>();
    /** Tractor v2: kept switches read from a ship's store, waiting for an emitter on that cell. */
    private final Map<ShipKey, Map<BlockCell, TractorShipSettings.EmitterSwitches>> waitingSwitches =
            new LinkedHashMap<>();
    /** Tractor v2: each ship's auto catch list, the ship and the mode she is caught in. */
    private final Map<ShipKey, Map<ShipKey, TractorMode>> catchLists = new LinkedHashMap<>();
    /** Tractor v2: each listed ship's last auto catch try. */
    private final Map<GroupKey, CatchTry> catchTries = new LinkedHashMap<>();
    private TractorCatchConsent catchConsent = TractorCatchConsent.NONE;
    /** Ships whose kept settings changed since their store last wrote them. */
    private final Set<ShipKey> settingsDirty = new java.util.LinkedHashSet<>();
    /** Retired ships whose store still has a file to delete. */
    private final Set<ShipKey> settingsRetired = new java.util.LinkedHashSet<>();
    /** The tick {@link #planGroups} is planning, for the searches it makes. */
    private long simulationTick;
    private Optional<TractorLineOfFire> lineOfFire = Optional.empty();
    private TractorProtection protection = TractorProtection.DENY_ALL;
    /** The most emitters one {@link #requestModeAll} order considers. */
    public static final int MAXIMUM_EMITTERS_PER_ORDER = 64;

    private TractorDesignations designations = TractorDesignations.NONE;
    private TractorDocks docks = TractorDocks.NONE;
    private Optional<BoundedCausalJournal> journal = Optional.empty();
    private long nextLinkId = 1L;
    private long cursor;
    private int lineChecksLastTick;
    private long lineChecksTotal;
    private long hookFailures;

    /**
     * @param components the registry emitters are read from and heat is written to
     * @param power how emitters reserve and learn their watts
     */
    public TractorSystem(ComponentRegistry components, TractorPowerPort power) {
        this.components = Objects.requireNonNull(components, "components");
        this.power = Objects.requireNonNull(power, "power");
    }

    // -----------------------------------------------------------------
    // Composition
    // -----------------------------------------------------------------

    /**
     * Installs ADR-0148's tractor resistance: a polarized target hull takes a share of every beam's force off.
     * Without it no hull resists.
     *
     * @param port the hull field system
     */
    public void useResistance(TractorResistancePort port) {
        this.resistance = Objects.requireNonNull(port, "port");
    }

    /**
     * Installs the line-of-fire check.
     *
     * @param line the check
     */
    public void useLineOfFire(TractorLineOfFire line) {
        this.lineOfFire = Optional.of(Objects.requireNonNull(line, "line"));
    }

    /**
     * Installs the protection question. The default refuses everything.
     *
     * @param policy the protection
     */
    public void useProtection(TractorProtection policy) {
        this.protection = Objects.requireNonNull(policy, "policy");
    }

    /**
     * Installs how a seat's designation is resolved. The default resolves nothing.
     *
     * @param resolver the designations
     */
    public void useDesignations(TractorDesignations resolver) {
        this.designations = Objects.requireNonNull(resolver, "resolver");
    }

    /**
     * Installs where DOCK beams may lead craft. The default knows no dock point, so every DOCK is refused
     * {@code NO_DOCK_POINT}.
     *
     * @param dockPoints the dock points
     */
    public void useDocks(TractorDocks dockPoints) {
        this.docks = Objects.requireNonNull(dockPoints, "dockPoints");
    }

    /**
     * Installs the causal journal transitions are appended to.
     *
     * @param causal the journal
     */
    public void useJournal(BoundedCausalJournal causal) {
        this.journal = Optional.of(Objects.requireNonNull(causal, "causal"));
    }

    /**
     * Subscribes to every committed transition. A composition-root activity, before the first tick.
     *
     * @param hook the subscriber
     */
    public void addLinkHook(TractorLinkHook hook) {
        hooks.add(Objects.requireNonNull(hook, "hook"));
    }

    /**
     * Subscribes to every committed group event (tractor v2). A composition-root activity, before the first tick.
     *
     * @param hook the subscriber
     */
    public void addGroupHook(TractorGroupHook hook) {
        groupHooks.add(Objects.requireNonNull(hook, "hook"));
    }

    /** @return the ledger {@code PropulsionSystem} publishes from */
    public TractorWrenchLedger ledger() {
        return ledger;
    }

    // -----------------------------------------------------------------
    // P3: commands
    // -----------------------------------------------------------------

    /**
     * Stores one emitter's desired mode.
     *
     * <p>A release ends a held link at once, as {@code RELEASED_BY_CREW}, so no force is solved for
     * it this tick. An engage on an unlatched emitter becomes a pending engage resolved in P7; on a
     * latched one it changes only the mode — retargeting takes a release first.
     *
     * @param origin who asked; only {@link TractorCommandOrigin#SERVER} is honoured
     * @param ship the incarnation the command was admitted for
     * @param emitter the emitter
     * @param mode the desired mode
     * @param aim how an engage should find its target
     * @param observer the submitting seat's observer, for a designated engage
     * @param principal the attacking principal the station handler minted, for the protection policy
     * @param tick the ingesting tick
     * @return applied, or the named refusal
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public TractorCommandResult requestMode(
            TractorCommandOrigin origin,
            ShipHandle ship,
            ComponentKey emitter,
            TractorMode mode,
            TractorAim aim,
            Optional<ObserverId> observer,
            Optional<DamageProvenance> principal,
            TickStamp tick) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(emitter, "emitter");
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(aim, "aim");
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(principal, "principal");
        Objects.requireNonNull(tick, "tick");
        if (origin != TractorCommandOrigin.SERVER) {
            return TractorCommandResult.refused(TractorFaultCode.UNAUTHORIZED_ORIGIN, "client origin refused");
        }
        // A principal with no source ship (the world's environment actor, #287) is aboard no ship at all.
        if (principal.isPresent() && !principal.get().sourceShip().filter(ship.ship()::equals).isPresent()) {
            return TractorCommandResult.refused(TractorFaultCode.NO_EMITTER, "principal is aboard another ship");
        }
        observeHandle(ship);
        if (!ship.equals(liveHandles.get(ship.ship()))) {
            return TractorCommandResult.refused(TractorFaultCode.SOURCE_LIFECYCLE, "not the live incarnation");
        }
        Optional<TractorFaultCode> unusable = unusable(emitter, ship.ship());
        if (unusable.isPresent()) {
            return TractorCommandResult.refused(unusable.get(), emitter.toString());
        }
        EmitterId id = new EmitterId(ship.ship(), emitter);
        EmitterState state = stateOf(id);
        Link held = state.linkId == null ? null : links.get(state.linkId);
        if (mode == TractorMode.RELEASE) {
            dropPending(state, tick);
            cancelCycle(state, tick);
            if (held != null) {
                endNow(held, TractorFaultCode.RELEASED_BY_CREW, tick);
            }
            return TractorCommandResult.applied();
        }
        if (held != null) {
            if (held.mode == mode) {
                return TractorCommandResult.applied();
            }
            Optional<TractorFaultCode> refused = changeMode(held, mode, state, tick);
            if (refused.isPresent()) {
                return TractorCommandResult.refused(refused.get(), "DOCK");
            }
            events.add(event(TractorLinkHook.Kind.MODE_CHANGED, held, Optional.empty(), tick));
            return TractorCommandResult.applied();
        }
        if (state.tripped) {
            return TractorCommandResult.refused(TractorFaultCode.EMITTER_OVERHEATED, "cooling below warning");
        }
        Optional<TractorFaultCode> cycle = cycleRefusal(state, tick);
        if (cycle.isPresent()) {
            return TractorCommandResult.refused(cycle.get(), "the emitter's cycle");
        }
        if (aim == TractorAim.DESIGNATED && observer.isEmpty()) {
            return TractorCommandResult.refused(TractorFaultCode.NO_DESIGNATION, "the seat holds no knowledge");
        }
        if (keepsLock(state, mode, aim, observer)) {
            return TractorCommandResult.applied();
        }
        dropPending(state, tick);
        // A press with another aim keeps the charge; its hull is acquired again in P7.
        state.locked = null;
        state.pending = new Pending(mode, aim, observer, principal, ship, tick);
        return TractorCommandResult.applied();
    }

    /**
     * Stores one desired mode for every emitter aboard a ship that can carry it out: the Operations console's
     * master keys (ADR-0119 Amendment 1), so the crew order "hold it" once instead of once per emitter.
     *
     * <p>Release lets go of everything the ship holds. An engage is decided emitter by emitter, the server's
     * choice and not the console's:
     *
     * <ul>
     *   <li>an emitter already holding the order's target (any hull, for a boresight order) changes mode on that
     *       link, as {@link #requestMode} does; one holding some other hull is left alone, since retargeting
     *       takes a release first;
     *   <li>an idle emitter is given a pending engage, as one key press would give it, and P7 aims it. One whose
     *       aim turns out to be out of range, outside its cone or blocked stands by instead of failing, so only
     *       the emitters in position latch; when none of the order's emitters latches, each says why exactly as
     *       a single press would have.
     * </ul>
     *
     * <p>A designated order whose designation does not resolve now is refused as a whole, by name, rather than
     * queued on every emitter to fail the same way. At most {@value #MAXIMUM_EMITTERS_PER_ORDER} emitters are
     * considered, in component-key order; the per-ship link cap still bounds what latches.
     *
     * @param origin who asked; only {@link TractorCommandOrigin#SERVER} is honoured
     * @param ship the incarnation the command was admitted for
     * @param mode the desired mode
     * @param aim how an engage should find its target
     * @param observer the submitting seat's observer, for a designated engage
     * @param principal the attacking principal the station handler minted, for the protection policy
     * @param tick the ingesting tick
     * @return applied when at least one emitter took the order, otherwise the first named refusal
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public TractorCommandResult requestModeAll(
            TractorCommandOrigin origin,
            ShipHandle ship,
            TractorMode mode,
            TractorAim aim,
            Optional<ObserverId> observer,
            Optional<DamageProvenance> principal,
            TickStamp tick) {
        return toldToTheSeat(ship, aim == TractorAim.DESIGNATED ? observer : Optional.empty(), mode, tick,
                () -> orderAll(origin, ship, mode, aim, observer, principal, tick));
    }

    private TractorCommandResult orderAll(TractorCommandOrigin origin, ShipHandle ship, TractorMode mode,
            TractorAim aim, Optional<ObserverId> observer, Optional<DamageProvenance> principal, TickStamp tick) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(aim, "aim");
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(principal, "principal");
        Objects.requireNonNull(tick, "tick");
        if (origin != TractorCommandOrigin.SERVER) {
            return TractorCommandResult.refused(TractorFaultCode.UNAUTHORIZED_ORIGIN, "client origin refused");
        }
        if (principal.isPresent() && !principal.get().sourceShip().filter(ship.ship()::equals).isPresent()) {
            return TractorCommandResult.refused(TractorFaultCode.NO_EMITTER, "principal is aboard another ship");
        }
        observeHandle(ship);
        if (!ship.equals(liveHandles.get(ship.ship()))) {
            return TractorCommandResult.refused(TractorFaultCode.SOURCE_LIFECYCLE, "not the live incarnation");
        }
        Optional<ShipKey> designated = Optional.empty();
        if (mode.engages() && aim == TractorAim.DESIGNATED) {
            if (observer.isEmpty()) {
                return TractorCommandResult.refused(TractorFaultCode.NO_DESIGNATION, "the seat holds no knowledge");
            }
            TractorDesignations.Resolution resolution = designations.resolve(observer.get(), ship, tick);
            if (resolution.refusal().isPresent()) {
                return TractorCommandResult.refused(resolution.refusal().get(), "designation");
            }
            designated = resolution.target();
        }
        List<ComponentRecord> records =
                new ArrayList<>(components.byCapability(ship.ship(), TractorTypes.TRACTOR_EMITTER));
        records.sort((a, b) -> Long.compare(a.key().value(), b.key().value()));
        Volley volley = new Volley();
        if (aim == TractorAim.DESIGNATED) {
            volley.observer = observer;
            volley.ship = ship;
            volley.target = designated;
        }
        int applied = 0;
        Optional<TractorFaultCode> first = Optional.empty();
        for (int index = 0; index < Math.min(MAXIMUM_EMITTERS_PER_ORDER, records.size()); index++) {
            ComponentKey emitter = records.get(index).key();
            Optional<TractorFaultCode> unusable = unusable(emitter, ship.ship());
            if (unusable.isPresent()) {
                first = first.or(() -> unusable);
                continue;
            }
            EmitterState state = stateOf(new EmitterId(ship.ship(), emitter));
            Link held = state.linkId == null ? null : links.get(state.linkId);
            if (mode == TractorMode.RELEASE) {
                dropPending(state, tick);
                cancelCycle(state, tick);
                if (held != null) {
                    endNow(held, TractorFaultCode.RELEASED_BY_CREW, tick);
                }
                applied++;
                continue;
            }
            if (held != null) {
                if (designated.isPresent() && !designated.get().equals(held.target.ship())) {
                    continue;
                }
                if (held.mode != mode) {
                    Optional<TractorFaultCode> refused = changeMode(held, mode, state, tick);
                    if (refused.isPresent()) {
                        first = first.or(() -> refused);
                        continue;
                    }
                    events.add(event(TractorLinkHook.Kind.MODE_CHANGED, held, Optional.empty(), tick));
                }
                applied++;
                continue;
            }
            if (state.tripped) {
                first = first.or(() -> Optional.of(TractorFaultCode.EMITTER_OVERHEATED));
                continue;
            }
            Optional<TractorFaultCode> cycle = cycleRefusal(state, tick);
            if (cycle.isPresent()) {
                first = first.or(() -> cycle);
                continue;
            }
            if (keepsLock(state, mode, aim, observer)) {
                applied++;
                continue;
            }
            dropPending(state, tick);
            state.locked = null;
            state.pending = new Pending(mode, aim, observer, principal, ship, tick, volley);
            volley.outstanding++;
            applied++;
        }
        if (applied > 0) {
            return TractorCommandResult.applied();
        }
        return TractorCommandResult.refused(first.orElse(TractorFaultCode.NO_EMITTER), "no emitter took the order");
    }

    /**
     * Changes a held link's mode (ADR-0081). Entering DOCK asks {@link TractorDocks} where to lead the craft
     * and is refused, the link unchanged, when there is nowhere. Entering TOW takes the emitter's tow length
     * setting, if it has one, as the length the tether reels to. Leaving TOW or DOCK for a hold, a pull or a
     * push re-captures the rest point where the target is now, so a hold does not yank a hull that swung on
     * a tether back to where it was latched. Every change between these families starts the load integral
     * afresh, because it is taken up along a different axis.
     */
    private Optional<TractorFaultCode> changeMode(Link held, TractorMode mode, EmitterState state, TickStamp tick) {
        boolean wasShaped = held.mode == TractorMode.TOW || held.mode == TractorMode.DOCK;
        if (mode == TractorMode.DOCK) {
            TractorDocks.Resolution dock = docks.resolve(held.source, held.emitter, held.target);
            if (dock.refusal().isPresent()) {
                state.lastFault = dock.refusal().get();
                state.lastFaultTick = tick.tick();
                events.add(new TractorLinkHook.Event(TractorLinkHook.Kind.REFUSED, held.id, held.source.ship(),
                        held.emitterId.emitter(), Optional.of(held.target.ship()), TractorMode.DOCK, dock.refusal(),
                        strainPermille(held), tick));
                return dock.refusal();
            }
            held.dock = new DockState(dock.point().orElseThrow());
            held.lengthTarget = Double.NaN;
        } else if (mode == TractorMode.TOW) {
            held.dock = null;
            held.lengthTarget = towSettingOf(held.emitterId);
            if (held.mode == TractorMode.DOCK) {
                held.holdLength = held.beamLength;
            }
        } else if (wasShaped) {
            held.dock = null;
            held.lengthTarget = Double.NaN;
            recapture(held);
        }
        if (wasShaped || mode == TractorMode.TOW || mode == TractorMode.DOCK) {
            held.loadIntegral = TractorSpringMath.FRESH_LOAD;
            held.dockIntegral = null;
        }
        held.mode = mode;
        return Optional.empty();
    }

    /** A hold's rest point re-taken where the target is now: its direction and length off the emitter. */
    private void recapture(Link held) {
        ShipKinematics sourceView = views.get(held.source.ship());
        ShipKinematics targetView = views.get(held.target.ship());
        if (sourceView == null || targetView == null) {
            held.holdLength = held.beamLength;
            return;
        }
        WorldVector beam = targetView.frame().toWorld(held.attachment).minus(sourceView.frame().toWorld(held.emitter));
        double length = beam.length();
        if (length >= TractorLineOfFire.MIN_CHECKED_LENGTH_METRES) {
            held.holdDirection = normalised(sourceView.frame().toModel(beam));
            held.holdLength = length;
        }
    }

    /** The emitter's tow length setting in metres, clamped into its class, or NaN when none is set. */
    private double towSettingOf(EmitterId id) {
        ComponentResult<ComponentRecord> found = components.get(id.emitter(), id.ship());
        if (!found.isAvailable() || !TractorTypes.isEmitter(found.orElseThrow().typeId())) {
            return Double.NaN;
        }
        TractorEmitterExtension extension = extensionOf(found.orElseThrow());
        if (!extension.hasTowLength()) {
            return Double.NaN;
        }
        return clampTowLength(tuningOf(found.orElseThrow()), extension.towLengthMetres());
    }

    /**
     * A tow length clamped into an emitter class's reach: no shorter than the standoff a pull reels to, no
     * longer than its range.
     *
     * @param tuning the emitter's class
     * @param metres the length asked for
     * @return the length the tether is set to
     */
    public static double clampTowLength(TractorTuning tuning, double metres) {
        Objects.requireNonNull(tuning, "tuning");
        return Math.max(tuning.behaviour().minStandoffMetres(), Math.min(tuning.rangeMetres(), metres));
    }

    /**
     * Stores one emitter's tow length setting on its component (ADR-0081 D2), clamped to its class's
     * standoff and range; a TOW link the emitter holds reels its tether to it at the reel rate.
     *
     * @param origin who asked; only {@link TractorCommandOrigin#SERVER} is honoured
     * @param ship the incarnation
     * @param emitter the emitter
     * @param decimetres the length asked for, tenths of a metre, 1 to
     *     {@value TractorEmitterExtension#MAX_TOW_LENGTH_DECIMETRES}
     * @param tick the ingesting tick
     * @return applied, or the named refusal
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public TractorCommandResult setTowLength(
            TractorCommandOrigin origin, ShipHandle ship, ComponentKey emitter, int decimetres, TickStamp tick) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(emitter, "emitter");
        Objects.requireNonNull(tick, "tick");
        if (origin != TractorCommandOrigin.SERVER) {
            return TractorCommandResult.refused(TractorFaultCode.UNAUTHORIZED_ORIGIN, "client origin refused");
        }
        if (decimetres < 1 || decimetres > TractorEmitterExtension.MAX_TOW_LENGTH_DECIMETRES) {
            return TractorCommandResult.refused(TractorFaultCode.NO_EMITTER, "tow length out of range");
        }
        ComponentResult<ComponentRecord> found = components.get(emitter, ship.ship());
        if (!found.isAvailable() || !TractorTypes.isEmitter(found.orElseThrow().typeId())) {
            return TractorCommandResult.refused(TractorFaultCode.NO_EMITTER, emitter.toString());
        }
        ComponentRecord record = found.orElseThrow();
        double clamped = clampTowLength(tuningOf(record), decimetres / 10.0);
        int stored = (int) Math.round(clamped * 10.0);
        TractorEmitterExtension extension = extensionOf(record);
        EmitterState state = emitters.get(new EmitterId(ship.ship(), emitter));
        Link held = state == null || state.linkId == null ? null : links.get(state.linkId);
        if (held != null && held.mode == TractorMode.TOW) {
            held.lengthTarget = stored / 10.0;
        }
        if (extension.towLengthDecimetres() == stored) {
            return TractorCommandResult.applied();
        }
        ComponentResult<ComponentRecord> updated = components.update(
                record.key(), ship.ship(), record.revision(), record.health(), record.operatingState(),
                Optional.of(extension.withTowLength(stored)), ComponentCause.EXPLICIT_MUTATION, tick);
        return updated.isAvailable()
                ? TractorCommandResult.applied()
                : TractorCommandResult.refused(TractorFaultCode.NO_EMITTER, "component refused the update");
    }

    /**
     * Steps one emitter's tow length from where it stands now (ADR-0081 D2): its setting, or, when the crew
     * never made one, the tether a TOW link holds, or else the class's standoff, the shortest a tow may be.
     * Clamped into the class's standoff and range, as a setting is.
     *
     * @param origin who asked; only {@link TractorCommandOrigin#SERVER} is honoured
     * @param ship the incarnation
     * @param emitter the emitter
     * @param stepDecimetres the step, positive for longer
     * @param tick the ingesting tick
     * @return applied, or the named refusal
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public TractorCommandResult stepTowLength(
            TractorCommandOrigin origin, ShipHandle ship, ComponentKey emitter, int stepDecimetres, TickStamp tick) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(emitter, "emitter");
        if (origin != TractorCommandOrigin.SERVER) {
            return TractorCommandResult.refused(TractorFaultCode.UNAUTHORIZED_ORIGIN, "client origin refused");
        }
        ComponentResult<ComponentRecord> found = components.get(emitter, ship.ship());
        if (!found.isAvailable() || !TractorTypes.isEmitter(found.orElseThrow().typeId())) {
            return TractorCommandResult.refused(TractorFaultCode.NO_EMITTER, emitter.toString());
        }
        ComponentRecord record = found.orElseThrow();
        TractorTuning tuning = tuningOf(record);
        TractorEmitterExtension extension = extensionOf(record);
        double from;
        EmitterState state = emitters.get(new EmitterId(ship.ship(), emitter));
        Link held = state == null || state.linkId == null ? null : links.get(state.linkId);
        if (extension.hasTowLength()) {
            from = extension.towLengthMetres();
        } else if (held != null && held.mode == TractorMode.TOW) {
            from = held.holdLength;
        } else {
            from = tuning.behaviour().minStandoffMetres();
        }
        double next = clampTowLength(tuning, from + stepDecimetres / 10.0);
        int decimetres = (int) Math.max(1, Math.min(TractorEmitterExtension.MAX_TOW_LENGTH_DECIMETRES,
                Math.round(next * 10.0)));
        return setTowLength(origin, ship, emitter, decimetres, tick);
    }

    /**
     * Stores one emitter's strength setting on its component.
     *
     * @param origin who asked; only {@link TractorCommandOrigin#SERVER} is honoured
     * @param ship the incarnation
     * @param emitter the emitter
     * @param permille the new strength, 100..1000
     * @param tick the ingesting tick
     * @return applied, or the named refusal
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public TractorCommandResult setStrength(
            TractorCommandOrigin origin, ShipHandle ship, ComponentKey emitter, int permille, TickStamp tick) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(emitter, "emitter");
        Objects.requireNonNull(tick, "tick");
        if (origin != TractorCommandOrigin.SERVER) {
            return TractorCommandResult.refused(TractorFaultCode.UNAUTHORIZED_ORIGIN, "client origin refused");
        }
        if (permille < TractorEmitterExtension.MIN_STRENGTH_PERMILLE
                || permille > TractorEmitterExtension.MAX_STRENGTH_PERMILLE) {
            return TractorCommandResult.refused(TractorFaultCode.NO_EMITTER, "strength out of range");
        }
        ComponentResult<ComponentRecord> found = components.get(emitter, ship.ship());
        if (!found.isAvailable() || !TractorTypes.isEmitter(found.orElseThrow().typeId())) {
            return TractorCommandResult.refused(TractorFaultCode.NO_EMITTER, emitter.toString());
        }
        ComponentRecord record = found.orElseThrow();
        TractorEmitterExtension extension = extensionOf(record);
        if (extension.strengthPermille() == permille) {
            return TractorCommandResult.applied();
        }
        ComponentResult<ComponentRecord> updated = components.update(
                record.key(), ship.ship(), record.revision(), record.health(), record.operatingState(),
                Optional.of(extension.withStrength(permille)), ComponentCause.EXPLICIT_MUTATION, tick);
        return updated.isAvailable()
                ? TractorCommandResult.applied()
                : TractorCommandResult.refused(TractorFaultCode.NO_EMITTER, "component refused the update");
    }

    /**
     * Steps one emitter's strength from the setting it holds now, clamped into 100..1000 (Issue #276's
     * review): a console key's step lands where the setting is when the command drains, so two presses
     * before one drain are two steps.
     *
     * @param origin who asked; only {@link TractorCommandOrigin#SERVER} is honoured
     * @param ship the incarnation
     * @param emitter the emitter
     * @param stepPermille the step, positive for stronger
     * @param tick the ingesting tick
     * @return applied, or the named refusal
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public TractorCommandResult stepStrength(
            TractorCommandOrigin origin, ShipHandle ship, ComponentKey emitter, int stepPermille, TickStamp tick) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(emitter, "emitter");
        if (origin != TractorCommandOrigin.SERVER) {
            return TractorCommandResult.refused(TractorFaultCode.UNAUTHORIZED_ORIGIN, "client origin refused");
        }
        ComponentResult<ComponentRecord> found = components.get(emitter, ship.ship());
        if (!found.isAvailable() || !TractorTypes.isEmitter(found.orElseThrow().typeId())) {
            return TractorCommandResult.refused(TractorFaultCode.NO_EMITTER, emitter.toString());
        }
        int current = extensionOf(found.orElseThrow()).strengthPermille();
        int next = Math.max(TractorEmitterExtension.MIN_STRENGTH_PERMILLE,
                Math.min(TractorEmitterExtension.MAX_STRENGTH_PERMILLE, current + stepPermille));
        return setStrength(origin, ship, emitter, next, tick);
    }

    /**
     * Reserves this tick's watts for every emitter that is engaged or engaging.
     *
     * @param tick the declaring tick
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public void declareDemand(TickStamp tick) {
        Objects.requireNonNull(tick, "tick");
        for (EmitterState state : emitters.values()) {
            state.demandWatts = 0;
            ShipHandle ship;
            boolean ownDraw = false;
            if (state.linkId != null && links.containsKey(state.linkId)) {
                ship = links.get(state.linkId).source;
            } else if (state.machine != null && state.machine.drawsOwnPower()
                    && liveHandles.containsKey(state.id.ship())) {
                // Tractor v2: booting, open, charging, warm and closing each draw a share of the class's full draw.
                ship = liveHandles.get(state.id.ship());
                ownDraw = true;
            } else if (state.pending != null) {
                ship = state.pending.ship;
            } else {
                continue;
            }
            ComponentResult<ComponentRecord> found = components.get(state.id.emitter(), state.id.ship());
            if (!found.isAvailable() || !operational(found.orElseThrow())) {
                continue;
            }
            ComponentRecord record = found.orElseThrow();
            TractorTuning tuning = tuningOf(record);
            int demand = ownDraw
                    ? tuning.phaseDrawWatts(state.machine.phase(), extensionOf(record).strengthPermille())
                    : TractorPowerHeatMath.demandWatts(
                            tuning, extensionOf(record).strengthPermille(), state.lastLength);
            if (power.reserve(ship, record.key(), demand)) {
                state.demandWatts = demand;
            }
        }
    }

    /**
     * Pins the physics view every link's two ships are solved against this tick.
     *
     * <p>Only ships a link or a pending engage involves are read, and each through the same pinned
     * port propulsion bound — a tractor force and a thruster force on one ship are computed against
     * one answer.
     *
     * @param directory the active set
     * @param pinned the tick's pinned physics view
     */
    @CalledIn({TickPhase.P2_APPLY_STRUCTURE_EVENTS, TickPhase.P3_INGEST_COMMANDS})
    public void bind(ShipDirectory directory, ShipStatePort pinned) {
        Objects.requireNonNull(directory, "directory");
        Objects.requireNonNull(pinned, "pinned");
        views.clear();
        lastPinned = pinned;
        for (ShipHandle ship : directory.activeShips()) {
            observeHandle(ship);
        }
        for (Link link : links.values()) {
            bindOne(pinned, link.source);
            bindOne(pinned, link.target);
        }
        bindCatches(pinned);
        for (GroupKey key : groups.keySet()) {
            // A group outlives its beams by a few ticks (a snap, a warm lead waiting for help): it still has to see
            // both hulls to call anyone in.
            bindLive(pinned, key.source());
            bindLive(pinned, key.target());
        }
        for (EmitterState state : emitters.values()) {
            if (state.pending != null) {
                bindOne(pinned, state.pending.ship);
            }
            if (state.locked != null) {
                bindOne(pinned, state.locked.source);
                bindOne(pinned, state.locked.target);
            }
        }
    }

    private void bindLive(ShipStatePort pinned, ShipKey ship) {
        ShipHandle handle = liveHandles.get(ship);
        if (handle != null) {
            bindOne(pinned, handle);
        }
    }

    private void bindOne(ShipStatePort pinned, ShipHandle ship) {
        if (views.containsKey(ship.ship())) {
            return;
        }
        ShipResult<ShipKinematics> view = pinned.kinematicsOf(ship);
        if (view.isAvailable() && view.orElseThrow().ship().equals(ship)) {
            views.put(ship.ship(), view.orElseThrow());
        }
    }

    // -----------------------------------------------------------------
    // P6: forces
    // -----------------------------------------------------------------

    /**
     * Solves every link against the pinned view, fills the ledger, and advances heat and strain.
     *
     * @param tick the solving tick
     */
    @CalledIn(TickPhase.P6_SOLVE_SYSTEMS)
    public void solve(TickStamp tick) {
        Objects.requireNonNull(tick, "tick");
        // The beams on one hull in one mode share its load; a HOLD beside a PUSH on the same hull does not.
        Map<ShareKey, List<Prepared>> shared = new LinkedHashMap<>();
        for (Link link : links.values()) {
            if (link.breaking == null) {
                Prepared prepared = prepareLink(link, tick);
                if (prepared != null) {
                    shared.computeIfAbsent(new ShareKey(link.source.ship(), link.target.ship(), link.mode),
                            key -> new ArrayList<>()).add(prepared);
                }
            }
        }
        for (List<Prepared> members : shared.values()) {
            solveGroup(members, tick);
        }
        planGroups(tick);
        for (EmitterState state : new ArrayList<>(emitters.values())) {
            ComponentResult<ComponentRecord> found = components.get(state.id.emitter(), state.id.ship());
            if (!found.isAvailable() || !TractorTypes.isEmitter(found.orElseThrow().typeId())) {
                continue;
            }
            ComponentRecord record = found.orElseThrow();
            TractorBehaviour behaviour = tuningOf(record).behaviour();
            if (state.linkId == null) {
                // Tractor v2: a charge heats it, an open emitter (READY, WARM) keeps its heat, the rest cool.
                TractorEmitterPhase phase = state.machine == null ? TractorEmitterPhase.COLD : state.machine.phase();
                if (phase == TractorEmitterPhase.CHARGING) {
                    state.heat = Math.min(behaviour.heatCeiling(), state.heat + TractorTuning.CHARGING_HEAT_PER_TICK);
                } else if (phase != TractorEmitterPhase.READY && phase != TractorEmitterPhase.WARM
                        && state.heat > 0.0) {
                    state.heat = TractorPowerHeatMath.heatStep(state.heat, 0.0, behaviour);
                }
                state.tripped = TractorPowerHeatMath.tripped(state.heat, state.tripped, behaviour);
                state.damaging = TractorPowerHeatMath.damaging(state.heat, behaviour);
            }
            stepCycle(state, record, tick);
        }
    }

    // -----------------------------------------------------------------
    // Tractor v2: the emitter cycle
    // -----------------------------------------------------------------

    /** The emitter's cycle, made the first time it has something to do, cold or tripped from its saved state. */
    private TractorEmitterMachine machineOf(EmitterState state, ComponentRecord record, TickStamp tick) {
        if (state.machine == null) {
            state.machine = TractorEmitterMachine.restored(
                    tuningOf(record).cycle(), state.tripped, state.heat, switchedOff(state.id), tick.tick());
        }
        return state.machine;
    }

    /** Why the cycle refuses an engage now (tripped, no power), or empty. */
    private Optional<TractorFaultCode> cycleRefusal(EmitterState state, TickStamp tick) {
        ComponentResult<ComponentRecord> found = components.get(state.id.emitter(), state.id.ship());
        if (!found.isAvailable()) {
            return Optional.empty();
        }
        return machineOf(state, found.orElseThrow(), tick).engageRefusal();
    }

    /**
     * A press on an emitter already charging at a hull, with the same aim: the lock and the charge stand, and only
     * the mode it will latch in changes. A crew pressing again while it charges never loses the hull it has.
     */
    private boolean keepsLock(EmitterState state, TractorMode mode, TractorAim aim, Optional<ObserverId> observer) {
        Link locked = state.locked;
        if (locked == null || locked.order == null || locked.order.aim != aim
                || (aim == TractorAim.DESIGNATED && !locked.order.observer.equals(observer))) {
            return false;
        }
        if (mode == TractorMode.DOCK && locked.mode != TractorMode.DOCK) {
            return false;
        }
        if (mode != TractorMode.DOCK) {
            locked.dock = null;
        }
        if (mode == TractorMode.TOW && Double.isNaN(locked.lengthTarget)) {
            locked.lengthTarget = towSettingOf(state.id);
        }
        locked.mode = mode;
        return true;
    }

    /** The crew's Stay armed switch for this emitter. */
    private boolean stayArmed(EmitterState state) {
        Switches set = switches.get(state.id);
        return set != null && set.stayArmed;
    }

    /** Whether automatic re-latch is on for a mode on this emitter: its switch, else the spec's default. */
    private boolean autoReLatchOn(EmitterState state, TractorMode mode) {
        Switches set = switches.get(state.id);
        if (set != null && set.autoReLatch != null) {
            return set.autoReLatch && mode != TractorMode.RELEASE;
        }
        return TractorTuning.AUTO_RELATCH_MODES.contains(mode);
    }

    private boolean switchedOff(EmitterId id) {
        Switches set = switches.get(id);
        return set != null && set.off;
    }

    /**
     * Tractor v2's {@code tractor.group} (plan section 6.1): Engage or Release for the hull the seat designated.
     *
     * <ul>
     *   <li>Release lets go of every beam, charge and engage this ship has on that hull, and of no other;
     *   <li>an engage on a hull she already holds changes the mode of each beam on it;
     *   <li>otherwise, at {@link TractorAutoLevel#MANUAL}, it is the master order aimed at that hull
     *       ({@link #requestModeAll} with {@link TractorAim#DESIGNATED}); at an automatic level one lead goes, chosen
     *       among the emitters that bear on the hull by range and engage cone (warm on the hull first, then READY,
     *       then booting, then cold; cooler first, then key order), and the group calls help as the hull fights it.
     *       A lead whose line turns out blocked hands the order on to the next that bears, each at most once; an order
     *       none can bear on is refused at once, by the most useful reason ({@link #chooseLead}).
     * </ul>
     *
     * @param origin who asked; only {@link TractorCommandOrigin#SERVER} is honoured
     * @param ship the incarnation the command was admitted for
     * @param mode the mode, or {@link TractorMode#RELEASE}
     * @param observer the submitting seat's observer, whose designation names the hull
     * @param principal the attacking principal the station handler minted, for the protection policy
     * @param tick the ingesting tick
     * @return applied, or refused by name
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public TractorCommandResult requestGroup(TractorCommandOrigin origin, ShipHandle ship, TractorMode mode,
            Optional<ObserverId> observer, Optional<DamageProvenance> principal, TickStamp tick) {
        return toldToTheSeat(ship, observer, mode, tick,
                () -> orderGroup(origin, ship, mode, observer, principal, tick));
    }

    private TractorCommandResult orderGroup(TractorCommandOrigin origin, ShipHandle ship, TractorMode mode,
            Optional<ObserverId> observer, Optional<DamageProvenance> principal, TickStamp tick) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(principal, "principal");
        Objects.requireNonNull(tick, "tick");
        if (origin != TractorCommandOrigin.SERVER) {
            return TractorCommandResult.refused(TractorFaultCode.UNAUTHORIZED_ORIGIN, "client origin refused");
        }
        if (principal.isPresent() && !principal.get().sourceShip().filter(ship.ship()::equals).isPresent()) {
            return TractorCommandResult.refused(TractorFaultCode.NO_EMITTER, "principal is aboard another ship");
        }
        observeHandle(ship);
        if (!ship.equals(liveHandles.get(ship.ship()))) {
            return TractorCommandResult.refused(TractorFaultCode.SOURCE_LIFECYCLE, "not the live incarnation");
        }
        List<EmitterState> aboard = new ArrayList<>();
        for (EmitterState state : emitters.values()) {
            if (state.id.ship().equals(ship.ship())) {
                aboard.add(state);
            }
        }
        if (mode == TractorMode.RELEASE) {
            // Letting go needs no lock, and without a designation the group on her is nobody's: nothing to let go,
            // and nothing refused. A beam on a hull the seat does not designate is let go by its own key.
            Optional<ShipKey> hull = observer.flatMap(seat -> designations.designatedHull(seat, ship, tick));
            if (hull.isEmpty()) {
                return TractorCommandResult.applied();
            }
            release(aboard, ship, hull.get(), tick);
            return TractorCommandResult.applied();
        }
        if (observer.isEmpty()) {
            return TractorCommandResult.refused(TractorFaultCode.NO_DESIGNATION, "the seat holds no knowledge");
        }
        TractorDesignations.Resolution resolution = designations.resolve(observer.get(), ship, tick);
        if (resolution.refusal().isPresent() || resolution.target().isEmpty()) {
            return TractorCommandResult.refused(resolution.refusal().orElse(TractorFaultCode.NO_DESIGNATION),
                    "designation");
        }
        ShipKey target = resolution.target().get();
        int changed = 0;
        Optional<TractorFaultCode> first = Optional.empty();
        for (EmitterState state : aboard) {
            Link held = state.linkId == null ? null : links.get(state.linkId);
            if (held == null || held.breaking != null || !held.target.ship().equals(target)) {
                continue;
            }
            if (held.mode != mode) {
                Optional<TractorFaultCode> refused = changeMode(held, mode, state, tick);
                if (refused.isPresent()) {
                    first = first.or(() -> refused);
                    continue;
                }
                events.add(event(TractorLinkHook.Kind.MODE_CHANGED, held, Optional.empty(), tick));
            }
            changed++;
        }
        if (changed > 0) {
            return TractorCommandResult.applied();
        }
        if (first.isPresent()) {
            return TractorCommandResult.refused(first.get(), "mode change");
        }
        if (!autoLevelOf(ship.ship()).groups()) {
            return orderAll(origin, ship, mode, TractorAim.DESIGNATED, observer, principal, tick);
        }
        // A seat's new order ends its last one that is still looking for an emitter that bears; another seat's stands.
        for (EmitterState state : aboard) {
            if (state.pending != null && state.pending.lead != null && state.pending.observer.equals(observer)) {
                dropPending(state, tick);
            }
        }
        LeadChoice choice = chooseLead(ship, target, resolution.aimPoint().orElseThrow(), Set.of(), tick);
        if (choice.lead() == null) {
            tellSeat(observer.get(), ship.ship(), Optional.of(target),
                    TractorOrderRefusal.of(choice.reason(), choice.metres(), choice.reach(), choice.busy()), tick);
            return TractorCommandResult.refused(choice.reason(), "no emitter bears on her");
        }
        LeadOrder order = new LeadOrder(target);
        order.tried.add(choice.lead().id);
        Pending pending = new Pending(mode, TractorAim.DESIGNATED, observer, principal, ship, tick);
        pending.lead = order;
        choice.lead().pending = pending;
        return TractorCommandResult.applied();
    }

    /**
     * The lead for one crew order at an automatic level (the owner's Aeternum bug, 1 January 2027): among the emitters
     * aboard that are free and, by {@link #bearing}, can bear on the aim point now, the best by {@link #leadRank}. An
     * emitter the order already tried is not asked again. With no frame of the ship yet known, where each emitter
     * points cannot be told, and every free emitter is a candidate as before; the engage still decides.
     *
     * <p>When none can go, the reason is the most useful there is: an emitter that bears but cannot go says why
     * (tripped, unpowered, busy); else out of arc when any is near enough, else out of range, with the nearest
     * emitter's distance and reach; else why the emitters aboard do not work.
     */
    private LeadChoice chooseLead(ShipHandle handle, ShipKey target, WorldPoint aim, Set<EmitterId> tried,
            TickStamp tick) {
        ShipKey ship = handle.ship();
        ShipKinematics view = views.get(ship);
        if (view == null && lastPinned != null) {
            // Nothing of hers is bound this tick (an idle ship): the same pinned view says where she is.
            ShipResult<ShipKinematics> pinned = lastPinned.kinematicsOf(handle);
            view = pinned.isAvailable() && pinned.orElseThrow().ship().equals(handle) ? pinned.orElseThrow() : null;
        }
        EmitterState lead = null;
        int best = Integer.MAX_VALUE;
        Optional<TractorFaultCode> broken = Optional.empty();
        Optional<TractorFaultCode> bearsButCannot = Optional.empty();
        boolean busy = false;
        boolean near = false;
        double shortfall = Double.POSITIVE_INFINITY;
        double metres = 0.0;
        double reach = 0.0;
        List<ComponentRecord> records = new ArrayList<>(components.byCapability(ship, TractorTypes.TRACTOR_EMITTER));
        records.sort((a, b) -> Long.compare(a.key().value(), b.key().value()));
        for (ComponentRecord record : records) {
            EmitterId id = new EmitterId(ship, record.key());
            if (tried.contains(id)) {
                continue;
            }
            Optional<TractorFaultCode> unusable = unusable(record.key(), ship);
            if (unusable.isPresent()) {
                broken = broken.or(() -> unusable);
                continue;
            }
            if (view != null) {
                Bearing bears = bearing(record, view.frame(), aim);
                if (bears.refusal().isPresent()) {
                    if (bears.refusal().get() == TractorFaultCode.OUT_OF_RANGE) {
                        if (bears.distance() - bears.range() < shortfall) {
                            shortfall = bears.distance() - bears.range();
                            metres = bears.distance();
                            reach = bears.range();
                        }
                    } else {
                        near = true;
                    }
                    continue;
                }
            }
            EmitterState state = stateOf(id);
            if (state.pending != null || state.locked != null || state.linkId != null) {
                busy = true;
                continue;
            }
            if (state.tripped) {
                bearsButCannot = bearsButCannot.or(() -> Optional.of(TractorFaultCode.EMITTER_OVERHEATED));
                continue;
            }
            Optional<TractorFaultCode> cycle = cycleRefusal(state, tick);
            if (cycle.isPresent()) {
                bearsButCannot = bearsButCannot.or(() -> cycle);
                continue;
            }
            int rank = leadRank(state, target);
            if (rank < best) {
                lead = state;
                best = rank;
            }
        }
        if (lead != null) {
            return new LeadChoice(lead, null, false, 0.0, 0.0);
        }
        if (bearsButCannot.isPresent()) {
            return new LeadChoice(null, bearsButCannot.get(), false, 0.0, 0.0);
        }
        if (busy) {
            // Every emitter that bears on her has something else to do; nothing aboard is broken for it.
            return new LeadChoice(null, TractorFaultCode.NO_EMITTER, true, 0.0, 0.0);
        }
        if (near) {
            return new LeadChoice(null, TractorFaultCode.OUT_OF_ARC, false, 0.0, 0.0);
        }
        if (Double.isFinite(shortfall)) {
            return new LeadChoice(null, TractorFaultCode.OUT_OF_RANGE, false, metres, reach);
        }
        return new LeadChoice(null, broken.orElse(TractorFaultCode.NO_EMITTER), false, 0.0, 0.0);
    }

    /**
     * What {@link #chooseLead} found.
     *
     * @param lead the emitter to go, or null when none can
     * @param reason why none can, when none can
     * @param busy whether the emitters that bear on her are all busy with something else
     * @param metres for {@link TractorFaultCode#OUT_OF_RANGE}, the nearest emitter's distance to her
     * @param reach for {@link TractorFaultCode#OUT_OF_RANGE}, that emitter's reach
     */
    private record LeadChoice(EmitterState lead, TractorFaultCode reason, boolean busy, double metres,
            double reach) {
    }

    /**
     * A lead refused because its own line is not clear, or because she moved out of its reach between the order and
     * the engage, hands the same order to the next emitter that bears and has not tried it, while the seat still
     * designates the hull the order was given for.
     *
     * @return whether another emitter took the order
     */
    private boolean handOn(Pending pending, TickStamp tick) {
        LeadOrder order = pending.lead;
        if (!pending.ship.equals(liveHandles.get(pending.ship.ship())) || pending.observer.isEmpty()) {
            return false;
        }
        TractorDesignations.Resolution resolution = designations.resolve(pending.observer.get(), pending.ship, tick);
        if (!resolution.target().filter(order.target::equals).isPresent()) {
            return false;
        }
        LeadChoice next = chooseLead(pending.ship, order.target, resolution.aimPoint().orElseThrow(),
                order.tried, tick);
        if (next.lead() == null) {
            return false;
        }
        order.tried.add(next.lead().id);
        Pending handed = new Pending(pending.mode, TractorAim.DESIGNATED, pending.observer, pending.principal,
                pending.ship, pending.requested);
        handed.lead = order;
        next.lead().pending = handed;
        return true;
    }

    /** The refusals a lead hands its order on after: where it stands, not what is wrong with it. */
    private static final Set<TractorFaultCode> HANDS_ON = java.util.EnumSet.of(
            TractorFaultCode.OUT_OF_RANGE, TractorFaultCode.OUT_OF_ARC, TractorFaultCode.OWN_HULL_OCCLUDED,
            TractorFaultCode.LINE_OCCLUDED, TractorFaultCode.NO_HULL_ON_LINE);

    /**
     * Of two reasons an order was refused for, the one that tells the crew more: anything an emitter that bore on her
     * said (her line, her shield, its heat) before out of arc, and out of arc before out of range; else the first.
     */
    private static TractorFaultCode moreUseful(TractorFaultCode kept, TractorFaultCode next) {
        if (kept == null) {
            return next;
        }
        return usefulness(next) > usefulness(kept) ? next : kept;
    }

    private static int usefulness(TractorFaultCode code) {
        return switch (code) {
            case OUT_OF_RANGE -> 0;
            case OUT_OF_ARC -> 1;
            default -> 2;
        };
    }

    /**
     * Whether one emitter bears on a point now: within its reach, and inside its engage cone, in the geometry an engage
     * is decided by. The one test the lead's choice, a group's call for help and the engage itself share, so the three
     * can never disagree.
     *
     * @param record the emitter
     * @param frame its ship's frame
     * @param aim the point
     * @return the refusal ({@code OUT_OF_RANGE}, {@code SELF_TARGET}, {@code OUT_OF_ARC}) or none, with the distance,
     *     the reach and, when the point is not on the emitter, the unit direction to it in model axes
     */
    private static Bearing bearing(ComponentRecord record, ShipFrame frame, WorldPoint aim) {
        TractorTuning tuning = tuningOf(record);
        WorldVector to = aim.minus(frame.toWorld(record.placement().cell().centreInModel()));
        double distance = to.length();
        if (distance > tuning.rangeMetres()) {
            return new Bearing(Optional.of(TractorFaultCode.OUT_OF_RANGE), distance, tuning.rangeMetres(), null);
        }
        if (!(distance > 0.0)) {
            return new Bearing(Optional.of(TractorFaultCode.SELF_TARGET), distance, tuning.rangeMetres(), null);
        }
        ModelVector direction = frame.toModel(to.scaled(1.0 / distance));
        if (angleDegrees(record.placement().forward(), direction) > tuning.behaviour().engageConeDegrees()) {
            return new Bearing(Optional.of(TractorFaultCode.OUT_OF_ARC), distance, tuning.rangeMetres(), direction);
        }
        return new Bearing(Optional.empty(), distance, tuning.rangeMetres(), direction);
    }

    /** What {@link #bearing} answered. */
    private record Bearing(Optional<TractorFaultCode> refusal, double distance, double range, ModelVector direction) {
    }

    /** A lead's order (lower first): warm on the hull, READY, booting, cold; then cooler; key order breaks ties. */
    private static int leadRank(EmitterState state, ShipKey target) {
        TractorEmitterMachine machine = state.machine;
        TractorEmitterPhase phase = machine == null ? TractorEmitterPhase.COLD : machine.phase();
        int band;
        if (phase == TractorEmitterPhase.WARM && machine.warmTarget().filter(target::equals).isPresent()) {
            band = 0;
        } else if (phase == TractorEmitterPhase.READY) {
            band = 1;
        } else if (phase == TractorEmitterPhase.BOOTING) {
            band = 2;
        } else {
            band = 3;
        }
        return band * 10_000 + (int) Math.min(9_999, Math.max(0, Math.round(state.heat)));
    }

    /**
     * Sets one of the crew's switches (tractor v2) on one emitter, or on every emitter aboard: Arm opens it to wait
     * READY, Stay armed keeps it READY after a charge or a warm window ends, Auto re-latch overrides the mode's
     * default, and Power off takes it OFFLINE, ending any beam it holds as {@code EMITTER_OFFLINE}.
     *
     * @param origin who asked; only {@link TractorCommandOrigin#SERVER} is honoured
     * @param ship the incarnation
     * @param emitter one emitter, or empty for every emitter aboard
     * @param which the switch
     * @param on whether it is on
     * @param tick the ingesting tick
     * @return applied when at least one emitter took it, or the first named refusal
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public TractorCommandResult setSwitch(TractorCommandOrigin origin, ShipHandle ship, Optional<ComponentKey> emitter,
            TractorEmitterSwitch which, boolean on, TickStamp tick) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(emitter, "emitter");
        Objects.requireNonNull(which, "which");
        Objects.requireNonNull(tick, "tick");
        if (origin != TractorCommandOrigin.SERVER) {
            return TractorCommandResult.refused(TractorFaultCode.UNAUTHORIZED_ORIGIN, "client origin refused");
        }
        observeHandle(ship);
        if (!ship.equals(liveHandles.get(ship.ship()))) {
            return TractorCommandResult.refused(TractorFaultCode.SOURCE_LIFECYCLE, "not the live incarnation");
        }
        List<ComponentKey> keys = new ArrayList<>();
        if (emitter.isPresent()) {
            keys.add(emitter.get());
        } else {
            components.byCapability(ship.ship(), TractorTypes.TRACTOR_EMITTER).stream()
                    .map(ComponentRecord::key).sorted((a, b) -> Long.compare(a.value(), b.value()))
                    .forEach(keys::add);
        }
        int applied = 0;
        Optional<TractorFaultCode> first = Optional.empty();
        for (ComponentKey key : keys) {
            Optional<TractorFaultCode> refused = setSwitchOn(new EmitterId(ship.ship(), key), which, on, tick);
            if (refused.isPresent()) {
                first = first.or(() -> refused);
            } else {
                applied++;
            }
        }
        if (applied > 0) {
            return TractorCommandResult.applied();
        }
        return TractorCommandResult.refused(first.orElse(TractorFaultCode.NO_EMITTER), which.name());
    }

    private Optional<TractorFaultCode> setSwitchOn(EmitterId id, TractorEmitterSwitch which, boolean on,
            TickStamp tick) {
        ComponentResult<ComponentRecord> found = components.get(id.emitter(), id.ship());
        if (!found.isAvailable() || !TractorTypes.isEmitter(found.orElseThrow().typeId())) {
            return Optional.of(TractorFaultCode.NO_EMITTER);
        }
        ComponentRecord record = found.orElseThrow();
        TractorShipSettings.EmitterSwitches before = keptOf(switches.get(id));
        Switches set = switches.computeIfAbsent(id, unused -> new Switches());
        switch (which) {
            case STAY_ARMED -> {
                set.stayArmed = on;
                EmitterState state = emitters.get(id);
                if (!on && state != null && state.machine != null && !state.machine.armed()) {
                    state.machine.disarm(false, tick.tick());
                }
            }
            case AUTO_RELATCH -> set.autoReLatch = on;
            case POWER -> {
                set.off = !on;
                EmitterState state = stateOf(id);
                if (!on) {
                    TractorMode mode = state.locked == null ? TractorMode.HOLD : state.locked.mode;
                    boolean wasCharging = state.locked != null;
                    state.locked = null;
                    dropPending(state, tick);
                    if (wasCharging) {
                        recordFault(state, mode, TractorFaultCode.EMITTER_OFFLINE, tick);
                    }
                }
                machineOf(state, record, tick).power(on, tick.tick());
            }
            case ARM -> {
                Optional<TractorFaultCode> unusable = unusable(id.emitter(), id.ship());
                if (on && unusable.isPresent()) {
                    return unusable;
                }
                EmitterState state = stateOf(id);
                TractorEmitterMachine machine = machineOf(state, record, tick);
                if (on) {
                    Optional<TractorFaultCode> refusal = machine.engageRefusal();
                    if (refusal.isPresent()) {
                        return refusal;
                    }
                    // Armed with no hull: the emitter's own sample shows it BOOTING; group events name a hull.
                    machine.arm(tick.tick());
                } else {
                    machine.disarm(stayArmed(state), tick.tick());
                }
            }
            default -> throw new IllegalStateException(which.name());
        }
        if (!set.stayArmed && set.autoReLatch == null && !set.off) {
            switches.remove(id);
        }
        if (!before.equals(keptOf(switches.get(id)))) {
            settingsDirty.add(id.ship());
        }
        return Optional.empty();
    }

    /** A release or a lost aim: the charge stops, and the emitter waits open or folds. */
    private void cancelCycle(EmitterState state, TickStamp tick) {
        state.locked = null;
        if (state.machine != null) {
            state.machine.cancel(stayArmed(state), tick.tick());
        }
    }

    /** The hull a charging emitter was aimed at is lost: the charge stops and the crew is told why. */
    private void loseLock(EmitterState state, TractorFaultCode code, TickStamp tick) {
        TractorMode mode = state.locked == null ? TractorMode.HOLD : state.locked.mode;
        cancelCycle(state, tick);
        recordFault(state, mode, code, tick);
    }

    private static void forgetOlder(Map<ShipKey, Map<ShipKey, Long>> memory, long before) {
        memory.values().forEach(hulls -> hulls.values().removeIf(at -> at < before));
        memory.values().removeIf(Map::isEmpty);
    }

    /** Whether the ship holds this hull now, or let it go within the quick start window. */
    private boolean quickEligible(ShipKey source, ShipKey target, long now) {
        for (Link link : links.values()) {
            if (link.source.ship().equals(source) && link.target.ship().equals(target)) {
                return true;
            }
        }
        Map<ShipKey, Long> held = heldRecently.get(source);
        Long at = held == null ? null : held.get(target);
        return at != null && now - at <= TractorTuning.QUICK_WINDOW_TICKS;
    }

    /** One tick of an emitter's cycle, in P6, and what the system does about what it answers. */
    private void stepCycle(EmitterState state, ComponentRecord record, TickStamp tick) {
        TractorEmitterMachine machine = state.machine;
        if (machine == null) {
            return;
        }
        long now = tick.tick();
        if (!operational(record)) {
            // Offline or destroyed: the sample reads OFFLINE from the component; the cycle starts again cold.
            if (state.locked != null) {
                loseLock(state, record.operatingState() == ComponentOperatingState.DESTROYED
                        ? TractorFaultCode.EMITTER_DESTROYED : TractorFaultCode.EMITTER_OFFLINE, tick);
            }
            state.machine = null;
            return;
        }
        if (state.tripped && state.linkId == null && machine.phase() != TractorEmitterPhase.TRIPPED
                && machine.phase() != TractorEmitterPhase.OFFLINE) {
            TractorMode mode = state.locked == null ? TractorMode.HOLD : state.locked.mode;
            state.locked = null;
            dropPending(state, tick);
            machine.trip(now);
            recordFault(state, mode, TractorFaultCode.EMITTER_OVERHEATED, tick);
        }
        double served = Double.NaN;
        if (machine.drawsOwnPower()) {
            state.servedWatts = power.servedWatts(state.id.ship(), record.key());
            served = TractorPowerHeatMath.servedFraction(state.servedWatts, state.demandWatts);
        }
        TractorEmitterMachine.Signal signal = machine.tick(now, served, state.heat, stayArmed(state));
        switch (signal) {
            case FIRE -> fire(state, record, tick);
            case CHARGE_STARTED -> {
                if (state.locked != null) {
                    groupEvents.add(groupEvent(TractorGroupEventKind.CHARGE_START, state.locked, Optional.empty(),
                            machine.phaseTicks(), tick));
                }
            }
            case POWER_LOST -> {
                TractorMode mode = state.locked != null ? state.locked.mode
                        : state.pending != null ? state.pending.mode : TractorMode.HOLD;
                state.locked = null;
                dropPending(state, tick);
                recordFault(state, mode, TractorFaultCode.POWER_LOST, tick);
            }
            default -> {
            }
        }
        if (machine.phase() == TractorEmitterPhase.WARM && state.pending == null && state.locked == null
                && state.lastOrder != null && now - state.lastAutoAttempt >= TractorTuning.AIM_CHECK_TICKS
                && machine.autoReLatchDue(autoReLatchOn(state, machine.warmMode()), now)) {
            Group group = machine.warmTarget().map(target -> groups.get(new GroupKey(state.id.ship(), target)))
                    .orElse(null);
            if (group != null && group.syncOpen) {
                // Plan 3.3 step 4: the lead torn off first waits warm for the helpers it called; all fire together.
                group.waitingLead = state.id;
            } else if (group == null || !group.cantHold) {
                state.lastAutoAttempt = now;
                state.pending = state.lastOrder.again(machine.warmMode(), tick);
            }
        }
    }

    // -----------------------------------------------------------------
    // Tractor v2: groups (plan section 3)
    // -----------------------------------------------------------------

    /**
     * Sets a ship's tractor level (tractor v2): Manual, Auto group or Auto catch.
     *
     * @param origin who asked; only {@link TractorCommandOrigin#SERVER} is honoured
     * @param ship the ship
     * @param level the level
     * @return applied, or refused for a client origin
     */
    public TractorCommandResult setAutoLevel(TractorCommandOrigin origin, ShipKey ship, TractorAutoLevel level) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(level, "level");
        if (origin != TractorCommandOrigin.SERVER) {
            return TractorCommandResult.refused(TractorFaultCode.UNAUTHORIZED_ORIGIN, "client origin refused");
        }
        if (autoLevelOf(ship) != level) {
            settingsDirty.add(ship);
        }
        if (level == TractorTuning.DEFAULT_AUTO_LEVEL) {
            autoLevels.remove(ship);
        } else {
            autoLevels.put(ship, level);
        }
        return TractorCommandResult.applied();
    }

    /**
     * @param ship the ship
     * @return her tractor level
     */
    public TractorAutoLevel autoLevelOf(ShipKey ship) {
        return autoLevels.getOrDefault(Objects.requireNonNull(ship, "ship"), TractorTuning.DEFAULT_AUTO_LEVEL);
    }

    /**
     * Tractor v2 (plan section 4): whether a cold emitter with nothing reserved stands by on 5% of its draw, as the
     * power allocation's continuous load. It does unless its crew switched it off, or it is tripped or browned out.
     *
     * @param ship the ship
     * @param emitter the emitter
     * @return whether it draws its standby share
     */
    public boolean standsBy(ShipKey ship, ComponentKey emitter) {
        EmitterId id = new EmitterId(Objects.requireNonNull(ship, "ship"), Objects.requireNonNull(emitter, "emitter"));
        if (switchedOff(id)) {
            return false;
        }
        EmitterState state = emitters.get(id);
        if (state == null) {
            return components.get(emitter, ship).value().filter(record -> TractorTypes.isEmitter(record.typeId()))
                    .map(record -> !extensionOf(record).tripped()).orElse(false);
        }
        TractorEmitterPhase phase = state.machine == null ? TractorEmitterPhase.COLD : state.machine.phase();
        return !state.tripped && phase != TractorEmitterPhase.TRIPPED && phase != TractorEmitterPhase.NO_POWER
                && phase != TractorEmitterPhase.OFFLINE;
    }

    // -----------------------------------------------------------------
    // Tractor v2: auto catch (plan section 3.4 step 10)
    // -----------------------------------------------------------------

    /**
     * Installs whose ships may be caught by themselves (owner's question 5); until then nothing is.
     *
     * @param consent the rule
     */
    public void useCatchConsent(TractorCatchConsent consent) {
        this.catchConsent = Objects.requireNonNull(consent, "consent");
    }

    /**
     * Lists a ship for auto catch, changes her mode, or takes her off the list. Listing never catches her: the catch is
     * made only at {@link TractorAutoLevel#AUTO_CATCH}, in reach, and with consent.
     *
     * @param origin who asked; only {@link TractorCommandOrigin#SERVER} is honoured
     * @param source the catching ship
     * @param target the listed ship
     * @param mode the mode she is caught in, or empty to take her off
     * @return applied, or refused by name
     */
    public TractorCommandResult setCatch(TractorCommandOrigin origin, ShipKey source, ShipKey target,
            Optional<TractorMode> mode) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(mode, "mode");
        if (origin != TractorCommandOrigin.SERVER) {
            return TractorCommandResult.refused(TractorFaultCode.UNAUTHORIZED_ORIGIN, "client origin refused");
        }
        Map<ShipKey, TractorMode> list = catchLists.get(source);
        if (mode.isEmpty()) {
            if (list != null && list.remove(target) != null) {
                settingsDirty.add(source);
                catchTries.remove(new GroupKey(source, target));
                if (list.isEmpty()) {
                    catchLists.remove(source);
                }
            }
            return TractorCommandResult.applied();
        }
        if (source.equals(target)) {
            return TractorCommandResult.refused(TractorFaultCode.SELF_TARGET, "a ship cannot catch herself");
        }
        if (!mode.get().engages()) {
            return TractorCommandResult.refused(TractorFaultCode.NO_DESIGNATION, "a catch is made in a holding mode");
        }
        if ((list == null || !list.containsKey(target))
                && (list == null ? 0 : list.size()) >= TractorShipSettings.MAXIMUM_CATCHES) {
            return TractorCommandResult.refused(TractorFaultCode.CATCH_LIST_FULL,
                    TractorShipSettings.MAXIMUM_CATCHES + " ships are listed");
        }
        if (catchLists.computeIfAbsent(source, unused -> new LinkedHashMap<>()).put(target, mode.get())
                != mode.get()) {
            settingsDirty.add(source);
        }
        return TractorCommandResult.applied();
    }

    /**
     * The hull one seat's tractor designation names now, as an engage at that seat would take it: the Operations
     * console's "catch the designated hull" key adds this ship to the auto catch list.
     *
     * @param observer the seat
     * @param ship the seat's ship
     * @param tick now
     * @return the designated hull, empty when the seat designates nothing it can still see
     */
    public Optional<ShipKey> designatedHull(ObserverId observer, ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        return designations.resolve(observer, ship, tick).target();
    }

    /**
     * Why the newest order one seat gave at its designation was refused, while that is worth telling.
     *
     * @param observer the seat
     * @param ship the seat's ship
     * @param tick now
     * @return the refusal, empty when there is none to tell
     */
    public Optional<TractorOrderRefusal> orderRefusalOf(ObserverId observer, ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        SeatRefusal told = seatRefusals.get(observer);
        if (told == null || !told.source().equals(ship.ship())) {
            return Optional.empty();
        }
        if (tick.tick() - told.at() > TractorOrderRefusal.SHOWN_TICKS || !ship.equals(liveHandles.get(ship.ship()))) {
            seatRefusals.remove(observer);
            return Optional.empty();
        }
        // The words are about the hull the seat designated when it gave the order: designating another ends them, and
        // an order refused for want of a designation or a lock is answered once the seat has one.
        if (!designations.resolve(observer, ship, tick).target().equals(told.target())) {
            seatRefusals.remove(observer);
            return Optional.empty();
        }
        return Optional.of(told.refusal());
    }

    /** Lets go of one hull: every beam of hers on it, every order still on its way to it, and its group. */
    private void release(List<EmitterState> aboard, ShipHandle ship, ShipKey target, TickStamp tick) {
        for (EmitterState state : aboard) {
            Link held = state.linkId == null ? null : links.get(state.linkId);
            if (held != null && held.target.ship().equals(target)) {
                endNow(held, TractorFaultCode.RELEASED_BY_CREW, tick);
            }
            Pending pending = state.pending;
            if (pending != null && (pending.aim == TractorAim.DESIGNATED || target.equals(pending.join)
                    || (pending.called != null && pending.called.target().equals(target)))) {
                dropPending(state, tick);
            }
            if (state.locked != null && state.locked.target.ship().equals(target)) {
                cancelCycle(state, tick);
            }
        }
        Group group = groups.get(new GroupKey(ship.ship(), target));
        if (group != null) {
            group.called.clear();
            endGroup(group, tick.tick());
        }
    }

    /**
     * Runs one crew order and keeps what its seat is told of it: a new order ends the words of the last, and one
     * refused here is told by the reason it was refused for, about the hull the seat designates.
     */
    private TractorCommandResult toldToTheSeat(ShipHandle ship, Optional<ObserverId> observer, TractorMode mode,
            TickStamp tick, java.util.function.Supplier<TractorCommandResult> order) {
        Objects.requireNonNull(observer, "observer");
        observer.ifPresent(seatRefusals::remove);
        TractorCommandResult result = order.get();
        // A Release is answered to its station, never told to the seat as a refused order on her.
        if (observer.isPresent() && mode.engages() && result.refusal().isPresent()
                && !seatRefusals.containsKey(observer.get())) {
            TractorDesignations.Resolution designated = designations.resolve(observer.get(), ship, tick);
            tellSeat(observer.get(), ship.ship(), designated.target(),
                    refusalAt(ship, designated, result.refusal().get(), tick), tick);
        }
        return result;
    }

    /**
     * An order's refusal as its seat is told it: out of range says how far the nearest emitter is and how far it
     * reaches, measured now.
     */
    private TractorOrderRefusal refusalAt(ShipHandle ship, TractorDesignations.Resolution designated,
            TractorFaultCode code, TickStamp tick) {
        if (code == TractorFaultCode.OUT_OF_RANGE && designated.target().isPresent()
                && designated.aimPoint().isPresent()) {
            LeadChoice nearest = chooseLead(ship, designated.target().get(), designated.aimPoint().get(), Set.of(),
                    tick);
            if (nearest.reason() == TractorFaultCode.OUT_OF_RANGE) {
                return TractorOrderRefusal.of(code, nearest.metres(), nearest.reach(), false);
            }
        }
        return TractorOrderRefusal.of(code, 0.0, 0.0, false);
    }

    private void tellSeat(ObserverId observer, ShipKey source, Optional<ShipKey> target, TractorOrderRefusal refusal,
            TickStamp tick) {
        if (seatRefusals.size() >= MAXIMUM_SEAT_REFUSALS && !seatRefusals.containsKey(observer)) {
            seatRefusals.values().removeIf(told -> tick.tick() - told.at() > TractorOrderRefusal.SHOWN_TICKS);
            if (seatRefusals.size() >= MAXIMUM_SEAT_REFUSALS) {
                return;
            }
        }
        seatRefusals.put(observer, new SeatRefusal(source, target, refusal.numbered(++refusalsTold), tick.tick()));
    }

    /** A seat's refused order: its ship, the hull it designated then, why, and when. */
    private record SeatRefusal(ShipKey source, Optional<ShipKey> target, TractorOrderRefusal refusal, long at) {
    }

    /**
     * Tractor v2 (plan 6.2): every group one ship runs, for the Operations page's group rows. Bounded by her groups and
     * the server's links.
     *
     * @param source the ship
     * @param tick now
     * @return her groups by number
     */
    public List<TractorViews.Group> groupsOf(ShipKey source, TickStamp tick) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(tick, "tick");
        long now = tick.tick();
        List<TractorViews.Group> out = new ArrayList<>();
        for (Group group : groups.values()) {
            if (!group.key.source().equals(source)) {
                continue;
            }
            double force = 0.0;
            for (Link link : links.values()) {
                if (link.breaking == null && link.source.ship().equals(source)
                        && link.target.ship().equals(group.key.target())) {
                    force += link.fullCap;
                }
            }
            out.add(new TractorViews.Group(group.id, group.key.target(), group.mode, force, group.need,
                    syncTicksOf(group, now)));
        }
        out.sort(java.util.Comparator.comparingInt(TractorViews.Group::id));
        return out;
    }

    /**
     * How long until an open sync fires: when its slowest charging member is charged, but never past the deadline or
     * the wait after the first was due (plan 3.3 step 5). A member still booting has no charge end yet, so the cap
     * stands for it.
     */
    private int syncTicksOf(Group group, long now) {
        if (!group.syncOpen) {
            return 0;
        }
        long cap = group.syncDeadline;
        if (group.firstDue >= 0) {
            cap = Math.min(cap, group.firstDue + TractorTuning.SYNC_WAIT_TICKS);
        }
        long slowest = now;
        boolean booting = false;
        for (EmitterId id : group.called) {
            EmitterState state = emitters.get(id);
            if (state == null || state.machine == null) {
                booting |= state != null && state.pending != null;
                continue;
            }
            TractorEmitterMachine machine = state.machine;
            if (machine.phase() == TractorEmitterPhase.CHARGING) {
                slowest = Math.max(slowest, machine.phaseStart() + machine.phaseTicks());
            } else if (machine.phase() == TractorEmitterPhase.BOOTING) {
                booting = true;
            }
        }
        // A member still booting fires no sooner than the cap lets the due ones go, which the slowest start set.
        long fires = booting ? cap : Math.min(cap, slowest);
        return (int) Math.max(0, Math.min(Integer.MAX_VALUE, fires - now));
    }

    /**
     * @param source the catching ship
     * @return her auto catch list in key order, each with where its catch stands
     */
    public List<TractorViews.Catch> catchesOf(ShipKey source) {
        Objects.requireNonNull(source, "source");
        Map<ShipKey, TractorMode> list = catchLists.get(source);
        if (list == null) {
            return List.of();
        }
        boolean catching = autoLevelOf(source) == TractorAutoLevel.AUTO_CATCH;
        List<TractorViews.Catch> out = new ArrayList<>(list.size());
        Map<ShipKey, TractorMode> ordered = new java.util.TreeMap<>(java.util.Comparator.comparingLong(ShipKey::value));
        ordered.putAll(list);
        ordered.forEach((target, mode) -> {
            GroupKey key = new GroupKey(source, target);
            CatchTry tried = catchTries.get(key);
            Optional<TractorFaultCode> refusal = tried == null ? Optional.empty()
                    : Optional.ofNullable(tried.lastRefusal);
            dev.voidcraft.model.tractor.TractorCatchState state;
            if (heldBy(source, target)) {
                state = dev.voidcraft.model.tractor.TractorCatchState.HELD;
            } else if (!catching) {
                state = dev.voidcraft.model.tractor.TractorCatchState.WAITING;
            } else if (groups.containsKey(key)) {
                state = dev.voidcraft.model.tractor.TractorCatchState.CATCHING;
            } else if (tried != null && tried.noConsent) {
                state = dev.voidcraft.model.tractor.TractorCatchState.NO_CONSENT;
            } else if (refusal.isPresent()) {
                state = dev.voidcraft.model.tractor.TractorCatchState.REFUSED;
            } else {
                state = dev.voidcraft.model.tractor.TractorCatchState.OUT_OF_REACH;
            }
            out.add(new TractorViews.Catch(target, mode, state, refusal));
        });
        return out;
    }

    private boolean heldBy(ShipKey source, ShipKey target) {
        for (Link link : links.values()) {
            if (link.breaking == null && link.source.ship().equals(source) && link.target.ship().equals(target)) {
                return true;
            }
        }
        return false;
    }

    /** P3: the ships an Auto catch list names are bound beside her, so the catch can aim at them. */
    private void bindCatches(ShipStatePort pinned) {
        for (Map.Entry<ShipKey, Map<ShipKey, TractorMode>> entry : catchLists.entrySet()) {
            ShipHandle source = liveHandles.get(entry.getKey());
            if (source == null || autoLevelOf(entry.getKey()) != TractorAutoLevel.AUTO_CATCH) {
                continue;
            }
            bindOne(pinned, source);
            for (ShipKey target : entry.getValue().keySet()) {
                ShipHandle handle = liveHandles.get(target);
                if (handle != null) {
                    bindOne(pinned, handle);
                }
            }
        }
    }

    /**
     * P6, after the groups: each ship at Auto catch looks at one listed ship a tick, and only every
     * {@link TractorTuning#CATCH_RETRY_TICKS} at the same one. A listed ship she does not hold or reach for, that is
     * loaded, in a free emitter's cone and range, and that consent allows, gets one emitter called at her; the group
     * then carries the catch as it carries any hold. Bounded by the lists (at most eight ships each) and, on a try, the
     * source's emitters.
     */
    private void autoCatch(TickStamp tick) {
        long now = tick.tick();
        for (Map.Entry<ShipKey, Map<ShipKey, TractorMode>> entry : catchLists.entrySet()) {
            ShipKey source = entry.getKey();
            if (autoLevelOf(source) != TractorAutoLevel.AUTO_CATCH || !liveHandles.containsKey(source)
                    || !views.containsKey(source) || entry.getValue().isEmpty()) {
                continue;
            }
            List<ShipKey> listed = new ArrayList<>(entry.getValue().keySet());
            ShipKey target = listed.get((int) Math.floorMod(now, (long) listed.size()));
            GroupKey key = new GroupKey(source, target);
            ShipKinematics view = views.get(target);
            if (groups.containsKey(key) || view == null || !liveHandles.containsKey(target)) {
                continue;
            }
            CatchTry tried = catchTries.computeIfAbsent(key, unused -> new CatchTry());
            if (now - tried.lastTry < TractorTuning.CATCH_RETRY_TICKS) {
                continue;
            }
            tried.lastTry = now;
            if (!catchConsent.allowed(source, target)) {
                tried.noConsent = true;
                tried.lastRefusal = TractorFaultCode.CATCH_CONSENT;
                continue;
            }
            tried.noConsent = false;
            if (roomAboard(source) <= 0) {
                continue;
            }
            Group group = groupOf(source, target);
            group.mode = entry.getValue().get(target);
            group.aim = view.mass().centreOfMassInModel();
            List<TractorGroupPlanner.Candidate> found = candidates(group);
            if (found.isEmpty()) {
                groups.remove(key);
                continue;
            }
            tried.lastRefusal = null;
            call(group, found.get(0), tick);
        }
    }

    // -----------------------------------------------------------------
    // Tractor v2: kept settings (plan section 1.4)
    // -----------------------------------------------------------------

    @Override
    public void installSettings(ShipKey ship, TractorShipSettings settings) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(settings, "settings");
        if (settings.level() == TractorTuning.DEFAULT_AUTO_LEVEL) {
            autoLevels.remove(ship);
        } else {
            autoLevels.put(ship, settings.level());
        }
        if (settings.catches().isEmpty()) {
            catchLists.remove(ship);
        } else {
            catchLists.put(ship, new LinkedHashMap<>(settings.catches()));
        }
        switches.keySet().removeIf(id -> id.ship().equals(ship));
        waitingSwitches.remove(ship);
        Map<BlockCell, ComponentKey> standing = new java.util.HashMap<>();
        for (ComponentRecord record : components.byCapability(ship, TractorTypes.TRACTOR_EMITTER)) {
            standing.put(record.placement().cell(), record.key());
        }
        settings.switches().forEach((cell, kept) -> {
            ComponentKey key = standing.get(cell);
            if (key == null) {
                waitingSwitches.computeIfAbsent(ship, unused -> new LinkedHashMap<>()).put(cell, kept);
            } else {
                switches.put(new EmitterId(ship, key), switchesOf(kept));
            }
        });
    }

    @Override
    public TractorShipSettings settingsOf(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Map<BlockCell, TractorShipSettings.EmitterSwitches> kept = new LinkedHashMap<>(
                waitingSwitches.getOrDefault(ship, Map.of()));
        switches.forEach((id, set) -> {
            if (id.ship().equals(ship)) {
                cellOf(id).ifPresent(cell -> kept.put(cell, keptOf(set)));
            }
        });
        return new TractorShipSettings(autoLevelOf(ship), kept, catchLists.getOrDefault(ship, Map.of()));
    }

    @Override
    public Set<ShipKey> settingsShips() {
        Set<ShipKey> ships = new java.util.LinkedHashSet<>(autoLevels.keySet());
        ships.addAll(catchLists.keySet());
        ships.addAll(waitingSwitches.keySet());
        switches.keySet().forEach(id -> ships.add(id.ship()));
        return ships;
    }

    @Override
    public Set<ShipKey> dirtySettings() {
        return Set.copyOf(settingsDirty);
    }

    @Override
    public Set<ShipKey> retiredSettings() {
        return Set.copyOf(settingsRetired);
    }

    @Override
    public void acknowledgeSettings(Set<ShipKey> ships) {
        settingsDirty.removeAll(Objects.requireNonNull(ships, "ships"));
    }

    @Override
    public void acknowledgeRetiredSettings(Set<ShipKey> ships) {
        settingsRetired.removeAll(Objects.requireNonNull(ships, "ships"));
    }

    private static Switches switchesOf(TractorShipSettings.EmitterSwitches kept) {
        Switches set = new Switches();
        set.stayArmed = kept.stayArmed();
        set.autoReLatch = kept.autoReLatch().orElse(null);
        set.off = kept.off();
        return set;
    }

    private static TractorShipSettings.EmitterSwitches keptOf(Switches set) {
        return set == null ? DEFAULT_SWITCHES
                : new TractorShipSettings.EmitterSwitches(set.stayArmed, Optional.ofNullable(set.autoReLatch),
                        set.off);
    }

    private static final TractorShipSettings.EmitterSwitches DEFAULT_SWITCHES =
            new TractorShipSettings.EmitterSwitches(false, Optional.empty(), false);

    /** The group for a hull a ship holds or reaches for, made with the lowest free id when it has none. */
    private Group groupOf(ShipKey source, ShipKey target) {
        GroupKey key = new GroupKey(source, target);
        Group group = groups.get(key);
        if (group == null) {
            boolean[] used = new boolean[256];
            for (Group other : groups.values()) {
                if (other.key.source().equals(source)) {
                    used[other.id] = true;
                }
            }
            int id = 0;
            for (int candidate = 1; candidate < used.length && id == 0; candidate++) {
                id = used[candidate] ? 0 : candidate;
            }
            group = new Group(key, id);
            groups.put(key, group);
        }
        return group;
    }

    /** Where the group last held its hull, in the world: what a called emitter aims at once its beams are gone. */
    private Optional<WorldPoint> groupAim(ShipKey source, ShipKey target) {
        Group group = groups.get(new GroupKey(source, target));
        ShipKinematics view = views.get(target);
        return group == null || group.aim == null || view == null ? Optional.empty()
                : Optional.of(view.frame().toWorld(group.aim));
    }

    /**
     * P6, after the links are solved and before the cycles step: every group's standby, rotation, call-in and sync
     * latch. Bounded by the groups (at most a link each) and, for the groups that look for help, the source's
     * emitters.
     */
    private void planGroups(TickStamp tick) {
        long now = tick.tick();
        simulationTick = now;
        Map<GroupKey, List<Link>> beams = new LinkedHashMap<>();
        Set<GroupKey> breaking = new java.util.HashSet<>();
        for (Link link : links.values()) {
            GroupKey key = new GroupKey(link.source.ship(), link.target.ship());
            if (link.breaking == null) {
                beams.computeIfAbsent(key, unused -> new ArrayList<>()).add(link);
            } else {
                breaking.add(key);
            }
        }
        Map<GroupKey, List<EmitterState>> charges = new LinkedHashMap<>();
        Set<GroupKey> warm = new java.util.HashSet<>();
        for (EmitterState state : emitters.values()) {
            if (state.locked != null) {
                charges.computeIfAbsent(new GroupKey(state.id.ship(), state.locked.target.ship()),
                        key -> new ArrayList<>()).add(state);
            }
            if (state.machine != null && state.machine.phase() == TractorEmitterPhase.WARM) {
                state.machine.warmTarget().ifPresent(target -> warm.add(new GroupKey(state.id.ship(), target)));
            }
        }
        for (GroupKey key : beams.keySet()) {
            groupOf(key.source(), key.target());
        }
        for (GroupKey key : charges.keySet()) {
            groupOf(key.source(), key.target());
        }
        for (Group group : new ArrayList<>(groups.values())) {
            List<Link> held = beams.getOrDefault(group.key, List.of());
            List<EmitterState> charging = charges.getOrDefault(group.key, List.of());
            group.called.removeIf(id -> !stillCalled(id, group.key));
            // A beam breaking this tick goes WARM only at P8: its group, with its aim and its need, outlives the tick,
            // or help first called after the snap would find a fresh group that knows neither.
            if (held.isEmpty() && charging.isEmpty() && group.called.isEmpty() && group.waitingLead == null
                    && !warm.contains(group.key) && !breaking.contains(group.key)) {
                endGroup(group, now);
                continue;
            }
            refreshGroup(group, held, charging);
            if (autoLevelOf(group.key.source()).groups() && liveHandles.containsKey(group.key.source())) {
                standby(group, held, tick);
                rotate(group, held, tick);
                callIn(group, held, charging, tick);
            }
            sync(group, tick);
        }
        autoCatch(tick);
    }

    /** Whether a called emitter is still on its way: reaching for the group's hull or charging at it. */
    private boolean stillCalled(EmitterId id, GroupKey key) {
        EmitterState state = emitters.get(id);
        return state != null && ((state.pending != null && key.equals(state.pending.called))
                || (state.locked != null && state.locked.target.ship().equals(key.target())));
    }

    private void refreshGroup(Group group, List<Link> held, List<EmitterState> charging) {
        if (!held.isEmpty()) {
            double need = 0.0;
            boolean leadHolds = false;
            for (Link link : held) {
                need += link.ask;
                leadHolds |= link.emitterId.equals(group.lead);
            }
            group.need = need;
            Link first = held.get(0);
            group.mode = first.mode;
            group.aim = first.attachment;
            if (!leadHolds && (group.lead == null || !group.lead.equals(group.waitingLead))) {
                group.lead = first.emitterId;
            }
        } else if (!charging.isEmpty()) {
            Link first = charging.get(0).locked;
            group.mode = first.mode;
            group.aim = first.attachment;
            if (group.lead == null) {
                group.lead = charging.get(0).id;
            }
        }
    }

    /** A group with nothing left: a standby it opened folds. */
    private void endGroup(Group group, long now) {
        if (group.standby != null && group.standbyArmed) {
            EmitterState state = emitters.get(group.standby);
            if (state != null && state.machine != null && state.pending == null && state.locked == null
                    && state.linkId == null) {
                state.machine.disarm(stayArmed(state), now);
            }
        }
        groups.remove(group.key);
    }

    /** The emitters free to join this group, best first (plan 3.2): aim ok, not busy, not another group's. */
    private List<TractorGroupPlanner.Candidate> candidates(Group group) {
        ShipKinematics sourceView = views.get(group.key.source());
        Optional<WorldPoint> aim = groupAim(group.key.source(), group.key.target());
        if (sourceView == null || aim.isEmpty()
                || simulationTick - group.lastEmptySearch < TractorTuning.AIM_CHECK_TICKS) {
            // A search that found nobody is not repeated every tick: the walk over her emitters waits a few.
            return List.of();
        }
        Set<EmitterId> taken = new java.util.HashSet<>();
        for (Group other : groups.values()) {
            if (other != group && other.key.source().equals(group.key.source())) {
                taken.addAll(other.called);
                if (other.standby != null) {
                    taken.add(other.standby);
                }
            }
        }
        List<TractorGroupPlanner.Candidate> found = new ArrayList<>();
        for (ComponentRecord record : components.byCapability(group.key.source(), TractorTypes.TRACTOR_EMITTER)) {
            EmitterId id = new EmitterId(group.key.source(), record.key());
            if (!operational(record) || taken.contains(id) || group.called.contains(id) || switchedOff(id)) {
                continue;
            }
            EmitterState state = emitters.get(id);
            if (state != null && (state.pending != null || state.locked != null || state.linkId != null
                    || state.tripped)) {
                continue;
            }
            TractorEmitterMachine machine = state == null ? null : state.machine;
            TractorEmitterPhase phase = machine == null ? TractorEmitterPhase.COLD : machine.phase();
            if (!FREE_PHASES.contains(phase) || (machine != null && machine.ordered())) {
                continue;
            }
            double heat = state == null ? extensionOf(record).heat() : state.heat;
            if (heat >= TractorTuning.ROTATE_HEAT) {
                continue;
            }
            Bearing bears = bearing(record, sourceView.frame(), aim.get());
            if (bears.refusal().isPresent()) {
                continue;
            }
            boolean warmOn = machine != null && machine.warmTarget().filter(group.key.target()::equals).isPresent();
            found.add(new TractorGroupPlanner.Candidate(record.key().value(), phase, warmOn, bears.distance(), heat,
                    tuningOf(record).maxForceNewtons()));
        }
        if (found.isEmpty()) {
            group.lastEmptySearch = simulationTick;
        }
        return TractorGroupPlanner.rank(found);
    }

    /** The phases an emitter may be called from. */
    private static final Set<TractorEmitterPhase> FREE_PHASES = java.util.EnumSet.of(TractorEmitterPhase.COLD,
            TractorEmitterPhase.BOOTING, TractorEmitterPhase.READY, TractorEmitterPhase.WARM,
            TractorEmitterPhase.CLOSING);

    /** Calls one emitter in: an engage that aims at the group's hull and charges quick, as the ship holds her. */
    private void call(Group group, TractorGroupPlanner.Candidate candidate, TickStamp tick) {
        ShipHandle ship = liveHandles.get(group.key.source());
        EmitterId id = new EmitterId(group.key.source(), new ComponentKey(candidate.key()));
        EmitterState state = stateOf(id);
        EmitterState lead = group.lead == null ? null : emitters.get(group.lead);
        Optional<DamageProvenance> principal = lead == null || lead.lastOrder == null ? Optional.empty()
                : lead.lastOrder.principal;
        if (lead != null && lead.linkId != null && links.get(lead.linkId) != null
                && links.get(lead.linkId).order != null) {
            principal = links.get(lead.linkId).order.principal;
        }
        Pending pending = new Pending(group.mode, TractorAim.BORESIGHT, Optional.empty(), principal, ship, tick);
        pending.join = group.key.target();
        pending.called = group.key;
        pending.unarm = id.equals(group.standby) && group.standbyArmed;
        if (id.equals(group.standby)) {
            group.standby = null;
        }
        state.pending = pending;
        group.called.add(id);
        components.get(id.emitter(), id.ship()).value().map(TractorSystem::tuningOf).ifPresent(tuning ->
                group.syncDeadline = Math.max(group.syncDeadline, tick.tick() + tuning.cycle().bootTicks()
                        + tuning.cycle().chargeTicks() + TractorTuning.SYNC_WAIT_TICKS + 2));
    }

    /** The group's lead, torn off and warm on its hull, whose automatic re-latch is due now; or null. */
    private EmitterState warmLead(Group group, long now) {
        for (EmitterState state : emitters.values()) {
            TractorEmitterMachine machine = state.machine;
            if (state.id.ship().equals(group.key.source()) && machine != null
                    && machine.phase() == TractorEmitterPhase.WARM && state.pending == null && state.locked == null
                    && state.lastOrder != null && machine.warmTarget().filter(group.key.target()::equals).isPresent()
                    && machine.autoReLatchDue(autoReLatchOn(state, machine.warmMode()), now)) {
                return state;
            }
        }
        return null;
    }

    private double capOf(EmitterState state) {
        return components.get(state.id.emitter(), state.id.ship()).value().map(TractorSystem::tuningOf)
                .map(TractorTuning::maxForceNewtons).orElse(0.0);
    }

    /** Free room for links aboard: the ship's cap less what she holds, latches and charges. */
    private int roomAboard(ShipKey ship) {
        int used = heldBySource(ship);
        for (EmitterState state : emitters.values()) {
            if (state.id.ship().equals(ship) && (state.locked != null
                    || (state.pending != null && state.pending.called != null))) {
                used++;
            }
        }
        return TractorBehaviour.DEFAULT.maxLinksPerShip() - used;
    }

    /**
     * Plan 3.3 step 3: at strain 10 of 20 on any beam, or a need past 80% of the beams' cap, or a lead torn off and
     * warm, the group calls as many free emitters as the need takes, up to six beams on the hull, and opens a sync.
     */
    private void callIn(Group group, List<Link> held, List<EmitterState> charging, TickStamp tick) {
        long now = tick.tick();
        if (group.cantHold || group.syncOpen || !CALLING_MODES.contains(group.mode)
                || now - group.lastCall < TractorTuning.GROUP_CALL_EVERY_TICKS) {
            return;
        }
        EmitterState lead = held.isEmpty() ? warmLead(group, now) : null;
        boolean straining = false;
        double linkedCap = 0.0;
        for (Link link : held) {
            linkedCap += link.fullCap;
            straining |= link.strain >= behaviourOf(link).strainLimit() * TractorTuning.GROUP_CALL_STRAIN_FRACTION;
        }
        // A lead torn off by strain will be torn off again alone, whatever the need it last measured says.
        straining |= lead != null
                && lead.machine.warmReason().filter(TractorFaultCode.OVERSTRAINED::equals).isPresent();
        boolean shortOf = !held.isEmpty() && group.need > TractorTuning.GROUP_HEADROOM * linkedCap;
        if (!straining && !shortOf && lead == null) {
            return;
        }
        List<TractorGroupPlanner.Candidate> ranked = candidates(group);
        if (lead != null) {
            // The warm lead is counted below as one of the group's own; it is not its own help. Warm on her, it would
            // rank first and be called, and latch alone.
            long leadKey = lead.id.emitter().value();
            ranked = ranked.stream().filter(candidate -> candidate.key() != leadKey).toList();
        }
        if (ranked.isEmpty()) {
            return;
        }
        int current = held.size() + charging.size() + (lead == null ? 0 : 1);
        double[] caps = new double[current + ranked.size()];
        int index = 0;
        for (Link link : held) {
            caps[index++] = link.fullCap;
        }
        for (EmitterState state : charging) {
            caps[index++] = capOf(state);
        }
        if (lead != null) {
            caps[index++] = capOf(lead);
        }
        for (TractorGroupPlanner.Candidate candidate : ranked) {
            caps[index++] = candidate.capNewtons();
        }
        int extra = TractorGroupPlanner.linkedCount(group.need, caps, TractorTuning.GROUP_HEADROOM,
                TractorTuning.MAX_LINKS_PER_TARGET) - current;
        if (straining) {
            extra = Math.max(extra, 1);
        }
        extra = Math.min(extra, Math.min(ranked.size(), Math.min(TractorTuning.MAX_LINKS_PER_TARGET - current,
                roomAboard(group.key.source()))));
        if (extra <= 0) {
            return;
        }
        group.syncDeadline = now;
        for (int called = 0; called < extra; called++) {
            call(group, ranked.get(called), tick);
        }
        group.lastCall = now;
        group.syncOpen = true;
        group.firstDue = -1L;
        if (lead != null) {
            group.waitingLead = lead.id;
        }
    }

    /** The modes a group calls help for: a hull held, pulled or towed. PUSH and DOCK work with one beam. */
    private static final Set<TractorMode> CALLING_MODES =
            java.util.EnumSet.of(TractorMode.HOLD, TractorMode.PULL, TractorMode.TOW);

    /**
     * Plan 3.3 step 5: called emitters that finish their charge hold it until every one is due, then all fire on one
     * tick with a warm lead's re-latch. The hold ends {@link TractorTuning#SYNC_WAIT_TICKS} after the first was due,
     * at the deadline the slowest start sets, or when the warm lead's window is about to close.
     */
    private void sync(Group group, TickStamp tick) {
        if (!group.syncOpen) {
            return;
        }
        long now = tick.tick();
        List<EmitterState> due = new ArrayList<>();
        boolean coming = false;
        for (EmitterId id : group.called) {
            EmitterState state = emitters.get(id);
            if (state == null || state.machine == null) {
                coming |= state != null && state.pending != null;
                continue;
            }
            if (state.locked != null && state.machine.charged(now)) {
                due.add(state);
            } else if (state.pending != null || state.locked != null) {
                coming = true;
            }
        }
        EmitterState lead = group.waitingLead == null ? null : emitters.get(group.waitingLead);
        boolean leadWaits = lead != null && lead.machine != null && lead.machine.phase() == TractorEmitterPhase.WARM
                && lead.pending == null && lead.locked == null && lead.lastOrder != null;
        if (!due.isEmpty() && group.firstDue < 0) {
            group.firstDue = now;
        }
        boolean capped = now >= group.syncDeadline
                || (group.firstDue >= 0 && now - group.firstDue >= TractorTuning.SYNC_WAIT_TICKS)
                || (leadWaits && lead.machine.elapsedTicks(now) >= lead.machine.phaseTicks() - 2);
        if (coming && !capped) {
            return;
        }
        List<BlockCell> fired = new ArrayList<>();
        for (EmitterState state : due) {
            state.machine.holdForSync(false);
            cellOf(state.id).ifPresent(fired::add);
        }
        if (leadWaits) {
            lead.lastAutoAttempt = now;
            lead.pending = lead.lastOrder.again(lead.machine.warmMode(), tick);
            cellOf(lead.id).ifPresent(fired::add);
        }
        if (fired.size() >= 2) {
            fired.sort(CELL_ORDER);
            List<BlockCell> members = new ArrayList<>();
            for (Link link : links.values()) {
                if (link.source.ship().equals(group.key.source()) && link.target.ship().equals(group.key.target())
                        && link.breaking == null) {
                    members.add(cellOf(link));
                }
            }
            members.sort(CELL_ORDER);
            int max = dev.voidcraft.model.tractor.TractorGroupCue.MAX_CELLS;
            groupEvents.add(new TractorGroupEvent(TractorGroupEventKind.SYNC_LATCH, group.key.source(),
                    Optional.of(group.key.target()), group.id, tick,
                    group.lead == null ? Optional.empty() : cellOf(group.lead),
                    members.size() > max ? members.subList(0, max) : members,
                    fired.size() > max ? fired.subList(0, max) : fired, group.mode, 0, 0, 0, Optional.empty()));
        }
        group.syncOpen = false;
        group.called.clear();
        group.waitingLead = null;
        group.firstDue = -1L;
    }

    private Optional<BlockCell> cellOf(EmitterId id) {
        return components.get(id.emitter(), id.ship()).value().map(record -> record.placement().cell());
    }

    /**
     * Plan 3.3 step 2 and owner's question 1: with a free emitter, one standby opens and waits READY, by default only
     * while the hull fights the beams (their ask at half their cap or more).
     */
    private void standby(Group group, List<Link> held, TickStamp tick) {
        if (group.standby != null) {
            EmitterState state = emitters.get(group.standby);
            TractorEmitterPhase phase = state == null || state.machine == null ? TractorEmitterPhase.COLD
                    : state.machine.phase();
            if (state != null && state.pending == null && state.locked == null && state.linkId == null
                    && (phase == TractorEmitterPhase.BOOTING || phase == TractorEmitterPhase.READY)) {
                return;
            }
            group.standby = null;
        }
        if (held.isEmpty() || group.cantHold || !CALLING_MODES.contains(group.mode)) {
            return;
        }
        double cap = 0.0;
        for (Link link : held) {
            cap += link.fullCap;
        }
        if (TractorTuning.STANDBY_ONLY_WHEN_TARGET_FIGHTS && !(group.need >= 0.5 * cap && cap > 0.0)) {
            return;
        }
        if (held.size() >= TractorTuning.MAX_LINKS_PER_TARGET || roomAboard(group.key.source()) <= 0) {
            return;
        }
        for (TractorGroupPlanner.Candidate candidate : candidates(group)) {
            EmitterId id = new EmitterId(group.key.source(), new ComponentKey(candidate.key()));
            if (candidate.phase() == TractorEmitterPhase.READY || candidate.phase() == TractorEmitterPhase.BOOTING) {
                // One already waits open (the crew's own Arm): it is the standby, and stays theirs.
                group.standby = id;
                group.standbyArmed = false;
                return;
            }
        }
        for (TractorGroupPlanner.Candidate candidate : candidates(group)) {
            if (candidate.phase() != TractorEmitterPhase.COLD) {
                continue;
            }
            EmitterId id = new EmitterId(group.key.source(), new ComponentKey(candidate.key()));
            ComponentRecord record = components.get(id.emitter(), id.ship()).orElseThrow();
            EmitterState state = stateOf(id);
            machineOf(state, record, tick).arm(tick.tick());
            group.standby = id;
            group.standbyArmed = true;
            return;
        }
    }

    /**
     * Plan 3.3 step 6: a beam past {@link TractorTuning#ROTATE_HEAT} with a free emitter calls it in; both hold
     * {@link TractorTuning#ROTATE_OVERLAP_TICKS}, then the hot one lets go as HANDOVER.
     */
    private void rotate(Group group, List<Link> held, TickStamp tick) {
        if (group.hot != null) {
            Link hotLink = null;
            for (Link link : held) {
                hotLink = link.emitterId.equals(group.hot) ? link : hotLink;
            }
            EmitterState incoming = emitters.get(group.incoming);
            Link fresh = incoming == null || incoming.linkId == null ? null : links.get(incoming.linkId);
            if (hotLink == null) {
                group.hot = null;
            } else if (fresh != null && fresh.breaking == null) {
                if (tick.tick() >= fresh.committedAt + TractorTuning.ROTATE_OVERLAP_TICKS) {
                    stageBreak(hotLink, TractorFaultCode.HANDOVER);
                    group.hot = null;
                }
            } else if (incoming == null || (incoming.pending == null && incoming.locked == null
                    && !latching.stream().anyMatch(link -> link.emitterId.equals(group.incoming)))) {
                group.hot = null;
            }
            return;
        }
        if (group.syncOpen || group.cantHold || !CALLING_MODES.contains(group.mode)
                || roomAboard(group.key.source()) <= 0) {
            return;
        }
        for (Link link : held) {
            EmitterState state = emitters.get(link.emitterId);
            if (state == null || state.heat <= TractorTuning.ROTATE_HEAT) {
                continue;
            }
            List<TractorGroupPlanner.Candidate> ranked = candidates(group);
            if (ranked.isEmpty()) {
                return;
            }
            call(group, ranked.get(0), tick);
            group.hot = link.emitterId;
            group.incoming = new EmitterId(group.key.source(), new ComponentKey(ranked.get(0).key()));
            return;
        }
    }

    /** The group an emitter belongs to aboard its ship, {@code 1..255}, or 0. */
    private int groupIdOf(EmitterState state) {
        Group group = groupFor(state);
        return group == null ? 0 : group.id;
    }

    private Group groupFor(EmitterState state) {
        ShipKey ship = state.id.ship();
        Link link = state.linkId == null ? null : links.get(state.linkId);
        if (link != null) {
            return groups.get(new GroupKey(ship, link.target.ship()));
        }
        if (state.locked != null) {
            return groups.get(new GroupKey(ship, state.locked.target.ship()));
        }
        if (state.pending != null && state.pending.called != null) {
            return groups.get(state.pending.called);
        }
        for (Group group : groups.values()) {
            if (group.key.source().equals(ship) && (state.id.equals(group.standby)
                    || state.id.equals(group.waitingLead) || group.called.contains(state.id))) {
                return group;
            }
        }
        if (state.machine != null && state.machine.phase() == TractorEmitterPhase.WARM) {
            return state.machine.warmTarget().map(target -> groups.get(new GroupKey(ship, target))).orElse(null);
        }
        return null;
    }

    /** The group's flags on one emitter's sample: lead, standby, called, can't hold her. */
    private int groupFlagsOf(EmitterState state) {
        Group group = groupFor(state);
        if (group == null) {
            return 0;
        }
        int flags = 0;
        if (state.id.equals(group.lead) && state.linkId != null) {
            flags |= TractorEmitterSample.LEAD;
        }
        if (state.id.equals(group.standby)) {
            flags |= TractorEmitterSample.STANDBY;
        }
        if (group.called.contains(state.id) || (state.pending != null && state.pending.called != null)) {
            flags |= TractorEmitterSample.CALLED;
        }
        if (group.cantHold) {
            flags |= TractorEmitterSample.CANT_HOLD;
        }
        return flags;
    }

    /** A full charge: the locked hull's beam latches in P8, or the charge is lost if the hull is. */
    private void fire(EmitterState state, ComponentRecord record, TickStamp tick) {
        Link link = state.locked;
        state.locked = null;
        TractorEmitterMachine machine = state.machine;
        if (link == null) {
            machine.cancel(stayArmed(state), tick.tick());
            return;
        }
        if (!link.target.equals(liveHandles.get(link.target.ship()))) {
            machine.cancel(stayArmed(state), tick.tick());
            recordFault(state, link.mode, TractorFaultCode.TARGET_GONE, tick);
            return;
        }
        TractorBehaviour behaviour = tuningOf(record).behaviour();
        if (heldBySource(state.id.ship()) >= behaviour.maxLinksPerShip()
                || links.size() + latching.size() >= behaviour.maxLinksServer()) {
            machine.cancel(stayArmed(state), tick.tick());
            recordFault(state, link.mode, TractorFaultCode.LINK_CAP, tick);
            return;
        }
        latching.add(link);
        machine.latched(behaviour.latchRampTicks(), tick.tick());
    }

    /**
     * The nearest hull this ship holds (a beam on it, or a charge locked onto it) whose attachment lies inside an
     * emitter's engage cone and range: what a boresight press with nothing on its line may join.
     */
    private Optional<ShipKey> joinableHull(ShipKey ship, WorldPoint from, WorldVector forward, double range,
            double coneDegrees) {
        ShipKey best = null;
        double nearest = Double.POSITIVE_INFINITY;
        for (Link held : beamsAndChargesOf(ship)) {
            ShipKinematics targetView = views.get(held.target.ship());
            if (targetView == null) {
                continue;
            }
            WorldVector to = targetView.frame().toWorld(held.attachment).minus(from);
            double distance = to.length();
            if (!(distance > 0.0) || distance > range || distance >= nearest) {
                continue;
            }
            double cos = to.dot(forward) / (distance * forward.length());
            if (Math.toDegrees(Math.acos(Math.max(-1.0, Math.min(1.0, cos)))) <= coneDegrees) {
                best = held.target.ship();
                nearest = distance;
            }
        }
        return Optional.ofNullable(best);
    }

    /** Where this ship holds a hull, nearest an emitter: the attachment of its nearest beam or charge on it. */
    private Optional<WorldPoint> heldPoint(ShipKey ship, ShipKey target, WorldPoint from) {
        WorldPoint best = null;
        double nearest = Double.POSITIVE_INFINITY;
        for (Link held : beamsAndChargesOf(ship)) {
            ShipKinematics targetView = views.get(held.target.ship());
            if (!held.target.ship().equals(target) || targetView == null) {
                continue;
            }
            WorldPoint at = targetView.frame().toWorld(held.attachment);
            double distance = at.minus(from).length();
            if (distance < nearest) {
                best = at;
                nearest = distance;
            }
        }
        return Optional.ofNullable(best);
    }

    /** The beams this ship holds and the charges it has locked, unbroken. */
    private List<Link> beamsAndChargesOf(ShipKey ship) {
        List<Link> held = new ArrayList<>();
        for (Link link : links.values()) {
            if (link.source.ship().equals(ship) && link.breaking == null) {
                held.add(link);
            }
        }
        for (EmitterState other : emitters.values()) {
            if (other.locked != null && other.locked.source.ship().equals(ship)) {
                held.add(other.locked);
            }
        }
        return held;
    }

    /** Links one ship holds or latches this tick. */
    private int heldBySource(ShipKey ship) {
        int held = 0;
        for (Link link : links.values()) {
            if (link.source.ship().equals(ship)) {
                held++;
            }
        }
        for (Link link : latching) {
            if (link.source.ship().equals(ship)) {
                held++;
            }
        }
        return held;
    }

    /**
     * Walks again, every {@link TractorTuning#AIM_CHECK_TICKS}, the line of each charging emitter to the hull it is
     * aimed at, within the tick's walk budget; a hull gone, out of range or behind something loses the charge.
     *
     * @return walks spent
     */
    private int checkLocks(TickStamp tick, int budget) {
        int used = 0;
        if (lineOfFire.isEmpty()) {
            return 0;
        }
        for (EmitterState state : new ArrayList<>(emitters.values())) {
            Link link = state.locked;
            if (link == null) {
                continue;
            }
            if (!link.target.equals(liveHandles.get(link.target.ship()))) {
                loseLock(state, TractorFaultCode.TARGET_GONE, tick);
                continue;
            }
            if (used >= budget || tick.tick() - state.lastAimCheck < TractorTuning.AIM_CHECK_TICKS) {
                continue;
            }
            ShipKinematics sourceView = views.get(link.source.ship());
            ShipKinematics targetView = views.get(link.target.ship());
            if (sourceView == null || targetView == null) {
                continue;
            }
            state.lastAimCheck = tick.tick();
            used++;
            WorldPoint from = sourceView.frame().toWorld(link.emitter);
            WorldPoint to = targetView.frame().toWorld(link.attachment);
            double range = components.get(state.id.emitter(), state.id.ship()).value()
                    .flatMap(TractorTypes::tuningOf).map(TractorTuning::rangeMetres).orElse(0.0);
            if (to.minus(from).length() > range) {
                loseLock(state, TractorFaultCode.OUT_OF_RANGE, tick);
                continue;
            }
            Optional<TractorFaultCode> blocked = lineOfFire.get().recheck(
                    link.source, sourceView.frame(), link.emitter, link.target, to);
            if (blocked.isPresent()) {
                loseLock(state, blocked.get(), tick);
            }
        }
        return used;
    }

    /**
     * One link's tick up to its spring, with the caps it holds with: what {@link #finishLink} solves, once every link's
     * share of its group is known.
     */
    private record Prepared(Link link, EmitterState state, TractorTuning tuning, TractorBehaviour behaviour,
            TractorSpringMath.Body source, TractorSpringMath.Body target, double length, double cap, double resisted,
            double fullCap, double accelerationCap) {

        /** The cap the beam holds with this tick, its latch ramp included: what its share of the group is. */
        double effectiveCap() {
            return Math.min(cap, accelerationCap);
        }
    }

    private Prepared prepareLink(Link link, TickStamp tick) {
        EmitterState state = emitters.get(link.emitterId);
        ComponentResult<ComponentRecord> found = components.get(link.emitterId.emitter(), link.emitterId.ship());
        if (!found.isAvailable() || !TractorTypes.isEmitter(found.orElseThrow().typeId())) {
            stageBreak(link, TractorFaultCode.EMITTER_DESTROYED);
            return null;
        }
        ComponentRecord record = found.orElseThrow();
        if (record.operatingState() == ComponentOperatingState.DESTROYED) {
            stageBreak(link, TractorFaultCode.EMITTER_DESTROYED);
            return null;
        }
        if (record.operatingState() == ComponentOperatingState.INOPERATIVE || switchedOff(link.emitterId)) {
            stageBreak(link, TractorFaultCode.EMITTER_OFFLINE);
            return null;
        }
        TractorTuning tuning = tuningOf(record);
        TractorBehaviour behaviour = tuning.behaviour();
        ShipKinematics sourceView = views.get(link.source.ship());
        ShipKinematics targetView = views.get(link.target.ship());
        if (sourceView == null || targetView == null) {
            link.viewMissing++;
            if (link.viewMissing > behaviour.viewLostTicks()) {
                stageBreak(link, TractorFaultCode.VIEW_LOST);
            }
            return null;
        }
        link.viewMissing = 0;

        state.servedWatts = power.servedWatts(link.source.ship(), record.key());
        double served = TractorPowerHeatMath.servedFraction(state.servedWatts, state.demandWatts);
        link.served = served;
        if (TractorPowerHeatMath.underPowered(served, behaviour)) {
            link.underPowered++;
            if (link.underPowered >= behaviour.powerLostTicks()) {
                stageBreak(link, TractorFaultCode.POWER_LOST);
                return null;
            }
        } else {
            link.underPowered = 0;
        }

        int strength = extensionOf(record).strengthPermille();
        if (link.mode == TractorMode.PULL) {
            link.holdLength = Math.max(behaviour.minStandoffMetres(),
                    link.holdLength - behaviour.reelMetresPerTick(strength));
            if (link.holdLength <= behaviour.minStandoffMetres()) {
                link.mode = TractorMode.HOLD;
                events.add(event(TractorLinkHook.Kind.MODE_CHANGED, link, Optional.empty(), tick));
            }
        } else if (link.mode == TractorMode.PUSH) {
            link.holdLength = Math.min(tuning.pushReleaseMetres(),
                    link.holdLength + behaviour.reelMetresPerTick(strength));
        } else if (link.mode == TractorMode.TOW && !Double.isNaN(link.lengthTarget)) {
            // ADR-0081 D2: the tether is reeled to the crew's tow length at the reel rate, either way.
            double reel = behaviour.reelMetresPerTick(strength);
            double remaining = link.lengthTarget - link.holdLength;
            link.holdLength = Math.abs(remaining) <= reel
                    ? link.lengthTarget : link.holdLength + Math.copySign(reel, remaining);
        }

        TractorSpringMath.Body source = TractorSpringMath.Body.of(sourceView);
        TractorSpringMath.Body target = TractorSpringMath.Body.of(targetView);
        WorldPoint emitterWorld = source.frame().toWorld(link.emitter);
        WorldPoint attachmentWorld = target.frame().toWorld(link.attachment);
        WorldVector beam = attachmentWorld.minus(emitterWorld);
        double length = beam.length();
        if (!Double.isFinite(length)) {
            stageBreak(link, TractorFaultCode.NUMERIC_FAULT);
            return null;
        }
        if (length > tuning.breakRangeMetres()) {
            stageBreak(link, TractorFaultCode.OUT_OF_RANGE);
            return null;
        }
        WorldVector axis = source.frame().toWorld(record.placement().forward());
        // ADR-0081 D2: the cone governs acquisition; only a reel along the emitter's own axis keeps it.
        if (link.mode.keepsHoldCone() && length >= TractorLineOfFire.MIN_CHECKED_LENGTH_METRES
                && angleDegrees(axis, beam) > behaviour.holdConeDegrees()) {
            stageBreak(link, TractorFaultCode.OUT_OF_ARC);
            return null;
        }
        if (link.mode == TractorMode.PUSH && length >= tuning.pushReleaseMetres() - PUSH_RELEASE_TOLERANCE_METRES) {
            stageBreak(link, TractorFaultCode.PUSHED_CLEAR);
            return null;
        }

        double health = record.health().maximum() <= 0
                ? 0.0
                : (double) record.health().current() / record.health().maximum();
        double cap = TractorSpringMath.forceCap(tuning, strength, served, health, length, link.ticksSolved + 1);
        // ADR-0148: a polarized target hull takes a share of the force off, never all of it, and pays for it.
        double resisted = link.attachmentCell == null ? 0.0
                : Math.max(0.0, Math.min(0.9, resistance.resistance(link.target.ship(), link.attachmentCell)));
        cap *= 1.0 - resisted;
        // Tractor v2: what the group plans with is the cap once the latch ramp is over, not the ramp's share.
        double accelerationCap = TractorSpringMath.accelerationCap(
                behaviour, source.mass().massKg(), target.mass().massKg());
        double fullCap = Math.min(accelerationCap,
                TractorSpringMath.forceCap(tuning, strength, served, health, length, Long.MAX_VALUE / 4)
                        * (1.0 - resisted));
        return new Prepared(link, state, tuning, behaviour, source, target, length, cap, resisted, fullCap,
                accelerationCap);
    }

    /**
     * Solves one group's beams together (plan 3.2): each pulls its share of one beam with the caps together. A share is
     * the beam's cap now (its latch ramp included) over the group's, so a helper still ramping in takes no more of the
     * load than it can give; strain is judged against the caps with the ramps done, the same on every beam. The pull is
     * clamped to the group's acceleration cap, the sum of its beams', so N beams pull up to N times what one does, as
     * they did before they shared it. A beam that joins a group already holding takes the group's hold and the load
     * it has taken up ({@link #alignJoiners}). A beam that goes in this pass (strained out, tripped, not a number)
     * publishes nothing, and the others are solved again without it, so the tick it goes is not short.
     *
     * <p>The beams of a group carry one strain, so they reach the limit in the same pass. Only one of them goes
     * ({@link #givesFirst}), and the others are given plan 3.3 step 7's grace in that pass: for
     * {@link TractorTuning#ANTI_CASCADE_TICKS} their strain grows at half the rate and stays under the limit.
     */
    private void solveGroup(List<Prepared> members, TickStamp tick) {
        alignJoiners(members);
        List<Prepared> left = new ArrayList<>(members);
        Link first = members.get(0).link;
        Group group = groups.get(new GroupKey(first.source.ship(), first.target.ship()));
        boolean grace = group != null && tick.tick() < group.antiCascadeUntil;
        while (!left.isEmpty()) {
            double ramped = 0.0;
            double full = 0.0;
            double acceleration = 0.0;
            for (Prepared prepared : left) {
                ramped += prepared.effectiveCap();
                full += prepared.fullCap;
                acceleration += prepared.accelerationCap;
            }
            List<Trial> trials = new ArrayList<>(left.size());
            for (Prepared prepared : left) {
                double share = ramped > 0.0 ? prepared.effectiveCap() / ramped : 1.0 / left.size();
                trials.add(trial(prepared, share, ramped, full, acceleration, grace));
            }
            List<Trial> gone = new ArrayList<>();
            List<Trial> holding = new ArrayList<>();
            double overstrained = Double.NEGATIVE_INFINITY;
            for (Trial trial : trials) {
                if (trial.fault() == TractorFaultCode.OVERSTRAINED) {
                    overstrained = Math.max(overstrained, trial.strain());
                    holding.add(trial);
                } else if (trial.fault() != null) {
                    gone.add(trial);
                } else {
                    holding.add(trial);
                }
            }
            if (overstrained > Double.NEGATIVE_INFINITY) {
                // The group is past its limit: one of its beams goes, chosen from all of them by a fixed order (each
                // beam solves its own spring, so which crosses first is a matter of its cell), at the group's strain.
                // From this pass the others are in the grace, and are solved again without it.
                Trial chosen = givesFirst(holding);
                gone.add(new Trial(chosen.prepared(), chosen.share(), chosen.result(), chosen.dockRest(),
                        chosen.dock(), Math.max(chosen.strain(), overstrained), chosen.strainBefore(), chosen.ask(),
                        chosen.heat(), chosen.tripped(), chosen.damaging(), TractorFaultCode.OVERSTRAINED));
                if (left.size() > 1) {
                    grace = true;
                    if (group != null) {
                        group.antiCascadeUntil = tick.tick() + TractorTuning.ANTI_CASCADE_TICKS;
                    }
                }
            }
            if (gone.isEmpty()) {
                for (Trial trial : trials) {
                    commit(trial, tick);
                }
                return;
            }
            for (Trial trial : gone) {
                commitGone(trial, tick);
                left.remove(trial.prepared());
            }
        }
    }

    /**
     * Of the beams of a group past its limit, the one that goes (the others are given the grace): the weakest, its
     * cap with the ramp done, caps within 1 % of the least counted equal; between equals the one that latched last,
     * and then the newest link. The strongest beams and the one holding longest stay on her.
     */
    private static Trial givesFirst(List<Trial> holding) {
        double least = Double.POSITIVE_INFINITY;
        for (Trial trial : holding) {
            least = Math.min(least, trial.prepared.fullCap);
        }
        Trial chosen = null;
        for (Trial trial : holding) {
            if (trial.prepared.fullCap > least * 1.01) {
                continue;
            }
            Link link = trial.prepared.link;
            if (chosen == null || link.committedAt > chosen.prepared.link.committedAt
                    || link.committedAt == chosen.prepared.link.committedAt && link.id > chosen.prepared.link.id) {
                chosen = trial;
            }
        }
        return chosen;
    }

    /**
     * A beam latched onto a hull its group already holds takes the group's hold: its rest point is put where the
     * group's reference beam (the one holding longest) holds her, and it starts with the load the reference has taken
     * up, so it pulls with the group rather than holding her where it caught her. Alone, or latched with the others on
     * one tick, nothing changes.
     */
    private static void alignJoiners(List<Prepared> members) {
        if (members.size() < 2) {
            return;
        }
        Prepared reference = null;
        for (Prepared prepared : members) {
            Link link = prepared.link;
            if (link.ticksSolved > 0 && (reference == null || link.ticksSolved > reference.link.ticksSolved
                    || link.ticksSolved == reference.link.ticksSolved && link.id < reference.link.id)) {
                reference = prepared;
            }
        }
        if (reference == null) {
            return;
        }
        Link lead = reference.link;
        for (Prepared prepared : members) {
            Link link = prepared.link;
            if (link.ticksSolved > 0 || link.mode != lead.mode) {
                continue;
            }
            if (link.mode == TractorMode.TOW) {
                double stretch = reference.length - lead.holdLength;
                link.holdLength = Math.max(0.0, prepared.length - stretch);
                link.loadIntegral = lead.loadIntegral;
            } else if (link.mode == TractorMode.DOCK) {
                if (link.dock != null && lead.dock != null && link.dock.point.equals(lead.dock.point)) {
                    link.dock.rest = lead.dock.rest;
                    link.dockIntegral = lead.dockIntegral;
                }
            } else {
                WorldPoint leadRest = reference.source.frame().toWorld(
                        new TractorSpringMath.Link(lead.emitter, lead.holdDirection, lead.holdLength, lead.attachment)
                                .restPoint());
                WorldVector error = reference.target.frame().toWorld(lead.attachment).minus(leadRest);
                WorldPoint rest = prepared.target.frame().toWorld(link.attachment).plus(error.scaled(-1.0));
                ModelVector hold = prepared.source.frame().toModel(rest).minus(link.emitter);
                if (hold.length() > 1e-6 && Double.isFinite(hold.length())) {
                    link.holdDirection = normalised(hold);
                    link.holdLength = hold.length();
                }
                link.loadIntegral = lead.loadIntegral;
            }
        }
    }

    /** One beam's solve in its group, nothing yet written back: {@link #commit} or {@link #commitGone} does. */
    private record Trial(Prepared prepared, double share, TractorSpringMath.Result result, ModelPoint dockRest,
            TractorDockMath.Result dock, double strain, double strainBefore, double ask, double heat, boolean tripped,
            boolean damaging, TractorFaultCode fault) {
    }

    private Trial trial(Prepared prepared, double share, double groupCap, double groupFullCap,
            double groupAccelerationCap, boolean grace) {
        Link link = prepared.link;
        TractorBehaviour behaviour = prepared.behaviour;
        TractorSpringMath.Body source = prepared.source;
        TractorSpringMath.Body target = prepared.target;
        TractorSpringMath.Result result;
        ModelPoint dockRest = null;
        TractorDockMath.Result dock = null;
        if (link.mode == TractorMode.TOW) {
            result = TractorTetherMath.solve(source, target, link.emitter, link.attachment, link.holdLength,
                    link.loadIntegral, groupCap, groupAccelerationCap, behaviour);
        } else if (link.mode == TractorMode.DOCK && link.dock != null) {
            // ADR-0081 D3: the rest point is first taken where the craft is, then carried toward the dock point.
            TractorDocks.DockPoint point = link.dock.point;
            WorldPoint referenceWorld = target.frame().toWorld(point.reference());
            ModelPoint rest = link.dock.rest == null ? source.frame().toModel(referenceWorld) : link.dock.rest;
            double lag = referenceWorld.distanceTo(source.frame().toWorld(rest));
            dockRest = TractorDockMath.advance(rest, point.dock(), lag, behaviour);
            dock = TractorDockMath.solve(source, target,
                    new TractorDockMath.Link(link.emitter, dockRest, point.dock(), point.dockForward(), point.dockUp(),
                            point.reference(), point.craftForward(), point.craftUp()),
                    link.dockIntegral, groupCap, groupAccelerationCap, behaviour);
            result = dock.spring();
        } else {
            result = TractorSpringMath.solve(
                    source, target,
                    new TractorSpringMath.Link(link.emitter, link.holdDirection, link.holdLength, link.attachment),
                    link.loadIntegral, groupCap, groupAccelerationCap, behaviour);
        }
        if (!result.finite()) {
            return new Trial(prepared, share, result, dockRest, dock, link.strain, link.strain, link.ask,
                    prepared.state.heat, prepared.state.tripped, prepared.state.damaging,
                    TractorFaultCode.NUMERIC_FAULT);
        }
        double strainBefore = link.strain;
        // The latch ramp eases the force in; it does not weaken the beam. Strain is the spring's ask past the caps the
        // group holds with once every ramp is done, or a hull already running when the beam takes her (the tow line
        // film's warm re-latch, live on 31 December) would tear it off in the ramp's first ticks. It is the whole ask
        // past the beams' caps together (plan 3.2): the same on every beam of the group.
        double strain = TractorSpringMath.strainStep(strainBefore, result.overload(groupFullCap), behaviour);
        if (grace) {
            // Plan 3.3 step 7: just after one of the group's beams snapped, the others do not follow it off: their
            // strain grows at half the rate and stays under the limit until the grace is over.
            double damped = TractorGroupPlanner.damped(strainBefore, strain, TractorTuning.ANTI_CASCADE_STRAIN_FACTOR);
            strain = Math.min(damped, Math.nextDown(behaviour.strainLimit()));
        }
        double ask = result.unclampedForce().length() * share;
        if (strain >= behaviour.strainLimit()) {
            return new Trial(prepared, share, result, dockRest, dock, strain, strainBefore, ask, prepared.state.heat,
                    prepared.state.tripped, prepared.state.damaging, TractorFaultCode.OVERSTRAINED);
        }
        double heat = TractorPowerHeatMath.heatStep(
                prepared.state.heat, result.force().length() * share / prepared.tuning.maxForceNewtons(), behaviour);
        boolean tripped = TractorPowerHeatMath.tripped(heat, prepared.state.tripped, behaviour);
        boolean damaging = TractorPowerHeatMath.damaging(heat, behaviour);
        return new Trial(prepared, share, result, dockRest, dock, strain, strainBefore, ask, heat, tripped, damaging,
                tripped ? TractorFaultCode.EMITTER_OVERHEATED : null);
    }

    /** Writes back a beam that holds this tick: its load, strain, heat and the wrenches it publishes. */
    private void commit(Trial trial, TickStamp tick) {
        Prepared prepared = trial.prepared;
        Link link = prepared.link;
        EmitterState state = prepared.state;
        double share = trial.share;
        TractorSpringMath.Result result = trial.result;
        link.fullCap = prepared.fullCap;
        link.share = share;
        // D13: the load the beam has taken up along its axis is carried to the next tick, so a grounded
        // hull's friction or a thrusting target's pull is met with up to the cap, not with a fixed stretch.
        link.loadIntegral = result.loadIntegral();
        commitDock(trial, tick);
        WorldVector pulled = result.force().scaled(share);
        if (prepared.resisted > 0.0) {
            // The force the hull took off this tick: what the beam would have pulled with the share restored.
            resistance.resisted(link.target.ship(), link.attachmentCell,
                    pulled.length() * prepared.resisted / (1.0 - prepared.resisted));
        }
        link.strain = trial.strain;
        link.ask = trial.ask;
        warnOfStrain(trial, tick);
        state.heat = trial.heat;
        state.tripped = trial.tripped;
        state.damaging = trial.damaging;
        link.ticksSolved++;
        link.beamLength = prepared.length;
        link.cap = prepared.effectiveCap();
        link.force = pulled;
        link.torque = result.torque().scaled(share);
        link.onSource = scaled(result.onSource(), share);
        link.onTarget = scaled(result.onTarget(), share);
        state.lastLength = prepared.length;
        ledger.put(link.id, link.source, tick, link.onSource);
        ledger.put(link.id, link.target, tick, link.onTarget);
    }

    /** Writes back what a beam that goes this tick had reached, and stages its break; it publishes nothing. */
    private void commitGone(Trial trial, TickStamp tick) {
        Link link = trial.prepared.link;
        if (trial.fault != TractorFaultCode.NUMERIC_FAULT) {
            link.fullCap = trial.prepared.fullCap;
            link.share = trial.share;
            link.loadIntegral = trial.result.loadIntegral();
            commitDock(trial, tick);
            link.strain = trial.strain;
            link.ask = trial.ask;
            warnOfStrain(trial, tick);
            if (trial.fault == TractorFaultCode.EMITTER_OVERHEATED) {
                EmitterState state = trial.prepared.state;
                state.heat = trial.heat;
                state.tripped = trial.tripped;
                state.damaging = trial.damaging;
            }
        }
        stageBreak(link, trial.fault);
    }

    private void warnOfStrain(Trial trial, TickStamp tick) {
        TractorBehaviour behaviour = trial.prepared.behaviour;
        double warning = behaviour.strainLimit() * STRAIN_WARNING_FRACTION;
        if (trial.strainBefore < warning && trial.strain >= warning && trial.strain < behaviour.strainLimit()) {
            groupEvents.add(groupEvent(TractorGroupEventKind.STRAIN_WARNING, trial.prepared.link, Optional.empty(),
                    tick));
        }
    }

    /** A DOCK link's progress (ADR-0081 D3): where the rest point has been carried and how far she has come. */
    private void commitDock(Trial trial, TickStamp tick) {
        Link link = trial.prepared.link;
        DockState dock = link.dock;
        if (trial.dock == null || dock == null) {
            return;
        }
        dock.rest = trial.dockRest;
        TractorDockMath.Result result = trial.dock;
        TractorBehaviour behaviour = trial.prepared.behaviour;
        if (result.finite()) {
            link.dockIntegral = result.loadIntegral();
            dock.distance = result.distanceToDockMetres();
            dock.attitudeDegrees = Math.toDegrees(result.attitudeErrorRadians());
            dock.relativeSpeed = result.spring().relativeVelocity().length();
            dock.restAtDock = dock.rest.equals(dock.point.dock());
            dock.docked = result.docked(dock.restAtDock, behaviour);
        }
        if (dock.docked && !dock.told) {
            // Tractor v2: the clamps' sound and the film's DOCKED shot, once a docking.
            dock.told = true;
            groupEvents.add(groupEvent(TractorGroupEventKind.DOCKED, link, Optional.empty(), tick));
        }
    }

    private static Wrench scaled(Wrench wrench, double share) {
        return share == 1.0 ? wrench
                : new Wrench(wrench.forceNewtons().scaled(share), wrench.torqueNewtonMetres().scaled(share));
    }

    /**
     * How long an otherwise idle emitter keeps its last fault for {@code inspect tractor}: a minute of
     * Voidcraft ticks. Bounded by the emitters that faulted in that minute.
     */
    static final long FAULT_RETENTION_TICKS = 1_200L;

    /** How close to its release length a push must actually be before it lets go, metres. */
    static final double PUSH_RELEASE_TOLERANCE_METRES = 0.5;

    // -----------------------------------------------------------------
    // P7: engages and line checks
    // -----------------------------------------------------------------

    /**
     * Resolves pending engages and re-checks held links' lines, within the server-wide budget.
     *
     * <p>Order: links a damage commit struck first (their latch may be gone), then pending engages in
     * the order they were requested, then charging locks whose re-check is due (tractor v2), then held links
     * whose re-check is due, from a cursor that
     * rotates through the link ids so no link is starved. A pending engage the budget does not reach
     * waits for the next tick.
     *
     * @param directory the active set
     * @param tick the resolving tick
     */
    @CalledIn(TickPhase.P7_RESOLVE_INTERACTIONS)
    public void resolve(ShipDirectory directory, TickStamp tick) {
        Objects.requireNonNull(directory, "directory");
        Objects.requireNonNull(tick, "tick");
        int budget = TractorBehaviour.DEFAULT.lineChecksPerTick();
        int used = 0;
        for (Link link : links.values()) {
            if (used >= budget) {
                break;
            }
            if (link.forced && link.breaking == null && check(link, tick)) {
                used++;
            }
        }
        for (EmitterState state : new ArrayList<>(emitters.values())) {
            if (state.pending == null) {
                continue;
            }
            if (resolveEngage(state, directory, tick, used < budget)) {
                used++;
            }
        }
        // Tractor v2: charging locks after new engages, so a fleet of charging emitters never starves an acquisition.
        used += checkLocks(tick, budget - used);
        if (!links.isEmpty() && used < budget) {
            List<Long> order = new ArrayList<>(links.keySet());
            int start = 0;
            while (start < order.size() && order.get(start) <= cursor) {
                start++;
            }
            for (int step = 0; step < order.size() && used < budget; step++) {
                Link link = links.get(order.get((start + step) % order.size()));
                if (link.breaking == null && tick.tick() >= link.nextCheck && check(link, tick)) {
                    used++;
                    cursor = link.id;
                }
            }
        }
        lineChecksLastTick = used;
        lineChecksTotal += used;
    }

    /** One line check of a held link. Returns whether a walk was spent. */
    private boolean check(Link link, TickStamp tick) {
        link.forced = false;
        if (lineOfFire.isEmpty()) {
            return false;
        }
        ShipKinematics sourceView = views.get(link.source.ship());
        ShipKinematics targetView = views.get(link.target.ship());
        if (sourceView == null || targetView == null) {
            return false;
        }
        TractorLineOfFire line = lineOfFire.get();
        ShipFrame sourceFrame = sourceView.frame();
        ShipFrame targetFrame = targetView.frame();
        TractorBehaviour behaviour = behaviourOf(link);
        if (!line.attachmentSolid(link.target, link.attachmentCell)) {
            Optional<TractorLineOfFire.Latch> moved = line.relatch(link.source, sourceFrame, link.emitter, link.target,
                    targetFrame.toWorld(link.attachment), behaviour.reLatchRadiusMetres());
            if (moved.isEmpty()) {
                stageBreak(link, TractorFaultCode.ATTACHMENT_LOST);
                return true;
            }
            link.attachmentCell = moved.get().cell();
            link.attachment = moved.get().cell().centreInModel();
        }
        Optional<TractorFaultCode> blocked = line.recheck(
                link.source, sourceFrame, link.emitter, link.target, targetFrame.toWorld(link.attachment));
        if (blocked.isEmpty()) {
            link.graceStart = -1L;
            link.graceCode = null;
            link.nextCheck = tick.tick() + behaviour.lineCheckIntervalTicks();
        } else if (link.graceStart < 0L) {
            link.graceStart = tick.tick();
            link.graceCode = blocked.get();
            link.nextCheck = tick.tick() + behaviour.occlusionGraceTicks();
        } else if (tick.tick() - link.graceStart >= behaviour.occlusionGraceTicks()) {
            stageBreak(link, blocked.get());
        } else {
            link.graceCode = blocked.get();
            link.nextCheck = link.graceStart + behaviour.occlusionGraceTicks();
        }
        return true;
    }

    /** Resolves one pending engage. Returns whether a line walk was spent. */
    private boolean resolveEngage(EmitterState state, ShipDirectory directory, TickStamp tick, boolean mayWalk) {
        Pending pending = state.pending;
        if (!pending.ship.equals(liveHandles.get(pending.ship.ship()))) {
            dropPending(state, tick);
            return false;
        }
        Optional<TractorFaultCode> unusable = unusable(state.id.emitter(), state.id.ship());
        if (unusable.isPresent()) {
            refuse(state, unusable.get(), tick);
            return false;
        }
        if (state.tripped) {
            refuse(state, TractorFaultCode.EMITTER_OVERHEATED, tick);
            return false;
        }
        ComponentRecord record = components.get(state.id.emitter(), state.id.ship()).orElseThrow();
        Optional<TractorFaultCode> cycle = machineOf(state, record, tick).engageRefusal();
        if (cycle.isPresent()) {
            refuse(state, cycle.get(), tick);
            return false;
        }
        TractorTuning tuning = tuningOf(record);
        TractorBehaviour behaviour = tuning.behaviour();
        state.servedWatts = power.servedWatts(state.id.ship(), record.key());
        double served = TractorPowerHeatMath.servedFraction(state.servedWatts, state.demandWatts);
        if (TractorPowerHeatMath.underPowered(served, behaviour)) {
            pending.underPoweredTicks++;
            if (pending.underPoweredTicks >= behaviour.powerLostTicks()) {
                refuse(state, TractorFaultCode.POWER_LOST, tick);
            }
            return false;
        }
        int held = heldBySource(state.id.ship());
        for (EmitterState other : emitters.values()) {
            if (other != state && other.locked != null && other.locked.source.ship().equals(state.id.ship())) {
                held++;
            }
        }
        if (held >= behaviour.maxLinksPerShip() || links.size() + latching.size() >= behaviour.maxLinksServer()) {
            refuse(state, TractorFaultCode.LINK_CAP, tick);
            return false;
        }
        ShipKinematics sourceView = views.get(state.id.ship());
        if (sourceView == null) {
            return false;
        }
        if (lineOfFire.isEmpty()) {
            refuse(state, TractorFaultCode.NO_HULL_ON_LINE, tick);
            return false;
        }
        if (!mayWalk) {
            return false;
        }
        ShipFrame frame = sourceView.frame();
        ModelPoint emitter = record.placement().cell().centreInModel();
        ModelVector forward = record.placement().forward();
        ModelVector direction = forward;
        Optional<ShipKey> designated = Optional.empty();
        if (pending.join != null) {
            Optional<WorldPoint> joined = heldPoint(state.id.ship(), pending.join, frame.toWorld(emitter))
                    .or(() -> groupAim(state.id.ship(), pending.join));
            if (joined.isEmpty()) {
                refuse(state, TractorFaultCode.NO_HULL_ON_LINE, tick);
                return false;
            }
            // A join reaches only a hull inside this emitter's reach and cone; anything else is no hull on its line.
            Bearing bears = bearing(record, frame, joined.get());
            if (bears.refusal().isPresent()) {
                refuse(state, TractorFaultCode.NO_HULL_ON_LINE, tick);
                return false;
            }
            direction = bears.direction();
            designated = Optional.of(pending.join);
        } else if (pending.aim == TractorAim.DESIGNATED) {
            TractorDesignations.Resolution resolution = designations.resolve(
                    pending.observer.orElseThrow(), pending.ship, tick);
            if (resolution.refusal().isPresent()) {
                refuse(state, resolution.refusal().get(), tick);
                return false;
            }
            if (pending.lead != null && !resolution.target().filter(pending.lead.target::equals).isPresent()) {
                // The seat designated another hull since the crew's order: the order was for the one it named then.
                dropPending(state, tick);
                return false;
            }
            Bearing bears = bearing(record, frame, resolution.aimPoint().orElseThrow());
            if (bears.refusal().isPresent()) {
                refuse(state, bears.refusal().get(), tick);
                return false;
            }
            direction = bears.direction();
            designated = resolution.target();
        }
        TractorLineOfFire.Outcome outcome = lineOfFire.get().engage(
                pending.ship, frame, emitter, direction, tuning.rangeMetres(), designated);
        if (outcome.refusal().isPresent()) {
            Optional<ShipKey> joinable = outcome.refusal().get() == TractorFaultCode.NO_HULL_ON_LINE
                    && pending.aim == TractorAim.BORESIGHT && pending.join == null && !pending.automatic
                    && pending.volley == null
                    ? joinableHull(state.id.ship(), frame.toWorld(emitter), frame.toWorld(forward),
                            tuning.rangeMetres(), behaviour.engageConeDegrees())
                    : Optional.empty();
            if (joinable.isPresent()) {
                // Tractor v2 (plan 3.2, "aim ok"): nothing on its line, but the ship holds a hull inside this
                // emitter's engage cone and range. The next tick's walk aims at that hull instead.
                pending.join = joinable.get();
                return true;
            }
            refuse(state, outcome.refusal().get(), tick);
            return true;
        }
        TractorLineOfFire.Latch latch = outcome.latch().orElseThrow();
        ShipResult<ShipHandle> live = directory.resolve(latch.target().ship());
        if (!live.isAvailable() || !live.orElseThrow().equals(latch.target())) {
            refuse(state, TractorFaultCode.NO_HULL_ON_LINE, tick);
            return true;
        }
        if (latch.target().ship().equals(pending.ship.ship())) {
            refuse(state, TractorFaultCode.SELF_TARGET, tick);
            return true;
        }
        Optional<String> protectedBy = protection.refusal(pending.ship, latch.target(), pending.principal);
        if (protectedBy.isPresent()) {
            refuse(state, TractorFaultCode.TARGET_PROTECTED, tick);
            return true;
        }
        WorldPoint emitterWorld = frame.toWorld(emitter);
        WorldVector beam = latch.point().minus(emitterWorld);
        double length = beam.length();
        ModelVector hold = length >= TractorLineOfFire.MIN_CHECKED_LENGTH_METRES
                ? normalised(frame.toModel(beam))
                : normalised(forward);
        DockState dock = null;
        if (pending.mode == TractorMode.DOCK) {
            // ADR-0081 D3: a DOCK engage latches only a hull this ship has a dock point for.
            TractorDocks.Resolution resolution = docks.resolve(pending.ship, emitter, latch.target());
            if (resolution.refusal().isPresent()) {
                refuse(state, resolution.refusal().get(), tick);
                return true;
            }
            dock = new DockState(resolution.point().orElseThrow());
        }
        Link link = new Link(nextLinkId++, state.id, pending.ship, latch.target(), emitter, latch.cell(),
                hold, length, pending.mode, tick);
        link.dock = dock;
        if (pending.mode == TractorMode.TOW) {
            link.lengthTarget = towSettingOf(state.id);
        }
        link.nextCheck = tick.tick() + behaviour.lineCheckIntervalTicks();
        link.beamLength = length;
        link.order = pending;
        state.pending = null;
        TractorEmitterMachine machine = state.machine;
        if (pending.automatic && !machine.warmTarget().filter(latch.target().ship()::equals).isPresent()) {
            // An automatic re-latch takes only the hull it lost, never whatever is on its line now.
            return true;
        }
        Group group = groupOf(state.id.ship(), latch.target().ship());
        if (!pending.automatic && pending.called == null) {
            // The crew engaged this hull by hand: "Can't hold her" is theirs to overrule.
            group.cantHold = false;
        }
        if (pending.called != null && !pending.called.equals(group.key)) {
            // Called for one hull, it found another on its line: it does not take it.
            group.called.remove(state.id);
            return true;
        }
        if (pending.volley != null) {
            pending.volley.bore = true;
            settle(pending.volley, tick);
        }
        if (!pending.automatic && pending.called == null && pending.observer.isPresent()) {
            // The crew's order reached an emitter that takes it: there is no refusal to tell its seat.
            SeatRefusal told = seatRefusals.get(pending.observer.get());
            if (told != null && told.source().equals(state.id.ship())) {
                seatRefusals.remove(pending.observer.get());
            }
        }
        TractorEmitterMachine.Signal signal = machine.engage(pending.mode,
                quickEligible(state.id.ship(), latch.target().ship(), tick.tick()), latch.target().ship(),
                tick.tick(), pending.automatic);
        if (pending.unarm) {
            machine.disarm(stayArmed(state), tick.tick());
        }
        if (signal == TractorEmitterMachine.Signal.FIRE) {
            // Warm: the field is still up, the beam goes out this tick.
            latching.add(link);
            machine.latched(behaviour.latchRampTicks(), tick.tick());
            return true;
        }
        state.locked = link;
        state.lastAimCheck = tick.tick();
        if (pending.called != null && group.syncOpen) {
            machine.holdForSync(true);
        }
        if (signal == TractorEmitterMachine.Signal.BOOT_STARTED) {
            groupEvents.add(groupEvent(TractorGroupEventKind.BOOT_START, link, Optional.empty(),
                    machine.phaseTicks(), tick));
        } else if (signal == TractorEmitterMachine.Signal.CHARGE_STARTED) {
            groupEvents.add(groupEvent(TractorGroupEventKind.CHARGE_START, link, Optional.empty(),
                    machine.phaseTicks(), tick));
        }
        return true;
    }

    // -----------------------------------------------------------------
    // P8: commit
    // -----------------------------------------------------------------

    /**
     * Commits this tick's latches and breaks, heat and self-damage, and tells the journal and hooks.
     *
     * @param tick the committing tick
     */
    @CalledIn(TickPhase.P8_COMMIT)
    public void commit(TickStamp tick) {
        Objects.requireNonNull(tick, "tick");
        for (Link link : latching) {
            EmitterState state = stateOf(link.emitterId);
            if (state.linkId != null) {
                continue;
            }
            links.put(link.id, link);
            link.committedAt = tick.tick();
            state.linkId = link.id;
            events.add(event(TractorLinkHook.Kind.LATCHED, link, Optional.empty(), tick));
            groupEvents.add(groupEvent(TractorGroupEventKind.LATCH, link, Optional.empty(), tick));
            // Whoever's order it was, one of her beams holds that hull now: a seat refused on her has nothing to fix.
            ShipKey held = link.target.ship();
            seatRefusals.values().removeIf(told -> told.source().equals(link.source.ship())
                    && told.target().filter(held::equals).isPresent());
        }
        latching.clear();
        for (Link link : new ArrayList<>(links.values())) {
            if (link.breaking != null) {
                endNow(link, link.breaking, tick);
            }
        }
        for (EmitterState state : new ArrayList<>(emitters.values())) {
            writeBack(state, tick);
        }
        emitters.values().removeIf(state -> state.idle(tick.tick()));
        if (tick.tick() % TractorWire.EMITTER_REFRESH_TICKS == 0) {
            long now = tick.tick();
            forgetOlder(heldRecently, now - TractorTuning.QUICK_WINDOW_TICKS);
            forgetOlder(strainOuts, now - TractorTuning.CANT_HOLD_TICKS);
        }
        List<TractorLinkHook.Event> committed = List.copyOf(events);
        events.clear();
        for (TractorLinkHook.Event event : committed) {
            journal(event);
            for (TractorLinkHook hook : hooks) {
                try {
                    hook.onTractorEvent(event);
                } catch (RuntimeException failed) {
                    if (hookFailures < Long.MAX_VALUE) {
                        hookFailures++;
                    }
                }
            }
        }
        List<TractorGroupEvent> grouped = List.copyOf(groupEvents);
        groupEvents.clear();
        for (TractorGroupEvent event : grouped) {
            for (TractorGroupHook hook : groupHooks) {
                try {
                    hook.onGroupEvent(event);
                } catch (RuntimeException failed) {
                    if (hookFailures < Long.MAX_VALUE) {
                        hookFailures++;
                    }
                }
            }
        }
    }

    private void writeBack(EmitterState state, TickStamp tick) {
        ComponentResult<ComponentRecord> found = components.get(state.id.emitter(), state.id.ship());
        if (!found.isAvailable() || !TractorTypes.isEmitter(found.orElseThrow().typeId())) {
            return;
        }
        ComponentRecord record = found.orElseThrow();
        TractorBehaviour behaviour = tuningOf(record).behaviour();
        TractorEmitterExtension extension = extensionOf(record);
        int quantised = TractorPowerHeatMath.quantised(state.heat, behaviour);
        boolean damage = state.damaging && record.health().current() > 0;
        state.damaging = false;
        if (quantised == extension.heat() && state.tripped == extension.tripped() && !damage) {
            return;
        }
        ComponentHealth health = record.health();
        ComponentOperatingState operating = record.operatingState();
        ComponentCause cause = ComponentCause.EXPLICIT_MUTATION;
        if (damage) {
            health = health.withCurrent(Math.max(0, health.current() - 1));
            operating = health.isIntact() ? ComponentOperatingState.DEGRADED : ComponentOperatingState.DESTROYED;
            cause = ComponentCause.DAMAGE;
        }
        components.update(record.key(), state.id.ship(), record.revision(), health, operating,
                Optional.of(extension.withHeat(quantised, state.tripped)), cause, tick);
    }

    // -----------------------------------------------------------------
    // Listeners
    // -----------------------------------------------------------------

    /**
     * Any lifecycle transition of either ship ends the links it was part of: every transition bumps
     * the incarnation, so a link holding the old handle would be solved against a ship that no longer
     * is. Links are not persisted and are not carried across a transition either.
     */
    @Override
    public void onLifecycleTransition(ShipLifecycleTransition transition) {
        Objects.requireNonNull(transition, "transition");
        ShipKey key = transition.after().ship();
        liveHandles.put(key, transition.after());
        for (Link link : new ArrayList<>(links.values())) {
            if (link.source.ship().equals(key)) {
                endNow(link, TractorFaultCode.SOURCE_LIFECYCLE, transition.tick());
            } else if (link.target.ship().equals(key)) {
                endNow(link, TractorFaultCode.TARGET_GONE, transition.tick());
            }
        }
        latching.removeIf(link -> link.source.ship().equals(key) || link.target.ship().equals(key));
        for (EmitterState state : emitters.values()) {
            if (state.pending != null && state.pending.ship.ship().equals(key)) {
                dropPending(state, transition.tick());
            }
        }
        views.remove(key);
        groups.keySet().removeIf(group -> group.source().equals(key) || group.target().equals(key));
        ledger.forgetShip(key);
        if (transition.to() == ShipLifecycleState.RETIRED) {
            if (settingsShips().contains(key) || settingsDirty.contains(key)) {
                settingsRetired.add(key);
            }
            settingsDirty.remove(key);
            liveHandles.remove(key);
            emitters.keySet().removeIf(id -> id.ship().equals(key));
            switches.keySet().removeIf(id -> id.ship().equals(key));
            waitingSwitches.remove(key);
            catchLists.remove(key);
            catchTries.keySet().removeIf(group -> group.source().equals(key) || group.target().equals(key));
            for (Map.Entry<ShipKey, Map<ShipKey, TractorMode>> list : catchLists.entrySet()) {
                if (list.getValue().remove(key) != null) {
                    settingsDirty.add(list.getKey());
                }
            }
            catchLists.values().removeIf(Map::isEmpty);
            autoLevels.remove(key);
            journalSequences.remove(key);
        }
    }

    /** A removed or disabled emitter ends its link at the next commit. */
    @Override
    public void onComponentEvent(ComponentEvent event) {
        Objects.requireNonNull(event, "event");
        if (event instanceof ComponentEvent.Registered registered
                && TractorTypes.isEmitter(registered.record().typeId())) {
            // A kept emitter's switches find it again by its cell (plan section 1.4).
            Map<BlockCell, TractorShipSettings.EmitterSwitches> waiting =
                    waitingSwitches.get(registered.record().ship());
            TractorShipSettings.EmitterSwitches kept =
                    waiting == null ? null : waiting.remove(registered.record().placement().cell());
            if (kept != null) {
                switches.put(new EmitterId(registered.record().ship(), registered.record().key()), switchesOf(kept));
                if (waiting.isEmpty()) {
                    waitingSwitches.remove(registered.record().ship());
                }
            }
        }
        if (event instanceof ComponentEvent.Removed removed && TractorTypes.isEmitter(removed.record().typeId())) {
            EmitterId gone = new EmitterId(removed.record().ship(), removed.record().key());
            Switches set = switches.remove(gone);
            if (set != null) {
                // Kept by its cell: an emitter unloaded or rebuilt there takes them again.
                waitingSwitches.computeIfAbsent(gone.ship(), unused -> new LinkedHashMap<>())
                        .put(removed.record().placement().cell(), keptOf(set));
            }
            EmitterState state = emitters.get(new EmitterId(removed.record().ship(), removed.record().key()));
            if (state != null) {
                dropPending(state, removed.tick());
                if (state.linkId != null && links.containsKey(state.linkId)) {
                    stageBreak(links.get(state.linkId), TractorFaultCode.EMITTER_DESTROYED);
                }
            }
        } else if (event instanceof ComponentEvent.Updated updated
                && TractorTypes.isEmitter(updated.after().typeId())
                && !operational(updated.after())) {
            EmitterState state = emitters.get(new EmitterId(updated.after().ship(), updated.after().key()));
            if (state != null && state.linkId != null && links.containsKey(state.linkId)) {
                boolean destroyed = updated.after().operatingState() == ComponentOperatingState.DESTROYED;
                stageBreak(links.get(state.linkId),
                        destroyed ? TractorFaultCode.EMITTER_DESTROYED : TractorFaultCode.EMITTER_OFFLINE);
            }
        }
    }

    /** A committed plan that removed a held target's latched cell forces that link's re-check next P7. */
    @Override
    public void onDamageCommitted(DamagePlan plan, TickStamp tick) {
        Objects.requireNonNull(plan, "plan");
        ShipKey struck = plan.ship().ship();
        for (Link link : links.values()) {
            if (!link.target.ship().equals(struck)) {
                continue;
            }
            for (BlockMutation mutation : plan.mutations()) {
                if (mutation instanceof BlockMutation.RemoveBlock removed
                        && removed.cell().equals(link.attachmentCell)) {
                    link.forced = true;
                    break;
                }
            }
        }
    }

    // -----------------------------------------------------------------
    // Reads
    // -----------------------------------------------------------------

    /**
     * Every tractor emitter aboard a ship, with its link if it holds one. A diagnostic read: it walks
     * the ship's emitters through the capability index, which is bounded by the emitters it has.
     *
     * @param ship the ship
     * @return one view per emitter, in component-key order
     */
    public List<TractorViews.Emitter> emittersOf(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        List<ComponentRecord> records = new ArrayList<>(components.byCapability(ship, TractorTypes.TRACTOR_EMITTER));
        records.sort((a, b) -> Long.compare(a.key().value(), b.key().value()));
        List<TractorViews.Emitter> views = new ArrayList<>(records.size());
        for (ComponentRecord record : records) {
            EmitterState state = emitters.get(new EmitterId(ship, record.key()));
            TractorTuning tuning = tuningOf(record);
            TractorEmitterExtension extension = extensionOf(record);
            double heat = state == null ? extension.heat() : state.heat;
            boolean tripped = state == null ? extension.tripped() : state.tripped;
            Link link = state == null || state.linkId == null ? null : links.get(state.linkId);
            views.add(new TractorViews.Emitter(
                    record.key(), record.placement().cell(), record.placement().forward(), record.operatingState(),
                    record.health().maximum() <= 0 ? 0 : record.health().current() * 1000 / record.health().maximum(),
                    tuning.grade(), extension.strengthPermille(), heat, tripped,
                    TractorPowerHeatMath.alarmOf(heat, tripped, tuning.behaviour()),
                    // Tractor v2: an engage charging at its hull is still the engage the crew pressed.
                    state == null ? Optional.empty()
                            : state.pending != null ? Optional.of(state.pending.mode)
                            : state.locked != null ? Optional.of(state.locked.mode) : Optional.empty(),
                    state == null ? Optional.empty()
                            : state.pending != null ? Optional.of(state.pending.aim)
                            : state.locked != null && state.locked.order != null
                                    ? Optional.of(state.locked.order.aim) : Optional.empty(),
                    state == null ? 0 : state.demandWatts,
                    state == null ? 0 : state.servedWatts,
                    link == null ? Optional.empty() : Optional.of(viewOf(link)),
                    state == null ? Optional.empty() : Optional.ofNullable(state.lastFault),
                    state == null ? 0L : state.lastFaultTick,
                    extension.towLengthMetres(),
                    switchedOff(new EmitterId(ship, record.key())) ? TractorEmitterPhase.OFFLINE
                            : state == null || state.machine == null
                                    ? link == null ? TractorEmitterPhase.COLD : TractorEmitterPhase.HOLDING
                                    : state.machine.phase(),
                    state != null && (state.machine != null && state.machine.armed() || stayArmed(state))));
        }
        return views;
    }

    /**
     * Every link holding a ship, as that ship's own crew may learn of it: its mode and its strain,
     * never which ship or emitter holds it.
     *
     * @param target the ship held
     * @return one entry per link holding it
     */
    public List<TractorViews.Held> heldBy(ShipKey target) {
        Objects.requireNonNull(target, "target");
        List<TractorViews.Held> held = new ArrayList<>();
        for (Link link : links.values()) {
            if (link.target.ship().equals(target) && link.breaking == null) {
                held.add(new TractorViews.Held(link.mode, link.strain / behaviourOf(link).strainLimit()));
            }
        }
        return held;
    }

    /**
     * Issue #670 (C3): the ships whose beams hold a hull, for collision attribution only. Server-only: a towed hull's
     * contacts belong to her tug, so this never reaches a client or the held crew.
     *
     * @param target the hull
     * @return every other ship holding her with an unbroken beam
     */
    public java.util.Set<ShipKey> tugsOf(ShipKey target) {
        Objects.requireNonNull(target, "target");
        java.util.Set<ShipKey> tugs = new java.util.TreeSet<>(java.util.Comparator.comparingLong(ShipKey::value));
        for (Link link : links.values()) {
            if (link.target.ship().equals(target) && link.breaking == null
                    && !link.source.ship().equals(target)) {
                tugs.add(link.source.ship());
            }
        }
        return java.util.Set.copyOf(tugs);
    }

    /**
     * How hard the hardest-pulling beam holding a hull is working, for ADR-0068's ship condition
     * (ADR-0072 D10). Names no source: the condition it feeds is shown to the held crew.
     *
     * @param target the hull
     * @return the largest strain, as a fraction of its link's limit, among the beams holding it; empty
     *     when none does
     */
    public Optional<Double> heldStrain(ShipKey target) {
        Objects.requireNonNull(target, "target");
        double hardest = -1.0;
        for (Link link : links.values()) {
            if (link.target.ship().equals(target) && link.breaking == null) {
                hardest = Math.max(hardest, link.strain / behaviourOf(link).strainLimit());
            }
        }
        return hardest < 0.0 ? Optional.empty() : Optional.of(hardest);
    }

    /**
     * Whether one of a hull's own emitters holds another hull, for its Helm's tow row (Issue #276). The
     * counterpart of {@link #heldStrain}: a link that is breaking holds nothing. Bounded by the
     * server-wide link cap, and allocates nothing.
     *
     * @param source the hull
     * @return whether any live link has it as its source
     */
    public boolean towing(ShipKey source) {
        Objects.requireNonNull(source, "source");
        for (Link link : links.values()) {
            if (link.source.ship().equals(source) && link.breaking == null) {
                return true;
            }
        }
        return false;
    }

    /**
     * Every ship holding at least one link, for the beam presentation's publisher (ADR-0073). Bounded
     * by the server-wide link cap.
     *
     * @return the source ships, in link order
     */
    public Set<ShipKey> linkSources() {
        Set<ShipKey> sources = new LinkedHashSet<>();
        for (Link link : links.values()) {
            if (link.breaking == null) {
                sources.add(link.source.ship());
            }
        }
        return sources;
    }

    /**
     * Every ship with an emitter that has something to show (tractor v2's emitter-state publisher): a pending
     * engage, a link, residual heat, a trip or a recent fault. Bounded by the tracked emitters.
     *
     * @return the ships, in first-tracked order
     */
    public Set<ShipKey> emitterShips() {
        Set<ShipKey> ships = new LinkedHashSet<>();
        for (EmitterId id : emitters.keySet()) {
            ships.add(id.ship());
        }
        return ships;
    }

    /**
     * Every emitter aboard a ship as a watcher may know it (tractor v2): phase, timing, mode, group, flags,
     * strain and heat, in component-key order. Walks the ship's emitters through the capability index, bounded
     * by the emitters it has and by {@code TractorWire.MAX_EMITTERS_PER_SHIP}.
     *
     * @param ship the ship
     * @param tick now
     * @return one sample per emitter
     */
    public List<TractorEmitterSample> emitterSamples(ShipKey ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        List<ComponentRecord> records = new ArrayList<>(components.byCapability(ship, TractorTypes.TRACTOR_EMITTER));
        records.sort((a, b) -> Long.compare(a.key().value(), b.key().value()));
        List<TractorEmitterSample> samples =
                new ArrayList<>(Math.min(records.size(), TractorWire.MAX_EMITTERS_PER_SHIP));
        for (ComponentRecord record : records) {
            if (samples.size() >= TractorWire.MAX_EMITTERS_PER_SHIP) {
                break;
            }
            samples.add(sampleOf(record, emitters.get(new EmitterId(ship, record.key())), tick));
        }
        return samples;
    }

    private TractorEmitterSample sampleOf(ComponentRecord record, EmitterState state, TickStamp tick) {
        BlockCell cell = record.placement().cell();
        int grade = gradeIndex(record);
        TractorBehaviour behaviour = tuningOf(record).behaviour();
        if (!operational(record)) {
            return new TractorEmitterSample(cell, grade, TractorEmitterPhase.OFFLINE, 0, 0, TractorMode.RELEASE, 0, 0,
                    0, TractorEmitterSample.heatOf(state == null ? extensionOf(record).heat() : state.heat));
        }
        EmitterId id = new EmitterId(record.ship(), record.key());
        // A switch the crew set (or a store kept) shows before the emitter has done anything since it loaded.
        int kept = keptFlags(id);
        if (state == null) {
            TractorEmitterExtension extension = extensionOf(record);
            TractorEmitterPhase phase = switchedOff(id) ? TractorEmitterPhase.OFFLINE
                    : extension.tripped() ? TractorEmitterPhase.TRIPPED : TractorEmitterPhase.COLD;
            return new TractorEmitterSample(cell, grade, phase, 0, 0, TractorMode.RELEASE, 0, kept, 0,
                    TractorEmitterSample.heatOf(extension.heat()));
        }
        int heat = TractorEmitterSample.heatOf(state.heat);
        TractorEmitterMachine machine = state.machine;
        long now = tick.tick();
        Link link = state.linkId == null ? null : links.get(state.linkId);
        if (link != null) {
            int strain = TractorEmitterSample.strainTwentiethsOf(link.strain, behaviour.strainLimit());
            int flags = groupFlagsOf(state) | autoFlag(state, link.mode);
            int group = groupIdOf(state);
            if (machine != null && machine.phase() == TractorEmitterPhase.LATCHING) {
                return new TractorEmitterSample(cell, grade, TractorEmitterPhase.LATCHING, machine.phaseTicks(),
                        machine.elapsedTicks(now), link.mode, group, flags, strain, heat);
            }
            return new TractorEmitterSample(cell, grade, TractorEmitterPhase.HOLDING, 0, 0, link.mode, group, flags,
                    strain, heat);
        }
        if (machine != null && machine.phase() != TractorEmitterPhase.COLD) {
            TractorEmitterPhase phase = machine.phase();
            TractorMode mode = machine.ordered() ? machine.orderMode()
                    : phase == TractorEmitterPhase.WARM ? machine.warmMode() : TractorMode.RELEASE;
            int flags = (machine.quick() && phase == TractorEmitterPhase.CHARGING ? TractorEmitterSample.QUICK : 0)
                    | (stayArmed(state) ? TractorEmitterSample.STAY_ARMED : 0)
                    | (mode == TractorMode.RELEASE ? 0 : autoFlag(state, mode))
                    | (machine.syncHolding() ? TractorEmitterSample.SYNC_HOLD : 0)
                    | groupFlagsOf(state);
            return new TractorEmitterSample(cell, grade, phase, machine.phaseTicks(), machine.elapsedTicks(now), mode,
                    groupIdOf(state), flags, 0, heat);
        }
        if (state.tripped) {
            return new TractorEmitterSample(cell, grade, TractorEmitterPhase.TRIPPED, 0, 0, TractorMode.RELEASE, 0,
                    kept, 0, heat);
        }
        return new TractorEmitterSample(cell, grade,
                switchedOff(id) ? TractorEmitterPhase.OFFLINE : TractorEmitterPhase.COLD, 0, 0, TractorMode.RELEASE,
                0, kept, 0, heat);
    }

    /** The Stay armed switch, which shows on an emitter at rest too. */
    private int keptFlags(EmitterId id) {
        Switches set = switches.get(id);
        return set != null && set.stayArmed ? TractorEmitterSample.STAY_ARMED : 0;
    }

    private int autoFlag(EmitterState state, TractorMode mode) {
        return autoReLatchOn(state, mode) ? TractorEmitterSample.AUTO_RELATCH : 0;
    }

    private static int gradeIndex(ComponentRecord record) {
        return switch (record.grade()) {
            case LIGHT -> 0;
            case STANDARD -> 1;
            case CAPITAL -> 2;
            case SUPERCAPITAL -> 3;
            case STRATEGIC -> 4;
        };
    }

    /** @return how many links are held server-wide */
    public int linkCount() {
        return links.size();
    }

    /** @return how many line walks the last {@link #resolve} spent */
    public int lineChecksLastTick() {
        return lineChecksLastTick;
    }

    /** @return how many line walks have been spent since start */
    public long lineChecksTotal() {
        return lineChecksTotal;
    }

    /** @return how many emitters hold transient state (pending, linked, or warm) */
    public int trackedEmitters() {
        return emitters.size();
    }

    /** @return how many times a hook threw, saturating */
    public long hookFailures() {
        return hookFailures;
    }

    // -----------------------------------------------------------------
    // Internals
    // -----------------------------------------------------------------

    private TractorViews.Link viewOf(Link link) {
        Optional<TractorViews.Dock> dock = link.dock == null
                ? Optional.empty()
                : Optional.of(new TractorViews.Dock(link.dock.point.name(), link.dock.distance,
                        link.dock.attitudeDegrees, link.dock.relativeSpeed, link.dock.restAtDock, link.dock.docked));
        return new TractorViews.Link(link.id, link.target.ship(), link.attachmentCell, link.mode, link.holdLength,
                link.beamLength, link.strain, behaviourOf(link).strainLimit(), link.cap, link.force, link.torque,
                link.onSource, link.onTarget, link.ticksSolved, Optional.ofNullable(link.graceCode),
                link.mode == TractorMode.TOW && !Double.isNaN(link.lengthTarget)
                        ? Optional.of(link.lengthTarget) : Optional.empty(),
                link.mode == TractorMode.DOCK ? dock : Optional.empty());
    }

    private TractorBehaviour behaviourOf(Link link) {
        return components.get(link.emitterId.emitter(), link.emitterId.ship()).value()
                .flatMap(TractorTypes::tuningOf)
                .map(TractorTuning::behaviour)
                .orElse(TractorBehaviour.DEFAULT);
    }

    private void stageBreak(Link link, TractorFaultCode code) {
        if (link.breaking == null) {
            link.breaking = code;
        }
        ledger.clearLink(link.id);
    }

    private void endNow(Link link, TractorFaultCode cause, TickStamp tick) {
        TractorFaultCode code = cause;
        if (cause == TractorFaultCode.OVERSTRAINED) {
            // Tractor v2: a second strain-out on the same hull within the window is "Can't hold her".
            Map<ShipKey, Long> outs = strainOuts.computeIfAbsent(link.source.ship(), ship -> new LinkedHashMap<>());
            Long last = outs.get(link.target.ship());
            if (last != null && tick.tick() - last <= TractorTuning.CANT_HOLD_TICKS) {
                code = TractorFaultCode.CANT_HOLD;
            }
            outs.put(link.target.ship(), tick.tick());
        }
        links.remove(link.id);
        ledger.clearLink(link.id);
        EmitterState state = emitters.get(link.emitterId);
        if (state != null) {
            if (Long.valueOf(link.id).equals(state.linkId)) {
                state.linkId = null;
            }
            state.lastFault = code;
            state.lastFaultTick = tick.tick();
            if (state.machine != null) {
                state.machine.linkEnded(code, link.target.ship(), link.mode, tick.tick());
            }
            if (link.order != null) {
                state.lastOrder = link.order;
            }
        }
        heldRecently.computeIfAbsent(link.source.ship(), ship -> new LinkedHashMap<>())
                .put(link.target.ship(), tick.tick());
        events.add(event(TractorLinkHook.Kind.ENDED, link, Optional.of(code), tick));
        TractorGroupEventKind kind = switch (code) {
            case OVERSTRAINED, CANT_HOLD -> TractorGroupEventKind.SNAP;
            case EMITTER_OVERHEATED -> TractorGroupEventKind.TRIP;
            case HANDOVER -> TractorGroupEventKind.HANDOVER;
            default -> TractorGroupEventKind.RELEASE;
        };
        Group group = groups.get(new GroupKey(link.source.ship(), link.target.ship()));
        if (group != null && kind == TractorGroupEventKind.SNAP) {
            group.antiCascadeUntil = tick.tick() + TractorTuning.ANTI_CASCADE_TICKS;
            group.cantHold |= code == TractorFaultCode.CANT_HOLD;
        }
        groupEvents.add(groupEvent(kind, link, Optional.of(code), tick));
    }

    /** The share of a link's strain limit at which help is called and the beam is shown straining. */
    static final double STRAIN_WARNING_FRACTION = 0.5;

    private TractorGroupEvent groupEvent(
            TractorGroupEventKind kind, Link link, Optional<TractorFaultCode> reason, TickStamp tick) {
        return groupEvent(kind, link, reason, 0, tick);
    }

    private TractorGroupEvent groupEvent(TractorGroupEventKind kind, Link link, Optional<TractorFaultCode> reason,
            int durationTicks, TickStamp tick) {
        EmitterState state = emitters.get(link.emitterId);
        List<BlockCell> members = new ArrayList<>();
        for (Link other : links.values()) {
            if (other.source.ship().equals(link.source.ship()) && other.target.ship().equals(link.target.ship())
                    && other.breaking == null) {
                members.add(cellOf(other));
            }
        }
        members.sort(CELL_ORDER);
        return new TractorGroupEvent(kind, link.source.ship(), Optional.of(link.target.ship()),
                groupOf(link.source.ship(), link.target.ship()).id, tick,
                Optional.of(cellOf(link)), members.size() > dev.voidcraft.model.tractor.TractorGroupCue.MAX_CELLS
                        ? members.subList(0, dev.voidcraft.model.tractor.TractorGroupCue.MAX_CELLS) : members,
                List.of(), link.mode, TractorEmitterSample.strainTwentiethsOf(link.strain,
                        behaviourOf(link).strainLimit()),
                TractorEmitterSample.heatOf(state == null ? 0.0 : state.heat), durationTicks, reason);
    }

    private static BlockCell cellOf(Link link) {
        return new BlockCell((int) Math.floor(link.emitter.x()), (int) Math.floor(link.emitter.y()),
                (int) Math.floor(link.emitter.z()));
    }

    private static final java.util.Comparator<BlockCell> CELL_ORDER = java.util.Comparator.comparingInt(BlockCell::x)
            .thenComparingInt(BlockCell::y).thenComparingInt(BlockCell::z);

    private void refuse(EmitterState state, TractorFaultCode code, TickStamp tick) {
        Pending pending = state.pending;
        state.pending = null;
        if (pending != null && pending.automatic) {
            // An automatic re-latch that cannot find its hull tries again; the warm field's own reason stands.
            return;
        }
        if (pending != null && pending.called != null) {
            // A group's call the emitter could not answer: the group counts without it, and the crew is not told.
            Group group = groups.get(pending.called);
            if (group != null) {
                group.called.remove(state.id);
            }
            CatchTry tried = catchTries.get(pending.called);
            if (tried != null) {
                tried.lastRefusal = code;
            }
            return;
        }
        if (pending != null && pending.lead != null) {
            // The crew's order at an automatic level: a lead that does not stand where its beam could reach her hands
            // it on, and the order is refused only when no emitter that bears is left to try, by the most useful
            // reason any of them gave.
            LeadOrder order = pending.lead;
            order.best = moreUseful(order.best, code);
            if (HANDS_ON.contains(code) && handOn(pending, tick)) {
                return;
            }
            recordFault(state, pending.mode, order.best, tick);
            tellOrderEnded(pending.observer, pending.ship, Optional.of(order.target), order.best, tick);
            return;
        }
        if (pending != null && pending.volley != null) {
            if (OUT_OF_POSITION.contains(code)) {
                // Not in position for this order: it stands by, and says why only if nothing else latched.
                pending.volley.satOut.add(new SatOut(state.id, pending.mode, code));
            } else {
                recordFault(state, pending.mode, code, tick);
            }
            Volley volley = pending.volley;
            volley.best = moreUseful(volley.best, code);
            settle(volley, tick);
            if (volley.outstanding == 0 && !volley.bore && volley.ship != null) {
                // The master order's last emitter said no, and none of them latched: its seat is told why.
                tellOrderEnded(volley.observer, volley.ship, volley.target, volley.best, tick);
            }
            return;
        }
        recordFault(state, pending == null ? TractorMode.HOLD : pending.mode, code, tick);
    }

    /**
     * An order that went out to the emitters ended with none of them taking it: its seat is told by the most useful
     * reason, while the seat still designates the hull it was given for.
     */
    private void tellOrderEnded(Optional<ObserverId> observer, ShipHandle ship, Optional<ShipKey> target,
            TractorFaultCode code, TickStamp tick) {
        if (observer.isEmpty() || code == null) {
            return;
        }
        TractorDesignations.Resolution designated = designations.resolve(observer.get(), ship, tick);
        if (!designated.target().equals(target)) {
            return;
        }
        tellSeat(observer.get(), ship.ship(), target, refusalAt(ship, designated, code, tick), tick);
    }

    /**
     * One master order's emitter has been decided. When the last has, and none of them latched, those that
     * stood by out of position say why after all, so an order nothing could carry out is never silent.
     */
    private void settle(Volley volley, TickStamp tick) {
        volley.outstanding--;
        if (volley.outstanding > 0) {
            return;
        }
        if (!volley.bore) {
            for (SatOut out : volley.satOut) {
                // Looked up again: a cold emitter that stood by may have been forgotten since, and one the crew
                // has since given something else to do keeps that, not this order's old reason.
                if (unusable(out.emitter().emitter(), out.emitter().ship()).isPresent()) {
                    continue;
                }
                EmitterState state = stateOf(out.emitter());
                if (state.linkId == null && state.pending == null) {
                    recordFault(state, out.mode(), out.code(), tick);
                }
            }
        }
        volley.satOut.clear();
    }

    /**
     * Clears an emitter's pending engage. One that belonged to a master order is settled as decided without a
     * latch, so the order's stand-by reasons are still told when nothing else of it latches.
     */
    private void dropPending(EmitterState state, TickStamp tick) {
        Pending pending = state.pending;
        state.pending = null;
        if (pending != null && pending.volley != null) {
            settle(pending.volley, tick);
        }
    }

    private void recordFault(EmitterState state, TractorMode mode, TractorFaultCode code, TickStamp tick) {
        state.lastFault = code;
        state.lastFaultTick = tick.tick();
        events.add(new TractorLinkHook.Event(TractorLinkHook.Kind.REFUSED, 0L, state.id.ship(), state.id.emitter(),
                Optional.empty(), mode, Optional.of(code), 0, tick));
    }

    private TractorLinkHook.Event event(
            TractorLinkHook.Kind kind, Link link, Optional<TractorFaultCode> code, TickStamp tick) {
        return new TractorLinkHook.Event(kind, link.id, link.source.ship(), link.emitterId.emitter(),
                Optional.of(link.target.ship()), link.mode, code, strainPermille(link), tick);
    }

    private int strainPermille(Link link) {
        double fraction = link.strain / behaviourOf(link).strainLimit();
        return (int) Math.max(0L, Math.min(Integer.MAX_VALUE, Math.round(fraction * 1000.0)));
    }

    private void journal(TractorLinkHook.Event event) {
        if (journal.isEmpty() || event.kind() == TractorLinkHook.Kind.MODE_CHANGED) {
            return;
        }
        CausalOutcome.TractorLinkEvent kind = switch (event.kind()) {
            case LATCHED -> CausalOutcome.TractorLinkEvent.LATCHED;
            case REFUSED -> CausalOutcome.TractorLinkEvent.REFUSED;
            case ENDED, MODE_CHANGED -> CausalOutcome.TractorLinkEvent.ENDED;
        };
        EmitterState state = emitters.get(new EmitterId(event.source(), event.emitter()));
        int served = state == null || state.demandWatts <= 0
                ? 0
                : (int) Math.round(1000.0 * TractorPowerHeatMath.servedFraction(state.servedWatts, state.demandWatts));
        long sequence = journalSequences.merge(event.source(), 1L, Long::sum);
        journal.get().append(new BoundedCausalJournal.Draft(
                event.source(),
                event.tick(),
                CausalKind.TRACTOR_LINK,
                "tractor:" + event.kind().name().toLowerCase(java.util.Locale.ROOT),
                InvalidationTopic.PROPULSION_STATE,
                Optional.empty(),
                Optional.of(event.emitter()),
                0L,
                sequence,
                new CausalOutcome.TractorLink(
                        Math.max(1L, event.link()), event.emitter().value(), kind, event.code(), event.target(),
                        event.strainPermille(), served),
                Set.of(CausalConsumer.PRESENTATION, CausalConsumer.DIAGNOSTIC, CausalConsumer.TEST),
                event.code().filter(TractorFaultCode::isFault).isPresent()
                        ? CausalSeverity.WARNING
                        : CausalSeverity.INFO));
    }

    private Optional<TractorFaultCode> unusable(ComponentKey emitter, ShipKey ship) {
        ComponentResult<ComponentRecord> found = components.get(emitter, ship);
        if (!found.isAvailable() || !TractorTypes.isEmitter(found.orElseThrow().typeId())) {
            return Optional.of(TractorFaultCode.NO_EMITTER);
        }
        ComponentOperatingState operating = found.orElseThrow().operatingState();
        if (operating == ComponentOperatingState.DESTROYED) {
            return Optional.of(TractorFaultCode.EMITTER_DESTROYED);
        }
        if (operating == ComponentOperatingState.INOPERATIVE) {
            return Optional.of(TractorFaultCode.EMITTER_OFFLINE);
        }
        return Optional.empty();
    }

    private EmitterState stateOf(EmitterId id) {
        EmitterState state = emitters.get(id);
        if (state == null) {
            state = new EmitterState(id);
            // Heat persists on the component; the live figure starts from it the first time the
            // emitter has something to do, so a restart does not cool an emitter about to trip.
            ComponentResult<ComponentRecord> found = components.get(id.emitter(), id.ship());
            if (found.isAvailable() && TractorTypes.isEmitter(found.orElseThrow().typeId())) {
                TractorEmitterExtension extension = extensionOf(found.orElseThrow());
                state.heat = extension.heat();
                state.tripped = extension.tripped();
            }
            emitters.put(id, state);
        }
        return state;
    }

    private void observeHandle(ShipHandle ship) {
        ShipHandle known = liveHandles.get(ship.ship());
        if (known == null || ship.epoch().isAfter(known.epoch())) {
            liveHandles.put(ship.ship(), ship);
        }
    }

    private static boolean operational(ComponentRecord record) {
        return record.operatingState() == ComponentOperatingState.OPERATIONAL
                || record.operatingState() == ComponentOperatingState.DEGRADED;
    }

    private static TractorTuning tuningOf(ComponentRecord record) {
        return TractorTypes.tuningOf(record)
                .orElseThrow(() -> new IllegalStateException(record.key() + " is not a tractor emitter"));
    }

    static TractorEmitterExtension extensionOf(ComponentRecord record) {
        return record.extension()
                .filter(TractorEmitterExtension.class::isInstance)
                .map(TractorEmitterExtension.class::cast)
                .orElseThrow(() -> new IllegalStateException("tractor emitter " + record.key() + " has no extension"));
    }

    private static ModelVector normalised(ModelVector vector) {
        return vector.scaled(1.0 / vector.length());
    }

    static double angleDegrees(WorldVector a, WorldVector b) {
        double cos = a.dot(b) / (a.length() * b.length());
        return Math.toDegrees(Math.acos(Math.max(-1.0, Math.min(1.0, cos))));
    }

    static double angleDegrees(ModelVector a, ModelVector b) {
        double cos = a.dot(b) / (a.length() * b.length());
        return Math.toDegrees(Math.acos(Math.max(-1.0, Math.min(1.0, cos))));
    }

    /** One emitter, by ship and component. */
    record EmitterId(ShipKey ship, ComponentKey emitter) {
    }

    /** An engage waiting for P7. */
    private static final class Pending {
        final TractorMode mode;
        final TractorAim aim;
        final Optional<ObserverId> observer;
        final Optional<DamageProvenance> principal;
        final ShipHandle ship;
        final TickStamp requested;
        /** The master order this engage is one of, or null for a single emitter's own key. */
        final Volley volley;
        /** Tractor v2: the system's own re-latch onto the hull its warm field remembers. */
        final boolean automatic;
        /**
         * Tractor v2: a boresight press that found no hull on its line, joining a hull the ship already holds inside
         * this emitter's engage cone; null while it looks down its line.
         */
        ShipKey join;
        /** Tractor v2: the group that called this emitter in (plan 3.3 step 3); null for any other engage. */
        GroupKey called;
        /** The group opened this emitter as its standby; once it is ordered, it no longer waits open by itself. */
        boolean unarm;
        /** The crew's order at an automatic level this engage carries for it, or null for any other engage. */
        LeadOrder lead;
        int underPoweredTicks;

        Pending(TractorMode mode, TractorAim aim, Optional<ObserverId> observer, Optional<DamageProvenance> principal,
                ShipHandle ship, TickStamp requested) {
            this(mode, aim, observer, principal, ship, requested, null, false);
        }

        Pending(TractorMode mode, TractorAim aim, Optional<ObserverId> observer, Optional<DamageProvenance> principal,
                ShipHandle ship, TickStamp requested, Volley volley) {
            this(mode, aim, observer, principal, ship, requested, volley, false);
        }

        Pending(TractorMode mode, TractorAim aim, Optional<ObserverId> observer, Optional<DamageProvenance> principal,
                ShipHandle ship, TickStamp requested, Volley volley, boolean automatic) {
            this.mode = mode;
            this.aim = aim;
            this.observer = observer;
            this.principal = principal;
            this.ship = ship;
            this.requested = requested;
            this.volley = volley;
            this.automatic = automatic;
        }

        /** The same aim again, as the system's own re-latch; a beam that joined a held hull joins it again. */
        Pending again(TractorMode againMode, TickStamp now) {
            Pending again = new Pending(againMode, aim, observer, principal, ship, now, null, true);
            again.join = join;
            return again;
        }
    }

    /**
     * The engages one {@link #requestModeAll} order queued: how many are still undecided, whether any latched,
     * and those that stood by out of position. An engage superseded or dropped before P7 decides it settles its
     * order as decided without a latch ({@code dropPending}), so no order is left waiting on it.
     */
    private static final class Volley {
        int outstanding;
        boolean bore;
        final List<SatOut> satOut = new ArrayList<>();
        /** For an order at a seat's designation: the seat, its ship and the hull, told when none of it latches. */
        Optional<ObserverId> observer = Optional.empty();
        ShipHandle ship;
        Optional<ShipKey> target = Optional.empty();
        TractorFaultCode best;
    }

    /**
     * The crew's order at an automatic level ({@link #requestGroup}), as it goes from emitter to emitter: the hull it
     * was given for, every emitter it was handed to (each at most once, so it never hops for ever), and the most useful
     * reason one of them refused it for.
     */
    private static final class LeadOrder {
        final ShipKey target;
        final Set<EmitterId> tried = new LinkedHashSet<>();
        TractorFaultCode best;

        LeadOrder(ShipKey target) {
            this.target = target;
        }
    }

    /** One emitter of a master order that was not in position, and why. */
    private record SatOut(EmitterId emitter, TractorMode mode, TractorFaultCode code) {
    }

    /**
     * Why an emitter of a master order stands by rather than fails: where it is, not what is wrong with it, and
     * the ship's link cap, which a hull with more emitters than links reaches by design once the others latch.
     */
    private static final Set<TractorFaultCode> OUT_OF_POSITION = java.util.EnumSet.of(
            TractorFaultCode.OUT_OF_RANGE, TractorFaultCode.OUT_OF_ARC, TractorFaultCode.NO_HULL_ON_LINE,
            TractorFaultCode.OWN_HULL_OCCLUDED, TractorFaultCode.LINE_OCCLUDED, TractorFaultCode.LINK_CAP);

    /** What an emitter with something to do carries between ticks. */
    private static final class EmitterState {
        final EmitterId id;
        Pending pending;
        Long linkId;
        double heat;
        boolean tripped;
        boolean damaging;
        int demandWatts;
        int servedWatts;
        double lastLength;
        TractorFaultCode lastFault;
        long lastFaultTick;
        /** Tractor v2's cycle; null until the emitter first has something to do. */
        TractorEmitterMachine machine;
        /** The hull acquired in P7 that the beam fires at when the charge completes; null when none. */
        Link locked;
        /** The engage that made the last beam, for an automatic re-latch. */
        Pending lastOrder;
        long lastAimCheck;
        long lastAutoAttempt = Long.MIN_VALUE / 2;

        EmitterState(EmitterId id) {
            this.id = id;
        }

        /**
         * Nothing to do and nothing left to report: no engage, no link, cold, and any last fault older
         * than {@link #FAULT_RETENTION_TICKS}, so {@code inspect tractor} can still name why the last
         * engage was refused or the last beam broke.
         */
        boolean idle(long now) {
            return pending == null && linkId == null && locked == null && heat <= 0.0 && !tripped
                    && (machine == null || machine.idle())
                    && (lastFault == null || now - lastFaultTick >= FAULT_RETENTION_TICKS);
        }
    }

    /** One group's key: the ship whose emitters these are and the hull they hold. */
    private record GroupKey(ShipKey source, ShipKey target) {
    }

    /** The beams that share one load: a group's beams in one mode. */
    private record ShareKey(ShipKey source, ShipKey target, TractorMode mode) {
    }

    /** Tractor v2: one group (plan 3.1), for a hull a ship holds, charges at, or has just lost and is warm on. */
    private static final class Group {
        final GroupKey key;
        final int id;
        TractorMode mode = TractorMode.HOLD;
        /** Where the group last held the hull, in its model space. */
        ModelPoint aim;
        /** The sum of its beams' asks last tick, newtons; kept through a snap. */
        double need;
        EmitterId lead;
        final Set<EmitterId> called = new LinkedHashSet<>();
        long lastCall = Long.MIN_VALUE / 2;
        boolean syncOpen;
        long syncDeadline;
        long firstDue = -1L;
        long lastEmptySearch = Long.MIN_VALUE / 2;
        EmitterId waitingLead;
        long antiCascadeUntil = Long.MIN_VALUE / 2;
        EmitterId standby;
        boolean standbyArmed;
        EmitterId hot;
        EmitterId incoming;
        boolean cantHold;

        Group(GroupKey key, int id) {
            this.key = key;
            this.id = id;
        }
    }

    /** One listed ship's auto catch: when she was last tried and what that answered. */
    private static final class CatchTry {
        long lastTry = Long.MIN_VALUE / 2;
        boolean noConsent;
        TractorFaultCode lastRefusal;
    }

    /** The crew's switches on one emitter; an absent entry is every switch at its default. */
    private static final class Switches {
        boolean stayArmed;
        /** Null is the mode's default ({@link TractorTuning#AUTO_RELATCH_MODES}). */
        Boolean autoReLatch;
        boolean off;
    }

    /** A DOCK link's dock point, its moving rest point, and how far the craft has come (ADR-0081 D3). */
    private static final class DockState {
        final TractorDocks.DockPoint point;
        /** The rest point in the source's model space; null until the first solve takes it. */
        ModelPoint rest;
        double distance = Double.NaN;
        double attitudeDegrees = Double.NaN;
        double relativeSpeed = Double.NaN;
        boolean restAtDock;
        boolean docked;
        /** Whether her docking has been told (one DOCKED group event a docking). */
        boolean told;

        DockState(TractorDocks.DockPoint point) {
            this.point = point;
        }
    }

    /** One latched link. */
    private TractorResistancePort resistance = TractorResistancePort.NONE;

    private static final class Link {
        final long id;
        final EmitterId emitterId;
        final ShipHandle source;
        final ShipHandle target;
        final ModelPoint emitter;
        final TickStamp latchedAt;
        BlockCell attachmentCell;
        ModelPoint attachment;
        ModelVector holdDirection;
        double holdLength;
        /** ADR-0072 D13's load integral along the beam, metre-seconds; fresh at the latch. */
        double loadIntegral = TractorSpringMath.FRESH_LOAD;
        /** A DOCK link's load integral, world axes (ADR-0081 D3); null while fresh. */
        WorldVector dockIntegral;
        /** The tow length a TOW link reels its tether to, metres; NaN when the crew set none. */
        double lengthTarget = Double.NaN;
        /** Where a DOCK link leads its craft; null in every other mode. */
        DockState dock;
        /** The engage this link came from, for tractor v2's automatic re-latch. */
        Pending order;
        TractorMode mode;
        long ticksSolved;
        double strain;
        /** What the spring asked this tick before the cap, newtons: the group's need (plan 3.2). */
        double ask;
        /** The cap with the latch ramp over, newtons: what the group plans with. */
        double fullCap;
        /** Plan 3.2: this beam's share of its group's pull, {@code fullCap} over the group's; 1 alone. */
        double share = 1.0;
        /** The tick the beam latched (tractor v2: a charge's lock is taken earlier, at {@link #latchedAt}). */
        long committedAt = -1L;
        double served;
        int viewMissing;
        int underPowered;
        long nextCheck;
        long graceStart = -1L;
        TractorFaultCode graceCode;
        boolean forced;
        TractorFaultCode breaking;
        double beamLength;
        double cap;
        WorldVector force = WorldVector.ZERO;
        WorldVector torque = WorldVector.ZERO;
        Wrench onSource = Wrench.ZERO;
        Wrench onTarget = Wrench.ZERO;

        Link(long id, EmitterId emitterId, ShipHandle source, ShipHandle target, ModelPoint emitter,
                BlockCell attachmentCell, ModelVector holdDirection, double holdLength, TractorMode mode,
                TickStamp latchedAt) {
            this.id = id;
            this.emitterId = emitterId;
            this.source = source;
            this.target = target;
            this.emitter = emitter;
            this.attachmentCell = attachmentCell;
            this.attachment = attachmentCell.centreInModel();
            this.holdDirection = holdDirection;
            this.holdLength = holdLength;
            this.mode = mode;
            this.latchedAt = latchedAt;
        }
    }
}
