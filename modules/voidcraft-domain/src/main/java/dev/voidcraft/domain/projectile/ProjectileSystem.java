package dev.voidcraft.domain.projectile;

import dev.voidcraft.model.shield.ShieldHitSource;
import dev.voidcraft.domain.damage.DamageEngine;
import dev.voidcraft.domain.lock.LockQualityProvider;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipLifecycleListener;
import dev.voidcraft.domain.ship.ShipLocatorPort;
import dev.voidcraft.domain.ship.SegmentCellWalk;
import dev.voidcraft.domain.ship.ShipSegmentSweep;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.domain.ship.ShieldFieldLookup;
import dev.voidcraft.model.weapon.WorldBlockImpactPort;
import dev.voidcraft.model.damage.DamageIngress;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.damage.DamageResult;
import dev.voidcraft.model.damage.MaterialProfile;
import dev.voidcraft.model.damage.QueuedDamage;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.lock.LockQualityView;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.projectile.FuseKind;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.projectile.GuidanceMode;
import dev.voidcraft.model.projectile.ProjectileMotionMath;
import dev.voidcraft.model.projectile.ProjectileState;
import dev.voidcraft.model.projectile.WarheadSpec;
import dev.voidcraft.model.projectile.ProjectileTuning;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.weapon.FlakTuning;
import dev.voidcraft.model.weapon.NullstarTuning;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldBubbleShape;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.OpenCells;
import dev.voidcraft.model.space.BlockCell;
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
import java.util.function.Predicate;

/**
 * Issue #26 authoritative per-tick projectile simulation: guidance, motion integration,
 * ship-volume collision, and warhead detonation into the shared damage pipeline.
 *
 * <p>Projectiles are world-space and dimension-scoped rather than ship-scoped ({@link
 * ProjectileRegistry}'s own javadoc), so {@link #tick} is called once per loaded dimension per
 * tick, not once per ship — unlike {@code WeaponSystem}, which is driven per ship.
 */
@CalledOn(ThreadRole.GAME)
public final class ProjectileSystem implements ShipLifecycleListener {

    /**
     * Clamp on the lead-prediction horizon, in ticks.
     *
     * <p>A raw {@code distance / closingSpeed} estimate grows without bound for a very distant or
     * very slow-closing target, which would extrapolate the aim point far past anywhere the target
     * could plausibly still be by the time a round could reach it. 40 ticks (2 seconds at the
     * server's 20 TPS) is the same order of magnitude as this task's own munition flight times — a
     * missile's 800 m range at its 20 m/tick top speed is already a 40-tick flight — so the clamp
     * bounds the extrapolation to "about as far ahead as a shot already travels" rather than an
     * arbitrarily chosen small number.
     */
    private static final long MAX_LEAD_TICKS = 40;

    /**
     * The server's fixed tick rate, ticks per second.
     *
     * <p>{@code ShipKinematics.linearVelocityMetresPerSecond}'s own javadoc is explicit that its
     * unit is <em>per second</em> (~3 physics steps of 1/60 s each per server tick, i.e. 1/20 s per
     * server tick), while {@link #leadPredictedPoint}'s {@code leadTicks} is a tick count. Scaling
     * a per-second velocity directly by a raw tick count overshoots the true displacement by a
     * factor of this constant — the conversion below exists specifically to make that unit
     * mismatch impossible to reintroduce silently.
     */
    private static final double SERVER_TICKS_PER_SECOND = 20.0;

    /**
     * The attacker frequency submitted on every projectile detonation's {@code DamageRequest}.
     *
     * <p>Neither {@code ProjectileState} nor {@code WarheadSpec} carries a frequency (Task 1's
     * design), so this system has no real attacker frequency to report. The midpoint of the design
     * range is the least-biased placeholder available: a boundary value would systematically read
     * as a uniquely good or bad frequency match against whatever a defending shield commands, where
     * the midpoint carries no such built-in tendency. Issue #34's EWAR/sensor work is the natural
     * place to thread a real attacker frequency through instead.
     */
    private static final int NEUTRAL_FREQUENCY_DECI_GHZ =
            (ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ + ShieldFrequencyTuning.MAX_FREQUENCY_DECI_GHZ) / 2;

    /**
     * How often a still-live, non-detonating projectile fires {@code onSnapshot}, in ticks.
     *
     * <p>A named, bounded cadence rather than every tick: this plan's own acceptance criteria call
     * out "projectile-density tick/network budgets... pass" as a requirement, and a snapshot sent
     * every tick for every in-flight round scales its network cost directly with live-round count
     * at the server's full 20 TPS — the same density Task 17's benchmark checks. Four ticks is five
     * updates per second per projectile: frequent enough that a client's rendered trail does not
     * visibly stall between updates at typical munition speeds (a missile's 20 m/tick top speed
     * moves at most 80 m between two snapshots, well inside {@code ProjectileBroadcast
     * .INTEREST_RADIUS_METRES}'s 192 m interest radius, so a client already being told about a round
     * is never told about it so rarely that its position becomes stale nonsense), while cutting
     * snapshot volume to a quarter of "every tick". Not a claim this is the final tuned value —
     * Task 17's own density benchmark is the place that would catch this being too aggressive.
     *
     * <p>The cadence is per projectile and phase-offset by its key (see {@link #snapshotsThisTick}),
     * not a global "every fourth tick", so live rounds spread across the interval instead of all
     * reporting on the same tick.
     */
    static final long SNAPSHOT_INTERVAL_TICKS = 4;


    private final ProjectileRegistry projectiles;
    private final LockQualityProvider lockQuality;
    private final ShipStatePort shipState;
    private final ShipLocatorPort shipLocator;
    private final ShipBlockPort blocks;
    private final DamageEngine damage;
    private final ShipDirectory ships;
    private final ShieldFieldLookup fields;
    private final WorldBlockImpactPort worldBlocks;
    private Optional<ProjectileEffectHook> effectHook = Optional.empty();
    private long effectHookFailures;
    private NullstarContactHook nullstarHook = NullstarContactHook.NONE;
    private long nullstarHookFailures;
    private long flakProximitySamples;
    private long carryCellsSampled;
    private long carryCellsThisTick;
    private long carryBudgetTick = Long.MIN_VALUE;
    private long carryBudgetRefusals;
    private long carryBlockedByAnotherShip;
    private long carryNanos;
    private final FlakBurstResolver flakBursts;

    /** Shares the same personnel contact port with hitscan and queued hull damage. */
    public void useEntities(dev.voidcraft.model.weapon.EntityImpactPort port) {
        flakBursts.useEntities(port, fields);
    }

    /**
     * @param projectiles the live world-space projectile set
     * @param lockQuality the authoritative guidance-quality input
     * @param shipState frame/kinematics reads for both the collision check and lead prediction
     * @param shipLocator resolves a world point to the ship (if any) whose shipyard claims it
     * @param blocks ship-local occupancy reads for the collision check
     * @param damage the shared damage pipeline a detonation submits into
     * @param ships resolves a bare {@link ShipKey} (an owner or a target) to today's live {@link
     *     ShipHandle}. Not part of this task's brief's initial 6-parameter sketch: both the
     *     observer handle {@link LockQualityProvider#query} requires and the target handle {@link
     *     ShipStatePort#kinematicsOf} requires for lead prediction need this same resolution that
     *     {@code DefaultLockQualityProvider} (Task 4) already needed for exactly the same
     *     reason — a fabricated handle's epoch would mismatch after the ship's first lifecycle
     *     transition, which happens well before a ship is actually in a fight. See this task's
     *     report for the full reasoning.
     */
    public ProjectileSystem(
            ProjectileRegistry projectiles,
            LockQualityProvider lockQuality,
            ShipStatePort shipState,
            ShipLocatorPort shipLocator,
            ShipBlockPort blocks,
            DamageEngine damage,
            ShipDirectory ships) {
        this(projectiles, lockQuality, shipState, shipLocator, blocks, damage, ships,
                ShieldFieldLookup.none(), WorldBlockImpactPort.none());
    }

