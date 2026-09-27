package dev.voidcraft.bootstrap.cascade;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.bridge.TacticalFirePresets;
import dev.voidcraft.domain.shield.ShieldImpactEvent;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.bridge.AlertSource;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.propulsion.ActuatorExclusionReason;
import dev.voidcraft.model.repair.RepairKind;
import dev.voidcraft.model.repair.RepairStatus;
import dev.voidcraft.model.sensor.IffRelation;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.weapon.WeaponKind;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #171's automatable portion: the sixteen beats, in order, on the extended cascade harness.
 *
 * <p>One fight is fought for the whole class — it is deterministic, and {@link
 * CascadeEngagementAuthorityTest} proves that by fighting it twice — and every case reads what
 * that fight recorded from committed authoritative state on the tick it happened. The display
 * names are the beat list in {@code docs/combat-scenario.md}, so a failing case names the beat that
 * stopped working.
 */
class CascadeEngagementTest {

    private static CascadeEngagement fight;

    @BeforeAll
    static void fight() {
        fight = CascadeEngagement.fought();
    }

    @Test
    @DisplayName("beat 1: the crew board, and the Ship API — not the protocol — says they are at their consoles")
    void beat01Board() {
        for (CascadeCombat.Seat seat : List.of(fight.pilot, fight.gunner, fight.engineer, fight.damageControl)) {
            var session = fight.combat.protocol.session(seat.session()).orElseThrow(
                    () -> new AssertionError(seat.actor() + " was never seated"));
            assertEquals(StationAccessMode.PHYSICAL, session.access(), "a console seat is a physical one");
            assertEquals(fight.harness.ship, session.ship());
            assertEquals(seat.station().id(), session.station());
        }
        assertEquals(StationFaultCode.WRONG_CONTEXT.name(), fight.impostorRefusal,
                "someone standing across the hull from the Tactical console cannot sit at it");
    }

    @Test
    @DisplayName("beat 2: Helm and Tactical hold exclusive control leases, and the Helm lease is what grants the stick")
    void beat02Leases() {
        var helmLease = fight.combat.protocol.leaseOf(fight.pilot.session()).orElseThrow();
        var tacticalLease = fight.combat.protocol.leaseOf(fight.gunner.session()).orElseThrow();
        assertEquals(StationRoles.HELM, helmLease.role());
        assertEquals(StationRoles.TACTICAL, tacticalLease.role());
        assertEquals(helmLease.id(), fight.combat.helmLeases.controllingLease(fight.harness.ship),
                "the pilot's lease, not a server grant, is what controls the ship");
        assertEquals(helmLease.id(), fight.harness.helm.tokenOf(fight.harness.ship).orElseThrow().id());
    }

    @Test
    @DisplayName("beat 3: Forward moves the hull under the published wrench, and Back stops it")
    void beat03Maneuver() {
        double forward = fight.anchorAfterForward.z() - fight.anchorBeforeManeuver.z();
        assertTrue(forward > 0.1, "Forward must move the hull along +Z, moved " + forward + " m");
        assertTrue(fight.anchorAfterStop.z() > fight.anchorAfterForward.z(), "the hull coasts while braking");
        assertTrue(fight.peakSpeed > 0.1, "peak speed was " + fight.peakSpeed);
        assertTrue(fight.speedAfterStop < fight.peakSpeed / 100.0,
                "Back must bring the hull nearly to rest: " + fight.speedAfterStop + " of " + fight.peakSpeed);
        List<CommandAcknowledgement> helm = fight.combat.drainedOf(StationCommandKinds.HELM_SET_INTENT);
        assertTrue(helm.size() >= 3, "Forward, Back, and All Stop all went through the bus: " + helm);
        helm.forEach(ack -> assertEquals(CommandStatus.APPLIED, ack.status(), ack.toString()));
    }

    @Test
    @DisplayName("beat 4: the enemy is discovered by the gunner's own seat, and deepened to an analysis")
    void beat04Discover() {
        assertFalse(fight.contactPlottedOnArrival, "nothing is known before the raider's first tick in the sky");
        assertTrue(fight.firstContactTick > 0, "the first plot comes from a sweep, a tick or more later");
        assertTrue(fight.analysedTick > fight.firstContactTick,
                "a scan deepens over time: contact at " + fight.firstContactTick + ", analysis at "
                        + fight.analysedTick);
        assertTrue(fight.tiersSeen.containsAll(List.of(ScanTier.BASIC, ScanTier.DEEP)), fight.tiersSeen.toString());
        var seat = fight.harness.knowledge.knowledgeOf(CascadeEngagement.observerOf(fight.gunner))
                .orElseThrow().context();
        assertEquals(CascadeCombat.GUNNER, seat.actor(),
                "the observer is the gunner's own session, reconciled by SensorObserverSync");
        assertEquals(StationRoles.TACTICAL, seat.role());
    }

