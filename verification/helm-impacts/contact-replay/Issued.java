package dev.voidcraft.adapter.vs.contact;

import java.nio.file.Files;
import java.nio.file.Path;

/** Keep every published cut when a moving host stops updating the pose. */
final class Issued {
    public static void main(String[] args) throws Exception {
        var poses = Files.readAllLines(Path.of("approach100.txt"));
        var a = Replay.body(poses.get(0));
        var b = Replay.body(poses.get(1));
        var solver = new ContactSolver(Severity.survey());
        var edits = new ContactEdits(solver);
        var ground = ContactEdits.terrain(solver);
        if (edits.reserved() != 0) throw new AssertionError("reserved one receipt per surveyed block");
        var clocks = new java.util.ArrayList<Long>();
        int advances = 0;
        for (int i = 0; i < 12; i++) {
            var result = solver.step(a, b, 1. / 60, 32);
            if (result == null || edits.issued() != result.firstReceipt()) throw new AssertionError();
            if (result.firstReceipt() == result.receiptEnd()) continue;
            advances++;
            int before = edits.issued();
            reject(() -> edits.cell(before));
            long step = 30L + 6 * i;
            if (advances > 1) reject(() -> edits.publish(clocks.get(before - 1), result));
            edits.publish(step, result);
            ground.publish(step, result);
            reject(() -> edits.publish(step + 1, result));
            while (clocks.size() < result.receiptEnd()) clocks.add(step);
            if (edits.issued() != result.receiptEnd()) throw new AssertionError();
        }
        if (edits.issued() <= 256 || edits.reserved() < edits.issued()
                || edits.reserved() - edits.issued() >= 256)
            throw new AssertionError("receipt page accounting " + edits.issued() + " / " + edits.reserved());
        if (advances < 2 || edits.issued() < 3) throw new AssertionError();
        reject(() -> edits.confirm(1, edits.cell(1)));
        reject(() -> edits.confirm(0, edits.cell(1)));
        // Use the terrain directory for the second body. The selected pilot
        // cell must be inside this publication and confirmed only once.
        int far = ground.issued() - 1;
        while (far > 0 && ground.cell(far).side() != 1) far--;
        if (far <= 0) throw new AssertionError("empty target");
        var rock = ground.cell(far);
        reject(() -> ground.begin(ground.issued()+1));
        reject(() -> edits.begin(edits.issued()));
        var order = ground.begin(far);
        order.project(rock.x()+.5, rock.y(), rock.z()+.5, 0, 0, 0, .34, 1.8);
        if (order.next() == far) throw new AssertionError("future receipt");
        ground.begin(ground.issued());
        order.project(rock.x()+.5, rock.y(), rock.z()+.5, 0, 0, 0, .34, 1.8);
        int first = order.next();
        if (first <= 0) throw new AssertionError("no priority");
        reject(() -> ground.confirm(first, ground.cell(0)));
        ground.confirm(first, ground.cell(first));
        if (!order.done(first) || ground.applied()!=1) throw new AssertionError("authority");
        reject(() -> ground.confirm(first, ground.cell(first)));
        ground.seal();
        ground.begin(ground.issued());
        while (order.next() >= 0) ground.confirm(order.next(), ground.cell(order.next()));
        if (!ground.drained() || ground.applied()!=ground.issued()) throw new AssertionError("stranded receipt");
        edits.confirm(0, edits.cell(0));
        edits.seal();
        if (edits.drained()) throw new AssertionError("interrupted prefix");
        reject(() -> edits.confirm(0, edits.cell(0)));
        reject(() -> edits.publish(200, new StepResult(0, 0, 0, edits.issued(), edits.issued())));
        for (int i = 1; i < solver.receiptCount(); i++) {
            if (edits.drained() || edits.applied() != i || edits.cell(i) != solver.failure(i))
                throw new AssertionError("lost sealed receipt " + i);
            if (edits.step(i) != clocks.get(i)) throw new AssertionError("lost failure time");
            edits.confirm(i, edits.cell(i));
        }
        if (!edits.drained()) throw new AssertionError("unconfirmed tail");
        System.out.println("sealed at one confirmed, retained " + edits.applied() + " edits");
    }

    private static void reject(Runnable work) {
        try {
            work.run();
        } catch (IllegalStateException expected) {
            return;
        }
        throw new AssertionError("accepted invalid receipt");
    }
}
