package dev.voidcraft.diagnostics.helm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.helm.HelmCommandOrigin;
import dev.voidcraft.domain.helm.HelmCommands;
import dev.voidcraft.domain.helm.HelmSystem;
import dev.voidcraft.domain.propulsion.PropulsionCommands;
import dev.voidcraft.domain.propulsion.PropulsionSystem;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipFault;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.helm.AssistFlags;
import dev.voidcraft.model.helm.ControlToken;
import dev.voidcraft.model.helm.HelmIntent;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.helm.HelmStatus;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The inspector reports token, e-stop, and residual without recomputing allocation. */
class HelmInspectorTest {

    @Test
    @DisplayName("an inspection names the holder and whether e-stop is latched")
    void inspectionNamesSession() {
        ComponentRegistry registry = new ComponentRegistry(ThrusterTypes.catalog());
        PropulsionSystem propulsion = new PropulsionSystem(registry);
        HelmSystem helm = new HelmSystem(propulsion, new PropulsionCommands(propulsion, registry));
        HelmCommands commands = new HelmCommands(helm);
        ShipKey key = new ShipKey(1);
        ShipHandle ship = new ShipHandle(key, ShipEpoch.INITIAL);
        StubDirectory directory = new StubDirectory(ship);
        helm.bindActiveShips(directory, new StubState(ship));
        ControlToken token = commands.grant(
                HelmCommandOrigin.SERVER, ship, new ActorKey(4), 1L, new TickStamp(2)).orElseThrow();
        commands.submitIntent(
                HelmCommandOrigin.CLIENT,
                ship,
                new ActorKey(4),
                token.id(),
                1L,
                HelmIntent.IDLE.emergencyStopped(),
                new TickStamp(2));
        HelmInspector.ShipInspection inspection = new HelmInspector(helm).inspect(key);
        assertEquals(HelmStatus.EMERGENCY_STOP, inspection.status());
        assertEquals(Optional.of(token.id()), inspection.tokenId());
        assertEquals(Optional.of(4L), inspection.holderId());
        assertTrue(inspection.emergencyStop());
        assertTrue(inspection.residual().startsWith("residual:"));
        // The stick the flight surface is holding, which every other field on this inspection is
        // downstream of. Without it an admitted intent and one cleared out from under the pilot
        // read identically, which is the ambiguity that made a dead Forward key undiagnosable.
        assertEquals(
                "stick:t=(0.000,0.000,0.000):r=(0.000,0.000,0.000):throttle=0.000",
                inspection.stick());

        commands.submitIntent(
                HelmCommandOrigin.CLIENT,
                ship,
                new ActorKey(4),
                token.id(),
                2L,
                new HelmIntent(
                        new ModelVector(0, 0, 1), ModelVector.ZERO, Optional.empty(),
                        Optional.empty(), 1.0, AssistFlags.NONE, false),
                new TickStamp(3));
        assertEquals(
                "stick:t=(0.000,0.000,1.000):r=(0.000,0.000,0.000):throttle=1.000",
                new HelmInspector(helm).inspect(key).stick());
        commands.submitIntent(HelmCommandOrigin.CLIENT, ship, new ActorKey(4), token.id(), 3L,
                new HelmIntent(ModelVector.ZERO, ModelVector.ZERO, Optional.empty(), Optional.empty(), 1.0,
                        AssistFlags.FIGHTER_HOLD, false), new TickStamp(4));
        assertEquals(AssistFlags.FIGHTER_HOLD, new HelmInspector(helm).inspect(key).assists(),
                "inspection must report the independent flags actually held by the server");
    }

    private static final class StubState implements ShipStatePort {
        private final ShipHandle ship;

        private StubState(ShipHandle ship) {
            this.ship = ship;
        }

        @Override
        public ShipResult<ShipFrame> frameOf(ShipHandle handle) {
            return ShipResult.of(new ShipFrame(
                    new DimensionKey("minecraft", "overworld"),
                    new ModelPoint(8, 8, 8),
                    WorldPoint.ORIGIN,
                    Rotation.IDENTITY,
                    1.0));
        }

        @Override
        public ShipResult<ShipKinematics> kinematicsOf(ShipHandle handle) {
            return ShipResult.of(new ShipKinematics(
                    handle.equals(ship) ? ship : handle,
                    frameOf(handle).orElseThrow(),
                    new MassProperties(1000.0, new ModelPoint(8, 8, 8)),
                    new InertiaTensor(1000, 0, 0, 0, 1000, 0, 0, 0, 1000),
                    WorldVector.ZERO,
                    WorldVector.ZERO,
                    new TickStamp(2),
                    1L));
        }
    }

    private static final class StubDirectory implements ShipDirectory {
        private final ShipHandle ship;

        private StubDirectory(ShipHandle ship) {
            this.ship = ship;
        }

        @Override
        public ShipResult<ShipHandle> resolve(ShipKey key) {
            return key.equals(ship.ship())
                    ? ShipResult.of(ship)
                    : ShipResult.unavailable(ShipFault.of(FaultCode.SHIP_UNKNOWN));
        }

        @Override
        public ShipResult<ShipLifecycleState> stateOf(ShipKey key) {
            return ShipResult.of(ShipLifecycleState.ACTIVE);
        }

        @Override
        public Set<ShipHandle> activeShips() {
            return Set.of(ship);
        }
    }
}
