package dev.voidcraft.bootstrap.cascade;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.launcher.LauncherCommandOrigin;
import dev.voidcraft.domain.weapon.WeaponCommandOrigin;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.component.ComponentKey;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #171's authority test: no client decided any outcome of the engagement.
 *
 * <p>"Client" here means anything that is not the server's own tick: a wire-originating request,
 * or a crew member reaching past what their seat grants. The engagement has exactly one path by
 * which a person changes anything — a seated session submitting an envelope through the station
 * pipeline, which the server then decides — and these cases prove both halves: every outcome in the
 * fight traces to that path, and every other door is shut.
 */
class CascadeEngagementAuthorityTest {

    private static CascadeEngagement fight;

    @BeforeAll
    static void fight() {
        fight = CascadeEngagement.fought();
    }

    @Test
    @DisplayName("every hit that landed was submitted by the server, naming the crew member who ordered it")
    void everyHitNamesTheCrewMemberWhoOrderedIt() {
        assertFalse(fight.accepted.isEmpty());
        for (DamageRequest request : fight.accepted) {
            DamageProvenance provenance = request.provenance().orElseThrow(
                    () -> new AssertionError("an anonymous hit decided an outcome: " + request));
            if (request.ship().ship().equals(fight.harness.attacker)) {
                assertEquals(CascadeCombat.GUNNER, provenance.actor(), request.toString());
                assertEquals(Optional.of(fight.harness.ship), provenance.sourceShip());
                assertEquals(Optional.of(fight.gunner.session()), provenance.stationSession());
            } else {
                assertEquals(fight.harness.ship, request.ship().ship(), "only the two ships are ever struck");
                assertEquals(CascadeCombat.RAIDER_GUNNER, provenance.actor(), request.toString());
                assertEquals(Optional.of(fight.raiderGunner.session()), provenance.stationSession());
            }
        }
    }

    @Test
    @DisplayName("every command the fight applied came from a crew member's own seated session")
    void everyAppliedCommandCameFromASeat() {
        Set<Object> seated = fight.combat.seats.values().stream()
                .map(CascadeCombat.Seat::session).collect(Collectors.toSet());
        List<CommandAcknowledgement> applied = fight.combat.drained.stream()
                .filter(ack -> ack.status() == CommandStatus.APPLIED).toList();
        assertTrue(applied.size() >= 10, "the fight is made of commands: " + applied.size());
        applied.forEach(ack -> assertTrue(seated.contains(ack.session()), ack.toString()));
    }

    @Test
    @DisplayName("a request that arrives from a client is refused at every door that decides an outcome")
    void clientOriginIsRefusedEverywhere() {
        CascadeEngagement fresh = CascadeEngagement.fought();
        int solidBefore = fresh.raiderSolidCells();
        DamageRequest replayed = fresh.accepted.get(0);

        assertFalse(fresh.harness.damage.submit(DamageOrigin.CLIENT, replayed).isAvailable(),
                "a client cannot hand the damage engine a hit");
        assertFalse(fresh.harness.weapons.requestFire(WeaponCommandOrigin.CLIENT, fresh.harness.handle(),
                        fresh.combat.resoluteBeam, CascadeCombat.STARBOARD, 999L, fresh.harness.tick()).isAvailable(),
                "a client cannot fire a mount");
        assertFalse(fresh.harness.launchers.requestLaunch(LauncherCommandOrigin.CLIENT, fresh.harness.handle(),
                        fresh.combat.resoluteLauncher, Optional.of(new TargetRef(fresh.harness.attacker)),
                        CascadeCombat.STARBOARD, 999L, fresh.harness.tick()).isAvailable(),
                "a client cannot launch a round");
        fresh.harness.run(40);
        assertEquals(solidBefore, fresh.raiderSolidCells(), "and nothing it asked for happened");
    }

    @Test
    @DisplayName("a seat cannot command what its role does not grant, another ship's station, or a replayed sequence")
    void aSeatCannotReachPastItsGrant() {
        CascadeEngagement fresh = CascadeEngagement.fought();
        CascadeCombat combat = fresh.combat;

        // Engineering is seated on the Resolute and holds no WEAPONS grant.
        combat.press(fresh.engineer, StationCommandKinds.WEAPON_REQUEST_FIRE,
                new CommandTarget.OnComponent(combat.resoluteBeam),
                new CommandPayload.WeaponFireRequestPayload(CascadeCombat.STARBOARD));
        fresh.harness.run(1);
        assertEquals(StationFaultCode.NO_PERMISSION, lastFor(combat, fresh.engineer).reason().orElseThrow());

        // The raider's gunner names the Resolute's own Tactical station and launcher.
        CommandAcknowledgement boarding = combat.gateway.submit(new CommandEnvelope(
                fresh.raiderGunner.session(), 900L, StationCommandKinds.LAUNCHER_REQUEST_LAUNCH,
                fresh.harness.handle(), fresh.gunner.station().id(),
                new CommandTarget.OnComponent(combat.resoluteLauncher),
                new CommandPayload.LauncherFireRequestPayload(
                        Optional.of(new TargetRef(fresh.harness.ship)), CascadeCombat.STARBOARD)),
                fresh.harness.tick());
        assertEquals(CommandStatus.REJECTED, boarding.status(),
                "a session on one ship cannot command another's station: " + boarding);
        assertEquals(StationFaultCode.NOT_AUTHENTICATED, boarding.reason().orElseThrow());

        // The gunner's own first shot, submitted again word for word.
        CommandAcknowledgement replay = combat.gateway.submit(new CommandEnvelope(
                fresh.gunner.session(), fresh.spinalDrain.sequence(), StationCommandKinds.WEAPON_REQUEST_FIRE,
                fresh.harness.handle(), fresh.gunner.station().id(),
                new CommandTarget.OnComponent(new ComponentKey(fresh.combat.resoluteBeam.value())),
                new CommandPayload.WeaponFireRequestPayload(CascadeCombat.STARBOARD)), fresh.harness.tick());
        assertEquals(StationFaultCode.REPLAY_OR_SEQUENCE, replay.reason().orElseThrow(),
                "a replayed envelope is refused before it reaches the weapon");
    }

    @Test
    @DisplayName("the same crews giving the same orders produce the same fight, twice")
    void theEngagementIsDeterministic() {
        CascadeEngagement second = CascadeEngagement.fought();
        assertEquals(fight.plans.keySet(), second.plans.keySet());
        for (var ship : fight.plans.keySet()) {
            assertEquals(
                    fight.plans.get(ship).stream().map(plan -> plan.mutations()).toList(),
                    second.plans.get(ship).stream().map(plan -> plan.mutations()).toList(),
                    "the same cells are struck on " + ship + " in the same order");
        }
        assertEquals(fight.torpedoImpactTick, second.torpedoImpactTick);
        assertEquals(fight.analysedTick, second.analysedTick);
        assertEquals(fight.lockedTick, second.lockedTick);
        assertEquals(fight.volleysToDisable, second.volleysToDisable);
        assertEquals(fight.ticksFromDisabledToBlind, second.ticksFromDisabledToBlind);
    }

    private static CommandAcknowledgement lastFor(CascadeCombat combat, CascadeCombat.Seat seat) {
        List<CommandAcknowledgement> of = combat.drained.stream()
                .filter(ack -> ack.session().equals(seat.session())).toList();
        return of.get(of.size() - 1);
    }
}