    /**
     * @param fields active field envelopes traversed by the projectile's real swept path; this
     *     locates the physical collision only, while {@link DamageEngine} remains the sole
     *     authority for shielding, bypass, collapse, and residual damage
     */
    public ProjectileSystem(
            ProjectileRegistry projectiles,
            LockQualityProvider lockQuality,
            ShipStatePort shipState,
            ShipLocatorPort shipLocator,
            ShipBlockPort blocks,
            DamageEngine damage,
            ShipDirectory ships,
            ShieldFieldLookup fields) {
        this(projectiles, lockQuality, shipState, shipLocator, blocks, damage, ships,
                fields, WorldBlockImpactPort.none());
    }

    /** Production world collision is supplied with the same swept segment as ship collision. */
    public ProjectileSystem(
            ProjectileRegistry projectiles,
            LockQualityProvider lockQuality,
            ShipStatePort shipState,
            ShipLocatorPort shipLocator,
            ShipBlockPort blocks,
            DamageEngine damage,
            ShipDirectory ships,
            ShieldFieldLookup fields,
            WorldBlockImpactPort worldBlocks) {
        this.projectiles = Objects.requireNonNull(projectiles, "projectiles");
        this.lockQuality = Objects.requireNonNull(lockQuality, "lockQuality");
        this.shipState = Objects.requireNonNull(shipState, "shipState");
        this.shipLocator = Objects.requireNonNull(shipLocator, "shipLocator");
        this.blocks = Objects.requireNonNull(blocks, "blocks");
        this.damage = Objects.requireNonNull(damage, "damage");
        this.ships = Objects.requireNonNull(ships, "ships");
        this.fields = Objects.requireNonNull(fields, "fields");
        this.worldBlocks = Objects.requireNonNull(worldBlocks, "worldBlocks");
        this.flakBursts = new FlakBurstResolver(shipLocator, shipState, blocks, damage, NEUTRAL_FREQUENCY_DECI_GHZ);
    }

    /**
     * How many cells the search for the hull behind a struck face has sampled (ADR-0108 Amendment 2); for the
     * bounded-work tests.
     */
    public long carryCellsSampled() {
        return carryCellsSampled;
    }

    /**
     * How many rounds that met a face of her bubble had no hull search because the tick's
     * {@link #CARRY_CELLS_PER_TICK} budget was spent. The search runs before the damage engine decides whether the
     * face breaks, so this counts rounds whose face then held as well as those that broke it, whose leftover was
     * spent at the skin.
     */
    public long carryBudgetRefusals() {
        return carryBudgetRefusals;
    }

    /** The wall time, in nanoseconds, the searches for the hull behind a struck face have taken; for measurement. */
    public long carryNanos() {
        return carryNanos;
    }

    /**
     * How many rounds that met a face of her bubble found her hull behind it but something of another ship on the
     * way, so would not carry. Like {@link #carryBudgetRefusals()}, it counts rounds whose face then held too.
     */
    public long carryBlockedByAnotherShip() {
        return carryBlockedByAnotherShip;
    }

    /** How many ship cells flak bursts and proximity fuses have sampled; for the bounded-work tests. */
    public long flakCellsSampled() {
        return flakBursts.cellsSampled() + flakProximitySamples;
    }

    /**
     * Registers the one presentation hook told about every committed impact, miss, and periodic
     * in-flight snapshot this system produces.
     *
     * <p>Setter-style, not a constructor parameter, for the same reason {@code LauncherSystem}'s own
     * {@code addEffectHook} is: it keeps this already-reviewed constructor and every existing
     * {@code ProjectileSystemTest} call site unchanged, mirroring the {@code addListener}/
     * {@code addLifecycleListener} idiom this codebase already uses elsewhere.
     *
     * <p>{@code onSnapshot} fires on a bounded cadence — every {@link #SNAPSHOT_INTERVAL_TICKS}
     * ticks per live, non-detonating projectile, not every tick — because this plan's own
     * acceptance criteria require bounded projectile-density tick/network budgets. An earlier
     * version of {@link ProjectileSnapshotEvent} carried a {@code MunitionKind} that a live
     * {@code ProjectileState} has no way to answer without either a fragile reverse-lookup or
     * reopening Task 1's {@code ProjectileState}; since a munition kind never changes over one
     * projectile's flight, it was removed from the periodic event entirely rather than solved for —
     * a client learns it once, from the one-shot {@link ProjectileLaunchEvent} that already fires
     * below, keyed by the same projectile identity this event also carries.
     *
     * @param hook the hook to notify from now on; replaces any previously registered hook
     */
    public void addEffectHook(ProjectileEffectHook hook) {
        this.effectHook = Optional.of(Objects.requireNonNull(hook, "hook"));
    }

    /**
     * Registers where an armed Nullstar round hands its budget at contact (ADR-0151). Setter-style
     * for the same reason as {@link #addEffectHook}; until called, {@link NullstarContactHook#NONE}
     * consumes the round and drops its budget, and a Nullstar never falls back to a BLAST request.
     *
     * @param hook the detonation hand-off; replaces any previous one
     */
    public void useNullstarHook(NullstarContactHook hook) {
        this.nullstarHook = Objects.requireNonNull(hook, "hook");
    }

    /** How many times the Nullstar contact hook threw and was swallowed. */
    public long nullstarHookFailures() {
        return nullstarHookFailures;
    }

    /**
     * How many times a registered hook threw and was swallowed. Mirrors
     * {@code ShieldPowerSystem.effectHookFailures}.
     */
    public long effectHookFailures() {
        return effectHookFailures;
    }

    /**
     * Advances every live projectile in one dimension by one tick: guidance, motion, range check,
     * and collision/detonation.
     *
     * <p>P7, the same phase {@code WeaponSystem.resolveFire} and {@code
     * LauncherSystem.resolveLaunches} run in, and deliberately after both: a round spawned by this
     * tick's {@code resolveLaunches} is advanced by this tick's pass, and {@code
     * PointDefenseSystem.engage} — also P7 — must run after this one so a mount aims at positions
     * this tick rather than last tick's. {@code VoidcraftBootstrap.endTick} owns that ordering and
     * {@code GuidedWeaponsTickPipelineWiringTest} pins it.
     *
     * @param dimension the dimension to advance
     * @param tick the current tick
     * @return the ship damage submission outcomes for projectiles detonating against ships this
     *     tick; terrain blasts have no direct ship request here and are omitted
     */
    @CalledIn(TickPhase.P7_RESOLVE_INTERACTIONS)
    public List<DamageResult<QueuedDamage>> tick(DimensionKey dimension, TickStamp tick) {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(tick, "tick");
        List<DamageResult<QueuedDamage>> results = new ArrayList<>();
        if (carryBudgetTick != tick.tick()) {
            // One budget for the hull searches of a whole server tick, across every dimension ticked in it.
            carryBudgetTick = tick.tick();
            carryCellsThisTick = 0;
        }
        // ProjectileRegistry#allInDimension already hands back a defensive copy, which is what
        // makes it safe for this loop to both update and remove registry entries while iterating.
        List<ProjectileState> snapshot = projectiles.allInDimension(dimension);
        for (ProjectileState state : snapshot) {
            tickOne(dimension, tick, state, results);
        }
        return results;
    }

