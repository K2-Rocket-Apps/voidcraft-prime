package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.tractor.TractorLinkHook;
import dev.voidcraft.domain.tractor.TractorViews;
import dev.voidcraft.model.physics.ActuatorFrame;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * A boresight tractor link between two fake hulls, published through the one actuator frame each
 * ship already has and integrated by the fake's own wrench integration (ADR-0072, issue #273).
 *
 * <p>What this proves that the model tests cannot: the forces reach the physics port through
 * {@code PropulsionSystem.publish} — no second publisher — on both ships in the same tick, and what
 * they do to the hulls conserves linear momentum and turns each hull the way {@code r × F} says.
 */
class TractorFakeShipIntegrationTest {

    @Test
    @DisplayName("a boresight hold latches the first foreign hull and publishes equal and opposite forces")
    void boresightHoldLatchesAndPublishesEqualAndOpposite() {
        TractorWorld rig = new TractorWorld();
        assertTrue(rig.command(TractorMode.HOLD).isApplied());
        rig.tick();

        TractorViews.Emitter emitter = rig.tractors.emittersOf(rig.source).get(0);
        TractorViews.Link link = emitter.link().orElseThrow(() -> new AssertionError(
                "boresight hold did not latch: last fault " + emitter.lastFault()));
        assertEquals(rig.target, link.target());
        assertEquals(26.0, link.holdLength(), 1e-6, "the hold starts at the latched length");
        assertTrue(rig.events.stream().anyMatch(event -> event.kind() == TractorLinkHook.Kind.LATCHED));

        // Push the target away so the spring has something to do, then solve and publish.
        rig.world.setVelocities(rig.target, new WorldVector(1.0, 0, 0), WorldVector.ZERO);
        rig.ticks(5);
        ActuatorFrame sourceFrame = lastFrameOf(rig, rig.source);
        ActuatorFrame targetFrame = lastFrameOf(rig, rig.target);
        WorldVector onSource = rig.world.frameOf(rig.source).toWorld(sourceFrame.wrench().forceNewtons());
        WorldVector onTarget = rig.world.frameOf(rig.target).toWorld(targetFrame.wrench().forceNewtons());
        assertTrue(onTarget.x() < 0.0, "the receding target must be pulled back: " + onTarget);
        assertTrue(onSource.x() > 0.0, "the source must be pulled toward it: " + onSource);
        assertEquals(0.0, onSource.plus(onTarget).length(), 1e-6, "the published forces must cancel");
        assertEquals(sourceFrame.sourceTick(), targetFrame.sourceTick(), "both halves publish in one P10");
    }

    @Test
    @DisplayName("fake-ship momentum is conserved: m₁Δv₁ + m₂Δv₂ ≈ 0 while the beam works")
    void linearMomentumIsConserved() {
        TractorWorld rig = new TractorWorld();
        rig.command(TractorMode.HOLD);
        rig.tick();
        rig.world.setVelocities(rig.target, new WorldVector(1.5, 0.2, -0.3), WorldVector.ZERO);
        ShipKinematics sourceBefore = kinematics(rig, rig.source);
        ShipKinematics targetBefore = kinematics(rig, rig.target);

        rig.ticks(60);

        ShipKinematics sourceAfter = kinematics(rig, rig.source);
        ShipKinematics targetAfter = kinematics(rig, rig.target);
        WorldVector sourceImpulse = sourceAfter.linearVelocityMetresPerSecond()
                .minus(sourceBefore.linearVelocityMetresPerSecond()).scaled(TractorWorld.SOURCE_MASS);
        WorldVector targetImpulse = targetAfter.linearVelocityMetresPerSecond()
                .minus(targetBefore.linearVelocityMetresPerSecond()).scaled(TractorWorld.TARGET_MASS);
        assertTrue(targetImpulse.length() > 1_000.0, "the beam must have done real work: " + targetImpulse);
        assertEquals(0.0, sourceImpulse.plus(targetImpulse).length(), 1e-6 * targetImpulse.length(),
                "m₁Δv₁ + m₂Δv₂ = " + sourceImpulse.plus(targetImpulse));
        // And the target's recession was braked: it is moving away more slowly than it was.
        assertTrue(targetAfter.linearVelocityMetresPerSecond().x() < 1.5);
    }

