package dev.voidcraft.adapter.fabric.client.fighter;

import dev.voidcraft.contract.fighter.FighterScene;
import dev.voidcraft.model.fighter.FighterActivity;
import dev.voidcraft.model.fighter.FighterCraft;
import dev.voidcraft.model.fighter.FighterEvent;
import dev.voidcraft.model.fighter.FighterGuns;
import dev.voidcraft.model.fighter.FighterMath;
import dev.voidcraft.model.fighter.RingCourse;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.Minecraft;

/** Everything in the arena that is not a real ship: drones, shots, rings, explosions, and the dust that shows speed. */
final class FighterSky {

    /** How near a drawn shot passes before it is drawn as striking; the server decides whether it did. */
    private static final double STRIKE = 4.5;
    /** Ticks a drone's shot flies, as the server flies it. */
    private static final int DRONE_SHOT_TICKS = 34;
    private static final int DUST = 260;
    private static final double DUST_BOX = 150;
    private static final int PILOT = 0x7FF0FF;
    private static final int ENEMY = 0xFF6A3C;
    private static final Random RANDOM = new Random();

    /** A drone as it is drawn this frame. */
    record Shown(int id, FighterActivity kind, WorldPoint at, WorldVector velocity, Rotation attitude, double health,
            boolean boosting) {
    }

    private static final class Bolt {
        private final double born;
        private final WorldPoint at;
        private final WorldVector velocity;
        private final boolean pilots;

        Bolt(double born, WorldPoint at, WorldVector velocity, boolean pilots) {
            this.born = born;
            this.at = at;
            this.velocity = velocity;
            this.pilots = pilots;
        }

        WorldPoint now(double clock) {
            return at.plus(velocity.scaled((clock - born) * 0.05));
        }
    }

    private static final class Spark {
        private WorldPoint at;
        private final WorldVector velocity;
        private final double life;
        private final double size;
        private final int rgb;
        /** A flash swells in place; a spark flies. */
        private final boolean flash;
        private double age;

        Spark(WorldPoint at, WorldVector velocity, double life, double size, int rgb, boolean flash) {
            this.at = at;
            this.velocity = velocity;
            this.life = life;
            this.size = size;
            this.rgb = rgb;
            this.flash = flash;
        }
    }

    private static final List<Bolt> BOLTS = new ArrayList<>();
    private static final List<Spark> SPARKS = new ArrayList<>();
    private static final List<WorldPoint> TRAIL = new ArrayList<>();
    private static final double[][] MOTES = new double[DUST][3];
    private static List<Shown> shown = List.of();
    private static List<RingCourse.Ring> rings = List.of();
    private static WorldPoint ringsAbout;
    private static int muzzle;
    private static double trailWait;

    private FighterSky() {
    }

    static void registerAll() {
        for (double[] mote : MOTES) {
            for (int i = 0; i < 3; i++) {
                mote[i] = RANDOM.nextDouble() * DUST_BOX;
            }
        }
        // Before the glass: a canopy hides what is drawn behind it after it.
        WorldRenderEvents.AFTER_ENTITIES.register(FighterSky::draw);
    }

    static void clear() {
        BOLTS.clear();
        SPARKS.clear();
        TRAIL.clear();
        shown = List.of();
    }

    static List<Shown> drones() {
        return shown;
    }

    static List<RingCourse.Ring> rings() {
        WorldPoint middle = FighterPilot.newest().middle();
        if (!middle.equals(ringsAbout)) {
            ringsAbout = middle;
            rings = RingCourse.round(middle);
        }
        return rings;
    }

    /** @return where to point so that a shot meets this drone, as a place in the world at this moment */
    static WorldPoint leadPoint(Shown drone) {
        return FighterPilot.at().plus(FighterMath.lead(drone.at().minus(FighterPilot.at()),
                drone.velocity().minus(FighterPilot.craft().velocity()), FighterGuns.SHOT_SPEED));
    }

