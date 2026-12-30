package dev.voidcraft.domain.station;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentCommands;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.ObserverDirectory;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.sensor.SubsystemIdentity;
import dev.voidcraft.domain.sensor.SweepFixtures;
import dev.voidcraft.domain.targeting.TargetDesignationRegistry;
import dev.voidcraft.domain.targeting.TargetSolutionService;
import dev.voidcraft.domain.targeting.TargetSolutionTuning;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.sensor.EmissionProfile;
import dev.voidcraft.model.sensor.SensorExtension;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.sensor.SubsystemClass;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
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
import dev.voidcraft.model.targeting.AimSpec;
import dev.voidcraft.model.targeting.HullArea;
import dev.voidcraft.model.targeting.TargetSystem;
import java.util.OptionalInt;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Issue #35's two station commands: Science running the arrays, and Tactical designating a target.
 */
class SensorStationHandlersTest {

    private static final TickStamp TICK = new TickStamp(410L);

    private static final StationId STATION = new StationId(3L);
    private static final WorldPoint ORIGIN = new WorldPoint(0, 64, 0);

    private static SweepFixtures.World analysed(long id, StationRole role) {
        SweepFixtures.World fixture = new SweepFixtures.World();
        SweepFixtures.surveyArray(fixture.registry, SweepFixtures.OBSERVER_SHIP, SensorMode.ACTIVE);
        SweepFixtures.equipTarget(fixture.registry, SweepFixtures.TARGET_SHIP);
        fixture.shields.put(
                SweepFixtures.TARGET_SHIP, SweepFixtures.shields(SweepFixtures.TARGET_SHIP));
        fixture.world.at(SweepFixtures.OBSERVER_SHIP, ORIGIN);
        fixture.world.present(SweepFixtures.candidate(
                SweepFixtures.TARGET_SHIP, new WorldPoint(0, 64, -200), EmissionProfile.SILENT));
        fixture.ledger.register(SweepFixtures.observer(id, SweepFixtures.OBSERVER_SHIP, role));
        fixture.run(10L, 400);
        return fixture;
    }