    @Test
    @DisplayName("each hull turns the way r × F says: the target's off-centre latch, the source's emitter")
    void angularResponseMatchesLeverCrossForce() {
        TractorWorld rig = new TractorWorld();
        rig.command(TractorMode.HOLD);
        rig.tick();
        rig.world.setVelocities(rig.target, new WorldVector(1.0, 0, 0), WorldVector.ZERO);
        rig.ticks(3);
        // Target: latch at (0.5, 1.5, 2.5), centre (2.5, 1.0, 2.5), so r = (−2, 0.5, 0); the pull is −X,
        // so r × F points +Z. Source: emitter (4.5, 1.5, 2.5), centre (2.5, 0.5, 2.5), r = (2, 1, 0);
        // the reaction is +X, so r × F points −Z.
        assertTrue(kinematics(rig, rig.target).angularVelocityRadiansPerSecond().z() > 0.0,
                "target spin " + kinematics(rig, rig.target).angularVelocityRadiansPerSecond());
        assertTrue(kinematics(rig, rig.source).angularVelocityRadiansPerSecond().z() < 0.0,
                "source spin " + kinematics(rig, rig.source).angularVelocityRadiansPerSecond());
    }

    @Test
    @DisplayName("a pull reels the target in toward the standoff and settles into a hold")
    void pullReelsIn() {
        TractorWorld rig = new TractorWorld();
        rig.command(TractorMode.PULL);
        rig.tick();
        double start = rig.tractors.emittersOf(rig.source).get(0).link().orElseThrow().beamLength();
        rig.ticks(200);
        TractorViews.Link link = rig.tractors.emittersOf(rig.source).get(0).link().orElseThrow();
        assertTrue(link.holdLength() < start - 5.0, "commanded length reeled in: " + link.holdLength());
        assertTrue(link.beamLength() < start - 3.0, "the hulls actually closed: " + link.beamLength());
    }

    @Test
    @DisplayName("a release lets go at once: no tractor force is published on the next tick")
    void releaseStopsPublishing() {
        TractorWorld rig = new TractorWorld();
        rig.command(TractorMode.HOLD);
        rig.tick();
        rig.world.setVelocities(rig.target, new WorldVector(1.0, 0, 0), WorldVector.ZERO);
        rig.ticks(3);
        assertTrue(rig.propulsion.lastPublishedExternal(rig.target).isPresent());
        assertTrue(rig.command(TractorMode.RELEASE).isApplied());
        rig.tick();
        assertTrue(rig.propulsion.lastPublishedExternal(rig.target).isEmpty(), "a released beam still pulls");
        assertEquals(0.0, lastFrameOf(rig, rig.target).wrench().forceNewtons().length(), 0.0);
        List<TractorLinkHook.Event> ends = rig.events.stream()
                .filter(event -> event.kind() == TractorLinkHook.Kind.ENDED).toList();
        assertEquals(1, ends.size());
        assertEquals(dev.voidcraft.model.tractor.TractorFaultCode.RELEASED_BY_CREW, ends.get(0).code().orElseThrow());
    }

    private static ShipKinematics kinematics(TractorWorld rig, dev.voidcraft.model.ship.ShipKey ship) {
        return rig.world.state().kinematicsOf(rig.handle(ship)).orElseThrow();
    }

    private static ActuatorFrame lastFrameOf(TractorWorld rig, dev.voidcraft.model.ship.ShipKey ship) {
        List<ActuatorFrame> all = rig.physics.all();
        for (int index = all.size() - 1; index >= 0; index--) {
            if (all.get(index).ship().ship().equals(ship)) {
                return all.get(index);
            }
        }
        throw new AssertionError("no frame was published for " + ship);
    }
}
