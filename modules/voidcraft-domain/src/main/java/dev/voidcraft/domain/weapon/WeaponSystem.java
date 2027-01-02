package dev.voidcraft.domain.weapon;

import dev.voidcraft.model.shield.ShieldHitSource;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.damage.DamageEngine;
import dev.voidcraft.domain.damage.ProductionMaterialCatalog;
import dev.voidcraft.domain.damage.ServerAutomationActors;
import dev.voidcraft.domain.station.StationAttackPrincipal;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerDistributionLookup;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipLocatorPort;
import dev.voidcraft.domain.ship.ShieldFieldLookup;
import dev.voidcraft.domain.ship.ShipSegmentSweep;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.damage.BodyInterception;
import dev.voidcraft.model.damage.DamageIngress;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.DamageResult;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.damage.PenetrationMath;
import dev.voidcraft.model.damage.PersonnelEffect;
import dev.voidcraft.model.damage.QueuedDamage;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.power.PowerFamily;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.weapon.EntityImpactPort;
import dev.voidcraft.model.weapon.FlakTuning;
import dev.voidcraft.model.weapon.WeaponExtension;
import dev.voidcraft.model.weapon.WeaponFault;
import dev.voidcraft.model.weapon.WeaponFaultCode;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponPowerHeatMath;
import dev.voidcraft.model.weapon.WeaponResult;
import dev.voidcraft.model.weapon.WeaponState;
import dev.voidcraft.model.weapon.WeaponTickResult;
import dev.voidcraft.model.weapon.WeaponTuning;
import dev.voidcraft.model.weapon.WorldBlockImpactPort;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Authoritative Issue #25 weapon behavior: P3 declares each operational mount's charge demand as
 * a same-tick transient reservation, P6 advances capacitor/heat/cooldown from the served share and
 * queues budgeted overheat self-damage, and P7 ({@link #resolveFire}) resolves fire requests
 * {@link #requestFire} validated and queued earlier this tick into the damage pipeline.
 *
 * <p>Firing is split across two phases on purpose. {@link #requestFire} runs from
 * {@code WeaponFireHandler.apply}, which the station pipeline dispatches during P3 — before this
 * tick's frame, power, and heat state have settled. It validates against currently-committed state
 * and commits the shot's resource cost synchronously (an {@code ACTION} handler is expected to
 * mutate authoritative state directly, exactly like {@code ReactorScramHandler}), but defers the
 * actual ray/hit resolution to {@link #resolveFire}, called later in the same tick — after this
 * tick's ship frame is current — immediately before {@code DamageEngine.resolveQueued}. This
 * mirrors {@code ShieldPowerSystem}'s own P7/P8 {@code planImpact}/{@code commitImpact} split.
 */
@CalledOn(ThreadRole.GAME)
public final class WeaponSystem {

    private final ComponentRegistry components;
    private FireGate fireGate = FireGate.OPEN;
    private final PowerAllocationSystem allocation;
    private PowerDistributionLookup distribution = PowerDistributionLookup.BALANCED;
    private final DamageEngine damage;
    private final ShipStatePort shipState;
    private final ShipBlockPort blocks;
    private final ShipLocatorPort locator;
    private final Optional<WeaponFireEffectHook> hook;
    private final ServerAutomationActors automationActors;
    private final ShieldFieldLookup fields;
    private WorldBlockImpactPort worldBlocks = WorldBlockImpactPort.none();
    private EntityImpactPort entities = EntityImpactPort.none();
    private long entityFailures;
    private final MaterialCatalog worldMaterials = ProductionMaterialCatalog.create();
    private final Map<ShipKey, List<PendingFire>> pendingFires = new LinkedHashMap<>();
    private final List<WeaponShotObserver> shotObservers = new ArrayList<>();
    private long fireHookFailures;
    private Optional<NullstarLaunch> nullstarLaunch = Optional.empty();
    private Optional<FlakLaunch> flakLaunch = Optional.empty();
    /** Issue #716: Barrage shells paid for at commit and due to leave the barrel on a later tick. */
    private final List<ScheduledShell> scheduledShells = new ArrayList<>();
    private long scheduledShellsLost;
    /** A scheduled shell this many ticks overdue belongs to a ship no longer resolved, and is dropped. */
    private static final long STALE_SHELL_TICKS = 40;
    private long shotObserverFailures;

    /**
     * @param components the mount registry
     * @param allocation the power the mounts charge from
     * @param damage the pipeline every hit is submitted to
     * @param shipState each ship's live frame
     * @param blocks each ship's cell reads
     * @param locator the world-to-ship lookup a shot uses to find every other hull on its path
     *     (Issue #226); a shot's own hull is walked ship-locally regardless
     * @param hook the presentation hook, if any
     */
    public WeaponSystem(
            ComponentRegistry components,
            PowerAllocationSystem allocation,
            DamageEngine damage,
            ShipStatePort shipState,
            ShipBlockPort blocks,
            ShipLocatorPort locator,
            Optional<WeaponFireEffectHook> hook) {
        this(components, allocation, damage, shipState, blocks, locator, hook,
                new ServerAutomationActors());
    }

    public WeaponSystem(
            ComponentRegistry components, PowerAllocationSystem allocation,
            DamageEngine damage, ShipStatePort shipState, ShipBlockPort blocks,
            ShipLocatorPort locator, Optional<WeaponFireEffectHook> hook,
            ServerAutomationActors automationActors) {
        this(components, allocation, damage, shipState, blocks, locator, hook, automationActors,
                ShieldFieldLookup.none());
    }

    /**
     * The production composition: a shot meets another ship's shield field where its path enters
     * the field, not only where it strikes a block.
     *
     * @param components the mount registry
     * @param allocation the power the mounts charge from
     * @param damage the pipeline every hit is submitted to
     * @param shipState each ship's live frame
     * @param blocks each ship's cell reads
     * @param locator the world-to-ship lookup a shot uses to find every other hull on its path
     * @param hook the presentation hook, if any
     * @param automationActors the server's automation principals
     * @param fields where each ship's shield field stands; {@link ShieldFieldLookup#none()} finds
     *     targets by blocks alone
     */
    public WeaponSystem(
            ComponentRegistry components, PowerAllocationSystem allocation,
            DamageEngine damage, ShipStatePort shipState, ShipBlockPort blocks,
            ShipLocatorPort locator, Optional<WeaponFireEffectHook> hook,
            ServerAutomationActors automationActors, ShieldFieldLookup fields) {
        this.fields = Objects.requireNonNull(fields, "fields");
        this.components = Objects.requireNonNull(components, "components");
        this.allocation = Objects.requireNonNull(allocation, "allocation");
        this.damage = Objects.requireNonNull(damage, "damage");
        this.shipState = Objects.requireNonNull(shipState, "shipState");
        this.blocks = Objects.requireNonNull(blocks, "blocks");
        this.locator = Objects.requireNonNull(locator, "locator");
        this.hook = Objects.requireNonNull(hook, "hook");
        this.automationActors = Objects.requireNonNull(automationActors, "automationActors");
    }

    /**
     * Reads each ship's power distribution from her Helm (task #35, ADR-0098): a mount's charge rate is asked of
     * the allocator scaled by the weapons' factor, and its capacitor fills by what is delivered. A composition-root
     * activity, before the first tick; without it every ship is balanced.
     *
     * @param lookup where the distribution is kept
     */
    public void useDistribution(PowerDistributionLookup lookup) {
        this.distribution = Objects.requireNonNull(lookup, "lookup");
    }

    /**
     * Installs ADR-0148's fire gate: a cloaked or settling ship's fire requests are refused before anything is
     * spent, and every shot is reported to it. A composition-root activity; without it nothing is gated.
     *
     * @param gate the gate
     */
    public void useFireGate(FireGate gate) {
        this.fireGate = Objects.requireNonNull(gate, "gate");
    }

    /**
     * Installs the authoritative living-body adapter before the first tick (ADR-0149): a shot is shared with the
     * bodies on its line before whatever stops it. Without it, as before, a shot passes every body.
     *
     * @param port the adapter
     */
    public void useEntities(EntityImpactPort port) {
        this.entities = Objects.requireNonNull(port, "port");
    }

    /**
     * Wires Nullstar mounts to the projectile registry (ADR-0151). Until called, a Nullstar mount
     * refuses every fire with {@link WeaponFaultCode#WEAPON_UNKNOWN} rather than spending its
     * capacitor on a round nothing can launch.
     *
     * @param launch the Nullstar launch wiring
     */
    public void useNullstarLaunch(NullstarLaunch launch) {
        this.nullstarLaunch = Optional.of(Objects.requireNonNull(launch, "launch"));
    }

    /**
     * Wires flak cannons to the projectile registry (Issue #716). Until called, a flak mount refuses
     * every fire with {@code FLAK_UNWIRED} rather than paying for a shell nothing would launch.
     *
     * @param launch the flak launch wiring
     */
    public void useFlakLaunch(FlakLaunch launch) {
        this.flakLaunch = Optional.of(Objects.requireNonNull(launch, "launch"));
    }

    /**
     * A Capital flak cannon's Barrage (Issue #716): three real shells, committed now through exactly the
     * checks one shot is (origin, stealth gate, operating state, arc, charge, heat, cooldown, own-hull
     * interlock), paid for with {@link FlakTuning#barrage}'s three shots of energy, four of heat and
     * two and a half cooldowns. The first shell leaves this tick's P7, the others
     * {@link FlakTuning#BARRAGE_STAGGER_TICKS} and twice that later, from wherever the barrel is then.
     *
     * @param origin who is asking; only {@link WeaponCommandOrigin#SERVER} is honored
     * @param ship the commanding ship
     * @param weapon the cannon
     * @param aimDirectionModel the requested ship-local aim
     * @param principal the seat's resolved server actor
     * @param sequence the command's sequence
     * @param tick the committing tick
     * @return empty on success, or a named fault; a non-capital or non-flak mount is refused
     */
    public WeaponResult<Void> requestFlakBarrage(
            WeaponCommandOrigin origin, ShipHandle ship, ComponentKey weapon,
            ModelVector aimDirectionModel, StationAttackPrincipal principal, long sequence, TickStamp tick) {
        DamageProvenance provenance = Objects.requireNonNull(principal, "principal").provenance();
        return requestFire(origin, ship, weapon, aimDirectionModel, Optional.of(provenance), sequence, tick,
                OwnHullInterlock.ENFORCED, true);
    }

    /**
     * A Barrage with no resolved actor, as {@link #requestFire(WeaponCommandOrigin, ShipHandle,
     * ComponentKey, ModelVector, long, TickStamp)} is to a single shot.
     *
     * @param origin who is asking
     * @param ship the commanding ship
     * @param weapon the cannon
     * @param aimDirectionModel the requested ship-local aim
     * @param sequence the command's sequence
     * @param tick the committing tick
     * @return empty on success, or a named fault
     */
    public WeaponResult<Void> requestFlakBarrage(
            WeaponCommandOrigin origin, ShipHandle ship, ComponentKey weapon,
            ModelVector aimDirectionModel, long sequence, TickStamp tick) {
        return requestFire(origin, ship, weapon, aimDirectionModel, Optional.empty(), sequence, tick,
                OwnHullInterlock.ENFORCED, true);
    }

    /**
     * Issue #716: a flak cannon's line toward its seat's designation, turned in to its arc, so a designated
     * target outside the arc is fired at along the arc's nearest edge rather than refused. A Barrage is turned
     * in to its narrower arc, inside which every one of its three shells stays in the cannon's arc. The arc
     * check in {@code requestFire} then passes by construction, with a tenth of a degree to spare for rounding.
     *
     * @param cannon the flak cannon's record
     * @param line the ship-local line from the cannon toward the designation
     * @param barrage whether it is for a Barrage
     * @return the line to fire along; the line itself when the cannon is not a flak cannon
     */
    public ModelVector flakAimToward(ComponentRecord cannon, ModelVector line, boolean barrage) {
        Objects.requireNonNull(cannon, "cannon");
        Objects.requireNonNull(line, "line");
        if (!(cannon.extension().orElse(null) instanceof WeaponExtension extension)
                || extension.kind() != WeaponKind.FLAK) {
            return line;
        }
        WeaponTuning tuning = tuningFor(cannon, extension);
        long arc = barrage ? barrageArcMilliDegrees(tuning) : tuning.arcToleranceMilliDegrees();
        return FlakAim.clamp(line, cannon.placement().forward(), arc / 1000.0 - 0.1);
    }

    /** The arc a Barrage's centre line must keep inside for its outer shells to stay in the cannon's arc. */
    private static long barrageArcMilliDegrees(WeaponTuning tuning) {
        return tuning.arcToleranceMilliDegrees()
                - Math.round(Math.toDegrees(Math.atan(Math.hypot(1.0, 0.5)
                        * Math.tan(Math.toRadians(FlakTuning.BARRAGE_SPREAD_DEGREES)))) * 1000.0);
    }

    /** @return Barrage shells dropped because their cannon or ship was gone when they came due */
    public long scheduledShellsLost() {
        return scheduledShellsLost;
    }

    /** Installs the authoritative ordinary-world collision adapter before the first tick. */
    public void useWorldBlocks(WorldBlockImpactPort worldBlocks) {
        this.worldBlocks = Objects.requireNonNull(worldBlocks, "worldBlocks");
    }

    /**
     * Subscribes to every resolved shot, for the seat that fired it (ADR-0067). Registration is a
     * composition-root activity and belongs before the first tick.
     *
     * @param observer the subscriber
     */
    public void addShotObserver(WeaponShotObserver observer) {
        shotObservers.add(Objects.requireNonNull(observer, "observer"));
    }

    /** @return how many times a shot observer threw, saturating */
    public long shotObserverFailures() {
        return shotObserverFailures;
    }

    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public void declareDemand(ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        double factor = distribution.distributionOf(ship.ship()).factor(PowerFamily.WEAPONS);
        for (ComponentRecord record : operationalMounts(ship.ship())) {
            WeaponExtension extension = extensionOf(record);
            int demand = (int) Math.round(
                    WeaponPowerHeatMath.demand(extension.state(), tuningFor(record, extension)) * factor);
            if (demand > 0) {
                allocation.reserveTransient(ship, record.key(), demand);
            }
        }
    }

    @CalledIn(TickPhase.P6_SOLVE_SYSTEMS)
    public void solve(ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        Optional<PowerAllocationView> view = allocation.last(ship.ship());
        int damageBudgetRemaining = -1;
        for (ComponentRecord record : operationalMounts(ship.ship())) {
            WeaponExtension extension = extensionOf(record);
            WeaponTuning tuning = tuningFor(record, extension);
            if (damageBudgetRemaining < 0) {
                damageBudgetRemaining = tuning.damageIntentBudgetPerTick();
            }
            int delivered = view.map(PowerAllocationView::attached)
                    .map(attached -> attached.get(record.key()))
                    .map(PowerConsumerShare::served)
                    .orElse(0);
            WeaponTickResult result = WeaponPowerHeatMath.chargeTick(extension.state(), tuning, delivered);
            WeaponExtension nextExtension = extension.withState(result.next());
            if (result.damagingTick() && damageBudgetRemaining > 0) {
                damageBudgetRemaining--;
                applyOverheatDamage(ship.ship(), record, nextExtension, tick);
            } else if (!nextExtension.equals(extension)) {
                // A mount whose charge, heat and cooldown did not move is not rewritten: an idle,
                // charged bank would otherwise publish a component event for every mount every
                // tick (Issue #279: a capital hull carries two hundred of them).
                components.update(
                        record.key(), ship.ship(), record.revision(), record.health(), record.operatingState(),
                        Optional.of(nextExtension), ComponentCause.EXPLICIT_MUTATION, tick);
            }
        }
    }

    /**
     * Validates a fire request against currently-committed weapon state and, if it passes,
     * commits the shot's capacitor/heat/cooldown cost immediately and queues the actual hit
     * resolution for {@link #resolveFire} later this tick.
     *
     * @param origin who is asking; only {@link WeaponCommandOrigin#SERVER} is honored
     * @param ship the commanding ship
     * @param weapon the mount to fire
     * @param aimDirectionModel the requested ship-local aim direction
     * @param sequence the originating command's sequence, carried onto the eventual {@code DamageRequest}
     * @param tick the committing tick
     * @return empty on success, or a named fault
     */
    public WeaponResult<Void> requestFire(
            WeaponCommandOrigin origin, ShipHandle ship, ComponentKey weapon,
            ModelVector aimDirectionModel, long sequence, TickStamp tick) {
        return requestFire(origin, ship, weapon, aimDirectionModel,
                Optional.empty(), sequence, tick, OwnHullInterlock.OFF);
    }

    /**
     * A request with no resolved actor, under an own-hull interlock (Issue #272). A phaser array's
     * request is always at least {@link OwnHullInterlock#ENFORCED}.
     *
     * @param origin who is asking; only {@link WeaponCommandOrigin#SERVER} is honored
     * @param ship the commanding ship
     * @param weapon the mount to fire
     * @param aimDirectionModel the requested ship-local aim direction
     * @param sequence the originating command's sequence
     * @param tick the committing tick
     * @param interlock whether the shot is traced against, and guarded from, its own hull
     * @return empty on success, or a named fault
     */
    public WeaponResult<Void> requestFire(
            WeaponCommandOrigin origin, ShipHandle ship, ComponentKey weapon,
            ModelVector aimDirectionModel, long sequence, TickStamp tick, OwnHullInterlock interlock) {
        return requestFire(origin, ship, weapon, aimDirectionModel, Optional.empty(), sequence, tick, interlock);
    }

    /** Captures an already-resolved server actor with the shot before P7 raycast. */
    public WeaponResult<Void> requestFire(
            WeaponCommandOrigin origin, ShipHandle ship, ComponentKey weapon,
            ModelVector aimDirectionModel, StationAttackPrincipal principal,
            long sequence, TickStamp tick) {
        return requestFire(origin, ship, weapon, aimDirectionModel, principal, sequence, tick,
                OwnHullInterlock.OFF);
    }

    /**
     * Captures an already-resolved server actor with the shot, under an own-hull interlock (Issue
     * #272, ADR-0071). A phaser array's request is always at least {@link OwnHullInterlock#ENFORCED}.
     *
     * @param origin who is asking; only {@link WeaponCommandOrigin#SERVER} is honored
     * @param ship the commanding ship
     * @param weapon the mount to fire
     * @param aimDirectionModel the requested ship-local aim direction
     * @param principal the seat's resolved server actor
     * @param sequence the originating command's sequence
     * @param tick the committing tick
     * @param interlock whether the shot is traced against, and guarded from, its own hull
     * @return empty on success, or a named fault
     */
    public WeaponResult<Void> requestFire(
            WeaponCommandOrigin origin, ShipHandle ship, ComponentKey weapon,
            ModelVector aimDirectionModel, StationAttackPrincipal principal,
            long sequence, TickStamp tick, OwnHullInterlock interlock) {
        DamageProvenance provenance = Objects.requireNonNull(principal, "principal").provenance();
        return requestFire(origin, ship, weapon, aimDirectionModel,
                Optional.of(provenance), sequence, tick, interlock);
    }

    /**
     * Traces one mount's line against its own ship's blocks, out to its reach (Issue #272): the
     * question the own-hull interlock asks before a guarded shot is queued, offered to a caller that
     * plans several shots at once so it is asked once per shot, not twice.
     *
     * @param ship the firing ship
     * @param mount the mount's committed record
     * @param aimDirectionModel the aim, ship-local
     * @return the verdict; {@link OwnHullLine.Verdict#UNREADABLE} when the ship has no frame this tick
     */
    public OwnHullLine.Verdict lineOfFire(ShipHandle ship, ComponentRecord mount, ModelVector aimDirectionModel) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(mount, "mount");
        Objects.requireNonNull(aimDirectionModel, "aimDirectionModel");
        ShipResult<ShipFrame> frame = shipState.frameOf(ship);
        if (!frame.isAvailable() || aimDirectionModel.length() == 0.0) {
            return OwnHullLine.Verdict.UNREADABLE;
        }
        WeaponExtension extension = extensionOf(mount);
        return OwnHullLine.trace(blocks, ship, frame.orElseThrow(), mount.placement().cell().centreInModel(),
                aimDirectionModel, tuningFor(mount, extension).maxRangeCells());
    }

    /** Resolves an automation actor from server-owned state, with no actor in the fire request. */
    public WeaponResult<Void> requestFireAutomation(
            WeaponCommandOrigin origin, ShipHandle ship, ComponentKey weapon,
            ModelVector aimDirectionModel, long sequence, TickStamp tick) {
        if (origin != WeaponCommandOrigin.SERVER) {
            return WeaponResult.unavailable(new WeaponFault(
                    WeaponFaultCode.WEAPON_UNKNOWN, "client origin refused"));
        }
        Optional<DamageProvenance> actor = automationActors.provenanceFor(ship);
        if (actor.isEmpty()) {
            return WeaponResult.unavailable(new WeaponFault(
                    WeaponFaultCode.WEAPON_UNKNOWN, "ATTACKER_UNKNOWN"));
        }
        return requestFire(origin, ship, weapon, aimDirectionModel, actor, sequence, tick, OwnHullInterlock.OFF);
    }

    private WeaponResult<Void> requestFire(
            WeaponCommandOrigin origin, ShipHandle ship, ComponentKey weapon,
            ModelVector aimDirectionModel, Optional<DamageProvenance> provenance,
            long sequence, TickStamp tick, OwnHullInterlock requested) {
        return requestFire(origin, ship, weapon, aimDirectionModel, provenance, sequence, tick, requested, false);
    }

    private WeaponResult<Void> requestFire(
            WeaponCommandOrigin origin, ShipHandle ship, ComponentKey weapon,
            ModelVector aimDirectionModel, Optional<DamageProvenance> provenance,
            long sequence, TickStamp tick, OwnHullInterlock requested, boolean barrage) {
        Objects.requireNonNull(requested, "interlock");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(weapon, "weapon");
        Objects.requireNonNull(aimDirectionModel, "aimDirectionModel");
        Objects.requireNonNull(tick, "tick");
        Objects.requireNonNull(provenance, "provenance");
        if (origin != WeaponCommandOrigin.SERVER) {
            return WeaponResult.unavailable(
                    new WeaponFault(WeaponFaultCode.WEAPON_UNKNOWN, "client origin refused"));
        }
        if (provenance.isPresent() && !provenance.orElseThrow().sourceShip()
                .filter(ship.ship()::equals).isPresent()) {
            return WeaponResult.unavailable(new WeaponFault(
                    WeaponFaultCode.WEAPON_UNKNOWN, "attacker source ship mismatch"));
        }
        Optional<FireGate.Refusal> gated = fireGate.refusal(ship.ship());
        if (gated.isPresent()) {
            return WeaponResult.unavailable(new WeaponFault(gated.orElseThrow() == FireGate.Refusal.CLOAKED
                    ? WeaponFaultCode.CLOAKED : WeaponFaultCode.STEALTH_RECOVERY, weapon.toString()));
        }
        ComponentResult<ComponentRecord> lookup = components.get(weapon, ship.ship());
        if (!lookup.isAvailable()) {
            return WeaponResult.unavailable(new WeaponFault(WeaponFaultCode.WEAPON_UNKNOWN, weapon.toString()));
        }
        ComponentRecord record = lookup.orElseThrow();
        if (record.operatingState() != ComponentOperatingState.OPERATIONAL
                && record.operatingState() != ComponentOperatingState.DEGRADED) {
            return WeaponResult.unavailable(
                    new WeaponFault(WeaponFaultCode.INOPERATIVE, record.operatingState().toString()));
        }
        WeaponExtension extension = extensionOf(record);
        WeaponTuning tuning = tuningFor(record, extension);
        double angleMilliDegrees = angleBetweenMilliDegrees(record.placement().forward(), aimDirectionModel);
        if (angleMilliDegrees > tuning.arcToleranceMilliDegrees()) {
            return WeaponResult.unavailable(new WeaponFault(
                    WeaponFaultCode.OUT_OF_ARC, angleMilliDegrees + "/" + tuning.arcToleranceMilliDegrees()));
        }
        boolean nullstar = extension.kind() == WeaponKind.NULLSTAR;
        if (nullstar && nullstarLaunch.isEmpty()) {
            return WeaponResult.unavailable(new WeaponFault(WeaponFaultCode.WEAPON_UNKNOWN, "NULLSTAR_UNWIRED"));
        }
        boolean flak = extension.kind() == WeaponKind.FLAK;
        if (flak && flakLaunch.isEmpty()) {
            return WeaponResult.unavailable(new WeaponFault(WeaponFaultCode.WEAPON_UNKNOWN, "FLAK_UNWIRED"));
        }
        if (barrage && !(flak && FlakTuning.barrageAllowed(record.grade()))) {
            return WeaponResult.unavailable(new WeaponFault(
                    WeaponFaultCode.WEAPON_UNKNOWN, "BARRAGE_REQUIRES_CAPITAL_FLAK"));
        }
        // The outer Barrage shells fly up to BARRAGE_SPREAD_DEGREES off the commanded aim, so the
        // commanded aim must sit that far inside the arc for every shell to stay within it.
        long barrageArc = barrageArcMilliDegrees(tuning);
        if (barrage && angleMilliDegrees > barrageArc) {
            return WeaponResult.unavailable(new WeaponFault(
                    WeaponFaultCode.OUT_OF_ARC, angleMilliDegrees + "/" + barrageArc + " (barrage)"));
        }
        // Issue #716: a Barrage is refused or paid for by the same arithmetic one shot is, at three
        // shots' energy, four shots' heat and a longer cooldown.
        WeaponResult<WeaponState> fired = WeaponPowerHeatMath.fire(
                extension.state(), barrage ? FlakTuning.barrage(tuning) : tuning);
        if (!fired.isAvailable()) {
            return WeaponResult.unavailable(fired.fault().orElseThrow());
        }
        // ADR-0151: one Nullstar in flight per launcher, and never one locked onto its own hull.
        Optional<TargetRef> lock = Optional.empty();
        if (nullstar) {
            NullstarLaunch launch = nullstarLaunch.orElseThrow();
            if (launch.inFlight(ship.ship(), weapon)) {
                return WeaponResult.unavailable(new WeaponFault(WeaponFaultCode.ON_COOLDOWN, "NULLSTAR_IN_FLIGHT"));
            }
            lock = launch.lockFor(ship.ship());
            if (lock.filter(target -> target.ship().equals(ship.ship())).isPresent()) {
                return WeaponResult.unavailable(new WeaponFault(WeaponFaultCode.OWN_HULL_IN_LINE, "SELF_LOCK"));
            }
        }
        // Issue #272: a phaser array is always interlocked, whatever the caller asked for; a turret
        // or spinal mount only when the caller asks (a bank fire). Traced last, after every cheaper
        // refusal, so a cooling mount is never traced at all.
        // A Nullstar is interlocked the same way: its round must leave through open space.
        // Issue #716: so is a flak shell, which would otherwise burst against her own plating.
        OwnHullInterlock interlock = (extension.kind() == WeaponKind.PHASER_ARRAY || nullstar || flak)
                && requested == OwnHullInterlock.OFF
                ? OwnHullInterlock.ENFORCED
                : requested;
        if (interlock == OwnHullInterlock.ENFORCED) {
            OwnHullLine.Verdict line = lineOfFire(ship, record, aimDirectionModel);
            if (!line.clear()) {
                return WeaponResult.unavailable(new WeaponFault(WeaponFaultCode.OWN_HULL_IN_LINE, line.name()));
            }
        }
        components.update(
                record.key(), ship.ship(), record.revision(), record.health(), record.operatingState(),
                Optional.of(extension.withState(fired.orElseThrow())), ComponentCause.EXPLICIT_MUTATION, tick);
        pendingFires.computeIfAbsent(ship.ship(), ignored -> new ArrayList<>())
                .add(new PendingFire(ship, weapon, aimDirectionModel, tuning.maxRangeCells(),
                        extension.frequencyDeciGhz(), tuning.shotEnergyCost(), sequence,
                        provenance, interlock.guarded(), lock, barrage));
        fireGate.fired(ship.ship(), weapon);
        return WeaponResult.available(null);
    }

    /**
     * Resolves this ship's fire requests queued by {@link #requestFire} earlier this tick: casts
     * each ray against the current frames and, on a hit, submits a {@code DamageRequest} against
     * whichever ship the ray struck.
     *
     * <p><b>Issue #226: every hull on the path, not only the shooter's.</b> The ray is walked twice.
     * First along the firing ship's own cells with {@link WeaponRaycast}, which starts outside the
     * firing mount, so the shooter's own hull still occludes its own shot. Then the world segment
     * from the mount to wherever that walk stopped — the first own-hull cell, or the shot's maximum
     * range — is swept against every other ship whose claim it crosses, with the same {@link
     * ShipSegmentSweep} the torpedo's contact fuse uses. A foreign cell met on that segment is
     * nearer than anything the first walk found by construction, so it is the hit. The two walks
     * never mix spaces: the first is ship-local to the shooter, the second crosses frames only
     * through each ship's own {@link ShipFrame#toModel}/{@link ShipFrame#toWorld}.
     *
     * <p>A foreign hit is submitted against the struck ship, with that ship's bound frame version
     * and a sequence minted against it, anchored at the struck cell's centre for the reason {@link
     * ShipSegmentSweep} gives; its shields classify it exactly as they would a torpedo's. A struck
     * ship with no frame bound this tick still stops the ray — it is physically there — but nothing
     * is submitted, mirroring the projectile fuse's identical early exit.
     *
     * @param ship the ship to resolve
     * @param tick the resolving tick
     * @return the submission outcome for each fire request that reached a solid cell, in queue order
     */
    @CalledIn(TickPhase.P7_RESOLVE_INTERACTIONS)
    public List<DamageResult<QueuedDamage>> resolveFire(ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        launchDueShells(ship, tick);
        List<PendingFire> queued = pendingFires.remove(ship.ship());
        if (queued == null || queued.isEmpty()) {
            return List.of();
        }
        ShipResult<ShipFrame> frameResult = shipState.frameOf(ship);
        if (!frameResult.isAvailable()) {
            queued.forEach(fire -> notifyLost(ship, fire, tick));
            return List.of();
        }
        ShipFrame frame = frameResult.orElseThrow();
        Optional<Long> frameVersion = damage.boundFrameVersion(ship);
        if (frameVersion.isEmpty()) {
            queued.forEach(fire -> notifyLost(ship, fire, tick));
            return List.of();
        }
        List<DamageResult<QueuedDamage>> submitted = new ArrayList<>();
        for (PendingFire fire : queued) {
            if (!fire.source().equals(ship)) {
                continue;
            }
            ComponentResult<ComponentRecord> lookup = components.get(fire.weapon(), ship.ship());
            if (!lookup.isAvailable()) {
                notifyLost(ship, fire, tick);
                continue;
            }
            ComponentRecord record = lookup.orElseThrow();
            if (record.operatingState() != ComponentOperatingState.OPERATIONAL
                    && record.operatingState() != ComponentOperatingState.DEGRADED) {
                // The mount that queued this shot in P3 was destroyed or went inoperative before
                // P7 — most commonly this tick's own P6 overheat self-damage. The resource cost
                // was already spent when the shot was queued; it is not refunded here.
                notifyLost(ship, fire, tick);
                continue;
            }
            WeaponExtension extension = extensionOf(record);
            if (extension.kind() == WeaponKind.FLAK) {
                // No instant ray: the shot energy paid at request time rides a physical shell.
                launchFlak(ship, frame, record, fire, tick);
                continue;
            }
            if (extension.kind() == WeaponKind.NULLSTAR) {
                // No instant ray: the shot EU paid at request time rides the round, and its
                // contact hands it to the Nullstar detonation (ProjectileSystem's contact hook).
                if (nullstarLaunch.isEmpty()) {
                    notifyLost(ship, fire, tick);
                    continue;
                }
                var admitted = nullstarLaunch.orElseThrow().launch(
                        ship.ship(), fire.weapon(), record.grade(), frame.dimension(),
                        record.placement().toWorld(frame), frame.toWorld(fire.aimDirectionModel()),
                        fire.lock(), fire.sequence(), fire.provenance(), tick);
                if (admitted.isAvailable()) {
                    notifyProjectileLaunched(admitted.orElseThrow());
                } else {
                    // The resource cost was paid, but no round exists. Resolve the command now
                    // through the existing lost-shot policy instead of leaving it to time out.
                    notifyLost(ship, fire, tick);
                }
                continue;
            }
            ModelPoint originModel = record.placement().cell().centreInModel();
            // The own-hull walk and the sweep of every other ship end at the same metre, so an
            // oblique shot cannot stop looking for its own hull before it stops looking for others.
            WeaponRaycast.Trace own = WeaponRaycast.trace(
                    blocks, ship, frame, originModel, fire.aimDirectionModel(), fire.maxRangeCells());
            Optional<WeaponRaycast.Hit> ownHit = own.hit();
            ModelPoint ownEndpointModel = ownHit.map(WeaponRaycast.Hit::localImpact)
                    .orElseGet(() -> missEndpoint(originModel, fire.aimDirectionModel(), fire.maxRangeCells()));
            WorldPoint pathFrom = frame.toWorld(originModel);
            WorldPoint pathTo = frame.toWorld(ownEndpointModel);
            // Damage needs the own-hull point slightly inside its first solid cell. That nudge
            // extends the shared sweep past the true boundary, so compare other contacts with
            // the boundary distance rather than the nudged endpoint.
            double ownBoundaryEntry = ownHit.map(hit ->
                    hit.boundaryDistanceMetres() * frame.scale() / pathFrom.distanceTo(pathTo))
                    .orElse(Double.POSITIVE_INFINITY);
            // A cell of the firing ship that could not be read is not a clear path out of it: the
            // shot is a miss, exactly as it was before other ships could be struck at all.
            Optional<ShipSegmentSweep.Contact> foreign = own.readable()
                    ? ShipSegmentSweep.firstContact(
                            locator, shipState, blocks, frame.dimension(),
                            pathFrom, pathTo,
                            candidate -> !candidate.equals(ship.ship()))
                            .filter(contact -> contact.entry() < ownBoundaryEntry)
                    : Optional.empty();

            // A charged shield face a shot crosses before it reaches any block is where the shot
            // meets that ship: the field absorbs first, and whatever it cannot hold walks on from
            // there into the hull. Without this a beam down a crater an earlier shot cut met no
            // block, and a charged face let it through untouched. A face that is down stops
            // nothing, so the shot goes on to whatever block its line really meets — which may be
            // another ship beyond a clear line through this one — exactly as it did before.
            Optional<ShipSegmentSweep.FieldContact> field = own.readable()
                    ? ShipSegmentSweep.firstField(locator, shipState, fields, frame.dimension(), pathFrom, pathTo,
                            candidate -> !candidate.equals(ship.ship()))
                            .filter(contact -> contact.entry() < ownBoundaryEntry)
                            .filter(contact -> foreign.map(block -> contact.entry() <= block.entry()).orElse(true))
                    : Optional.empty();

            Optional<WorldBlockImpactPort.Hit> world = own.readable()
                    ? worldBlocks.firstHit(frame.dimension(), pathFrom, pathTo)
                    : Optional.empty();
            boolean worldFirst = world.isPresent()
                    && world.orElseThrow().entry() < ownBoundaryEntry
                    && field.map(contact -> world.orElseThrow().entry() < contact.entry()).orElse(true)
                    && foreign.map(contact -> world.orElseThrow().entry() < contact.entry()).orElse(true);
            Optional<WorldPoint> muzzle = Optional.of(pathFrom);
            Optional<dev.voidcraft.model.space.WorldVector> axis =
                    Optional.of(frame.toWorld(record.placement().forward()));
            if (!worldFirst && field.isEmpty() && foreign.isEmpty() && ownHit.isPresent() && fire.interlocked()) {
                // Issue #272's guard: an interlocked shot whose line meets its own hull first strikes
                // nothing. Its queue-time trace was clear, so only a block placed between then and
                // now can land here; it was paid for, and it is reported refused, not fired.
                notifyShot(new WeaponShotObserver.Shot(
                        ship.ship(), fire.weapon(), fire.sequence(), fire.provenance(),
                        WeaponShotObserver.End.INTERLOCKED, Optional.empty(), Optional.empty(),
                        Optional.of(frame.toWorld(originModel)),
                        Optional.of(frame.toWorld(record.placement().forward())), fire.maxRangeCells(), tick));
                continue;
            }
            // ADR-0149: every living body on the line before whatever stops the shot (a field, a hull, a block)
            // takes its share of the energy first, in path order, and only what they do not stop goes on. A body
            // stops at most what would kill it, so a beam kills an exposed crewman and still strikes the hull behind
            // him with the rest.
            double stopEntry = worldFirst ? world.orElseThrow().entry()
                    : field.isPresent() ? field.orElseThrow().entry()
                    : foreign.isPresent() ? foreign.orElseThrow().entry()
                    : ownHit.isPresent() ? ownBoundaryEntry : Double.POSITIVE_INFINITY;
            int energy = fire.shotEnergyCost();
            if (own.readable()) {
                BodyInterception.Result bodies = interceptBodies(
                        frame.dimension(), pathFrom, pathTo, energy, stopEntry, fire.provenance());
                energy = bodies.remaining();
                if (bodies.stopped()) {
                    notifyFire(new WeaponFireEvent(
                            ship.ship(), fire.weapon(), extension.kind(), originModel,
                            lerp(originModel, ownEndpointModel, bodies.stoppedAt()), true, tick, fire.sequence()));
                    notifyShot(new WeaponShotObserver.Shot(
                            ship.ship(), fire.weapon(), fire.sequence(), fire.provenance(),
                            WeaponShotObserver.End.PERSONNEL, Optional.empty(), Optional.empty(), muzzle, axis,
                            fire.maxRangeCells(), tick));
                    continue;
                }
            }
            if (worldFirst) {
                WorldBlockImpactPort.Hit hit = world.orElseThrow();
                // Terrain has no persistent integrity. One packet either defeats a fresh material
                // profile or stops here; the adapter rechecks breakability and world protection.
                if (hit.breakable() && hit.blockType().isPresent()
                        && PenetrationMath.strike(
                                energy, worldMaterials.profileOf(hit.blockType().orElseThrow()))
                                .destroyed()) {
                    worldBlocks.breakBlock(frame.dimension(), hit, fire.provenance());
                }
                notifyFire(new WeaponFireEvent(
                        ship.ship(), fire.weapon(), extension.kind(), originModel, frame.toModel(hit.point()),
                        true, tick, fire.sequence()));
                notifyShot(new WeaponShotObserver.Shot(
                        ship.ship(), fire.weapon(), fire.sequence(), fire.provenance(),
                        WeaponShotObserver.End.WORLD_BLOCK, Optional.empty(), Optional.empty(),
                        Optional.of(pathFrom), Optional.of(frame.toWorld(record.placement().forward())),
                        fire.maxRangeCells(), tick));
                continue;
            }

            Optional<Strike> strike;
            ModelPoint endpointModel;
            WeaponShotObserver.End end;
            if (field.isPresent()) {
                end = WeaponShotObserver.End.FOREIGN_FIELD;
                ShipSegmentSweep.FieldContact contact = field.orElseThrow();
                strike = Optional.of(new Strike(contact.ship(), damage.boundFrameVersion(contact.ship()),
                        contact.strikePoint(pathFrom, pathTo)));
                // The beam is drawn to the field it stopped at.
                endpointModel = lerp(originModel, ownEndpointModel, contact.entry());
            } else if (foreign.isPresent()) {
                end = WeaponShotObserver.End.FOREIGN_HULL;
                ShipSegmentSweep.Contact contact = foreign.orElseThrow();
                strike = Optional.of(new Strike(
                        contact.ship(), damage.boundFrameVersion(contact.ship()), contact.point()));
                // The tracer, which is drawn in the shooter's own space, ends where the ray crossed
                // the struck cell's face rather than at the centre the request is anchored to. The
                // swept segment is the shooter's own segment carried rigidly into world space, so
                // its parameter means the same thing here.
                endpointModel = lerp(originModel, ownEndpointModel, contact.entry());
            } else {
                end = ownHit.isPresent() ? WeaponShotObserver.End.OWN_HULL : WeaponShotObserver.End.MISS;
                strike = ownHit.map(hit -> new Strike(ship, frameVersion, hit.worldImpact()));
                endpointModel = ownEndpointModel;
            }
            notifyFire(new WeaponFireEvent(
                    ship.ship(), fire.weapon(), extension.kind(), originModel, endpointModel,
                    strike.isPresent(), tick, fire.sequence()));
            if (strike.isEmpty() || strike.orElseThrow().frameVersion().isEmpty()) {
                notifyShot(new WeaponShotObserver.Shot(
                        ship.ship(), fire.weapon(), fire.sequence(), fire.provenance(), end,
                        strike.map(value -> value.ship().ship()), Optional.empty(), muzzle, axis,
                        fire.maxRangeCells(), tick));
                continue;
            }
            Strike resolved = strike.orElseThrow();
            DamageRequest request = new DamageRequest(
                    resolved.ship(), resolved.frameVersion().orElseThrow(), resolved.worldImpact(),
                    pathFrom,
                    Optional.of(frame.toWorld(fire.aimDirectionModel())),
                    energy, fire.frequencyDeciGhz(), DamageKind.RAY, DamageIngress.PRIMARY,
                    0, fire.maxRangeCells(), "weapon:" + fire.weapon(),
                    // Minted against the struck ship rather than the fire command's sequence; see
                    // DamageState.mintRequestSequence.
                    damage.mintRequestSequence(resolved.ship()),
                    fire.provenance())
                    // What struck, for the shield's presentation only (ADR-0063, 2026-12-28).
                    .withShieldSource(ShieldHitSource.of(extension.kind()));
            // Hull-only simulations have no personnel sweep and use the original cell anchor.
            // When the adapter is installed, every ray continues along its physical line,
            // including misses and shots whose only candidate is screened by a bulkhead.
            if (entities != EntityImpactPort.none()) {
                request = request.withRayEntry(frame.toWorld(endpointModel));
            }
            DamageResult<QueuedDamage> result = damage.submit(DamageOrigin.SERVER, request);
            submitted.add(result);
            notifyShot(new WeaponShotObserver.Shot(
                    ship.ship(), fire.weapon(), fire.sequence(), fire.provenance(), end,
                    Optional.of(resolved.ship().ship()), Optional.of(result), muzzle, axis,
                    fire.maxRangeCells(), tick));
        }
        return submitted;
    }

    /**
     * Shares a shot's energy with the living bodies on its line before {@code cutoff} and applies each share
     * (ADR-0149). A port that throws is counted and treated as finding no one, so a broken adapter can never stop a
     * ship's fire.
     */
    private BodyInterception.Result interceptBodies(dev.voidcraft.model.space.DimensionKey dimension,
            WorldPoint from, WorldPoint to, int energy, double cutoff, Optional<DamageProvenance> provenance) {
        BodyInterception.Result none = new BodyInterception.Result(List.of(), energy, Double.NaN);
        List<EntityImpactPort.BodyHit> hits;
        try {
            hits = entities.bodiesOn(dimension, from, to, PersonnelEffect.LETHAL, Optional.empty(), provenance);
        } catch (RuntimeException failed) {
            recordEntityFailure();
            return none;
        }
        if (hits.isEmpty()) {
            return none;
        }
        return BodyInterception.distribute(energy, hits.stream().map(EntityImpactPort.BodyHit::body).toList(),
                cutoff, share -> {
                    try {
                        boolean paid = entities.commit(dimension, share, PersonnelEffect.LETHAL, from,
                                provenance, true, false);
                        return paid;
                    } catch (RuntimeException failed) {
                        recordEntityFailure();
                        return false;
                    }
                });
    }

    private void recordEntityFailure() {
        if (entityFailures < Long.MAX_VALUE) {
            entityFailures++;
        }
    }

    /** @return how many times the entity port threw, saturating */
    public long entityFailures() {
        return entityFailures;
    }

    private void notifyLost(ShipHandle ship, PendingFire fire, TickStamp tick) {
        notifyShot(new WeaponShotObserver.Shot(
                ship.ship(), fire.weapon(), fire.sequence(), fire.provenance(), WeaponShotObserver.End.LOST,
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), fire.maxRangeCells(), tick));
    }

    private void notifyShot(WeaponShotObserver.Shot shot) {
        for (WeaponShotObserver observer : shotObservers) {
            try {
                observer.onShotResolved(shot);
            } catch (RuntimeException failed) {
                if (shotObserverFailures < Long.MAX_VALUE) {
                    shotObserverFailures++;
                }
            }
        }
    }

    private void notifyProjectileLaunched(dev.voidcraft.model.projectile.ProjectileState round) {
        for (WeaponShotObserver observer : shotObservers) {
            try {
                observer.onProjectileLaunched(round);
            } catch (RuntimeException failed) {
                if (shotObserverFailures < Long.MAX_VALUE) {
                    shotObserverFailures++;
                }
            }
        }
    }

    private static ModelPoint lerp(ModelPoint from, ModelPoint to, double fraction) {
        return new ModelPoint(
                from.x() + (to.x() - from.x()) * fraction,
                from.y() + (to.y() - from.y()) * fraction,
                from.z() + (to.z() - from.z()) * fraction);
    }

    private static ModelPoint missEndpoint(ModelPoint origin, ModelVector direction, int maxRangeCells) {
        ModelVector normalized = direction.scaled(1.0 / direction.length());
        return origin.plus(normalized.scaled(maxRangeCells));
    }

    private void notifyFire(WeaponFireEvent event) {
        hook.ifPresent(active -> {
            try {
                active.onWeaponFire(event);
            } catch (RuntimeException failed) {
                recordHookFailure();
            }
        });
    }

    private void recordHookFailure() {
        if (fireHookFailures < Long.MAX_VALUE) {
            fireHookFailures++;
        }
    }

    private void applyOverheatDamage(
            ShipKey ship, ComponentRecord record, WeaponExtension nextExtension, TickStamp tick) {
        ComponentHealth before = record.health();
        int nextCurrent = Math.max(0, before.current() - 1);
        ComponentHealth nextHealth = before.withCurrent(nextCurrent);
        ComponentOperatingState nextState = nextHealth.isIntact()
                ? ComponentOperatingState.DEGRADED
                : ComponentOperatingState.DESTROYED;
        components.update(
                record.key(), ship, record.revision(), nextHealth, nextState,
                Optional.of(nextExtension), ComponentCause.DAMAGE, tick);
    }

    private List<ComponentRecord> operationalMounts(ShipKey ship) {
        List<ComponentRecord> mounts = new ArrayList<>();
        for (ComponentRecord record : components.byCapability(ship, WeaponTypes.WEAPON_MOUNT)) {
            if (record.operatingState() == ComponentOperatingState.OPERATIONAL
                    || record.operatingState() == ComponentOperatingState.DEGRADED) {
                mounts.add(record);
            }
        }
        return mounts;
    }

    private static WeaponExtension extensionOf(ComponentRecord record) {
        return (WeaponExtension) record.extension().orElseThrow(
                () -> new IllegalStateException("weapon mount " + record.key() + " has no extension"));
    }

    /**
     * The tuning one mount runs: its kind's, in its class (Issue #271). A standard mount gets
     * exactly {@link WeaponTuning#forKind(dev.voidcraft.model.weapon.WeaponKind)}.
     */
    /**
     * Launches one committed flak shot (Issue #716): the single shell, or a Barrage's first shell with
     * the other two scheduled. The fuse is set once, from the centre shell's line of fire, and the
     * outer shells' headings and fuses are offset from it in the ship's own frame.
     */
    private void launchFlak(ShipHandle ship, ShipFrame frame, ComponentRecord record, PendingFire fire,
            TickStamp tick) {
        if (flakLaunch.isEmpty()) {
            return;
        }
        FlakLaunch launch = flakLaunch.orElseThrow();
        ModelVector aim = unitModel(fire.aimDirectionModel());
        WorldPoint centre = record.placement().toWorld(frame);
        WorldVector heading = unitWorld(frame.toWorld(aim));
        WorldPoint muzzle = FlakLaunch.muzzle(record.grade(), centre, heading);
        int fuse = launch.fuseFor(ship.ship(), record.grade(), frame.dimension(), muzzle, heading);
        if (!fire.barrage()) {
            launch.launch(ship.ship(), fire.weapon(), record.grade(), frame.dimension(), muzzle, heading, fuse,
                    0, false, fire.sequence(), fire.provenance(), tick);
            return;
        }
        for (FlakTuning.BarrageShell shell : FlakTuning.of(record.grade()).barrageShells(aim, fuse)) {
            if (shell.delayTicks() == 0) {
                WorldVector shellHeading = unitWorld(frame.toWorld(shell.heading()));
                launch.launch(ship.ship(), fire.weapon(), record.grade(), frame.dimension(),
                        FlakLaunch.muzzle(record.grade(), centre, shellHeading), shellHeading, shell.fuseMetres(),
                        shell.index(), true, fire.sequence(), fire.provenance(), tick);
            } else {
                scheduledShells.add(new ScheduledShell(ship.ship(), fire.weapon(), record.grade(), shell.heading(),
                        shell.fuseMetres(), tick.tick() + shell.delayTicks(), shell.index(), fire.sequence(),
                        fire.provenance()));
            }
        }
    }

    /**
     * Launches this ship's Barrage shells that have come due, from the barrel's position and heading
     * in the ship's frame <em>this</em> tick. A shell whose cannon has since been destroyed or gone
     * inoperative is lost, its energy unrefunded, exactly as a queued shot is.
     */
    private void launchDueShells(ShipHandle ship, TickStamp tick) {
        if (scheduledShells.isEmpty() || flakLaunch.isEmpty()) {
            return;
        }
        ShipResult<ShipFrame> frameResult = null;
        for (java.util.Iterator<ScheduledShell> it = scheduledShells.iterator(); it.hasNext(); ) {
            ScheduledShell shell = it.next();
            if (tick.tick() - shell.dueTick() > STALE_SHELL_TICKS) {
                // Its ship left the world (no P7 resolves it any more): drop it rather than keep it.
                it.remove();
                if (scheduledShellsLost < Long.MAX_VALUE) {
                    scheduledShellsLost++;
                }
                continue;
            }
            if (!shell.ship().equals(ship.ship()) || shell.dueTick() > tick.tick()) {
                continue;
            }
            it.remove();
            if (frameResult == null) {
                frameResult = shipState.frameOf(ship);
            }
            ComponentResult<ComponentRecord> lookup = components.get(shell.weapon(), ship.ship());
            if (!frameResult.isAvailable() || !lookup.isAvailable()
                    || (lookup.orElseThrow().operatingState() != ComponentOperatingState.OPERATIONAL
                    && lookup.orElseThrow().operatingState() != ComponentOperatingState.DEGRADED)) {
                if (scheduledShellsLost < Long.MAX_VALUE) {
                    scheduledShellsLost++;
                }
                continue;
            }
            ShipFrame frame = frameResult.orElseThrow();
            ComponentRecord record = lookup.orElseThrow();
            WorldVector heading = unitWorld(frame.toWorld(shell.aimModel()));
            WorldPoint muzzle = FlakLaunch.muzzle(shell.grade(), record.placement().toWorld(frame), heading);
            flakLaunch.orElseThrow().launch(ship.ship(), shell.weapon(), shell.grade(), frame.dimension(), muzzle,
                    heading, shell.fuseMetres(), shell.index(), true, shell.sequence(), shell.provenance(), tick);
        }
    }

    private static ModelVector unitModel(ModelVector vector) {
        double length = vector.length();
        return length > 0.0 ? vector.scaled(1.0 / length) : vector;
    }

    private static WorldVector unitWorld(WorldVector vector) {
        double length = vector.length();
        return length > 0.0 ? vector.scaled(1.0 / length) : vector;
    }

    private static WeaponTuning tuningFor(ComponentRecord record, WeaponExtension extension) {
        return WeaponTuning.forKind(extension.kind(), record.grade());
    }

    private static double angleBetweenMilliDegrees(ModelVector a, ModelVector b) {
        double cos = a.dot(b) / (a.length() * b.length());
        double clamped = Math.max(-1.0, Math.min(1.0, cos));
        return Math.toDegrees(Math.acos(clamped)) * 1000.0;
    }

    /** The ship a shot struck, the frame version its request binds to, and the world impact. */
    private record Strike(ShipHandle ship, Optional<Long> frameVersion, WorldPoint worldImpact) {
    }

    private record PendingFire(
            ShipHandle source, ComponentKey weapon, ModelVector aimDirectionModel, int maxRangeCells,
            int frequencyDeciGhz, int shotEnergyCost, long sequence,
            Optional<DamageProvenance> provenance, boolean interlocked, Optional<TargetRef> lock,
            boolean barrage) {
    }

    /** A paid-for Barrage shell waiting for its stagger tick (Issue #716). */
    private record ScheduledShell(
            ShipKey ship, ComponentKey weapon, ComponentGrade grade, ModelVector aimModel, int fuseMetres,
            long dueTick, int index, long sequence, Optional<DamageProvenance> provenance) {
    }
}