    private static AdmittedCommand command(
            long actorId,
            StationRole role,
            StationCommandKind kind,
            CommandTarget target,
            CommandPayload payload) {
        ActorKey actor = new ActorKey(actorId);
        // The observer's identity is its session's, so a command from the seat that holds the
        // knowledge carries that seat's session id. A command built with any other id resolves to
        // no observer, which is the behaviour anActorWhoHoldsNoKnowledgeDesignatesNothing covers.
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
    @DisplayName("Science commands an array's mode")
    class Mode {

        @Test
        void aCommandedModeReachesTheComponentAndPersistsThere() {
            SweepFixtures.World fixture = analysed(1L, StationRoles.SCIENCE);
            SensorModeHandler handler =
                    new SensorModeHandler(fixture.registry, new ComponentCommands(fixture.registry));
            ComponentKey array = fixture.registry
                    .byCapability(SweepFixtures.OBSERVER_SHIP, SensorTypes.SENSOR_ARRAY)
                    .get(0).key();
            assertTrue(handler.apply(command(1L, StationRoles.SCIENCE,
                            StationCommandKinds.SENSOR_SET_MODE,
                            new CommandTarget.OnComponent(array),
                            new CommandPayload.SensorModePayload(SensorMode.PASSIVE)))
                    .isEmpty());
            ComponentRecord updated =
                    fixture.registry.get(array, SweepFixtures.OBSERVER_SHIP).orElseThrow();
            assertEquals(SensorMode.PASSIVE,
                    ((SensorExtension) updated.extension().orElseThrow()).mode());
        }

        @Test
        void commandingTheModeAnArrayIsAlreadyInChangesNothingAndRefusesNothing() {
            SweepFixtures.World fixture = analysed(1L, StationRoles.SCIENCE);
            SensorModeHandler handler =
                    new SensorModeHandler(fixture.registry, new ComponentCommands(fixture.registry));
            ComponentRecord array = fixture.registry
                    .byCapability(SweepFixtures.OBSERVER_SHIP, SensorTypes.SENSOR_ARRAY).get(0);
            assertTrue(handler.apply(command(1L, StationRoles.SCIENCE,
                            StationCommandKinds.SENSOR_SET_MODE,
                            new CommandTarget.OnComponent(array.key()),
                            new CommandPayload.SensorModePayload(SensorMode.ACTIVE)))
                    .isEmpty());
            assertEquals(array.revision(), fixture.registry
                    .get(array.key(), SweepFixtures.OBSERVER_SHIP).orElseThrow().revision(),
                    "a no-op command must not dirty the ship");
        }

        @Test
        void aComponentThatIsNotASensorIsRefusedExactlyLikeAComponentThatIsNotThere() {
            SweepFixtures.World fixture = analysed(1L, StationRoles.SCIENCE);
            SensorModeHandler handler =
                    new SensorModeHandler(fixture.registry, new ComponentCommands(fixture.registry));
            ComponentKey absent = new ComponentKey(999_999L);
            assertEquals(StationFaultCode.TARGET_UNAVAILABLE,
                    handler.resolveTarget(command(1L, StationRoles.SCIENCE,
                                    StationCommandKinds.SENSOR_SET_MODE,
                                    new CommandTarget.OnComponent(absent),
                                    new CommandPayload.SensorModePayload(SensorMode.PASSIVE)))
                            .orElseThrow().code());
        }

        @Test
        void anArrayOnAnotherShipIsNotAddressable() {
            SweepFixtures.World fixture = analysed(1L, StationRoles.SCIENCE);
            SensorModeHandler handler =
                    new SensorModeHandler(fixture.registry, new ComponentCommands(fixture.registry));
            ComponentKey theirs = fixture.registry
                    .byCapability(SweepFixtures.TARGET_SHIP, SensorTypes.SENSOR_ARRAY)
                    .get(0).key();
            assertEquals(StationFaultCode.TARGET_UNAVAILABLE,
                    handler.resolveTarget(command(1L, StationRoles.SCIENCE,
                                    StationCommandKinds.SENSOR_SET_MODE,
                                    new CommandTarget.OnComponent(theirs),
                                    new CommandPayload.SensorModePayload(SensorMode.PASSIVE)))
                            .orElseThrow().code());
        }

        @Test
        void theHandlerOnlyAcceptsItsOwnPayloadAndTargetShape() {
            SweepFixtures.World fixture = analysed(1L, StationRoles.SCIENCE);
            SensorModeHandler handler =
                    new SensorModeHandler(fixture.registry, new ComponentCommands(fixture.registry));
            assertTrue(handler.accepts(
                    new CommandPayload.SensorModePayload(SensorMode.ACTIVE),
                    new CommandTarget.OnComponent(new ComponentKey(1L))));
            assertFalse(handler.accepts(
                    new CommandPayload.SensorModePayload(SensorMode.ACTIVE),
                    new CommandTarget.None()));
            assertFalse(handler.accepts(
                    new CommandPayload.BreakerPayload(true),
                    new CommandTarget.OnComponent(new ComponentKey(1L))));
        }
    }

    @Nested
    @DisplayName("Tactical designates a contact and, when entitled, a subsystem")
    class Designation {

        private TargetSelectionHandler handlerFor(
                SweepFixtures.World fixture, TargetDesignationRegistry designations) {
            return new TargetSelectionHandler(
                    ObserverDirectory.ofLedger(fixture.ledger),
                    new TargetSolutionService(
                    fixture.ledger, fixture.discovered, TargetSolutionTuning.DEFAULT),
                    designations);
        }

        private ContactRecord contact(SweepFixtures.World fixture, long observerId) {
            return fixture.ledger
                    .knowledgeOf(new dev.voidcraft.model.sensor.ObserverId(observerId)).orElseThrow()
                    .of(SweepFixtures.TARGET_SHIP).orElseThrow();
        }

        @Test
        void designatingAHullStoresTheStandingSelection() {
            SweepFixtures.World fixture = analysed(1L, StationRoles.TACTICAL);
            TargetDesignationRegistry designations = new TargetDesignationRegistry();
            TargetSelectionHandler handler = handlerFor(fixture, designations);
            assertTrue(handler.apply(command(1L, StationRoles.TACTICAL,
                            StationCommandKinds.TARGETING_SELECT,
                            new CommandTarget.None(),
                            new CommandPayload.TargetSelectionPayload(
                                    contact(fixture, 1L).token().value(), OptionalInt.empty())))
                    .isEmpty());
            assertEquals(1, designations.size());
        }

        @Test
        void designatingAWeaponMountIsAdmittedForTactical() {
            SweepFixtures.World fixture = analysed(1L, StationRoles.TACTICAL);
            TargetDesignationRegistry designations = new TargetDesignationRegistry();
            int index = indexOf(fixture, 1L, SubsystemClass.WEAPON);
            assertTrue(handlerFor(fixture, designations).apply(command(1L, StationRoles.TACTICAL,
                            StationCommandKinds.TARGETING_SELECT,
                            new CommandTarget.None(),
                            new CommandPayload.TargetSelectionPayload(
                                    contact(fixture, 1L).token().value(), OptionalInt.of(index))))
                    .isEmpty());
        }

        @Test
        void designatingASubsystemTacticalNeverSawIsRefusedIndistinguishablyAndStoresNothing() {
            SweepFixtures.World fixture = analysed(1L, StationRoles.TACTICAL);
            TargetDesignationRegistry designations = new TargetDesignationRegistry();
            // Since ADR-0191 Tactical is told every part, so the part it never saw is one past its analysis.
            int index = fixture.discovered.discoveryOf(new dev.voidcraft.model.sensor.ObserverId(1L),
                    SweepFixtures.TARGET_SHIP).orElseThrow().subsystems().size();
            assertEquals(StationFaultCode.TARGET_UNAVAILABLE,
                    handlerFor(fixture, designations).apply(command(1L, StationRoles.TACTICAL,
                                    StationCommandKinds.TARGETING_SELECT,
                                    new CommandTarget.None(),
                                    new CommandPayload.TargetSelectionPayload(
                                            contact(fixture, 1L).token().value(),
                                            OptionalInt.of(index))))
                            .orElseThrow().code());
            assertEquals(0, designations.size(),
                    "a refused designation must not become the standing selection");
        }

        /** ADR-0191 (plan 3.9, R2): a sensor array is no mount, and Tactical may still name it. */
        @Test
        void tacticalDesignatesASensorArrayItWasToldOf() {
            SweepFixtures.World fixture = analysed(1L, StationRoles.TACTICAL);
            TargetDesignationRegistry designations = new TargetDesignationRegistry();
            int index = indexOf(fixture, 1L, SubsystemClass.SENSOR);
            assertTrue(handlerFor(fixture, designations).apply(command(1L, StationRoles.TACTICAL,
                    StationCommandKinds.TARGETING_SELECT, new CommandTarget.None(),
                    new CommandPayload.TargetSelectionPayload(contact(fixture, 1L).token().value(),
                            OptionalInt.of(index)))).isEmpty());
            assertEquals(1, designations.size());
        }

        @Test
        void aForgedTokenIsRefusedWithoutSayingWhetherTheContactExists() {
            SweepFixtures.World fixture = analysed(1L, StationRoles.TACTICAL);
            assertEquals(StationFaultCode.TARGET_UNAVAILABLE,
                    handlerFor(fixture, new TargetDesignationRegistry())
                            .apply(command(1L, StationRoles.TACTICAL,
                                    StationCommandKinds.TARGETING_SELECT,
                                    new CommandTarget.None(),
                                    new CommandPayload.TargetSelectionPayload(
                                            123_456_789L, OptionalInt.empty())))
                            .orElseThrow().code());
        }

        @Test
        void anActorWhoHoldsNoKnowledgeDesignatesNothing() {
            SweepFixtures.World fixture = analysed(1L, StationRoles.TACTICAL);
            assertEquals(StationFaultCode.TARGET_UNAVAILABLE,
                    handlerFor(fixture, new TargetDesignationRegistry())
                            .apply(command(42L, StationRoles.TACTICAL,
                                    StationCommandKinds.TARGETING_SELECT,
                                    new CommandTarget.None(),
                                    new CommandPayload.TargetSelectionPayload(
                                            contact(fixture, 1L).token().value(),
                                            OptionalInt.empty())))
                            .orElseThrow().code());
        }

        @Test
        void aMalformedDesignationCannotEvenBeBuilt() {
            org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                    () -> new CommandPayload.TargetSelectionPayload(0L, OptionalInt.empty()));
            org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                    () -> new CommandPayload.TargetSelectionPayload(1L, OptionalInt.of(-1)));
        }

