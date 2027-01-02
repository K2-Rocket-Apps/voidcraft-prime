package dev.voidcraft.domain.fighter;

import dev.voidcraft.model.fighter.FighterActivity;
import dev.voidcraft.model.fighter.FighterCraft;
import dev.voidcraft.model.fighter.FighterEvent;
import dev.voidcraft.model.fighter.FighterGuns;
import dev.voidcraft.model.fighter.FighterInput;
import dev.voidcraft.model.fighter.FighterMath;
import dev.voidcraft.model.fighter.FighterStyle;
import dev.voidcraft.model.fighter.RingCourse;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import java.util.SplittableRandom;

/**
 * One pilot's fighter arena: her craft's flight, the drones, every shot, the rings and the score. The server steps it
 * once a tick and decides everything; a client only shows it.
 *
 * <p><b>A shot hits what its pilot saw.</b> A client draws the world a few ticks late. A shot therefore names the tick
 * its pilot was looking at, and lives on that clock: it starts from where she was then, and each tick it is tested
 * against where the drones were on that tick. The named tick is held to within {@value #LATEST} ticks of now, so a
 * client cannot shoot into the far past.
 */
public final class FighterArena {

    /** How far from the middle a pilot may go before she is turned back. */
    public static final double RADIUS = 620;
    /** ... and how far up or down. */
    public static final double HEIGHT = 300;
    /** The oldest tick a shot may be aimed at, ticks ago. */
    public static final int LATEST = 14;
    /** A whole shield, and a whole hull. */
    public static final double WHOLE = 100;
    /** Ticks the pilot cannot be hit after she was shot down. */
    public static final int SAFE_TICKS = 70;
    private static final int SHIELD_WAIT = 80;
    private static final double SHIELD_REGEN = 0.6;
    private static final double DRONE_REACH = 6;
    /** How long a drone's shot flies. */
    public static final int DRONE_SHOT_TICKS = 34;
    private static final int RESPAWN_TICKS = 60;
    private static final int HISTORY = 64;
    private static final double TICK = 0.05;
    /** How far off the client's own nose a shot may be, over the guns' reach, before it is held to the server's. */
    private static final double DIRECTION_GRACE = Math.toRadians(22);

    /** Where a craft was on one tick. */
    private record Mark(long tick, WorldPoint at, WorldVector velocity, Rotation attitude) {
    }

    /** One tick's shot from the pilot's guns: the tick she was looking at, and the way the guns pointed. */
    public record Shot(double viewTick, WorldVector direction) {
    }

    /** One drone. */
    public static final class Drone {
        private final int id;
        private final FighterActivity kind;
        private final DroneSkill skill;
        private final FighterCraft craft;
        private final DronePilot pilot;
        private final FighterGuns guns = new FighterGuns(1);
        private final Mark[] marks = new Mark[HISTORY];
        private WorldPoint at;
        private double health;

        private Drone(int id, FighterActivity kind, DroneSkill skill, WorldPoint at, Rotation attitude,
                SplittableRandom random) {
            this.id = id;
            this.kind = kind;
            this.skill = skill;
            this.at = at;
            this.health = skill.health();
            this.craft = new FighterCraft(skill.tuning(), attitude);
            this.craft.velocity(attitude.rotate(FighterMath.NOSE).scaled(skill.tuning().cruise()));
            this.pilot = new DronePilot(skill, random);
        }

        public int id() {
            return id;
        }

        /** @return RINGS for a harmless target, else how good it is */
        public FighterActivity kind() {
            return kind;
        }

        public WorldPoint at() {
            return at;
        }

        public FighterCraft craft() {
            return craft;
        }

        /** @return 0 to 1 */
        public double health() {
            return Math.max(0, health / skill.health());
        }

        public boolean evading() {
            return pilot.evading();
        }
    }

    private static final class Bolt {
        private double clock;
        private WorldPoint at;
        private final WorldVector velocity;
        private final boolean pilots;
        private final double damage;
        private int age;

        Bolt(double clock, WorldPoint at, WorldVector velocity, boolean pilots, double damage) {
            this.clock = clock;
            this.at = at;
            this.velocity = velocity;
            this.pilots = pilots;
            this.damage = damage;
        }
    }

    private final WorldPoint middle;
    private final List<RingCourse.Ring> rings;
    private final SplittableRandom random;
    private final Mark[] marks = new Mark[HISTORY];
    private final List<Drone> drones = new ArrayList<>();
    private final List<Bolt> bolts = new ArrayList<>();
    private final List<FighterEvent> events = new ArrayList<>();
    private final FighterGuns guns = new FighterGuns(2);
    private final FighterCraft craft;
    private FighterStyle style = FighterStyle.ARCADE;
    private FighterActivity activity = FighterActivity.RINGS;
    private int nextId = 1;
    private int respawn;
    private int wave;
    private int muzzle;
    private double shield = WHOLE;
    private double hull = WHOLE;
    private int sinceStruck = SHIELD_WAIT;
    private int safe;
    private int nextRing;
    private int lapTicks = -1;
    private int bestLap;
    private int kills;
    private int deaths;
    private int fired;
    private int hits;
    private boolean outside;

