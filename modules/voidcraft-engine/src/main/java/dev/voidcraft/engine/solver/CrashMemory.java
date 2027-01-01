package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.body.Activity;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.CellDepth;
import dev.voidcraft.engine.body.Coast;
import dev.voidcraft.engine.body.EngineBody;
import dev.voidcraft.engine.body.Foot;
import dev.voidcraft.engine.body.GivenSpeed;
import dev.voidcraft.engine.body.Overload;
import dev.voidcraft.engine.contact.ContactId;
import dev.voidcraft.engine.contact.Joint;
import dev.voidcraft.engine.contact.LossCause;
import dev.voidcraft.engine.contact.PatchKind;
import dev.voidcraft.engine.memory.MemoryReader;
import dev.voidcraft.engine.memory.MemoryWriter;
import dev.voidcraft.engine.rule.BreakRule;
import dev.voidcraft.engine.rule.ContactAnswer;
import dev.voidcraft.engine.rule.PairRule;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Writes down what the solver remembers of one crash, and reads it back. Writing and reading go through the same things
 * in the same order, so whoever adds one adds it in both, side by side.
 *
 * <p>Reading only finds out what has to be done. Nothing changes before all of it was understood.
 */
final class CrashMemory {

    private static final Comparator<ContactBook.Two> BY_TWO = Comparator.comparingLong(ContactBook.Two::first)
            .thenComparingLong(ContactBook.Two::second);
    /** Ground this far from a body's box is written down with it, in blocks. */
    private static final double NEAR = 2.0;

    private final ContactBook book;
    private final Marks marks;
    private final Map<BlockCell, GroundCells.Damage> ground;
    private final Stands stands;
    private final WorkShares shares;
    private final Set<Joint> joints;
    private final Map<RegionSolver.ShieldId, Integer> shieldsDown;

    CrashMemory(ContactBook book, Marks marks, Map<BlockCell, GroundCells.Damage> ground, Stands stands,
            WorkShares shares, Set<Joint> joints, Map<RegionSolver.ShieldId, Integer> shieldsDown) {
        this.book = book;
        this.marks = marks;
        this.ground = ground;
        this.stands = stands;
        this.shares = shares;
        this.joints = joints;
        this.shieldsDown = shieldsDown;
    }

    /**
     * A body and all that touch it, belong to its crash, are tied to it or have a block marked against it, through
     * others as well.
     */
    Set<Long> group(long body) {
        Set<Long> group = new TreeSet<>(Set.of(body));
        Deque<Long> more = new ArrayDeque<>(group);
        while (!more.isEmpty()) {
            long one = more.poll();
            Set<Long> beside = new TreeSet<>(book.beside(one));
            shares.together().stream().filter(two -> two.has(one)).forEach(two ->
                    beside.add(two.first() == one ? two.second() : two.first()));
            beside.addAll(marks.beside(one));
            joints.stream().filter(joint -> joint.holds(new BodyId(one))).forEach(joint -> {
                beside.add(joint.first().body().value());
                beside.add(joint.second().body().value());
            });
            beside.stream().filter(group::add).forEach(more::add);
        }
        return group;
    }

