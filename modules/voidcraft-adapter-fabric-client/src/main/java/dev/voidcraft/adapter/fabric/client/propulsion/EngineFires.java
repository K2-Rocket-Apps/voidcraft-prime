package dev.voidcraft.adapter.fabric.client.propulsion;

import dev.voidcraft.client.propulsion.ThrusterPlumeEffects.Plume;
import dev.voidcraft.model.propulsion.ActuatorPlumeSample;
import dev.voidcraft.model.space.ModelPoint;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * What every engine in view is doing over time: when it lit, how its thrust climbs, when it last jumped, when it was cut
 * and how hot its throat still is.
 *
 * <p>The server says a few times a second how hard each engine burns. A fire drawn straight from that would switch on,
 * step and switch off. This turns it into one that lights, surges and dies, and never makes one up: a fire begins only
 * for an engine the server says is burning.
 *
 * <p>Pure and single-threaded: the render thread owns one, and gives it the time.
 */
final class EngineFires {

    /** How long the flame of an engine that was cut is still flying off, seconds. */
    static final double GONE_SECONDS = 1.1;
    /** The most fires kept for one ship, burning and cooling together. */
    static final int MOST = 32;

    private static final double CLIMB_SECONDS = 0.07;
    private static final double EASE_SECONDS = 0.16;
    private static final double WARM_SECONDS = 0.7;
    private static final double COOL_SECONDS = 1.3;
    /** An engine lit again this soon after it was cut never quite went out. */
    private static final double RELIT_SECONDS = 0.12;
    private static final double JUMP = 0.18;
    private static final double COLD = 0.03;
    /** A gap this long between two frames is not one the fire was watched through. */
    private static final double UNSEEN_SECONDS = 1.0;

    /**
     * One engine's fire now.
     *
     * @param sample the last the server said of it
     * @param thrust how hard it burns, eased, {@code [0, 1]}
     * @param age seconds since it lit
     * @param cut seconds since it was cut, or -1 while it burns
     * @param heat how hot its throat is, {@code [0, 1]}
     * @param since seconds since its thrust last jumped
     * @param jump how far it jumped, {@code [0, 1]}
     * @param seed its own number, {@code [0, 1)}, so no two burn alike
     */
    record Fire(ActuatorPlumeSample sample, double thrust, double age, double cut, double heat, double since,
            double jump, float seed) {

        /** Whether there is still a flame, and not only a hot throat. */
        boolean flame() {
            return cut < GONE_SECONDS;
        }
    }

    private static final class Engine {
        private ActuatorPlumeSample sample;
        private double thrust;
        private double target;
        private double lit;
        private double cut = -1.0;
        private double heat;
        private double jumped;
        private double jump;
    }

    private static final class Ship {
        private final Map<ModelPoint, Engine> engines = new HashMap<>();
        private ModelPoint anchor;
        private double seen;
    }

    private final Map<Long, Ship> ships = new HashMap<>();

    /**
     * Takes in what one ship burns this frame.
     *
     * @param id the ship
     * @param anchor what her engines' places are measured from; when it changes, they are other engines
     * @param burning the engines the server says burn, empty for none
     * @param now seconds
     */
    void observe(long id, ModelPoint anchor, List<Plume> burning, double now) {
        Ship ship = ships.get(id);
        if (ship == null && burning.isEmpty()) {
            return;
        }
        boolean fresh = ship == null || !ship.anchor.equals(anchor) || now < ship.seen
                || now - ship.seen > UNSEEN_SECONDS;
        if (fresh) {
            ship = new Ship();
            ship.anchor = anchor;
            ship.seen = now;
            ships.put(id, ship);
        }
        double step = now - ship.seen;
        ship.seen = now;
        ship.engines.values().forEach(engine -> engine.target = 0.0);
        for (Plume plume : burning) {
            burn(ship, plume.sample(), now, fresh);
        }
        for (Iterator<Engine> all = ship.engines.values().iterator(); all.hasNext();) {
            Engine engine = all.next();
            if (engine.target == 0.0 && engine.cut < 0.0) {
                engine.cut = now;
            }
            // A cut flame keeps the strength it was cut at: the picture takes it away from the root.
            if (engine.cut < 0.0) {
                double ease = engine.target > engine.thrust ? CLIMB_SECONDS : EASE_SECONDS;
                engine.thrust += (engine.target - engine.thrust) * (1.0 - Math.exp(-step / ease));
                engine.heat += (engine.thrust - engine.heat) * (1.0 - Math.exp(-step / WARM_SECONDS));
            } else {
                engine.heat *= Math.exp(-step / COOL_SECONDS);
            }
            if (engine.cut >= 0.0 && now - engine.cut >= GONE_SECONDS && engine.heat < COLD) {
                all.remove();
            }
        }
        while (ship.engines.size() > MOST) {
            ship.engines.values().remove(ship.engines.values().stream()
                    .min(Comparator.comparingDouble((Engine engine) -> engine.cut < 0.0 ? 1.0 + engine.thrust
                            : engine.heat)).orElseThrow());
        }
        if (ship.engines.isEmpty()) {
            ships.remove(id);
        }
    }

    private static void burn(Ship ship, ActuatorPlumeSample sample, double now, boolean fresh) {
        Engine engine = ship.engines.computeIfAbsent(sample.position(), at -> new Engine());
        double target = sample.magnitude();
        if (engine.sample == null || engine.cut >= 0.0 && now - engine.cut > RELIT_SECONDS) {
            // One already burning when its ship came into view does not light up for the occasion.
            engine.lit = fresh ? now - 10.0 : now;
            engine.thrust = fresh ? target : 0.6 * target;
            engine.heat = fresh ? target : engine.heat;
            engine.jumped = fresh ? now - 10.0 : now;
            engine.jump = target;
        } else if (target - engine.thrust > JUMP && now - engine.jumped > 0.3) {
            engine.jumped = now;
            engine.jump = target - engine.thrust;
        }
        engine.cut = -1.0;
        engine.sample = sample;
        engine.target = target;
    }

    /** One ship's fires now, in no order. */
    List<Fire> of(long id) {
        Ship ship = ships.get(id);
        if (ship == null) {
            return List.of();
        }
        List<Fire> fires = new ArrayList<>(ship.engines.size());
        for (Map.Entry<ModelPoint, Engine> entry : ship.engines.entrySet()) {
            Engine engine = entry.getValue();
            fires.add(new Fire(engine.sample, engine.thrust, ship.seen - engine.lit,
                    engine.cut < 0.0 ? -1.0 : ship.seen - engine.cut, engine.heat, ship.seen - engine.jumped,
                    engine.jump, seed(entry.getKey())));
        }
        return fires;
    }

    /** The ships with a fire or a hot engine, and what each one's places are measured from. */
    Map<Long, ModelPoint> ships() {
        Map<Long, ModelPoint> anchors = new HashMap<>();
        ships.forEach((id, ship) -> anchors.put(id, ship.anchor));
        return anchors;
    }

    void forget(long id) {
        ships.remove(id);
    }

    void clear() {
        ships.clear();
    }

    private static float seed(ModelPoint at) {
        int mixed = at.hashCode() * 0x9E3779B9;
        return (mixed >>> 8) / (float) (1 << 24);
    }
}
