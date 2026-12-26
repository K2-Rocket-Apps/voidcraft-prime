package dev.voidcraft.engine.lab;

import dev.voidcraft.engine.EngineRegion;
import dev.voidcraft.engine.StepInput;
import dev.voidcraft.engine.StepResult;
import dev.voidcraft.engine.body.BodyCells;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.BodyStart;
import dev.voidcraft.engine.body.BodyView;
import dev.voidcraft.engine.contact.Joint;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.force.ForceFrame;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.engine.material.Place;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.Predicate;

/**
 * What ships do for hours and what no crash is: they stand, lie, carry another one, are towed, dock and land, and lie
 * there as a wreck. None of it may snap a ship. The run is not recorded and not judged, so it may be long.
 *
 * @param scene  the ships and what they are on
 * @param joints what ties them together
 * @param pull   newtons that push the first ship all the time
 */
public record AtRest(Scene scene, List<Joint> joints, WorldVector pull) {

    /** The smaller part of a ship that snaps weighs at least so much of what she weighed when she was whole. */
    private static final double PART = 0.25;
    /** The strongest tractor beam there is, in newtons. */
    private static final double BEAM = 240e6;
    private static final int LINE = 20;

    /** What a ship does that is no crash. */
    public enum Way {
        STANDS,
        ON_LEGS_AT_HER_ENDS,
        ON_HER_SIDE,
        CARRIES_ANOTHER,
        LANDS,
        DOCKS,
        TOWED,
        WRECK,
        WRECK_ON_LEGS_AT_HER_ENDS;

        @Override
        public String toString() {
            return name().toLowerCase(Locale.ROOT).replace('_', ' ');
        }
    }

    /**
     * How a run went.
     *
     * @param lost   how many blocks broke off all ships together
     * @param broken a line for every part of a quarter of a ship or more that came off
     */
    public record Stay(String title, long steps, int lost, List<String> broken) {

        public Stay {
            broken = List.copyOf(broken);
        }

        @Override
        public String toString() {
            return String.format(Locale.ROOT, "%s, %.0f s: %d blocks lost, snapped %s", title, steps / 60.0, lost,
                    broken.isEmpty() ? "never" : broken);
        }
    }

    public AtRest {
        joints = List.copyOf(joints);
    }

    /**
     * One ship on hard rock, or in space where she docks at 2 m/s and where she is towed.
     *
     * @param drone what she carries when her back has no place for one of her kind
     * @param boat  what carries her when it has no place for that either
     */
    public static AtRest of(Way way, LabHull she, LabHull drone, LabHull boat, MaterialTable table) {
        return switch (way) {
            case STANDS -> down(she, way, keel(she, table, 0.1), Rotation.IDENTITY, 0.0, table);
            case ON_LEGS_AT_HER_ENDS -> down(she, way, LabFeet.atHerEnds(she, table), Rotation.IDENTITY, 0.0, table);
            case ON_HER_SIDE -> down(she, way, LabFeet.none(she), Turn.about(0, 0, 1, 90), 0.0, table);
            case LANDS -> down(she, way, keel(she, table, 2.0), Rotation.IDENTITY, 2.0, table);
            case WRECK -> down(she, way, keel(wreck(she, table), table, 0.1), Rotation.IDENTITY, 0.0, table);
            case WRECK_ON_LEGS_AT_HER_ENDS -> down(she, way, LabFeet.atHerEnds(wreck(she, table), table),
                    Rotation.IDENTITY, 0.0, table);
            case CARRIES_ANOTHER -> {
                Stack stack = Stack.with(she, List.of(she, drone), boat, table, 0.1);
                yield new AtRest(Landing.stack(stack.lowest().hull().name() + " carries " + stack.upper().name(),
                        stack.lowest(), List.of(stack.upper()), List.of(stack.seat()), 0.0, LabGround.rock(table),
                        table, 0), List.of(), WorldVector.ZERO);
            }
            case DOCKS -> new AtRest(Approach.noseToNose(she, she, 2.0, table), List.of(), WorldVector.ZERO);
            case TOWED -> towed(she, table);
        };
    }

    private static LabFeet keel(LabHull hull, MaterialTable table, double speed) {
        return LabFeet.standing(hull, table, speed, 0.0).orElseGet(() -> LabFeet.none(hull));
    }

    private static AtRest down(LabHull she, Way way, LabFeet ship, Rotation turn, double speed, MaterialTable table) {
        String title = she.name() + " " + way + (ship.feet().isEmpty() ? "" : " on lab feet");
        return new AtRest(Landing.one(title, ship, turn, speed, LabGround.rock(table), table, 0), List.of(),
                WorldVector.ZERO);
    }

