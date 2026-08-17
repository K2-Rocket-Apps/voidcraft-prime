package dev.voidcraft.model.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #37's large-coordinate precision experiment.
 *
 * <p>ADR-0025 D2 picks the sector envelope partly on measured precision, so the measurement has to
 * exist and has to be reproducible. This test walks a ship-scale grid of model points through
 * {@link ShipFrame} at a ladder of world anchors out to and past the envelope, compares each
 * round trip against a {@link BigDecimal} reference of the same formula, and prints one
 * {@code issue-37-precision} line per rung for the verification record.
 *
 * <p>It then asserts the two claims ADR-0025 publishes: that round-trip error at the envelope
 * stays inside two nanometres, nine orders below block resolution; and that error grows with
 * the world anchor rather than staying flat, which is why the envelope is a bound at all. A test
 * that only asserted a loose tolerance would pass at any envelope and would therefore justify
 * none.
 *
 * <p>The rotation is deliberately not the identity: an identity frame's round trip is exact by
 * construction and would measure nothing.
 */
class LargeCoordinatePrecisionTest {

    private static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");
    private static final MathContext EXACT = new MathContext(60, RoundingMode.HALF_EVEN);

    /**
     * Two nanometres — the bound ADR-0025 D2 publishes at the envelope.
     *
     * <p>Measured worst cases on this fixture are 6.5e-10&nbsp;m round trip and 1.1e-9&nbsp;m
     * against the exact reference, so the published figure has under a factor of two of headroom
     * and is a real bound rather than a comfortable one. Block resolution is 1 m; this is nine
     * orders below it.
     */
    private static final double ENVELOPE_TOLERANCE_METRES = 2.0e-9;

    private record Rung(String label, double anchorMetres) {
    }

    private record Measurement(double maxRoundTripMetres, double maxReferenceGapMetres) {
    }

    @Test
    @DisplayName("round-trip precision is measured across the envelope and published")
    void precisionLadder() {
        List<Rung> ladder = List.of(
                new Rung("origin", 0.0),
                new Rung("sector-1", 1_000_000.0),
                new Rung("sector-4", 4_000_000.0),
                new Rung("envelope", 6_499_999.0),
                new Rung("mc-limit", 29_999_984.0));

        Rotation rotation = Rotation.ofAxisAngle(0.3, 0.9, 0.31, 0.7);
        ModelPoint modelAnchor = new ModelPoint(37.25, 12.5, -48.75);

        List<Measurement> measurements = new ArrayList<>();
        for (Rung rung : ladder) {
            WorldPoint worldAnchor =
                    new WorldPoint(rung.anchorMetres(), 64.0, rung.anchorMetres());
            ShipFrame frame = new ShipFrame(SPACE, modelAnchor, worldAnchor, rotation, 1.0);
            Measurement measured = measure(frame, modelAnchor);
            measurements.add(measured);
            System.out.printf(Locale.ROOT,
                    "issue-37-precision rung=%-9s anchor=%.1f m roundTripMax=%.3e m "
                            + "referenceGapMax=%.3e m%n",
                    rung.label(), rung.anchorMetres(),
                    measured.maxRoundTripMetres(), measured.maxReferenceGapMetres());
        }

        Measurement atEnvelope = measurements.get(3);
        assertTrue(atEnvelope.maxRoundTripMetres() < ENVELOPE_TOLERANCE_METRES,
                "round trip at the envelope was " + atEnvelope.maxRoundTripMetres() + " m");
        assertTrue(atEnvelope.maxReferenceGapMetres() < ENVELOPE_TOLERANCE_METRES,
                "gap from the exact reference at the envelope was "
                        + atEnvelope.maxReferenceGapMetres() + " m");

        assertTrue(measurements.get(0).maxRoundTripMetres()
                        < measurements.get(4).maxRoundTripMetres(),
                "error must grow with the world anchor, or the envelope justifies nothing");
        assertTrue(measurements.get(4).maxRoundTripMetres()
                        > atEnvelope.maxRoundTripMetres(),
                "Minecraft's own limit must be measurably worse than the chosen envelope");
    }

    @Test
    @DisplayName("a sector centre is representable exactly, so a sector origin never drifts")
    void sectorCentresAreExact() {
        SectorLayout layout = SectorLayout.standard();
        for (int index = -6; index <= 6; index++) {
            WorldPoint centre =
                    layout.centreOf(new SectorIndex(index, index, index)).orElseThrow();
            assertEquals((double) (index * 1_000_000L), centre.x());
            assertEquals(centre.x(), Math.rint(centre.x()),
                    "a sector centre must be an exact integer");
        }
    }

