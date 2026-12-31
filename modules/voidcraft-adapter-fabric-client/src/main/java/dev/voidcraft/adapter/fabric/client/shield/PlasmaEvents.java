package dev.voidcraft.adapter.fabric.client.shield;

import dev.voidcraft.model.projectile.ImpactEffectStyle;
import dev.voidcraft.model.shield.ShieldBubbleShape;
import dev.voidcraft.model.shield.ShieldBubbleSpec;
import dev.voidcraft.model.shield.ShieldHitSource;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.weapon.WeaponTracerStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.joml.Matrix4f;
import org.joml.Vector3d;

/**
 * What the Plasma shield is in the middle of showing, ship by ship.
 *
 * <p>The effect store keeps one event for each face and starts it again at every hit, which is right for a state and
 * wrong for an animation: the last flare would be cut off each time the next shot landed. So this watches the store's
 * bubbles and gives each hit it sees begin a life of its own. A hit runs to its end whatever comes after it; shots that
 * keep landing on one spot become a single wound that is held open, and cools when they stop; a fall and a recovery run
 * once for the whole bubble. It never shows anything the store did not: no event, nothing to draw.
 *
 * <p>A hit also keeps what struck it and how hard. The shader gives every weapon a reaction of its own, in the weapon's
 * own colour, and the energy of the hit decides how deep, how wide and how bright it is.
 *
 * <p>For the shader each is a matrix, its columns
 *
 * <ol>
 *   <li>where on the bubble it is (a direction from the middle) and its kind, 0 a hit, 1 a fall, 2 a recovery, 3
 *       strain;
 *   <li>its age in seconds, its reach in metres, its power, and how far a beam is holding it open;
 *   <li>the weapon's colour, and in one number what struck it (whole, as {@link ShieldHitSource#wireId}) and a seed for
 *       its pattern (the rest);
 *   <li>the field's colour, and how much of it is left as it goes out.
 * </ol>
 *
 * <p>Free of Minecraft; one thread only.
 */
final class PlasmaEvents {

    /** How many events of one ship the shader lights at once: {@code Hit0} to {@code Hit11}. */
    static final int MOST = 12;
    /** How long a hit, a fall and a recovery are seen, seconds. */
    static final double HIT_SECONDS = 2.6;
    /** How long a Nullstar draws the skin in before it bursts, seconds; the shaders wait as long. */
    static final double DRAWN_SECONDS = 0.8;
    static final double FALL_SECONDS = 3.2;
    static final double BACK_SECONDS = 2.4;
    /** Shots on one spot closer together than this hold one wound open; seconds. */
    static final double HOLD_SECONDS = 0.6;
    /** The share of an event's life in which it goes out, seconds. */
    private static final double GOING_SECONDS = 0.7;
    /** Hits nearer to each other than this share of the way round the ship are on one spot. */
    private static final double SPOT = 0.10;
    /** How much brighter a hit has to have become since the last frame to have been struck again. */
    private static final double STRUCK = 0.02;
    /** The plasma spreads somewhat past what the store lights. */
    private static final double SPREAD = 1.3;

    private final Map<Long, Ship> ships = new TreeMap<>();
    private int seeds;

    private static final class Ship {
        private final List<Event> events = new ArrayList<>();
        private final List<Matrix4f> strains = new ArrayList<>();
        private double seen = Double.NaN;
    }

    private static final class Event {
        private final ShieldBubbleSpec.Kind kind;
        private final ShieldRegion region;
        private final ShieldHitSource source;
        private final double start;
        private final float seed;
        private ModelVector at;
        private double struck;
        private double lastSeen;
        private double power;
        private double powerNow;
        private double level;
        private double levelNow;
        private double held;
        private boolean holding;
        private float reach;
        private int own;
        private int field;

        private Event(ShieldBubbleSpec.Kind kind, ShieldRegion region, ShieldHitSource source, double level,
                ModelVector at, double now, float seed) {
            this.kind = kind;
            this.source = source;
            this.region = region;
            this.start = now;
            this.struck = now;
            this.lastSeen = now;
            this.at = at;
            this.seed = seed;
            this.level = level;
            this.levelNow = level;
        }

        private double end() {
            return switch (kind) {
                case COLLAPSE -> start + FALL_SECONDS;
                case RECOVERY -> start + BACK_SECONDS;
                default -> struck + HIT_SECONDS + (source == ShieldHitSource.NULLSTAR ? DRAWN_SECONDS : 0.0);
            };
        }

        /** What is lost if it is dropped. */
        private double weight(double now) {
            return kind == ShieldBubbleSpec.Kind.IMPACT ? power * Math.exp(start - now) + held : 10.0;
        }
    }