    /** One body by itself: where it is, how it moves, and what happened to its blocks. */
    void write(MemoryWriter out, EngineBody body) {
        BodyMotion motion = body.motion();
        out.about(body.id()).point("place", motion.pivot()).attitude("attitude", motion.rotation())
                .direction("speed", motion.velocity()).direction("spin", motion.spin())
                .one("activity", body.activity()).plain("finished steps", body.finishedSteps())
                .plain("left of the step", body.left()).plain("steps it lay still", body.calmSteps())
                .plain("crept in them", body.crept()).plain("weighed when she was whole", body.whole());
        body.coast().ifPresent(coast -> out.point("coasts from", coast.from().pivot())
                .attitude("attitude then", coast.from().rotation()).direction("speed then", coast.from().velocity())
                .direction("spin then", coast.from().spin()).point("middle then", coast.middle())
                .direction("speed of the middle", coast.speed()).plain("coasted steps", coast.steps())
                .plain("steps to the next look", coast.untilLook()));
        body.given().values().forEach(given -> out.against(given.from()).direction("given speed", given.velocity())
                .direction("given spin", given.spin()));
        out.about(body.id());
        body.overloads().forEach(over -> out.plain("overloaded along axis", over.axis()).plain("overloaded below layer",
                over.plane()).inShip("push it could not pass on", over.push())
                .inShip("twist it could not pass on", over.twist()));
        SortedMap<BlockCell, Double> worn = new TreeMap<>(GroupStep.BY_CELL);
        body.forEachCell((x, y, z, material) -> {
            double wear = body.wearAt(x, y, z);
            if (wear != 0.0 || body.depthAt(x, y, z).quarters() != 0) {
                worn.put(new BlockCell(x, y, z), wear);
            }
        });
        out.about(body.id());
        worn.forEach((cell, wear) -> out.in(cell).plain("wear", wear).plain("depth",
                body.depthAt(cell.x(), cell.y(), cell.z()).packed()));
        SortedMap<BlockCell, Double> feet = new TreeMap<>(GroupStep.BY_CELL);
        body.feet().forEach((cell, foot) -> feet.put(cell, foot.in()));
        feet.forEach((cell, gave) -> out.in(cell).plain("foot gave way by", gave));
        out.about(body.id());
        for (PatchKind kind : PatchKind.values()) {
            Integer down = shieldsDown.get(new RegionSolver.ShieldId(body.id(), kind));
            if (down != null) {
                out.one("shield that ran out", kind).plain("faces that ran out", down);
            }
        }
        WorkShares.Account account = shares.known(body.id().value());
        if (account != null) {
            out.plain("work owed", account.owed).plain("parts of blocks to write", account.toWrite)
                    .plain("blocks of the last step", account.changed)
                    .plain("steps without a change", account.calm);
            if (account.missedWork != 0 || account.missedWrites != 0) {
                out.plain("turns without work", account.missedWork).plain("turns without writes", account.missedWrites);
            }
        }
        stands.of(body.id()).forEach((cell, since) -> out.ground("stands on", cell).plain("off it for", since));
    }

    /** The body may be null: then everything is read and nothing done. */
    void read(MemoryReader in, EngineBody body, List<Runnable> deeds) {
        BodyMotion motion = new BodyMotion(in.point("place"), in.attitude("attitude"), in.direction("speed"),
                in.direction("spin"));
        BodyId id = in.body();
        Activity activity = in.one("activity", Activity.values());
        long finished = in.whole("finished steps");
        double left = in.plain("left of the step");
        int calm = in.small("steps it lay still");
        double crept = in.plain("crept in them");
        double whole = in.plain("weighed when she was whole");
        Coast coast = in.comes("coasts from") ? coast(in) : null;
        SortedMap<BodyId, GivenSpeed> given = new TreeMap<>();
        while (in.comes("given speed")) {
            WorldVector speed = in.direction("given speed");
            BodyId from = in.other().orElseThrow();
            given.put(from, new GivenSpeed(from, speed, in.direction("given spin")));
        }
        List<Overload> overloads = new ArrayList<>();
        while (in.comes("overloaded along axis")) {
            overloads.add(new Overload(in.small("overloaded along axis"), in.small("overloaded below layer"),
                    in.inShip("push it could not pass on"), in.inShip("twist it could not pass on")));
        }
        if (body != null) {
            deeds.add(() -> {
                body.activity(activity);
                if (coast != null) {
                    body.coast(coast);
                }
                body.motion(motion);
                body.given(given);
                body.lived(finished, left, calm, crept);
                body.whole(whole);
                body.overloads(overloads);
            });
        }
        while (in.comes("wear")) {
            double wear = in.plain("wear");
            BlockCell cell = in.cell();
            CellDepth depth = CellDepth.unpacked((byte) in.small("depth"));
            if (has(body, cell)) {
                deeds.add(() -> body.damage(cell, wear, depth));
            }
        }
        while (in.comes("foot gave way by")) {
            double gave = in.plain("foot gave way by");
            BlockCell cell = in.cell();
            if (body != null && body.feet().containsKey(cell)) {
                deeds.add(() -> body.foot(cell, new Foot(body.feet().get(cell).strut(), gave)));
            }
        }
        while (in.comes("shield that ran out")) {
            PatchKind kind = in.one("shield that ran out", PatchKind.values());
            int down = in.small("faces that ran out");
            if (body != null) {
                deeds.add(() -> shieldsDown.put(new RegionSolver.ShieldId(id, kind), down));
            }
        }
        if (in.comes("work owed")) {
            WorkShares.Account account = new WorkShares.Account();
            account.owed = in.whole("work owed");
            account.toWrite = in.whole("parts of blocks to write");
            account.changed = in.small("blocks of the last step");
            account.calm = in.small("steps without a change");
            if (in.comes("turns without work")) {
                account.missedWork = in.whole("turns without work");
                account.missedWrites = in.whole("turns without writes");
            }
            if (body != null) {
                deeds.add(() -> shares.put(id.value(), account));
            }
        }
        while (in.comes("stands on")) {
            BlockCell cell = in.ground("stands on");
            int since = in.small("off it for");
            if (body != null) {
                deeds.add(() -> stands.put(id, cell, since));
            }
        }
    }

