package dev.voidcraft.model.tractor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The tractor spring's coordinate chain, against numbers worked by hand on rotated frames
 * (ADR-0072 D3): cell → model via {@link BlockCell#centreInModel}, model → world via
 * {@link ShipFrame#toWorld}, the world force back onto each ship's own model axes via
 * {@link ShipFrame#toModel(WorldVector)}, and torque about each ship's own centre of mass.
 *
 * <p>The source is turned a quarter turn about +Y, so its model +Z (the emitter's axis) is world +X
 * and its model +X is world −Z. A test that mixed the source's axes with the world's would put the
 * reaction on the wrong axis here and nowhere else.
 */
class TractorCoordinateGoldenTest {

    private static final double TOLERANCE = 1e-6;
    private static final Rotation QUARTER_ABOUT_Y = Rotation.ofAxisAngle(0, 1, 0, Math.PI / 2);

    /** Source anchored at (100, 64, 200), quarter turn about Y; emitter in cell (0,0,0). */
    private static final ShipFrame SOURCE = TractorBodies.frame(new WorldPoint(100, 64, 200), QUARTER_ABOUT_Y);

    /** Target anchored at (110, 64, 199), unturned; latched in cell (0,0,0). */
    private static final ShipFrame TARGET = TractorBodies.frame(new WorldPoint(110, 64, 199), Rotation.IDENTITY);

    private static final ModelPoint EMITTER = new BlockCell(0, 0, 0).centreInModel();
    private static final ModelPoint ATTACHMENT = new BlockCell(0, 0, 0).centreInModel();

    @Test
    @DisplayName("cells land where the hand calculation puts them, on both rotated and unrotated frames")
    void cellsLandWhereExpected() {
        assertPoint(new WorldPoint(100.5, 64.5, 199.5), SOURCE.toWorld(EMITTER));
        assertPoint(new WorldPoint(110.5, 64.5, 199.5), TARGET.toWorld(ATTACHMENT));
        // The emitter's model +Z axis is world +X on the turned source.
        assertVector(new WorldVector(1, 0, 0), SOURCE.toWorld(new ModelVector(0, 0, 1)));
        assertVector(new WorldVector(0, 0, -1), SOURCE.toWorld(new ModelVector(1, 0, 0)));
    }

    @Test
    @DisplayName("a 2 m error on centre-of-mass attachments gives −k·e on the target and +k·e on the source")
    void centredAttachmentsGiveTheHandForce() {
        // Both centres of mass sit on the attachment cells, so μ = 1/(1/1000 + 1/3000) = 750 kg exactly,
        // k = μω² = 750 N/m and, with nothing moving, F = −k·e.
        TractorSpringMath.Body source = TractorBodies.still(SOURCE, 1000.0, EMITTER, TractorBodies.diagonal(500));
        TractorSpringMath.Body target = TractorBodies.still(TARGET, 3000.0, ATTACHMENT, TractorBodies.diagonal(900));
        // u₀ is world +X, which is the source's model +Z; ℓ = 8 m puts P* at world (108.5, 64.5, 199.5),
        // 2 m short of the attachment, so e = (2, 0, 0).
        TractorSpringMath.Link link = new TractorSpringMath.Link(EMITTER, new ModelVector(0, 0, 1), 8.0, ATTACHMENT);
        TractorSpringMath.Result result = TractorSpringMath.solve(source, target, link, 1e9, TractorBehaviour.DEFAULT);

        assertTrue(result.finite());
        assertPoint(new WorldPoint(108.5, 64.5, 199.5), result.restWorld());
        assertVector(new WorldVector(2, 0, 0), result.error());
        assertEquals(750.0, result.effectiveMass(), TOLERANCE);
        assertEquals(10.0, result.beamLength(), TOLERANCE);
        assertVector(new WorldVector(-1500, 0, 0), result.force());

        // The target is unturned: its model force is the world force, and a centred attachment has no arm.
        assertModel(new ModelVector(-1500, 0, 0), result.onTarget().forceNewtons());
        assertModel(ModelVector.ZERO, result.onTarget().torqueNewtonMetres());
        // The source's reaction is world +X, which is its own model +Z.
        assertModel(new ModelVector(0, 0, 1500), result.onSource().forceNewtons());
        assertModel(ModelVector.ZERO, result.onSource().torqueNewtonMetres());
    }

    @Test
    @DisplayName("an off-centre emitter turns the source about the axis r × F predicts, in both frames")
    void offCentreEmitterTorqueIsRCrossF() {
        // Source centre of mass two cells up the model +Y axis from the emitter. The inertia is made so
        // large that the rotational term of μ vanishes and the force stays the hand figure; the torque
        // is then r × F with r = E − c = (0, −2, 0) and F = (0, 0, 1500) on the source's model axes.
        ModelPoint centre = new ModelPoint(0.5, 2.5, 0.5);
        TractorSpringMath.Body source = TractorBodies.still(SOURCE, 1000.0, centre, TractorBodies.diagonal(1e15));
        TractorSpringMath.Body target = TractorBodies.still(TARGET, 3000.0, ATTACHMENT, TractorBodies.diagonal(1e15));
        TractorSpringMath.Link link = new TractorSpringMath.Link(EMITTER, new ModelVector(0, 0, 1), 8.0, ATTACHMENT);
        TractorSpringMath.Result result = TractorSpringMath.solve(source, target, link, 1e9, TractorBehaviour.DEFAULT);

        assertModel(new ModelVector(0, 0, 1500), result.onSource().forceNewtons());
        assertModel(new ModelVector(-3000, 0, 0), result.onSource().torqueNewtonMetres());
        // In world axes the same torque is (0, 0, 3000): (E_w − c_w) × F_w = (0, −2, 0) × (1500, 0, 0).
        assertVector(new WorldVector(0, 0, 3000),
                SOURCE.toWorld(result.onSource().torqueNewtonMetres()));
    }

    @Test
    @DisplayName("on arbitrarily turned frames the two wrenches' world forces cancel and each torque is r × F")
    void turnedFramesConserveLinearMomentum() {
        ShipFrame source = TractorBodies.frame(new WorldPoint(-40, 80, 12),
                Rotation.ofAxisAngle(0.3, 1.0, -0.2, 1.1));
        ShipFrame target = TractorBodies.frame(new WorldPoint(-10, 95, 30),
                Rotation.ofAxisAngle(1.0, 0.1, 0.4, -0.7));
        ModelPoint emitter = new BlockCell(3, 4, 5).centreInModel();
        ModelPoint attachment = new BlockCell(-2, 1, 7).centreInModel();
        ModelPoint sourceCentre = new ModelPoint(1.2, 2.0, 3.3);
        ModelPoint targetCentre = new ModelPoint(0.4, -1.5, 5.0);
        TractorSpringMath.Body s = TractorBodies.body(source, 8000.0, sourceCentre,
                new dev.voidcraft.model.ship.InertiaTensor(9e4, 1e3, 0, 1e3, 7e4, 2e3, 0, 2e3, 5e4),
                new WorldVector(0.3, -0.1, 0.2), new WorldVector(0.01, 0.02, -0.03));
        TractorSpringMath.Body t = TractorBodies.body(target, 2500.0, targetCentre, TractorBodies.diagonal(2e4),
                new WorldVector(-0.5, 0.4, 0.1), new WorldVector(-0.05, 0.0, 0.04));
        ModelVector toTarget = source.toModel(target.toWorld(attachment).minus(source.toWorld(emitter)));
        ModelVector hold = toTarget.scaled(1.0 / toTarget.length());
        TractorSpringMath.Result result = TractorSpringMath.solve(s, t,
                new TractorSpringMath.Link(emitter, hold, 25.0, attachment), 1e9, TractorBehaviour.DEFAULT);

        WorldVector onTargetWorld = target.toWorld(result.onTarget().forceNewtons());
        WorldVector onSourceWorld = source.toWorld(result.onSource().forceNewtons());
        assertVector(result.force(), onTargetWorld);
        assertVector(WorldVector.ZERO, onTargetWorld.plus(onSourceWorld));

        // Each torque, less its damping couple, is (application − centre) × force on its own axes.
        ModelVector targetLever = attachment.minus(targetCentre);
        ModelVector expectedTarget = targetLever.cross(result.onTarget().forceNewtons())
                .plus(target.toModel(result.torque()));
        assertModel(expectedTarget, result.onTarget().torqueNewtonMetres());
        ModelVector sourceLever = emitter.minus(sourceCentre);
        ModelVector expectedSource = sourceLever.cross(result.onSource().forceNewtons())
                .plus(source.toModel(result.torque().scaled(-1.0)));
        assertModel(expectedSource, result.onSource().torqueNewtonMetres());

        // The damping couple is equal and opposite in world axes.
        Wrench sourceCouple = new Wrench(ModelVector.ZERO, source.toModel(result.torque().scaled(-1.0)));
        assertVector(result.torque().scaled(-1.0), source.toWorld(sourceCouple.torqueNewtonMetres()));
    }

    private static void assertPoint(WorldPoint expected, WorldPoint actual) {
        assertEquals(expected.x(), actual.x(), TOLERANCE, () -> expected + " vs " + actual);
        assertEquals(expected.y(), actual.y(), TOLERANCE, () -> expected + " vs " + actual);
        assertEquals(expected.z(), actual.z(), TOLERANCE, () -> expected + " vs " + actual);
    }

    private static void assertVector(WorldVector expected, WorldVector actual) {
        double scale = Math.max(1.0, expected.length());
        assertEquals(expected.x(), actual.x(), TOLERANCE * scale, () -> expected + " vs " + actual);
        assertEquals(expected.y(), actual.y(), TOLERANCE * scale, () -> expected + " vs " + actual);
        assertEquals(expected.z(), actual.z(), TOLERANCE * scale, () -> expected + " vs " + actual);
    }

    private static void assertModel(ModelVector expected, ModelVector actual) {
        double scale = Math.max(1.0, expected.length());
        assertEquals(expected.x(), actual.x(), TOLERANCE * scale, () -> expected + " vs " + actual);
        assertEquals(expected.y(), actual.y(), TOLERANCE * scale, () -> expected + " vs " + actual);
        assertEquals(expected.z(), actual.z(), TOLERANCE * scale, () -> expected + " vs " + actual);
    }
}
