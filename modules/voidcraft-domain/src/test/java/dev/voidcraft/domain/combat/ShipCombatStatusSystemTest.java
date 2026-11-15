package dev.voidcraft.domain.combat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.condition.ComponentConditionLedger;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterExtension;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.combat.CombatCapability;
import dev.voidcraft.model.combat.DestructionKind;
import dev.voidcraft.model.combat.EquipmentLoss;
import dev.voidcraft.model.combat.LostEquipment;
import dev.voidcraft.model.combat.ShipCombatRecord;
import dev.voidcraft.model.combat.ShipCombatStatus;
import dev.voidcraft.model.combat.ShipCombatStatusChange;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.launcher.LauncherExtension;
import dev.voidcraft.model.launcher.LauncherState;
import dev.voidcraft.model.launcher.MagazineExtension;
import dev.voidcraft.model.launcher.MagazineState;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerDegradeReason;
import dev.voidcraft.model.power.PowerNetworkFlow;
import dev.voidcraft.model.power.PowerNetworkId;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.propulsion.ActuatorControlState;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.weapon.WeaponExtension;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponState;
import dev.voidcraft.model.weapon.WeaponTuning;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #312's unit tests: every status derived from real component registry and ledger state, with
 * the allocation's per-network supply stated directly so each case names the one thing it changes.
 */
class ShipCombatStatusSystemTest {

    private static final ShipKey SHIP = new ShipKey(7L);
    private static final PowerNetworkId GRID = new PowerNetworkId(1L);
    private static final ModelVector UP = new ModelVector(0, 1, 0);

    private ComponentRegistry registry;
    private ShipCombatStatusSystem system;
    private final List<ShipCombatStatusChange> changes = new ArrayList<>();
    private final Set<BlockCell> isolated = new HashSet<>();
    private int generation = 1_000;
    private long topologyVersion = 1L;
    private OptionalInt blocks = OptionalInt.empty();
    private boolean solvable = true;
    private Map<PowerNodeId, Integer> stored = Map.of();
    private long now;

