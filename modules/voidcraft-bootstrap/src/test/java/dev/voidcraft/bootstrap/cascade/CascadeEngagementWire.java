package dev.voidcraft.bootstrap.cascade;

import dev.voidcraft.adapter.fabric.cascade.CascadeWire;
import dev.voidcraft.adapter.fabric.projectile.ProjectileEventKind;
import dev.voidcraft.adapter.fabric.projectile.ProjectileEventPacket;
import dev.voidcraft.adapter.fabric.projectile.ProjectileSnapshotPacket;
import dev.voidcraft.adapter.fabric.shield.ShieldImpactBroadcast;
import dev.voidcraft.adapter.fabric.weapon.WeaponFirePacket;
import dev.voidcraft.bootstrap.sensor.ScienceReports;
import dev.voidcraft.bootstrap.shield.ShieldImpactBroadcastHook;
import dev.voidcraft.contract.alert.ShipAlertProjection;
import dev.voidcraft.contract.atmosphere.DecompressionShipProjection;
import dev.voidcraft.contract.bridge.BridgeReadoutProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.domain.projectile.ProjectileEffectHook;
import dev.voidcraft.domain.projectile.ProjectileImpactEvent;
import dev.voidcraft.domain.projectile.ProjectileLaunchEvent;
import dev.voidcraft.domain.projectile.ProjectileMissEvent;
import dev.voidcraft.domain.projectile.ProjectileSnapshotEvent;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.domain.shield.ShieldFailureEffectHook;
import dev.voidcraft.domain.shield.ShieldFailureEvent;
import dev.voidcraft.domain.shield.ShieldImpactEvent;
import dev.voidcraft.domain.weapon.WeaponFireEvent;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.sensor.DecayPolicy;
import dev.voidcraft.model.sensor.ScanThresholds;
import dev.voidcraft.model.sensor.SensorSuiteMath;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.replication.alert.ShipAlertCoordinator;
import dev.voidcraft.replication.alert.ShipAlertEntitlements;
import dev.voidcraft.replication.atmosphere.DecompressionEntitlements;
import dev.voidcraft.replication.atmosphere.DecompressionReplicationCoordinator;
import dev.voidcraft.replication.bridge.BridgeReadoutCoordinator;
import dev.voidcraft.replication.bridge.BridgeReadoutEntitlements;
import dev.voidcraft.replication.bridge.BridgeReadoutSources;
import dev.voidcraft.replication.lock.LockProjector;
import dev.voidcraft.replication.sensor.ContactProjector;
import dev.voidcraft.replication.sensor.ScienceProjector;
import dev.voidcraft.replication.sensor.ScienceReportCadence;
import dev.voidcraft.replication.tactical.TacticalReadinessCoordinator;
import dev.voidcraft.bootstrap.bridge.ShipSystemsWiring;
import dev.voidcraft.replication.systems.ShipSystemsCoordinator;
import dev.voidcraft.replication.systems.ShipSystemsSources;
import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import dev.voidcraft.domain.targeting.TargetSolutionTuning;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * What each crew member's client is sent during Issue #171's engagement, in real encoded bytes.
 *
 * <p>Every channel a seated crew member receives in a fight is published here the way its shipped
 * hook publishes it — the same entitlement rule, the same coordinator or cadence, the same interest
 * sphere, and the shipped codec for the bytes ({@link CascadeWire} only delegates). What the hooks
 * add that this cannot is a live connection's {@code canSend}; what it adds that they do not is a
 * ledger per seat. Nothing here decides anything the fight depends on: it reads committed state after
 * the commit, in P9, and the fight is the same with it attached or not
 * ({@code CascadeEngagementBudgetTest} asserts that).
 *
 * <p>Nine channels: the Science report, the bridge readout, Issue #162's Tactical readiness
 * report, ADR-0061's whole-ship systems display, Issue #161's ship alerts, the decompression state,
 * shield impacts, weapon-fire tracers, and
 * projectile snapshots and events. Not measured, and named rather than hidden: hull impact sparks
 * ({@code HullImpactBroadcastHook} needs a live server to resolve struck systems), thruster plumes,
 * point-defense volleys (neither ship fits a mount), and Valkyrien Skies' own traffic, which ADR-0003
 * D5 excludes from the budget anyway.
 */
final class CascadeEngagementWire {

    /** One wire channel. */
    enum Channel {
        SCIENCE,
        BRIDGE_READOUT,
        SHIP_ALERTS,
        DECOMPRESSION,
        TACTICAL_READINESS,
        SHIP_SYSTEMS,
        SHIELD_IMPACT,
        WEAPON_FIRE,
        PROJECTILE
    }