    private void tickOne(
            DimensionKey dimension,
            TickStamp tick,
            ProjectileState state,
            List<DamageResult<QueuedDamage>> results) {
        ProjectileState working = state;
        Optional<WorldPoint> guidancePoint = Optional.empty();
        Optional<WorldPoint> proximityThreatPoint = Optional.empty();

        // Exactly one of these branches applies to any given projectile: LOCK_FOLLOWING with a
        // designated target either produces a fresh guidance point or falls back to coasting
        // (guidancePoint left empty covers both "lost guidance" and "target unresolvable" the same
        // way); everything else (UNGUIDED, or LOCK_FOLLOWING fired without ever acquiring a target)
        // never enters the block at all and also coasts on its current heading, unchanged.
        if (working.tuning().guidanceMode() == GuidanceMode.LOCK_FOLLOWING && working.target().isPresent()) {
            TargetRef target = working.target().orElseThrow();
            LockQualityView view = queryGuidance(working, target, tick);
            working = working.withQuality(view.quality());
            if (!ProjectileMotionMath.hasLostGuidance(working)) {
                // Proximity fuses sense the hull, not the crew's opinion of where it is, so the
                // threat point stays truth. Steering does not: a round follows the belief its
                // firing ship's lock is aiming by, which is what makes a decoy or a stale estimate
                // cost an intercept instead of being decoration.
                Optional<ShipKinematics> targetKinematics = resolveTargetKinematics(target);
                if (targetKinematics.isPresent()) {
                    proximityThreatPoint =
                            Optional.of(targetKinematics.orElseThrow().frame().worldAnchor());
                }
                Optional<WorldPoint> believed = believedGuidancePoint(working, view);
                if (believed.isPresent()) {
                    guidancePoint = believed;
                } else if (working.guidanceAim().isEmpty() && targetKinematics.isPresent()) {
                    ShipKinematics kinematics = targetKinematics.orElseThrow();
                    guidancePoint = Optional.of(leadPredictedPoint(working,
                            kinematics.linearVelocityMetresPerSecond(),
                            kinematics.frame().worldAnchor()));
                }
                // else: no belief and no kinematics this tick -> coast, exactly like lost guidance.
            }
            // else: hasLostGuidance -> coast on the last heading (guidancePoint stays empty).
        }

        ProjectileState movedState = ProjectileMotionMath.integrate(working, guidancePoint, 1);
        Optional<ComponentGrade> flak = ProjectileTuning.flakGrade(working.tuning());
        if (flak.isPresent()) {
            // Issue #716: a flak shell's range budget is its fuse. The last tick's segment is cut at
            // the fuse point so neither the contact sweep nor the burst reaches past it.
            movedState = clampToFuse(working, movedState);
        }

        // The fuse before the range check: a round whose last tick in range crosses a hull hits it.
        if (tryDetonate(dimension, tick, working.position(), working.travelledMetres(),
                movedState, proximityThreatPoint, results)) {
            return;
        }

        if (ProjectileMotionMath.hasExceededRange(movedState)) {
            if (flak.isPresent()) {
                // FuseKind.TIMED: the shell flew its server-set fuse distance without meeting
                // anything, and bursts exactly there.
                burstFlak(dimension, tick, movedState, flak.orElseThrow(), movedState.position(),
                        Optional.empty(), Optional.empty(), FlakFuseTrigger.TIMED, results);
                return;
            }
            if (tryNullstarExpiryFuse(dimension, tick, movedState)) {
                return;
            }
            projectiles.remove(movedState.key());
            notifyMiss(new ProjectileMissEvent(movedState.key(), dimension, movedState.position(), tick));
            return;
        }
        projectiles.update(dimension, movedState);
        if (snapshotsThisTick(movedState, tick)) {
            notifySnapshot(new ProjectileSnapshotEvent(
                    movedState.key(), dimension, movedState.position(), movedState.velocity(), tick));
        }
    }

    /**
     * Whether this projectile's periodic snapshot falls on this tick.
     *
     * <p>The phase is offset by the projectile's own key rather than keyed on the tick alone. A
     * bare {@code tick % SNAPSHOT_INTERVAL_TICKS == 0} gives every live round the same phase, so
     * every round in the world snapshots on the same tick and then nothing snapshots for three —
     * the same total volume delivered as a burst four times its own average. Adding the key spreads
     * the rounds evenly across the interval, which is what makes the per-tick network cost this
     * plan's density acceptance criterion actually measures track the average rather than the
     * spike. Each round's own cadence is unchanged: exactly one snapshot every {@link
     * #SNAPSHOT_INTERVAL_TICKS} ticks, just not the same ticks as its neighbour's.
     *
     * <p>{@code Math.floorMod} rather than {@code %}: {@code ProjectileKey}'s value is only
     * documented as unique, not as positive, and a negative remainder would silently mean "never
     * snapshots".
     */
    private static boolean snapshotsThisTick(ProjectileState state, TickStamp tick) {
        return Math.floorMod(tick.tick() + state.key().value(), SNAPSHOT_INTERVAL_TICKS) == 0;
    }