    /** Half way round a bubble, metres: that of a ball of the same volume. */
    static double girth(ShieldBubbleShape shape) {
        return Math.PI * Math.cbrt(shape.radii().x() * shape.radii().y() * shape.radii().z());
    }

    /**
     * Takes in what the store shows of one ship this frame. To be called every frame for a ship it holds, with no
     * specs when the store has none.
     *
     * @param ship the ship
     * @param shape her bubble
     * @param specs her live events
     * @param now the clock, seconds
     */
    void observe(long ship, ShieldBubbleShape shape, List<ShieldBubbleSpec> specs, double now) {
        if (specs.isEmpty() && !ships.containsKey(ship)) {
            return;
        }
        Ship state = ships.computeIfAbsent(ship, id -> new Ship());
        double past = Double.isNaN(state.seen) ? 0.0 : Math.max(0.0, now - state.seen);
        state.seen = now;
        state.strains.clear();
        state.events.forEach(event -> {
            event.levelNow = 0.0;
            event.powerNow = 0.0;
        });
        List<Event> begun = new ArrayList<>();
        for (ShieldBubbleSpec spec : specs) {
            if (spec.intensity() <= 0.0) {
                continue;
            }
            ModelVector at = shape.direction(shape.impactPoint(spec.origin(), spec.region()));
            switch (spec.kind()) {
                case STRAIN -> state.strains.add(pack(at, 3, 0.0, reach(shape, spec), spec.intensity(), 0.0,
                        spec.originArgb(), ShieldHitSource.OTHER, 0.0f, spec.fieldArgb(), 1.0));
                case IMPACT -> hit(state, begun, shape, spec, at, now);
                case COLLAPSE, RECOVERY -> whole(state, begun, shape, spec, at, now);
            }
        }
        for (Event event : state.events) {
            if (event.kind == ShieldBubbleSpec.Kind.IMPACT) {
                struckAgain(event, begun, now);
                double to = event.holding && now - event.struck <= HOLD_SECONDS ? 1.0 : 0.0;
                event.held += (to - event.held) * (1.0 - Math.exp(-past * (to > event.held ? 9.0 : 2.6)));
            }
        }
        state.events.addAll(begun);
        state.events.removeIf(event -> now >= event.end() && now - event.lastSeen > HOLD_SECONDS);
        while (state.events.size() + state.strains.size() > MOST && !state.events.isEmpty()) {
            Event least = state.events.get(0);
            for (Event event : state.events) {
                if (event.weight(now) < least.weight(now)) {
                    least = event;
                }
            }
            state.events.remove(least);
        }
        if (state.events.isEmpty() && state.strains.isEmpty()) {
            ships.remove(ship);
        }
    }

    private void hit(Ship state, List<Event> begun, ShieldBubbleShape shape, ShieldBubbleSpec spec, ModelVector at,
            double now) {
        Event same = null;
        double near = SPOT * girth(shape);
        for (List<Event> each : List.of(state.events, begun)) {
            for (Event event : each) {
                // The newest on the spot: an older one there is only cooling.
                if (event.kind == spec.kind() && event.region == spec.region()
                        && event.source == spec.source() && metres(shape, event.at, at) <= near) {
                    same = event;
                }
            }
        }
        if (same == null) {
            same = new Event(spec.kind(), spec.region(), spec.source(), spec.intensity(), at, now, seed());
            same.power = power(spec);
            begun.add(same);
        }
        same.at = at;
        same.lastSeen = now;
        same.levelNow = Math.max(same.levelNow, spec.intensity());
        same.powerNow = Math.max(same.powerNow, power(spec));
        same.reach = Math.max(same.reach, reach(shape, spec));
        same.own = colour(spec);
        same.field = spec.fieldArgb();
    }

    private void struckAgain(Event event, List<Event> begun, double now) {
        boolean again = event.levelNow > event.level + STRUCK;
        event.level = event.levelNow;
        if (!again) {
            return;
        }
        if (now - event.struck <= HOLD_SECONDS) {
            event.holding = true;
            event.struck = now;
            event.power = Math.max(event.power, event.powerNow);
            return;
        }
        // Struck after a rest: a hit of its own, and the old one goes on cooling under it.
        Event next = new Event(event.kind, event.region, event.source, event.levelNow, event.at, now, seed());
        next.power = event.powerNow;
        next.reach = event.reach;
        next.own = event.own;
        next.field = event.field;
        begun.add(next);
    }

