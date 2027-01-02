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
import java.util.function.Function;

/**
 * What every engine in view is doing over time: when it lit, how its thrust climbs, when it last jumped and how hot its
 * throat has burned.
 *
 * <p>The server says a few times a second how hard each engine burns. A fire drawn straight from that would switch on,
 * step. This turns it into one that lights and surges, and never makes one up: there is a fire only for an engine the
 * server says is burning, and the frame after it stops saying so there is none, neither flame nor hot throat.
 *
 * <p>Pure and single-threaded: the render thread owns one, and gives it the time.
 */
final class EngineFires {

    /** Seconds to remember a ship with all engines off so its next burn starts with ignition. */
    static final double DARK_SECONDS = 600.0;
    /** The most engines kept for one ship. */
    static final int MOST = 32;

    private static final double WARM_SECONDS = 0.7;
    /** An engine lit again this soon after it was cut never quite went out. */
    private static final double RELIT_SECONDS = 0.12;
    private static final double JUMP = 0.18;
    /** A gap this long between two frames is not one the fire was watched through. */
    private static final double UNSEEN_SECONDS = 1.0;

    /**
     * One engine's fire now.
     *
     * @param sample the last the server said of it
     * @param thrust how hard it burns, eased, {@code [0, 1]}
     * @param age seconds since it lit
     * @param heat how hot its throat is, {@code [0, 1]}
     * @param since seconds since its thrust last jumped
     * @param jump how far it jumped, {@code [0, 1]}
     * @param seed its own number, {@code [0, 1)}, so no two burn alike
     */
    record Fire(ActuatorPlumeSample sample, double thrust, double age, double heat, double since, double jump,
            float seed) {
    }

    private static final class Engine {
        private ActuatorPlumeSample sample;
        private EngineLook.Act act;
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
        private double burned;
    }

    private final Map<Long, Ship> ships = new HashMap<>();

    /**
     * Takes in what one ship burns this frame.
     *
     * @param id the ship
     * @param anchor what her engines' places are measured from; when it changes, they are other engines
     * @param burning the engines the server says burn, empty for none
     * @param acts how each of them lives
     * @param now seconds
     */
    void observe(long id, ModelPoint anchor, List<Plume> burning,
            Function<ActuatorPlumeSample, EngineLook.Act> acts, double now) {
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
            ship.burned = now;
            ships.put(id, ship);
        }
        double step = now - ship.seen;
        ship.seen = now;
        ship.engines.values().forEach(engine -> engine.target = 0.0);
        for (Plume plume : burning) {
            burn(ship, plume.sample(), acts.apply(plume.sample()), now, fresh);
        }
        for (Iterator<Engine> all = ship.engines.values().iterator(); all.hasNext();) {
            Engine engine = all.next();
            if (engine.target == 0.0 && engine.cut < 0.0) {
                engine.cut = now;
            }
            if (engine.cut < 0.0) {
                double ease = engine.target > engine.thrust ? engine.act.climb : engine.act.ease;
                engine.thrust += (engine.target - engine.thrust) * (1.0 - Math.exp(-step / ease));
                engine.heat += (engine.thrust - engine.heat) * (1.0 - Math.exp(-step / WARM_SECONDS));
            } else if (now - engine.cut > RELIT_SECONDS) {
                all.remove();
            }
        }
        while (ship.engines.size() > MOST) {
            ship.engines.values().remove(ship.engines.values().stream()
                    .min(Comparator.comparingDouble((Engine engine) -> engine.cut < 0.0 ? engine.thrust : -1.0))
                    .orElseThrow());
        }
        if (!ship.engines.isEmpty()) {
            ship.burned = now;
        } else if (now - ship.burned > DARK_SECONDS) {
            ships.remove(id);
        }
    }

    private static void burn(Ship ship, ActuatorPlumeSample sample, EngineLook.Act act, double now,
            boolean fresh) {
        Engine engine = ship.engines.computeIfAbsent(sample.position(), at -> new Engine());
        double target = sample.magnitude();
        if (engine.sample == null || engine.cut >= 0.0 && now - engine.cut > RELIT_SECONDS) {
            // One already burning when its ship came into view does not light up for the occasion.
            engine.lit = fresh ? now - 10.0 : now;
            engine.thrust = fresh ? target : act.first * target;
            engine.heat = fresh ? target : 0.0;
            engine.jumped = fresh ? now - 10.0 : now;
            engine.jump = target;
        } else if (target - engine.thrust > JUMP && now - engine.jumped > 0.3) {
            engine.jumped = now;
            engine.jump = target - engine.thrust;
        }
        engine.cut = -1.0;
        engine.sample = sample;
        engine.act = act;
        engine.target = target;
    }

    /** One ship's fires now, in no order: only the engines that burn. */
    List<Fire> of(long id) {
        Ship ship = ships.get(id);
        if (ship == null) {
            return List.of();
        }
        List<Fire> fires = new ArrayList<>(ship.engines.size());
        for (Map.Entry<ModelPoint, Engine> entry : ship.engines.entrySet()) {
            Engine engine = entry.getValue();
            if (engine.cut < 0.0) {
                fires.add(new Fire(engine.sample, engine.thrust, ship.seen - engine.lit, engine.heat,
                        ship.seen - engine.jumped, engine.jump, seed(entry.getKey())));
            }
        }
        return fires;
    }

    /** The ships whose engines burn or have burned lately, and what each one's places are measured from. */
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