    @Test
    @DisplayName("beat 5: Next Target designates through the pipeline, and the lock is acquired and held")
    void beat05Lock() {
        assertTrue(fight.lockedTick > 0, "a lock takes time to acquire");
        assertEquals(CascadeEngagement.LOCK_HOLD_TICKS, fight.lockHeldTicks,
                "the lock must hold for every tick the gunner waits on it");
        CommandAcknowledgement designate = fight.combat.drainedOf(StationCommandKinds.TARGETING_SELECT).stream()
                .filter(ack -> ack.session().equals(fight.gunner.session())).findFirst().orElseThrow();
        assertEquals(CommandStatus.APPLIED, designate.status());
    }

    @Test
    @DisplayName("beat 6: the spinal beam leaves the ship and strikes the raider (#226)")
    void beat06Beam() {
        assertEquals(CommandStatus.APPLIED, fight.spinalDrain.status(), fight.spinalDrain.toString());
        assertNotNull(fight.spinalShot, "the fire hook must see the shot");
        assertEquals(WeaponKind.SPINAL, fight.spinalShot.kind());
        assertTrue(fight.spinalShot.hit(), "the ray must reach a hull");
        assertTrue(fight.spinalShot.endpointModel().x() < -100.0,
                "and the tracer must run out to the other ship, not stop on this one: " + fight.spinalShot);
        assertTrue(plansOn(fight.harness.attacker).stream()
                        .anyMatch(plan -> plan.causeRef().equals("weapon:" + fight.combat.resoluteBeam)),
                "the struck ship is the raider: " + fight.plans);
    }

    @Test
    @DisplayName("beat 7: Launch sends a guided torpedo at the seat's designation (#235), and it flies")
    void beat07Torpedo() {
        TacticalFirePresets.Submit launch = (TacticalFirePresets.Submit) fight.launchPress;
        CommandPayload.LauncherFireRequestPayload payload =
                (CommandPayload.LauncherFireRequestPayload) launch.payload();
        assertEquals(Optional.of(new TargetRef(fight.harness.attacker)), payload.target(),
                "the console names the ship the gunner designated");
        assertEquals(CascadeCombat.STARBOARD, payload.aimDirectionModel(), "and aims the tube along its own axis");
        assertEquals(CommandStatus.APPLIED, fight.launchDrain.status(), fight.launchDrain.toString());
        assertNotNull(fight.torpedoAtLaunch, "a real round must be in the registry");
        assertEquals(Optional.of(new TargetRef(fight.harness.attacker)), fight.torpedoAtLaunch.target());
        DamageProvenance provenance = fight.torpedoAtLaunch.provenance().orElseThrow();
        assertEquals(CascadeCombat.GUNNER, provenance.actor(), "the round carries the gunner's identity");
        assertTrue(fight.torpedoRangeTrack.size() > 5, "the round must be seen in flight");
        for (int i = 1; i < fight.torpedoRangeTrack.size(); i++) {
            assertTrue(fight.torpedoRangeTrack.get(i) < fight.torpedoRangeTrack.get(i - 1),
                    "it closes on the raider every tick: " + fight.torpedoRangeTrack);
        }
        assertTrue(fight.torpedoImpactTick > 0);
    }

    @Test
    @DisplayName("beat 8: the raider's shield reacts to the beam and to the torpedo")
    void beat08EnemyShieldsReact() {
        assertTrue(fight.raiderShieldImpacts.size() >= 2, fight.raiderShieldImpacts.toString());
        long beamTick = fight.spinalShot.tick().tick();
        assertTrue(fight.raiderShieldImpacts.stream().anyMatch(event -> event.tick().tick() == beamTick),
                "one impact on the tick the beam resolved");
        long torpedoCommit = plansOn(fight.harness.attacker).stream()
                .filter(plan -> plan.causeRef().startsWith("projectile:"))
                .mapToLong(plan -> fight.committedAt.get(plan)).min().orElseThrow();
        assertTrue(fight.raiderShieldImpacts.stream().anyMatch(event -> event.tick().tick() == torpedoCommit),
                "and one on the tick the torpedo's hit committed: " + fight.raiderShieldImpacts);
        assertTrue(fight.raiderShieldImpacts.stream().filter(event -> event.tick().tick() == beamTick)
                        .anyMatch(event -> event.absorbedEnergy() > 0),
                "the beam met a charged region, which absorbed part of it");
        fight.raiderShieldImpacts.forEach(event -> assertEquals(fight.harness.attacker, event.ship()));
    }

