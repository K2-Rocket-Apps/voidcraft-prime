package dev.voidcraft.domain.pointdefense;

import dev.voidcraft.domain.ewar.InterferenceIndex;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.projectile.ProjectileEffectHook;
import dev.voidcraft.domain.projectile.ProjectileInterceptEvent;
import dev.voidcraft.domain.projectile.ProjectileRegistry;
import dev.voidcraft.domain.projectile.ProjectileRegistryResult;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.pointdefense.InterceptOutcome;
import dev.voidcraft.model.pointdefense.PointDefenseEngagementMath;
import dev.voidcraft.model.pointdefense.PointDefenseExtension;
import dev.voidcraft.model.pointdefense.PointDefenseFault;
import dev.voidcraft.model.pointdefense.PointDefenseFaultCode;
import dev.voidcraft.model.pointdefense.PointDefenseMode;
import dev.voidcraft.model.pointdefense.PointDefenseModeCounts;
import dev.voidcraft.model.pointdefense.PointDefenseResult;
import dev.voidcraft.model.pointdefense.PointDefenseState;
import dev.voidcraft.model.pointdefense.PointDefenseTuning;
import dev.voidcraft.model.pointdefense.ProjectileThreatView;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.projectile.ProjectileState;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Authoritative Issue #26 point-defense behavior: P3 declares each non-OFF mount's per-engagement
 * power demand as a same-tick transient reservation, P6 passively advances heat/cooldown, and
 * {@link #engage} — called once this tick's projectile motion has settled — autonomously selects
 * and fires on the nearest qualifying threat for every {@code AUTO}-mode mount.
 *
 * <p>Unlike {@code WeaponSystem}/{@code LauncherSystem}, firing has no P3-request/P7-resolve split:
 * an {@code AUTO} mount's target selection and engagement are both decided by {@link #engage}
 * itself, once per tick, not commanded by a player. {@link #setMode} is the only player-facing
 * command this class exposes, and it only ever changes a mount's mode; it never fires anything.
 *
 * <p><b>Power gating differs from {@code WeaponSystem}/{@code LauncherSystem} by design:</b>
 * {@link PointDefenseState} carries no capacitor-equivalent field, so {@link #solve} never reads
 * delivered power at all — there is nothing for it to charge. Instead {@link #engage} reads this
 * tick's delivered share fresh, at the moment a mount actually tries to fire, and declines to
 * engage without spending anything if delivery falls short of {@link
 * PointDefenseTuning#engagementPowerWatts()}. For this reason {@link
 * dev.voidcraft.domain.power.PowerAllocationSystem} was extended to recognize {@link
 * PointDefenseTypes#MOUNT} as an attached load exactly the way it already recognizes weapon mounts
 * and shield emitters — without that, this class's power gate could never observe a nonzero
 * delivery in practice and every engagement would be permanently power-starved.
 */
@CalledOn(ThreadRole.GAME)
public final class PointDefenseSystem {

    /**
     * The most threats a single mount will consider in one tick. Small and bounded, consistent with
     * the "bounded, refuse-don't-truncate" discipline {@link ProjectileRegistry#nearWorldPoint} is
     * built around; a mount does not need to reason about more incoming threats than this to decide
     * what to shoot at next.
     */
    private static final int MAX_THREAT_CANDIDATES = 8;

    /**
     * The one point-defense mount type has no per-kind switch; since Issue #271 it has a per-class
     * one, {@link PointDefenseTuning#forGrade}, looked up from each mount's own record so a light,
     * standard and capital mount on one hull each run their own numbers.
     */
    private static PointDefenseTuning tuningOf(ComponentRecord record) {
        return PointDefenseTuning.forGrade(record.grade());
    }

    private final ComponentRegistry components;
    private dev.voidcraft.domain.weapon.FireGate fireGate = dev.voidcraft.domain.weapon.FireGate.OPEN;
    private final PowerAllocationSystem allocation;
    private final ProjectileRegistry projectiles;
    private final ShipStatePort shipState;
    private Optional<ProjectileEffectHook> effectHook = Optional.empty();
    private Optional<PointDefenseFireHook> fireHook = Optional.empty();
    private InterferenceIndex interference = InterferenceIndex.NONE;
    private long effectHookFailures;
    private long fireHookFailures;

    public PointDefenseSystem(
            ComponentRegistry components,
            PowerAllocationSystem allocation,
            ProjectileRegistry projectiles,
            ShipStatePort shipState) {
        this.components = Objects.requireNonNull(components, "components");
        this.allocation = Objects.requireNonNull(allocation, "allocation");
        this.projectiles = Objects.requireNonNull(projectiles, "projectiles");
        this.shipState = Objects.requireNonNull(shipState, "shipState");
    }

    /**
     * Registers the one presentation hook told about every committed intercept this system
     * produces. Setter-style, not a constructor parameter, for the same reason
     * {@code LauncherSystem}'s own {@code addEffectHook} is: it keeps this already-reviewed
     * constructor and every existing {@code PointDefenseSystemTest} call site unchanged.
     *
     * @param hook the hook to notify from now on; replaces any previously registered hook
     */
    public void addEffectHook(ProjectileEffectHook hook) {
        this.effectHook = Optional.of(Objects.requireNonNull(hook, "hook"));
    }

    /** How many times a registered hook threw and was swallowed. */
    public long effectHookFailures() {
        return effectHookFailures;
    }

    /**
     * Registers the one presentation hook told about every tick in which a ship's mounts fired.
     *
     * <p>Separate from {@link #addEffectHook}: that one hears about a round being stopped, this one
     * about a mount firing, and a miss is the second without the first. Setter-style for the same
     * reason {@link #addEffectHook} is.
     *
     * @param hook the hook to notify from now on; replaces any previously registered hook
     */
    public void addFireHook(PointDefenseFireHook hook) {
        this.fireHook = Optional.of(Objects.requireNonNull(hook, "hook"));
    }

    /** How many times a registered fire hook threw and was swallowed. */
    public long fireHookFailures() {
        return fireHookFailures;
    }

    /**
     * Installs ADR-0148's fire gate: a cloaked or settling ship's point defense does not fire.
     *
     * @param gate the gate
     */
    public void useFireGate(dev.voidcraft.domain.weapon.FireGate gate) {
        this.fireGate = Objects.requireNonNull(gate, "gate");
    }

    /**
     * Supplies the electronic-warfare field this ship's mounts are degraded by.
     *
     * <p>Setter-style rather than a constructor parameter, for the same reason
     * {@link #addEffectHook} is: it leaves this system's already-reviewed constructor and every
     * existing call site unchanged, and a server with no emitters anywhere never calls it.
     *
     * @param index the field, {@link InterferenceIndex#NONE} for a server with no emitters
     */
    public void useInterference(InterferenceIndex index) {
        this.interference = Objects.requireNonNull(index, "index");
    }

    /**
     * How well this hull's own sensors are resolving the rounds coming at it.
     *
     * <p>The clean-signal fraction of the defending ship's suite: full on a ship nobody is jamming,
     * and worse on one that is. It is deliberately not a per-contact lock — see the note at the
     * engagement call site — and deliberately not a function of anything belonging to the ship that
     * fired the round, which this system has no way to read.
     *
     * @param ship the defending hull
     * @param tick the current tick
     * @return the quality the intercept roll is scaled by
     */
    private LockQuality trackQuality(ShipKey ship, TickStamp tick) {
        int jamming = interference.againstSuite(ship, tick);
        return new LockQuality(Math.max(0, Math.min(1000, 1000 - jamming)));
    }

    /**
     * Declares this tick's power demand for every non-{@code OFF} mount.
     *
     * <p><b>Design choice:</b> an {@code OFF} mount declares zero demand regardless of its
     * heat/cooldown state — it is not trying to do anything this tick, so it should not compete for
     * power. A {@code MANUAL} mount still declares demand: this plan specifies no manual-fire
     * command, so the simplest behavior that stays consistent with a future one is to reserve the
     * same demand {@code AUTO} does, since a manual mount could in principle still be ordered to
     * fire this tick.
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public void declareDemand(ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        for (ComponentRecord record : operationalMounts(ship.ship())) {
            if (extensionOf(record).state().mode() == PointDefenseMode.OFF) {
                continue;
            }
            allocation.reserveTransient(ship, record.key(), tuningOf(record).engagementPowerWatts());
        }
    }

    /**
     * Passively advances every operational/degraded mount's heat/cooldown.
     *
     * <p>Unlike {@code WeaponSystem.solve}, this never reads delivered power: see the class-level
     * note on why {@link #engage} is where power is actually checked, per engagement.
     *
     * <p>Unlike {@code WeaponSystem.solve}, this never applies self-damage for a sustained overheat,
     * for exactly the reason {@code LauncherSystem.solve} documents: {@link PointDefenseTuning} has
     * no {@code damageIntentBudgetPerTick()}-equivalent field to budget it with. Heat at or above
     * {@code damagingHeat} is therefore a pure thermal-alarm signal today; it still blocks new
     * engagements via {@link #engage}.
     *
     * <p>Runs for every operational/degraded mount regardless of mode: heat dissipates whether or
     * not a mount is currently switched off, exactly as a real weapon system would keep cooling.
     */
    @CalledIn(TickPhase.P6_SOLVE_SYSTEMS)
    public void solve(ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        for (ComponentRecord record : operationalMounts(ship.ship())) {
            PointDefenseExtension extension = extensionOf(record);
            PointDefenseState next = advance(extension.state(), tuningOf(record));
            if (next.equals(extension.state())) {
                // A mount with nothing to cool or cycle is not rewritten every tick (Issue #279).
                continue;
            }
            components.update(
                    record.key(), ship.ship(), record.revision(), record.health(), record.operatingState(),
                    Optional.of(extension.withState(next)), ComponentCause.EXPLICIT_MUTATION, tick);
        }
    }

    /**
     * Automatically selects and fires on the nearest qualifying threat for every {@code AUTO}-mode,
     * operational/degraded mount on {@code ship.ship()}.
     *
     * <p><b>Ordering requirement on the caller, not enforced here:</b> {@code ProjectileSystem.tick}
     * must have already advanced this tick's projectile motion for {@code ship}'s dimension before
     * this is called, or a mount would aim at stale positions. This method has no opinion about
     * which tick phase that falls in; Task 16's bootstrap wiring owns that ordering decision.
     *
     * <p><b>Friend/foe:</b> a round {@code ship} itself launched is never a candidate. The one and
     * only ownership rule this class applies is "not mine"; anything else — alliances, factions,
     * claims — is knowledge this system does not have and does not invent.
     *
     * @param ship the ship whose mounts may engage
     * @param tick the resolving tick
     * @return one outcome per qualifying {@code AUTO} mount, in {@code byCapability} order; empty
     *     when the ship has no such mount or its frame is unavailable this tick
     */
    @CalledIn(TickPhase.P7_RESOLVE_INTERACTIONS)
    public List<PointDefenseEngagementOutcome> engage(ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        List<ComponentRecord> mounts = autoMounts(ship.ship());
        if (mounts.isEmpty() || fireGate.refusal(ship.ship()).isPresent()) {
            // ADR-0148: a cloaked or settling ship's point defense holds its fire like every other mount.
            return List.of();
        }
        ShipResult<ShipFrame> frameResult = shipState.frameOf(ship);
        if (!frameResult.isAvailable()) {
            // Same early-exit style as WeaponSystem.resolveFire: no current frame, no engagement
            // pass for this ship this tick.
            return List.of();
        }
        ShipFrame frame = frameResult.orElseThrow();
        Optional<PowerAllocationView> view = allocation.last(ship.ship());
        List<PointDefenseEngagementOutcome> outcomes = new ArrayList<>(mounts.size());
        List<PointDefenseVolleyEvent.Shot> shots = new ArrayList<>(mounts.size());
        for (ComponentRecord record : mounts) {
            outcomes.add(engageMount(ship, record, frame, view, tick, shots));
        }
        notifyVolley(ship.ship(), shots, tick);
        return outcomes;
    }

    /**
     * Changes a mount's engagement mode. The only player-facing command this class exposes.
     *
     * @param origin who is asking; only {@link PointDefenseCommandOrigin#SERVER} is honored
     * @param ship the commanding ship
     * @param mount the mount to command
     * @param mode the new mode
     * @param tick the committing tick
     * @return empty on success, or a named fault
     */
    public PointDefenseResult<Void> setMode(
            PointDefenseCommandOrigin origin,
            ShipHandle ship,
            ComponentKey mount,
            PointDefenseMode mode,
            TickStamp tick) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(mount, "mount");
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(tick, "tick");
        if (origin != PointDefenseCommandOrigin.SERVER) {
            return PointDefenseResult.unavailable(
                    new PointDefenseFault(PointDefenseFaultCode.MOUNT_UNKNOWN, "client origin refused"));
        }
        ComponentResult<ComponentRecord> lookup = components.get(mount, ship.ship());
        if (!lookup.isAvailable()) {
            return PointDefenseResult.unavailable(
                    new PointDefenseFault(PointDefenseFaultCode.MOUNT_UNKNOWN, mount.toString()));
        }
        ComponentRecord record = lookup.orElseThrow();
        if (!PointDefenseTuning.modeSupported(mode, record.grade())) {
            // A light mount has no manual fire control (Issue #271). Refused without touching the
            // mount, so the crew can still set it to a mode it has.
            return PointDefenseResult.unavailable(new PointDefenseFault(
                    PointDefenseFaultCode.MODE_UNSUPPORTED, record.grade() + " mount has no " + mode + " mode"));
        }
        PointDefenseExtension extension = extensionOf(record);
        PointDefenseState before = extension.state();
        PointDefenseState next =
                new PointDefenseState(before.heat(), before.cooldownRemainingTicks(), before.alarmLevel(), mode);
        components.update(
                record.key(), ship.ship(), record.revision(), record.health(), record.operatingState(),
                Optional.of(extension.withState(next)), ComponentCause.EXPLICIT_MUTATION, tick);
        return PointDefenseResult.available(null);
    }

    /**
     * How one ship's operational mounts are set, for a console readout.
     *
     * <p>Read straight from the committed component state, so a readout can never disagree with the
     * mode {@link #setMode} last wrote. A destroyed mount is not counted: the crew cannot command it,
     * and a readout that counted one would report an array that cannot fire as armed.
     *
     * @param ship the ship to read
     * @return the mount count per mode, {@link PointDefenseModeCounts#NONE} for a ship with no mount
     */
    public PointDefenseModeCounts modeCounts(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        int off = 0;
        int auto = 0;
        int manual = 0;
        for (ComponentRecord record : operationalMounts(ship)) {
            switch (extensionOf(record).state().mode()) {
                case OFF -> off++;
                case AUTO -> auto++;
                case MANUAL -> manual++;
            }
        }
        return new PointDefenseModeCounts(off, auto, manual);
    }

    private PointDefenseEngagementOutcome engageMount(
            ShipHandle ship,
            ComponentRecord record,
            ShipFrame frame,
            Optional<PowerAllocationView> view,
            TickStamp tick,
            List<PointDefenseVolleyEvent.Shot> shots) {
        PointDefenseTuning tuning = tuningOf(record);
        WorldPoint mountPosition = record.placement().toWorld(frame);
        WorldVector mountForward = record.placement().forwardInWorld(frame);
        ProjectileRegistryResult<List<ProjectileState>> nearby = projectiles.nearWorldPoint(
                frame.dimension(), mountPosition, tuning.engagementRangeMetres(), MAX_THREAT_CANDIDATES);
        if (!nearby.isAvailable()) {
            // Distinct from "zero threats nearby": REQUEST_TOO_LARGE means more candidates exist
            // within range than this mount is willing to sort out in one tick. This mount sits this
            // tick out rather than crash or silently treat the refusal as an empty threat list — a
            // real degraded-mode condition, not "nothing to shoot at".
            return noEngagement(record.key());
        }
        List<ProjectileThreatView> threats = new ArrayList<>(nearby.orElseThrow().size());
        for (ProjectileState state : nearby.orElseThrow()) {
            if (state.ownerShip().equals(ship.ship())) {
                // Friend/foe, applied here rather than downstream. LauncherSystem.resolveLaunches
                // spawns a round at its launcher's own world position — on the firing ship's own
                // hull, and therefore well inside the 64 m engagement range of that same ship's own
                // point-defense mounts — so without this a ship carrying both a launcher and a mount
                // shoots down its own torpedoes on the tick they leave the tube. The filter runs
                // before ProjectileThreatView is built, both so the minimal threat view keeps
                // carrying no owner field (Task 10's deliberate design) and so a nearer friendly
                // round can never crowd a real threat out of nearest-target selection.
                continue;
            }
            threats.add(new ProjectileThreatView(state.key(), state.position()));
        }
        Optional<ProjectileKey> selected =
                PointDefenseEngagementMath.selectTarget(threats, mountPosition, mountForward, tuning);
        if (selected.isEmpty()) {
            return noEngagement(record.key());
        }
        ProjectileKey target = selected.orElseThrow();
        PointDefenseExtension extension = extensionOf(record);
        PointDefenseState state = extension.state();
        // Cooldown/heat readiness mirrors WeaponPowerHeatMath.fire's ON_COOLDOWN/OVERHEATED guards;
        // PointDefenseTuning's own javadoc documents both as refusal conditions (Task 10, already
        // committed), so this class honors them even though the brief's numbered engage() steps
        // only spell out the power check explicitly.
        boolean ready = state.cooldownRemainingTicks() == 0
                && state.alarmLevel() != ThermalAlarmLevel.CRITICAL
                && state.alarmLevel() != ThermalAlarmLevel.DAMAGING;
        int delivered = view.map(PowerAllocationView::attached)
                .map(attached -> attached.get(record.key()))
                .map(PowerConsumerShare::served)
                .orElse(0);
        if (!ready || delivered < tuning.engagementPowerWatts()) {
            // A target was identified but this mount could not act on it this tick: power-starved,
            // still on cooldown, or overheated. No heat/cooldown/power cost — nothing was actually
            // fired, distinct from firing and missing.
            return noEngagement(record.key());
        }
        int nextHeat = state.heat() + tuning.heatPerEngagement();
        PointDefenseState nextState =
                new PointDefenseState(nextHeat, tuning.cooldownTicks(), alarmFor(nextHeat, tuning), state.mode());
        components.update(
                record.key(), ship.ship(), record.revision(), record.health(), record.operatingState(),
                Optional.of(extension.withState(nextState)), ComponentCause.EXPLICIT_MUTATION, tick);
        // Issue #26 passed LockQuality.FULL here unconditionally and recorded the reason in
        // ADR-0036 Decision 2: a direct engagement against a visible incoming round is not a guided
        // munition tracking a designated target over many ticks, so the lock contract had nothing
        // to gate. That reasoning still holds and is why this reads a *suite* quality rather than a
        // per-contact lock — but "nothing degrades it" does not, now that something can. A mount
        // still has to see the round it is shooting at, and a ship whose sensors are being jammed
        // sees it worse. The quality is therefore the defending hull's own clean-signal fraction,
        // which is FULL on a ship nobody is jamming and so leaves every pre-existing engagement
        // unchanged.
        long seed = deterministicSeed(ship.ship().value(), tick.tick(), record.key().value());
        InterceptOutcome outcome =
                PointDefenseEngagementMath.resolveIntercept(tuning, trackQuality(ship.ship(), tick), seed);
        // Where the round was when this mount fired at it, read before a HIT removes it. The one
        // position serves both announcements: the intercept flash is drawn there, and the shot's
        // tracer is aimed there.
        WorldPoint targetPosition = positionOf(threats, target).orElse(mountPosition);
        if (outcome == InterceptOutcome.HIT) {
            projectiles.remove(target);
            notifyIntercept(new ProjectileInterceptEvent(target, frame.dimension(), targetPosition, tick));
        }
        // Presentation last, after everything authoritative this engagement does has been committed,
        // so that nothing about drawing a shot can change what the shot did.
        recordShot(shots, record, frame, targetPosition, outcome);
        return new PointDefenseEngagementOutcome(record.key(), Optional.of(target), Optional.of(outcome));
    }

    /**
     * Adds one committed shot to this tick's volley, when anyone is listening.
     *
     * <p>Contained like a hook, and counted the same way: a shot that cannot be built is a
     * presentation failure and must not skip the mounts still to engage this tick. It cannot happen
     * for a finite frame and finite world points, which is why nothing exercises it, but this runs in
     * P7 on the game thread after the round has already been removed, and an exception here would
     * abandon every remaining mount's engagement for the tick.
     */
    private void recordShot(
            List<PointDefenseVolleyEvent.Shot> shots,
            ComponentRecord record,
            ShipFrame frame,
            WorldPoint targetPosition,
            InterceptOutcome outcome) {
        if (fireHook.isEmpty() || shots.size() >= PointDefenseVolleyEvent.MAX_SHOTS) {
            return;
        }
        try {
            shots.add(new PointDefenseVolleyEvent.Shot(
                    record.placement().modelCentre(), frame.toModel(targetPosition), outcome));
        } catch (RuntimeException failed) {
            if (fireHookFailures < Long.MAX_VALUE) {
                fireHookFailures++;
            }
        }
    }

    /**
     * The selected target's own last-known position out of this tick's already-fetched threat
     * list, rather than issuing a second registry lookup for a projectile this same method just
     * removed.
     */
    private static Optional<WorldPoint> positionOf(List<ProjectileThreatView> threats, ProjectileKey target) {
        for (ProjectileThreatView threat : threats) {
            if (threat.key().equals(target)) {
                return Optional.of(threat.position());
            }
        }
        return Optional.empty();
    }

    /**
     * Tells the registered presentation hook, if any, about one committed intercept. A hook that
     * throws is swallowed and counted, exactly as {@code LauncherSystem.notifyLaunch} and
     * {@code ShieldPowerSystem}'s own hook notifications are.
     */
    private void notifyIntercept(ProjectileInterceptEvent event) {
        effectHook.ifPresent(hook -> {
            try {
                hook.onIntercept(event);
            } catch (RuntimeException failed) {
                if (effectHookFailures < Long.MAX_VALUE) {
                    effectHookFailures++;
                }
            }
        });
    }

    /**
     * Tells the registered fire hook, if any, what this ship's mounts fired this tick. Nothing is
     * announced for a tick in which no mount fired. A hook that throws is swallowed and counted,
     * exactly as {@link #notifyIntercept} treats its own.
     */
    private void notifyVolley(ShipKey ship, List<PointDefenseVolleyEvent.Shot> shots, TickStamp tick) {
        if (shots.isEmpty()) {
            return;
        }
        fireHook.ifPresent(hook -> {
            try {
                hook.onVolley(new PointDefenseVolleyEvent(ship, shots, tick));
            } catch (RuntimeException failed) {
                if (fireHookFailures < Long.MAX_VALUE) {
                    fireHookFailures++;
                }
            }
        });
    }

    private static PointDefenseEngagementOutcome noEngagement(ComponentKey mount) {
        return new PointDefenseEngagementOutcome(mount, Optional.empty(), Optional.empty());
    }

    /**
     * One tick's passive heat/cooldown advance, mirroring {@code WeaponPowerHeatMath.chargeTick}'s
     * non-capacitor arithmetic exactly: passive cooling floored at zero, cooldown decrement floored
     * at zero, alarm level recomputed from the three heat thresholds. There is no
     * {@code PointDefensePowerHeatMath} class (Task 10 did not create one, only the state/tuning
     * records and the engagement-selection math), so this lives here as a private method rather than
     * a new model-package type — the arithmetic is a handful of lines, not enough to justify a new
     * class in an already-reviewed module.
     */
    private static PointDefenseState advance(PointDefenseState before, PointDefenseTuning tuning) {
        int nextHeat = Math.max(0, before.heat() - tuning.passiveCoolingPerTick());
        int nextCooldown = Math.max(0, before.cooldownRemainingTicks() - 1);
        return new PointDefenseState(nextHeat, nextCooldown, alarmFor(nextHeat, tuning), before.mode());
    }

    private static ThermalAlarmLevel alarmFor(int heat, PointDefenseTuning tuning) {
        if (heat >= tuning.damagingHeat()) {
            return ThermalAlarmLevel.DAMAGING;
        }
        if (heat >= tuning.trippingHeat()) {
            return ThermalAlarmLevel.CRITICAL;
        }
        if (heat >= tuning.warningHeat()) {
            return ThermalAlarmLevel.WARNING;
        }
        return ThermalAlarmLevel.NOMINAL;
    }

    /**
     * A deterministic, replay-safe draw seed for one mount's engagement this tick: mixes the ship,
     * tick, and mount identities so the same trio always reproduces the same {@code
     * resolveIntercept} outcome. Never {@code System.nanoTime()} or {@code Math.random()}.
     */
    private static long deterministicSeed(long shipValue, long tickValue, long mountValue) {
        long seed = 0x9E3779B97F4A7C15L;
        seed = 31L * seed + shipValue;
        seed = 31L * seed + tickValue;
        seed = 31L * seed + mountValue;
        return seed;
    }

    private List<ComponentRecord> autoMounts(ShipKey ship) {
        List<ComponentRecord> mounts = new ArrayList<>();
        for (ComponentRecord record : operationalMounts(ship)) {
            if (extensionOf(record).state().mode() == PointDefenseMode.AUTO) {
                mounts.add(record);
            }
        }
        return mounts;
    }

    private List<ComponentRecord> operationalMounts(ShipKey ship) {
        List<ComponentRecord> mounts = new ArrayList<>();
        for (ComponentRecord record : components.byCapability(ship, PointDefenseTypes.CAPABILITY)) {
            if (record.operatingState() == ComponentOperatingState.OPERATIONAL
                    || record.operatingState() == ComponentOperatingState.DEGRADED) {
                mounts.add(record);
            }
        }
        return mounts;
    }

    private static PointDefenseExtension extensionOf(ComponentRecord record) {
        return (PointDefenseExtension) record.extension().orElseThrow(
                () -> new IllegalStateException("point-defense mount " + record.key() + " has no extension"));
    }
}
