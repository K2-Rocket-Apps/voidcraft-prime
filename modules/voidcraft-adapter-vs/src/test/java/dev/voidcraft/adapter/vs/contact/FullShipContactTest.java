package dev.voidcraft.adapter.vs.contact;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.zip.GZIPInputStream;
import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

/** Full-size, unshielded contact. Use only measured material quotes and initial poses. */
final class FullShipContactTest {
    private static final Path FRAMES = Path.of("verification/helm-impacts/contact-replay");

    @Test
    void invalidSurveyCannotSilentlyLoseAnEndpoint() {
        var resistance = new ContactMaterial.Resistance(256000, .33);
        assertThrows(IllegalArgumentException.class, () ->
                new ContactMaterial.Cell(2, 1, 2, 3, "Block{minecraft:stone}", resistance));
        assertThrows(IllegalArgumentException.class, () ->
                new ContactMaterial.Cell(0, 1, 2, 3, "Block{minecraft:stone}", resistance, true));
    }

    @Test
    void aCellCanContributeResistanceOnlyOncePerBody() {
        var resistance = new ContactMaterial.Resistance(256000, .33);
        var a = new ContactMaterial.Cell(0, 1, 2, 3, "Block{minecraft:stone}", resistance);
        var duplicate = new ContactMaterial.Cell(0, 1, 2, 3, "Block{minecraft:dirt}", resistance);
        var b = new ContactMaterial.Cell(1, 1, 2, 3, "Block{minecraft:stone}", resistance);
        assertThrows(IllegalArgumentException.class, () -> new ContactSolver(List.of(a, duplicate, b)));
        assertThrows(IllegalArgumentException.class, () -> new ContactSolver(List.of(a, b, b)));
        assertEquals(2, new ContactSolver(List.of(a, b)).all.size());
    }

    private static Manifold.Body body(String row) {
        var f = Arrays.stream(row.split(" ")).mapToDouble(Double::parseDouble).toArray();
        assertEquals(27, f.length);
        return new Manifold.Body(new Vector3d(f[1], f[2], f[3]), new Vector3d(f[14], f[15], f[16]),
                new Quaterniond(f[10], f[11], f[12], f[13]), new Vector3d(f[4], f[5], f[6]),
                new Vector3d(f[7], f[8], f[9]), f[17], new Matrix3d().set(Arrays.copyOfRange(f, 18, 27)));
    }

    private static ContactSolver survey() throws IOException {
        var quotes = new HashMap<String, ContactMaterial.Resistance>();
        for (String line : Files.readAllLines(FRAMES.resolve("endeavour-materials.txt"))) {
            String[] row = line.split(" ");
            assertNull(quotes.put(row[0],
                    new ContactMaterial.Resistance(Long.parseLong(row[2]), Double.parseDouble(row[3]))));
        }
        var cells = new ArrayList<ContactMaterial.Cell>();
        try (var data = new GZIPInputStream(Files.newInputStream(FRAMES.resolve("slide100.real.frame.gz")));
                var text = new BufferedReader(new InputStreamReader(data, StandardCharsets.UTF_8))) {
            for (String line : text.lines().skip(3).toList()) {
                var row = line.split(" ");
                var quote = quotes.get(row[4].substring(6, row[4].indexOf('}')));
                assertNotNull(quote);
                cells.add(new ContactMaterial.Cell(Integer.parseInt(row[0]), Integer.parseInt(row[1]),
                        Integer.parseInt(row[2]), Integer.parseInt(row[3]), row[4], quote));
            }
        }
        return new ContactSolver(cells);
    }

    @Test
    void separatingCentresCannotReleaseABowThatCanRotateBackIntoContact() throws IOException {
        var poses = Files.readAllLines(FRAMES.resolve("approach30.txt"));
        var a = body(poses.get(0));
        var b = body(poses.get(1));
        var solver = survey();
        a.v.zero();
        b.v.set(b.p).sub(a.p).normalize();
        a.spin.zero();
        b.spin.zero();
        double dt = 1.0 / 60;
        assertTrue(Envelope.release(solver, a, b, 0, dt, 0) > 0);
        // Move the stock bows to a few millimetres of clearance, as at
        // the return in stock75. A positive gap alone is insufficient.
        double gap = Envelope.clearance(solver, a, b);
        b.p.fma(.0026759 - gap, b.v);
        assertTrue(Envelope.clearance(solver, a, b) > 0);
        b.spin.set(0, .5, 0);
        assertTrue(Envelope.release(solver, a, b, 0, dt, 0) <= 0);
        b.spin.zero();
        assertTrue(Envelope.release(solver, a, b, 0, dt, .1) <= 0);
        assertTrue(Envelope.release(solver, a, b, 0, dt, Double.NaN) <= 0);
    }

