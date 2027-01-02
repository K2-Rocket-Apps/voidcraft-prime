package dev.voidcraft.engine.lab;

import dev.voidcraft.engine.RegionConfig;
import dev.voidcraft.engine.RegionView;
import dev.voidcraft.engine.StepResult;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.BodyStart;
import dev.voidcraft.engine.body.BodyView;
import dev.voidcraft.engine.body.CellDepth;
import dev.voidcraft.engine.body.CellMask;
import dev.voidcraft.engine.body.ContactSpeedChange;
import dev.voidcraft.engine.body.EngineBody;
import dev.voidcraft.engine.body.HeldReason;
import dev.voidcraft.engine.body.OutsideTotal;
import dev.voidcraft.engine.contact.ContactGroup;
import dev.voidcraft.engine.contact.ContactId;
import dev.voidcraft.engine.contact.EnergyLine;
import dev.voidcraft.engine.contact.LossCause;
import dev.voidcraft.engine.contact.MarkedOverlap;
import dev.voidcraft.engine.contact.PatchSum;
import dev.voidcraft.engine.contact.StepLedger;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.ground.GroundWork;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * A run no engine made: the test says where the two boxes are, how fast they are and what breaks. It is how the judge
 * itself is tested. Box "a" flies along +z into box "b"; both are 5 x 5 x 5 blocks of hull plating.
 */
final class HandMadeRun {

    static final MaterialTable TABLE = LabTables.named(LabTables.TODAY);
    static final BlockTypeId PLATE = LabTables.block("voidcraft:hull_plating");
    static final BodyId A = new BodyId(1);
    static final BodyId B = new BodyId(2);
    /** What breaks off the back of box "a". */
    static final BodyId BACK = new BodyId(3);
    private static final WorldVector AHEAD = new WorldVector(0, 0, 1);

    final CrashJudge judge;
    private final SortedMap<BodyId, EngineBody> bodies = new TreeMap<>();
    private final List<Change> changes = new ArrayList<>();
    private final Map<EnergyLine, Double> spent = new EnumMap<>(EnergyLine.class);
    private final List<MarkedOverlap> marked = new ArrayList<>();
    private final Map<BodyId, List<OutsideTotal>> outside = new HashMap<>();
    private final Set<BodyId> waiting = new HashSet<>();
    private WorldVector away = WorldVector.ZERO;
    /** Whether the two push or pull on each other in this step. */
    private boolean joined;
    private boolean hitRock;
    private boolean otherPush;
    private long step;

    /** Half a block apart, "a" at this speed. */
    HandMadeRun(double speed) {
        this(Scene.inSpace("by hand", TABLE, List.of(
                LabBody.ship("a", LabHull.box("a", PLATE, 5, 5, 5), at(-5.5, speed)),
                LabBody.ship("b", LabHull.box("b", PLATE, 5, 5, 5), at(0, 0))),
                List.of(new Meeting("a", Optional.of("b"), AHEAD)), 100));
    }

    /** The third ship has cut in ahead of the second. Only the first and third have met. */
    static HandMadeRun cutIn() {
        LabHull box = LabHull.box("box", PLATE, 5, 5, 5);
        HandMadeRun run = new HandMadeRun(Scene.inSpace("cut in", TABLE, List.of(
                LabBody.ship("a", box, at(-11, 60)), LabBody.ship("b", box, at(0, 0)),
                LabBody.ship("c", box, at(-6, 0))), List.of(
                new Meeting("a", Optional.of("b"), AHEAD),
                new Meeting("b", Optional.of("c"), AHEAD.scaled(-1))), 100));
        BlockCell cell = new BlockCell(1, 2, 4);
        run.bodies.get(A).remove(cell);
        ContactId hit = new ContactId(A, Optional.of(new BodyId(3)), 1);
        return run.change(new Change.CellLost(1, A, cell, PLATE, LossCause.CRUSHED, Optional.of(hit),
                Optional.empty())).step();
    }