    /** Fires one shot at what is under the crosshair. @return its direction */
    static WorldVector shoot() {
        FighterCraft craft = FighterPilot.craft();
        WorldPoint eye = FighterView.eye();
        WorldVector look = FighterPilot.aim().rotate(FighterMath.NOSE);
        // The crosshair is a line; the shot has to cross it somewhere. That is at the mark nearest to it.
        double range = 420;
        double nearest = Math.toRadians(9);
        for (Shown drone : shown) {
            WorldVector to = leadPoint(drone).minus(eye);
            double off = FighterMath.angle(to, look);
            if (off < nearest) {
                nearest = off;
                range = to.length();
            }
        }
        ModelVector gun = new ModelVector((muzzle++ & 1) == 0 ? 2.5 : -2.5, -1, 11);
        WorldPoint from = FighterPilot.at().plus(craft.attitude().rotate(gun));
        WorldVector way = FighterMath.towards(craft.attitude().rotate(FighterMath.NOSE),
                FighterMath.unit(eye.plus(look.scaled(range)).minus(from)), Math.toRadians(craft.tuning().gimbal()));
        BOLTS.add(new Bolt(FighterPilot.clock(), from,
                FighterMath.plus(craft.velocity(), way, FighterGuns.SHOT_SPEED), true));
        SPARKS.add(new Spark(from, craft.velocity(), 0.06, 1.6, PILOT, true));
        return way;
    }

    static void happened(FighterScene scene, FighterEvent event) {
        switch (event.kind()) {
            case DRONE_SHOT -> BOLTS.add(new Bolt(scene.tick(), event.at(), event.velocity(), false));
            case KILL -> explode(event.at(), 1);
            case STRUCK -> {
                BOLTS.stream().filter(bolt -> !bolt.pilots).min((a, b) -> Double.compare(
                        a.now(scene.tick()).distanceTo(event.at()), b.now(scene.tick()).distanceTo(event.at())))
                        .ifPresent(BOLTS::remove);
                burst(event.at(), FighterPilot.craft().velocity(), scene.shield() > 0 ? PILOT : ENEMY, 10);
            }
            case DOWN -> explode(FighterPilot.at(), 1.3);
            case RING -> {
                List<RingCourse.Ring> course = rings();
                RingCourse.Ring ring = course.get(Math.floorMod(event.subject(), course.size()));
                burst(ring.centre(), FighterPilot.craft().velocity(), 0xFFD860, 24);
            }
            default -> { }
        }
    }

    private static void burst(WorldPoint at, WorldVector carried, int rgb, int count) {
        for (int i = 0; i < count; i++) {
            SPARKS.add(new Spark(at, carried.plus(anyWay().scaled(20 + 40 * RANDOM.nextDouble())),
                    0.25 + 0.3 * RANDOM.nextDouble(), 0.35, rgb, false));
        }
    }

    private static void explode(WorldPoint at, double size) {
        SPARKS.add(new Spark(at, WorldVector.ZERO, 0.22, 22 * size, 0xFFFFFF, true));
        SPARKS.add(new Spark(at, WorldVector.ZERO, 0.8, 17 * size, 0xFF8A2A, true));
        for (int i = 0; i < 6; i++) {
            SPARKS.add(new Spark(at.plus(anyWay().scaled(5 * size)), anyWay().scaled(7),
                    0.5 + 0.6 * RANDOM.nextDouble(), 8 * size, i % 2 == 0 ? 0xFF5A1E : 0xFFC050, true));
        }
        for (int i = 0; i < 46; i++) {
            SPARKS.add(new Spark(at, anyWay().scaled(25 + 90 * RANDOM.nextDouble()),
                    0.6 + 0.9 * RANDOM.nextDouble(), 0.7 * size, i % 3 == 0 ? 0xFFF0B0 : 0xFF9040, false));
        }
    }

    private static WorldVector anyWay() {
        return FighterMath.unit(new WorldVector(RANDOM.nextGaussian(), RANDOM.nextGaussian(), RANDOM.nextGaussian()));
    }