    public FighterArena(WorldPoint middle, Rotation attitude, long seed) {
        this.middle = middle;
        this.rings = RingCourse.round(middle);
        this.random = new SplittableRandom(seed);
        this.craft = new FighterCraft(style.tuning(), attitude);
    }

    public FighterCraft craft() {
        return craft;
    }

    public WorldPoint middle() {
        return middle;
    }

    public FighterStyle style() {
        return style;
    }

    /** Switches the whole flight model in flight. */
    public void style(FighterStyle next) {
        if (next != style) {
            style = next;
            craft.tuning(next.tuning());
        }
    }

    public FighterActivity activity() {
        return activity;
    }

    /** Clears the sky and starts something else. */
    public void activity(FighterActivity next) {
        activity = next;
        drones.clear();
        bolts.clear();
        wave = 0;
        respawn = 20;
        lapTicks = -1;
        nextRing = 0;
    }

    public List<Drone> drones() {
        return List.copyOf(drones);
    }

    public FighterGuns guns() {
        return guns;
    }

    public double shield() {
        return shield;
    }

    public double hull() {
        return hull;
    }

    public boolean safe() {
        return safe > 0;
    }

    public int nextRing() {
        return nextRing;
    }

    /** @return ticks since the first ring; -1 when no lap runs */
    public int lapTicks() {
        return lapTicks;
    }

    /** @return ticks of the best lap; 0 when none was finished */
    public int bestLap() {
        return bestLap;
    }

    public int kills() {
        return kills;
    }

    public int deaths() {
        return deaths;
    }

    public int fired() {
        return fired;
    }

    public int hits() {
        return hits;
    }

    public int wave() {
        return wave;
    }

    /** @return whether she has left the arena and is being turned back */
    public boolean outside() {
        return outside;
    }

    /**
     * One tick. {@link #craft} then holds the velocity and spin her hull should have by the next one.
     *
     * @param tick the server's tick
     * @param at where her hull was measured
     * @param velocity how it was measured to move
     * @param attitude how it was measured to point
     * @param input her pilot's controls
     * @param shots the shots her guns fired since the last tick
     * @return what happened, in order
     */
    public List<FighterEvent> tick(long tick, WorldPoint at, WorldVector velocity, Rotation attitude,
            FighterInput input, Collection<Shot> shots) {
        events.clear();
        Mark before = find(marks, tick - 1);
        marks[slot(tick)] = new Mark(tick, at, velocity, attitude);
        boolean wasFlipping = craft.flipping();
        craft.fly(input, TICK);
        if (craft.flipping() && !wasFlipping) {
            events.add(new FighterEvent(FighterEvent.Kind.FLIP, 0, at, 0));
        }
        fence(at);
        if (before != null) {
            course(before.at(), at);
        }
        people(tick);
        guns.cool();
        for (Shot shot : shots) {
            shoot(tick, shot);
        }
        for (Drone drone : drones) {
            drone(tick, drone, new DronePilot.Seen(at, velocity, attitude));
        }
        flight(tick);
        sinceStruck++;
        safe = Math.max(0, safe - 1);
        if (sinceStruck > SHIELD_WAIT) {
            shield = Math.min(WHOLE, shield + SHIELD_REGEN);
        }
        return List.copyOf(events);
    }

    /** Past the edge her way out is closed and she is pushed back in, harder the further out she is. */
    private void fence(WorldPoint at) {
        WorldVector from = at.minus(middle);
        double flat = Math.hypot(from.x(), from.z());
        outside = false;
        WorldVector v = craft.velocity();
        if (flat > RADIUS) {
            v = held(v, new WorldVector(from.x() / flat, 0, from.z() / flat), flat - RADIUS);
        }
        if (Math.abs(from.y()) > HEIGHT) {
            v = held(v, new WorldVector(0, Math.signum(from.y()), 0), Math.abs(from.y()) - HEIGHT);
        }
        craft.velocity(v);
    }

    private WorldVector held(WorldVector v, WorldVector out, double past) {
        outside = true;
        double going = FighterMath.dot(v, out);
        double most = Math.max(-45, 60 - past * 1.5);
        return going <= most ? v : FighterMath.plus(v, out, Math.max(most - going, -9));
    }