    /**
     * @param previousPosition where the round was at the start of this tick, before integration
     * @return true when this projectile detonated (and was removed from the registry) this tick
     */
    private boolean tryDetonate(
            DimensionKey dimension,
            TickStamp tick,
            WorldPoint previousPosition,
            int previousTravelledMetres,
            ProjectileState movedState,
            Optional<WorldPoint> proximityThreatPoint,
            List<DamageResult<QueuedDamage>> results) {
        WarheadSpec warhead = movedState.tuning().warhead();
        long elapsedTicks = tick.tick() - movedState.spawnedAt().tick();
        double segmentLength = previousPosition.distanceTo(movedState.position());
        boolean armedAtStart = warhead.armed(elapsedTicks, previousTravelledMetres);
        ShipKey owner = movedState.ownerShip();
        Predicate<ShipKey> consideredShips = armedAtStart ? ship -> true : ship -> !ship.equals(owner);
        Optional<ShipSegmentSweep.FieldContact> field = ShipSegmentSweep.firstField(
                shipLocator, shipState, fields, dimension, previousPosition, movedState.position(),
                consideredShips);
        Optional<SweptContact> contact = sweptContact(
                dimension, previousPosition, movedState.position(), consideredShips);
        // A round can cross the 24 m clear-arm distance partway through a long tick. Its own
        // ship becomes eligible only at a contact reached after that crossing.
        if (!armedAtStart && armedAtContact(warhead, elapsedTicks, previousTravelledMetres,
                segmentLength, 1.0)) {
            Optional<ShipSegmentSweep.FieldContact> ownField = ShipSegmentSweep.firstField(
                    shipLocator, shipState, fields, dimension, previousPosition, movedState.position(),
                    owner::equals)
                    .filter(hit -> armedAtContact(warhead, elapsedTicks, previousTravelledMetres,
                            segmentLength, hit.entry()));
            if (ownField.isPresent()
                    && (field.isEmpty() || ownField.orElseThrow().entry() < field.orElseThrow().entry())) {
                field = ownField;
            }
            Optional<SweptContact> ownContact = sweptContact(
                    dimension, previousPosition, movedState.position(), owner::equals)
                    .filter(hit -> armedAtContact(warhead, elapsedTicks, previousTravelledMetres,
                            segmentLength, hit.entry()));
            if (ownContact.isPresent()
                    && (contact.isEmpty() || ownContact.orElseThrow().entry() < contact.orElseThrow().entry())) {
                contact = ownContact;
            }
        }
        Optional<WorldBlockImpactPort.Hit> worldHit = worldBlocks.firstHit(
                dimension, previousPosition, movedState.position());
        double fieldEntry = field.map(ShipSegmentSweep.FieldContact::entry).orElse(Double.POSITIVE_INFINITY);
        double hullEntry = contact.map(SweptContact::entry).orElse(Double.POSITIVE_INFINITY);
        if (worldHit.isPresent() && worldHit.orElseThrow().entry() < Math.min(fieldEntry, hullEntry)) {
            WorldBlockImpactPort.Hit hit = worldHit.orElseThrow();
            // The arming delay exists so a round cannot blow up on its own launcher, not to make it a ghost:
            // an unarmed round that meets terrain or a structure ten metres out still detonates there. What
            // stays a dud is an unreadable block (an unloaded chunk), and an unarmed torpedo or flak shell whose
            // blast would reach its own hull. An unarmed Nullstar goes off, and its wave spares its launcher.
            boolean armedAtWorld = armedAtContact(warhead, elapsedTicks, previousTravelledMetres,
                    segmentLength, hit.entry());
            boolean nullstarRound = ProjectileTuning.nullstarGrade(movedState.tuning()).isPresent();
            if (hit.blockType().isEmpty() || (!armedAtWorld && !nullstarRound
                    && !launcherClearOf(dimension, movedState, hit.point(), warhead.blastRadiusCells()))) {
                projectiles.remove(movedState.key());
                notifyWorldDud(new ProjectileWorldDudEvent(movedState.key(), dimension,
                        hit.point(), tick));
                return true;
            }
            Optional<ComponentGrade> flakGrade = ProjectileTuning.flakGrade(movedState.tuning());
            if (flakGrade.isPresent()) {
                burstFlak(dimension, tick, movedState, flakGrade.orElseThrow(), hit.point(), Optional.empty(),
                        Optional.of(hit), FlakFuseTrigger.CONTACT_WORLD, results);
                return true;
            }
            Optional<ComponentGrade> nullstar = ProjectileTuning.nullstarGrade(movedState.tuning());
            if (nullstar.isPresent()) {
                handNullstar(dimension, tick, movedState, nullstar.orElseThrow(), hit.point(), Optional.empty(),
                        new NullstarContactHook.Context(false,
                                armedAtWorld ? Optional.empty() : Optional.of(owner)));
                notifyImpact(new ProjectileImpactEvent(movedState.key(), dimension, hit.point(), tick, true));
                return true;
            }
            worldBlocks.explode(dimension, hit, warhead.blastRadiusCells(),
                    Math.min(warhead.energy(), MaterialProfile.MAX_ENERGY), movedState.provenance());
            projectiles.remove(movedState.key());
            notifyImpact(new ProjectileImpactEvent(movedState.key(), dimension, hit.point(), tick, true));
            return true;
        }
        // Every field and hull contact above is already another ship's, or the round's own ship once
        // it has armed (consideredShips and the own-ship merge enforce that), so whatever it met it
        // detonates on, however near the launch. The arming delay guards the launcher's own hull and
        // nothing else; an unarmed round that met a foreign ship at point blank used to end as a dud
        // with no warhead, which read in play as every weapon passing harmlessly into thin air.
        // A proximity fuse still waits to arm: its trigger needs no contact, so near its own hull it
        // could otherwise fire as it leaves the tube.
        boolean armed = armedAtContact(warhead, elapsedTicks, previousTravelledMetres, segmentLength, 1.0);
        if (field.isEmpty() && contact.isEmpty() && !armed) {
            return false;
        }
        double shipEntry = Math.min(fieldEntry, hullEntry);
        boolean armedAtShip = armedAtContact(warhead, elapsedTicks, previousTravelledMetres, segmentLength,
                Double.isFinite(shipEntry) ? shipEntry : 1.0);
        Optional<ComponentGrade> flakGrade = ProjectileTuning.flakGrade(movedState.tuning());
        if (flakGrade.isPresent()) {
            return tryFlakBurst(dimension, tick, previousPosition, movedState, flakGrade.orElseThrow(),
                    field, fieldEntry, contact, hullEntry, results);
        }
        ShipHandle handle;
        WorldPoint impact;
        if (field.isPresent() && fieldEntry <= hullEntry) {
            ShipSegmentSweep.FieldContact entered = field.orElseThrow();
            handle = entered.ship();
            impact = entered.strikePoint(previousPosition, movedState.position());
        } else if (contact.isPresent()) {
            handle = contact.orElseThrow().ship();
            impact = contact.orElseThrow().point();
        } else {
            Optional<ShipHandle> claimant =
                    shipLocator.shipManagingChunkAt(dimension, movedState.position());
            boolean proximityReady = claimant.isPresent()
                    && warhead.fuseKind() == FuseKind.PROXIMITY
                    && proximityThreatPoint.isPresent()
                    && ProjectileMotionMath.shouldDetonateProximity(
                            movedState, proximityThreatPoint.orElseThrow());
            if (!proximityReady) {
                return false;
            }
            handle = claimant.orElseThrow();
            impact = movedState.position();
        }
        Optional<ComponentGrade> nullstar = ProjectileTuning.nullstarGrade(movedState.tuning());
        if (nullstar.isPresent()) {
            // ADR-0151: a Nullstar never submits its own BLAST request. The detonation system
            // behind the hook spends the locked budget through shield, polarization, crew, armour
            // and the radial wave, binding frames itself.
            // A hull met with no holding face crossed first: the round was already inside her bubble.
            boolean fromInsideField = !(field.isPresent() && fieldEntry <= hullEntry);
            handNullstar(dimension, tick, movedState, nullstar.orElseThrow(), impact, Optional.of(handle),
                    new NullstarContactHook.Context(fromInsideField,
                            armedAtShip ? Optional.empty() : Optional.of(owner)));
            notifyImpact(new ProjectileImpactEvent(movedState.key(), dimension, impact, tick));
            return true;
        }
        Optional<Long> frameVersion = damage.boundFrameVersion(handle);
        if (frameVersion.isEmpty()) {
            // Frame not yet bound for this ship this tick; mirrors WeaponSystem.resolveFire's
            // identical early-exit rather than guessing at a version to submit against.
            return false;
        }
        DamageRequest request = new DamageRequest(
                handle,
                frameVersion.orElseThrow(),
                impact,
                // If an active field was crossed, this is the exact swept segment that entered
                // it. The shared boundary therefore classifies the physical entry face, even for
                // a guided round whose earlier flight followed a different curve.
                previousPosition,
                Optional.empty(),
                // WarheadSpec's own javadoc anticipates this clamp is the call site's job:
                // "bounded by MaterialProfile.MAX_ENERGY at the call site in ProjectileSystem, not
                // here". Without it, a future custom WarheadSpec above the ceiling would make
                // DamageRequest's own constructor throw instead of clamping to the max the damage
                // pipeline can accept.
                Math.min(warhead.energy(), MaterialProfile.MAX_ENERGY),
                NEUTRAL_FREQUENCY_DECI_GHZ,
                DamageKind.BLAST,
                DamageIngress.PRIMARY,
                warhead.blastRadiusCells(),
                0,
                causeRef(movedState.key()),
                // Minted by the damage pipeline against the struck ship, not the launch command's
                // own sequence: see DamageState.mintRequestSequence for the restart defect that
                // made the difference matter.
                damage.mintRequestSequence(handle),
                movedState.provenance())
                // A torpedo or a missile: what struck, for the shield's presentation only (ADR-0063, 2026-12-28).
                .withShieldSource(ShieldHitSource.of(ProjectileTuning.munitionOf(movedState.tuning())));
        if (field.isPresent() && fieldEntry <= hullEntry) {
            // ADR-0108 Amendment 2: where this round's own path meets her hull behind the face. The damage engine
            // sends what is left there only if this round collapses the face; otherwise the blast stays at the skin.
            long searchStarted = System.nanoTime();
            Optional<WorldPoint> carry = hullBehindTheSkin(dimension, handle, impact, previousPosition, movedState);
            carryNanos += System.nanoTime() - searchStarted;
            if (carry.isPresent()) {
                request = request.withCarryCentre(carry.orElseThrow());
            }
        }
        results.add(damage.submit(DamageOrigin.SERVER, request));
        projectiles.remove(movedState.key());
        notifyImpact(new ProjectileImpactEvent(movedState.key(), dimension, impact, tick));
        return true;
    }