    /** Box "a" alone, half a block over flat rock, falling at this speed. */
    static HandMadeRun overRock(double speed) {
        LabGround rock = LabGround.rock(TABLE);
        LabBody a = LabBody.ship("a", LabHull.box("a", PLATE, 5, 5, 5), over(0.5, 0, -speed));
        return new HandMadeRun(new Scene("by hand", TABLE, RegionConfig.STANDARD, List.of(a),
                List.of(new Meeting("a", Optional.empty(), new WorldVector(0, -1, 0))), rock, rock.top(), List.of(),
                100));
    }

    private HandMadeRun(Scene scene) {
        judge = new CrashJudge(scene);
        long id = 1;
        for (LabBody body : scene.bodies()) {
            BodyStart start = BodyStart.hull(new BodyId(id++), body.hull().with(TABLE), body.motion());
            bodies.put(start.id(), new EngineBody(start, TABLE));
        }
    }

    /** The box turned by so much about x, with its lowest edge this far over the rock and its middle rising. */
    private static BodyMotion over(double lowest, double degrees, double rising) {
        Rotation turn = Turn.about(1, 0, 0, degrees);
        double angle = Math.toRadians(degrees);
        double middle = lowest + 2.5 * (Math.cos(angle) + Math.sin(angle));
        WorldVector arm = turn.rotate(new ModelVector(2.5, 2.5, 2.5));
        return new BodyMotion(new WorldPoint(0, middle, 0).plus(arm.scaled(-1)), turn, new WorldVector(0, rising, 0),
                WorldVector.ZERO);
    }

    /** A brief impact between two samples leaves the box clear at both ends of the step. */
    HandMadeRun hitRock(double lowest, double rising) {
        hitRock = true;
        try {
            return rock(lowest, 0, rising);
        } finally {
            hitRock = false;
        }
    }

    /** Puts box "a" over the rock. The speed it lost has gone into heat and into the ground. */
    HandMadeRun rock(double lowest, double degrees, double rising) {
        EngineBody a = bodies.get(A);
        double before = a.energy();
        WorldVector momentum = a.momentum();
        a.motion(over(lowest, degrees, rising));
        away = away.plus(momentum.minus(a.momentum()));
        return spend(EnergyLine.HEAT, before - a.energy()).step();
    }

    private static BodyMotion at(double z, double speed) {
        return BodyMotion.still(new WorldPoint(0, 0, z), Rotation.IDENTITY).moving(AHEAD.scaled(speed));
    }

    HandMadeRun move(BodyId id, double z, double speed) {
        bodies.get(id).motion(at(z, speed));
        return this;
    }

    HandMadeRun change(Change change) {
        changes.add(change);
        return this;
    }

    HandMadeRun loseCell(BlockCell cell, LossCause cause) {
        bodies.get(A).remove(cell);
        return change(new Change.CellLost(step + 1, A, cell, PLATE, cause, Optional.empty(), Optional.empty()));
    }

    /** Breaks a whole layer of 25 blocks across the line of flight, and says so. */
    HandMadeRun breakLayer(BodyId id, int z) {
        for (int y = 0; y < 5; y++) {
            for (int x = 0; x < 5; x++) {
                BlockCell cell = new BlockCell(x, y, z);
                bodies.get(id).remove(cell);
                change(new Change.CellLost(step + 1, id, cell, PLATE, LossCause.CRUSHED,
                        Optional.of(new ContactId(A, Optional.of(B), 1)), Optional.empty()));
            }
        }
        return this;
    }

    /** A row of 5 blocks across the line of flight comes loose and flies off as debris, and she says so. */
    HandMadeRun chipOff(BodyId id, int y, int z, double speed) {
        List<BlockCell> cells = new ArrayList<>();
        for (int x = 0; x < 5; x++) {
            BlockCell cell = new BlockCell(x, y, z);
            bodies.get(id).remove(cell);
            cells.add(cell);
        }
        return change(new Change.Debris(step + 1, id, Optional.of(A.equals(id) ? B : A), CellMask.of(cells),
                AHEAD.scaled(speed), WorldVector.ZERO)).throwOff(5_000, speed);
    }

