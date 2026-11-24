package dev.voidcraft.domain.station;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.BoundedInvalidationQueue;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.damage.DamageEngine;
import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.domain.firecontrol.FireResultLedger;
import dev.voidcraft.domain.firecontrol.SeatAim;
import dev.voidcraft.domain.firecontrol.SeatContacts;
import dev.voidcraft.domain.firecontrol.WeaponBankIndex;
import dev.voidcraft.domain.launcher.LauncherSystem;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.projectile.ProjectileEffectHook;
import dev.voidcraft.domain.projectile.ProjectileImpactEvent;
import dev.voidcraft.domain.projectile.ProjectileInterceptEvent;
import dev.voidcraft.domain.projectile.ProjectileLaunchEvent;
import dev.voidcraft.domain.projectile.ProjectileMissEvent;
import dev.voidcraft.domain.projectile.ProjectileRegistry;
import dev.voidcraft.domain.projectile.ProjectileSystem;
import dev.voidcraft.domain.projectile.ProjectileWorldDudEvent;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.domain.ship.NoForeignShips;
import dev.voidcraft.domain.ship.ShieldFieldLookup;
import dev.voidcraft.domain.weapon.NullstarLaunch;
import dev.voidcraft.domain.weapon.WeaponCommandOrigin;
import dev.voidcraft.domain.weapon.WeaponShotObserver;
import dev.voidcraft.domain.weapon.WeaponSystem;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.firecontrol.AimMode;
import dev.voidcraft.model.firecontrol.BankFamily;
import dev.voidcraft.model.firecontrol.BankSelector;
import dev.voidcraft.model.firecontrol.FireMount;
import dev.voidcraft.model.firecontrol.FireOutcome;
import dev.voidcraft.model.firecontrol.FireResult;
import dev.voidcraft.model.firecontrol.FireTargetRelation;
import dev.voidcraft.model.firecontrol.SalvoCount;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.projectile.ProjectileState;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.ControlLease;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.SessionState;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.station.StationSession;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.weapon.WeaponExtension;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponState;
import dev.voidcraft.model.weapon.WeaponTuning;
import dev.voidcraft.model.weapon.WorldBlockImpactPort;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;

/**
 * Issue #795: a real accepted mount request must register its actual Nullstar before P7 can end it.
 * This starts at an admitted station command, not at a manually populated ledger or projectile.
 * The station protocol's authentication/lease validation and Minecraft terrain are separate tests.
 */
class NullstarFireResultIntegrationTest {

    private static final TickStamp NOW = new TickStamp(100L);
    private static final SessionKey FIRST_SEAT = new SessionKey(901L, 1);
    private static final SessionKey SECOND_SEAT = new SessionKey(902L, 1);
    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");
    private static final ModelVector FORWARD = new ModelVector(1, 0, 0);

    @Test
    void acceptedNullstarUsesItsRealIdentityAndDoesNotHitTheResolveTimeout() {
        Fixture fixture = new Fixture(8, false);
        ComponentRecord mount = fixture.mount();

        fixture.fire(FIRST_SEAT, mount, 7L);
        assertEquals(1, fixture.ledger.pending());
        assertTrue(fixture.ledger.resultsOf(FIRST_SEAT).isEmpty(), "P3 has not launched anything yet");
        fixture.resolve();

        ProjectileState round = fixture.round(mount);
        assertEquals(7L, round.sequence());
        assertEquals(Optional.of(FIRST_SEAT), round.provenance().flatMap(DamageProvenance::stationSession));
        assertEquals(mount.key(), round.sourceLauncher());
        assertEquals(round.key(), fixture.launches.get(0).key());
        assertEquals(FireMount.WEAPON, fixture.result(FIRST_SEAT).mount());
        assertEquals(FireOutcome.LAUNCHED, fixture.result(FIRST_SEAT).outcome());
        assertTrue(fixture.result(FIRST_SEAT).contact().isEmpty());

        fixture.ledger.endTick(new TickStamp(NOW.tick() + 5));
        assertEquals(FireOutcome.LAUNCHED, fixture.result(FIRST_SEAT).outcome(),
                "the four-tick P7 timeout no longer owns this admitted round");
        assertEquals(1, fixture.ledger.pending());
        assertTrue(fixture.projectiles.get(round.key()).isAvailable());
    }