    private final CascadeHarness harness;
    private final CascadeCombat combat;
    private final ContactProjector contactProjector = new ContactProjector(DecayPolicy.DEFAULT);
    private final ScienceProjector scienceProjector = new ScienceProjector(ScanThresholds.DEFAULT);
    private final LockProjector lockProjector = new LockProjector();
    private final ScienceReportCadence scienceCadence = new ScienceReportCadence();
    private final BridgeReadoutCoordinator bridgeCoordinator = new BridgeReadoutCoordinator();
    private final TacticalReadinessCoordinator readinessCoordinator = new TacticalReadinessCoordinator();
    private final ShipSystemsCoordinator systemsCoordinator = new ShipSystemsCoordinator();
    private final ShipSystemsSources systemsSources;
    private final ShipAlertCoordinator alertCoordinator = new ShipAlertCoordinator();
    private final DecompressionReplicationCoordinator decompressionCoordinator =
            new DecompressionReplicationCoordinator();
    private final BridgeReadoutSources bridgeSources;

    private final Map<Long, EnumMap<Channel, Long>> openTick = new LinkedHashMap<>();
    private final Map<Long, List<Long>> bytesPerTick = new LinkedHashMap<>();
    private final Map<Long, EnumMap<Channel, Long>> totals = new LinkedHashMap<>();
    private int weaponEventsSeen;
    private int ticks;

    CascadeEngagementWire(CascadeHarness harness) {
        this.harness = harness;
        this.combat = harness.combat;
        this.bridgeSources = new BridgeReadoutSources(
                harness.alerts, harness.helm, harness.registry, harness.reactors,
                combat.protocol, combat.stations, actor -> Optional.of("crew-" + actor.value()),
                harness.shields, harness.hazards, combat.repairs, harness.shieldPower::last);
        this.systemsSources = ShipSystemsWiring.sources(
                harness.registry, harness.shields, harness.power, harness.allocation, harness.reactors,
                harness.gas, harness.atmosphere, harness.world.directory(), harness.world.blocks(),
                harness.damageState);
        harness.addShieldEffectHook(new ShieldFailureEffectHook() {
            @Override
            public void onShieldImpact(ShieldImpactEvent event) {
                shieldImpact(event);
            }

            @Override
            public void onShieldFailure(ShieldFailureEvent event) {
            }
        });
        harness.addProjectileEffectHook(new ProjectileEffectHook() {
            @Override
            public void onSnapshot(ProjectileSnapshotEvent event) {
                world(event.dimension(), event.position(), CascadeWire.encodeProjectileSnapshot(
                        new ProjectileSnapshotPacket.Payload(event.key().value(),
                                event.position().x(), event.position().y(), event.position().z(),
                                (float) event.velocity().x(), (float) event.velocity().y(),
                                (float) event.velocity().z())), Channel.PROJECTILE);
            }

            @Override
            public void onImpact(ProjectileImpactEvent event) {
                projectileEvent(event.dimension(), event.position(), event.key().value(), ProjectileEventKind.IMPACT);
            }

            @Override
            public void onMiss(ProjectileMissEvent event) {
                projectileEvent(event.dimension(), event.lastPosition(), event.key().value(), ProjectileEventKind.MISS);
            }
        });
        combat.launchHooks.add(new ProjectileEffectHook() {
            @Override
            public void onLaunch(ProjectileLaunchEvent event) {
                projectileEvent(event.dimension(), event.position(), event.key().value(), ProjectileEventKind.LAUNCH);
            }
        });
        harness.addReplicationHook(this::publish);
    }

    // -----------------------------------------------------------------
    // P9: everything published per seat, then the tick is closed
    // -----------------------------------------------------------------