    /** Moves everything to this frame's moment. */
    static void frame(double dt) {
        double clock = FighterPilot.clock();
        FighterScene a = FighterPilot.before(clock);
        FighterScene b = FighterPilot.after(clock);
        List<Shown> now = new ArrayList<>();
        for (FighterScene.Drone drone : a.drones()) {
            Optional<FighterScene.Drone> later = b == null ? Optional.empty()
                    : b.drones().stream().filter(d -> d.id() == drone.id()).findFirst();
            double share = b == null ? 0 : (clock - a.tick()) / (b.tick() - a.tick());
            WorldPoint at = later.map(d -> drone.at().plus(d.at().minus(drone.at()).scaled(share)))
                    .orElse(drone.at().plus(drone.velocity().scaled((clock - a.tick()) * 0.05)));
            now.add(new Shown(drone.id(), drone.kind(), at, drone.velocity(),
                    later.map(d -> FighterMath.between(drone.attitude(), d.attitude(), share))
                            .orElse(drone.attitude()), drone.health(), drone.boosting()));
        }
        shown = List.copyOf(now);
        for (Iterator<Bolt> it = BOLTS.iterator(); it.hasNext(); ) {
            Bolt bolt = it.next();
            double age = clock - bolt.born;
            if (age > (bolt.pilots ? FighterGuns.SHOT_TICKS : DRONE_SHOT_TICKS) || age < -20) {
                it.remove();
            } else if (bolt.pilots) {
                WorldPoint tip = bolt.now(clock);
                WorldPoint tail = bolt.now(clock - dt * 20);
                for (Shown drone : shown) {
                    if (apart(drone.at(), tail, tip) < STRIKE) {
                        burst(tip, drone.velocity(), 0xFFE0A0, 7);
                        SPARKS.add(new Spark(tip, drone.velocity(), 0.12, 3.5, 0xFFFFFF, true));
                        it.remove();
                        break;
                    }
                }
            } else if (bolt.now(clock).distanceTo(FighterPilot.at()) < 16) {
                FighterSounds.near();
            }
        }
        for (Iterator<Spark> it = SPARKS.iterator(); it.hasNext(); ) {
            Spark spark = it.next();
            spark.age += dt;
            spark.at = spark.at.plus(spark.velocity.scaled(dt));
            if (spark.age >= spark.life) {
                it.remove();
            }
        }
        trailWait += dt;
        if (trailWait > 0.03) {
            trailWait = 0;
            TRAIL.add(FighterPilot.at().plus(FighterPilot.craft().attitude().rotate(new ModelVector(0, 0, -11))));
            if (TRAIL.size() > 22) {
                TRAIL.remove(0);
            }
        }
    }

    private static double apart(WorldPoint p, WorldPoint from, WorldPoint to) {
        WorldVector line = to.minus(from);
        double square = line.dot(line);
        double share = square < 1e-9 ? 0 : FighterMath.clamp(p.minus(from).dot(line) / square, 0, 1);
        return p.distanceTo(from.plus(line.scaled(share)));
    }