    /** Pushes in a whole layer by some quarters of a block, and says so. */
    HandMadeRun pushIn(BodyId id, int z, CellDepth depth) {
        for (int y = 0; y < 5; y++) {
            for (int x = 0; x < 5; x++) {
                dent(id, new BlockCell(x, y, z), depth);
            }
        }
        return this;
    }

    /** Pushes one block of box "a" in, and says so. */
    HandMadeRun dent(BlockCell cell, CellDepth depth) {
        return dent(A, cell, depth);
    }

    private HandMadeRun dent(BodyId id, BlockCell cell, CellDepth depth) {
        bodies.get(id).damage(cell, depth.blocks(), depth);
        return change(new Change.CellDamaged(step + 1, id, cell, depth.blocks(), depth));
    }

    HandMadeRun unmark() {
        marked.clear();
        return this;
    }

    HandMadeRun mark(BodyId id, int z, Optional<BodyId> other) {
        for (int y = 0; y < 5; y++) {
            for (int x = 0; x < 5; x++) {
                marked.add(new MarkedOverlap(id, new BlockCell(x, y, z), other, 1));
            }
        }
        return this;
    }

    HandMadeRun spend(EnergyLine line, double joules) {
        spent.merge(line, joules, Double::sum);
        return this;
    }

    /** What broken blocks took along at this speed. */
    HandMadeRun throwOff(double kilograms, double speed) {
        away = away.plus(AHEAD.scaled(kilograms * speed));
        return spend(EnergyLine.DEBRIS, 0.5 * kilograms * speed * speed);
    }

    /** An outside force gave this body so much along the line of flight in its last step. */
    HandMadeRun pushed(BodyId id, double newtonSeconds, double joules) {
        outside.put(id, List.of(new OutsideTotal("wind", AHEAD.scaled(newtonSeconds), WorldVector.ZERO, joules)));
        return this;
    }

    /** From now on this body takes no step, as in slow motion. */
    HandMadeRun hold(BodyId id) {
        waiting.add(id);
        return this;
    }

    /**
     * Some layers of a body across the line of flight are a body of their own from now on, and she says so.
     *
     * @param low  the first of those layers
     * @param high one past the last
     */
    HandMadeRun split(BodyId id, BodyId child, int low, int high) {
        List<BlockCell> cells = new ArrayList<>();
        bodies.get(id).forEachCell((x, y, z, material) -> {
            if (z >= low && z < high) {
                cells.add(new BlockCell(x, y, z));
            }
        });
        EngineBody piece = bodies.get(id).split(cells, Set.of()).named(child);
        bodies.put(child, piece);
        return change(new Change.Split(step + 1, id, child, Optional.of(A.equals(id) ? B : A), CellMask.of(cells),
                CellMask.of(List.of()), piece.motion().velocity(), piece.motion().spin()));
    }

    /** Every body flies on for a step, at these speeds from now on. */
    HandMadeRun fly(Map<BodyId, WorldVector> speeds) {
        speeds.forEach((id, speed) -> {
            BodyMotion motion = bodies.get(id).motion();
            bodies.get(id).motion(new BodyMotion(motion.pivot().plus(speed.scaled(1.0 / 60.0)), motion.rotation(),
                    speed, WorldVector.ZERO));
        });
        return step();
    }

    /** The caller takes a body out of the region. */
    HandMadeRun takeOut(BodyId id) {
        bodies.remove(id);
        return change(new Change.Removed(step + 1, id));
    }

