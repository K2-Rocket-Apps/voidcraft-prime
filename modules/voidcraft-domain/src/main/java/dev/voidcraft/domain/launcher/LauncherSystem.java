package dev.voidcraft.domain.launcher;

import dev.voidcraft.domain.weapon.FireGate;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.projectile.ProjectileEffectHook;
import dev.voidcraft.domain.projectile.ProjectileLaunchEvent;
import dev.voidcraft.domain.projectile.ProjectileRegistry;
import dev.voidcraft.domain.projectile.ProjectileRegistryResult;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.domain.damage.ServerAutomationActors;
import dev.voidcraft.domain.station.StationAttackPrincipal;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.launcher.LauncherExtension;
import dev.voidcraft.model.launcher.LauncherFault;
import dev.voidcraft.model.launcher.LauncherFaultCode;
import dev.voidcraft.model.launcher.LauncherPowerHeatMath;
import dev.voidcraft.model.launcher.LauncherResult;
import dev.voidcraft.model.launcher.LauncherState;
import dev.voidcraft.model.launcher.LauncherTickResult;
import dev.voidcraft.model.launcher.LauncherTuning;
import dev.voidcraft.model.launcher.MagazineExtension;
import dev.voidcraft.model.launcher.MagazineState;
import dev.voidcraft.model.launcher.MagazineTuning;
import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.projectile.GuidanceMode;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.projectile.ProjectileAim;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.projectile.ProjectilePhase;
import dev.voidcraft.model.projectile.ProjectileState;
import dev.voidcraft.model.projectile.ProjectileTuning;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Authoritative Issue #26 launcher behavior: P3 declares each operational mount's charge demand as
 * a same-tick transient reservation, P6 advances heat/cooldown from the served share, and P7
 * ({@link #resolveLaunches}) resolves launch requests {@link #requestLaunch} validated and queued
 * earlier this tick into a newly spawned {@code ProjectileRegistry} entry.
 *
 * <p>Launching is split across two phases on purpose, exactly mirroring {@code WeaponSystem}.
 * {@link #requestLaunch} runs from {@code LauncherFireHandler.apply} (Task 12), which the station
 * pipeline dispatches during P3 — before this tick's frame and power/heat state have settled. It
 * validates against currently-committed state and commits the launch's resource cost synchronously
 * (the launcher's heat/cooldown and the magazine's round count, both by an {@code ACTION}-style
 * direct mutation, exactly like {@code WeaponSystem.requestFire}'s capacitor commit), but defers
 * the actual projectile spawn to {@link #resolveLaunches}, called later in the same tick — after
 * this tick's ship frame is current.
 *
 * <p>Unlike {@code WeaponSystem}, a launcher does not raycast: it spawns a projectile into world
 * space instead, so this class has no {@code ShipBlockPort} dependency and depends on
 * {@code ProjectileRegistry} instead of {@code DamageEngine}.
 */
@CalledOn(ThreadRole.GAME)
public final class LauncherSystem {

    private final ComponentRegistry components;
    private FireGate fireGate = FireGate.OPEN;
    private final PowerAllocationSystem allocation;
    private final ProjectileRegistry projectiles;
    private final ShipStatePort shipState;
    private final ServerAutomationActors automationActors;
    private final Map<ShipKey, List<PendingLaunch>> pendingLaunches = new LinkedHashMap<>();
    private long nextProjectileKeyValue = 1L;
    private Optional<ProjectileEffectHook> effectHook = Optional.empty();
    private long effectHookFailures;

    public LauncherSystem(
            ComponentRegistry components,
            PowerAllocationSystem allocation,
            ProjectileRegistry projectiles,
            ShipStatePort shipState) {
        this(components, allocation, projectiles, shipState, new ServerAutomationActors());
    }

    public LauncherSystem(
            ComponentRegistry components, PowerAllocationSystem allocation,
            ProjectileRegistry projectiles, ShipStatePort shipState,
            ServerAutomationActors automationActors) {
        this.components = Objects.requireNonNull(components, "components");
        this.allocation = Objects.requireNonNull(allocation, "allocation");
        this.projectiles = Objects.requireNonNull(projectiles, "projectiles");
        this.shipState = Objects.requireNonNull(shipState, "shipState");
        this.automationActors = Objects.requireNonNull(automationActors, "automationActors");
    }

    /**
     * Registers the one presentation hook told about every committed launch this system produces.
     *
     * <p>Task 15 defined {@link ProjectileEffectHook} but nothing constructed one of these systems
     * with a way to reach it; this setter-style registration (rather than a constructor parameter)
     * keeps every existing caller and test of this already-reviewed constructor unchanged, mirroring
     * the established {@code addListener}/{@code addLifecycleListener} registration idiom this
     * codebase already uses elsewhere (for example {@code ComponentRegistry.addListener},
     * {@code ShipLifecyclePort.addLifecycleListener}) rather than {@code ShieldPowerSystem}'s
     * constructor-{@code Optional} shape, which would have broken every already-committed
     * {@code LauncherSystemTest} construction site for no behavioural gain.
     *
     * @param hook the hook to notify from now on; replaces any previously registered hook
     */
    public void addEffectHook(ProjectileEffectHook hook) {
        this.effectHook = Optional.of(Objects.requireNonNull(hook, "hook"));
    }

    /**
     * How many times a registered hook threw and was swallowed, so a caller can notice a
     * misbehaving presentation listener without a thrown exception ever being able to unwind into
     * authoritative launcher state. Mirrors {@code ShieldPowerSystem.effectHookFailures}.
     */
    public long effectHookFailures() {
        return effectHookFailures;
    }

    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public void declareDemand(ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        for (ComponentRecord record : operationalMounts(ship.ship())) {
            LauncherExtension extension = extensionOf(record);
            Optional<LauncherTuning> tuning = tuningFor(record, extension);
            if (tuning.isEmpty()) {
                // Chambered for a round its class cannot fire (Issue #271): it can never launch,
                // so it asks for nothing rather than draw watts to stand ready.
                continue;
            }
            int demand = LauncherPowerHeatMath.demand(extension.state(), tuning.get());
            if (demand > 0) {
                allocation.reserveTransient(ship, record.key(), demand);
            }
        }
    }

    /**
     * Advances every operational launcher's heat/cooldown from this tick's served power share, and
     * every operational magazine's reload countdown.
     *
     * <p>Unlike {@code WeaponSystem.solve}, this never applies self-damage for a sustained
     * overheat: {@link LauncherTickResult} does carry a {@code damagingTick()} signal, but this
     * plan's {@code LauncherTuning} has no {@code damageIntentBudgetPerTick()}-equivalent field to
     * budget it with (unlike {@code WeaponTuning}), so there is nothing honest to spend that signal
     * on here without inventing a new field on Task 6's types — which the brief explicitly forbids.
     * Heat at or above {@code damagingHeat} is therefore a pure thermal-alarm signal for launchers
     * today; it still blocks new launches via {@link LauncherPowerHeatMath#launch}.
     *
     * <p><b>The magazine half is this system's, not a separate one's.</b> A whole-branch review
     * found {@link MagazineState#tickReload} had no production caller at all: ammunition was
     * one-way, a torpedo magazine yielded exactly its four rounds for the ship's entire lifetime,
     * and {@code MagazineExtensionCodec} persisted a {@code reloadTicksRemaining} that could only
     * ever be zero. Reload is advanced here rather than in a new phase because a magazine's
     * countdown is per-tick component state committed through {@code components.update}, exactly
     * like the launcher heat/cooldown loop above, and running both from one pass keeps the launcher
     * and the magazine that feeds it moving on the same tick boundary. Unlike a launcher, a
     * magazine draws no power: {@link MagazineTuning} has no watts field and {@link #declareDemand}
     * reserves nothing for one, so this loop never consults the allocation view.
     */
    @CalledIn(TickPhase.P6_SOLVE_SYSTEMS)
    public void solve(ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        Optional<PowerAllocationView> view = allocation.last(ship.ship());
        for (ComponentRecord record : operationalMounts(ship.ship())) {
            LauncherExtension extension = extensionOf(record);
            Optional<LauncherTuning> chambered = tuningFor(record, extension);
            if (chambered.isEmpty()) {
                continue;
            }
            LauncherTuning tuning = chambered.get();
            int delivered = view.map(PowerAllocationView::attached)
                    .map(attached -> attached.get(record.key()))
                    .map(PowerConsumerShare::served)
                    .orElse(0);
            LauncherTickResult result = LauncherPowerHeatMath.chargeTick(extension.state(), tuning, delivered);
            if (result.next().equals(extension.state())) {
                // A cold tube standing ready and served is the common case; rewriting it every tick
                // would bump its revision and mark it persistence-dirty for no state change, exactly
                // as for an idle magazine below.
                continue;
            }
            LauncherExtension nextExtension = extension.withState(result.next());
            components.update(
                    record.key(), ship.ship(), record.revision(), record.health(), record.operatingState(),
                    Optional.of(nextExtension), ComponentCause.EXPLICIT_MUTATION, tick);
        }
        for (ComponentRecord record : operationalMagazines(ship.ship())) {
            MagazineExtension extension = magazineExtensionOf(record);
            MagazineState before = extension.state();
            MagazineState next = before.tickReload(MagazineTuning.forKind(extension.loadedKind(), record.grade()));
            if (next.equals(before)) {
                // A magazine sitting idle at capacity is the common case, and rewriting it every
                // tick would bump its revision and mark it persistence-dirty forever for no state
                // change. tickReload is already a pure function, so comparing its output is the
                // whole check.
                continue;
            }
            components.update(
                    record.key(), ship.ship(), record.revision(), record.health(), record.operatingState(),
                    Optional.of(extension.withState(next)), ComponentCause.EXPLICIT_MUTATION, tick);
        }
    }

    /**
     * Installs ADR-0148's fire gate: a cloaked or settling ship cannot launch. Without it nothing is gated.
     *
     * @param gate the gate
     */
    public void useFireGate(FireGate gate) {
        this.fireGate = Objects.requireNonNull(gate, "gate");
    }

    /**
     * Validates a launch request against currently-committed launcher/magazine state and, if it
     * passes, commits the launch's heat/cooldown and one consumed round immediately and queues the
     * actual projectile spawn for {@link #resolveLaunches} later this tick.
     *
     * @param origin who is asking; only {@link LauncherCommandOrigin#SERVER} is honored
     * @param ship the commanding ship
     * @param launcher the mount to launch from
     * @param target the designated target; required when the chambered round's tuning is
     *     {@link GuidanceMode#LOCK_FOLLOWING}
     * @param aimDirectionModel the requested ship-local aim direction
     * @param sequence the originating command's sequence, carried onto the eventual projectile
     * @param tick the committing tick
     * @return empty on success, or a named fault
     */
    public LauncherResult<Void> requestLaunch(
            LauncherCommandOrigin origin, ShipHandle ship, ComponentKey launcher, Optional<TargetRef> target,
            ModelVector aimDirectionModel, long sequence, TickStamp tick) {
        return requestLaunch(origin, ship, launcher, target, aimDirectionModel,
                Optional.empty(), Optional.empty(), sequence, tick);
    }

    /** Captures a server-resolved principal before the round leaves the launcher. */
    public LauncherResult<Void> requestLaunch(
            LauncherCommandOrigin origin, ShipHandle ship, ComponentKey launcher, Optional<TargetRef> target,
            ModelVector aimDirectionModel, StationAttackPrincipal principal,
            long sequence, TickStamp tick) {
        return requestLaunch(origin, ship, launcher, target, aimDirectionModel, Optional.empty(),
                principal, sequence, tick);
    }

    /** A bank press supplies the point solved for this tube's own target on the server. */
    public LauncherResult<Void> requestLaunch(
            LauncherCommandOrigin origin, ShipHandle ship, ComponentKey launcher, Optional<TargetRef> target,
            ModelVector aimDirectionModel, Optional<ProjectileAim> guidanceAim, StationAttackPrincipal principal,
            long sequence, TickStamp tick) {
        DamageProvenance provenance = Objects.requireNonNull(principal, "principal").provenance();
        return requestLaunch(origin, ship, launcher, target, aimDirectionModel,
                guidanceAim, Optional.of(provenance), sequence, tick);
    }

    /** Resolves the automation actor from server-owned state before consuming a round. */
    public LauncherResult<Void> requestLaunchAutomation(
            LauncherCommandOrigin origin, ShipHandle ship, ComponentKey launcher, Optional<TargetRef> target,
            ModelVector aimDirectionModel, long sequence, TickStamp tick) {
        if (origin != LauncherCommandOrigin.SERVER) {
            return LauncherResult.unavailable(new LauncherFault(
                    LauncherFaultCode.LAUNCHER_UNKNOWN, "client origin refused"));
        }
        Optional<DamageProvenance> actor = automationActors.provenanceFor(ship);
        if (actor.isEmpty()) {
            return LauncherResult.unavailable(new LauncherFault(
                    LauncherFaultCode.LAUNCHER_UNKNOWN, "ATTACKER_UNKNOWN"));
        }
        return requestLaunch(origin, ship, launcher, target, aimDirectionModel, Optional.empty(),
                actor, sequence, tick);
    }

    private LauncherResult<Void> requestLaunch(
            LauncherCommandOrigin origin, ShipHandle ship, ComponentKey launcher, Optional<TargetRef> target,
            ModelVector aimDirectionModel, Optional<ProjectileAim> guidanceAim, Optional<DamageProvenance> provenance,
            long sequence, TickStamp tick) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(launcher, "launcher");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(aimDirectionModel, "aimDirectionModel");
        Objects.requireNonNull(tick, "tick");
        Objects.requireNonNull(provenance, "provenance");
        Objects.requireNonNull(guidanceAim, "guidanceAim");
        if (origin != LauncherCommandOrigin.SERVER) {
            return LauncherResult.unavailable(
                    new LauncherFault(LauncherFaultCode.LAUNCHER_UNKNOWN, "client origin refused"));
        }
        if (provenance.isPresent() && !provenance.orElseThrow().sourceShip()
                .filter(ship.ship()::equals).isPresent()) {
            return LauncherResult.unavailable(new LauncherFault(
                    LauncherFaultCode.LAUNCHER_UNKNOWN, "attacker source ship mismatch"));
        }
        Optional<FireGate.Refusal> gated = fireGate.refusal(ship.ship());
        if (gated.isPresent()) {
            return LauncherResult.unavailable(new LauncherFault(gated.orElseThrow() == FireGate.Refusal.CLOAKED
                    ? LauncherFaultCode.CLOAKED : LauncherFaultCode.STEALTH_RECOVERY, launcher.toString()));
        }
        ComponentResult<ComponentRecord> lookup = components.get(launcher, ship.ship());
        if (!lookup.isAvailable()) {
            return LauncherResult.unavailable(
                new LauncherFault(LauncherFaultCode.LAUNCHER_UNKNOWN, launcher.toString()));
        }
        ComponentRecord record = lookup.orElseThrow();
        if (record.operatingState() != ComponentOperatingState.OPERATIONAL
                && record.operatingState() != ComponentOperatingState.DEGRADED) {
            return LauncherResult.unavailable(
                    new LauncherFault(LauncherFaultCode.INOPERATIVE, record.operatingState().toString()));
        }
        LauncherExtension extension = extensionOf(record);
        Optional<LauncherTuning> chambered = tuningFor(record, extension);
        if (chambered.isEmpty()) {
            return LauncherResult.unavailable(new LauncherFault(LauncherFaultCode.MUNITION_UNSUPPORTED,
                    record.grade() + " launcher chambered for " + extension.chamberedKind()));
        }
        LauncherTuning tuning = chambered.get();
        double angleMilliDegrees = angleBetweenMilliDegrees(record.placement().forward(), aimDirectionModel);
        if (angleMilliDegrees > tuning.arcToleranceMilliDegrees()) {
            return LauncherResult.unavailable(new LauncherFault(
                    LauncherFaultCode.OUT_OF_ARC, angleMilliDegrees + "/" + tuning.arcToleranceMilliDegrees()));
        }
        LauncherResult<LauncherState> launched = LauncherPowerHeatMath.launch(extension.state(), tuning);
        if (!launched.isAvailable()) {
            return LauncherResult.unavailable(launched.fault().orElseThrow());
        }
        // No WeaponSystem precedent: a launcher fires from whatever magazine feeds it, so the round
        // actually being consumed/spawned has to be found before anything commits.
        Optional<ComponentRecord> magazineLookup = magazineFeeding(ship.ship(), launcher);
        if (magazineLookup.isEmpty()) {
            // No magazine wired to this launcher is treated as the same failure class as an unknown
            // launcher: LauncherFaultCode has no dedicated code for it, and "this mount cannot fire"
            // is true either way.
            return LauncherResult.unavailable(
                    new LauncherFault(LauncherFaultCode.LAUNCHER_UNKNOWN, "no magazine feeds " + launcher));
        }
        ComponentRecord magazine = magazineLookup.orElseThrow();
        if (magazine.operatingState() != ComponentOperatingState.OPERATIONAL
                && magazine.operatingState() != ComponentOperatingState.DEGRADED) {
            // Mirrors the launcher's own not-found-vs-inoperative distinction above: a magazine that
            // was found but is DESTROYED/INOPERATIVE is refused with INOPERATIVE, distinct from the
            // "no magazine wired at all" LAUNCHER_UNKNOWN case. This matters because a destroyed
            // magazine's MagazineExtension/MagazineState passes through damage unchanged — nothing
            // zeroes roundsLoaded() when a magazine is destroyed — so without this check a destroyed
            // magazine with a stale nonzero round count would keep supplying ammunition indefinitely.
            return LauncherResult.unavailable(
                    new LauncherFault(LauncherFaultCode.INOPERATIVE, magazine.operatingState().toString()));
        }
        MagazineExtension magazineExtension = magazineExtensionOf(magazine);
        if (!LauncherTuning.chambers(magazineExtension.loadedKind(), record.grade())) {
            // A magazine of the wrong class, wired by hand (discovery only ever associates a
            // magazine with a launcher of its own class), holding a round this launcher's class
            // cannot fire. Refused before either component is touched.
            return LauncherResult.unavailable(new LauncherFault(LauncherFaultCode.MUNITION_UNSUPPORTED,
                    record.grade() + " launcher fed " + magazineExtension.loadedKind()));
        }
        if (magazineExtension.state().roundsLoaded() == 0) {
            return LauncherResult.unavailable(
                    new LauncherFault(LauncherFaultCode.MAGAZINE_EMPTY, magazine.key().toString()));
        }
        // A capital launcher's torpedo is the heavy torpedo; every other launch is the round's
        // own standard tuning, exactly as before Issue #271.
        ProjectileTuning projectileTuning =
                ProjectileTuning.launchedBy(magazineExtension.loadedKind(), record.grade());
        if (projectileTuning.guidanceMode() == GuidanceMode.LOCK_FOLLOWING && target.isEmpty()) {
            return LauncherResult.unavailable(
                    new LauncherFault(LauncherFaultCode.NO_TARGET_FOR_GUIDED_ROUND, launcher.toString()));
        }
        // All validation passed: commit the launcher's heat/cooldown and the magazine's round count
        // synchronously. Two independent components, and therefore two separate components.update
        // calls — this registry has no multi-record transaction primitive, exactly the same shape
        // WeaponSystem.requestFire already accepts for its own single capacitor commit.
        components.update(
                record.key(), ship.ship(), record.revision(), record.health(), record.operatingState(),
                Optional.of(extension.withState(launched.orElseThrow())), ComponentCause.EXPLICIT_MUTATION, tick);
        MagazineState consumedState = magazineExtension.state().consumeOneRound().orElseThrow();
        components.update(
                magazine.key(), ship.ship(), magazine.revision(), magazine.health(), magazine.operatingState(),
                Optional.of(magazineExtension.withState(consumedState)), ComponentCause.EXPLICIT_MUTATION, tick);
        // An unguided round must never carry a target (ProjectileState's own invariant); no current
        // MunitionKind default is UNGUIDED, but this keeps requestLaunch honest if one is added later.
        Optional<TargetRef> committedTarget =
                projectileTuning.guidanceMode() == GuidanceMode.LOCK_FOLLOWING ? target : Optional.empty();
        pendingLaunches.computeIfAbsent(ship.ship(), ignored -> new ArrayList<>())
                .add(new PendingLaunch(
                        ship, launcher, aimDirectionModel, magazineExtension.loadedKind(), projectileTuning,
                        committedTarget, sequence, provenance,
                        committedTarget.isPresent() ? guidanceAim : Optional.empty()));
        fireGate.fired(ship.ship(), launcher);
        return LauncherResult.available(null);
    }

    /**
     * Resolves this ship's launch requests queued by {@link #requestLaunch} earlier this tick:
     * spawns a fresh {@link ProjectileState} into world space for each.
     *
     * @param ship the ship to resolve
     * @param tick the resolving tick, also the projectile's {@code spawnedAt}
     * @return the spawn outcome for each launch request queued this tick, in queue order
     */
    @CalledIn(TickPhase.P7_RESOLVE_INTERACTIONS)
    public List<ProjectileRegistryResult<ProjectileState>> resolveLaunches(ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        List<PendingLaunch> queued = pendingLaunches.remove(ship.ship());
        if (queued == null || queued.isEmpty()) {
            return List.of();
        }
        ShipResult<ShipFrame> frame = shipState.frameOf(ship);
        if (!frame.isAvailable()) {
            return List.of();
        }
        ShipFrame liveFrame = frame.orElseThrow();
        List<ProjectileRegistryResult<ProjectileState>> spawned = new ArrayList<>();
        for (PendingLaunch launch : queued) {
            if (!launch.source().equals(ship)) {
                continue;
            }
            ComponentResult<ComponentRecord> lookup = components.get(launch.launcher(), ship.ship());
            if (!lookup.isAvailable()) {
                continue;
            }
            ComponentRecord record = lookup.orElseThrow();
            if (record.operatingState() != ComponentOperatingState.OPERATIONAL
                    && record.operatingState() != ComponentOperatingState.DEGRADED) {
                // The mount that queued this launch in P3 was destroyed or went inoperative before
                // P7 — most commonly this tick's own P6 overheat/damage. The launcher heat/cooldown
                // and magazine round were already spent when the launch was queued; they are not
                // refunded here, mirroring WeaponSystem.resolveFire's identical comment.
                continue;
            }
            WorldPoint spawnPosition = record.placement().toWorld(liveFrame);
            WorldVector initialVelocity = initialVelocity(liveFrame, launch.aimDirectionModel(), launch.tuning());
            ProjectileState state = new ProjectileState(
                    mintProjectileKey(), ship.ship(), launch.launcher(), launch.tuning(), launch.target(),
                    spawnPosition, initialVelocity, 0, LockQuality.NONE, ProjectilePhase.IN_FLIGHT,
                    tick, launch.sequence(), launch.provenance(), launch.guidanceAim());
            ProjectileRegistryResult<ProjectileState> result = projectiles.spawn(liveFrame.dimension(), state);
            spawned.add(result);
            if (result.isAvailable()) {
                notifyLaunch(new ProjectileLaunchEvent(
                        state.key(), liveFrame.dimension(), launch.kind(), spawnPosition, initialVelocity, tick));
            }
        }
        return spawned;
    }

    /**
     * Tells the registered presentation hook, if any, about one committed launch.
     *
     * <p>A hook that throws is swallowed and counted, exactly as {@code ShieldPowerSystem} does for
     * its own {@code ShieldFailureEffectHook}: {@link ProjectileEffectHook}'s own javadoc requires
     * implementations to be cheap and non-reentrant, but nothing enforces that at compile time, and
     * a misbehaving presentation listener must never be able to unwind into this system's
     * already-committed launcher/magazine/projectile-registry state.
     */
    private void notifyLaunch(ProjectileLaunchEvent event) {
        effectHook.ifPresent(hook -> {
            try {
                hook.onLaunch(event);
            } catch (RuntimeException failed) {
                if (effectHookFailures < Long.MAX_VALUE) {
                    effectHookFailures++;
                }
            }
        });
    }

    /**
     * The projectile's initial world velocity: the requested aim direction (not the mount's static
     * forward axis, since a turreted mount may have been aimed anywhere within its arc tolerance),
     * converted to world axes and normalised, scaled to a quarter of the round's top speed.
     *
     * <p><b>Design choice:</b> a zero initial velocity was considered and rejected.
     * {@code ProjectileMotionMath.integrate} derives "the direction currently being flown" from
     * {@code velocity}'s own direction, falling back to a hardcoded {@code (1, 0, 0)} world axis
     * when speed is exactly zero — spawning at rest would silently discard the launch heading on the
     * very first integration tick and fly off on an arbitrary axis instead. A quarter of top speed
     * is a reasonable "just left the tube" muzzle velocity that keeps the launch heading meaningful
     * without asserting the round is already at cruise speed.
     */
    private static WorldVector initialVelocity(
            ShipFrame frame, ModelVector aimDirectionModel, ProjectileTuning tuning) {
        WorldVector aimWorld = frame.toWorld(aimDirectionModel);
        double length = aimWorld.length();
        WorldVector aimDirection = length > 0.0 ? aimWorld.scaled(1.0 / length) : aimWorld;
        double initialSpeed = tuning.propulsion().maxSpeedMetresPerTick() / 4.0;
        return aimDirection.scaled(initialSpeed);
    }

    private Optional<ComponentRecord> magazineFeeding(ShipKey ship, ComponentKey launcher) {
        for (ComponentRecord record : components.byCapability(ship, LauncherTypes.MAGAZINE_CAPABILITY)) {
            if (magazineExtensionOf(record).feedsLauncher().filter(launcher::equals).isPresent()) {
                return Optional.of(record);
            }
        }
        return Optional.empty();
    }

    private List<ComponentRecord> operationalMounts(ShipKey ship) {
        List<ComponentRecord> mounts = new ArrayList<>();
        for (ComponentRecord record : components.byCapability(ship, LauncherTypes.LAUNCHER_CAPABILITY)) {
            if (record.operatingState() == ComponentOperatingState.OPERATIONAL
                    || record.operatingState() == ComponentOperatingState.DEGRADED) {
                mounts.add(record);
            }
        }
        return mounts;
    }

    /**
     * Every magazine that may still rack rounds. Gated on exactly the operating states {@link
     * #requestLaunch} will draw a round from, so a DESTROYED or INOPERATIVE magazine — which
     * {@code requestLaunch} already refuses to feed a launcher from — cannot quietly refill itself
     * either.
     */
    private List<ComponentRecord> operationalMagazines(ShipKey ship) {
        List<ComponentRecord> magazines = new ArrayList<>();
        for (ComponentRecord record : components.byCapability(ship, LauncherTypes.MAGAZINE_CAPABILITY)) {
            if (record.operatingState() == ComponentOperatingState.OPERATIONAL
                    || record.operatingState() == ComponentOperatingState.DEGRADED) {
                magazines.add(record);
            }
        }
        return magazines;
    }

    private ProjectileKey mintProjectileKey() {
        return new ProjectileKey(nextProjectileKeyValue++);
    }

    private static LauncherExtension extensionOf(ComponentRecord record) {
        return (LauncherExtension) record.extension().orElseThrow(
                () -> new IllegalStateException("launcher mount " + record.key() + " has no extension"));
    }

    private static MagazineExtension magazineExtensionOf(ComponentRecord record) {
        return (MagazineExtension) record.extension().orElseThrow(
                () -> new IllegalStateException("magazine " + record.key() + " has no extension"));
    }

    /**
     * The tuning one launcher runs: its chambered round's, in its class (Issue #271). Empty when
     * its class cannot chamber that round at all — a light rack loaded with torpedoes, a capital
     * tube with missiles — which discovery never authors but a hand-wired fixture could. A standard
     * launcher always has exactly {@link LauncherTuning#forKind(MunitionKind)}.
     */
    private static Optional<LauncherTuning> tuningFor(ComponentRecord record, LauncherExtension extension) {
        if (!LauncherTuning.chambers(extension.chamberedKind(), record.grade())) {
            return Optional.empty();
        }
        return Optional.of(LauncherTuning.forKind(extension.chamberedKind(), record.grade()));
    }

    private static double angleBetweenMilliDegrees(ModelVector a, ModelVector b) {
        double cos = a.dot(b) / (a.length() * b.length());
        double clamped = Math.max(-1.0, Math.min(1.0, cos));
        return Math.toDegrees(Math.acos(clamped)) * 1000.0;
    }

    private record PendingLaunch(
            ShipHandle source, ComponentKey launcher, ModelVector aimDirectionModel,
            MunitionKind kind, ProjectileTuning tuning,
            Optional<TargetRef> target, long sequence, Optional<DamageProvenance> provenance,
            Optional<ProjectileAim> guidanceAim) {
    }
}
