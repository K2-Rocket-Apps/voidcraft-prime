package dev.voidcraft.engine.live;

import dev.voidcraft.engine.StepResult;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.live.CrashPatchBuilder.Grid;
import dev.voidcraft.engine.record.RecordedStep;
import dev.voidcraft.model.hull.CrashPatch;
import dev.voidcraft.model.hull.ShipId;
import dev.voidcraft.model.space.WorldVector;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Captures a completed solver step or plays the same data back from a lab recording. */
public final class StepRecorder {

    /** Poses and effects use durable ship IDs. Changes retain the solver grid and body number of this recording. */
    public record Frame(long step, Map<ShipId, BodyMotion> poses, List<Change> changes,
            Map<ShipId, CrashPatch.Group> effects) {
        public Frame {
            poses = Collections.unmodifiableSortedMap(new TreeMap<>(poses));
            changes = List.copyOf(changes);
            effects = Collections.unmodifiableSortedMap(new TreeMap<>(effects));
        }
    }

    private final Map<BodyId, ShipId> ships;
    private final Map<BodyId, Grid> grids;
    private final byte cause;

    public StepRecorder(Map<BodyId, ShipId> ships, Map<BodyId, Grid> grids, byte cause) {
        this.ships = Map.copyOf(ships);
        this.grids = Map.copyOf(grids);
        this.cause = cause;
        if (new HashSet<>(ships.values()).size() != ships.size() || !grids.keySet().containsAll(ships.keySet())) {
            throw new IllegalArgumentException("ambiguous ship or missing grid");
        }
    }

    public Frame capture(StepResult result) {
        return replay(RecordedStep.of(result), WorldVector.ZERO);
    }

    /** Translate the whole scene. Ship cells, velocities, normal vectors and simulation time are unchanged. */
    public Frame replay(RecordedStep source, WorldVector offset) {
        Map<ShipId, BodyMotion> poses = new TreeMap<>();
        source.poses().forEach((body, motion) -> poses.put(ship(body), shifted(motion, offset)));
        if (source.changes().stream().anyMatch(change -> change.step() != source.step())) {
            throw new IllegalArgumentException("change belongs to another step");
        }
        if (source.groups().isEmpty() && !source.patches().isEmpty()) {
            throw new IllegalArgumentException("legacy recording lacks contact groups and surface cells");
        }
        Map<ShipId, CrashPatch.Group> effects = new TreeMap<>();
        int from = 0;
        for (RecordedStep.Group group : source.groups()) {
            int end = from + group.count();
            var range = source.patches().subList(from, end);
            var report = CrashPatchBuilder.fromPatches(source.step(), range, group.rest(), ships, grids, cause);
            if (effects.put(ship(group.id()), report) != null) {
                throw new IllegalArgumentException("duplicate contact group");
            }
            from = end;
        }
        return new Frame(source.step(), poses, source.changes(), effects);
    }

    private ShipId ship(BodyId id) {
        ShipId ship = ships.get(id);
        if (ship == null) {
            throw new IllegalArgumentException("unknown recording body " + id);
        }
        return ship;
    }

    private static BodyMotion shifted(BodyMotion motion, WorldVector offset) {
        return offset.equals(WorldVector.ZERO) ? motion : new BodyMotion(motion.pivot().plus(offset),
                motion.rotation(), motion.velocity(), motion.spin());
    }
}