    @Test
    void actualProjectileSystemWorldDudOnSpawnTickSettlesExactlyOnce() {
        Fixture fixture = new Fixture(8, false);
        fixture.terrain.stops = point -> true;
        ComponentRecord mount = fixture.mount();
        fixture.fire(FIRST_SEAT, mount, 9L);
        fixture.resolve();
        ProjectileState round = fixture.round(mount);
        assertEquals(FireOutcome.LAUNCHED, fixture.result(FIRST_SEAT).outcome());

        assertTrue(fixture.flight.tick(OVERWORLD, NOW).isEmpty());

        assertFalse(fixture.projectiles.get(round.key()).isAvailable());
        assertEquals(1, fixture.worldDuds.size());
        assertEquals(NOW, fixture.worldDuds.get(0).tick(), "terminal event is on the spawn tick");
        assertEquals(FireOutcome.DUD, fixture.result(FIRST_SEAT).outcome());
        assertEquals(9L, fixture.result(FIRST_SEAT).sequence());
        assertEquals(FireTargetRelation.NONE, fixture.result(FIRST_SEAT).relation());
        assertTrue(fixture.result(FIRST_SEAT).contact().isEmpty());
        assertEquals(0, fixture.ledger.pending());

        long revision = fixture.ledger.revision();
        fixture.ledger.onWorldDud(fixture.worldDuds.get(0));
        fixture.ledger.onMiss(new ProjectileMissEvent(round.key(), OVERWORLD, round.position(), NOW));
        fixture.ledger.endTick(new TickStamp(NOW.tick() + 5));
        assertEquals(revision, fixture.ledger.revision(), "duplicate terminal callbacks cannot settle twice");
        assertEquals(1, fixture.ledger.resultsOf(FIRST_SEAT).size());
    }

    @Test
    void registryCapacityRefusalIsUnresolvedImmediatelyAndNeverAnnouncesLaunch() {
        Fixture fixture = new Fixture(1, false);
        ComponentRecord occupying = fixture.mount();
        fixture.automatedFire(occupying, 1L);
        fixture.resolve();
        ProjectileKey admitted = fixture.round(occupying).key();
        ComponentRecord refused = fixture.mount();

        fixture.fire(FIRST_SEAT, refused, 2L);
        assertEquals(0, fixture.state(refused).capacitorCharge(), "the accepted request paid before P7 admission");
        fixture.resolve();

        assertEquals(FireOutcome.UNRESOLVED, fixture.result(FIRST_SEAT).outcome());
        assertEquals(2L, fixture.result(FIRST_SEAT).sequence());
        assertEquals(0, fixture.ledger.pending());
        assertEquals(List.of(admitted), fixture.projectiles.allInDimension(OVERWORLD).stream()
                .map(ProjectileState::key).toList());
        assertEquals(1, fixture.launches.size(), "only the admitted first round emitted a launch");
        long revision = fixture.ledger.revision();
        fixture.ledger.endTick(new TickStamp(NOW.tick() + 5));
        assertEquals(revision, fixture.ledger.revision(), "refusal did not leave a second timeout behind");
    }

    @Test
    void sameSequenceFromTwoSeatsAndMountsCannotStealEachOthersTerminal() {
        Fixture fixture = new Fixture(8, false);
        ComponentRecord first = fixture.mount();
        ComponentRecord second = fixture.mount();
        fixture.fire(FIRST_SEAT, first, 3L);
        fixture.fire(SECOND_SEAT, second, 3L);
        fixture.resolve();
        assertNotEquals(fixture.round(first).key(), fixture.round(second).key());
        assertNotEquals(fixture.result(FIRST_SEAT).slot(), fixture.result(SECOND_SEAT).slot());

        fixture.terrain.stops = point -> point.z() < 1.0;
        fixture.flight.tick(OVERWORLD, NOW);

        assertEquals(FireOutcome.DUD, fixture.result(FIRST_SEAT).outcome());
        assertEquals(FireOutcome.LAUNCHED, fixture.result(SECOND_SEAT).outcome());
        assertEquals(1, fixture.ledger.pending());
        assertTrue(fixture.projectiles.get(fixture.round(second).key()).isAvailable());
        fixture.terrain.stops = point -> true;
        fixture.flight.tick(OVERWORLD, new TickStamp(NOW.tick() + 1));
        assertEquals(FireOutcome.DUD, fixture.result(SECOND_SEAT).outcome());
        assertEquals(0, fixture.ledger.pending());
        assertEquals(1, fixture.ledger.resultsOf(FIRST_SEAT).size());
        assertEquals(1, fixture.ledger.resultsOf(SECOND_SEAT).size());
    }