    private Measurement measure(ShipFrame frame, ModelPoint modelAnchor) {
        double worstRoundTrip = 0.0;
        double worstReferenceGap = 0.0;
        for (int x = -128; x <= 128; x += 32) {
            for (int y = -32; y <= 32; y += 16) {
                for (int z = -128; z <= 128; z += 32) {
                    ModelPoint model = new ModelPoint(x + 0.5, y + 0.25, z + 0.75);
                    WorldPoint world = frame.toWorld(model);
                    ModelPoint back = frame.toModel(world);
                    worstRoundTrip = Math.max(worstRoundTrip, distance(model, back));
                    worstReferenceGap = Math.max(
                            worstReferenceGap, referenceGap(frame, modelAnchor, model, world));
                }
            }
        }
        return new Measurement(worstRoundTrip, worstReferenceGap);
    }

    private static double distance(ModelPoint left, ModelPoint right) {
        double dx = left.x() - right.x();
        double dy = left.y() - right.y();
        double dz = left.z() - right.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /**
     * How far the double-precision forward transform sits from the same formula evaluated in
     * {@link BigDecimal}. The rotation matrix is built from the quaternion in exact arithmetic, so
     * the only approximation left is the one being measured.
     */
    private static double referenceGap(
            ShipFrame frame, ModelPoint modelAnchor, ModelPoint model, WorldPoint actual) {
        BigDecimal qx = BigDecimal.valueOf(frame.rotation().x());
        BigDecimal qy = BigDecimal.valueOf(frame.rotation().y());
        BigDecimal qz = BigDecimal.valueOf(frame.rotation().z());
        BigDecimal qw = BigDecimal.valueOf(frame.rotation().w());

        BigDecimal dx = BigDecimal.valueOf(model.x()).subtract(BigDecimal.valueOf(modelAnchor.x()));
        BigDecimal dy = BigDecimal.valueOf(model.y()).subtract(BigDecimal.valueOf(modelAnchor.y()));
        BigDecimal dz = BigDecimal.valueOf(model.z()).subtract(BigDecimal.valueOf(modelAnchor.z()));

        BigDecimal two = BigDecimal.valueOf(2);
        BigDecimal xx = qx.multiply(qx, EXACT);
        BigDecimal yy = qy.multiply(qy, EXACT);
        BigDecimal zz = qz.multiply(qz, EXACT);
        BigDecimal xy = qx.multiply(qy, EXACT);
        BigDecimal xz = qx.multiply(qz, EXACT);
        BigDecimal yz = qy.multiply(qz, EXACT);
        BigDecimal wx = qw.multiply(qx, EXACT);
        BigDecimal wy = qw.multiply(qy, EXACT);
        BigDecimal wz = qw.multiply(qz, EXACT);
        BigDecimal one = BigDecimal.ONE;

        BigDecimal rx = dx.multiply(one.subtract(two.multiply(yy.add(zz), EXACT)), EXACT)
                .add(dy.multiply(two.multiply(xy.subtract(wz), EXACT), EXACT), EXACT)
                .add(dz.multiply(two.multiply(xz.add(wy), EXACT), EXACT), EXACT);
        BigDecimal ry = dx.multiply(two.multiply(xy.add(wz), EXACT), EXACT)
                .add(dy.multiply(one.subtract(two.multiply(xx.add(zz), EXACT)), EXACT), EXACT)
                .add(dz.multiply(two.multiply(yz.subtract(wx), EXACT), EXACT), EXACT);
        BigDecimal rz = dx.multiply(two.multiply(xz.subtract(wy), EXACT), EXACT)
                .add(dy.multiply(two.multiply(yz.add(wx), EXACT), EXACT), EXACT)
                .add(dz.multiply(one.subtract(two.multiply(xx.add(yy), EXACT)), EXACT), EXACT);

        BigDecimal ex = rx.add(BigDecimal.valueOf(frame.worldAnchor().x()), EXACT)
                .subtract(BigDecimal.valueOf(actual.x()), EXACT);
        BigDecimal ey = ry.add(BigDecimal.valueOf(frame.worldAnchor().y()), EXACT)
                .subtract(BigDecimal.valueOf(actual.y()), EXACT);
        BigDecimal ez = rz.add(BigDecimal.valueOf(frame.worldAnchor().z()), EXACT)
                .subtract(BigDecimal.valueOf(actual.z()), EXACT);
        double gapX = ex.doubleValue();
        double gapY = ey.doubleValue();
        double gapZ = ez.doubleValue();
        return Math.sqrt(gapX * gapX + gapY * gapY + gapZ * gapZ);
    }
}
