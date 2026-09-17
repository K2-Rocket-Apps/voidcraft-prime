package dev.voidcraft.domain.station;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentCommands;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.ewar.EwarTypes;
import dev.voidcraft.domain.sensor.ObserverDirectory;
import dev.voidcraft.domain.sensor.SweepFixtures;
import dev.voidcraft.domain.targeting.TargetDesignation;
import dev.voidcraft.domain.targeting.TargetDesignationRegistry;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ewar.EwarExtension;
import dev.voidcraft.model.ewar.EwarMode;
import dev.voidcraft.model.sensor.EmissionProfile;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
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
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.station.StationSession;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Issue #36's two station commands: Science running the electronic-warfare emitters, and Tactical
 * letting go of a designation.
 */
class EwarStationHandlersTest {

    private static final TickStamp TICK = new TickStamp(410L);
    private static final StationId STATION = new StationId(3L);
    private static final WorldPoint ORIGIN = new WorldPoint(0, 64, 0);
    private static final ModelVector FORWARD = new ModelVector(0, 0, 1);

    private static ComponentRegistry armedRegistry() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        EwarTypes.registerInto(catalog);
        return new ComponentRegistry(catalog);
    }

    private static ComponentRecord jammer(ComponentRegistry registry, EwarMode mode) {
        return registry.register(
                SweepFixtures.OBSERVER_SHIP,
                EwarTypes.JAMMER_ARRAY,
                new ComponentPlacement(new BlockCell(1, 0, 0), FORWARD),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new EwarExtension(EwarTypes.JAMMER_ARRAY, mode)),
                ComponentCause.EXPLICIT_MUTATION,
                new TickStamp(1L)).orElseThrow();
    }

    private static AdmittedCommand command(
            long actorId,
            StationRole role,
            StationCommandKind kind,
            CommandTarget target,
            CommandPayload payload) {
        ActorKey actor = new ActorKey(actorId);
        SessionKey session0 = new SessionKey(actorId, 1L);
        StationSession session = new StationSession(
                session0, actor, SweepFixtures.OBSERVER_SHIP, STATION, role,
                StationAccessMode.PHYSICAL, SessionState.OPEN, 1L, TICK.tick());
        ControlLease lease = new ControlLease(
                1L, SweepFixtures.OBSERVER_SHIP, STATION, role, session0, actor,
                ControlSharing.EXCLUSIVE, 1L, 1000L);
        CommandEnvelope envelope = new CommandEnvelope(
                session0, 1L, kind,
                new ShipHandle(SweepFixtures.OBSERVER_SHIP, ShipEpoch.INITIAL),
                STATION, target, payload);
        return new AdmittedCommand(envelope, session, lease, TICK);
    }

    @Nested
    @DisplayName("Science commands an emitter's mode")
    class Mode {

        @Test
        @DisplayName("a commanded mode reaches the emitter and persists there")
        void commandedModePersists() {
            ComponentRegistry registry = armedRegistry();
            ComponentRecord emitter = jammer(registry, EwarMode.STANDBY);
            EwarModeHandler handler = new EwarModeHandler(registry, new ComponentCommands(registry));

            assertTrue(handler.apply(command(1L, StationRoles.SCIENCE,
                            StationCommandKinds.EWAR_SET_MODE,
                            new CommandTarget.OnComponent(emitter.key()),
                            new CommandPayload.EwarModePayload(EwarMode.BARRAGE)))
                    .isEmpty());

            ComponentRecord updated =
                    registry.get(emitter.key(), SweepFixtures.OBSERVER_SHIP).orElseThrow();
            assertEquals(EwarMode.BARRAGE,
                    ((EwarExtension) updated.extension().orElseThrow()).mode());
        }

        @Test
        @DisplayName("commanding the mode an emitter is already in changes nothing and refuses nothing")
        void idempotent() {
            ComponentRegistry registry = armedRegistry();
            ComponentRecord emitter = jammer(registry, EwarMode.BARRAGE);
            EwarModeHandler handler = new EwarModeHandler(registry, new ComponentCommands(registry));

            assertTrue(handler.apply(command(1L, StationRoles.SCIENCE,
                            StationCommandKinds.EWAR_SET_MODE,
                            new CommandTarget.OnComponent(emitter.key()),
                            new CommandPayload.EwarModePayload(EwarMode.BARRAGE)))
                    .isEmpty());

            ComponentRecord after =
                    registry.get(emitter.key(), SweepFixtures.OBSERVER_SHIP).orElseThrow();
            assertEquals(emitter.revision(), after.revision(),
                    "an emitter already in the commanded mode must not dirty the ship to say so");
        }

        @Test
        @DisplayName("a component that is not an emitter refuses exactly as a missing one does")
        void notAnEmitterLooksLikeNothingThere() {
            ComponentRegistry registry = armedRegistry();
            EwarModeHandler handler = new EwarModeHandler(registry, new ComponentCommands(registry));
            AdmittedCommand missing = command(1L, StationRoles.SCIENCE,
                    StationCommandKinds.EWAR_SET_MODE,
                    new CommandTarget.OnComponent(new ComponentKey(987_654L)),
                    new CommandPayload.EwarModePayload(EwarMode.BARRAGE));

            assertEquals(StationFaultCode.TARGET_UNAVAILABLE,
                    handler.resolveTarget(missing).orElseThrow().code());
            assertEquals(StationFaultCode.TARGET_UNAVAILABLE,
                    handler.apply(missing).orElseThrow().code());
        }

        @Test
        @DisplayName("the handler takes an emitter command on a component, and nothing else")
        void shape() {
            ComponentRegistry registry = armedRegistry();
            EwarModeHandler handler = new EwarModeHandler(registry, new ComponentCommands(registry));
            assertTrue(handler.accepts(
                    new CommandPayload.EwarModePayload(EwarMode.TARGETED),
                    new CommandTarget.OnComponent(new ComponentKey(1L))));
            assertFalse(handler.accepts(
                    new CommandPayload.EwarModePayload(EwarMode.TARGETED),
                    new CommandTarget.None()));
            assertFalse(handler.accepts(
                    new CommandPayload.SensorModePayload(SensorMode.ACTIVE),
                    new CommandTarget.OnComponent(new ComponentKey(1L))));
            assertEquals(StationCommandKinds.EWAR_SET_MODE, handler.kind());
        }
    }

    @Nested
    @DisplayName("Tactical lets go")
    class Release {

        private SweepFixtures.World analysed() {
            SweepFixtures.World fixture = new SweepFixtures.World();
            SweepFixtures.surveyArray(
                    fixture.registry, SweepFixtures.OBSERVER_SHIP, SensorMode.ACTIVE);
            SweepFixtures.equipTarget(fixture.registry, SweepFixtures.TARGET_SHIP);
            fixture.shields.put(
                    SweepFixtures.TARGET_SHIP, SweepFixtures.shields(SweepFixtures.TARGET_SHIP));
            fixture.world.at(SweepFixtures.OBSERVER_SHIP, ORIGIN);
            fixture.world.present(SweepFixtures.candidate(
                    SweepFixtures.TARGET_SHIP, new WorldPoint(0, 64, -200), EmissionProfile.SILENT));
            fixture.ledger.register(SweepFixtures.observer(
                    1L, SweepFixtures.OBSERVER_SHIP, StationRoles.TACTICAL));
            fixture.run(10L, 400);
            return fixture;
        }

        @Test
        @DisplayName("releasing clears the seat's standing designation")
        void releaseClearsTheDesignation() {
            SweepFixtures.World fixture = analysed();
            TargetDesignationRegistry designations = new TargetDesignationRegistry();
            ObserverDirectory observers = ObserverDirectory.ofLedger(fixture.ledger);
            TargetReleaseHandler handler = new TargetReleaseHandler(observers, designations);
            AdmittedCommand release = command(1L, StationRoles.TACTICAL,
                    StationCommandKinds.TARGETING_RELEASE,
                    new CommandTarget.None(),
                    new CommandPayload.TargetReleasePayload());
            designations.designate(
                    observers.observerFor(release.session()).orElseThrow().id(),
                    TargetDesignation.ofHull(
                            fixture.ledger.knowledgeOf(observers.observerFor(release.session())
                                            .orElseThrow().id()).orElseThrow()
                                    .of(SweepFixtures.TARGET_SHIP).orElseThrow().token(),
                            TICK));
            assertEquals(1, designations.size());

            assertTrue(handler.apply(release).isEmpty());
            assertEquals(0, designations.size());
        }

        @Test
        @DisplayName("releasing when nothing is designated is not a refusal")
        void releasingNothingSucceeds() {
            SweepFixtures.World fixture = analysed();
            TargetReleaseHandler handler = new TargetReleaseHandler(
                    ObserverDirectory.ofLedger(fixture.ledger), new TargetDesignationRegistry());
            assertTrue(handler.apply(command(1L, StationRoles.TACTICAL,
                            StationCommandKinds.TARGETING_RELEASE,
                            new CommandTarget.None(),
                            new CommandPayload.TargetReleasePayload()))
                    .isEmpty());
        }

        @Test
        @DisplayName("a session holding no seat releases nothing and is told so")
        void noSeatNoRelease() {
            SweepFixtures.World fixture = analysed();
            TargetReleaseHandler handler = new TargetReleaseHandler(
                    ObserverDirectory.ofLedger(fixture.ledger), new TargetDesignationRegistry());
            assertEquals(StationFaultCode.TARGET_UNAVAILABLE,
                    handler.apply(command(77L, StationRoles.TACTICAL,
                                    StationCommandKinds.TARGETING_RELEASE,
                                    new CommandTarget.None(),
                                    new CommandPayload.TargetReleasePayload()))
                            .orElseThrow().code());
        }

        @Test
        @DisplayName("the handler takes a release with no target, and nothing else")
        void shape() {
            SweepFixtures.World fixture = analysed();
            TargetReleaseHandler handler = new TargetReleaseHandler(
                    ObserverDirectory.ofLedger(fixture.ledger), new TargetDesignationRegistry());
            assertTrue(handler.accepts(
                    new CommandPayload.TargetReleasePayload(), new CommandTarget.None()));
            assertFalse(handler.accepts(
                    new CommandPayload.TargetReleasePayload(),
                    new CommandTarget.OnComponent(new ComponentKey(1L))));
            assertEquals(StationCommandKinds.TARGETING_RELEASE, handler.kind());
        }
    }
}
