package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.ship.ShipLifecycleListener;
import dev.voidcraft.model.atmosphere.AtmosphereDegradeReason;
import dev.voidcraft.model.atmosphere.AtmosphereFlowMath;
import dev.voidcraft.model.atmosphere.AtmosphereFlowResult;
import dev.voidcraft.model.atmosphere.AtmosphereShipView;
import dev.voidcraft.model.atmosphere.AtmosphereTuning;
import dev.voidcraft.model.atmosphere.CompartmentAggregates;
import dev.voidcraft.model.atmosphere.CompartmentAtmosphere;
import dev.voidcraft.model.atmosphere.CompartmentAtmosphereStatus;
import dev.voidcraft.model.atmosphere.CompartmentConnection;
import dev.voidcraft.model.atmosphere.CompartmentGasRecord;
import dev.voidcraft.model.atmosphere.CompartmentGasState;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.atmosphere.ConnectionId;
import dev.voidcraft.model.atmosphere.LifeSupportEffect;
import dev.voidcraft.model.atmosphere.LifeSupportMath;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.lifesupport.CrewRespiration;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.telemetry.CausalConsumer;
import dev.voidcraft.model.telemetry.CausalKind;
import dev.voidcraft.model.telemetry.CausalOutcome;
import dev.voidcraft.model.telemetry.CausalSeverity;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.topology.InvalidationSource;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The authoritative Issue #29 atmosphere: pressure and oxygen per compartment, bounded flow through
 * published apertures, life support that runs on real delivered watts, and deterministic
 * reconciliation whenever the topology underneath moves.
 *
 * <p>Nothing here walks a ship. Every tick reads {@link CompartmentPublishedView} — compartments
 * with their volumes and anchors, connections with their kinds, areas, and endpoints — and the only
 * spatial question it ever asks is one bounded {@code compartmentAt} probe per life-support unit and
 * per stored gas record. That is ADR-0032 D6's contract used as intended rather than worked around.
 *
 * <p>Three orderings are load-bearing:
 *
 * <ol>
 *   <li><b>Degrade before anything.</b> A dirty or ownership-invalid view is not solvable, so the
 *       tick names a reason and touches no gas. Flowing gas across a topology known to be behind is
 *       the one failure this whole contract exists to prevent.
 *   <li><b>Reconcile before flow.</b> When the published version moves, gas is redistributed onto
 *       the new compartments <em>first</em>, so the flow step never runs against a graph that has
 *       already changed shape underneath the state it is moving.
 *   <li><b>Declare before solve.</b> Life support reserves its watts in P3 against its own
 *       component, so P5's allocation — over the real conduit graph, from real generators — decides
 *       what arrives, and P6 reads back what was served. A unit whose conduit was cut gets nothing,
 *       and this class never learns why, which is the point.
 * </ol>
 */
@CalledOn(ThreadRole.GAME)
public final class CompartmentAtmosphereSystem implements ShipLifecycleListener {

    /** Faces a life-support unit may serve a room through, in +x, -x, +y, -y, +z, -z order. */
    private static final int[][] FACES = {
        {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1},
    };

    private static final Set<CausalConsumer> DIAGNOSTIC_CONSUMERS =
            Set.of(CausalConsumer.DIAGNOSTIC, CausalConsumer.TEST);
    private static final Set<InvalidationTopic> TOPICS =
            Set.of(InvalidationTopic.ATMOSPHERE_TOPOLOGY);

    private final CompartmentTopologySource topology;
    private final ComponentRegistry components;
    private final PowerAllocationSystem allocation;
    private final AtmosphereTuning tuning;
    private final Optional<BoundedCausalJournal> journal;
    private final ExteriorAirPort exteriorAir;
    private final Map<ShipKey, ShipAtmosphere> ships = new LinkedHashMap<>();
    private final Set<ShipKey> retiredShips = new LinkedHashSet<>();
    /** Ships still being built into the world; see {@link #holdArrival}. */
    private final Set<ShipKey> arriving = new LinkedHashSet<>();

    /**
     * @param topology the published compartment view this system reads and never mutates
     * @param components the registry life-support units live in
     * @param allocation the P5 solver demand is reserved against and served shares are read from
     * @param tuning the ADR-0034 gas, conductance, and life-support policy
     * @param journal causal journal for material atmosphere transitions
     */
    public CompartmentAtmosphereSystem(
            CompartmentTopologySource topology,
            ComponentRegistry components,
            PowerAllocationSystem allocation,
            AtmosphereTuning tuning,
            Optional<BoundedCausalJournal> journal) {
        this(topology, components, allocation, tuning, journal, ExteriorAirPort.VACUUM);
    }

    /**
     * As above, with the pressure outside the vacuum-facing apertures supplied. Landed in open air
     * that is the atmosphere, so an open exterior door vents a room only down to it; the door
     * interlock, the airlock and decompression are given the same port so all agree.
     */
    public CompartmentAtmosphereSystem(
            CompartmentTopologySource topology,
            ComponentRegistry components,
            PowerAllocationSystem allocation,
            AtmosphereTuning tuning,
            Optional<BoundedCausalJournal> journal,
            ExteriorAirPort exteriorAir) {
        this.exteriorAir = Objects.requireNonNull(exteriorAir, "exteriorAir");
        this.topology = Objects.requireNonNull(topology, "topology");
        this.components = Objects.requireNonNull(components, "components");
        this.allocation = Objects.requireNonNull(allocation, "allocation");
        this.tuning = Objects.requireNonNull(tuning, "tuning");
        this.journal = Objects.requireNonNull(journal, "journal");
    }

    /** The tuning this system was built with, for diagnostics that print the table. */
    public AtmosphereTuning tuning() {
        return tuning;
    }

    // ---------------------------------------------------------------- tick phases