    /**
     * The farthest, in metres, the search for the hull behind a struck face walks (ADR-0108 Amendment 2). The
     * Cosco's bubble stands a few hundred metres off her plating at its tips; past this a round's leftover is spent
     * at the skin, as it was before the amendment. It bounds the walk at {@code cellCapFor(MAX_CARRY_METRES)} cells.
     */
    static final double MAX_CARRY_METRES = 1_024.0;

    /**
     * The most cells the searches for the hull behind a struck face may read in one server tick (ADR-0108 Amendment
     * 2). A walk stops when the budget is spent; a round whose walk was cut short before it met her hull, or that
     * came after the budget was spent, carries nothing, and what it has left is spent at the skin.
     */
    static final long CARRY_CELLS_PER_TICK = 8_192L;

    /**
     * The centre of the first solid cell of the struck ship on the round's own path, from its strike point inside
     * her bubble to where that path leaves the bubble again, or no further than {@link #MAX_CARRY_METRES}.
     *
     * <p>Only the part of that path inside her block extent is walked, cell by cell through her live frame, so the
     * empty space between a capital bubble and her plating costs nothing, and a path that never enters her extent
     * reads no cell at all. The walk's cap is the clipped part's length in her own cells, not world metres. It runs
     * only on a tick a torpedo or missile went off on a holding face, and at most {@link #CARRY_CELLS_PER_TICK}
     * cells are read in one tick: a round past that budget carries nothing ({@link #carryBudgetRefusals}), and its
     * leftover is spent at the skin, as before the amendment.
     *
     * <p>Anything of another ship between the strike and that cell stops the carry: a cell of her hull, or a face of
     * hers that holds (a face that is down offers nothing to meet). The leftover is then spent at the skin too; it is
     * never moved onto the other ship ({@link #carryBlockedByAnotherShip}).
     *
     * <p>The point is a world point now; the damage engine keeps it in her own cells at submit, so a hull that moves
     * before the resolve is struck in the same cell.
     *
     * @return empty when the path leaves the bubble without meeting her hull (a near miss, a sparse hull), something
     *     of another ship stands on the way, the tick's budget is spent, or her frame, field or extent cannot be read
     */
    private Optional<WorldPoint> hullBehindTheSkin(
            DimensionKey dimension, ShipHandle handle, WorldPoint strike, WorldPoint previousPosition,
            ProjectileState movedState) {
        Optional<ShieldFieldLookup.Field> field = fields.fieldOf(handle.ship());
        ShipResult<ShipFrame> frame = shipState.frameOf(handle);
        if (field.isEmpty() || !frame.isAvailable()) {
            return Optional.empty();
        }
        WorldPoint to = movedState.position();
        double dx = to.x() - previousPosition.x();
        double dy = to.y() - previousPosition.y();
        double dz = to.z() - previousPosition.z();
        double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (!(length > 1.0e-9)) {
            WorldVector velocity = movedState.velocity();
            dx = velocity.x();
            dy = velocity.y();
            dz = velocity.z();
            length = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (!(length > 1.0e-9)) {
                return Optional.empty();
            }
        }
        ShipFrame live = frame.orElseThrow();
        ShieldBubbleShape bubble = ShieldBubbleShape.around(field.orElseThrow().geometry());
        WorldPoint far = new WorldPoint(strike.x() + dx / length * MAX_CARRY_METRES,
                strike.y() + dy / length * MAX_CARRY_METRES, strike.z() + dz / length * MAX_CARRY_METRES);
        ModelPoint from = live.toModel(strike);
        ModelPoint limit = live.toModel(far);
        Optional<double[]> span = bubble.segmentSpan(from, limit);
        double leavesBubble = span.map(found -> found[1]).orElse(0.0);
        if (!(leavesBubble > 1.0e-9)) {
            return Optional.empty();
        }
        ShipResult<BlockRegion> extent = blocks.extentOf(handle);
        if (!extent.isAvailable()) {
            return Optional.empty();
        }
        ModelPoint until = SegmentCellWalk.along(from, limit, leavesBubble);
        Optional<double[]> inside = SegmentCellWalk.spanWithin(from, until, extent.orElseThrow());
        if (inside.isEmpty()) {
            return Optional.empty();
        }
        ModelPoint walkFrom = SegmentCellWalk.along(from, until, inside.orElseThrow()[0]);
        ModelPoint walkTo = SegmentCellWalk.along(from, until, inside.orElseThrow()[1]);
        double modelLength = Math.sqrt(Math.pow(walkTo.x() - walkFrom.x(), 2)
                + Math.pow(walkTo.y() - walkFrom.y(), 2) + Math.pow(walkTo.z() - walkFrom.z(), 2));
        int cap = SegmentCellWalk.cellCapFor(modelLength);
        long left = CARRY_CELLS_PER_TICK - carryCellsThisTick;
        if (left <= 0) {
            carryBudgetRefusals++;
            return Optional.empty();
        }
        int allowed = (int) Math.min(cap, left);
        long before = carryCellsThisTick;
        Optional<SegmentCellWalk.Hit> hit;
        try {
            hit = SegmentCellWalk.firstSolid(walkFrom, walkTo, cell -> {
                carryCellsSampled++;
                carryCellsThisTick++;
                ShipResult<BlockSample> sample = blocks.sample(handle, cell);
                return sample.isAvailable() && OpenCells.holdsBlock(sample.orElseThrow());
            }, allowed);
        } catch (IllegalArgumentException outOfBlockIndexRange) {
            return Optional.empty();
        }
        if (hit.isEmpty()) {
            if (allowed < cap && carryCellsThisTick - before >= allowed) {
                // The budget ran out before the walk reached the end of her extent: whether her hull stood further
                // on is not known, so this round carries nothing.
                carryBudgetRefusals++;
            }
            return Optional.empty();
        }
        WorldPoint carry = live.toWorld(hit.orElseThrow().cell().centreInModel());
        Predicate<ShipKey> others = ship -> !ship.equals(handle.ship());
        if (ShipSegmentSweep.firstContactWithinExtents(shipLocator, shipState, blocks, dimension, strike, carry, others)
                .isPresent()
                || ShipSegmentSweep.firstField(shipLocator, shipState, fields, dimension, strike, carry, others)
                        .isPresent()) {
            carryBlockedByAnotherShip++;
            return Optional.empty();
        }
        return Optional.of(carry);
    }

    /**
     * A Nullstar that runs out of range still detonates when a solid stands within {@link
     * NullstarTuning#EXPIRY_FUSE_CELLS} ahead of it along its heading (design spec section 6.5): the
     * nearer of a foreign hull and a loaded world block. Otherwise the caller expires it as a miss.
     *
     * @return true when the round detonated and was removed
     */
    private boolean tryNullstarExpiryFuse(DimensionKey dimension, TickStamp tick, ProjectileState state) {
        Optional<ComponentGrade> nullstar = ProjectileTuning.nullstarGrade(state.tuning());
        double speed = state.velocity().length();
        if (nullstar.isEmpty() || speed <= 0.0) {
            return false;
        }
        WorldPoint from = state.position();
        WorldPoint to = from.plus(state.velocity().scaled(NullstarTuning.EXPIRY_FUSE_CELLS / speed));
        ShipKey owner = state.ownerShip();
        Optional<SweptContact> hull = sweptContact(dimension, from, to, ship -> !ship.equals(owner));
        Optional<WorldBlockImpactPort.Hit> world = worldBlocks.firstHit(dimension, from, to)
                .filter(hit -> hit.blockType().isPresent());
        double hullEntry = hull.map(SweptContact::entry).orElse(Double.POSITIVE_INFINITY);
        if (world.isPresent() && world.orElseThrow().entry() < hullEntry) {
            WorldPoint point = world.orElseThrow().point();
            handNullstar(dimension, tick, state, nullstar.orElseThrow(), point, Optional.empty());
            notifyImpact(new ProjectileImpactEvent(state.key(), dimension, point, tick, true));
            return true;
        }
        if (hull.isPresent()) {
            SweptContact met = hull.orElseThrow();
            // A round that runs out of range already inside her bubble never met her field, so none of its
            // detonation is charged to it (ADR-0064 Amendment 3). One still outside it is charged as usual.
            handNullstar(dimension, tick, state, nullstar.orElseThrow(), met.point(), Optional.of(met.ship()),
                    new NullstarContactHook.Context(insideBubbleOf(met.ship(), state.position()), Optional.empty()));
            notifyImpact(new ProjectileImpactEvent(state.key(), dimension, met.point(), tick));
            return true;
        }
        return false;
    }