    @Test
    @DisplayName("beat 9: the raider's shield collapses, and what it could not hold carries onto the hull")
    void beat09CollapseOrBypass() {
        assertTrue(fight.raiderShieldImpacts.stream().anyMatch(ShieldImpactEvent::collapsed),
                "a spinal shot overflows what a one-emitter region holds: " + fight.raiderShieldImpacts);
        // The neutral-frequency rounds used to bypass half of every hit here, because the default
        // shield sat 0.5 GHz from them, inside the excellent-match band. A shield that nobody tuned
        // is now out of range of a weapon that nobody tuned, so the hull is reached only through
        // what the collapsing region could not hold.
        assertTrue(fight.raiderShieldImpacts.stream().allMatch(event -> event.bypassPermille() == 0),
                "untuned rounds against an untuned shield bypass nothing: " + fight.raiderShieldImpacts);
    }

    @Test
    @DisplayName("beat 10: the raider's hull is damaged")
    void beat10EnemyHull() {
        assertTrue(fight.raiderSolidAfterFirstVolley < fight.raiderSolidBefore,
                fight.raiderSolidBefore + " -> " + fight.raiderSolidAfterFirstVolley);
        assertTrue(plansOn(fight.harness.attacker).stream().anyMatch(plan -> !plan.mutations().isEmpty()));
    }

    @Test
    @DisplayName("beat 11: the raider returns fire, and the Resolute's starboard shield reacts")
    void beat11ReturnFire() {
        assertEquals(CommandStatus.APPLIED, fight.returnLaunchDrain.status(), fight.returnLaunchDrain.toString());
        assertEquals(fight.raiderGunner.session(), fight.returnLaunchDrain.session(),
                "the launch came from the raider's own Tactical seat");
        assertFalse(fight.resoluteShieldImpacts.isEmpty(), "the Resolute's shield must record the hit");
        assertEquals(ShieldRegion.STARBOARD, fight.resoluteShieldImpacts.get(0).region());
        assertFalse(fight.raiderRounds.isEmpty(), "the raider's round was in flight");
        assertTrue(plansOn(fight.harness.ship).stream()
                        .allMatch(plan -> fight.raiderRounds.contains(plan.causeRef())),
                "every hit on the Resolute is the raider's round: " + fight.raiderRounds);
    }

    @Test
    @DisplayName("beat 12: the crew receive typed alerts for each thing that happened to them")
    void beat12Alerts() {
        assertTrue(fight.resoluteAlertKinds.containsAll(List.of(
                        ShipAlertKind.TORPEDO_INCOMING,
                        ShipAlertKind.SHIELDS_HIT,
                        ShipAlertKind.SHIELDS_COLLAPSED,
                        ShipAlertKind.HULL_BREACH,
                        ShipAlertKind.DECOMPRESSION,
                        ShipAlertKind.PROPULSION_OFFLINE)),
                "seen: " + fight.resoluteAlertKinds);
        assertTrue(fight.bridgeAlertSources.containsAll(List.of(AlertSource.SHIELDS, AlertSource.ATMOSPHERE)),
                "the bridge alert list too: " + fight.bridgeAlertSources);
    }

    @Test
    @DisplayName("beat 13: a real subsystem consequence — conduit, power, propulsion, and atmosphere")
    void beat13Consequence() {
        assertEquals(ComponentOperatingState.DESTROYED, fight.conduitAfterHit.orElseThrow().operatingState(),
                "the critical conduit is struck to zero");
        assertTrue(fight.starboardThrusterWattsBefore > 0);
        assertEquals(0, fight.starboardThrusterWattsAfterHit, "the starboard thruster is fed nothing");
        assertEquals(Optional.of(ActuatorExclusionReason.POWER_STARVED), fight.starboardThrusterExclusion);
        int feasibleBefore = fight.authorityBeforeHit.orElseThrow().feasibleCount();
        int feasibleAfter = fight.authorityAfterHit.orElseThrow().feasibleCount();
        assertEquals(feasibleBefore - 1, feasibleAfter, "Helm loses exactly one actuator");
        assertEquals(1, fight.authorityAfterHit.orElseThrow().exclusions().powerStarved());
        assertTrue(fight.deck6StarboardPressureBefore > 90_000.0);
        assertTrue(fight.deck6StarboardPressureAfter < 50_000.0,
                "Deck 6 starboard vents: " + fight.deck6StarboardPressureAfter + " Pa");
    }