        /** Plan 3.1: the aim travels on the selection and is stored with it once it solves. */
        @Test
        void aSystemAimIsStoredWithTheDesignation() {
            SweepFixtures.World fixture = analysed(1L, StationRoles.TACTICAL);
            TargetDesignationRegistry designations = new TargetDesignationRegistry();
            AimSpec aim = new AimSpec.SystemClass(TargetSystem.SENSORS);
            assertTrue(handlerFor(fixture, designations).apply(command(1L, StationRoles.TACTICAL,
                    StationCommandKinds.TARGETING_SELECT, new CommandTarget.None(),
                    new CommandPayload.TargetSelectionPayload(contact(fixture, 1L).token().value(), aim)))
                    .isEmpty());
            assertEquals(aim, designations.of(new dev.voidcraft.model.sensor.ObserverId(1L))
                    .orElseThrow().aim());
        }

        @Test
        void anAreaAimIsStoredWithTheDesignation() {
            SweepFixtures.World fixture = analysed(1L, StationRoles.TACTICAL);
            TargetDesignationRegistry designations = new TargetDesignationRegistry();
            AimSpec aim = new AimSpec.Area(HullArea.STERN_LOWER);
            assertTrue(handlerFor(fixture, designations).apply(command(1L, StationRoles.TACTICAL,
                    StationCommandKinds.TARGETING_SELECT, new CommandTarget.None(),
                    new CommandPayload.TargetSelectionPayload(contact(fixture, 1L).token().value(), aim)))
                    .isEmpty());
            assertEquals(aim, designations.of(new dev.voidcraft.model.sensor.ObserverId(1L))
                    .orElseThrow().aim());
        }

