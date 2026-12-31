package dev.voidcraft.engine.record;

import dev.voidcraft.engine.EngineRegion;
import dev.voidcraft.engine.StepResult;
import dev.voidcraft.engine.material.MaterialTable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A crash from its first step to its last: the bodies as they were, the material table by name and version, and every
 * step after that. The same recording is for playing a crash back, for showing two side by side, and for reporting one.
 */
public final class CrashRecording {

    private final String title;
    private final String tableName;
    private final int tableVersion;
    private final List<RecordedRow> rows;
    private final List<RecordedBody> bodies;
    private final List<RecordedStep> steps;

    /**
     * @param rows what each material number stands for, number 1 first
     */
    public CrashRecording(String title, String tableName, int tableVersion, List<RecordedRow> rows,
            List<RecordedBody> bodies, List<RecordedStep> steps) {
        this.title = Objects.requireNonNull(title, "title");
        this.tableName = Objects.requireNonNull(tableName, "tableName");
        this.tableVersion = tableVersion;
        this.rows = List.copyOf(rows);
        this.bodies = List.copyOf(bodies);
        this.steps = List.copyOf(steps);
    }

    public String title() {
        return title;
    }

    public String tableName() {
        return tableName;
    }

    public int tableVersion() {
        return tableVersion;
    }

    public List<RecordedRow> rows() {
        return rows;
    }

    public List<RecordedBody> bodies() {
        return bodies;
    }

    public List<RecordedStep> steps() {
        return steps;
    }

    /** Whether the table a recording is played with is the one it was made with. */
    public boolean madeWith(MaterialTable table) {
        return table.name().equals(tableName) && table.version() == tableVersion;
    }

    /** Records a region while somebody steps it. */
    public static final class Recorder {

        private final String title;
        private final MaterialTable table;
        private final Map<String, RecordedBody> bodies = new LinkedHashMap<>();
        private final List<RecordedStep> steps = new ArrayList<>();

        public Recorder(String title, EngineRegion region) {
            this.title = title;
            this.table = region.table();
        }

        /** Tells the recorder of a body that is there from the start. */
        public Recorder body(RecordedBody body) {
            if (bodies.putIfAbsent(body.name(), body) != null) {
                throw new IllegalArgumentException("two bodies are called " + body.name());
            }
            return this;
        }

        public void step(StepResult result) {
            steps.add(RecordedStep.of(result));
        }

        public CrashRecording finish() {
            List<RecordedRow> rows = table.rows().stream().map(row -> new RecordedRow(row.block(), row.place()))
                    .toList();
            return new CrashRecording(title, table.name(), table.version(), rows, List.copyOf(bodies.values()),
                    steps);
        }
    }
}