    private static Coast coast(MemoryReader in) {
        WorldPoint place = in.point("coasts from");
        Rotation attitude = in.attitude("attitude then");
        WorldVector speed = in.direction("speed then");
        BodyMotion from = new BodyMotion(place, attitude, speed, in.direction("spin then"));
        WorldPoint middle = in.point("middle then");
        WorldVector fast = in.direction("speed of the middle");
        long steps = in.whole("coasted steps");
        return new Coast(from, middle, fast, steps, in.small("steps to the next look"));
    }

    /** What is between the bodies of a crash, and between them and the ground. */
    void write(MemoryWriter out, Set<Long> group, Collection<EngineBody> bodies, long step, boolean withGround) {
        for (ContactBook.Two two : in(book.counted(), group)) {
            out.about(first(two)).against(second(two)).plain("contacts so far", book.count(two));
        }
        for (ContactBook.Two two : in(book.pairs(), group)) {
            write(out, two, book.get(two));
        }
        for (ContactBook.Two two : in(shares.together(), group)) {
            out.about(first(two)).against(second(two)).flag("one crash", true);
        }
        joints.stream().filter(joint -> group.contains(joint.first().body().value())
                && group.contains(joint.second().body().value())).sorted(Comparator.comparing(Joint::toString))
                .forEach(joint -> write(out, joint));
        Marks mine = marks.of(with(group));
        mine.each((mark, since) -> {
            if (mark.owner() == 0) {
                out.about(new BodyId(mark.against())).ground("marked ground", mark.cell());
            } else {
                out.about(new BodyId(mark.owner())).against(body(mark.against())).in(mark.cell())
                        .flag("marked block", true);
            }
            out.plain("marked for", step - since);
        });
        mine.eachDriven(pair -> {
            out.about(new BodyId(pair.one())).against(body(pair.other())).in(pair.a()).flag("pressed in", true);
            if (pair.other() == 0) {
                out.ground("into the ground", pair.b());
            } else {
                out.about(new BodyId(pair.other())).against(body(pair.one())).in(pair.b()).flag("into a block", true);
            }
        });
        // A whole-region save captures even distant ground once, separately from the groups.
        if (!withGround) {
            return;
        }
        SortedMap<BlockCell, GroundCells.Damage> damaged = new TreeMap<>(GroupStep.BY_CELL);
        List<Reach> around = bodies.stream().map(body -> Reach.of(body, Outside.NONE, 0.0, false)).toList();
        ground.forEach((cell, damage) -> {
            if (damage.supports(group) || around.stream().anyMatch(reach -> reach.holds(cell, NEAR))) {
                damaged.put(cell, damage);
            }
        });
        damaged.forEach((cell, damage) -> {
            out.about(new BodyId(damage.by())).ground("ground cell", cell)
                    .flag("broken ground", damage.gone()).plain("ground wear", damage.wear())
                    .plain("packed ground above it", damage.packed())
                    .plain("ground pushed in by quarters", damage.depth().quarters())
                    .direction("ground pushed in from", damage.depth().face().map(face -> new WorldVector(
                            face.stepX(), face.stepY(), face.stepZ())).orElse(WorldVector.ZERO));
            if (!damage.others().isEmpty()) {
                new TreeMap<>(damage.others()).forEach((id, height) ->
                        out.about(new BodyId(id)).plain("also packed ground", height));
            }
        });
    }