    /**
     * P3: reserve life-support watts against the units that would actually move gas.
     *
     * <p>A unit reserves only when there is work to do, which is the ADR-0016 D7 idiom shield
     * emitters and weapon mounts already use: an equilibrated ship's life support is not a load, so
     * it does not churn generation or displace a weapon charge that tick.
     *
     * <p>Idempotent within a tick, for the same reason {@link #solve} is and with a sharper failure
     * behind it. {@code reserveTransient} merges with {@code Math::addExact}, so a second call would
     * hand the allocator twice a unit's rated draw while this system still divides the served watts
     * by one unit's worth — a served fraction of 2.0, which {@code LifeSupportMath} refuses with an
     * exception that would leave P6 and take every ship after this one in the phase with it. An
     * independent reviewer found the asymmetry.
     *
     * @param ship the incarnation
     * @param tick the ingesting tick
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public void declareDemand(ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        ShipAtmosphere state = live(ship);
        if (state == null) {
            return;
        }
        if (tick.equals(state.lastDeclared)) {
            return;
        }
        state.lastDeclared = tick;
        state.declared.clear();
        CompartmentPublishedView view = solvableView(ship.ship());
        if (view == null) {
            return;
        }
        for (ComponentRecord unit : operationalUnits(ship.ship())) {
            CompartmentId compartment = compartmentOf(view, unit);
            if (compartment == null) {
                continue;
            }
            CompartmentGasState gas = state.stateOf(compartment, view, tuning);
            if (gas == null || !LifeSupportMath.wouldAct(gas, tuning)) {
                continue;
            }
            if (allocation.reserveTransient(ship, unit.key(), LifeSupportMath.wattsFor(tuning, unit.grade()))
                    .isAvailable()) {
                state.declared.put(unit.key(), compartment);
            }
        }
    }

    /**
     * P6: reconcile the topology if it moved, then advance the awake part of the ship by one tick.
     *
     * @param ship the incarnation
     * @param tick the solving tick
     * @return the view, empty only when the ship was never admitted at all
     */
    @CalledIn(TickPhase.P6_SOLVE_SYSTEMS)
    public Optional<AtmosphereShipView> solve(ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        ShipAtmosphere state = live(ship);
        if (state == null) {
            return Optional.of(AtmosphereShipView.degraded(
                    ship.ship(), 0L, AtmosphereDegradeReason.SHIP_NOT_LIVE));
        }
        // A second solve in one tick would advance the ship twice from one allocation, so it
        // returns what the first one decided. Same rule ShieldPowerSystem.step already follows.
        if (tick.equals(state.lastSolved) && state.last != null) {
            return Optional.of(state.last);
        }
        Optional<CompartmentPublishedView> published = topology.published(ship.ship());
        if (published.isEmpty()) {
            return Optional.of(degrade(state, 0L, AtmosphereDegradeReason.NO_TOPOLOGY));
        }
        CompartmentPublishedView view = published.orElseThrow();
        if (!view.ownershipValid()) {
            return Optional.of(degrade(
                    state, view.topologyVersion(), AtmosphereDegradeReason.OWNERSHIP_INVALID));
        }
        if (view.dirty()) {
            return Optional.of(degrade(
                    state, view.topologyVersion(), AtmosphereDegradeReason.TOPOLOGY_DIRTY));
        }
        if (arriving.contains(ship.ship())) {
            return Optional.of(degrade(
                    state, view.topologyVersion(), AtmosphereDegradeReason.ARRIVING));
        }
        state.lastSolved = tick;

        double reconciledLoss = reconcile(state, view, tick);
        Step step = advance(state, view, tick);
        AtmosphereShipView result = new AtmosphereShipView(
                ship.ship(),
                view.topologyVersion(),
                AtmosphereDegradeReason.NONE,
                step.changed,
                reconciledLoss + step.vacuumLoss,
                step.lifeSupportAdded,
                step.lifeSupportRemoved,
                step.activeCompartments,
                step.activeConnections,
                step.maxPressureChange);
        state.last = result;
        return Optional.of(result);
    }