    /**
     * Issue #716: an armed flak shell's fuse this tick. Proximity to any foreign hull cell bursts it at
     * the first point of its path where one lies within the class's proximity radius, unless a shield
     * face or hull cell meets the path earlier, which bursts it on contact there.
     *
     * @return true when the shell burst (and was removed)
     */
    private boolean tryFlakBurst(
            DimensionKey dimension, TickStamp tick, WorldPoint previousPosition, ProjectileState movedState,
            ComponentGrade grade, Optional<ShipSegmentSweep.FieldContact> field, double fieldEntry,
            Optional<SweptContact> contact, double hullEntry, List<DamageResult<QueuedDamage>> results) {
        double contactEntry = Math.min(fieldEntry, hullEntry);
        Optional<ProximityPoint> near = flakProximity(dimension, previousPosition, movedState, grade,
                Double.isFinite(contactEntry) ? contactEntry : 1.0);
        if (near.isPresent() && (!Double.isFinite(contactEntry) || near.orElseThrow().entry() < contactEntry)) {
            burstFlak(dimension, tick, movedState, grade, near.orElseThrow().point(), Optional.empty(),
                    Optional.empty(), FlakFuseTrigger.PROXIMITY, results);
            return true;
        }
        if (field.isPresent() && fieldEntry <= hullEntry) {
            ShipSegmentSweep.FieldContact entered = field.orElseThrow();
            WorldPoint at = entered.strikePoint(previousPosition, movedState.position());
            burstFlak(dimension, tick, movedState, grade, at,
                    Optional.of(new FlakBurstResolver.Struck(entered.ship(), at, previousPosition)),
                    Optional.empty(), FlakFuseTrigger.CONTACT_FIELD, results);
            return true;
        }
        if (contact.isPresent()) {
            SweptContact met = contact.orElseThrow();
            burstFlak(dimension, tick, movedState, grade, met.point(),
                    Optional.of(new FlakBurstResolver.Struck(met.ship(), met.point(), previousPosition)),
                    Optional.empty(), FlakFuseTrigger.CONTACT_HULL, results);
            return true;
        }
        return false;
    }

    /** Where along this tick's path a proximity fuse fired, as a fraction of the path. */
    private record ProximityPoint(WorldPoint point, double entry) {
    }

    /**
     * The first point of this tick's path, sampled at most one proximity radius apart and only up to
     * {@code limit}, at which a solid cell of a ship other than the shell's own lies within the
     * proximity radius. Bounded: only ships whose bounds meet the path's box grown by the radius are
     * searched, and each sample reads at most a {@code (2 ceil(p) + 1)^3} cube.
     */
    private Optional<ProximityPoint> flakProximity(
            DimensionKey dimension, WorldPoint from, ProjectileState movedState, ComponentGrade grade, double limit) {
        WorldPoint to = movedState.position();
        double radius = FlakTuning.of(grade).proximityRadiusMetres();
        WorldAabb box = new WorldAabb(dimension,
                new WorldPoint(Math.min(from.x(), to.x()) - radius, Math.min(from.y(), to.y()) - radius,
                        Math.min(from.z(), to.z()) - radius),
                new WorldPoint(Math.max(from.x(), to.x()) + radius, Math.max(from.y(), to.y()) + radius,
                        Math.max(from.z(), to.z()) + radius));
        if (Math.max(box.max().x() - box.min().x(), Math.max(box.max().y() - box.min().y(),
                box.max().z() - box.min().z())) > shipLocator.maxIntersectionEdgeMetres()) {
            return Optional.empty();
        }
        ShipResult<List<ShipHandle>> met = shipLocator.shipsIntersecting(box);
        if (!met.isAvailable()) {
            return Optional.empty();
        }
        List<ShipFrame> frames = new ArrayList<>();
        List<ShipHandle> handles = new ArrayList<>();
        for (ShipHandle handle : met.orElseThrow()) {
            if (handle.ship().equals(movedState.ownerShip())) {
                continue;
            }
            ShipResult<ShipFrame> frame = shipState.frameOf(handle);
            if (frame.isAvailable() && frame.orElseThrow().isUnitScale()) {
                frames.add(frame.orElseThrow());
                handles.add(handle);
            }
        }
        if (handles.isEmpty()) {
            return Optional.empty();
        }
        double length = from.distanceTo(to);
        int steps = Math.max(1, (int) Math.ceil(length / Math.max(0.5, radius)));
        int reach = (int) Math.ceil(radius);
        for (int step = 1; step <= steps; step++) {
            double fraction = (double) step / steps;
            if (fraction > limit) {
                break;
            }
            WorldPoint at = new WorldPoint(from.x() + (to.x() - from.x()) * fraction,
                    from.y() + (to.y() - from.y()) * fraction, from.z() + (to.z() - from.z()) * fraction);
            for (int i = 0; i < handles.size(); i++) {
                if (solidWithin(handles.get(i), frames.get(i).toModel(at), radius, reach)) {
                    return Optional.of(new ProximityPoint(at, fraction));
                }
            }
        }
        return Optional.empty();
    }