    void read(MemoryReader in, Map<BodyId, EngineBody> here, long step, List<Runnable> deeds) {
        while (in.comes("contacts so far")) {
            int count = in.small("contacts so far");
            two(in, here).ifPresent(two -> deeds.add(() -> book.counted(two, count)));
        }
        while (in.comes("contact")) {
            readContact(in, here, deeds);
        }
        while (in.comes("one crash")) {
            in.flag("one crash");
            two(in, here).ifPresent(two -> deeds.add(() -> shares.join(new BodyId(two.first()),
                    new BodyId(two.second()))));
        }
        while (in.comes("tied by")) {
            Joint joint = joint(in);
            if (here.containsKey(joint.first().body()) && here.containsKey(joint.second().body())) {
                deeds.add(() -> joints.add(joint));
            }
        }
        while (in.comes("marked ground") || in.comes("marked block")) {
            boolean ofGround = in.comes("marked ground");
            BlockCell cell = null;
            if (ofGround) {
                cell = in.ground("marked ground");
            } else {
                in.flag("marked block");
                cell = in.cell();
            }
            Marks.Mark mark = ofGround ? new Marks.Mark(0, cell, in.body().value())
                    : new Marks.Mark(in.body().value(), cell, in.other().map(BodyId::value).orElse(0L));
            boolean both = two(in, here).isPresent();
            long since = step - in.whole("marked for");
            if (both) {
                deeds.add(() -> marks.put(mark, since));
            }
        }
        while (in.comes("pressed in")) {
            in.flag("pressed in");
            BlockCell a = in.cell();
            long one = in.body().value();
            long other = in.other().map(BodyId::value).orElse(0L);
            boolean both = two(in, here).isPresent();
            BlockCell b;
            if (other == 0) {
                b = in.ground("into the ground");
            } else {
                in.flag("into a block");
                b = in.cell();
            }
            if (both) {
                deeds.add(() -> marks.put(new Marks.Driven(one, a, other, b)));
            }
        }
        while (in.comes("ground cell")) {
            BlockCell cell = in.ground("ground cell");
            long by = in.body().value();
            boolean gone = in.flag("broken ground");
            double wear = in.plain("ground wear");
            int packed = in.small("packed ground above it");
            int quarters = in.small("ground pushed in by quarters");
            CellDepth depth = CellDepth.of(facing(in.direction("ground pushed in from")), quarters);
            Map<Long, Integer> others = Map.of();
            if (in.comes("also packed ground")) {
                others = new TreeMap<>();
                while (in.comes("also packed ground")) {
                    int height = in.small("also packed ground");
                    long id = in.body().value();
                    if (height < 0 || by == id || others.put(id, height) != null) {
                        throw new IllegalArgumentException("invalid shared ground column");
                    }
                }
            }
            var damage = new GroundCells.Damage(gone, wear, depth, by, packed, others);
            deeds.add(() -> ground.merge(cell, damage, CrashMemory::worse));
        }
    }

    /** Overlapping saved copies describe the same work. Keep the deeper edit without charging it again. */
    private static GroundCells.Damage worse(GroundCells.Damage one, GroundCells.Damage other) {
        if (one.gone() != other.gone()) {
            return one.gone() ? one : other;
        }
        return one.wear() >= other.wear() ? one : other;
    }

    private static void write(MemoryWriter out, Joint joint) {
        Joint.Anchor first = joint.first();
        Joint.Anchor second = joint.second();
        out.about(first.body()).against(second.body()).in(first.cell()).one("tied by", joint.kind())
                .inShip("end of the tie", first.point().minus(ModelPoint.ORIGIN)).plain("length of the tie",
                joint.length()).plain("strength of the tie", joint.strength());
        out.about(second.body()).against(first.body()).in(second.cell()).inShip("other end of the tie",
                second.point().minus(ModelPoint.ORIGIN));
    }

    private static Joint joint(MemoryReader in) {
        Joint.Kind kind = in.one("tied by", Joint.Kind.values());
        Joint.Anchor first = new Joint.Anchor(in.body(), in.cell(),
                ModelPoint.ORIGIN.plus(in.inShip("end of the tie")));
        double length = in.plain("length of the tie");
        double strength = in.plain("strength of the tie");
        ModelVector other = in.inShip("other end of the tie");
        return new Joint(kind, first, new Joint.Anchor(in.body(), in.cell(), ModelPoint.ORIGIN.plus(other)), length,
                strength);
    }

    private void write(MemoryWriter out, ContactBook.Two two, LiveContact contact) {
        out.about(first(two)).against(second(two)).plain("contact", contact.id.number())
                .one("rule for the first", contact.answer.rule().first())
                .one("rule for the second", contact.answer.rule().second())
                .flag("shields let pass", contact.answer.rule().noShieldContact())
                .plain("share the first brought", contact.answer.firstShare())
                .plain("share the second brought", contact.answer.secondShare())
                .plain("steps apart", contact.quiet).plain("the first gave", contact.firstGave)
                .plain("the second gave", contact.secondGave).plain("left of the hit", contact.hit)
                .plain("wrecks of the crash", contact.wrecks)
                .plain("steps it broke nothing", contact.calm()).flag("crowded", contact.crowded);
        for (LiveContact.Waiting block : contact.waiting) {
            out.about(block.first() ? first(two) : second(two)).against(block.first() ? second(two) : first(two))
                    .in(block.cell()).one("waits to come off", block.cause()).plain("broken by row", block.row());
            if (block.work() > 0) {
                out.plain("work on shared plate", block.work()).flag("reports plate loss", block.reports());
            }
        }
        if (!contact.hooks.isEmpty()) {
            out.all(HookMemory.write(contact));
        }
    }