    private void course(WorldPoint from, WorldPoint to) {
        if (activity != FighterActivity.RINGS) {
            return;
        }
        if (lapTicks >= 0) {
            lapTicks++;
        }
        RingCourse.Ring ring = rings.get(nextRing);
        if (!ring.crossed(from, to)) {
            return;
        }
        craft.charge(25);
        events.add(new FighterEvent(FighterEvent.Kind.RING, nextRing, ring.centre(), 0));
        if (nextRing == 0 && lapTicks >= 0) {
            bestLap = bestLap == 0 ? lapTicks : Math.min(bestLap, lapTicks);
            events.add(new FighterEvent(FighterEvent.Kind.LAP, 0, ring.centre(), lapTicks));
            lapTicks = 0;
        } else if (nextRing == 0) {
            lapTicks = 0;
        }
        nextRing = (nextRing + 1) % RingCourse.RINGS;
    }

    /** Puts drones in the sky when the last are gone. */
    private void people(long tick) {
        int wanted = activity == FighterActivity.RINGS ? 3 : 1;
        if (drones.size() >= wanted || activity != FighterActivity.RINGS && !drones.isEmpty()) {
            return;
        }
        if (--respawn > 0) {
            return;
        }
        respawn = RESPAWN_TICKS;
        switch (activity) {
            case RINGS -> spawn(tick, FighterActivity.RINGS, DroneSkill.TARGET);
            case ROOKIE -> spawn(tick, FighterActivity.ROOKIE, DroneSkill.ROOKIE);
            case VETERAN -> spawn(tick, FighterActivity.VETERAN, DroneSkill.VETERAN);
            case ACE -> spawn(tick, FighterActivity.ACE, DroneSkill.ACE);
            case WAVES -> {
                wave++;
                for (int i = 0; i < Math.min(5, 1 + wave / 2); i++) {
                    boolean best = wave >= 5 && i == 0;
                    boolean good = wave >= 2 && i % 2 == 0;
                    spawn(tick, best ? FighterActivity.ACE : good ? FighterActivity.VETERAN : FighterActivity.ROOKIE,
                            best ? DroneSkill.ACE : good ? DroneSkill.VETERAN : DroneSkill.ROOKIE);
                }
            }
        }
        if (activity != FighterActivity.RINGS) {
            events.add(new FighterEvent(FighterEvent.Kind.WAVE, drones.size(), middle, wave));
        }
    }

    private void spawn(long tick, FighterActivity kind, DroneSkill skill) {
        Mark pilot = find(marks, tick);
        double angle = random.nextDouble() * 2 * Math.PI;
        double range = kind == FighterActivity.RINGS ? 90 + random.nextDouble() * 110 : 300;
        WorldPoint round = kind == FighterActivity.RINGS ? middle : pilot.at();
        WorldPoint at = round.plus(new WorldVector(Math.sin(angle) * range, random.nextDouble() * 80 - 40,
                Math.cos(angle) * range));
        WorldVector in = middle.minus(at);
        if (in.length() > RADIUS * 0.8) {
            at = middle.plus(in.scaled(-RADIUS * 0.6 / in.length()));
        }
        Rotation facing = FighterMath.pointedAt(Rotation.IDENTITY, kind == FighterActivity.RINGS
                ? new WorldVector(Math.cos(angle), 0, -Math.sin(angle)) : pilot.at().minus(at));
        drones.add(new Drone(nextId++, kind, skill, at, facing, random.split()));
    }

    private void drone(long tick, Drone drone, DronePilot.Seen foe) {
        DronePilot.Orders orders = drone.pilot.think(drone.at, drone.craft, foe, middle, RADIUS * 0.9);
        drone.craft.fly(orders.input(), TICK);
        drone.at = drone.at.plus(drone.craft.velocity().scaled(TICK));
        drone.marks[slot(tick)] = new Mark(tick, drone.at, drone.craft.velocity(), drone.craft.attitude());
        drone.guns.cool();
        if (orders.shot().isPresent() && drone.guns.fire()) {
            WorldVector way = FighterMath.towards(drone.craft.attitude().rotate(FighterMath.NOSE),
                    orders.shot().orElseThrow(), Math.toRadians(drone.craft.tuning().gimbal()));
            WorldVector v = FighterMath.plus(drone.craft.velocity(), way, drone.skill.shotSpeed());
            bolts.add(new Bolt(tick, drone.at, v, false, drone.skill.damage()));
            events.add(new FighterEvent(FighterEvent.Kind.DRONE_SHOT, drone.id, drone.at, v, 0));
        }
    }

    /** Where the pilot's two guns are, in her own axes from her centre: one on each side under the nose. */
    public static ModelVector muzzle(int shot) {
        return new ModelVector((shot & 1) == 0 ? 2.5 : -2.5, -1, 11);
    }

