package dev.voidcraft.bootstrap.cascade;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.ShieldImpactPresentation;
import dev.voidcraft.client.shield.ShieldImpactEffects;
import dev.voidcraft.contract.atmosphere.DecompressionShipProjection;
import dev.voidcraft.contract.atmosphere.DecompressionSourceProjection;
import dev.voidcraft.model.bridge.AlertSource;
import dev.voidcraft.model.shield.ShieldImpactSeverity;
import dev.voidcraft.model.shield.ShieldRegion;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #31 acceptance criterion 6, at the client rather than at the authoritative source.
 *
 * <p>{@link CascadeAuthorityTest} already proves the server decides disclosure correctly. What it
 * cannot show is whether a connected client ends up rendering the cascade the server committed:
 * every one of its assertions reads a projector's return value, and a projection nobody encodes,
 * sends, decodes, or turns into a cue is a claim about the server, not about feedback.
 *
 * <p>These cases run the same scripted shot with four clients connected to it, and assert what
 * each one is left holding after the bytes have been through the real packet codecs and the real
 * client-side stores.
 */
class CascadeClientPresentationTest {

    @Test
    @DisplayName("the Damage Control client is sent the breach, and the observer is sent none of it")
    void theBreachReachesTheEntitledClientAndNoOther() {
        CascadeClients clients = new CascadeClients();
        CascadeRun run = CascadeRun.armed(CascadeShip.IMPACT_ARMOUR_CELL, clients);
        assertTrue(run.detonated(), "the run must have landed a shot to replicate anything about");

        CascadeClients.Client chief = clients.damageControl();
        assertTrue(chief.decompressionPacketsReceived() > 0,
                "the seated Damage Control operator must actually be sent the venting ship");

        assertTrue(
                chief.decodedStates().stream()
                        .flatMap(state -> state.sources().stream())
                        .anyMatch(DecompressionSourceProjection::vacuum),
                "and what survived the wire must have described the vacuum aperture");

        DecompressionShipProjection held = chief.decompressionState().orElseThrow();
        assertEquals(
                run.published().topologyVersion(),
                held.topologyVersion(),
                "the state it settles on must name the topology version the server committed");

        CascadeClients.Client observer = clients.observer();
        assertEquals(0, observer.decompressionPacketsReceived(),
                "an unauthorized observer must be sent no compartment interior at all");
        assertEquals(0L, observer.decompressionBytes(),
                "not even the bytes that would tell it something changed");
        assertFalse(observer.decompressionState().isPresent(),
                "and must be left holding nothing");
    }

    @Test
    @DisplayName("the impact is lighting, audio, and a status line on every client that could see it")
    void theImpactBecomesLightingAudioAndStatusOnEveryClient() {
        CascadeClients clients = new CascadeClients();
        CascadeRun run = CascadeRun.armed(CascadeShip.IMPACT_ARMOUR_CELL, clients);
        ShieldImpactSeverity committed = run.impact().orElseThrow().severity();

        CascadeClients.Client absent = clients.client(CascadeClients.LATE_ACTOR);
        assertEquals(0, absent.shieldPacketsReceived(),
                "a client that was not connected when the round landed is told nothing about it:"
                        + " an impact is a moment, not a state a late joiner can be caught up on");

        for (CascadeClients.Client client : clients.all()) {
            if (client.actor() == CascadeClients.LATE_ACTOR) {
                continue;
            }
            assertEquals(1, client.shieldPacketsReceived(),
                    client.name() + " must be sent the one impact its ship took");

            ShieldImpactEffects.ImpactCue cue = client.impactCues().get(0);
            assertEquals(committed, cue.severity(),
                    client.name() + " must render the severity the server committed, not its own");
            assertEquals(ShieldRegion.PORT, cue.region(),
                    "and the region the classifier chose");
            assertEquals(
                    ShieldImpactPresentation.statusKey(committed),
                    cue.statusKey(),
                    "the status line is derived from that severity and nothing else");
            assertTrue(cue.audioVolume() > 0.0,
                    client.name() + " must get an audible cue for a hit that carried signal");
        }
    }

