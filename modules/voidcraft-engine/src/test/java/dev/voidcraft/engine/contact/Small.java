package dev.voidcraft.engine.contact;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.engine.EngineRegion;
import dev.voidcraft.engine.RegionConfig;
import dev.voidcraft.engine.StepInput;
import dev.voidcraft.engine.StepResult;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyKind;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.BodyStart;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.force.OutsideForce;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.lab.CrashLab;
import dev.voidcraft.engine.lab.CrashRun;
import dev.voidcraft.engine.lab.LabBody;
import dev.voidcraft.engine.lab.LabHull;
import dev.voidcraft.engine.lab.LabTables;
import dev.voidcraft.engine.lab.Meeting;
import dev.voidcraft.engine.lab.Scene;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.engine.rule.BodyPair;
import dev.voidcraft.engine.rule.BreakRule;
import dev.voidcraft.engine.rule.BreakRules;
import dev.voidcraft.engine.rule.PairRule;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/** Small bodies for crashes whose answer can be worked out by hand. Every block weighs 1,000 kg in this table. */
final class Small {

    static final MaterialTable TABLE = LabTables.named(LabTables.TODAY);
    /** 4 MN for each square metre, 4 MJ a block. */
    static final BlockTypeId PLATE = LabTables.block("voidcraft:hull_plating");
    /** 80 MN and 80 MJ: next to it a plate gives and nothing else does. */
    static final BlockTypeId ARMOR = LabTables.block("voidcraft:capital_armor");
    static final WorldVector AHEAD = new WorldVector(0, 0, 1);
    static final BodyId ONE = new BodyId(1);
    static final BodyId TWO = new BodyId(2);
    static final BodyId THREE = new BodyId(3);

    private Small() {
    }

    static LabHull box(BlockTypeId block, int x, int y, int z) {
        return LabHull.box("box", block, x, y, z);
    }

    static BodyMotion at(double x, double y, double z, double speed) {
        return BodyMotion.still(new WorldPoint(x, y, z), Rotation.IDENTITY).moving(AHEAD.scaled(speed));
    }

    /** One hull flies along z and hits another that starts at z = 0. */
    static Scene into(String title, LabHull hull, BodyMotion motion, BodyKind kind, LabHull other, BodyMotion where) {
        return Scene.inSpace(title, TABLE, List.of(LabBody.ship("rammer", hull, motion),
                new LabBody("target", kind, other, where, List.of())),
                List.of(new Meeting("rammer", Optional.of("target"), AHEAD)), 600);
    }

    static CrashRun fault(CrashRun run) {
        assertEquals(List.of(), run.report().faults(), run.report()::text);
        return run;
    }

    static CrashRun clean(Scene scene) {
        return fault(CrashLab.runBothWays(scene));
    }

    static EngineRegion region(GroundSource ground, OutsideForce... outside) {
        return new EngineRegion(RegionConfig.STANDARD, TABLE, ground, List.of(outside));
    }

    static void add(EngineRegion region, BodyId id, BodyKind kind, LabHull hull, BodyMotion motion) {
        region.add(new BodyStart(id, kind, hull.with(TABLE), motion, List.of(), List.of()));
    }

    static StepInput rules(Map<BodyId, BreakRule> bodies) {
        return rules(bodies, Map.of());
    }

    static StepInput rules(Map<BodyId, BreakRule> bodies, Map<BodyPair, PairRule> pairs) {
        return new StepInput(List.of(), new BreakRules(new TreeMap<>(bodies), new TreeMap<>(pairs), Map.of()),
                List.of(), Set.of(), new TreeMap<>());
    }

    static List<StepResult> run(EngineRegion region, StepInput input, int steps) {
        List<StepResult> results = new ArrayList<>();
        for (int step = 0; step < steps; step++) {
            results.add(region.step(input));
        }
        return results;
    }

    /** How many blocks a body lost to contacts. */
    static long lost(List<StepResult> results, BodyId body) {
        return results.stream().flatMap(result -> result.changes().stream())
                .filter(change -> change instanceof Change.CellLost gone && gone.body().equals(body)
                        && gone.cause() != LossCause.TAKEN).count();
    }

    /** The wear of a body's blocks at the end, all of them together, in blocks. */
    static double worn(List<StepResult> results, BodyId body) {
        Map<Object, Double> wear = new HashMap<>();
        for (StepResult result : results) {
            for (Change change : result.changes()) {
                if (change instanceof Change.CellDamaged worn && worn.body().equals(body)) {
                    wear.put(worn.cell(), worn.wear());
                } else if (change instanceof Change.CellLost gone && gone.body().equals(body)) {
                    wear.put(gone.cell(), 0.0);
                }
            }
        }
        return wear.values().stream().mapToDouble(Double::doubleValue).sum();
    }

    static double speed(EngineRegion region, BodyId body) {
        return region.view().body(body).motion().velocity().dot(AHEAD);
    }
}