    @Test
    void sessionIncarnationsRemainDistinctEvenWithTheSameSessionNumberAndSequence() {
        Fixture fixture = new Fixture(8, false);
        SessionKey reconnected = new SessionKey(FIRST_SEAT.session(), 2);
        ComponentRecord oldMount = fixture.mount();
        ComponentRecord newMount = fixture.mount();
        fixture.fire(FIRST_SEAT, oldMount, 1L);
        fixture.resolve();
        fixture.fire(reconnected, newMount, 1L);
        fixture.resolve();
        fixture.terrain.stops = point -> point.z() < 1.0;

        fixture.flight.tick(OVERWORLD, NOW);

        assertEquals(FireOutcome.DUD, fixture.result(FIRST_SEAT).outcome());
        assertEquals(FireOutcome.LAUNCHED, fixture.result(reconnected).outcome());
        assertEquals(Optional.of(reconnected), fixture.round(newMount).provenance()
                .flatMap(DamageProvenance::stationSession));
    }

    @Test
    void automationWithoutASeatCreatesNoSyntheticFireResult() {
        Fixture fixture = new Fixture(8, false);
        fixture.terrain.stops = point -> true;
        ComponentRecord mount = fixture.mount();
        fixture.automatedFire(mount, 17L);
        fixture.resolve();
        assertTrue(fixture.round(mount).provenance().isEmpty());
        assertEquals(0, fixture.ledger.pending());
        assertEquals(0L, fixture.ledger.revision());

        fixture.flight.tick(OVERWORLD, NOW);

        assertEquals(1, fixture.worldDuds.size());
        assertEquals(0, fixture.ledger.pending());
        assertEquals(0L, fixture.ledger.revision());
        assertTrue(fixture.ledger.resultsOf(FIRST_SEAT).isEmpty());
    }

    @Test
    void throwingPresentationAndShotObserversDoNotPreventLedgerRegistration() {
        Fixture fixture = new Fixture(8, true);
        fixture.terrain.stops = point -> true;
        ComponentRecord mount = fixture.mount();
        fixture.fire(FIRST_SEAT, mount, 21L);

        fixture.resolve();

        assertEquals(1L, fixture.nullstar.effectHookFailures());
        assertEquals(2L, fixture.weapons.shotObserverFailures(), "one failing observer on either side of the ledger");
        assertEquals(FireOutcome.LAUNCHED, fixture.result(FIRST_SEAT).outcome());
        assertEquals(1, fixture.ledger.pending());
        fixture.flight.tick(OVERWORLD, NOW);
        assertEquals(FireOutcome.DUD, fixture.result(FIRST_SEAT).outcome());
        assertEquals(0, fixture.ledger.pending());
    }

    @Test
    void ordinaryRangeExpiryUsesTheOriginallyAcceptedCommand() {
        Fixture fixture = new Fixture(8, false);
        ComponentRecord mount = fixture.mount();
        fixture.fire(FIRST_SEAT, mount, 25L);
        fixture.resolve();
        ProjectileState round = fixture.round(mount);
        int limit = round.tuning().propulsion().maxRangeMetres() + 1;
        for (int step = 0; step < limit && fixture.projectiles.get(round.key()).isAvailable(); step++) {
            TickStamp tick = new TickStamp(NOW.tick() + step);
            fixture.flight.tick(OVERWORLD, tick);
            fixture.ledger.endTick(tick);
        }

        assertFalse(fixture.projectiles.get(round.key()).isAvailable());
        assertEquals(FireOutcome.EXPIRED, fixture.result(FIRST_SEAT).outcome());
        assertEquals(25L, fixture.result(FIRST_SEAT).sequence());
        assertEquals(0, fixture.ledger.pending());
        assertEquals(1, fixture.ledger.resultsOf(FIRST_SEAT).size());
    }