    private void readContact(MemoryReader in, Map<BodyId, EngineBody> here, List<Runnable> deeds) {
        int number = in.small("contact");
        BodyId one = in.body();
        Optional<BodyId> other = in.other();
        PairRule rule = new PairRule(in.one("rule for the first", BreakRule.values()),
                in.one("rule for the second", BreakRule.values()), in.flag("shields let pass"));
        LiveContact contact = new LiveContact(new ContactId(one, other, number), new ContactAnswer(rule,
                in.plain("share the first brought"), in.plain("share the second brought")));
        boolean both = two(in, here).isPresent();
        contact.quiet = in.small("steps apart");
        contact.firstGave = in.plain("the first gave");
        contact.secondGave = in.plain("the second gave");
        contact.hit = in.plain("left of the hit");
        contact.wrecks = in.small("wrecks of the crash");
        contact.calm(in.small("steps it broke nothing"));
        contact.crowded = in.flag("crowded");
        while (in.comes("waits to come off")) {
            LossCause cause = in.one("waits to come off", LossCause.values());
            boolean first = in.body().equals(one);
            BlockCell cell = in.cell();
            EngineBody owner = here.get(in.body());
            int row = in.small("broken by row");
            LiveContact.Waiting block = in.comes("work on shared plate")
                    ? new LiveContact.Waiting(first, cell, cause, row, in.plain("work on shared plate"),
                            in.flag("reports plate loss"))
                    : new LiveContact.Waiting(first, cell, cause, row);
            if (has(owner, cell)) {
                contact.waiting.add(block);
            }
        }
        HookMemory.read(contact, in.run(HookMemory.NAMES));
        if (both) {
            for (Hook hook : contact.hooks) {
                hook.first = there(here.get(one), hook.first);
                hook.second = there(other.map(here::get).orElse(null), hook.second);
            }
            deeds.add(() -> book.keep(contact));
        }
    }

    /** The block, or null when it is not there any more. */
    private static BlockCell there(EngineBody body, BlockCell cell) {
        return cell != null && has(body, cell) ? cell : null;
    }

    private static boolean has(EngineBody body, BlockCell cell) {
        return body != null && body.materialAt(cell.x(), cell.y(), cell.z()) != 0;
    }

    /** The two the last value was about, when both of them are here. The ground always is. */
    private static Optional<ContactBook.Two> two(MemoryReader in, Map<BodyId, EngineBody> here) {
        if (!here.containsKey(in.body()) || in.other().isPresent() && !here.containsKey(in.other().get())) {
            return Optional.empty();
        }
        long one = in.body().value();
        long other = in.other().map(BodyId::value).orElse(0L);
        return Optional.of(other == 0 || one < other ? new ContactBook.Two(one, other)
                : new ContactBook.Two(other, one));
    }

    /** The side of a block that looks most into a direction. */
    private static BlockFacing facing(WorldVector way) {
        BlockFacing best = BlockFacing.values()[0];
        double most = Double.NEGATIVE_INFINITY;
        for (BlockFacing face : BlockFacing.values()) {
            double much = way.x() * face.stepX() + way.y() * face.stepY() + way.z() * face.stepZ();
            if (much > most) {
                most = much;
                best = face;
            }
        }
        return best;
    }

    private static List<ContactBook.Two> in(Collection<ContactBook.Two> pairs, Set<Long> group) {
        List<ContactBook.Two> mine = new ArrayList<>(pairs.stream().filter(two -> group.contains(two.first())
                && (two.second() == 0 || group.contains(two.second()))).toList());
        mine.sort(BY_TWO);
        return mine;
    }

    private static Set<Long> with(Set<Long> group) {
        Set<Long> numbers = new TreeSet<>(group);
        numbers.add(0L);
        return numbers;
    }

    private static BodyId first(ContactBook.Two two) {
        return new BodyId(two.first());
    }

    private static BodyId second(ContactBook.Two two) {
        return body(two.second());
    }

    private static BodyId body(long number) {
        return number == 0 ? null : new BodyId(number);
    }
}
