package dev.voidcraft.replication.helm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.contract.helm.ControlAuthorityProjection;
import dev.voidcraft.contract.helm.KinematicsProjection;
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
import dev.voidcraft.model.helm.HelmStatus;
import dev.voidcraft.model.helm.KinematicsSample;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Two clients see the same pose; only entitled observers see authority. */
class HelmReplicationTest {

    @Test
    @DisplayName("two observers interpolate from the same sample; an enemy sees no authority")
    void twoClientsSharePoseNotAuthority() {
        ComponentRegistry registry = new ComponentRegistry(ThrusterTypes.catalog());
        PropulsionSystem propulsion = new PropulsionSystem(registry);
        HelmSystem helm = new HelmSystem(propulsion, new PropulsionCommands(propulsion, registry));
        HelmCommands commands = new HelmCommands(helm);
        ShipKey key = new ShipKey(1);
        ShipHandle ship = new ShipHandle(key, ShipEpoch.INITIAL);
        StubDirectory directory = new StubDirectory(ship);
        StubState state = new StubState(ship);
        helm.bindActiveShips(directory, state);
        ControlToken token = commands.grant(
                HelmCommandOrigin.SERVER, ship, new ActorKey(3), 1L, new TickStamp(1)).orElseThrow();
        commands.submitIntent(
                HelmCommandOrigin.CLIENT,
                ship,
                new ActorKey(3),
                token.id(),
                1L,
                new HelmIntent(
                        new ModelVector(0, 0, 1), ModelVector.ZERO, Optional.empty(), Optional.empty(),
                        1.0, AssistFlags.NONE, false),
                new TickStamp(1));
        helm.solveOne(ship, new TickStamp(1));
        propulsion.bindActiveShips(directory, state);
        propulsion.solveOne(ship, new TickStamp(1));
        helm.commitAuthority(directory, new TickStamp(1));
        helm.recordKinematics(state.kinematicsOf(ship).orElseThrow());
        assertTrue(helm.authorityDirty(key));
        assertTrue(helm.kinematicsDirty(key));

        HelmProjector projector = new HelmProjector();
        Optional<KinematicsProjection> ownerPose =
                projector.projectKinematics(helm, key, ObserverRelation.OWNER);
        Optional<KinematicsProjection> allyPose =
                projector.projectKinematics(helm, key, ObserverRelation.ALLIED);
        assertEquals(ownerPose, allyPose);
        assertTrue(ownerPose.isPresent());
        assertTrue(helm.kinematicsDirty(key), "projecting must not consume another observer's sample");

        ControlAuthorityProjection owner = projector.projectAuthority(helm, key, ObserverRelation.OWNER);
        ControlAuthorityProjection ally = projector.projectAuthority(helm, key, ObserverRelation.ALLIED);
        ControlAuthorityProjection enemy =
                projector.projectAuthority(helm, key, ObserverRelation.UNAUTHORIZED);
        assertTrue(owner.present());
        assertEquals(owner, ally);
        assertFalse(enemy.present());
        assertEquals(ControlAuthorityProjection.omitted(), enemy);
        assertTrue(helm.authorityDirty(key), "projecting must not consume another observer's delta");
        helm.markAuthorityProjected(key);
        helm.markKinematicsProjected(key);
        assertFalse(helm.authorityDirty(key));
        assertFalse(helm.kinematicsDirty(key));

        KinematicsSample sample = helm.lastSample(key).orElseThrow();
        assertEquals(sample.position(), ownerPose.orElseThrow().position());

        assertThrows(IllegalArgumentException.class, () -> new ControlAuthorityProjection(
                false,
                HelmStatus.SATURATED,
                Optional.empty(),
                Wrench.ZERO,
                false,
                0,
                0,
                AssistFlags.NONE,
                false));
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
                    new WorldPoint(10, 64, 20),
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
                    new WorldVector(1, 0, 0),
                    WorldVector.ZERO,
                    new TickStamp(1),
                    4L));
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