    @BeforeEach
    void setUp() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        WeaponTypes.registerInto(catalog);
        LauncherTypes.registerInto(catalog);
        ThrusterTypes.registerInto(catalog);
        PowerTypes.registerInto(catalog);
        registry = new ComponentRegistry(catalog);
        ComponentConditionLedger ledger = new ComponentConditionLedger(registry);
        registry.addCommitListener(ledger);
        system = new ShipCombatStatusSystem(new ShipCombatStatusSystem.Sources(
                registry, ledger,
                ship -> Optional.of(view()),
                (ship, cell) -> isolated.contains(cell) ? Optional.empty() : Optional.of(GRID),
                ship -> blocks));
        registry.addCommitListener(system);
        system.addListener(changes::add);
    }

    // ------------------------------------------------------------------ fielding

    @Test
    @DisplayName("a fully fitted, powered ship is operational and fields every capability")
    void operationalAndFielded() {
        fit();
        tick(1);
        ShipCombatRecord record = system.record(SHIP).orElseThrow();
        assertEquals(ShipCombatStatus.OPERATIONAL, record.status());
        assertEquals(Set.of(CombatCapability.values()), record.fielded());
        assertEquals(1, record.generatorsFielded());
        assertTrue(changes.isEmpty(), "nothing changed status");
    }

    @Test
    @DisplayName("a capability she never had is never lost: a drone with an unpowered gun stays operational")
    void neverFieldedIsNeverLost() {
        generation = 0;
        register(WeaponTypes.BEAM_MOUNT, new BlockCell(0, 0, 0), beam(0));
        tick(100);
        assertEquals(ShipCombatStatus.OPERATIONAL, system.status(SHIP));
        assertTrue(system.record(SHIP).orElseThrow().fielded().isEmpty());
    }

    // ------------------------------------------------------------------ weapons

    @Test
    @DisplayName("partial weapon loss keeps her in the fight; losing the last gun mission-kills her at once")
    void partialWeaponLossThenTheLast() {
        fit();
        ComponentRecord second = register(WeaponTypes.BEAM_MOUNT, new BlockCell(2, 0, 0), beam(0));
        tick(1);
        ComponentRecord first = gun();
        destroy(first);
        tick(1);
        assertEquals(ShipCombatStatus.OPERATIONAL, system.status(SHIP), "one gun of two is still a gun");

        destroy(second);
        tick(1);
        ShipCombatRecord record = system.record(SHIP).orElseThrow();
        assertEquals(ShipCombatStatus.MISSION_KILLED, record.status(), "a loss to damage needs no grace");
        assertEquals(Set.of(CombatCapability.WEAPONS), record.cause().lost());
        assertEquals(Set.of(first.key(), second.key()), keys(record.cause().equipment(), EquipmentLoss.DESTROYED),
                "the cause names both destroyed mounts");
        assertEquals(1, changes.size());
        assertEquals(ShipCombatStatus.OPERATIONAL, changes.get(0).before().status());
    }

    @Test
    @DisplayName("a gun whose block is gone is reported REMOVED, and her weapons are lost")
    void removedGun() {
        fit();
        tick(1);
        ComponentRecord gun = gun();
        registry.remove(gun.key(), SHIP, gun.revision(), ComponentCause.DAMAGE, stamp()).orElseThrow();
        tick(1);
        ShipCombatRecord record = system.record(SHIP).orElseThrow();
        assertEquals(ShipCombatStatus.MISSION_KILLED, record.status());
        assertEquals(Set.of(gun.key()), keys(record.cause().equipment(), EquipmentLoss.REMOVED));
    }

    @Test
    @DisplayName("#239: a tube served 0 W is not a working weapon; served, or holding its last charge, it is")
    void unpoweredTubeIsNotAWeapon() {
        register(PowerTypes.GENERATOR, new BlockCell(5, 0, 0), generator());
        ComponentRecord tube = register(LauncherTypes.LAUNCHER_MOUNT, new BlockCell(0, 0, 0),
                new LauncherExtension(LauncherTypes.LAUNCHER_MOUNT, MunitionKind.TORPEDO, LauncherState.initial()));
        register(LauncherTypes.MAGAZINE, new BlockCell(0, -1, 0), new MagazineExtension(LauncherTypes.MAGAZINE,
                Optional.of(tube.key()), MunitionKind.TORPEDO, new MagazineState(4, 0, MunitionKind.TORPEDO)));
        tick(1);
        assertTrue(system.record(SHIP).orElseThrow().fielded().contains(CombatCapability.WEAPONS),
                "a tube on a supplied network is a weapon");

        // Its network still has generation, but the tube is cut off from it: 0 W reaches it.
        isolated.add(tube.placement().cell());
        topologyVersion++;
        tick(ShipCombatStatusSystem.POWER_GRACE_TICKS + 2);
        ShipCombatRecord record = system.record(SHIP).orElseThrow();
        assertEquals(ShipCombatStatus.MISSION_KILLED, record.status(), "an isolated tube is not a working weapon");
        assertEquals(Set.of(tube.key()), keys(record.cause().equipment(), EquipmentLoss.UNPOWERED));

        // A tube the last allocation did serve can still launch the round it was charged for.
        ComponentRecord live = registry.get(tube.key(), SHIP).orElseThrow();
        registry.update(live.key(), SHIP, live.revision(), live.health(), live.operatingState(),
                Optional.of(new LauncherExtension(LauncherTypes.LAUNCHER_MOUNT, MunitionKind.TORPEDO,
                        new LauncherState(0, 0, ThermalAlarmLevel.NOMINAL, true))),
                ComponentCause.EXPLICIT_MUTATION, stamp()).orElseThrow();
        tick(1);
        assertEquals(ShipCombatStatus.OPERATIONAL, system.status(SHIP));
    }

    @Test
    @DisplayName("a tube with no magazine feeding it cannot fire")
    void tubeWithoutMagazine() {
        fit();
        ComponentRecord gun = gun();
        ComponentRecord tube = register(LauncherTypes.LAUNCHER_MOUNT, new BlockCell(3, 0, 0),
                new LauncherExtension(LauncherTypes.LAUNCHER_MOUNT, MunitionKind.TORPEDO, LauncherState.initial()));
        tick(1);
        destroy(gun);
        tick(1);
        assertEquals(ShipCombatStatus.OPERATIONAL, system.status(SHIP),
                "an intact tube that cannot fire is held through the grace, as any intact equipment is");
        tick(ShipCombatStatusSystem.POWER_GRACE_TICKS);
        ShipCombatRecord record = system.record(SHIP).orElseThrow();
        assertEquals(ShipCombatStatus.MISSION_KILLED, record.status());
        assertEquals(Set.of(tube.key()), keys(record.cause().equipment(), EquipmentLoss.NO_MAGAZINE));
    }

    @Test
    @DisplayName("a capacitor holding a shot counts with no power behind it; spent, it does not")
    void chargedCapacitorWithoutPower() {
        register(PowerTypes.GENERATOR, new BlockCell(5, 0, 0), generator());
        int shot = WeaponTuning.forKind(WeaponKind.BEAM).shotEnergyCost();
        ComponentRecord gun = register(WeaponTypes.BEAM_MOUNT, new BlockCell(0, 0, 0), beam(shot));
        tick(1);
        isolated.add(gun.placement().cell());
        topologyVersion++;
        tick(ShipCombatStatusSystem.POWER_GRACE_TICKS + 2);
        assertEquals(ShipCombatStatus.OPERATIONAL, system.status(SHIP), "she still has the shot she charged");

        ComponentRecord live = registry.get(gun.key(), SHIP).orElseThrow();
        registry.update(live.key(), SHIP, live.revision(), live.health(), live.operatingState(),
                Optional.of(beam(0)), ComponentCause.EXPLICIT_MUTATION, stamp()).orElseThrow();
        tick(ShipCombatStatusSystem.POWER_GRACE_TICKS + 2);
        assertEquals(ShipCombatStatus.MISSION_KILLED, system.status(SHIP), "fired and unable to recharge");
    }

    // ------------------------------------------------------------------ power and propulsion

    @Test
    @DisplayName("a loss of power alone waits out its grace; one that recovers inside it never counts")
    void powerGrace() {
        fit();
        tick(1);
        generation = 0;
        topologyVersion++;
        tick(ShipCombatStatusSystem.POWER_GRACE_TICKS - 2);
        assertEquals(ShipCombatStatus.OPERATIONAL, system.status(SHIP), "still inside the grace");
        assertTrue(system.pendingSince(SHIP).isPresent());
        generation = 1_000;
        tick(1);
        tick(ShipCombatStatusSystem.POWER_GRACE_TICKS * 2);
        assertEquals(ShipCombatStatus.OPERATIONAL, system.status(SHIP));
        assertTrue(changes.isEmpty(), "a flicker inside the grace never reached a listener");

        generation = 0;
        tick(ShipCombatStatusSystem.POWER_GRACE_TICKS + 2);
        ShipCombatRecord record = system.record(SHIP).orElseThrow();
        assertEquals(ShipCombatStatus.MISSION_KILLED, record.status());
        assertEquals(Set.of(CombatCapability.values()), record.cause().lost(),
                "with no generation nothing can be powered: weapons, propulsion and power are all lost");
    }

    @Test
    @DisplayName("a network with no generation that holds energy in a battery still supplies her")
    void storedEnergyIsSupply() {
        PowerNodeId battery = new PowerNodeId(99L);
        system = new ShipCombatStatusSystem(new ShipCombatStatusSystem.Sources(
                registry, ledgerOf(registry), ship -> Optional.of(view()),
                (ship, cell) -> isolated.contains(cell) ? Optional.empty() : Optional.of(GRID), ship -> blocks,
                (ship, node) -> node.equals(battery) ? Optional.of(GRID) : Optional.empty()));
        registry.addCommitListener(system);
        fit();
        tick(1);
        generation = 0;
        stored = Map.of(battery, 5_000);
        topologyVersion++;
        tick(ShipCombatStatusSystem.POWER_GRACE_TICKS * 2);
        assertEquals(ShipCombatStatus.OPERATIONAL, system.status(SHIP), "her batteries hold her in the fight");

        stored = Map.of(battery, 0);
        topologyVersion++;
        tick(ShipCombatStatusSystem.POWER_GRACE_TICKS + 2);
        assertEquals(ShipCombatStatus.MISSION_KILLED, system.status(SHIP), "flat batteries are no supply");
    }

    @Test
    @DisplayName("every thruster destroyed loses propulsion at once")
    void propulsionLost() {
        fit();
        tick(1);
        destroy(registry.byCapability(SHIP, ThrusterTypes.PROPULSION_ACTUATOR).get(0));
        tick(1);
        ShipCombatRecord record = system.record(SHIP).orElseThrow();
        assertEquals(ShipCombatStatus.MISSION_KILLED, record.status());
        assertEquals(Set.of(CombatCapability.PROPULSION), record.cause().lost());
    }

    // ------------------------------------------------------------------ repair

    @Test
    @DisplayName("repair restores her: a mission-killed ship is operational the moment she can fight again")
    void repairRestores() {
        fit();
        tick(1);
        ComponentRecord gun = gun();
        destroy(gun);
        tick(1);
        assertEquals(ShipCombatStatus.MISSION_KILLED, system.status(SHIP));
        ComponentRecord dead = registry.get(gun.key(), SHIP).orElseThrow();
        registry.update(dead.key(), SHIP, dead.revision(), new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL, dead.extension(), ComponentCause.REPAIR, stamp()).orElseThrow();
        tick(1);
        assertEquals(ShipCombatStatus.OPERATIONAL, system.status(SHIP), "ADR-0120 D4: both ways");
        assertEquals(2, changes.size());
        assertEquals(ShipCombatStatus.OPERATIONAL, changes.get(1).after().status());
    }

    // ------------------------------------------------------------------ destroyed

    @Test
    @DisplayName("core loss: every generator she carried destroyed is DESTROYED, and repair does not undo it")
    void coreLossIsTerminal() {
        fit();
        ComponentRecord spare = register(PowerTypes.GENERATOR, new BlockCell(6, 0, 0), generator());
        tick(1);
        destroy(registry.get(generatorKey(), SHIP).orElseThrow());
        tick(1);
        assertEquals(ShipCombatStatus.OPERATIONAL, system.status(SHIP), "one generator of two is left");
        destroy(spare);
        tick(1);
        ShipCombatRecord record = system.record(SHIP).orElseThrow();
        assertEquals(ShipCombatStatus.DESTROYED, record.status());
        assertEquals(Optional.of(DestructionKind.CORE_LOSS), record.cause().destruction());
        assertEquals(2, keys(record.cause().equipment(), EquipmentLoss.DESTROYED).size(),
                "both generators are named");

        register(PowerTypes.GENERATOR, new BlockCell(9, 0, 0), generator());
        tick(5);
        assertEquals(ShipCombatStatus.DESTROYED, system.status(SHIP), "DESTROYED is terminal");
    }

    @Test
    @DisplayName("structural: half the most blocks her hull held gone is DESTROYED; one short of it is not")
    void structuralThreshold() {
        fit();
        blocks = OptionalInt.of(200);
        tick(1);
        blocks = OptionalInt.of(101);
        structureChanged();
        tick(ShipCombatStatusSystem.RECOUNT_INTERVAL_TICKS + 1);
        assertEquals(ShipCombatStatus.OPERATIONAL, system.status(SHIP), "99 of 200 lost is under half");
        blocks = OptionalInt.of(100);
        structureChanged();
        tick(ShipCombatStatusSystem.RECOUNT_INTERVAL_TICKS + 1);
        ShipCombatRecord record = system.record(SHIP).orElseThrow();
        assertEquals(ShipCombatStatus.DESTROYED, record.status());
        assertEquals(Optional.of(DestructionKind.STRUCTURAL), record.cause().destruction());
        assertEquals(100, record.cause().blocks());
        assertEquals(200, record.cause().peakBlocks());
    }

    @Test
    @DisplayName("a hull too small to read, or one that cannot be counted, is never destroyed structurally")
    void structuralNeedsACount() {
        fit();
        blocks = OptionalInt.of(ShipCombatStatusRules.MIN_PEAK_BLOCKS - 1);
        tick(1);
        blocks = OptionalInt.of(1);
        structureChanged();
        tick(ShipCombatStatusSystem.RECOUNT_INTERVAL_TICKS + 1);
        assertEquals(ShipCombatStatus.OPERATIONAL, system.status(SHIP));
        blocks = OptionalInt.empty();
        structureChanged();
        tick(ShipCombatStatusSystem.RECOUNT_INTERVAL_TICKS + 1);
        assertEquals(ShipCombatStatus.OPERATIONAL, system.status(SHIP));
    }

    @Test
    void delayedStructuralRecountCarriesTheCommittedRemovalProvenance() {
        fit();
        blocks = OptionalInt.of(200);
        tick(1);
        ShipKey attacker = new ShipKey(99);
        var hit = committedRemoval(attacker, "hull-finish");
        system.onDamageOutcome(hit);
        blocks = OptionalInt.of(100);
        structureChanged();
        tick(2);
        assertEquals(ShipCombatStatus.OPERATIONAL, system.status(SHIP));
        tick(ShipCombatStatusSystem.RECOUNT_INTERVAL_TICKS);
        var destroyed = changes.get(changes.size() - 1);
        assertEquals(Optional.of(DestructionKind.STRUCTURAL), destroyed.after().cause().destruction());
        assertEquals(Optional.of(dev.voidcraft.model.combat.StrikeProvenance.of(Optional.of(attacker),
                "hull-finish", hit.tick().tick())), destroyed.destructionStrike());
    }

    @Test
    void environmentalRemovalCannotReuseAnEarlierHostileStructuralStrike() {
        fit();
        blocks = OptionalInt.of(200);
        tick(1);
        system.onDamageOutcome(committedRemoval(new ShipKey(99), "hostile"));
        blocks = OptionalInt.of(101);
        structureChanged();
        tick(ShipCombatStatusSystem.RECOUNT_INTERVAL_TICKS);
        system.onDamageOutcome(committedRemoval(null, "environment"));
        blocks = OptionalInt.of(100);
        structureChanged();
        tick(ShipCombatStatusSystem.RECOUNT_INTERVAL_TICKS);
        var destroyed = changes.get(changes.size() - 1);
        assertEquals("environment", destroyed.destructionStrike().orElseThrow().causeRef());
        assertTrue(destroyed.destructionStrike().orElseThrow().sourceShip().isEmpty());
    }

    private dev.voidcraft.domain.damage.DamageOutcomeObserver.DamageOutcome committedRemoval(
            ShipKey source, String cause) {
        var handle = new dev.voidcraft.model.ship.ShipHandle(SHIP, dev.voidcraft.model.ship.ShipEpoch.INITIAL);
        var request = new dev.voidcraft.model.damage.DamageRequest(handle, 1,
                new dev.voidcraft.model.space.WorldPoint(0, 0, 0), new dev.voidcraft.model.space.WorldPoint(0, 0, -1),
                Optional.empty(), 10, 10, dev.voidcraft.model.damage.DamageKind.RAY,
                dev.voidcraft.model.damage.DamageIngress.LEGACY_EXTERNAL, 0, 1, cause, now,
                source == null ? Optional.empty() : Optional.of(dev.voidcraft.model.damage.DamageProvenance
                        .automation(new dev.voidcraft.model.actor.ActorKey(11), source)));
        var queued = new dev.voidcraft.model.damage.QueuedDamage(now, request,
                new dev.voidcraft.model.space.ModelPoint(0, 0, 0), new dev.voidcraft.model.space.ModelPoint(0, 0, -1),
                Optional.empty(), Optional.empty(), now, 0);
        var plan = new dev.voidcraft.model.damage.DamagePlan(2, handle, now, now,
                dev.voidcraft.model.damage.DamageKind.RAY, cause,
                List.of(new dev.voidcraft.model.block.BlockMutation.RemoveBlock(new BlockCell(0, 0, 0))), List.of(),
                new dev.voidcraft.model.damage.EnergyAccount(10, 0, 0, 10, 0, 10, 0, 0),
                new dev.voidcraft.model.damage.SplitObservation(
                        dev.voidcraft.model.damage.PartitionVerdict.INCONCLUSIVE, 0, 1), List.of(), List.of(), false);
        return new dev.voidcraft.domain.damage.DamageOutcomeObserver.DamageOutcome(queued,
                Optional.of(plan), Optional.empty(), Optional.empty(), stamp());
    }

    @Test
    @DisplayName("a hull dismantled by hand is her new whole: only what a Voidcraft commit took counts as broken")
    void dismantlingByHandRebaselines() {
        fit();
        blocks = OptionalInt.of(200);
        tick(1);
        blocks = OptionalInt.of(80);
        structureChanged(Optional.empty());
        tick(ShipCombatStatusSystem.RECOUNT_INTERVAL_TICKS + 1);
        assertEquals(ShipCombatStatus.OPERATIONAL, system.status(SHIP), "taken apart by hand, not broken");
        assertEquals(80, system.record(SHIP).orElseThrow().peakBlocks());
        blocks = OptionalInt.of(40);
        structureChanged();
        tick(ShipCombatStatusSystem.RECOUNT_INTERVAL_TICKS + 1);
        assertEquals(ShipCombatStatus.DESTROYED, system.status(SHIP), "half of what she now is, shot away");
    }

    @Test
    @DisplayName("a generator taken out whole is a refit, not a core loss: a new one brings her back")
    void refitIsNotCoreLoss() {
        fit();
        tick(1);
        ComponentRecord generator = registry.get(generatorKey(), SHIP).orElseThrow();
        registry.remove(generator.key(), SHIP, generator.revision(), ComponentCause.DISCOVERY, stamp())
                .orElseThrow();
        tick(1);
        assertEquals(ShipCombatStatus.MISSION_KILLED, system.status(SHIP), "without a plant she cannot fight");
        assertEquals(0, system.record(SHIP).orElseThrow().generatorsFielded(), "the one taken out no longer counts");
        register(PowerTypes.GENERATOR, new BlockCell(6, 0, 0), generator());
        tick(1);
        assertEquals(ShipCombatStatus.OPERATIONAL, system.status(SHIP), "the new plant brings her back");
    }

    @Test
    @DisplayName("an inoperative generator is repairable: mission-killed, not destroyed, and repair restores her")
    void inoperativeGeneratorIsNotCoreLoss() {
        fit();
        tick(1);
        ComponentRecord live = registry.get(generatorKey(), SHIP).orElseThrow();
        registry.update(live.key(), SHIP, live.revision(), new ComponentHealth(0, 100),
                ComponentOperatingState.INOPERATIVE, live.extension(), ComponentCause.DAMAGE, stamp()).orElseThrow();
        tick(1);
        assertEquals(ShipCombatStatus.MISSION_KILLED, system.status(SHIP));
        ComponentRecord broken = registry.get(live.key(), SHIP).orElseThrow();
        registry.update(broken.key(), SHIP, broken.revision(), new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL, broken.extension(), ComponentCause.REPAIR, stamp()).orElseThrow();
        tick(1);
        assertEquals(ShipCombatStatus.OPERATIONAL, system.status(SHIP));
    }

    @Test
    @DisplayName("power unknown for a moment is not evidence she is back in the fight")
    void unknownPowerDoesNotRestore() {
        fit();
        tick(1);
        generation = 0;
        topologyVersion++;
        tick(ShipCombatStatusSystem.POWER_GRACE_TICKS + 2);
        assertEquals(ShipCombatStatus.MISSION_KILLED, system.status(SHIP));
        solvable = false;
        tick(5);
        assertEquals(ShipCombatStatus.MISSION_KILLED, system.status(SHIP), "an unsolvable view restores nothing");
        assertEquals(1, changes.size());
        solvable = true;
        generation = 1_000;
        tick(1);
        assertEquals(ShipCombatStatus.OPERATIONAL, system.status(SHIP), "a solved view with power does");
    }

    // ------------------------------------------------------------------ cost

    @Test
    @DisplayName("change-driven: a settled ship is not derived again however many ticks pass")
    void settledShipCostsNothing() {
        fit();
        tick(3);
        long before = system.derivations();
        tick(500);
        assertEquals(before, system.derivations(), "no derivation without a change");
        destroy(gun());
        tick(1);
        assertEquals(before + 1, system.derivations(), "one change, one derivation");
    }

    @Test
    @DisplayName("persistence: a restored record keeps what she latched, and a restored loss stays a loss")
    void installRestoresLatchedState() {
        fit();
        tick(1);
        destroy(gun());
        tick(1);
        ShipCombatRecord saved = system.snapshotDirty().get(0);
        system.acknowledge(List.of(saved));
        assertTrue(system.snapshotDirty().isEmpty());

        // A new process: the same registry state, a fresh system, the saved record installed.
        ShipCombatStatusSystem restarted = new ShipCombatStatusSystem(new ShipCombatStatusSystem.Sources(
                registry, ledgerOf(registry), ship -> Optional.of(view()), (ship, cell) -> Optional.of(GRID),
                ship -> blocks));
        registry.addCommitListener(restarted);
        restarted.tick(now, List.of());
        restarted.install(saved);
        restarted.tick(++now, List.of(SHIP));
        assertEquals(saved.fielded(), restarted.record(SHIP).orElseThrow().fielded());
        assertEquals(ShipCombatStatus.MISSION_KILLED, restarted.status(SHIP));
        assertEquals(saved.since(), restarted.record(SHIP).orElseThrow().since(), "the kill is not re-dated");
    }

    // ------------------------------------------------------------------ helpers

    @Test
    void checkpointNeedsSettledDerivationAndStructureRatherThanJustACleanSave() {
        assertTrue(system.checkpointRecord(SHIP).isEmpty());
        fit();
        blocks = OptionalInt.of(200);
        tick(1);
        ShipCombatRecord before = system.record(SHIP).orElseThrow();
        assertTrue(system.checkpointRecord(SHIP).orElseThrow() == before, "retain the immutable published value");
        system.acknowledge(List.of(before));
        assertTrue(system.checkpointRecord(SHIP).isPresent(), "clean history still needs a checkpoint");
        structureChanged();
        assertTrue(system.checkpointRecord(SHIP).isEmpty());
        tick(1);
        assertTrue(system.record(SHIP).orElseThrow() == before, "the delayed recount has not changed the record");
        assertTrue(system.checkpointRecord(SHIP).isEmpty());
        tick(ShipCombatStatusSystem.RECOUNT_INTERVAL_TICKS);
        assertTrue(system.checkpointRecord(SHIP).isPresent());
        system.reset(SHIP, now);
        assertTrue(system.checkpointRecord(SHIP).isEmpty(), "a fresh record is not a settled derivation");
    }

    @Test
    void checkpointRefusesUnretainedPowerGraceAndUnsolvableTopology() {
        fit();
        tick(1);
        assertTrue(system.checkpointRecord(SHIP).isPresent());
        generation = 0;
        topologyVersion++;
        tick(1);
        assertTrue(system.pendingSince(SHIP).isPresent());
        assertTrue(system.checkpointRecord(SHIP).isEmpty());
        generation = 1_000;
        topologyVersion++;
        tick(1);
        assertTrue(system.checkpointRecord(SHIP).isPresent());
        solvable = false;
        tick(1);
        assertTrue(system.checkpointRecord(SHIP).isEmpty());
        solvable = true;
        tick(1);
        assertTrue(system.checkpointRecord(SHIP).isPresent());
    }

    @Test
    void checkpointRefusesPendingDamageProvenanceEvenWhenTheRecordIsAlreadySaved() {
        fit();
        blocks = OptionalInt.of(200);
        tick(1);
        system.onDamageOutcome(committedRemoval(new ShipKey(99), "hostile"));
        assertTrue(system.checkpointRecord(SHIP).isEmpty());
        tick(1);
        system.acknowledge(system.snapshotDirty());
        assertTrue(system.checkpointRecord(SHIP).isEmpty(), "uncounted strike provenance remains live");
        structureChanged();
        tick(ShipCombatStatusSystem.RECOUNT_INTERVAL_TICKS);
        assertTrue(system.checkpointRecord(SHIP).isPresent());
        ComponentRecord gun = gun();
        registry.remove(gun.key(), SHIP, gun.revision(), ComponentCause.DAMAGE, stamp()).orElseThrow();
        tick(1);
        system.acknowledge(system.snapshotDirty());
        assertTrue(system.checkpointRecord(SHIP).isEmpty(), "the removal ledger is not the bounded display history");
    }

    /** A generator, one beam mount charged with nothing, a thruster, all on the grid. */
    private void fit() {
        register(PowerTypes.GENERATOR, new BlockCell(5, 0, 0), generator());
        register(WeaponTypes.BEAM_MOUNT, new BlockCell(0, 0, 0), beam(0));
        register(ThrusterTypes.MAIN_ENGINE, new BlockCell(0, 0, -4), new ThrusterExtension(ThrusterTypes.MAIN_ENGINE,
                100_000.0, ActuatorControlState.ENABLED, 1.0, 0.0, Optional.empty()));
    }

    private ComponentRecord gun() {
        return registry.byCapability(SHIP, WeaponTypes.WEAPON_MOUNT).get(0);
    }

    private ComponentKey generatorKey() {
        for (ComponentRecord record : registry.recordsOf(SHIP)) {
            if (record.typeId().equals(PowerTypes.GENERATOR)
                    && record.operatingState() == ComponentOperatingState.OPERATIONAL) {
                return record.key();
            }
        }
        throw new AssertionError("no generator");
    }

    private ComponentRecord register(ComponentTypeId type, BlockCell cell, ComponentExtension extension) {
        return registry.register(SHIP, type, new ComponentPlacement(cell, UP), new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL, Optional.of(extension), ComponentCause.FIXTURE, stamp())
                .orElseThrow();
    }

    private void destroy(ComponentRecord record) {
        ComponentRecord live = registry.get(record.key(), SHIP).orElseThrow();
        registry.update(live.key(), SHIP, live.revision(), new ComponentHealth(0, live.health().maximum()),
                ComponentOperatingState.DESTROYED, live.extension(), ComponentCause.DAMAGE, stamp()).orElseThrow();
    }

    /** A structural change a Voidcraft commit made: damage, here. */
    private void structureChanged() {
        structureChanged(Optional.of(new dev.voidcraft.model.block.PlanId(now)));
    }

    private void structureChanged(Optional<dev.voidcraft.model.block.PlanId> plan) {
        system.onStructureChanged(new dev.voidcraft.model.block.ShipStructureChange(
                new dev.voidcraft.model.ship.ShipHandle(SHIP, dev.voidcraft.model.ship.ShipEpoch.INITIAL),
                dev.voidcraft.model.space.BlockRegion.of(new BlockCell(0, 0, 0)),
                dev.voidcraft.model.block.StructureChangeKind.values()[0], stamp(), plan));
    }

    private void tick(int ticks) {
        for (int i = 0; i < ticks; i++) {
            system.tick(++now, List.of(SHIP));
        }
    }

    private TickStamp stamp() {
        return new TickStamp(now);
    }

    private PowerAllocationView view() {
        return new PowerAllocationView(SHIP, topologyVersion,
                solvable ? PowerDegradeReason.NONE : PowerDegradeReason.values()[1],
                Map.of(GRID, new PowerNetworkFlow(GRID, generation, 0, 0, 0, generation, 0)),
                Map.of(), Map.of(), stored, 0);
    }

    private static PowerLinkExtension generator() {
        return new PowerLinkExtension(PowerTypes.GENERATOR, 1_024, 16, true);
    }

    private static WeaponExtension beam(int charge) {
        return new WeaponExtension(WeaponTypes.BEAM_MOUNT, WeaponKind.BEAM, 400,
                new WeaponState(charge, 0, 0, ThermalAlarmLevel.NOMINAL));
    }

    private static Set<ComponentKey> keys(List<LostEquipment> rows, EquipmentLoss loss) {
        Set<ComponentKey> out = new HashSet<>();
        for (LostEquipment row : rows) {
            if (row.loss() == loss) {
                out.add(row.component());
            }
        }
        return out;
    }

    private static ComponentConditionLedger ledgerOf(ComponentRegistry registry) {
        ComponentConditionLedger ledger = new ComponentConditionLedger(registry);
        registry.addCommitListener(ledger);
        return ledger;
    }
}