    private void publish(TickStamp tick) {
        weaponFire();
        Set<Long> sentScience = science(tick);
        List<ShipKey> ships = new ArrayList<>();
        harness.world.directory().activeShips().forEach(handle -> ships.add(handle.ship()));
        Map<ShipKey, List<BridgeReadoutCoordinator.Observer>> bridgeFrame = new LinkedHashMap<>();
        for (ShipKey ship : ships) {
            bridgeFrame.put(ship, BridgeReadoutEntitlements.observersOf(combat.protocol, ship, this::online));
        }
        Set<Long> sentReadout = new HashSet<>();
        bridgeCoordinator.publish(bridgeSources, bridgeFrame, tick, new BridgeReadoutCoordinator.Sink() {
            @Override
            public boolean send(long observerId, ShipKey ship, BridgeReadoutProjection projection) {
                add(observerId, Channel.BRIDGE_READOUT,
                        CascadeWire.encodeBridgeReadout(ship.value(), projection).length);
                sentReadout.add(observerId);
                return true;
            }

            @Override
            public boolean clear(long observerId, ShipKey ship) {
                add(observerId, Channel.BRIDGE_READOUT, CascadeWire.encodeBridgeReadoutClear(ship.value()).length);
                return true;
            }
        }, sentScience::contains);
        // Issue #162's readiness report rides the bridge frame, behind the same Science hold-back,
        // exactly as BridgeReadoutReplicationHook publishes it.
        readinessCoordinator.publish(harness.registry, harness.allocation::last, bridgeFrame, tick,
                new TacticalReadinessCoordinator.Sink() {
                    @Override
                    public boolean send(long observerId, ShipKey ship, TacticalReadinessProjection report) {
                        add(observerId, Channel.TACTICAL_READINESS,
                                CascadeWire.encodeTacticalReadiness(ship.value(), report).length);
                        return true;
                    }

                    @Override
                    public boolean clear(long observerId, ShipKey ship) {
                        add(observerId, Channel.TACTICAL_READINESS,
                                CascadeWire.encodeTacticalReadinessClear(ship.value()).length);
                        return true;
                    }
                }, sentScience::contains);
        // ADR-0061's whole-ship systems display rides the same frame, held back behind a Science report
        // or a readout sent this tick, as the hook publishes it; only a seat holding COMMAND is sent it.
        systemsCoordinator.publish(systemsSources, bridgeFrame, tick, new ShipSystemsCoordinator.Sink() {
            @Override
            public boolean send(long observerId, ShipKey ship, ShipSystemsProjection projection) {
                add(observerId, Channel.SHIP_SYSTEMS, CascadeWire.encodeShipSystems(ship.value(), projection).length);
                return true;
            }

            @Override
            public boolean clear(long observerId, ShipKey ship) {
                add(observerId, Channel.SHIP_SYSTEMS, CascadeWire.encodeShipSystemsClear(ship.value()).length);
                return true;
            }
        }, observer -> sentScience.contains(observer) || sentReadout.contains(observer));
        alertCoordinator.publish(ship -> combat.shipAlerts.view(ship, tick),
                ShipAlertEntitlements.frame(combat.protocol, ships, combat.aboard(), this::online), tick.tick(),
                new ShipAlertCoordinator.Sink() {
                    @Override
                    public boolean send(long observerId, ShipKey ship, ShipAlertProjection projection) {
                        add(observerId, Channel.SHIP_ALERTS,
                                CascadeWire.encodeShipAlerts(ship.value(), projection).length);
                        return true;
                    }

                    @Override
                    public boolean clear(long observerId, ShipKey ship) {
                        add(observerId, Channel.SHIP_ALERTS, CascadeWire.encodeShipAlertsClear(ship.value()).length);
                        return true;
                    }
                });
        decompressionCoordinator.publish(harness.decompression,
                Map.of(harness.ship,
                        DecompressionEntitlements.observersOf(combat.protocol, harness.ship, this::online)),
                new DecompressionReplicationCoordinator.Sink() {
                    @Override
                    public boolean send(long observerId, ShipKey ship, DecompressionShipProjection projection) {
                        add(observerId, Channel.DECOMPRESSION,
                                CascadeWire.encodeDecompression(ship.value(), projection).length);
                        return true;
                    }

                    @Override
                    public boolean clear(long observerId, ShipKey ship) {
                        add(observerId, Channel.DECOMPRESSION,
                                CascadeWire.encodeDecompressionClear(ship.value()).length);
                        return true;
                    }
                });
        closeTick();
    }

    /** The Science report, built exactly as ScienceReplicationHook builds it, behind its cadence. */
    private Set<Long> science(TickStamp tick) {
        Set<Long> sent = new LinkedHashSet<>();
        Set<Long> active = new LinkedHashSet<>();
        for (ObserverKnowledge knowledge : harness.knowledge.all()) {
            long actor = knowledge.context().actor().value();
            active.add(actor);
            ScienceProjection report = ScienceReports.reportOf(
                    contactProjector, scienceProjector, lockProjector, harness.targetSolutions,
                    harness.targetDesignations, Optional.of(harness.lockRegistry),
                    ship -> SensorSuiteMath.assess(harness.sensorSuites.contributionsOf(
                            ship, harness.sensorSweep.runtime())).map(assessment -> assessment.capability()),
                    ship -> 0, combat.pointDefense::modeCounts, knowledge, tick,
                    TargetSolutionTuning.DEFAULT.analysisFreshTicks());
            if (!online(actor) || !scienceCadence.due(actor, report, tick.tick())) {
                continue;
            }
            add(actor, Channel.SCIENCE, CascadeWire.encodeScienceReport(report).length);
            scienceCadence.sent(actor, report, tick.tick());
            sent.add(actor);
        }
        scienceCadence.retain(active);
        return sent;
    }

