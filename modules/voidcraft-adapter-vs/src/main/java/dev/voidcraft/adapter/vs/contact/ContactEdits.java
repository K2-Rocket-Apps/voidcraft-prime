package dev.voidcraft.adapter.vs.contact;

/**
 * One isolated survey, one physics producer and one server consumer.
 * The server sees only immutable cell identities, never the solver's
 * mutable trial or its growing receipt list. A stopped producer cannot
 * cancel paid edits. This in-memory handoff does not replace the journal.
 */
final class ContactEdits {
    private final ContactSolver source;
    private final ContactMaterial.Cell[] cells;
    private final long[] steps;
    private long previousStep = Long.MIN_VALUE;
    private volatile int issued;
    private volatile int applied;
    private volatile boolean sealed;

    ContactEdits(ContactSolver source) {
        if (source.receiptCount() != 0) throw new IllegalStateException("late binding");
        this.source = source;
        cells = new ContactMaterial.Cell[source.all.size()];
        steps = new long[cells.length];
    }

    // Physics thread only, after the corresponding reaction is accepted.
    void publish(long step, StepResult result) {
        int start = issued;
        int end = result.receiptEnd();
        if (sealed || step <= previousStep || start != result.firstReceipt() || end < start || end > cells.length
                || end != source.receiptCount()) throw new IllegalStateException("invalid receipt range");
        for (int i = start; i < end; i++) {
            cells[i] = source.failure(i);
            steps[i] = step;
        }
        previousStep = step;
        issued = end;
    }

    void seal() {
        sealed = true;
    }

    int issued() {
        return issued;
    }

    int applied() {
        return applied;
    }

    boolean drained() {
        return sealed && applied == issued;
    }

    ContactMaterial.Cell cell(int index) {
        if (index < 0 || index >= issued) throw new IllegalStateException("unpublished cell");
        return cells[index];
    }

    long step(int index) {
        if (index < 0 || index >= issued) throw new IllegalStateException("unpublished step");
        return steps[index];
    }

    // Server thread only, after revalidation, mutation and readback.
    void confirm(int index, ContactMaterial.Cell expected) {
        if (index != applied || cell(index) != expected) throw new IllegalStateException("invalid confirmation");
        applied = index + 1;
    }
}