    /**
     * She lies behind another of her kind, and a line goes from its stern to her bow. It is pulled away sideways all
     * the time, so she swings round behind it. The pull is as much as the strongest beam does, or 0.25 m/s each second.
     */
    private static AtRest towed(LabHull she, MaterialTable table) {
        double kilograms = weight(she, table, cell -> true);
        BlockCell stern = she.cell(0);
        BlockCell bow = she.cell(0);
        for (int index = 0; index < she.count(); index++) {
            stern = she.cell(index).z() < stern.z() ? she.cell(index) : stern;
            bow = she.cell(index).z() > bow.z() ? she.cell(index) : bow;
        }
        BodyMotion ahead = BodyMotion.still(new WorldPoint(0, 0, bow.z() - stern.z() + 1 + LINE), Rotation.IDENTITY);
        List<LabBody> two = List.of(LabBody.ship("the tug", she, ahead), LabBody.ship("she", she,
                BodyMotion.still(WorldPoint.ORIGIN, Rotation.IDENTITY)));
        Joint line = Joint.tow(end(1, stern, stern.z()), end(2, bow, bow.z() + 1), LINE, BEAM);
        double pull = Math.min(BEAM, 0.25 * 2 * kilograms);
        return new AtRest(Scene.inSpace(she.name() + " is towed", table, two, List.of(), 0), List.of(line),
                new WorldVector(pull, 0, 0));
    }

    private static Joint.Anchor end(long body, BlockCell cell, double z) {
        return new Joint.Anchor(new BodyId(body), cell, new ModelPoint(cell.x() + 0.5, cell.y() + 0.5, z));
    }

    /** The heaviest part of a ship two seconds after another of her kind flew into her side at 60 m/s. */
    public static LabHull wreck(LabHull she, MaterialTable table) {
        Scene scene = Approach.broadside(she, she, 60.0, table);
        EngineRegion region = region(scene);
        SortedMap<BodyId, Set<BlockCell>> parts = new TreeMap<>(Map.of(new BodyId(2), new HashSet<>()));
        for (int index = 0; index < she.count(); index++) {
            parts.get(new BodyId(2)).add(she.cell(index));
        }
        for (int step = 0; step < 120; step++) {
            for (Change change : region.step(StepInput.NONE).changes()) {
                if (change instanceof Change.CellLost gone && parts.containsKey(gone.body())) {
                    parts.get(gone.body()).remove(gone.cell());
                } else if (change instanceof Change.Debris gone && parts.containsKey(gone.parent())) {
                    parts.get(gone.parent()).removeAll(new HashSet<>(gone.cells().cells()));
                } else if (change instanceof Change.Split split && parts.containsKey(split.parent())) {
                    Set<BlockCell> off = new HashSet<>(split.cells().cells());
                    parts.get(split.parent()).removeAll(off);
                    parts.put(split.child(), off);
                }
            }
        }
        Set<BlockCell> heaviest = Set.of();
        for (Set<BlockCell> part : parts.values()) {
            heaviest = weight(she, table, part::contains) > weight(she, table, heaviest::contains) ? part : heaviest;
        }
        LabHull.Builder left = LabHull.builder("the wreck of " + she.name());
        for (int index = 0; index < she.count(); index++) {
            BlockCell cell = she.cell(index);
            if (heaviest.contains(cell)) {
                left.put(cell.x(), cell.y(), cell.z(), she.block(index));
            }
        }
        return left.build();
    }

    /** What some cells of a hull weigh together, in kilograms. */
    private static double weight(LabHull hull, MaterialTable table, Predicate<BlockCell> cells) {
        double sum = 0.0;
        for (int index = 0; index < hull.count(); index++) {
            sum += cells.test(hull.cell(index)) ? table.row(table.number(hull.block(index), Place.HULL)).kilograms()
                    : 0.0;
        }
        return sum;
    }

    private static EngineRegion region(Scene scene) {
        EngineRegion region = new EngineRegion(scene.config(), scene.table(), scene.ground(), scene.outside());
        Map<LabHull, BodyCells> known = new HashMap<>();
        long next = 1;
        for (LabBody body : scene.bodies()) {
            region.add(new BodyStart(new BodyId(next++), body.kind(), known.computeIfAbsent(body.hull(),
                    hull -> hull.with(scene.table())), body.motion(), List.of(), body.struts()));
        }
        return region;
    }

    /** Leaves them for so many steps. */
    public Stay stay(int steps) {
        EngineRegion region = region(scene);
        // What the ship that a body was a part of weighed at first.
        Map<BodyId, Double> whole = new HashMap<>();
        region.view().bodies().forEach((id, body) -> whole.put(id, body.mass().kilograms()));
        List<String> broken = new ArrayList<>();
        int lost = 0;
        for (int step = 1; step <= steps; step++) {
            StepInput input = pull.equals(WorldVector.ZERO) ? StepInput.NONE
                    : StepInput.of(ForceFrame.of(new BodyId(1), step, pull));
            StepResult result = region.step(input.with(joints));
            for (Change change : result.changes()) {
                if (change instanceof Change.CellLost) {
                    lost++;
                } else if (change instanceof Change.Split split) {
                    whole.put(split.child(), whole.get(split.parent()));
                    double share = Math.min(share(result, whole, split.child()), share(result, whole,
                            split.parent()));
                    if (share >= PART) {
                        broken.add(String.format(Locale.ROOT, "in step %d, %.0f%% of %s", step, 100 * share,
                                split.parent()));
                    }
                }
            }
        }
        return new Stay(scene.title(), steps, lost, broken);
    }

    private static double share(StepResult result, Map<BodyId, Double> whole, BodyId id) {
        BodyView body = result.view().bodies().get(id);
        return body == null ? 0.0 : body.mass().kilograms() / whole.get(id);
    }
}