    private void weaponFire() {
        List<WeaponFireEvent> events = harness.weaponFireEvents;
        for (; weaponEventsSeen < events.size(); weaponEventsSeen++) {
            WeaponFireEvent event = events.get(weaponEventsSeen);
            ShipFrame frame = harness.world.frameOf(event.ship());
            byte[] wire = CascadeWire.encodeWeaponFire(new WeaponFirePacket.Payload(
                    event.ship().value(), event.kind().ordinal(), event.hit(),
                    event.originModel().x(), event.originModel().y(), event.originModel().z(),
                    event.endpointModel().x(), event.endpointModel().y(), event.endpointModel().z()));
            world(frame.dimension(), frame.toWorld(event.originModel()), wire, Channel.WEAPON_FIRE);
        }
    }

    private void shieldImpact(ShieldImpactEvent event) {
        if (!ShieldImpactBroadcastHook.broadcasts(event.severity())) {
            return;
        }
        ShipFrame frame = harness.world.frameOf(event.ship());
        byte[] wire = CascadeWire.encodeImpact(ShieldImpactBroadcastHook.payloadFor(
                event.ship().value(), event.anchor(), event.severity(), event.collapsed(),
                dev.voidcraft.model.shield.ShieldPresentationTransition.IMPACT, event.colour()));
        world(frame.dimension(), frame.toWorld(event.anchor().point()), wire, Channel.SHIELD_IMPACT);
    }

    private void projectileEvent(DimensionKey dimension, WorldPoint at, long key, ProjectileEventKind kind) {
        world(dimension, at, CascadeWire.encodeProjectileEvent(new ProjectileEventPacket.Payload(
                key, (byte) kind.ordinal(), (byte) 0, at.x(), at.y(), at.z())), Channel.PROJECTILE);
    }

    /** A world-space event: every online seat inside the shipped 192 m interest sphere is sent it. */
    private void world(DimensionKey dimension, WorldPoint at, byte[] wire, Channel channel) {
        for (CascadeCombat.Seat seat : combat.seats.values()) {
            ShipFrame frame = harness.world.frameOf(seat.ship());
            if (!frame.dimension().equals(dimension)) {
                continue;
            }
            WorldPoint standing = frame.toWorld(seat.station().cell().centreInModel());
            if (ShieldImpactBroadcast.withinInterest(at.x(), at.y(), at.z(),
                    standing.x(), standing.y(), standing.z())) {
                add(seat.actor().value(), channel, wire.length);
            }
        }
    }

    private boolean online(long actor) {
        return combat.seats.containsKey(new ActorKey(actor));
    }

    private void add(long actor, Channel channel, long bytes) {
        openTick.computeIfAbsent(actor, ignored -> new EnumMap<>(Channel.class)).merge(channel, bytes, Long::sum);
        totals.computeIfAbsent(actor, ignored -> new EnumMap<>(Channel.class)).merge(channel, bytes, Long::sum);
    }

    private void closeTick() {
        for (CascadeCombat.Seat seat : combat.seats.values()) {
            long actor = seat.actor().value();
            long bytes = openTick.getOrDefault(actor, new EnumMap<>(Channel.class)).values().stream()
                    .mapToLong(Long::longValue).sum();
            bytesPerTick.computeIfAbsent(actor, ignored -> new ArrayList<>()).add(bytes);
        }
        openTick.clear();
        ticks++;
    }

    // -----------------------------------------------------------------
    // Reading the ledger
    // -----------------------------------------------------------------

    /** Every seat's bytes on each tick it was seated, in order. */
    Map<Long, List<Long>> bytesPerTick() {
        return bytesPerTick;
    }

    /** Every seat's total bytes on each channel. */
    Map<Long, EnumMap<Channel, Long>> totals() {
        return totals;
    }

    int ticks() {
        return ticks;
    }

    /**
     * One seat's bytes per one-second window of twenty ticks, so the ADR-0003 D5 per-second budgets
     * are compared with a per-second figure rather than a per-tick one scaled.
     */
    static long[] perSecond(List<Long> perTick) {
        int windows = perTick.size() / 20;
        long[] seconds = new long[windows];
        for (int window = 0; window < windows; window++) {
            long sum = 0L;
            for (int i = 0; i < 20; i++) {
                sum += perTick.get(window * 20 + i);
            }
            seconds[window] = sum;
        }
        return seconds;
    }
}
