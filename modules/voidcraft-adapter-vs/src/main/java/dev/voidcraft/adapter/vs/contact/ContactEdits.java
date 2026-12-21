package dev.voidcraft.adapter.vs.contact;

/**
 * One isolated survey, one physics producer and one server consumer.
 * The server sees only immutable cell identities, never the solver's
 * mutable trial or its growing receipt list. A stopped producer cannot
 * cancel paid edits. This in-memory handoff does not replace the journal.
 */
final class ContactEdits {
    private final ContactSolver source;
    // A multi-million-cell terrain survey generally fails only a small fraction
    // of its volume. Keep a stable directory and materialize receipt pages on
    // first use. The volatile issued count publishes both page and contents.
    private static final int PAGE = 256;

    private static final class Receipts {
        final ContactMaterial.Cell[] cells = new ContactMaterial.Cell[PAGE];
        final long[] steps = new long[PAGE];
    }

    private final Receipts[] pages;
    private long previousStep = Long.MIN_VALUE;
    private volatile int issued;
    private volatile int applied;
    private volatile boolean sealed;

    private final ReceiptOrder priority;
    private int visible;

    ContactEdits(ContactSolver source) {
        this(source, false);
    }

    static ContactEdits terrain(ContactSolver source) {
        return new ContactEdits(source, true);
    }

    private ContactEdits(ContactSolver source, boolean terrain) {
        if (source.receiptCount() != 0) throw new IllegalStateException("late binding");
        this.source = source;
        priority = terrain ? new ReceiptOrder((x, y, z) -> source.terrainReceipt(x, y, z, visible)) : null;
        pages = new Receipts[1 + (source.all.size() - 1) / PAGE];
    }

    // Physics thread diagnostic. No allocation on the first empty step.
    long reserved() {
        long count = 0;
        for (var page : pages) {
            if (page == null) break;
            count += PAGE;
        }
        return count;
    }

    // Physics thread only, after the corresponding reaction is accepted.
    private boolean committing;

    // One physics producer. Check the publication slot before calling the host.
    // The solver may revise a proposal, but only its final proposal can submit.
    // The server must never receive cuts for a reaction the host refused.
    StepResult commit(long step, Manifold.Body a, Manifold.Body b, double dt, int budget,
            ContactSolver.Decision review, java.util.function.DoublePredicate submit) {
        requireAvailable(step);
        committing = true;
        try {
            var result = source.step(a, b, dt, budget, review, submit);
            if (result != null) append(step, result);
            return result;
        } finally {
            committing = false;
        }
    }

    void requireAvailable(long step) {
        if (committing || sealed || step <= previousStep || source.receiptCount() != issued)
            throw new IllegalStateException("unavailable contact interval");
    }

    void publish(long step, StepResult result) {
        if (committing) throw new IllegalStateException("nested publication");
        append(step, result);
    }

    private void append(long step, StepResult result) {
        int start = issued;
        int end = result.receiptEnd();
        if (sealed || step <= previousStep || start != result.firstReceipt() || end < start || end > source.all.size()
                || end != source.receiptCount()) throw new IllegalStateException("invalid receipt range");
        for (int i = start; i < end; i++) {
            int index = i / PAGE;
            var page = pages[index];
            if (page == null) pages[index] = page = new Receipts();
            page.cells[i % PAGE] = source.failure(i);
            page.steps[i % PAGE] = step;
        }
        previousStep = step;
        issued = end;
    }

    void seal() {
        if (committing) throw new IllegalStateException("cannot stop during contact submission");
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
        return pages[index / PAGE].cells[index % PAGE];
    }

    long step(int index) {
        if (index < 0 || index >= issued) throw new IllegalStateException("unpublished step");
        return pages[index / PAGE].steps[index % PAGE];
    }

    // Limit lookups to the publication paired with this crew pose. A newer
    // physics step may have appended another batch while the server was busy.
    ReceiptOrder begin(int end) {
        if (priority == null || end < visible || end > issued) throw new IllegalStateException("invalid batch");
        priority.begin(end);
        visible = end;
        return priority;
    }

    // Server thread only, after revalidation, mutation and readback.
    void confirm(int index, ContactMaterial.Cell expected) {
        if (index != (priority == null ? applied : priority.next()) || cell(index) != expected)
            throw new IllegalStateException("invalid confirmation");
        if (priority != null) priority.confirm(index);
        applied++;
    }
}