    @Test
    @DisplayName("a reduced-flash viewer is damped rather than silenced, and still gets the words")
    void accessibilitySettingsDampenTheSameCommittedOutcome() {
        CascadeClients clients = new CascadeClients();
        CascadeRun run = CascadeRun.armed(CascadeShip.IMPACT_ARMOUR_CELL, clients);
        ShieldImpactSeverity committed = run.impact().orElseThrow().severity();

        ShieldImpactEffects.BridgeFeedback normal =
                clients.helm().feedbackAtImpact().orElseThrow();
        ShieldImpactEffects.BridgeFeedback reduced =
                clients.damageControl().feedbackAtImpact().orElseThrow();

        assertTrue(clients.damageControl().accessibility().flashReduced(),
                "this case is only meaningful if the chief really is a reduced-flash viewer");
        assertEquals(
                ShieldImpactPresentation.flashIntensity(committed, normal(clients)),
                normal.flashIntensity(),
                "the default viewer gets the undamped intensity the severity earns");
        assertTrue(reduced.flashIntensity() > 0.0,
                "a reduced-flash viewer is damped, never silently dropped");
        assertNotEquals(normal.flashIntensity(), reduced.flashIntensity(),
                "and damped means different from the default, or the setting does nothing");
        assertEquals(normal.statusKey(), reduced.statusKey(),
                "both viewers get the same words, because colour is never the only channel");
        assertEquals(normal.severity(), reduced.severity(),
                "accessibility changes presentation, never the committed outcome");
    }

    @Test
    @DisplayName("Helm's readout shows the authority the hit cost, and Engineering's does not carry it")
    void helmReadsItsOwnAuthorityLossAndEngineeringDoesNot() {
        CascadeClients clients = new CascadeClients();
        CascadeRun run = CascadeRun.armed(CascadeShip.IMPACT_ARMOUR_CELL, clients);

        CascadeClients.Client helm = clients.helm();
        assertTrue(helm.helmReadout().present(), "a seated pilot must be shown Helm's own detail");
        assertTrue(helm.helmFeasibleSeen().contains(run.authorityBefore().feasibleCount()),
                "the readout must have shown the intact ship's feasible actuator count");
        assertTrue(helm.helmFeasibleSeen().contains(run.harness.authority().orElseThrow().feasibleCount()),
                "and the reduced one the breach left");
        assertTrue(helm.helmFeasibleSeen().size() > 1,
                "a readout that never changed would not be reporting the cascade at all");
        assertTrue(helm.helmExcludedSeen().contains(1),
                "and it must have named an actuator the allocator excluded");

        assertFalse(clients.engineering().helmReadout().present(),
                "an Engineering seat is crew and still receives no Helm actuator detail");
        assertTrue(clients.engineering().engineeringReadout().present(),
                "it receives its own power detail instead");
        assertFalse(clients.helm().engineeringReadout().present(),
                "and the pilot does not receive Engineering's");
    }

    @Test
    @DisplayName("the atmosphere alarm reaches Damage Control alone; the level itself reaches all crew")
    void theAtmosphereAlarmIsRoleScopedButTheShipLevelIsNot() {
        CascadeClients clients = new CascadeClients();
        CascadeRun run = CascadeRun.armed(CascadeShip.IMPACT_ARMOUR_CELL, clients);
        assertTrue(run.atmosphereAlertSeen(),
                "this case needs the cascade to have actually raised an atmosphere alert");

        assertTrue(clients.damageControl().alertSourcesSeen().contains(AlertSource.ATMOSPHERE),
                "the chief must be told which condition is sounding");
        assertFalse(clients.helm().alertSourcesSeen().contains(AlertSource.ATMOSPHERE),
                "the pilot must not be told the ship's interior is open");
        assertFalse(clients.engineering().alertSourcesSeen().contains(AlertSource.ATMOSPHERE),
                "and neither must the engineer, whose seat grants POWER and not DAMAGE_CONTROL");
        assertTrue(clients.helm().alertReadout().available(),
                "but the pilot is crew and is still told there is something to be alarmed about");
        assertTrue(clients.helm().alertLevelsSeen().size() > 1,
                "and that ship-wide level must have moved during the run");

        assertFalse(clients.observer().alertReadout().available(),
                "an unauthorized observer is told nothing, not even that the crew is alarmed");
    }

    /** The default viewer's settings, read from the client the rig gave them to. */
    private static dev.voidcraft.client.bridge.AccessibilityConfig normal(CascadeClients clients) {
        return clients.helm().accessibility();
    }
}