    private static void draw(WorldRenderContext context) {
        if (!FighterPilot.active() || context.camera() != Minecraft.getInstance().gameRenderer.getMainCamera()) {
            return;
        }
        var position = context.camera().getPosition();
        WorldPoint eye = new WorldPoint(position.x, position.y, position.z);
        double limit = Math.max(48, Minecraft.getInstance().gameRenderer.getRenderDistance() * 2.2);
        FighterDraw draw = new FighterDraw(context.matrixStack().last().pose(), eye, limit);
        double clock = FighterPilot.clock();

        draw.begin(false);
        shown.stream().sorted((p, q) -> Double.compare(q.at().distanceTo(eye), p.at().distanceTo(eye)))
                .forEach(drone -> DroneShape.draw(draw, drone));
        if (FighterView.mode() == FighterView.Mode.COCKPIT) {
            cockpit(draw);
        }
        draw.end();

        draw.begin(true);
        dust(draw, eye);
        if (FighterPilot.newest().activity() == FighterActivity.RINGS) {
            course(draw);
        }
        for (Shown drone : shown) {
            WorldPoint tail = drone.at().plus(drone.attitude().rotate(new ModelVector(0, 0, -4)));
            double reach = drone.boosting() ? 16 : 7;
            draw.glow(tail, drone.boosting() ? 4 : 2.6, DroneShape.colour(drone.kind()), 0.8);
            draw.streak(tail, tail.plus(drone.attitude().rotate(FighterMath.NOSE).scaled(-reach)), 1.8,
                    DroneShape.colour(drone.kind()), 0.8, 0);
            // A far drone is a few pixels: a light on it keeps it findable without giving away which way it turns.
            double far = drone.at().distanceTo(eye);
            draw.glow(drone.at(), 2 + far * 0.008, DroneShape.colour(drone.kind()),
                    FighterMath.clamp(far / 900, 0, 0.5));
        }
        for (Bolt bolt : BOLTS) {
            double age = clock - bolt.born;
            if (age < 0) {
                continue;
            }
            WorldPoint tip = bolt.now(clock);
            // Its tail lies along the way it goes as the pilot sees it, not as somebody standing still would.
            WorldVector seen = bolt.velocity.minus(FighterPilot.craft().velocity());
            WorldPoint tail = tip.plus(FighterMath.unit(seen).scaled(-Math.min(bolt.pilots ? 13 : 9,
                    seen.length() * age * 0.05)));
            int rgb = bolt.pilots ? PILOT : ENEMY;
            draw.streak(tail, tip, bolt.pilots ? 0.9 : 1.5, rgb, 0, 0.9);
            draw.streak(tail, tip, bolt.pilots ? 0.3 : 0.5, 0xFFFFFF, 0, 1);
            draw.glow(tip, bolt.pilots ? 1 : 2.2, rgb, 0.8);
        }
        for (Spark spark : SPARKS) {
            double left = 1 - spark.age / spark.life;
            if (spark.flash) {
                draw.glow(spark.at, spark.size * (1 - 0.6 * left), spark.rgb, left);
            } else {
                draw.streak(spark.at.plus(spark.velocity.scaled(-0.05)), spark.at, spark.size, spark.rgb, 0, left);
            }
        }
        trail(draw);
        draw.end();
    }

    /**
     * The canopy's frame and the top of the dash, close round the seat and fixed to the hull. The pilot's head follows
     * the aim, so the frame slides across the view as she catches up: how far she has still to turn can be seen.
     */
    private static void cockpit(FighterDraw draw) {
        int dark = 0x12181D;
        int edge = 0x2F454F;
        for (int side = -1; side <= 1; side += 2) {
            draw.quad(seat(side * 1.22, -0.5, 0.85), seat(side * 1.13, -0.5, 0.88), seat(side * 0.60, 0.74, 0.88),
                    seat(side * 0.67, 0.74, 0.85), dark, 1);
            draw.quad(seat(side * 1.13, -0.5, 0.88), seat(side * 1.115, -0.5, 0.88), seat(side * 0.588, 0.74, 0.88),
                    seat(side * 0.60, 0.74, 0.88), edge, 1);
        }
        draw.quad(seat(-0.67, 0.74, 0.85), seat(0.67, 0.74, 0.85), seat(0.60, 0.67, 0.88), seat(-0.60, 0.67, 0.88),
                dark, 1);
        draw.quad(seat(-0.60, 0.67, 0.88), seat(0.60, 0.67, 0.88), seat(0.59, 0.658, 0.88), seat(-0.59, 0.658, 0.88),
                edge, 1);
        draw.quad(seat(-1.25, -0.72, 0.7), seat(1.25, -0.72, 0.7), seat(0.78, -0.53, 1.02), seat(-0.78, -0.53, 1.02),
                dark, 1);
        draw.quad(seat(-0.78, -0.53, 1.02), seat(0.78, -0.53, 1.02), seat(0.77, -0.517, 1.02),
                seat(-0.77, -0.517, 1.02), 0x3FB8D8, 1);
    }

    /** @return a place by the pilot's head: metres to port, up and ahead of it */
    private static WorldPoint seat(double left, double up, double ahead) {
        ModelVector head = FighterPilot.seatEye();
        return FighterPilot.at().plus(FighterPilot.craft().attitude().rotate(
                new ModelVector(head.x() + left, head.y() + up, head.z() + ahead)));
    }

