package dev.voidcraft.engine.live;

import dev.voidcraft.engine.StepResult;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.live.CrashPatchBuilder.Grid;
import dev.voidcraft.engine.record.RecordedStep;
import dev.voidcraft.model.hull.CrashPatch;
import dev.voidcraft.model.hull.ShipId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldVector;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/** Captures a completed solver step or plays the same data back from a lab recording. */
public final class StepRecorder {

    /** Poses and effects use durable ship IDs. Changes retain the solver grid and body number of this recording. */
    public record Frame(long step, Map<ShipId, BodyMotion> poses, List<Change> changes,
            Map<ShipId, CrashPatch.Group> effects, Map<ShipId, ShipId> groupOf) {
        public Frame(long step, Map<ShipId, BodyMotion> poses, List<Change> changes,
                Map<ShipId, CrashPatch.Group> effects) {
            this(step, poses, changes, effects, Map.of());
        }

        public Frame {
            groupOf = Map.copyOf(groupOf);
            poses.values().forEach(Objects::requireNonNull);
            effects.values().forEach(Objects::requireNonNull);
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
        if (!result.unfinished().isEmpty()) {
            throw new IllegalArgumentException("record completed live steps only");
        }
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
        Map<ShipId, ShipId> groupOf = new TreeMap<>();
        int from = 0;
        for (RecordedStep.Group group : source.groups()) {
            ShipId leader = ship(group.id());
            for (BodyId member : group.members()) {
                if (groupOf.put(ship(member), leader) != null) {
                    throw new IllegalArgumentException("body belongs to two contact groups");
                }
            }
            int end = from + group.count();
            var range = source.patches().subList(from, end);
            var report = CrashPatchBuilder.fromPatches(source.step(), range, group.rest(), ships, grids, cause);
            if (effects.put(leader, report) != null) {
                throw new IllegalArgumentException("duplicate contact group");
            }
            from = end;
        }
        List<Change> changes = offset.equals(WorldVector.ZERO) ? source.changes()
                : source.changes().stream().map(change -> shifted(change, offset)).toList();
        return new Frame(source.step(), poses, changes, effects, groupOf);
    }

    private ShipId ship(BodyId id) {
        ShipId ship = ships.get(id);
        if (ship == null) {
            throw new IllegalArgumentException("unknown recording body " + id);
        }
        return ship;
    }

    private static Change shifted(Change change, WorldVector offset) {
        if (change instanceof Change.GroundDamaged dent) {
            return new Change.GroundDamaged(dent.step(), dent.by(), ground(dent.cell(), offset), dent.wear(),
                    dent.depth());
        }
        if (change instanceof Change.GroundLost gone) {
            return new Change.GroundLost(gone.step(), gone.by(), ground(gone.cell(), offset), gone.block(),
                    gone.cause(), gone.answer());
        }
        if (change instanceof Change.OnGround on) {
            return new Change.OnGround(on.step(), on.body(), ground(on.cell(), offset));
        }
        if (change instanceof Change.OffGround off) {
            return new Change.OffGround(off.step(), off.body(), ground(off.cell(), offset));
        }
        return change;
    }

    private static BlockCell ground(BlockCell cell, WorldVector offset) {
        return cell.offset(blocks(offset.x()), blocks(offset.y()), blocks(offset.z()));
    }

    private static int blocks(double offset) {
        if (offset != (int) offset) {
            throw new IllegalArgumentException("ground replay requires a whole-block offset");
        }
        return (int) offset;
    }

    private static BodyMotion shifted(BodyMotion motion, WorldVector offset) {
        return offset.equals(WorldVector.ZERO) ? motion : new BodyMotion(motion.pivot().plus(offset),
                motion.rotation(), motion.velocity(), motion.spin());
    }
}
