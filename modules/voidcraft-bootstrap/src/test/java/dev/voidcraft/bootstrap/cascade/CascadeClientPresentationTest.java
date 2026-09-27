package dev.voidcraft.bootstrap.cascade;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.shield.ShieldImpactBroadcast;
import dev.voidcraft.client.shield.ShieldImpactEffects;
import dev.voidcraft.contract.atmosphere.DamageControlTaskProjection;
import dev.voidcraft.contract.atmosphere.DecompressionShipProjection;
import dev.voidcraft.contract.atmosphere.DecompressionSourceProjection;
import dev.voidcraft.contract.bridge.BridgeReadoutProjection;
import dev.voidcraft.model.atmosphere.DamageControlTaskKind;
import dev.voidcraft.model.bridge.AlertSource;
import dev.voidcraft.model.shield.ShieldImpactSeverity;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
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
 * <p>These cases run the same scripted shot with six clients connected to it, and assert what each
 * one is left holding after the bytes have been through the real packet codecs and the real
 * client-side stores.
 *
 * <p>One surface here is weaker than that and is labelled where it appears: Helm's and
 * Engineering's <em>console arrays</em> have no Voidcraft wire form and are read from the shipped
 * encoder that fills their vanilla {@code ContainerData}. The role-scoped readout beside them — the
 * alert list, each station's own detail, and the crew roster — is no longer in that position:
 * Issue #110 gave it {@code voidcraft:bridge_readout}, so it is decoded from bytes and read out of
 * the shipped client store like everything else here.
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
            assertEquals(ShieldRegion.STARBOARD, cue.region(),
                    "and the region the classifier chose");
            // Written out rather than re-derived through ShieldImpactPresentation. Calling the
            // same function that produced the value proves only that it is deterministic; a
            // literal is an independent oracle, and it fails if the key scheme ever changes.
            assertEquals("voidcraft:shields.impact.collapse", cue.statusKey(),
                    "the status line names the committed severity in a stable, localizable key");
            assertEquals(1.0, cue.audioVolume(), 1.0e-9,
                    client.name() + " hears a collapse at full intensity, which is what it earns");
            assertTrue(cue.collapse(),
                    "and is told the region collapsed, rather than inferring it from severity");
            assertNotEquals(0, cue.colorRgb(),
                    "and gets a colour, because a renderer needs one to draw the ripple");
        }
    }

    @Test
    @DisplayName("a viewer outside the shipped interest sphere is told nothing about the impact")
    void theInterestSphereDecidesWhoSeesTheFlash() {
        CascadeClients clients = new CascadeClients();
        // Twice the shipped radius down the same axis: far enough that the sphere refuses them,
        // and derived from the constant so it moves if the radius ever does.
        double beyond = ShieldImpactBroadcast.INTEREST_RADIUS_METRES * 2.0;
        clients.placeClient(
                CascadeClients.OBSERVER_ACTOR, new WorldPoint(2000 + beyond, 80, 2000));
        CascadeRun run = CascadeRun.armed(CascadeShip.IMPACT_ARMOUR_CELL, clients);
        assertTrue(run.detonated(), "the run must have landed a shot");

        assertEquals(0, clients.observer().shieldPacketsReceived(),
                "a viewer " + beyond + " m away is outside the 192 m sphere and is told nothing");
        assertEquals(0L, clients.observer().totalBytes(),
                "so its entire share of the cascade is nothing at all");
        assertEquals(1, clients.helm().shieldPacketsReceived(),
                "while a viewer aboard the struck ship still is told, or the rule refuses everyone");
    }

    @Test
    @DisplayName("the committed severity really is the one these expectations are written against")
    void theCascadeCommitsACollapsingStarboardImpact() {
        CascadeRun run = CascadeRun.armed();

        assertEquals(ShieldImpactSeverity.COLLAPSE, run.impact().orElseThrow().severity(),
                "the literal expectations in this class are pinned to COLLAPSE: a 2 000-energy"
                        + " warhead against a single starboard emitter takes the region down. If the"
                        + " cascade's committed severity changes, the literals must be re-derived"
                        + " rather than relaxed back into calls on the code under test");
        assertTrue(run.impact().orElseThrow().collapsed(),
                "and the committed event must say so itself");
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

        assertEquals(ShieldImpactSeverity.COLLAPSE, committed,
                "the literals below are pinned to COLLAPSE; see theCascadeCommitsACollapsingStarboardImpact");
        assertTrue(clients.damageControl().accessibility().flashReduced(),
                "this case is only meaningful if the chief really is a reduced-flash viewer");

        // Literals, not calls back into the function under test. COLLAPSE's base intensity is 1.0,
        // and a reduced-flash viewer is pinned to a steady 0.5 — lower here, which is what
        // "damped" has to mean for this severity. Note the shipped rule is a flat 0.5 rather
        // than a proportional reduction, so for a WEAK hit it would read *higher* than the
        // default; that is the shipped behaviour and this case does not pretend otherwise.
        assertEquals(1.0, normal.flashIntensity(), 1.0e-9,
                "the default viewer gets the undamped intensity the severity earns");
        assertEquals(0.5, reduced.flashIntensity(), 1.0e-9,
                "and the reduced-flash viewer gets the steady damped one, not zero");
        assertTrue(reduced.flashIntensity() < normal.flashIntensity(),
                "which for this severity is genuinely a reduction");
        assertEquals(normal.statusKey(), reduced.statusKey(),
                "both viewers get the same words, because colour is never the only channel");
        assertEquals(normal.severity(), reduced.severity(),
                "accessibility changes presentation, never the committed outcome");
    }

    @Test
    @DisplayName("the damage report the chief's client decodes names the breach at the real cells")
    void theDecodedDamageReportNamesTheBreach() {
        CascadeClients clients = new CascadeClients();
        CascadeRun run = CascadeRun.armed(CascadeShip.IMPACT_ARMOUR_CELL, clients);
        assertTrue(run.taskKindsSeen().contains(DamageControlTaskKind.SEAL_BREACH),
                "this case needs the server to have raised seal-breach work at all");

        List<DamageControlTaskProjection> decoded = clients.damageControl().decodedStates().stream()
                .flatMap(state -> state.tasks().stream())
                .filter(task -> DamageControlTaskKind.SEAL_BREACH.name().equals(task.kind()))
                .toList();
        assertFalse(decoded.isEmpty(),
                "the chief's client must decode the seal-breach work, not merely the server hold it");

        Set<BlockCell> reported = decoded.stream()
                .map(task -> new BlockCell(task.cellX(), task.cellY(), task.cellZ()))
                .collect(Collectors.toSet());
        Set<BlockCell> breached = Set.copyOf(run.harness.atmosphere.breachCells(run.harness.ship));
        assertTrue(breached.containsAll(reported),
                "and every cell it names must be a cell the authoritative breach set actually holds");

        assertTrue(
                clients.helm().decodedStates().isEmpty()
                        && clients.engineering().decodedStates().isEmpty(),
                "while neither Helm nor Engineering decodes any damage report at all");
    }

    @Test
    @DisplayName("Helm's readout shows the authority the hit cost, and Engineering's does not carry it")
    void helmReadsItsOwnAuthorityLossAndEngineeringDoesNot() {
        CascadeClients clients = new CascadeClients();
        CascadeRun run = CascadeRun.armed(CascadeShip.IMPACT_ARMOUR_CELL, clients);

        CascadeClients.Client helm = clients.helm();

        // The console readout, from BridgeStatusSourceImpl — the shipped encoder that fills the
        // integer array a real Helm console reads out of vanilla ContainerData. This is the
        // production path for a control readout; the projector assertions below are not.
        int[] console = helm.helmConsole().orElseThrow();
        assertEquals(1, console[BridgeStationBlockEntity.IDX_PRESENT],
                "a seated pilot's console must be reporting at all");
        assertTrue(helm.helmConsoleFeasibleSeen().contains(run.authorityBefore().feasibleCount()),
                "the console must have shown the intact ship's feasible actuator count");
        assertTrue(
                helm.helmConsoleFeasibleSeen()
                        .contains(run.harness.authority().orElseThrow().feasibleCount()),
                "and the reduced one the breach left");
        assertTrue(helm.helmConsoleFeasibleSeen().size() > 1,
                "a console that never changed would not be reporting the cascade at all");
        assertTrue(helm.helmConsoleExcludedSeen().contains(1),
                "and it must have shown an actuator the allocator excluded");
        assertTrue(helm.helmConsoleAlertSeen().size() > 1,
                "and its ship-alert lamp must have moved");

        // Issue #163's Tactical console reads the same hull through the same shipped encoder, so
        // the one thing it shares with Helm — the ship's condition — has to agree tick for tick.
        assertEquals(Set.of(1), clients.tacticalConsolePresentSeen(),
                "a Tactical console on a live hull always has a ship to read");
        assertTrue(clients.tacticalConsoleAlertSeen().size() > 1,
                "its ship-alert lamp must have moved with the cascade, like Helm's");
        assertFalse(clients.tacticalConsoleDisagreedWithHelm(),
                "two consoles on one hull cannot report different ship conditions");

        assertTrue(clients.engineering().helmConsole().isEmpty(),
                "an Engineering seat has no Helm console: a console is a block you stand at");
        assertTrue(clients.engineering().engineeringConsole().isPresent(),
                "it has its own");
        assertTrue(clients.helm().engineeringConsole().isEmpty(),
                "and the pilot does not have Engineering's");

        // The role-scoped half, read off the wire. Issue #110 gave these projectors a production
        // caller, so every line below is a field this client decoded from bytes the shipped
        // BridgeReadoutPacket produced — not a projector return value this test asked for.
        assertTrue(helm.helmReadout().present(), "a FLIGHT-permitted seat is sent Helm's detail");
        assertFalse(clients.engineering().helmReadout().present(),
                "and an Engineering seat is not, which the shipped role table grants POWER only");
        assertTrue(clients.engineering().engineeringReadout().present(),
                "which is what it is sent");
        assertFalse(clients.helm().engineeringReadout().present(),
                "and not the other way round");

        // The same reading taken out of the shipped client store, after this client's own stream
        // has been replayed through it in order. That store is what a real screen would draw from.
        BridgeReadoutProjection stored = helm.bridgeStoreState().orElseThrow();
        assertTrue(stored.helm().present(),
                "and the shipped client store is left holding the pilot's own station detail");
        assertTrue(stored.stateVersion() > 0L,
                "carrying the transport version the coordinator stamped it with");
        assertFalse(stored.crew().isEmpty(),
                "and the crew roster, which is crew information every seat shares");
        assertTrue(clients.observer().bridgeStoreState().isEmpty(),
                "while an observer seated nowhere is left holding no readout at all");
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

        // Stated as what the wire did rather than as what a store is left holding: a client that
        // was queued nothing trivially holds nothing, so "holds nothing" on its own would pass
        // even if this channel had been deleted. What is worth asserting is that the seated crew
        // above were queued readouts on the same ticks that this observer was queued none.
        assertTrue(clients.damageControl().bridgeReadoutsReceived() > 0,
                "the entitled seats must have been queued readouts, or the next line proves nothing");
        assertEquals(0, clients.observer().bridgeReadoutsReceived(),
                "while an unauthorized observer is told nothing, not even that the crew is alarmed");
        assertFalse(clients.observer().alertReadout().available(),
                "and is therefore left holding no alert panel at all");
    }
}
