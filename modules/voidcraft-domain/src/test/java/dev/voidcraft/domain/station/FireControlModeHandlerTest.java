package dev.voidcraft.domain.station;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentCommands;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.sensor.SweepFixtures;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.sensor.SensorExtension;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.station.CommandDisposition;
import dev.voidcraft.model.station.CommandDomain;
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
import org.junit.jupiter.api.Test;

/**
 * ADR-0192 (plan 6.3 and 3.9, R3): the fire-control array serves the guns, so its mode is Tactical's. Tactical sets it
 * with its own WEAPONS command; Science's {@code sensor.set_mode} runs every other array and not this one.
 */
class FireControlModeHandlerTest {

    private static final TickStamp TICK = new TickStamp(410L);
    private static final StationId STATION = new StationId(3L);

    private record Fitted(SweepFixtures.World world, ComponentRecord fireControl, ComponentRecord survey) {
    }

    private static Fitted fitted() {
        SweepFixtures.World fixture = new SweepFixtures.World();
        ComponentRecord survey =
                SweepFixtures.surveyArray(fixture.registry, SweepFixtures.OBSERVER_SHIP, SensorMode.ACTIVE);
        ComponentRecord fireControl = SweepFixtures.install(fixture.registry, SweepFixtures.OBSERVER_SHIP,
                SensorTypes.FIRE_CONTROL_ARRAY, new BlockCell(0, 0, 3), new ModelVector(0, 0, -1),
                new ComponentHealth(100, 100),
                Optional.of(new SensorExtension(SensorTypes.FIRE_CONTROL_ARRAY, SensorMode.ACTIVE)));
        return new Fitted(fixture, fireControl, survey);
    }

    private static AdmittedCommand command(StationRole role, StationCommandKind kind, ComponentKey array,
            SensorMode mode) {
        ActorKey actor = new ActorKey(1L);
        SessionKey key = new SessionKey(1L, 1L);
        StationSession session = new StationSession(key, actor, SweepFixtures.OBSERVER_SHIP, STATION, role,
                StationAccessMode.PHYSICAL, SessionState.OPEN, 1L, TICK.tick());
        ControlLease lease = new ControlLease(1L, SweepFixtures.OBSERVER_SHIP, STATION, role, key, actor,
                ControlSharing.EXCLUSIVE, 1L, 1000L);
        CommandEnvelope envelope = new CommandEnvelope(key, 1L, kind,
                new ShipHandle(SweepFixtures.OBSERVER_SHIP, ShipEpoch.INITIAL), STATION,
                new CommandTarget.OnComponent(array), new CommandPayload.SensorModePayload(mode));
        return new AdmittedCommand(envelope, session, lease, TICK);
    }

    private static SensorMode modeOf(SweepFixtures.World world, ComponentKey key) {
        return ((SensorExtension) world.registry.get(key, SweepFixtures.OBSERVER_SHIP).orElseThrow()
                .extension().orElseThrow()).mode();
    }

    @Test
    @DisplayName("the command is Tactical's: WEAPONS, desired state")
    void theCommandIsTacticals() {
        StationCommandKind kind = StationCommandKinds.SENSOR_SET_FIRE_CONTROL_MODE;
        assertTrue(StationCommandKinds.registered().contains(kind));
        assertEquals("sensor.set_fire_control_mode", kind.path());
        assertEquals(CommandDomain.WEAPONS, kind.domain());
        assertEquals(CommandDisposition.DESIRED_STATE, kind.disposition());
    }

    @Test
    @DisplayName("Tactical's command sets the fire-control array's mode")
    void tacticalSetsTheFireControlArraysMode() {
        Fitted fitted = fitted();
        FireControlModeHandler handler = new FireControlModeHandler(fitted.world().registry,
                new ComponentCommands(fitted.world().registry));
        AdmittedCommand command = command(StationRoles.TACTICAL, StationCommandKinds.SENSOR_SET_FIRE_CONTROL_MODE,
                fitted.fireControl().key(), SensorMode.FOCUSED);
        assertTrue(handler.resolveTarget(command).isEmpty());
        assertTrue(handler.apply(command).isEmpty());
        assertEquals(SensorMode.FOCUSED, modeOf(fitted.world(), fitted.fireControl().key()));
    }

    @Test
    @DisplayName("Tactical's command reaches no other array")
    void tacticalsCommandReachesNoOtherArray() {
        Fitted fitted = fitted();
        FireControlModeHandler handler = new FireControlModeHandler(fitted.world().registry,
                new ComponentCommands(fitted.world().registry));
        AdmittedCommand command = command(StationRoles.TACTICAL, StationCommandKinds.SENSOR_SET_FIRE_CONTROL_MODE,
                fitted.survey().key(), SensorMode.PASSIVE);
        assertEquals(StationFaultCode.TARGET_UNAVAILABLE, handler.resolveTarget(command).orElseThrow().code());
        assertEquals(StationFaultCode.TARGET_UNAVAILABLE, handler.apply(command).orElseThrow().code());
        assertEquals(SensorMode.ACTIVE, modeOf(fitted.world(), fitted.survey().key()));
    }

    @Test
    @DisplayName("Science's command runs every other array and leaves the fire-control array to Tactical")
    void scienceLeavesTheFireControlArrayAlone() {
        Fitted fitted = fitted();
        SensorModeHandler science = new SensorModeHandler(fitted.world().registry,
                new ComponentCommands(fitted.world().registry));
        AdmittedCommand command = command(StationRoles.SCIENCE, StationCommandKinds.SENSOR_SET_MODE,
                fitted.fireControl().key(), SensorMode.PASSIVE);
        assertEquals(StationFaultCode.TARGET_UNAVAILABLE, science.resolveTarget(command).orElseThrow().code());
        assertEquals(StationFaultCode.TARGET_UNAVAILABLE, science.apply(command).orElseThrow().code());
        assertEquals(SensorMode.ACTIVE, modeOf(fitted.world(), fitted.fireControl().key()));
        assertTrue(science.apply(command(StationRoles.SCIENCE, StationCommandKinds.SENSOR_SET_MODE,
                fitted.survey().key(), SensorMode.PASSIVE)).isEmpty());
        assertEquals(SensorMode.PASSIVE, modeOf(fitted.world(), fitted.survey().key()));
    }
}
