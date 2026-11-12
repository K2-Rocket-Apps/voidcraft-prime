package dev.voidcraft.bootstrap.propulsion;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.propulsion.ActuatorClass;
import dev.voidcraft.model.propulsion.ActuatorPlumeSample;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import org.junit.jupiter.api.Test;

class ThrusterPlumeOriginChainTest {

    @Test
    void actualPlacedActuatorFlowsThroughOriginProjectionPublicationHeldStoreInterestAndRender() {
        var handle = new dev.voidcraft.model.ship.ShipHandle(new dev.voidcraft.model.ship.ShipKey(7),
                dev.voidcraft.model.ship.ShipEpoch.INITIAL);
        ModelPoint physicalCell = new ModelPoint(-28669961.5, 128.5, 12290063.5);
        ModelPoint massAnchor = physicalCell.plus(new ModelVector(-3.17, -0.14, 2.36));
        var anchors = new dev.voidcraft.replication.propulsion.ThrusterPlumeAnchors();
        ModelPoint anchor = anchors.origin(handle, 42, massAnchor, 0);
        var key = new dev.voidcraft.model.component.ComponentKey(1);
        var descriptor = dev.voidcraft.model.propulsion.ActuatorDescriptor.of(key, ActuatorClass.MAIN_ENGINE,
                physicalCell, new ModelVector(0, 0, 1), 100, java.util.Optional.empty());
        var feasible = dev.voidcraft.model.propulsion.FeasibleActuator.of(descriptor, 1, 1);
        var command = new dev.voidcraft.model.propulsion.ActuatorCommand(key, 1,
                new ModelVector(0, 0, 100), dev.voidcraft.model.physics.Wrench.ZERO);
        var solution = new dev.voidcraft.model.propulsion.PropulsionSolution(handle,
                new dev.voidcraft.model.time.TickStamp(1), dev.voidcraft.model.propulsion.AccelerationRequest.ZERO,
                dev.voidcraft.model.physics.Wrench.ZERO,
                new dev.voidcraft.model.propulsion.ActuatorFeasibility(List.of(feasible), java.util.Map.of()),
                new dev.voidcraft.model.propulsion.AllocationResult(dev.voidcraft.model.physics.Wrench.ZERO,
                        dev.voidcraft.model.physics.Wrench.ZERO, dev.voidcraft.model.physics.Wrench.ZERO,
                        List.of(command), 1, dev.voidcraft.model.propulsion.AllocationOutcome.ACHIEVED),
                new dev.voidcraft.model.physics.ActuatorGeneration(1));
        var plumes = new dev.voidcraft.replication.propulsion.ThrusterPlumeProjector()
                .project(solution, List.of(), anchor);
        assertEquals(1, plumes.size());
        // The actual binary roundtrip is owned by ThrusterPlumePacketTest at the transport boundary.
        var packet = new dev.voidcraft.adapter.fabric.propulsion.ThrusterPlumePacket.Payload(42, anchor, plumes);
        var effects = new dev.voidcraft.client.propulsion.ThrusterPlumeEffects();
        effects.accept(packet.shipId(), packet.modelAnchor(), packet.plumes(), 0);
        var held = effects.exhaust(5, 0).get(0);
        ModelPoint movedMassAnchor = massAnchor.plus(new ModelVector(4, 0, -3));
        assertEquals(anchor, anchors.origin(handle, 42, movedMassAnchor, 5));
        var rotation = Rotation.ofAxisAngle(0, 1, 0, Math.PI / 2);
        ShipFrame live = new ShipFrame(new DimensionKey("minecraft", "overworld"), movedMassAnchor,
                new WorldPoint(80, 64, -120), rotation, 1);
        WorldPoint worldCell = live.toWorld(physicalCell);
        assertArrayEquals(new double[] {worldCell.x(), worldCell.y(), worldCell.z()},
                ThrusterPlumeBroadcastHook.interestSources(live, packet.plumes(), held.modelAnchor()), 1e-8);
        var raw = new org.joml.Matrix4d().translation(80, 64, -120).rotateY(Math.PI / 2)
                .translate(-movedMassAnchor.x(), -movedMassAnchor.y(), -movedMassAnchor.z());
        var anchored = dev.voidcraft.adapter.vs.client.propulsion.ThrusterPlumeGeometry
                .anchoredTransform(raw, held.modelAnchor());
        var point = held.plumes().get(0).sample().position();
        var renderedCell = anchored.transformPosition(new org.joml.Vector3d(point.x(), point.y(), point.z()));
        assertArrayEquals(new double[] {worldCell.x(), worldCell.y(), worldCell.z()},
                new double[] {renderedCell.x, renderedCell.y, renderedCell.z}, 1e-8);
    }

    @Test
    void interestUsesTheTransmittedAnchorAndCurrentFrameRatherThanTheRelativeWirePoint() {
        ModelPoint publicationAnchor = new ModelPoint(-28700000.25, 128.25, 12300000.25);
        ModelPoint movedMassAnchor = publicationAnchor.plus(new ModelVector(4, 0, -3));
        ShipFrame live = new ShipFrame(new DimensionKey("minecraft", "overworld"), movedMassAnchor,
                new WorldPoint(80, 64, -120), Rotation.IDENTITY, 1);
        var sample = ActuatorPlumeSample.of(new ModelPoint(2.25, 1.25, -8.75), new ModelVector(0, 0, 1),
                ActuatorClass.MAIN_ENGINE, 1, false);
        WorldPoint expected = live.toWorld(publicationAnchor.plus(new ModelVector(2.25, 1.25, -8.75)));
        assertArrayEquals(new double[] {expected.x(), expected.y(), expected.z()},
                ThrusterPlumeBroadcastHook.interestSources(live, List.of(sample), publicationAnchor), 1e-9);
        assertArrayEquals(new double[] {80, 64, -120},
                ThrusterPlumeBroadcastHook.interestSources(live, List.of(), publicationAnchor), 1e-9);
    }
}