    private static void dust(FighterDraw draw, WorldPoint eye) {
        FighterCraft craft = FighterPilot.craft();
        WorldVector v = craft.velocity();
        double speed = v.length();
        double seconds = craft.boosting() ? 0.085 : 0.03;
        for (double[] mote : MOTES) {
            WorldPoint at = new WorldPoint(eye.x() + wrapped(mote[0] - eye.x()), eye.y() + wrapped(mote[1] - eye.y()),
                    eye.z() + wrapped(mote[2] - eye.z()));
            double far = at.distanceTo(eye);
            double alpha = FighterMath.clamp(1 - far / (DUST_BOX / 2), 0, 1) * FighterMath.clamp(far / 12 - 0.4, 0, 1)
                    * (0.35 + 0.4 * Math.min(1, speed / 100));
            if (alpha > 0.02) {
                WorldVector half = speed < 3 ? new WorldVector(0, 0.06, 0) : v.scaled(seconds / 2);
                draw.streak(at.plus(half.scaled(-1)), at.plus(half), 0.1, 0xCFE8FF, alpha, alpha);
            }
        }
    }

    private static double wrapped(double value) {
        return value - DUST_BOX * Math.floor(value / DUST_BOX + 0.5);
    }

    private static void course(FighterDraw draw) {
        int next = FighterPilot.newest().score().nextRing();
        List<RingCourse.Ring> course = rings();
        for (int i = 0; i < course.size(); i++) {
            int ahead = Math.floorMod(i - next, course.size());
            int rgb = ahead == 0 ? 0xFFC83C : ahead == 1 ? 0x58D8FF : 0x2C6C90;
            hoop(draw, course.get(i), rgb, ahead == 0 ? 0.95 : ahead == 1 ? 0.6 : 0.3);
        }
    }

    private static void hoop(FighterDraw draw, RingCourse.Ring ring, int rgb, double alpha) {
        WorldVector face = ring.facing();
        WorldVector x = FighterMath.unit(new WorldVector(0, 1, 0).cross(face));
        WorldVector y = face.cross(x);
        int sides = 32;
        for (int i = 0; i < sides; i++) {
            double a = 2 * Math.PI * i / sides;
            double b = 2 * Math.PI * (i + 1) / sides;
            WorldVector p = x.scaled(Math.cos(a)).plus(y.scaled(Math.sin(a)));
            WorldVector q = x.scaled(Math.cos(b)).plus(y.scaled(Math.sin(b)));
            double in = RingCourse.RADIUS;
            double out = in + 1.4;
            draw.quad(ring.centre().plus(p.scaled(in)), ring.centre().plus(q.scaled(in)),
                    ring.centre().plus(q.scaled(out)), ring.centre().plus(p.scaled(out)), rgb, alpha);
            WorldVector deep = face.scaled(1.2);
            draw.quad(ring.centre().plus(p.scaled(in)).plus(deep), ring.centre().plus(q.scaled(in)).plus(deep),
                    ring.centre().plus(q.scaled(in)).plus(deep.scaled(-1)),
                    ring.centre().plus(p.scaled(in)).plus(deep.scaled(-1)), rgb, alpha * 0.6);
        }
    }

    private static void trail(FighterDraw draw) {
        if (FighterView.mode().inside() || TRAIL.isEmpty()) {
            return;
        }
        FighterCraft craft = FighterPilot.craft();
        boolean boost = craft.boosting();
        int rgb = boost ? 0x9FE8FF : 0x4FA8FF;
        double flare = boost ? 1 : 0.35 + 0.4 * craft.speed() / craft.tuning().max();
        for (double side : new double[] {-2.6, 2.6}) {
            WorldVector over = craft.attitude().rotate(new ModelVector(side, 0, 0));
            WorldPoint at = FighterPilot.at().plus(craft.attitude().rotate(new ModelVector(side, 0, -11)));
            draw.glow(at, 1.5 + 1.6 * flare, rgb, 0.7 * flare);
            draw.streak(at, at.plus(craft.attitude().rotate(FighterMath.NOSE).scaled(-3 - 9 * flare)),
                    1.1 + flare, rgb, 0.8 * flare, 0);
            for (int i = 1; i < TRAIL.size(); i++) {
                double age = (double) i / TRAIL.size();
                draw.streak(TRAIL.get(i - 1).plus(over), TRAIL.get(i).plus(over), 0.5, rgb,
                        0.3 * flare * (age - 1.0 / TRAIL.size()), 0.3 * flare * age);
            }
        }
    }
}