        @Test
        void theLegacyIndexIsASubsystemAim() {
            assertEquals(new AimSpec.Subsystem(4),
                    new CommandPayload.TargetSelectionPayload(9L, OptionalInt.of(4)).aim());
            assertEquals(OptionalInt.of(4),
                    new CommandPayload.TargetSelectionPayload(9L, new AimSpec.Subsystem(4)).subsystemIndex());
            assertEquals(AimSpec.centre(),
                    new CommandPayload.TargetSelectionPayload(9L, OptionalInt.empty()).aim());
        }

        private int indexOf(
                SweepFixtures.World fixture, long observerId, SubsystemClass subsystemClass) {
            for (SubsystemIdentity identity : fixture.discovered
                    .discoveryOf(new dev.voidcraft.model.sensor.ObserverId(observerId),
                            SweepFixtures.TARGET_SHIP)
                    .orElseThrow()
                    .subsystems()) {
                if (identity.subsystemClass() == subsystemClass) {
                    return identity.index();
                }
            }
            throw new IllegalStateException("no " + subsystemClass + " in the fixture");
        }
    }

    @Nested
    @DisplayName("Science marks a part for Tactical on the same ship (plan 3.1, SCIENCE_MARK)")
    class ScienceMarking {

        private SweepFixtures.World twoSeats() {
            SweepFixtures.World fixture = new SweepFixtures.World();
            SweepFixtures.surveyArray(fixture.registry, SweepFixtures.OBSERVER_SHIP, SensorMode.ACTIVE);
            SweepFixtures.equipTarget(fixture.registry, SweepFixtures.TARGET_SHIP);
            fixture.shields.put(
                    SweepFixtures.TARGET_SHIP, SweepFixtures.shields(SweepFixtures.TARGET_SHIP));
            fixture.world.at(SweepFixtures.OBSERVER_SHIP, ORIGIN);
            fixture.world.present(SweepFixtures.candidate(
                    SweepFixtures.TARGET_SHIP, new WorldPoint(0, 64, -200), EmissionProfile.SILENT));
            fixture.ledger.register(SweepFixtures.observer(1L, SweepFixtures.OBSERVER_SHIP, StationRoles.SCIENCE));
            fixture.ledger.register(SweepFixtures.observer(2L, SweepFixtures.OBSERVER_SHIP, StationRoles.TACTICAL));
            fixture.run(10L, 400);
            return fixture;
        }

        private long tokenOf(SweepFixtures.World fixture, long observerId) {
            return fixture.ledger
                    .knowledgeOf(new dev.voidcraft.model.sensor.ObserverId(observerId)).orElseThrow()
                    .of(SweepFixtures.TARGET_SHIP).orElseThrow().token().value();
        }

        private int sensorIndex(SweepFixtures.World fixture, long observerId) {
            for (SubsystemIdentity identity : fixture.discovered
                    .discoveryOf(new dev.voidcraft.model.sensor.ObserverId(observerId), SweepFixtures.TARGET_SHIP)
                    .orElseThrow().subsystems()) {
                if (identity.subsystemClass() == SubsystemClass.SENSOR) {
                    return identity.index();
                }
            }
            throw new IllegalStateException("no sensor in the fixture");
        }

        @Test
        void aMarkScienceSetIsWhatTacticalsMarkAimSolvesTo() {
            SweepFixtures.World fixture = twoSeats();
            TargetSolutionService solutions = new TargetSolutionService(
                    fixture.ledger, fixture.discovered, TargetSolutionTuning.DEFAULT);
            ScienceMarkHandler marks = new ScienceMarkHandler(ObserverDirectory.ofLedger(fixture.ledger), solutions);
            assertEquals(StationCommandKinds.SENSOR_MARK_SUBSYSTEM, marks.kind());
            assertTrue(marks.apply(command(1L, StationRoles.SCIENCE, StationCommandKinds.SENSOR_MARK_SUBSYSTEM,
                    new CommandTarget.None(), new CommandPayload.SubsystemMarkPayload(
                            tokenOf(fixture, 1L), OptionalInt.of(sensorIndex(fixture, 1L))))).isEmpty());

            TargetDesignationRegistry designations = new TargetDesignationRegistry();
            TargetSelectionHandler select = new TargetSelectionHandler(
                    ObserverDirectory.ofLedger(fixture.ledger), solutions, designations);
            assertTrue(select.apply(command(2L, StationRoles.TACTICAL, StationCommandKinds.TARGETING_SELECT,
                    new CommandTarget.None(), new CommandPayload.TargetSelectionPayload(
                            tokenOf(fixture, 2L), AimSpec.scienceMark()))).isEmpty());
        }

        @Test
        void withNoMarkTheMarkAimIsRefusedAndNothingIsStored() {
            SweepFixtures.World fixture = twoSeats();
            TargetSolutionService solutions = new TargetSolutionService(
                    fixture.ledger, fixture.discovered, TargetSolutionTuning.DEFAULT);
            TargetDesignationRegistry designations = new TargetDesignationRegistry();
            assertEquals(StationFaultCode.TARGET_UNAVAILABLE, new TargetSelectionHandler(
                    ObserverDirectory.ofLedger(fixture.ledger), solutions, designations)
                    .apply(command(2L, StationRoles.TACTICAL, StationCommandKinds.TARGETING_SELECT,
                            new CommandTarget.None(), new CommandPayload.TargetSelectionPayload(
                                    tokenOf(fixture, 2L), AimSpec.scienceMark()))).orElseThrow().code());
            assertEquals(0, designations.size());
        }

        @Test
        void aPartScienceWasNeverToldOfCannotBeMarked() {
            SweepFixtures.World fixture = twoSeats();
            TargetSolutionService solutions = new TargetSolutionService(
                    fixture.ledger, fixture.discovered, TargetSolutionTuning.DEFAULT);
            int past = fixture.discovered.discoveryOf(new dev.voidcraft.model.sensor.ObserverId(1L),
                    SweepFixtures.TARGET_SHIP).orElseThrow().subsystems().size();
            assertEquals(StationFaultCode.TARGET_UNAVAILABLE,
                    new ScienceMarkHandler(ObserverDirectory.ofLedger(fixture.ledger), solutions)
                            .apply(command(1L, StationRoles.SCIENCE, StationCommandKinds.SENSOR_MARK_SUBSYSTEM,
                                    new CommandTarget.None(), new CommandPayload.SubsystemMarkPayload(
                                            tokenOf(fixture, 1L), OptionalInt.of(past)))).orElseThrow().code());
        }

        @Test
        void anEmptyMarkClearsIt() {
            SweepFixtures.World fixture = twoSeats();
            TargetSolutionService solutions = new TargetSolutionService(
                    fixture.ledger, fixture.discovered, TargetSolutionTuning.DEFAULT);
            ScienceMarkHandler marks = new ScienceMarkHandler(ObserverDirectory.ofLedger(fixture.ledger), solutions);
            marks.apply(command(1L, StationRoles.SCIENCE, StationCommandKinds.SENSOR_MARK_SUBSYSTEM,
                    new CommandTarget.None(), new CommandPayload.SubsystemMarkPayload(
                            tokenOf(fixture, 1L), OptionalInt.of(sensorIndex(fixture, 1L)))));
            assertTrue(marks.apply(command(1L, StationRoles.SCIENCE, StationCommandKinds.SENSOR_MARK_SUBSYSTEM,
                    new CommandTarget.None(), new CommandPayload.SubsystemMarkPayload(
                            tokenOf(fixture, 1L), OptionalInt.empty()))).isEmpty());
            assertEquals(StationFaultCode.TARGET_UNAVAILABLE, new TargetSelectionHandler(
                    ObserverDirectory.ofLedger(fixture.ledger), solutions, new TargetDesignationRegistry())
                    .apply(command(2L, StationRoles.TACTICAL, StationCommandKinds.TARGETING_SELECT,
                            new CommandTarget.None(), new CommandPayload.TargetSelectionPayload(
                                    tokenOf(fixture, 2L), AimSpec.scienceMark()))).orElseThrow().code());
        }
    }
}