    @Test
    void registeredNullstarAcceptsTheCommittedInterceptionCallbackOnlyOnce() {
        Fixture fixture = new Fixture(8, false);
        ComponentRecord mount = fixture.mount();
        fixture.fire(FIRST_SEAT, mount, 31L);
        fixture.resolve();
        ProjectileState round = fixture.round(mount);
        // The point-defense system owns this commit; this test exercises its existing callback seam.
        fixture.projectiles.remove(round.key());
        ProjectileInterceptEvent event = new ProjectileInterceptEvent(round.key(), OVERWORLD, round.position(), NOW);
        fixture.ledger.onIntercept(event);

        assertEquals(FireOutcome.INTERCEPTED, fixture.result(FIRST_SEAT).outcome());
        assertEquals(31L, fixture.result(FIRST_SEAT).sequence());
        assertEquals(0, fixture.ledger.pending());
        long revision = fixture.ledger.revision();
        fixture.ledger.onIntercept(event);
        assertEquals(revision, fixture.ledger.revision());
    }

    @Test
    void terrainContactReportsTheContactWithoutInventingDelayedWaveDamage() {
        Fixture fixture = new Fixture(8, false);
        fixture.terrain.stops = point -> true;
        fixture.terrain.type = Optional.of(new BlockTypeId("minecraft", "stone"));
        List<ProjectileKey> handedOff = new ArrayList<>();
        fixture.flight.useNullstarHook((key, grade, budget, dimension, impact, velocity, struck, provenance, tick) ->
                handedOff.add(key));
        ComponentRecord mount = fixture.mount();
        fixture.fire(FIRST_SEAT, mount, 35L);
        fixture.resolve();
        ProjectileKey key = fixture.round(mount).key();

        assertTrue(fixture.flight.tick(OVERWORLD, NOW).isEmpty());

        assertEquals(List.of(key), handedOff);
        assertEquals(FireOutcome.HIT_WORLD_BLOCK, fixture.result(FIRST_SEAT).outcome());
        assertEquals(0, fixture.result(FIRST_SEAT).blocksDamaged());
        assertEquals(0, fixture.result(FIRST_SEAT).blocksDestroyed());
        assertEquals(0, fixture.result(FIRST_SEAT).absorbed());
        assertTrue(fixture.result(FIRST_SEAT).contact().isEmpty());
        assertEquals(0, fixture.ledger.pending());
    }

    @Test
    void existingBankSelectorsDoNotAcquireNullstarEligibilityFromTheNewObserver() {
        // Nullstar has no bank in ADR-0151. Even a generic mount selector is filtered by firingBankOf;
        // enabling that path would be a new behavior, not a regression test for result correlation.
        for (BankSelector selector : List.of(new BankSelector.Family(BankFamily.SPINAL),
                BankSelector.ALL_BEARING, new BankSelector.Mount(FireMount.WEAPON, 1))) {
            Fixture fixture = new Fixture(8, false);
            ComponentRecord mount = fixture.mount();
            WeaponBankIndex banks = new WeaponBankIndex(fixture.components);
            assertEquals(List.of(mount.key()), banks.nullstarMountsOf(fixture.ship.ship()));
            assertTrue(WeaponBankIndex.bankOf(mount).isEmpty());
            assertTrue(WeaponBankIndex.firingBankOf(mount).isEmpty());
            WeaponBankFireHandler handler = new WeaponBankFireHandler(fixture.components, banks,
                    fixture.weapons, new LauncherSystem(fixture.components, fixture.allocation,
                            fixture.projectiles, fixture.ports),
                    SeatAim.NONE, fixture.ports, fixture.ports, fixture.ledger);
            AdmittedCommand command = fixture.admitted(FIRST_SEAT, 40L,
                    StationCommandKinds.WEAPON_REQUEST_BANK_FIRE, new CommandTarget.OnShip(fixture.ship.ship()),
                    new CommandPayload.BankFirePayload(selector, AimMode.BORESIGHT));

            assertTrue(handler.resolveTarget(command).isEmpty());
            assertTrue(handler.apply(command).isPresent(), "this bank path does not fire Nullstar: " + selector);
            fixture.resolve();

            assertTrue(fixture.projectiles.allInDimension(OVERWORLD).isEmpty());
            assertTrue(fixture.launches.isEmpty());
            assertEquals(WeaponTuning.forKind(WeaponKind.NULLSTAR, ComponentGrade.CAPITAL).capacitorCapacity(),
                    fixture.state(mount).capacitorCharge());
            assertEquals(0, fixture.ledger.pending());
            assertEquals(0, fixture.ledger.salvoOf(FIRST_SEAT).orElseThrow().total(SalvoCount.FIRED));
        }
    }