    /**
     * P6: move gas from one compartment of a ship into another, at the source's own mix.
     *
     * <p>This is a <b>pump</b>, not a leak and not a source. It is the one way a system outside
     * this one changes what a compartment holds, and it is deliberately the narrowest shape that
     * can express an airlock: an amount, a source, and a destination, all inside the same ship.
     *
     * <p>It is invisible to ADR-0034 D3's conservation identity and that is the point. The identity
     * is {@code before + lifeSupportAdded == after + lifeSupportRemoved + vacuumLoss}; a transfer
     * takes {@code n} moles out of one retained compartment and puts the same {@code n} into
     * another, so the ship's total is unchanged and no new ledger term is needed to keep the
     * equation closed. A cycle that appeared to create or destroy gas would have to do it through
     * one of the terms that already exist, where an engineer reading the ledger line would see it.
     *
     * <p>The moved parcel carries the source's own composition, for the same reason
     * {@link CompartmentAtmosphere#withdraw(double)} does: a pump moves the air that is there, not
     * a nominal mix, so pumping a room down leaves the mix it had rather than enriching it.
     *
     * <p>Both compartments are woken, because a transfer is exactly the kind of pressure change
     * that should make a sleeping aperture start conducting again, and the solve that computes the
     * awake set has already run by the time a pump acts.
     *
     * @param ship the incarnation
     * @param from the compartment to draw from
     * @param to the compartment to fill
     * @param moles the amount to move, finite and not negative; more than the source holds moves
     *     what it holds
     * @return the amount actually moved, which is zero when either room is unknown to this system
     */
    @CalledIn(TickPhase.P6_SOLVE_SYSTEMS)
    public double transfer(
            ShipHandle ship, CompartmentId from, CompartmentId to, double moles) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        if (!Double.isFinite(moles) || moles < 0.0) {
            throw new IllegalArgumentException(
                    "transferred moles must be finite and not negative, got " + moles);
        }
        if (from.equals(to) || moles == 0.0) {
            return 0.0;
        }
        ShipAtmosphere state = live(ship);
        if (state == null) {
            return 0.0;
        }
        CompartmentPublishedView view = solvableView(ship.ship());
        if (view == null
                || !view.compartments().containsKey(from)
                || !view.compartments().containsKey(to)) {
            return 0.0;
        }
        CompartmentAtmosphere source = state.gas.getOrDefault(from, CompartmentAtmosphere.VACUUM);
        double available = source.totalMoles();
        double moved = Math.min(moles, available);
        if (moved <= 0.0) {
            return 0.0;
        }
        double share = moved / available;
        double oxygen = source.oxygenMoles() * share;
        double inert = source.inertMoles() * share;
        // The remainder is computed by subtraction rather than by scaling, so the two halves of the
        // move are exactly complementary in floating point and the ship's total is unchanged.
        CompartmentAtmosphere drained = new CompartmentAtmosphere(
                Math.max(0.0, source.oxygenMoles() - oxygen),
                Math.max(0.0, source.inertMoles() - inert));
        CompartmentAtmosphere filled =
                state.gas.getOrDefault(to, CompartmentAtmosphere.VACUUM).plus(oxygen, inert);
        state.gas.put(from, drained);
        state.gas.put(to, filled);
        state.touched.add(from);
        state.touched.add(to);
        state.persistDirty = true;
        state.wake(from);
        state.wake(to);
        return moved;
    }

    /**
     * ADR-0107 D5: one tick of crew breathing the air of the rooms they stand in.
     *
     * <p>The caller decides who counts — anyone breathing room air, and any suit tank filling from
     * it — and passes person-ticks per compartment: one breather for one tick is one, and a caller
     * that charges every few ticks passes the ticks it is charging for. Each person-tick turns
     * {@link CrewRespiration#oxygenMolesPerTick} of the room's oxygen into inert gas, so the room's
     * pressure holds and its oxygen share falls. Like {@link #transfer}, it is invisible to ADR-0034
     * D3's conservation identity: no mole enters or leaves the ship, so no ledger term is needed.
     *
     * <p>Everything downstream reacts through the paths that already exist. A changed room is marked
     * dirty for persistence and touched, so the next solve publishes its status and wakes its
     * apertures exactly as a pump does; and life support needs no signal at all, because P3's
     * {@link LifeSupportMath#wouldAct} reads the room's gas every tick, so a powered unit starts
     * restoring the oxygen the moment there is any to restore — the same way it answers a leak.
     *
     * <p>Bounded by the map: one lookup per named compartment and no walk of the ship. A ship that
     * is unknown or not resident, a topology known to be behind, a compartment the published view
     * does not have or that holds no gas yet, zero breathers, and a room with no oxygen left all
     * change nothing — the last because there is no air left to take and none is invented.
     *
     * @param ship the ship
     * @param breathers how many people breathe each compartment's air this tick, none negative
     * @return the oxygen consumed across every named room, in moles
     */
    public double respire(ShipKey ship, Map<CompartmentId, Integer> breathers) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(breathers, "breathers");
        // Refused up front, before any room is touched, so a bad headcount cannot leave a tick
        // half applied.
        for (Map.Entry<CompartmentId, Integer> entry : breathers.entrySet()) {
            Objects.requireNonNull(entry.getKey(), "compartment");
            int count = Objects.requireNonNull(entry.getValue(), "breather count");
            if (count < 0) {
                throw new IllegalArgumentException(
                        "breathers must not be negative, got " + count + " in " + entry.getKey());
            }
        }
        ShipAtmosphere state = ships.get(ship);
        if (state == null || !state.resident || state.handle == null || breathers.isEmpty()) {
            return 0.0;
        }
        // The same gate transfer uses: ids from a dirty or ownership-invalid view may already name
        // different rooms, and breathing against them would draw down the wrong air.
        CompartmentPublishedView view = solvableView(ship);
        if (view == null) {
            return 0.0;
        }
        double consumed = 0.0;
        for (Map.Entry<CompartmentId, Integer> entry : breathers.entrySet()) {
            CompartmentId compartment = entry.getKey();
            CompartmentAtmosphere held = state.gas.get(compartment);
            if (entry.getValue() == 0
                    || held == null
                    || !view.compartments().containsKey(compartment)) {
                continue;
            }
            CompartmentAtmosphere breathed =
                    CrewRespiration.breathe(held, entry.getValue(), tuning);
            if (breathed == held) {
                continue;
            }
            consumed += held.oxygenMoles() - breathed.oxygenMoles();
            state.gas.put(compartment, breathed);
            state.touched.add(compartment);
            state.wake(compartment);
            state.persistDirty = true;
        }
        return consumed;
    }

    /**
     * Holds a ship's gas back while she is still being built into the world (Issue #279).
     *
     * <p>ADR-0034 D6 gives a ship that arrives with no stored gas air in every room, once, on her first
     * reconciliation; a room enclosed after that is newly enclosed space and starts as vacuum. A hull a
     * scenario streams in over hundreds of ticks is one ship arriving, not a ship in space having rooms
     * built onto her, but which of her rooms existed at her first reconciliation depended on when the
     * compartment topology happened to be clean mid-build: a server running behind reconciled her half
     * built, and the rooms enclosed after it were vacuum behind doors the pressure interlock then would
     * not open. While held, her solves degrade as {@link AtmosphereDegradeReason#ARRIVING} and nothing is
     * reconciled; {@link #arrived} lets the next clean topology give her air everywhere at once.
     *
     * @param ship the ship being built
     */
    public void holdArrival(ShipKey ship) {
        arriving.add(Objects.requireNonNull(ship, "ship"));
    }

    /**
     * Ends {@link #holdArrival}: she has arrived. A ship that still holds no gas at all, and has none
     * staged, is reconciled afresh, so her next clean topology seeds every room she has with air.
     *
     * @param ship the ship
     */
    public void arrived(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        if (!arriving.remove(ship)) {
            return;
        }
        ShipAtmosphere state = ships.get(ship);
        if (state == null || !state.pending.isEmpty()) {
            return;
        }
        double held = 0.0;
        for (CompartmentAtmosphere gas : state.gas.values()) {
            held += gas.totalMoles();
        }
        if (held == 0.0) {
            state.gas.clear();
            state.bounds.clear();
            state.version = Long.MIN_VALUE;
        }
    }

    /**
     * @param ship the ship
     * @return whether she is still being built into the world
     */
    public boolean arriving(ShipKey ship) {
        return arriving.contains(Objects.requireNonNull(ship, "ship"));
    }

    /**
     * The most recent solve for a ship.
     *
     * @param ship the ship
     * @return empty when the ship has never been solved this process
     */
    public Optional<AtmosphereShipView> last(ShipKey ship) {
        ShipAtmosphere state = ships.get(Objects.requireNonNull(ship, "ship"));
        return state == null ? Optional.empty() : Optional.ofNullable(state.last);
    }

    // ---------------------------------------------------------------- queries

    /**
     * Every compartment's current atmosphere on one ship.
     *
     * <p>Derived on demand rather than published every tick, because a settled ship changes nothing
     * and a caller that wants the whole picture is a diagnostic or a bounded projection, not the
     * solver.
     *
     * @param ship the ship
     * @return the statuses, empty when the ship is untracked or has no topology
     */
    public Map<CompartmentId, CompartmentAtmosphereStatus> statuses(ShipKey ship) {
        ShipAtmosphere state = ships.get(Objects.requireNonNull(ship, "ship"));
        if (state == null) {
            return Map.of();
        }
        CompartmentPublishedView view = topology.published(ship).orElse(null);
        if (view == null) {
            return Map.of();
        }
        Map<CompartmentId, CompartmentAtmosphereStatus> statuses = new LinkedHashMap<>();
        for (Map.Entry<CompartmentId, CompartmentAggregates> entry
                : view.compartments().entrySet()) {
            CompartmentGasState gas = state.stateOf(entry.getKey(), view, tuning);
            if (gas == null) {
                continue;
            }
            statuses.put(
                    entry.getKey(),
                    state.statusOf(
                            entry.getKey(),
                            gas,
                            entry.getValue(),
                            tuning,
                            state.lifeSupport.get(entry.getKey())));
        }
        return statuses;
    }

    /** One retained status for a bounded downstream endpoint lookup. */
    public Optional<CompartmentAtmosphereStatus> status(
            ShipKey ship, CompartmentId compartment) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(compartment, "compartment");
        ShipAtmosphere state = ships.get(ship);
        CompartmentPublishedView view = topology.published(ship).orElse(null);
        if (state == null || view == null) {
            return Optional.empty();
        }
        CompartmentAggregates aggregates = view.compartments().get(compartment);
        CompartmentGasState gas = state.stateOf(compartment, view, tuning);
        return aggregates == null || gas == null
                ? Optional.empty()
                : Optional.of(state.statusOf(
                        compartment,
                        gas,
                        aggregates,
                        tuning,
                        state.lifeSupport.get(compartment)));
    }

    /**
     * A bounded, rotating page of connections retained as active after the latest pressure step.
     *
     * <p>The snapshot is rebuilt when the atmosphere solver already changes its awake set, so a
     * downstream effect system never copies, sorts, or scans the complete active set merely to
     * enforce its own per-tick budget.
     */
    public ActiveConnectionPage activeConnectionPage(
            ShipKey ship, int cursor, int limit) {
        Objects.requireNonNull(ship, "ship");
        if (cursor < 0 || limit <= 0) {
            throw new IllegalArgumentException("cursor must be non-negative and limit positive");
        }
        ShipAtmosphere state = ships.get(ship);
        if (state == null || state.awakeSnapshot.isEmpty()) {
            return new ActiveConnectionPage(List.of(), 0, false);
        }
        int size = state.awakeSnapshot.size();
        int start = Math.floorMod(cursor, size);
        int count = Math.min(limit, size);
        List<ConnectionId> page = new ArrayList<>(count);
        for (int offset = 0; offset < count; offset++) {
            page.add(state.awakeSnapshot.get((start + offset) % size));
        }
        return new ActiveConnectionPage(page, (start + count) % size, size > count);
    }

    /** One bounded page returned to downstream effect systems. */
    public record ActiveConnectionPage(
            List<ConnectionId> ids, int nextCursor, boolean moreAvailable) {

        public ActiveConnectionPage {
            ids = List.copyOf(Objects.requireNonNull(ids, "ids"));
            if (nextCursor < 0) {
                throw new IllegalArgumentException("next cursor must not be negative");
            }
        }
    }

    /**
     * One compartment's contents.
     *
     * @param ship the ship
     * @param compartment the compartment
     * @return the gas, or empty when nothing is retained for it
     */
    public Optional<CompartmentAtmosphere> gas(ShipKey ship, CompartmentId compartment) {
        ShipAtmosphere state = ships.get(Objects.requireNonNull(ship, "ship"));
        return state == null
                ? Optional.empty()
                : Optional.ofNullable(state.gas.get(Objects.requireNonNull(compartment, "id")));
    }

    // ---------------------------------------------------------------- persistence

    /**
     * One ship's durable gas, keyed by anchor cell as ADR-0032 D5 requires.
     *
     * @param ship the ship
     * @return one record per retained compartment, in publication order
     */
    public List<CompartmentGasRecord> gasRecords(ShipKey ship) {
        ShipAtmosphere state = ships.get(Objects.requireNonNull(ship, "ship"));
        if (state == null) {
            return List.of();
        }
        List<CompartmentGasRecord> records = new ArrayList<>(state.gas.size());
        for (Map.Entry<CompartmentId, CompartmentAtmosphere> entry : state.gas.entrySet()) {
            Bound bound = state.bounds.get(entry.getKey());
            if (bound != null) {
                records.add(new CompartmentGasRecord(
                        bound.anchor(), bound.volumeCells(), entry.getValue()));
            }
        }
        return List.copyOf(records);
    }

    /**
     * Stage persisted gas for a ship, to be rebound at its next reconciliation.
     *
     * <p>Staged rather than written, for the same reason persisted breaches are: the records name
     * anchor cells, and which compartment an anchor belongs to is only answerable once the topology
     * for this incarnation has actually published.
     *
     * @param ship the ship
     * @param records the persisted records
     * @return how many records were staged
     */
    public int install(ShipKey ship, List<CompartmentGasRecord> records) {
        Objects.requireNonNull(records, "records");
        ShipAtmosphere state = ships.get(Objects.requireNonNull(ship, "ship"));
        if (state == null) {
            return 0;
        }
        state.pending.clear();
        state.pending.addAll(records);
        // Staged records supersede whatever is retained, and force the next solve to rebind rather
        // than assume the retained state is still the truth.
        state.version = Long.MIN_VALUE;
        return records.size();
    }

    /**
     * Whether this system holds state for a ship.
     *
     * @param ship the ship
     * @return true once a lifecycle transition has admitted it and before it retires
     */
    public boolean tracks(ShipKey ship) {
        return ships.containsKey(Objects.requireNonNull(ship, "ship"));
    }

    /**
     * Whether a ship's gas has been rebound onto a published topology since it was last admitted,
     * reloaded, or installed.
     *
     * <p>Until this is true the retained state is not an account of the ship: a freshly admitted
     * or freshly returned ship holds nothing, and a ship that has just had a file staged onto it
     * holds records that have not been matched to compartments yet. Both answer "no gas" to
     * {@link #gasRecords(ShipKey)}, which is the truth about memory and a lie about the ship. A
     * persister that wrote it would delete the very file it just read.
     *
     * @param ship the ship
     * @return true once a solve has reconciled this ship against a clean published view
     */
    public boolean reconciled(ShipKey ship) {
        ShipAtmosphere state = ships.get(Objects.requireNonNull(ship, "ship"));
        return state != null && state.version != Long.MIN_VALUE;
    }

    /** Ships whose retained gas changed since the last {@link #markClean(ShipKey)}. */
    public Set<ShipKey> dirtyShips() {
        Set<ShipKey> dirty = new LinkedHashSet<>();
        for (Map.Entry<ShipKey, ShipAtmosphere> entry : ships.entrySet()) {
            if (entry.getValue().persistDirty) {
                dirty.add(entry.getKey());
            }
        }
        return dirty;
    }

    /**
     * Acknowledge that a ship's gas has been written.
     *
     * @param ship the ship
     */
    public void markClean(ShipKey ship) {
        ShipAtmosphere state = ships.get(Objects.requireNonNull(ship, "ship"));
        if (state != null) {
            state.persistDirty = false;
        }
    }

    /** Ships that were retired since the last {@link #acknowledgeRetired(Set)}. */
    public Set<ShipKey> retired() {
        return Set.copyOf(retiredShips);
    }

    /**
     * Acknowledge that retired ships' durable gas has been deleted.
     *
     * @param ships the ships whose files are gone
     */
    public void acknowledgeRetired(Set<ShipKey> ships) {
        retiredShips.removeAll(Objects.requireNonNull(ships, "ships"));
    }

    // ---------------------------------------------------------------- lifecycle

    @Override
    public void onLifecycleTransition(ShipLifecycleTransition transition) {
        Objects.requireNonNull(transition, "transition");
        ShipKey ship = transition.after().ship();
        if (transition.to() == ShipLifecycleState.RETIRED) {
            arriving.remove(ship);
            if (ships.remove(ship) != null) {
                retiredShips.add(ship);
            }
            return;
        }
        ShipAtmosphere state = ships.computeIfAbsent(ship, key -> new ShipAtmosphere());
        state.handle = transition.after();
        boolean wasResident = state.resident;
        state.resident = transition.to() == ShipLifecycleState.ACTIVE
                || transition.to() == ShipLifecycleState.DISCOVERED
                || transition.to() == ShipLifecycleState.RECONCILING;
        if (wasResident && !state.resident) {
            // Leaving the loaded set drops the derived topology, and ADR-0032 D5 rebuilds it under
            // fresh ids. Forcing a reconcile on the way back covers the SUSPENDED -> RECONCILING ->
            // ACTIVE route as well as the one through DISCOVERED, so a returning ship can never
            // keep flowing gas against id-keyed state from a topology that no longer exists.
            state.version = Long.MIN_VALUE;
            // And the last solve stops being an answer. Leaving it in place let every reader of
            // last() — the projector included — go on reporting a breached ship as solved and
            // intact for as long as it stayed out of the loaded set. A readout has to be able to
            // say it is stale. Found by an independent reviewer.
            state.last = AtmosphereShipView.degraded(
                    ship,
                    state.last == null ? 0L : state.last.topologyVersion(),
                    AtmosphereDegradeReason.SHIP_NOT_LIVE);
            state.declared.clear();
            state.lastDeclared = null;
        }
        if (transition.to() == ShipLifecycleState.DISCOVERED) {
            // A new incarnation re-derives its topology from authored blocks under fresh ids, so
            // the id-keyed retained state is meaningless. The gas itself is not: it is re-staged as
            // anchor-keyed records and rebound by the next reconciliation, exactly as a reload is.
            //
            // Staged records win, and retained gas is only carried when nothing is staged. Both
            // halves of that were defects at different times: clearing the staged list first threw
            // away a whole persisted file when a ship dropped out of the loaded set and reappeared
            // before its first solve — a vented ship repressurising itself because a chunk
            // unloaded — and preferring retained gas over staged records contradicted install()'s
            // own contract that a load supersedes whatever is in memory. Found by an ordering test
            // and then by an independent reviewer.
            if (state.pending.isEmpty()) {
                state.pending.addAll(gasRecords(ship));
            }
            state.gas.clear();
            state.bounds.clear();
            state.version = Long.MIN_VALUE;
        }
    }

    // ---------------------------------------------------------------- reconciliation

    /**
     * ADR-0034 D4: move retained gas onto the compartments the new topology actually has.
     *
     * <p>Two probes, in this order, because they answer different questions and only both together
     * conserve:
     *
     * <ul>
     *   <li><b>New anchor into the old lookup</b> answers "where did this room come from", which is
     *       what divides a split: two remnants both name the room they were cut out of, and its gas
     *       is shared between them by volume.
     *   <li><b>Old anchor into the new lookup</b> answers "where did this room go", which is what
     *       sums a merge: two old records both land in the survivor and their gas adds.
     * </ul>
     *
     * <p>An old record neither probe can place has lost its room — a hull deconstructed to space —
     * and its gas is vented onto the ledger rather than silently dropped, which is the difference
     * between a conservation test that means something and one that cannot fail.
     *
     * @return moles vented because their compartment no longer exists
     */
    private double reconcile(
            ShipAtmosphere state, CompartmentPublishedView view, TickStamp tick) {
        // One version can be published twice, by the job that rebuilt it and then by the engine that was still catching
        // up, and the two may number the same rooms differently. The lookup is new whenever the numbers may be.
        if (state.version == view.topologyVersion() && state.lookup == view.lookup()) {
            return 0.0;
        }
        // Nominal seeding is for a ship that arrived carrying no gas at all: a brand new ship, or
        // one whose file predates ADR-0034 D6's gas section. A ship that DID carry gas has said
        // what its rooms hold, and a room it did not mention holds nothing ΓÇö filling those from
        // thin air would let a vented ship repressurise itself by being reloaded.
        List<Parcel> parcels = state.takeParcels();
        boolean seedNominal =
                parcels.isEmpty() && state.version == Long.MIN_VALUE && state.gas.isEmpty();
        Map<CompartmentId, CompartmentAtmosphere> next = new LinkedHashMap<>();

        // Backward: group the new compartments by the old room their anchor used to sit in.
        Map<Object, List<CompartmentId>> byOrigin = new LinkedHashMap<>();
        if (state.lookup != null) {
            for (Map.Entry<CompartmentId, CompartmentAggregates> entry
                    : view.compartments().entrySet()) {
                state.lookup.compartmentAt(entry.getValue().anchorCell()).ifPresent(origin ->
                        byOrigin.computeIfAbsent(origin, key -> new ArrayList<>())
                                .add(entry.getKey()));
            }
            // Sorted, because distribute() gives the last heir the rounding remainder and
            // view.compartments() is a Map.copyOf whose iteration order is salt-randomised per
            // JVM. Which remnant of a split absorbs an ulp is not allowed to depend on that: it is
            // the same class of defect the solver's connection sort closed. Found by an
            // independent reviewer.
            for (List<CompartmentId> heirs : byOrigin.values()) {
                heirs.sort(Comparator.comparingLong(CompartmentId::value));
            }
        }

        List<Parcel> orphans = new ArrayList<>();
        for (Parcel parcel : parcels) {
            List<CompartmentId> heirs = parcel.origin() == null
                    ? List.of()
                    : byOrigin.getOrDefault(parcel.origin(), List.of());
            if (heirs.isEmpty()) {
                // Forward: no remnant claims descent from this room, so ask where its own anchor
                // ended up. This is the merge path, and the reload path — after a rebuild there is
                // no old lookup at all, so forward probing is the only one that can work.
                CompartmentId target = view.lookup().compartmentAt(parcel.anchor())
                        .filter(view.compartments()::containsKey)
                        .orElse(null);
                if (target == null) {
                    orphans.add(parcel);
                    continue;
                }
                add(next, target, parcel.gas().oxygenMoles(), parcel.gas().inertMoles());
                continue;
            }
            distribute(next, view, heirs, parcel.gas());
        }

        // A parcel neither probe could place has lost its room, and its gas goes to space.
        //
        // Two wrong answers were tried first, and the second is the more instructive. Venting alone
        // was wrong because the seeding rule below then treated the ship as arriving with no stored
        // gas and handed the same room a fresh nominal fill, so the ledger showed twice the gas the
        // ship started with. Fixing that by spreading orphans across every compartment no parcel
        // claimed — which is what an earlier draft of ADR-0034 D4 described — was worse in a way
        // that conserves moles and therefore hides: "every unclaimed compartment" is every brand
        // new room anywhere on the ship, so deconstructing a room to space teleported its air into
        // a sealed room fifty cells away if one happened to be built in the same version bump. The
        // same physical event behaved differently depending on unrelated construction. Both were
        // found by an independent reviewer.
        //
        // A split does not need this path at all: the backward `byOrigin` probe already divides a
        // remnant by volume, above. So the honest rule for what is left is the one the rest of this
        // codebase uses — be wrong in the direction of a room reporting itself vented rather than
        // mysteriously full.
        double vented = 0.0;
        for (Parcel orphan : orphans) {
            vented += orphan.gas().totalMoles();
        }

        Map<CompartmentId, CompartmentAtmosphere> rebuilt = new LinkedHashMap<>();
        Map<CompartmentId, Bound> bounds = new LinkedHashMap<>();
        for (Map.Entry<CompartmentId, CompartmentAggregates> entry
                : view.compartments().entrySet()) {
            CompartmentAggregates aggregates = entry.getValue();
            bounds.put(
                    entry.getKey(),
                    new Bound(aggregates.anchorCell(), aggregates.volumeCells()));
            CompartmentAtmosphere claimed = next.get(entry.getKey());
            if (claimed != null) {
                rebuilt.put(entry.getKey(), claimed);
            } else if (seedNominal) {
                // A ship arriving with no stored gas at all arrives with air in it. Anything later
                // is newly enclosed space, and newly enclosed space in vacuum is vacuum.
                rebuilt.put(entry.getKey(), tuning.nominalAtmosphere(aggregates.volumeCells()));
            } else {
                rebuilt.put(entry.getKey(), CompartmentAtmosphere.VACUUM);
            }
        }

        // What actually moved decides what wakes. Waking the whole ship on every republication
        // would be correct and useless: ADR-0032 D2 makes a door cycle a republication with a
        // measured partition cost of zero, so a crew walking around a mega ship would put 1,920
        // rooms into the solve set every time somebody opened a door. A benchmark caught this
        // doing exactly that.
        LinkedHashSet<CompartmentId> movedRooms = new LinkedHashSet<>();
        for (Map.Entry<CompartmentId, CompartmentAtmosphere> entry : rebuilt.entrySet()) {
            if (!entry.getValue().equals(state.gas.get(entry.getKey()))
                    || !bounds.get(entry.getKey()).equals(state.bounds.get(entry.getKey()))) {
                // Either the gas changed under it or the room changed shape around it; both move
                // the pressure, and a pressure that moved has to be allowed to flow.
                movedRooms.add(entry.getKey());
            }
        }
        LinkedHashSet<ConnectionId> woken = state.changedConnections(view);
        for (CompartmentId room : movedRooms) {
            woken.addAll(state.connectionsOf(view, room));
        }

        // Connections that were already awake stay awake if they still exist. Replacing the set
        // outright looked like the tidy thing to do and was a regression: a door changing area on
        // the far side of the ship republishes the topology, and every equalization already in
        // flight elsewhere was put to sleep mid-flow and left two rooms permanently unequal.
        // Found by an independent reviewer's probe.
        LinkedHashSet<ConnectionId> stillAwake = new LinkedHashSet<>();
        for (ConnectionId id : state.awake) {
            if (view.connections().containsKey(id)) {
                stillAwake.add(id);
            }
        }
        stillAwake.addAll(woken);

        state.gas.clear();
        state.gas.putAll(rebuilt);
        state.bounds.clear();
        state.bounds.putAll(bounds);
        state.version = view.topologyVersion();
        state.lookup = view.lookup();
        state.rebuildConnectionIndex(view);
        state.replaceAwake(stillAwake);
        state.persistDirty = true;
        record(state, tick, vented);
        return vented;
    }

    /** Share one old room's gas across the remnants that came out of it, in proportion to volume. */
    private static void distribute(
            Map<CompartmentId, CompartmentAtmosphere> next,
            CompartmentPublishedView view,
            List<CompartmentId> heirs,
            CompartmentAtmosphere gas) {
        long totalVolume = 0L;
        for (CompartmentId heir : heirs) {
            totalVolume += view.compartments().get(heir).volumeCells();
        }
        if (totalVolume <= 0L) {
            return;
        }
        // The last heir takes the remainder rather than its computed share, so the parts add back
        // up to the whole exactly instead of to the whole minus a few ulps per split.
        double oxygenLeft = gas.oxygenMoles();
        double inertLeft = gas.inertMoles();
        for (int i = 0; i < heirs.size(); i++) {
            CompartmentId heir = heirs.get(i);
            if (i == heirs.size() - 1) {
                add(next, heir, Math.max(0.0, oxygenLeft), Math.max(0.0, inertLeft));
                return;
            }
            double share = view.compartments().get(heir).volumeCells() / (double) totalVolume;
            double oxygen = gas.oxygenMoles() * share;
            double inert = gas.inertMoles() * share;
            oxygenLeft -= oxygen;
            inertLeft -= inert;
            add(next, heir, oxygen, inert);
        }
    }

    private static void add(
            Map<CompartmentId, CompartmentAtmosphere> next,
            CompartmentId id,
            double oxygen,
            double inert) {
        next.merge(
                id,
                new CompartmentAtmosphere(oxygen, inert),
                (left, right) -> left.plus(right.oxygenMoles(), right.inertMoles()));
    }

    // ---------------------------------------------------------------- the step

    private Step advance(ShipAtmosphere state, CompartmentPublishedView view, TickStamp tick) {
        Step step = new Step();
        Optional<PowerAllocationView> allocated = allocation.last(view.ship());

        // Life support first: a unit that adds gas this tick has to be able to wake the connections
        // its compartment touches, and a unit that is scrubbing has to do it against the pressure
        // the flow step will then see.
        Map<CompartmentId, LifeSupportSummary> served = applyLifeSupport(state, view, allocated, step);

        // The outside only changes when the ship changes dimension. When it does, every open
        // exterior aperture is re-judged: one that went to sleep at ambient pressure must start
        // venting the moment the ship is in space, not stay asleep with a door open.
        double exterior = state.handle == null ? 0.0 : exteriorAir.pressurePascals(state.handle);
        if (exterior != state.exterior) {
            state.exterior = exterior;
            for (CompartmentConnection connection : view.connections().values()) {
                if (connection.open() && connection.vacuum()) {
                    state.awake.add(connection.id());
                }
            }
        }

        Map<CompartmentId, CompartmentGasState> solveSet = new LinkedHashMap<>();
        List<CompartmentConnection> awake = new ArrayList<>();
        for (ConnectionId id : state.awake) {
            CompartmentConnection connection = view.connections().get(id);
            if (connection == null) {
                continue;
            }
            awake.add(connection);
            for (CompartmentId endpoint : connection.endpoints()) {
                CompartmentGasState gas = state.stateOf(endpoint, view, tuning);
                if (gas != null) {
                    solveSet.put(endpoint, gas);
                }
            }
        }

        AtmosphereFlowResult flow = awake.isEmpty()
                ? AtmosphereFlowResult.idle()
                : AtmosphereFlowMath.step(solveSet, awake, 1.0, tuning, exterior);
        for (Map.Entry<CompartmentId, CompartmentAtmosphere> entry : flow.next().entrySet()) {
            state.gas.put(entry.getKey(), entry.getValue());
            state.touched.add(entry.getKey());
        }
        step.vacuumLoss += flow.vacuumLoss().totalMoles();
        step.maxPressureChange = Math.max(step.maxPressureChange, flow.maxPressureChangePascals());
        step.activeConnections = flow.activeConnections();
        step.activeCompartments = solveSet.size();

        // Sleep the connections that moved nothing, and wake everything touching a compartment that
        // did move — including by life support, which is why the touched set is not just the flow's.
        Set<ConnectionId> stillAwake = new LinkedHashSet<>();
        for (CompartmentConnection connection : awake) {
            if (movedGas(connection, flow, state, view, exterior)) {
                stillAwake.add(connection.id());
            }
        }
        for (CompartmentId touched : state.touched) {
            stillAwake.addAll(state.connectionsOf(touched));
        }
        state.replaceAwake(stillAwake);

        if (!state.touched.isEmpty() || step.vacuumLoss > 0.0) {
            state.persistDirty = true;
        }
        for (CompartmentId id : state.touched) {
            CompartmentGasState gas = state.stateOf(id, view, tuning);
            CompartmentAggregates aggregates = view.compartments().get(id);
            if (gas != null && aggregates != null) {
                step.changed.put(
                        id,
                        state.statusOf(
                                id, gas, aggregates, tuning, served.get(id)));
            }
        }
        state.touched.clear();
        if (step.vacuumLoss > 0.0 || step.lifeSupportAdded > 0.0) {
            record(state, tick, step.vacuumLoss);
        }
        return step;
    }

    /** Whether this connection is still doing work, so it stays in the awake set. */
    private boolean movedGas(
            CompartmentConnection connection,
            AtmosphereFlowResult flow,
            ShipAtmosphere state,
            CompartmentPublishedView view,
            double exterior) {
        if (flow.activeConnections() == 0) {
            return false;
        }
        for (CompartmentId endpoint : connection.endpoints()) {
            if (flow.next().containsKey(endpoint)) {
                return true;
            }
        }
        // A vacuum connection whose room still holds gas keeps venting even in a tick where the
        // amount rounded to no change in the map; leaving it asleep would strand a breached room.
        if (!connection.vacuum()) {
            return false;
        }
        if (exterior <= 0.0) {
            return connection.endpoints().stream()
                    .map(state.gas::get)
                    .anyMatch(gas -> gas != null && !gas.isEmpty());
        }
        // Open air: a room at or under ambient has nothing left to vent, so the door may sleep.
        for (CompartmentId endpoint : connection.endpoints()) {
            CompartmentGasState gas = state.stateOf(endpoint, view, tuning);
            if (gas != null
                    && gas.pressurePascals(tuning) > exterior + tuning.equilibriumPressurePascals()) {
                return true;
            }
        }
        return false;
    }

    private Map<CompartmentId, LifeSupportSummary> applyLifeSupport(
            ShipAtmosphere state,
            CompartmentPublishedView view,
            Optional<PowerAllocationView> allocated,
            Step step) {
        Map<CompartmentId, LifeSupportSummary> summaries = new LinkedHashMap<>();
        for (ComponentRecord unit : operationalUnits(view.ship())) {
            CompartmentId compartment = compartmentOf(view, unit);
            if (compartment == null || !view.compartments().containsKey(compartment)) {
                continue;
            }
            boolean declared = state.declared.containsKey(unit.key());
            // A unit's draw and throughput follow its class (Issue #271): a light unit half a
            // standard unit's of both, a capital unit four times. A standard unit is exactly the
            // tuning's watts and one unit of capacity, as every unit was before classes.
            int demand = declared ? LifeSupportMath.wattsFor(tuning, unit.grade()) : 0;
            int servedWatts = 0;
            if (declared && allocated.isPresent()) {
                PowerConsumerShare share = allocated.orElseThrow().attached().get(unit.key());
                servedWatts = share == null ? 0 : share.served();
            }
            double capacity = declared ? LifeSupportMath.capacityPermille(unit.grade()) / 1000.0 : 0.0;
            summaries.merge(
                    compartment,
                    new LifeSupportSummary(1, declared ? 1 : 0, demand, servedWatts, capacity),
                    LifeSupportSummary::plus);
        }
        state.declared.clear();
        // Retained so a diagnostic or a projection can answer "is this room being kept alive, and
        // by what" between solves. A room whose units all just went dark has to keep reporting the
        // units, with zero served, rather than reverting to "no machinery here".
        state.lifeSupport.clear();
        state.lifeSupport.putAll(summaries);

        for (Map.Entry<CompartmentId, LifeSupportSummary> entry : summaries.entrySet()) {
            LifeSupportSummary summary = entry.getValue();
            if (summary.declaredUnits() == 0
                    || summary.demandWatts() == 0
                    || summary.servedWatts() == 0) {
                continue;
            }
            CompartmentGasState gas = state.stateOf(entry.getKey(), view, tuning);
            if (gas == null) {
                continue;
            }
            // Capacity follows the units that actually reserved and were served, never the units
            // merely standing in the room. Those are not the same set: compartmentOf resolves
            // against the P3 view in declareDemand and the P6 view here, and P4 republishes in
            // between, so a topology change that moves a unit into a room mid-tick adds a unit to
            // the count without adding anything to the demand. Using the standing count gave two
            // units' throughput on one unit's delivered watts, which contradicts ADR-0034 D3's
            // "at zero delivered watts a unit adds and removes exactly nothing" in the one
            // direction nobody would look. Found by an independent reviewer.
            //
            // The fraction is also clamped, so a future divergence between what was reserved and
            // what this system thinks it asked for degrades into "fully served" instead of
            // throwing out of P6 and taking the rest of the phase with it.
            double servedFraction = Math.min(
                    1.0, summary.servedWatts() / (double) summary.demandWatts());
            LifeSupportEffect effect = LifeSupportMath.effect(
                    gas, summary.declaredCapacity(), servedFraction, 1.0, tuning);
            if (effect.isIdle()) {
                continue;
            }
            state.gas.put(
                    entry.getKey(),
                    gas.gas()
                            .plus(effect.oxygenAdded(), effect.inertAdded())
                            .withdrawInert(effect.inertScrubbed()));
            state.touched.add(entry.getKey());
            step.lifeSupportAdded += effect.addedMoles();
            step.lifeSupportRemoved += effect.removedMoles();
        }
        return summaries;
    }

    // ---------------------------------------------------------------- helpers

    private List<ComponentRecord> operationalUnits(ShipKey ship) {
        List<ComponentRecord> units = new ArrayList<>();
        for (ComponentRecord record
                : components.byCapability(ship, AtmosphereTypes.LIFE_SUPPORT_UNIT)) {
            if (record.operatingState() == ComponentOperatingState.INOPERATIVE
                    || record.operatingState() == ComponentOperatingState.DESTROYED) {
                continue;
            }
            if (!AtmosphereTypes.LIFE_SUPPORT.equals(record.typeId())) {
                continue;
            }
            boolean enabled = record.extension()
                    .filter(LifeSupportExtension.class::isInstance)
                    .map(LifeSupportExtension.class::cast)
                    .map(LifeSupportExtension::enabled)
                    .orElse(false);
            if (enabled) {
                units.add(record);
            }
        }
        return units;
    }

    /**
     * The compartment a unit serves: at most seven bounded probes, never a search.
     *
     * <p>The unit's own cell is asked first and almost always fails, which is the point. A
     * life-support unit is a machine block, so {@link ProductionSealCatalog}'s sealing default
     * classifies the cell it occupies as {@code SOLID} — it is not air, so it is a member of no
     * compartment. An earlier revision probed only that cell and therefore never found a room for
     * any unit on any ship; the fake-Ship-API integration test is what caught it, because it places
     * a real block rather than asserting a placement.
     *
     * <p>So the rule is the one power already uses for attached loads: face adjacency. A unit
     * bolted into a wall serves the room it opens onto, and a unit embedded between two rooms
     * serves the lower compartment id — arbitrary, but deterministic, which is what matters for an
     * authoritative simulation. A unit that touches no compartment at all answers null, and that is
     * a real state rather than an error: the corridor it was bolted into vented to space, so it is
     * standing outside, and a machine standing outside has no room to keep breathable.
     */
    private static CompartmentId compartmentOf(
            CompartmentPublishedView view, ComponentRecord unit) {
        BlockCell cell = unit.placement().cell();
        Optional<CompartmentId> own = view.lookup().compartmentAt(cell);
        if (own.isPresent()) {
            return own.orElseThrow();
        }
        CompartmentId best = null;
        for (int[] face : FACES) {
            CompartmentId neighbour = view.lookup()
                    .compartmentAt(cell.offset(face[0], face[1], face[2]))
                    .orElse(null);
            if (neighbour != null && (best == null || neighbour.value() < best.value())) {
                best = neighbour;
            }
        }
        return best;
    }

    private ShipAtmosphere live(ShipHandle ship) {
        ShipAtmosphere state = ships.get(ship.ship());
        if (state == null || !state.resident || state.handle == null) {
            return null;
        }
        return state.handle.epoch().equals(ship.epoch()) ? state : null;
    }

    private CompartmentPublishedView solvableView(ShipKey ship) {
        CompartmentPublishedView view = topology.published(ship).orElse(null);
        if (view == null || view.dirty() || !view.ownershipValid()) {
            return null;
        }
        return view;
    }

    private AtmosphereShipView degrade(
            ShipAtmosphere state, long version, AtmosphereDegradeReason reason) {
        AtmosphereShipView view = AtmosphereShipView.degraded(
                state.handle == null ? null : state.handle.ship(), version, reason);
        state.last = view;
        state.declared.clear();
        return view;
    }

    private void record(ShipAtmosphere state, TickStamp tick, double vented) {
        if (journal.isEmpty() || state.handle == null) {
            return;
        }
        state.causeCount++;
        journal.orElseThrow().append(new BoundedCausalJournal.Draft(
                state.handle.ship(),
                tick,
                CausalKind.ATMOSPHERE_RECONCILED,
                vented > 0.0 ? "VENTED_TO_VACUUM" : "TOPOLOGY_RECONCILED",
                InvalidationTopic.ATMOSPHERE_TOPOLOGY,
                Optional.empty(),
                Optional.empty(),
                0L,
                state.causeCount,
                new CausalOutcome.Invalidation(
                        InvalidationSource.COMMITTED_BLOCK_MUTATION, TOPICS, state.causeCount),
                DIAGNOSTIC_CONSUMERS,
                CausalSeverity.INFO));
    }

    // ---------------------------------------------------------------- state

    /** One old compartment's gas plus the two keys reconciliation can place it by. */
    private record Parcel(BlockCell anchor, Object origin, CompartmentAtmosphere gas) {
    }

    /** The anchor and volume a retained compartment was last published with. */
    private record Bound(BlockCell anchor, int volumeCells) {
    }

    /**
     * Per-compartment life-support presence for one tick.
     *
     * @param units operational units standing in the compartment, which is what a readout wants
     * @param declaredUnits units that actually reserved watts this tick, which is what capacity is
     * @param demandWatts what those declaring units asked for
     * @param servedWatts what the power graph delivered to them
     */
    /**
     * @param declaredCapacity the declared units' summed class capacity, in standard units — equal
     *     to {@code declaredUnits} when every one is standard (Issue #271)
     */
    private record LifeSupportSummary(
            int units, int declaredUnits, int demandWatts, int servedWatts, double declaredCapacity) {

        private LifeSupportSummary plus(LifeSupportSummary other) {
            return new LifeSupportSummary(
                    units + other.units,
                    declaredUnits + other.declaredUnits,
                    demandWatts + other.demandWatts,
                    servedWatts + other.servedWatts,
                    declaredCapacity + other.declaredCapacity);
        }
    }

    /** Mutable per-call accumulators, kept out of the immutable view record. */
    private static final class Step {
        private final Map<CompartmentId, CompartmentAtmosphereStatus> changed =
                new LinkedHashMap<>();
        private double vacuumLoss;
        private double lifeSupportAdded;
        private double lifeSupportRemoved;
        private double maxPressureChange;
        private int activeCompartments;
        private int activeConnections;
    }

    private static final class ShipAtmosphere {
        private ShipHandle handle;
        private double exterior;
        private boolean resident = true;
        private boolean persistDirty;
        private long version = Long.MIN_VALUE;
        private long causeCount;
        private TickStamp lastSolved;
        private TickStamp lastDeclared;
        private AtmosphereShipView last;
        private dev.voidcraft.model.atmosphere.CompartmentLookup lookup;
        private final Map<CompartmentId, CompartmentAtmosphere> gas = new LinkedHashMap<>();
        private final Map<CompartmentId, Bound> bounds = new LinkedHashMap<>();
        private final Map<CompartmentId, List<ConnectionId>> byCompartment = new LinkedHashMap<>();
        private final Map<ConnectionId, CompartmentConnection> connections = new LinkedHashMap<>();
        private final LinkedHashSet<ConnectionId> awake = new LinkedHashSet<>();
        private List<ConnectionId> awakeSnapshot = List.of();
        private final LinkedHashSet<CompartmentId> touched = new LinkedHashSet<>();
        private final Map<ComponentKey, CompartmentId> declared = new LinkedHashMap<>();
        private final Map<CompartmentId, LifeSupportSummary> lifeSupport = new LinkedHashMap<>();
        private final List<CompartmentGasRecord> pending = new ArrayList<>();

        private void replaceAwake(Set<ConnectionId> next) {
            awake.clear();
            awake.addAll(next);
            awakeSnapshot = List.copyOf(awake);
        }

        /** Put every aperture of one compartment back in the awake set after an outside change. */
        private void wake(CompartmentId compartment) {
            if (awake.addAll(connectionsOf(compartment))) {
                awakeSnapshot = List.copyOf(awake);
            }
        }

        /**
         * The parcels reconciliation has to place: staged persisted records if a load supplied any,
         * otherwise the retained compartments.
         */
        private List<Parcel> takeParcels() {
            List<Parcel> parcels = new ArrayList<>();
            if (!pending.isEmpty()) {
                for (CompartmentGasRecord record : pending) {
                    parcels.add(new Parcel(record.anchorCell(), null, record.gas()));
                }
                pending.clear();
                return parcels;
            }
            for (Map.Entry<CompartmentId, CompartmentAtmosphere> entry : gas.entrySet()) {
                Bound bound = bounds.get(entry.getKey());
                if (bound != null) {
                    parcels.add(new Parcel(bound.anchor(), entry.getKey(), entry.getValue()));
                }
            }
            return parcels;
        }

        private CompartmentGasState stateOf(
                CompartmentId id, CompartmentPublishedView view, AtmosphereTuning tuning) {
            CompartmentAggregates aggregates = view.compartments().get(id);
            if (aggregates == null) {
                return null;
            }
            CompartmentAtmosphere held = gas.get(id);
            return new CompartmentGasState(
                    aggregates.volumeCells(),
                    held == null ? CompartmentAtmosphere.VACUUM : held);
        }

        private CompartmentAtmosphereStatus statusOf(
                CompartmentId id,
                CompartmentGasState state,
                CompartmentAggregates aggregates,
                AtmosphereTuning tuning,
                LifeSupportSummary summary) {
            LifeSupportSummary resolved =
                    summary == null ? new LifeSupportSummary(0, 0, 0, 0, 0.0) : summary;
            return CompartmentAtmosphereStatus.of(
                    id,
                    state,
                    aggregates.breached(),
                    resolved.units(),
                    resolved.demandWatts(),
                    resolved.servedWatts(),
                    tuning);
        }

        private void rebuildConnectionIndex(CompartmentPublishedView view) {
            byCompartment.clear();
            connections.clear();
            for (CompartmentConnection connection : view.connections().values()) {
                connections.put(connection.id(), connection);
                for (CompartmentId endpoint : connection.endpoints()) {
                    byCompartment
                            .computeIfAbsent(endpoint, key -> new ArrayList<>())
                            .add(connection.id());
                }
            }
        }

        /**
         * Connections the new view added, removed, or altered.
         *
         * <p>A removed connection is not woken ΓÇö there is nothing left to conduct through ΓÇö but its
         * endpoints are reached anyway, because losing an aperture changes what its rooms can do
         * and those rooms are woken through {@code byCompartment} on the retained index.
         */
        private LinkedHashSet<ConnectionId> changedConnections(CompartmentPublishedView view) {
            LinkedHashSet<ConnectionId> changed = new LinkedHashSet<>();
            for (Map.Entry<ConnectionId, CompartmentConnection> entry
                    : view.connections().entrySet()) {
                if (!entry.getValue().equals(connections.get(entry.getKey()))) {
                    changed.add(entry.getKey());
                }
            }
            for (Map.Entry<ConnectionId, CompartmentConnection> gone : connections.entrySet()) {
                if (!view.connections().containsKey(gone.getKey())) {
                    for (CompartmentId endpoint : gone.getValue().endpoints()) {
                        changed.addAll(connectionsOf(view, endpoint));
                    }
                }
            }
            return changed;
        }

        private List<ConnectionId> connectionsOf(CompartmentId id) {
            return byCompartment.getOrDefault(id, List.of());
        }

        /** The same, against a view whose index has not been rebuilt into this state yet. */
        private List<ConnectionId> connectionsOf(
                CompartmentPublishedView view, CompartmentId id) {
            List<ConnectionId> touching = new ArrayList<>();
            for (CompartmentConnection connection : view.connections().values()) {
                if (connection.endpoints().contains(id)) {
                    touching.add(connection.id());
                }
            }
            return touching;
        }
    }
}
