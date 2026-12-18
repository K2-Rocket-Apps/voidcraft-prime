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
        int advances = 0;
        for (int i = 0; i < 12; i++) {
            var result = solver.step(a, b, 1. / 60, 32);
            if (result == null || edits.issued() != result.firstReceipt()) throw new AssertionError();
            if (result.firstReceipt() == result.receiptEnd()) continue;
            advances++;
            int before = edits.issued();
            reject(() -> edits.cell(before));
            edits.publish(result);
            reject(() -> edits.publish(result));
            if (edits.issued() != result.receiptEnd()) throw new AssertionError();
        }
        if (advances < 2 || edits.issued() < 3) throw new AssertionError();
        reject(() -> edits.confirm(1, edits.cell(1)));
        reject(() -> edits.confirm(0, edits.cell(1)));
        edits.confirm(0, edits.cell(0));
        edits.seal();
        if (edits.drained()) throw new AssertionError("interrupted prefix");
        reject(() -> edits.confirm(0, edits.cell(0)));
        reject(() -> edits.publish(new StepResult(0, 0, 0, edits.issued(), edits.issued())));
        for (int i = 1; i < solver.receiptCount(); i++) {
            if (edits.drained() || edits.applied() != i || edits.cell(i) != solver.failure(i))
                throw new AssertionError("lost sealed receipt " + i);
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