    /**
     * A fall flickers in the store, so it is the same fall until it has been gone a while. It is the whole bubble's, so
     * it reaches half way round: the shaders divide by an event's reach, and the hull is lit by it.
     */
    private void whole(Ship state, List<Event> begun, ShieldBubbleShape shape, ShieldBubbleSpec spec, ModelVector at,
            double now) {
        for (List<Event> each : List.of(state.events, begun)) {
            for (Event event : each) {
                if (event.kind == spec.kind() && (event.region == spec.region() || now - event.start < 1.0)) {
                    if (event.region == spec.region()) {
                        event.lastSeen = now;
                    }
                    return;
                }
            }
        }
        Event event = new Event(spec.kind(), spec.region(), ShieldHitSource.OTHER, 1.0, at, now, seed());
        event.power = 1.0;
        event.reach = (float) girth(shape);
        event.own = spec.originArgb();
        event.field = spec.fieldArgb();
        begun.add(event);
    }

    /**
     * @param ship the ship
     * @param now the clock, seconds
     * @return what the shader is to draw of her, strain first
     */
    List<Matrix4f> live(long ship, double now) {
        Ship state = ships.get(ship);
        if (state == null) {
            return List.of();
        }
        List<Matrix4f> out = new ArrayList<>(state.strains);
        for (Event event : state.events) {
            double left = Math.min(1.0, (event.end() - now) / GOING_SECONDS);
            if (left > 0.0) {
                out.add(pack(event.at, kind(event.kind), now - event.start, event.reach, event.power,
                        event.held * (0.35 + 0.65 * Math.min(1.0, event.power)), event.own, event.source, event.seed,
                        event.field, left));
            }
        }
        return out;
    }

    /** @return the ships it still has something to show of */
    Set<Long> ships() {
        return Set.copyOf(ships.keySet());
    }

    /** Drops every ship not observed for a while: one out of sight, or gone. */
    void forgetUnseen(double now) {
        ships.values().removeIf(ship -> now - ship.seen > FALL_SECONDS);
    }

    /**
     * Drops everything of one ship at once: one kept out of this client's frame (ADR-0148), whose hits must not still
     * be cooling, or begin again, when she is seen once more.
     *
     * @param ship the ship
     */
    void forget(long ship) {
        ships.remove(ship);
    }

    void clear() {
        ships.clear();
    }

    private float seed() {
        seeds = (seeds + 1) % 89;
        return 0.011f * seeds + 0.007f;
    }

    private static float reach(ShieldBubbleShape shape, ShieldBubbleSpec spec) {
        double harder = named(spec) ? 0.6 + 0.8 * spec.energy() : 1.0;
        return (float) (Math.min(1.0, spec.reachFraction() * SPREAD * harder) * girth(shape));
    }

    private static boolean named(ShieldBubbleSpec spec) {
        return spec.kind() == ShieldBubbleSpec.Kind.IMPACT && spec.source() != ShieldHitSource.OTHER;
    }

    /** How hard a hit shows: by its energy where the server said what it was, else as bright as the store has it. */
    private static double power(ShieldBubbleSpec spec) {
        return named(spec) ? 0.35 + 0.85 * spec.energy() : spec.intensity();
    }

    /** The weapon's own colour, as its shot is drawn; a warhead's is that of its fire. */
    private static int colour(ShieldBubbleSpec spec) {
        return switch (spec.source()) {
            case OTHER -> spec.originArgb();
            case BEAM -> WeaponTracerStyle.beamDefaults().glowColorArgb();
            case PHASER -> WeaponTracerStyle.phaserDefaults().glowColorArgb();
            case SPINAL -> WeaponTracerStyle.spinalDefaults().glowColorArgb();
            case NULLSTAR -> WeaponTracerStyle.nullstarDefaults().glowColorArgb();
            case TORPEDO -> ImpactEffectStyle.EXPLOSION_OUTER_COLOR_ARGB;
            case MISSILE -> 0xFFFFA23C;
            case FLAK -> 0xFFFFB347;
            case COLLISION -> 0xFFFF6A2A;
        };
    }

    private static double metres(ShieldBubbleShape shape, ModelVector a, ModelVector b) {
        return new Vector3d((a.x() - b.x()) * shape.radii().x(), (a.y() - b.y()) * shape.radii().y(),
                (a.z() - b.z()) * shape.radii().z()).length();
    }

    private static float kind(ShieldBubbleSpec.Kind kind) {
        return switch (kind) {
            case IMPACT -> 0;
            case COLLAPSE -> 1;
            case RECOVERY -> 2;
            case STRAIN -> 3;
        };
    }

    private static Matrix4f pack(ModelVector at, float kind, double age, float reach, double power, double held,
            int own, ShieldHitSource source, float seed, int field, double left) {
        return new Matrix4f(
                (float) at.x(), (float) at.y(), (float) at.z(), kind,
                (float) age, reach, (float) power, (float) held,
                part(own, 16), part(own, 8), part(own, 0), source.wireId() + seed,
                part(field, 16), part(field, 8), part(field, 0), (float) left);
    }

    private static float part(int argb, int shift) {
        return ((argb >> shift) & 0xFF) / 255.0f;
    }
}