    private void shoot(long tick, Shot shot) {
        if (!guns.fire()) {
            return;
        }
        double clock = FighterMath.clamp(Double.isFinite(shot.viewTick()) ? shot.viewTick() : tick,
                tick - LATEST, tick);
        Optional<Mark> then = at(marks, clock);
        if (then.isEmpty()) {
            return;
        }
        Mark from = then.orElseThrow();
        WorldVector way = FighterMath.towards(craft.attitude().rotate(FighterMath.NOSE), shot.direction(),
                Math.toRadians(style.tuning().gimbal()) + DIRECTION_GRACE);
        fired++;
        bolts.add(new Bolt(clock, from.at().plus(craft.attitude().rotate(muzzle(muzzle++))),
                FighterMath.plus(craft.velocity(), way, FighterGuns.SHOT_SPEED), true, FighterGuns.DAMAGE));
    }

    private void flight(long tick) {
        for (Iterator<Bolt> it = bolts.iterator(); it.hasNext(); ) {
            Bolt bolt = it.next();
            WorldPoint next = bolt.at.plus(bolt.velocity.scaled(TICK));
            if (bolt.pilots ? hitsDrone(bolt, next) : hitsPilot(bolt, next)) {
                it.remove();
                continue;
            }
            bolt.at = next;
            bolt.clock = Math.min(tick, bolt.clock + 1);
            if (++bolt.age >= (bolt.pilots ? FighterGuns.SHOT_TICKS : DRONE_SHOT_TICKS)) {
                it.remove();
            }
        }
    }

    private boolean hitsDrone(Bolt bolt, WorldPoint next) {
        for (Drone drone : drones) {
            Optional<Mark> a = at(drone.marks, bolt.clock);
            if (a.isEmpty()) {
                continue;
            }
            WorldPoint from = a.orElseThrow().at();
            WorldPoint to = from.plus(a.orElseThrow().velocity().scaled(TICK));
            if (nearest(bolt.at.minus(from), next.minus(to)) > style.tuning().reach()) {
                continue;
            }
            hits++;
            drone.health -= bolt.damage;
            drone.pilot.struck();
            events.add(new FighterEvent(FighterEvent.Kind.HIT, drone.id, from, bolt.damage));
            if (drone.health <= 0) {
                kills++;
                drones.remove(drone);
                respawn = RESPAWN_TICKS;
                hull = Math.min(WHOLE, hull + 25);
                craft.charge(25);
                events.add(new FighterEvent(FighterEvent.Kind.KILL, drone.id, from, 0));
            }
            return true;
        }
        return false;
    }

    private boolean hitsPilot(Bolt bolt, WorldPoint next) {
        Optional<Mark> now = at(marks, bolt.clock);
        if (now.isEmpty() || safe > 0) {
            return false;
        }
        WorldPoint from = now.orElseThrow().at();
        WorldPoint to = from.plus(now.orElseThrow().velocity().scaled(TICK));
        if (nearest(bolt.at.minus(from), next.minus(to)) > DRONE_REACH) {
            return false;
        }
        sinceStruck = 0;
        double through = Math.max(0, bolt.damage - shield);
        shield = Math.max(0, shield - bolt.damage);
        hull -= through;
        events.add(new FighterEvent(FighterEvent.Kind.STRUCK, 0, bolt.at, bolt.velocity, bolt.damage));
        if (hull <= 0) {
            deaths++;
            hull = WHOLE;
            shield = WHOLE;
            safe = SAFE_TICKS;
            events.add(new FighterEvent(FighterEvent.Kind.DOWN, 0, from, 0));
            if (activity == FighterActivity.WAVES) {
                drones.clear();
                wave = 0;
                respawn = RESPAWN_TICKS;
            }
        }
        return true;
    }

    /** @return how near two things that each move in a straight line come, from their separation before and after */
    static double nearest(WorldVector before, WorldVector after) {
        WorldVector move = after.minus(before);
        double square = move.dot(move);
        double t = square < 1e-12 ? 0 : FighterMath.clamp(-before.dot(move) / square, 0, 1);
        return before.plus(move.scaled(t)).length();
    }

    private static int slot(long tick) {
        return (int) Math.floorMod(tick, (long) HISTORY);
    }

    private static Mark find(Mark[] marks, long tick) {
        Mark mark = marks[slot(tick)];
        return mark != null && mark.tick() == tick ? mark : null;
    }

    /** @return where it was between two ticks */
    private static Optional<Mark> at(Mark[] marks, double clock) {
        long whole = (long) Math.floor(clock);
        Mark a = find(marks, whole);
        if (a == null) {
            return Optional.empty();
        }
        double share = clock - whole;
        Mark b = share > 0 ? find(marks, whole + 1) : null;
        return Optional.of(b == null ? a : new Mark(whole, a.at().plus(b.at().minus(a.at()).scaled(share)),
                a.velocity(), a.attitude()));
    }
}