    private static final class Fixture {
        final ShipHandle ship = StationTestSupport.SHIP;
        final Terrain terrain = new Terrain();
        final ComponentRegistry components;
        final PowerAllocationSystem allocation;
        final ShieldSystem shields;
        final StationTestSupport.SingleShipPorts ports;
        final DamageEngine damage;
        final WeaponSystem weapons;
        final FireResultLedger ledger;
        final WeaponFireHandler handler;
        final ProjectileRegistry projectiles;
        final NullstarLaunch nullstar;
        final ProjectileSystem flight;
        final List<ProjectileLaunchEvent> launches = new ArrayList<>();
        final List<ProjectileWorldDudEvent> worldDuds = new ArrayList<>();
        int mounts;

        Fixture(int capacity, boolean throwObservers) {
            ComponentTypeCatalog catalog = new ComponentTypeCatalog();
            PowerTypes.registerInto(catalog);
            WeaponTypes.registerInto(catalog);
            catalog.register(ShieldEmitterTypes.emitterDescriptor());
            components = new ComponentRegistry(catalog);
            PowerNetworkSystem topology = new PowerNetworkSystem(components,
                    new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
            allocation = new PowerAllocationSystem(components, topology, Optional.empty());
            shields = new ShieldSystem(components, Optional.empty());
            ShieldPowerSystem shieldPower = new ShieldPowerSystem(components, shields, allocation, topology,
                    ShieldTuning.defaults(), ShieldFrequencyTuning.defaults(), Optional.empty(), Optional.empty());
            ports = new StationTestSupport.SingleShipPorts(ship,
                    new ShipFrame(OVERWORLD, ModelPoint.ORIGIN, WorldPoint.ORIGIN, Rotation.IDENTITY, 1.0));
            damage = new DamageEngine(ports, ports, ports, components, shields, shieldPower,
                    new MaterialCatalog(), DamageConfig.defaults(DamageTier.S), ProtectionPolicy.ALLOW_ALL,
                    new DamageState(DamageRuntimeConfig.defaults()),
                    new BoundedInvalidationQueue(64), Optional.empty());
            weapons = new WeaponSystem(components, allocation, damage, ports, ports,
                    NoForeignShips.INSTANCE, Optional.empty());
            ledger = new FireResultLedger(components, SeatContacts.NONE, FireResultLedger.PowerProbe.NONE);
            if (throwObservers) {
                weapons.addShotObserver(new ThrowingShotObserver());
            }
            weapons.addShotObserver(ledger);
            if (throwObservers) {
                weapons.addShotObserver(new ThrowingShotObserver());
            }
            damage.addSubmitObserver(ledger);
            damage.addOutcomeObserver(ledger);
            handler = new WeaponFireHandler(components, weapons, ledger);
            projectiles = new ProjectileRegistry(capacity);
            nullstar = new NullstarLaunch(projectiles, NullstarLaunch.LockLookup.NONE,
                    Optional.of(new ProjectileEffectHook() {
                        @Override
                        public void onLaunch(ProjectileLaunchEvent event) {
                            launches.add(event);
                            if (throwObservers) {
                                throw new IllegalStateException("deliberate presentation failure");
                            }
                        }
                    }));
            weapons.useNullstarLaunch(nullstar);
            flight = new ProjectileSystem(projectiles, (observer, target, tick) -> {
                throw new AssertionError("unguided fixture must not query target knowledge");
            }, ports, NoForeignShips.INSTANCE, ports, damage, ports, ShieldFieldLookup.none(), terrain);
            flight.addEffectHook(new ProjectileEffectHook() {
                @Override
                public void onWorldDud(ProjectileWorldDudEvent event) {
                    worldDuds.add(event);
                    ledger.onWorldDud(event);
                }

                @Override
                public void onMiss(ProjectileMissEvent event) {
                    ledger.onMiss(event);
                }

                @Override
                public void onImpact(ProjectileImpactEvent event) {
                    ledger.onImpact(event);
                }
            });
        }

        ComponentRecord mount() {
            WeaponTuning tuning = WeaponTuning.forKind(WeaponKind.NULLSTAR, ComponentGrade.CAPITAL);
            WeaponState state = new WeaponState(tuning.capacitorCapacity(), 0, 0, ThermalAlarmLevel.NOMINAL);
            return components.registerGraded(ship.ship(), WeaponTypes.NULLSTAR_MOUNT, ComponentGrade.CAPITAL,
                    new ComponentPlacement(new BlockCell(0, 0, 2 * mounts++), FORWARD),
                    new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                    Optional.of(new WeaponExtension(WeaponTypes.NULLSTAR_MOUNT, WeaponKind.NULLSTAR, 500, state)),
                    ComponentCause.FIXTURE, NOW).orElseThrow();
        }

        void fire(SessionKey seat, ComponentRecord mount, long sequence) {
            AdmittedCommand command = admitted(seat, sequence, StationCommandKinds.WEAPON_REQUEST_FIRE,
                    new CommandTarget.OnComponent(mount.key()), new CommandPayload.WeaponFireRequestPayload(FORWARD));
            assertTrue(handler.resolveTarget(command).isEmpty());
            assertTrue(handler.apply(command).isEmpty(), "the real handler and weapon system accepted this command");
        }

        AdmittedCommand admitted(SessionKey seat, long sequence, StationCommandKind kind,
                CommandTarget target, CommandPayload payload) {
            ActorKey actor = new ActorKey(seat.session());
            StationId station = new StationId(seat.session());
            StationSession session = new StationSession(seat, actor, ship.ship(), station, StationRoles.TACTICAL,
                    StationAccessMode.PHYSICAL, SessionState.OPEN, NOW.tick(), NOW.tick());
            ControlLease lease = new ControlLease(seat.session(), ship.ship(), station, StationRoles.TACTICAL,
                    seat, actor, ControlSharing.SHARED, NOW.tick(), NOW.tick() + 100);
            CommandEnvelope envelope = new CommandEnvelope(seat, sequence, kind, ship, station, target, payload);
            return new AdmittedCommand(envelope, session, lease, NOW);
        }

        void automatedFire(ComponentRecord mount, long sequence) {
            assertTrue(weapons.requestFire(WeaponCommandOrigin.SERVER, ship, mount.key(), FORWARD, sequence, NOW)
                    .isAvailable());
        }

        void resolve() {
            shields.bindActiveFrames(ports, ports, NOW);
            damage.beginTick(NOW);
            assertTrue(weapons.resolveFire(ship, NOW).isEmpty(), "Nullstar launches instead of submitting a beam");
        }

        ProjectileState round(ComponentRecord mount) {
            return projectiles.allInDimension(OVERWORLD).stream()
                    .filter(round -> round.sourceLauncher().equals(mount.key())).findFirst().orElseThrow();
        }

        FireResult result(SessionKey seat) {
            List<FireResult> results = ledger.resultsOf(seat);
            assertEquals(1, results.size(), "one accepted command has one evolving result");
            return results.get(0);
        }

        WeaponState state(ComponentRecord mount) {
            return ((WeaponExtension) components.get(mount.key(), ship.ship()).orElseThrow()
                    .extension().orElseThrow()).state();
        }
    }