    /** Finishes the step and shows it to the judge. */
    HandMadeRun step() {
        step++;
        SortedMap<BodyId, BodyView> views = new TreeMap<>();
        for (EngineBody body : bodies.values()) {
            if (!waiting.contains(body.id())) {
                body.left(0.0);
            }
            List<ContactSpeedChange> pushes = !joined ? List.of() : List.of(new ContactSpeedChange(
                    Optional.of(A.equals(body.id()) ? B : A), WorldVector.ZERO, WorldVector.ZERO));
            if (otherPush && step == 2 && body.id().equals(A)) {
                pushes = List.of(new ContactSpeedChange(Optional.empty(), AHEAD.scaled(-2.5), WorldVector.ZERO));
            }
            if (hitRock && body.id().equals(A)) {
                double lift = -away.y() / body.mass().kilograms();
                pushes = List.of(new ContactSpeedChange(Optional.empty(), new WorldVector(0, lift, 0),
                        WorldVector.ZERO));
            }
            views.put(body.id(), body.view(pushes, outside.getOrDefault(body.id(), List.of()),
                    waiting.contains(body.id()) ? HeldReason.WORK_LIMIT : HeldReason.NONE));
        }
        WorldVector none = WorldVector.ZERO;
        ContactGroup group = new ContactGroup(List.copyOf(bodies.keySet()), new StepLedger(0, 0, 0, spent, 0, none,
                none, none, away), List.of(), PatchSum.NONE, List.of(), marked, GroundWork.NONE);
        judge.step(new StepResult(new RegionView(step, views), changes, List.of(group), List.of()));
        changes.clear();
        spent.clear();
        away = WorldVector.ZERO;
        return this;
    }

    /**
     * A whole crash in which one layer of each box breaks and everything adds up. 50 blocks take 4 MJ each and what is
     * left of the motion is shared, with the two coming apart at a speed the test chooses.
     */
    static HandMadeRun fair(double apart) {
        return fair(apart, false);
    }

    /** As {@link #fair(double)}, and the two may push on each other all the time. */
    static HandMadeRun fair(double apart, boolean joined) {
        return fair(apart, joined, false);
    }

    /** One other contact on the step they begin to part, none when they coast away. */
    static HandMadeRun withOtherPush(double apart) {
        return fair(apart, false, true);
    }

    private static HandMadeRun fair(double apart, boolean joined, boolean otherPush) {
        double speed = Math.sqrt(6400 + 0.8 * apart * apart);
        double both = speed / 2;
        HandMadeRun run = new HandMadeRun(speed);
        run.joined = joined;
        run.otherPush = otherPush;
        return run
                .move(A, -5, speed).step()
                .breakLayer(A, 4).breakLayer(B, 0).spend(EnergyLine.CRUSHING, 200e6).throwOff(50_000, both)
                .move(A, -3, both - apart / 2).move(B, 0, both + apart / 2).step()
                .move(A, -3 + (both - apart / 2) / 60, both - apart / 2)
                .move(B, (both + apart / 2) / 60, both + apart / 2).step();
    }

    /**
     * The same crash, and box "a" breaks in two in it: some layers at her back are a body of their own. They fly at a
     * speed of their own, against what stays at box "b". Everything adds up: the back and the rest have as much
     * momentum as before, and what they gained was in the speed they came with.
     *
     * @param layers how many layers her back has; 25 blocks each, and she had 125
     * @param aside  how fast the back flies off to the side
     * @param away   how fast it flies back the way it came, against box "b"
     */
    static HandMadeRun snapped(int layers, double aside, double away) {
        double back = 25_000 * layers;
        double front = 200_000 - back;
        // The middle of all that is left goes on at half the speed. So this is what the two gain by moving apart.
        double gained = 0.5 * back * front / 200_000 * (aside * aside + away * away);
        double speed = Math.sqrt((200e6 + gained) / 31_250);
        double both = speed / 2;
        WorldVector backs = new WorldVector(aside * front / 200_000, 0, both - away * front / 200_000);
        WorldVector fronts = new WorldVector(-aside * back / 200_000, 0, both + away * back / 200_000);
        HandMadeRun run = new HandMadeRun(speed).move(A, -5, speed).step()
                .breakLayer(A, 4).breakLayer(B, 0).spend(EnergyLine.CRUSHING, 200e6).throwOff(50_000, both)
                .move(A, -3, both).move(B, 0, both).split(A, BACK, 0, layers);
        run.bodies.get(BACK).motion(run.bodies.get(BACK).motion().moving(backs));
        run.bodies.get(A).motion(run.bodies.get(A).motion().moving(fronts));
        run.bodies.get(B).motion(run.bodies.get(B).motion().moving(fronts));
        return run.step().fly(Map.of(A, fronts, B, fronts, BACK, backs));
    }