    @Test
    void rejectingOneProposedFailurePreservesBothHullsAndTheReceiptPrefix() throws IOException {
        var poses = Files.readAllLines(FRAMES.resolve("approach100.txt"));
        var first = body(poses.get(0));
        var second = body(poses.get(1));
        var solver = survey();
        assertNull(solver.step(first, second, 1. / 60, 32, (work, cuts) -> true));
        var stale = new ContactSolver.Cuts[1];
        assertNull(solver.step(first, second, 1. / 60, 32, (work, cuts) -> {
            stale[0] = cuts;
            return false;
        }));
        assertThrows(IllegalStateException.class, () -> stale[0].check((cell, prior, after) -> true));
        var offered = new ArrayList<ContactMaterial.Cell>();
        var retained = new ContactSolver.Cuts[1];
        int prefix = -1;
        for (int step = 0; step < 12; step++) {
            var before = new Vector3d(second.p);
            double energy = first.energy() + second.energy();
            double priorWork = solver.receipts();
            prefix = solver.receiptCount();
            offered.clear();
            var result = solver.step(first, second, 1. / 60, 32, (work, cuts) -> {
                retained[0] = cuts;
                return cuts.check((cell, prior, remaining) -> {
                    assertTrue(prior > remaining && remaining >= 0);
                    if (remaining == 0) offered.add(cell);
                    return offered.size() < 2;
                });
            });
            if (result != null) {
                assertTrue(offered.size() < 2);
                continue;
            }
            assertEquals(2, offered.size());
            assertEquals(prefix, solver.receiptCount());
            assertEquals(priorWork, solver.receipts());
            assertEquals(energy, first.energy() + second.energy());
            assertEquals(before, second.p);
            break;
        }
        assertEquals(2, offered.size());
        assertThrows(IllegalStateException.class, () -> retained[0].check((cell, prior, after) -> true));
        var paid = new double[1];
        var failures = new ArrayList<ContactMaterial.Cell>();
        var accepted = solver.step(first, second, 1. / 60, 32, (work, cuts) ->
                cuts.check((cell, prior, remaining) -> {
                    paid[0] += prior - remaining;
                    if (remaining == 0) failures.add(cell);
                    return true;
                }));
        assertNotNull(accepted);
        assertEquals(offered, failures.subList(0, offered.size()));
        assertEquals(accepted.materialWork(), paid[0]);
        assertEquals(prefix, accepted.firstReceipt());
        assertEquals(accepted.receiptEnd(), prefix + failures.size());
        for (int i = 0; i < failures.size(); i++) assertEquals(failures.get(i), solver.failure(prefix + i));
    }

    @Test
    void twoFullHullsProgressThroughTheBowsAndLoseExactlyTheWorkSpent() throws IOException {
        var poses = Files.readAllLines(FRAMES.resolve("approach100.txt"));
        var first = body(poses.get(0));
        var second = body(poses.get(1));
        var solver = survey();
        assertEquals(2436, solver.grid.left.length);
        assertEquals(2436, solver.grid.right.length);
        var momentum = first.v.mul(first.mass, new Vector3d()).fma(second.mass, second.v);
        double start = first.energy() + second.energy();
        double spent = 0;
        int advances = 0;
        for (int i = 0; i < 12; i++) {
            int before = solver.receiptCount();
            double initial = first.energy() + second.energy();
            double previouslyPaid = solver.receipts();
            var result = solver.step(first, second, 1.0 / 60, 32);
            assertNotNull(result);
            assertTrue(result.spent() >= 0);
            assertEquals(solver.receipts() - previouslyPaid, result.materialWork(), .01);
            assertEquals(before, result.firstReceipt());
            assertEquals(solver.receiptCount(), result.receiptEnd());
            assertEquals(result.spent(), result.materialWork() + solver.debrisEnergy + solver.inelastic, .01);
            spent += result.spent();
            assertEquals(initial - result.spent(), first.energy() + second.energy(), .01);
            if (solver.receiptCount() > before) advances++;
        }
        assertTrue(advances > 1);
        assertTrue(Arrays.stream(solver.grid.left).anyMatch(n -> n.left == 0));
        assertTrue(Arrays.stream(solver.grid.right).anyMatch(n -> n.left == 0));
        assertEquals(spent, solver.receipts(), .01);
        assertEquals(start - spent, first.energy() + second.energy(), .01);
        assertTrue(momentum.fma(-first.mass, first.v).fma(-second.mass, second.v).length() < .001);
        assertTrue(first.v.z > 0 && second.v.z < 100);
        assertTrue(second.p.z - first.p.z > -40);
    }
}