    private static final class ThrowingShotObserver implements WeaponShotObserver {
        @Override
        public void onShotResolved(Shot shot) {
            throw new IllegalStateException("deliberate shot observer failure");
        }

        @Override
        public void onProjectileLaunched(ProjectileState round) {
            throw new IllegalStateException("deliberate launch observer failure");
        }
    }

    /** A controlled terrain port; real projectile motion, removal and callback dispatch remain under test. */
    private static final class Terrain implements WorldBlockImpactPort {
        Predicate<WorldPoint> stops = point -> false;
        Optional<BlockTypeId> type = Optional.empty();

        @Override
        public Optional<Hit> firstHit(DimensionKey dimension, WorldPoint from, WorldPoint to) {
            return stops.test(from) ? Optional.of(new Hit(from, 0.0,
                    new BlockCell((int) Math.floor(from.x()), (int) Math.floor(from.y()), (int) Math.floor(from.z())),
                    type, type.isPresent())) : Optional.empty();
        }

        @Override
        public boolean breakBlock(DimensionKey dimension, Hit hit, Optional<DamageProvenance> provenance) {
            throw new AssertionError("a Nullstar hands off its wave; it does not directly break this block");
        }

        @Override
        public void explode(DimensionKey dimension, Hit hit, int blastRadiusCells, int energy,
                Optional<DamageProvenance> provenance) {
            throw new AssertionError("a Nullstar must not invent a vanilla explosion");
        }
    }
}