    /**
     * The same crash, after which the two hang together and turn about an axis across the line of flight, as one body
     * of 5 x 5 x 8 blocks. Then they let go, and each goes on with the speed and the spin it has.
     *
     * @param spin     radians a second
     * @param together for how many steps they hang together
     * @param alone    for how many steps each flies by itself after that
     */
    static HandMadeRun turning(double spin, int together, int alone) {
        return turning(spin, together, together, alone);
    }

    /** As above. After some steps they coast: they turn as one still, and the engine reports no push any more. */
    static HandMadeRun turning(double spin, int pushing, int together, int alone) {
        double turned = 0.5 * 200_000 / 12.0 * (5 * 5 + 8 * 8) * spin * spin;
        double speed = Math.sqrt((200e6 + turned) / 31_250);
        double both = speed / 2;
        HandMadeRun run = new HandMadeRun(speed).move(A, -5, speed).step();
        run.joined = true;
        run.breakLayer(A, 4).breakLayer(B, 0).spend(EnergyLine.CRUSHING, 200e6).throwOff(50_000, both)
                .turn(spin, 0, 0, both).step();
        for (int step = 1; step <= together; step++) {
            run.joined = step <= pushing;
            run.turn(spin, step, step, both).step();
        }
        run.joined = false;
        for (int step = 1; step <= alone; step++) {
            run.turn(spin, together, together + step, both).step();
        }
        return run;
    }

    /**
     * The two still push on each other, but no longer turn about each other: for one step their middles go on side by
     * side, and each box turns by itself. What they had of that motion is heat.
     */
    HandMadeRun sideBySide() {
        double before = bodies.get(A).energy() + bodies.get(B).energy();
        WorldVector both = bodies.get(A).motion().velocity().plus(bodies.get(B).motion().velocity()).scaled(0.5);
        for (BodyId id : List.of(A, B)) {
            BodyMotion motion = bodies.get(id).motion();
            bodies.get(id).motion(new BodyMotion(motion.pivot().plus(both.scaled(1.0 / 60.0)), motion.rotation(),
                    both, motion.spin()));
        }
        joined = true;
        return spend(EnergyLine.HEAT, before - bodies.get(A).energy() - bodies.get(B).energy()).step();
    }

    /** Puts both boxes where they are after so many steps, when they hang together until a step before that. */
    private HandMadeRun turn(double spin, int together, int now, double both) {
        double angle = spin * together / 60.0;
        double after = (now - together) / 60.0;
        WorldPoint middle = new WorldPoint(2.5, 2.5, 1 + both * now / 60.0);
        Rotation turned = Turn.about(1, 0, 0, Math.toDegrees(spin * now / 60.0));
        for (BodyId id : List.of(A, B)) {
            double side = A.equals(id) ? -2 : 2;
            WorldVector arm = new WorldVector(0, -side * Math.sin(angle), side * Math.cos(angle));
            WorldVector own = new WorldVector(spin, 0, 0).cross(arm);
            WorldPoint centre = middle.plus(arm).plus(own.scaled(after));
            WorldVector inside = turned.rotate(new ModelVector(2.5, 2.5, A.equals(id) ? 2 : 3));
            bodies.get(id).motion(new BodyMotion(centre.plus(inside.scaled(-1)), turned, own.plus(AHEAD.scaled(both)),
                    new WorldVector(spin, 0, 0)));
        }
        return this;
    }
}