    private boolean solidWithin(ShipHandle handle, ModelPoint local, double radius, int reach) {
        BlockCell middle = local.containingCell();
        for (int dx = -reach; dx <= reach; dx++) {
            for (int dy = -reach; dy <= reach; dy++) {
                for (int dz = -reach; dz <= reach; dz++) {
                    BlockCell cell = middle.offset(dx, dy, dz);
                    ModelPoint centre = cell.centreInModel();
                    double ddx = Math.max(0.0, Math.abs(centre.x() - local.x()) - 0.5);
                    double ddy = Math.max(0.0, Math.abs(centre.y() - local.y()) - 0.5);
                    double ddz = Math.max(0.0, Math.abs(centre.z() - local.z()) - 0.5);
                    if (ddx * ddx + ddy * ddy + ddz * ddz > radius * radius) {
                        continue;
                    }
                    flakProximitySamples++;
                    ShipResult<BlockSample> sample;
                    try {
                        sample = blocks.sample(handle, cell);
                    } catch (IllegalArgumentException outOfBlockIndexRange) {
                        continue;
                    }
                    if (sample.isAvailable() && OpenCells.holdsBlock(sample.orElseThrow())) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * Cuts a flak shell's tick at its fuse distance, so a shell whose fuse falls partway through a tick
     * neither sweeps nor bursts past it.
     */
    private static ProjectileState clampToFuse(ProjectileState before, ProjectileState moved) {
        int fuse = moved.tuning().propulsion().maxRangeMetres();
        if (moved.travelledMetres() <= fuse) {
            return moved;
        }
        double speed = moved.velocity().length();
        double remaining = Math.max(0, fuse - before.travelledMetres());
        WorldPoint at = speed > 0.0
                ? before.position().plus(moved.velocity().scaled(remaining / speed))
                : before.position();
        return moved.withMotion(at, moved.velocity(), fuse);
    }

    /**
     * Removes a flak shell and resolves its burst through {@link FlakBurstResolver}: the shell is out of
     * the registry before any request is submitted, so one shell is one burst.
     */
    private void burstFlak(
            DimensionKey dimension, TickStamp tick, ProjectileState shell, ComponentGrade grade, WorldPoint centre,
            Optional<FlakBurstResolver.Struck> struck, Optional<WorldBlockImpactPort.Hit> terrain,
            FlakFuseTrigger trigger, List<DamageResult<QueuedDamage>> results) {
        projectiles.remove(shell.key());
        // Its own ship is splashed only by a shell that has armed: since 2026-11-21 an unarmed shell bursts on
        // whatever it meets, and the arming delay is what keeps a point-blank burst off its launcher. Judged from
        // the start of this tick's flight, so a shell that armed partway through it is still counted unarmed.
        long flownBefore = Math.max(0L, shell.travelledMetres() - (long) Math.ceil(shell.velocity().length()));
        boolean ownerEligible = shell.tuning().warhead().armed(tick.tick() - shell.spawnedAt().tick(), flownBefore);
        FlakBurstResolver.Resolution resolution = flakBursts.resolve(dimension, shell, grade, centre, struck,
                terrain.isPresent(), ownerEligible, causeRef(shell.key()));
        results.addAll(resolution.results());
        if (terrain.isPresent() && resolution.terrainEnergy() > 0) {
            worldBlocks.explodeTerrainShare(dimension, terrain.orElseThrow(),
                    shell.tuning().warhead().blastRadiusCells(),
                    resolution.terrainEnergy(), shell.provenance());
        }
        boolean shipHit = resolution.hits().stream().anyMatch(hit -> !hit.terrain());
        if (shipHit || resolution.personnelEnergy() > 0) {
            notifyImpact(new ProjectileImpactEvent(shell.key(), dimension, centre, tick));
        } else if (terrain.isPresent()) {
            notifyImpact(new ProjectileImpactEvent(shell.key(), dimension, centre, tick, true));
        } else {
            // An airburst that reached no hull is a miss for fire results: no false hit indicator.
            notifyMiss(new ProjectileMissEvent(shell.key(), dimension, centre, tick));
        }
        FlakBurstEvent event = new FlakBurstEvent(shell.key(), dimension, grade, centre, trigger, tick,
                resolution.hits(), shell.tuning().warhead().energy());
        effectHook.ifPresent(hook -> {
            try {
                hook.onFlakBurst(event);
            } catch (RuntimeException failed) {
                recordHookFailure();
            }
        });
    }

    // TODO(Task 9): detect a Nullstar from a munition kind carried on ProjectileState instead of
    // probing ProjectileTuning.nullstarGrade(tuning); the probe matches on tuning equality.
    /** Removes a Nullstar round and hands its locked budget to the contact hook. */
    private void handNullstar(
            DimensionKey dimension, TickStamp tick, ProjectileState state, ComponentGrade grade,
            WorldPoint impact, Optional<ShipHandle> struck) {
        handNullstar(dimension, tick, state, grade, impact, struck, NullstarContactHook.Context.ORDINARY);
    }

    private void handNullstar(
            DimensionKey dimension, TickStamp tick, ProjectileState state, ComponentGrade grade,
            WorldPoint impact, Optional<ShipHandle> struck, NullstarContactHook.Context context) {
        projectiles.remove(state.key());
        try {
            nullstarHook.onContact(state.key(), grade, state.tuning().warhead().energy(), dimension, impact,
                    state.velocity(), struck, state.provenance(), tick, context);
        } catch (RuntimeException failed) {
            if (nullstarHookFailures < Long.MAX_VALUE) {
                nullstarHookFailures++;
            }
        }
    }

    /** Whether a world point lies inside a ship's shield bubble; false when she has no field or no readable frame. */
    private boolean insideBubbleOf(ShipHandle ship, WorldPoint point) {
        Optional<ShieldFieldLookup.Field> field = fields.fieldOf(ship.ship());
        ShipResult<ShipFrame> frame = shipState.frameOf(ship);
        return field.isPresent() && frame.isAvailable() && frame.orElseThrow().isUnitScale()
                && ShieldBubbleShape.around(field.orElseThrow().geometry())
                        .contains(frame.orElseThrow().toModel(point));
    }

    /**
     * Whether a blast of {@code radiusCells} at {@code point} stays clear of the round's own ship and her crew. A
     * world warhead is a vanilla explosion, which hurts bodies out to twice its radius, and its shield ingress
     * charges any bubble whose skin lies within the radius, so the point must be farther than twice the radius,
     * plus a cell, from her block extent, and, when she carries a field and the point is outside her bubble, from
     * the bubble's skin too. The extent bounds every block she has, so this errs toward a dud. A launcher whose
     * frame or extent cannot be read is not known to be clear.
     */
    private boolean launcherClearOf(DimensionKey dimension, ProjectileState state, WorldPoint point, int radiusCells) {
        ShipResult<ShipHandle> handle = ships.resolve(state.ownerShip());
        if (!handle.isAvailable()) {
            // A launcher that is gone cannot be struck.
            return true;
        }
        ShipResult<ShipFrame> frame = shipState.frameOf(handle.orElseThrow());
        if (frame.isAvailable() && !frame.orElseThrow().dimension().equals(dimension)) {
            return true;
        }
        ShipResult<BlockRegion> extent = blocks.extentOf(handle.orElseThrow());
        if (!frame.isAvailable() || !extent.isAvailable() || !frame.orElseThrow().isUnitScale()) {
            return false;
        }
        ModelPoint local = frame.orElseThrow().toModel(point);
        BlockRegion box = extent.orElseThrow();
        double dx = Math.max(0.0, Math.max(box.min().x() - local.x(), local.x() - (box.max().x() + 1)));
        double dy = Math.max(0.0, Math.max(box.min().y() - local.y(), local.y() - (box.max().y() + 1)));
        double dz = Math.max(0.0, Math.max(box.min().z() - local.z(), local.z() - (box.max().z() + 1)));
        double reach = 2.0 * radiusCells + 1.0;
        if (dx * dx + dy * dy + dz * dz <= reach * reach) {
            return false;
        }
        Optional<ShieldFieldLookup.Field> field = fields.fieldOf(state.ownerShip());
        if (field.isEmpty()) {
            return true;
        }
        ShieldBubbleShape bubble = ShieldBubbleShape.around(field.orElseThrow().geometry());
        if (bubble.contains(local)) {
            return true;
        }
        return bubble.nearestSurfaceFromExterior(local)
                .map(skin -> skin.minus(local).length() > reach)
                .orElse(false);
    }

    private static boolean armedAtContact(
            WarheadSpec warhead,
            long elapsedTicks,
            int previousTravelledMetres,
            double segmentLength,
            double entry) {
        return elapsedTicks >= warhead.armDelayTicks()
                || previousTravelledMetres + segmentLength * entry >= WarheadSpec.CLEAR_ARM_METRES;
    }

    /**
     * The cause reference a round's detonation request carries, and the one identity a listener can
     * match that request to its round by.
     *
     * @param key the round
     * @return its cause reference
     */
    public static String causeRef(ProjectileKey key) {
        return "projectile:" + Objects.requireNonNull(key, "key");
    }

    /**
     * Where this tick's flight path first met a solid cell of any ship, if it met one.
     *
     * <p>Issue #108. The contact fuse used to sample the end-of-tick position only, so a round
     * whose per-tick travel exceeded a hull's thickness stepped over it. The path is now walked
     * cell by cell from the tick's start position to its end.
     *
     * <p><b>Which ships are tested.</b> Every ship whose world bounding box the path's pieces meet
     * ({@link ShipSegmentSweep}, which the beam walk shares), each then walked for real occupancy.
     * Sampling the path's claims every half metre was the first answer and Issue #226's review
     * retired it: that lookup names only the first ship holding a point, so overlapping boxes hid
     * one ship behind another.
     *
     * <p><b>The multi-cell rule.</b> When the path crosses several solid cells — two layers of
     * armour, or two ships — the detonation anchors at the <em>first</em> one in path order: the
     * cell whose boundary the segment crosses earliest, across every candidate ship. That is the
     * surface a physical round meets first; everything behind it is the warhead's blast radius's
     * business rather than the fuse's. The detonation is anchored at that cell's centre, so the
     * damage pipeline's own world-to-cell conversion lands on the cell the fuse chose even when the
     * ship moved between the frame it bound and this read.
     *
     * <p><b>Bounded.</b> {@link ShipSegmentSweep} caps each walk by the segment's length, which is
     * one tick's travel and therefore bounded by the munition's own top speed. Issue #226's beam
     * walks through the same sweep, so a round and a beam agree about which hull stood in the way.
     */
    private Optional<SweptContact> sweptContact(
            DimensionKey dimension, WorldPoint from, WorldPoint to, Predicate<ShipKey> consideredShips) {
        return ShipSegmentSweep.firstContact(
                        shipLocator, shipState, blocks, dimension, from, to, consideredShips)
                .map(contact -> new SweptContact(contact.ship(), contact.point(), contact.entry()));
    }

    /** The ship a swept path met first, the world point it met it at, and how far along it was. */
    private record SweptContact(ShipHandle ship, WorldPoint point, double entry) {
    }

    /**
     * Tells the registered presentation hook, if any, about one committed impact. A hook that
     * throws is swallowed and counted, exactly as {@code LauncherSystem.notifyLaunch} and
     * {@code ShieldPowerSystem}'s own hook notifications are.
     */
    private void notifyImpact(ProjectileImpactEvent event) {
        effectHook.ifPresent(hook -> {
            try {
                hook.onImpact(event);
            } catch (RuntimeException failed) {
                recordHookFailure();
            }
        });
    }

    /** Tells the presentation and result hooks about a round stopped by the ordinary world. */
    private void notifyWorldDud(ProjectileWorldDudEvent event) {
        effectHook.ifPresent(hook -> {
            try {
                hook.onWorldDud(event);
            } catch (RuntimeException failed) {
                recordHookFailure();
            }
        });
    }

    /** Tells the registered presentation hook, if any, about one committed miss. */
    private void notifyMiss(ProjectileMissEvent event) {
        effectHook.ifPresent(hook -> {
            try {
                hook.onMiss(event);
            } catch (RuntimeException failed) {
                recordHookFailure();
            }
        });
    }

    /**
     * Tells the registered presentation hook, if any, about one periodic in-flight snapshot. Only
     * called every {@link #SNAPSHOT_INTERVAL_TICKS} ticks per live projectile — see {@link
     * #addEffectHook}'s javadoc for the bounded-cadence reasoning.
     */
    private void notifySnapshot(ProjectileSnapshotEvent event) {
        effectHook.ifPresent(hook -> {
            try {
                hook.onSnapshot(event);
            } catch (RuntimeException failed) {
                recordHookFailure();
            }
        });
    }

    private void recordHookFailure() {
        if (effectHookFailures < Long.MAX_VALUE) {
            effectHookFailures++;
        }
    }

    private LockQualityView queryGuidance(ProjectileState state, TargetRef target, TickStamp tick) {
        ShipResult<ShipHandle> observerHandle = ships.resolve(state.ownerShip());
        if (!observerHandle.isAvailable()) {
            // The launching ship is no longer live (retired, or never tracked under this key).
            // Treated identically to a failed lock query: no guidance input this tick.
            return LockQualityView.none(target, tick);
        }
        return lockQuality.query(observerHandle.orElseThrow(), target, tick);
    }

    /**
     * The point a round steers at when its firing ship's lock has a belief to offer.
     *
     * <p>Empty when the provider models no knowledge — the scripted double the guided-weapon tests
     * use is deliberately one of those. Only a legacy centre shot may use its kinematics fallback.
     * Chosen points stay on the moving belief, with the attitude held at the shot's solution until
     * an observer can supply an earned orientation (ADR-0134 D6). A live frame can never update it.
     */
    private static Optional<WorldPoint> believedGuidancePoint(
            ProjectileState state, LockQualityView view) {
        if (view.believedPosition().isEmpty()) {
            return Optional.empty();
        }
        WorldVector believedVelocity = view.believedVelocity().orElse(WorldVector.ZERO);
        WorldPoint centre = view.believedPosition().orElseThrow();
        WorldPoint point = state.guidanceAim()
                .map(aim -> centre.plus(view.believedRotation().orElse(aim.orientation()).rotate(aim.offset())))
                .orElse(centre);
        return Optional.of(leadPredictedPoint(state, believedVelocity, point));
    }

    private Optional<ShipKinematics> resolveTargetKinematics(TargetRef target) {
        ShipResult<ShipHandle> targetHandle = ships.resolve(target.ship());
        if (!targetHandle.isAvailable()) {
            return Optional.empty();
        }
        ShipResult<ShipKinematics> kinematics = shipState.kinematicsOf(targetHandle.orElseThrow());
        return kinematics.isAvailable() ? Optional.of(kinematics.orElseThrow()) : Optional.empty();
    }

    private static WorldPoint leadPredictedPoint(
            ProjectileState state, WorldVector targetVelocity, WorldPoint targetPosition) {
        double distance = state.position().distanceTo(targetPosition);
        double maxSpeed = Math.max(1, state.tuning().propulsion().maxSpeedMetresPerTick());
        double leadTicks = Math.min(MAX_LEAD_TICKS, distance / maxSpeed);
        // targetVelocity is metres PER SECOND; leadTicks is a tick count. Converting to seconds
        // here is not optional — scaling a per-second velocity by a raw tick count overshoots the
        // true displacement by SERVER_TICKS_PER_SECOND-fold.
        double leadSeconds = leadTicks / SERVER_TICKS_PER_SECOND;
        return targetPosition.plus(targetVelocity.scaled(leadSeconds));
    }

    /**
     * Removes every live projectile a destroyed ship owns outright, rather than leaving
     * already-launched munitions to coast forever with no owner.
     *
     * <p>Gated on {@link ShipLifecycleState#RETIRED} specifically, not {@link
     * ShipLifecycleTransition#runsLifecycleFence()}: the fence also runs for a ship merely leaving
     * {@code ACTIVE} temporarily (for example {@code RECONCILING}), and a projectile is an
     * independent object once launched — it does not need its launcher to still be loaded to keep
     * flying. Only the ship's permanent tombstone transition removes its munitions, mirroring
     * {@code DamageEngine} and {@code PowerAllocationSystem}'s own {@code to() == RETIRED} gate for
     * teardown that must not run on a merely-temporary departure from {@code ACTIVE}.
     *
     * <p>No special handling is needed here for a <em>live</em> projectile that targets the ship
     * being retired: {@link #tick} already resolves a target's handle through {@link ShipDirectory}
     * every tick, and a retired ship is never resolvable through that port again, so guidance for
     * such a round falls back to the same "coast on the last heading" path an ordinary lock loss
     * takes — see {@code ProjectileSystemTest}'s ship-retirement case, which exists specifically to
     * confirm this holds rather than assume it.
     *
     * @param transition the lifecycle movement
     */
    @Override
    public void onLifecycleTransition(ShipLifecycleTransition transition) {
        Objects.requireNonNull(transition, "transition");
        if (transition.to() != ShipLifecycleState.RETIRED) {
            return;
        }
        ShipKey retiredShip = transition.after().ship();
        for (ProjectileState owned : projectiles.ownedByShip(retiredShip)) {
            projectiles.remove(owned.key());
        }
    }
}
