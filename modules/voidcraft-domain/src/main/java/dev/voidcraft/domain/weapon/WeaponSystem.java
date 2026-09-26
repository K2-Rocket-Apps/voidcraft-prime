package dev.voidcraft.domain.weapon;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.damage.DamageEngine;
import dev.voidcraft.domain.damage.ServerAutomationActors;
import dev.voidcraft.domain.station.StationAttackPrincipal;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.damage.DamageIngress;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.DamageResult;
import dev.voidcraft.model.damage.QueuedDamage;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.weapon.WeaponExtension;
import dev.voidcraft.model.weapon.WeaponFault;
import dev.voidcraft.model.weapon.WeaponFaultCode;
import dev.voidcraft.model.weapon.WeaponPowerHeatMath;
import dev.voidcraft.model.weapon.WeaponResult;
import dev.voidcraft.model.weapon.WeaponState;
import dev.voidcraft.model.weapon.WeaponTickResult;
import dev.voidcraft.model.weapon.WeaponTuning;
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
    private final PowerAllocationSystem allocation;
    private final DamageEngine damage;
    private final ShipStatePort shipState;
    private final ShipBlockPort blocks;
    private final Optional<WeaponFireEffectHook> hook;
    private final ServerAutomationActors automationActors;
    private final Map<ShipKey, List<PendingFire>> pendingFires = new LinkedHashMap<>();
    private long fireHookFailures;

    public WeaponSystem(
            ComponentRegistry components,
            PowerAllocationSystem allocation,
            DamageEngine damage,
            ShipStatePort shipState,
            ShipBlockPort blocks,
            Optional<WeaponFireEffectHook> hook) {
        this(components, allocation, damage, shipState, blocks, hook,
                new ServerAutomationActors());
    }

    public WeaponSystem(
            ComponentRegistry components, PowerAllocationSystem allocation,
            DamageEngine damage, ShipStatePort shipState, ShipBlockPort blocks,
            Optional<WeaponFireEffectHook> hook, ServerAutomationActors automationActors) {
        this.components = Objects.requireNonNull(components, "components");
        this.allocation = Objects.requireNonNull(allocation, "allocation");
        this.damage = Objects.requireNonNull(damage, "damage");
        this.shipState = Objects.requireNonNull(shipState, "shipState");
        this.blocks = Objects.requireNonNull(blocks, "blocks");
        this.hook = Objects.requireNonNull(hook, "hook");
        this.automationActors = Objects.requireNonNull(automationActors, "automationActors");
    }

    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public void declareDemand(ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        for (ComponentRecord record : operationalMounts(ship.ship())) {
            WeaponExtension extension = extensionOf(record);
            int demand = WeaponPowerHeatMath.demand(extension.state(), tuningFor(extension));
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
            WeaponTuning tuning = tuningFor(extension);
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
            } else {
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
                Optional.empty(), sequence, tick);
    }

    /** Captures an already-resolved server actor with the shot before P7 raycast. */
    public WeaponResult<Void> requestFire(
            WeaponCommandOrigin origin, ShipHandle ship, ComponentKey weapon,
            ModelVector aimDirectionModel, StationAttackPrincipal principal,
            long sequence, TickStamp tick) {
        DamageProvenance provenance = Objects.requireNonNull(principal, "principal").provenance();
        return requestFire(origin, ship, weapon, aimDirectionModel,
                Optional.of(provenance), sequence, tick);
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
        return requestFire(origin, ship, weapon, aimDirectionModel, actor, sequence, tick);
    }

    private WeaponResult<Void> requestFire(
            WeaponCommandOrigin origin, ShipHandle ship, ComponentKey weapon,
            ModelVector aimDirectionModel, Optional<DamageProvenance> provenance,
            long sequence, TickStamp tick) {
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
        if (provenance.isPresent() && !provenance.orElseThrow().sourceShip().equals(ship.ship())) {
            return WeaponResult.unavailable(new WeaponFault(
                    WeaponFaultCode.WEAPON_UNKNOWN, "attacker source ship mismatch"));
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
        WeaponTuning tuning = tuningFor(extension);
        double angleMilliDegrees = angleBetweenMilliDegrees(record.placement().forward(), aimDirectionModel);
        if (angleMilliDegrees > tuning.arcToleranceMilliDegrees()) {
            return WeaponResult.unavailable(new WeaponFault(
                    WeaponFaultCode.OUT_OF_ARC, angleMilliDegrees + "/" + tuning.arcToleranceMilliDegrees()));
        }
        WeaponResult<WeaponState> fired = WeaponPowerHeatMath.fire(extension.state(), tuning);
        if (!fired.isAvailable()) {
            return WeaponResult.unavailable(fired.fault().orElseThrow());
        }
        components.update(
                record.key(), ship.ship(), record.revision(), record.health(), record.operatingState(),
                Optional.of(extension.withState(fired.orElseThrow())), ComponentCause.EXPLICIT_MUTATION, tick);
        pendingFires.computeIfAbsent(ship.ship(), ignored -> new ArrayList<>())
                .add(new PendingFire(ship, weapon, aimDirectionModel, tuning.maxRangeCells(),
                        extension.frequencyDeciGhz(), tuning.shotEnergyCost(), sequence,
                        provenance));
        return WeaponResult.available(null);
    }

    /**
     * Resolves this ship's fire requests queued by {@link #requestFire} earlier this tick: casts
     * each ray against the current frame and, on a hit, submits a {@code DamageRequest}.
     *
     * @param ship the ship to resolve
     * @param tick the resolving tick
     * @return the submission outcome for each fire request that reached a solid cell, in queue order
     */
    @CalledIn(TickPhase.P7_RESOLVE_INTERACTIONS)
    public List<DamageResult<QueuedDamage>> resolveFire(ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        List<PendingFire> queued = pendingFires.remove(ship.ship());
        if (queued == null || queued.isEmpty()) {
            return List.of();
        }
        ShipResult<ShipFrame> frame = shipState.frameOf(ship);
        if (!frame.isAvailable()) {
            return List.of();
        }
        Optional<Long> frameVersion = damage.boundFrameVersion(ship);
        if (frameVersion.isEmpty()) {
            return List.of();
        }
        List<DamageResult<QueuedDamage>> submitted = new ArrayList<>();
        for (PendingFire fire : queued) {
            if (!fire.source().equals(ship)) {
                continue;
            }
            ComponentResult<ComponentRecord> lookup = components.get(fire.weapon(), ship.ship());
            if (!lookup.isAvailable()) {
                continue;
            }
            ComponentRecord record = lookup.orElseThrow();
            if (record.operatingState() != ComponentOperatingState.OPERATIONAL
                    && record.operatingState() != ComponentOperatingState.DEGRADED) {
                // The mount that queued this shot in P3 was destroyed or went inoperative before
                // P7 — most commonly this tick's own P6 overheat self-damage. The resource cost
                // was already spent when the shot was queued; it is not refunded here.
                continue;
            }
            WeaponExtension extension = extensionOf(record);
            ModelPoint originModel = record.placement().cell().centreInModel();
            Optional<WeaponRaycast.Hit> hit = WeaponRaycast.cast(
                    blocks, ship, frame.orElseThrow(), originModel, fire.aimDirectionModel(),
                    fire.maxRangeCells());
            ModelPoint endpointModel = hit.map(WeaponRaycast.Hit::localImpact)
                    .orElseGet(() -> missEndpoint(originModel, fire.aimDirectionModel(), fire.maxRangeCells()));
            notifyFire(new WeaponFireEvent(
                    ship.ship(), fire.weapon(), extension.kind(), originModel, endpointModel,
                    hit.isPresent(), tick, fire.sequence()));
            if (hit.isEmpty()) {
                continue;
            }
            WeaponRaycast.Hit resolved = hit.orElseThrow();
            DamageRequest request = new DamageRequest(
                    ship, frameVersion.orElseThrow(), resolved.worldImpact(),
                    Optional.of(frame.orElseThrow().toWorld(fire.aimDirectionModel())),
                    fire.shotEnergyCost(), fire.frequencyDeciGhz(), DamageKind.RAY, DamageIngress.EXTERNAL,
                    0, fire.maxRangeCells(), "weapon:" + fire.weapon(),
                    // Minted against the struck ship rather than the fire command's sequence; see
                    // DamageState.mintRequestSequence.
                    damage.mintRequestSequence(ship),
                    fire.provenance());
            submitted.add(damage.submit(DamageOrigin.SERVER, request));
        }
        return submitted;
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

    private static WeaponTuning tuningFor(WeaponExtension extension) {
        return WeaponTuning.forKind(extension.kind());
    }

    private static double angleBetweenMilliDegrees(ModelVector a, ModelVector b) {
        double cos = a.dot(b) / (a.length() * b.length());
        double clamped = Math.max(-1.0, Math.min(1.0, cos));
        return Math.toDegrees(Math.acos(clamped)) * 1000.0;
    }

    private record PendingFire(
            ShipHandle source, ComponentKey weapon, ModelVector aimDirectionModel, int maxRangeCells,
            int frequencyDeciGhz, int shotEnergyCost, long sequence,
            Optional<DamageProvenance> provenance) {
    }
}