    @Test
    @DisplayName("beat 14: Damage Control repairs the conduit, and the starboard thruster is fed again")
    void beat14Repair() {
        assertNotNull(fight.conduitTask, "the damage commit must mint a conduit task");
        assertEquals(RepairKind.CONDUIT, fight.conduitTask.kind());
        assertTrue(fight.conduitTask.causeRef().startsWith("projectile:"), fight.conduitTask.causeRef());
        assertEquals(RepairStatus.STARTED, fight.repairStart.status(), fight.repairStart.toString());
        assertTrue(fight.repairCommittedTick >= 0, "the repair must commit");
        assertEquals(ComponentOperatingState.OPERATIONAL, fight.conduitAfterRepair.orElseThrow().operatingState());
        assertEquals(fight.starboardThrusterWattsBefore, fight.starboardThrusterWattsAfterRepair,
                "the starboard thruster is served what it was before the hit");
        assertEquals(1, fight.combat.kit.consumed(), "the repair consumed exactly the material it reserved");
    }

    @Test
    @DisplayName("beat 15: the crew keep fighting — the beam and a second torpedo go out after the repair")
    void beat15KeepFighting() {
        assertFalse(fight.secondVolleyDrains.isEmpty());
        fight.secondVolleyDrains.forEach(ack -> {
            assertNotNull(ack, "every later press reached the bus and was drained: " + fight.secondVolleyDrains);
            assertEquals(CommandStatus.APPLIED, ack.status(), ack.toString());
        });
        long firesApplied = fight.secondVolleyDrains.stream()
                .filter(ack -> ack.kind().equals(StationCommandKinds.WEAPON_REQUEST_FIRE)).count();
        assertEquals(firesApplied, fight.laterSpinalShots.size(),
                "each applied fire order produced exactly one new shot: " + fight.laterSpinalShots);
        fight.laterSpinalShots.forEach(shot -> assertEquals(WeaponKind.SPINAL, shot.kind()));
        // Whether each later shot struck is reported, not asserted: the spinal mount fires along a
        // fixed axis, and after the first volley that axis runs down the tunnel its own first shot
        // cut. The verification record carries the outcome of every shot.
        System.out.println("issue-171 later-spinal-shots " + fight.laterSpinalShots.stream()
                .map(shot -> "tick=" + shot.tick().tick() + " hit=" + shot.hit()
                        + " endpointX=" + shot.endpointModel().x())
                .toList());
        assertTrue(fight.secondVolleyDrains.stream()
                .anyMatch(ack -> ack.kind().equals(StationCommandKinds.LAUNCHER_REQUEST_LAUNCH)));
        assertTrue(fight.secondVolleyDrains.stream()
                .anyMatch(ack -> ack.kind().equals(StationCommandKinds.WEAPON_REQUEST_FIRE)));
        long torpedoHits = plansOn(fight.harness.attacker).stream()
                .filter(plan -> plan.causeRef().startsWith("projectile:")).count();
        assertTrue(torpedoHits >= 2, "a second torpedo must reach the raider: " + fight.plans);
    }

    @Test
    @DisplayName("beat 16: the raider is disabled — its plant feeds nothing, its crew goes blind, and Launch refuses")
    void beat16Outcome() {
        assertTrue(fight.raiderDisabled(), "read from the raider's own allocation");
        assertEquals(0, fight.raiderLauncherWattsAtEnd);
        assertEquals(0, fight.raiderArrayWattsAtEnd);
        assertEquals(0, fight.raiderEmitterWattsAtEnd, "its shield cannot recharge");
        assertEquals(0, fight.raiderGenerationServingLauncherAtEnd);
        assertFalse(fight.raiderContactOfResolutePlottedAtEnd,
                "with the array dark, the Resolute ages out of its plot");
        assertTrue(fight.raiderGeneratorsOperatingAtEnd < CascadeRaider.GENERATOR_CELLS.size(),
                "a torpedo reached the plant and destroyed a generator");
        assertTrue(List.of(LockState.BROKEN, LockState.UNLOCKED, LockState.RELEASED).contains(fight.raiderLockAtEnd),
                "and its fire control lost its lock: " + fight.raiderLockAtEnd);
        assertEquals(new TacticalFirePresets.Refused(TacticalFirePresets.NO_DESIGNATION), fight.raiderLastLaunchPress,
                "its gunner's Launch key has nothing to launch at");
        assertEquals(0, fight.raiderRoundsAfterLastPress);
    }

    @Test
    @DisplayName("each crew reads the other as hostile, earned by what the other did to them (#224, #226)")
    void bothSidesReadHostile() {
        assertEquals(IffRelation.HOSTILE, fight.resoluteReadsRaiderAtEnd);
        assertEquals(IffRelation.HOSTILE, fight.raiderReadsResoluteAtEnd);
    }

    private static List<DamagePlan> plansOn(dev.voidcraft.model.ship.ShipKey ship) {
        return fight.plans.getOrDefault(ship, List.of());
    }
}
